package com.trigrid.action.http;

import com.trigrid.action.RetryableActionException;
import com.trigrid.config.ExecutionProperties;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.springframework.stereotype.Component;

/**
 * Safe outbound HTTP transport: SSRF validation, DNS pinning, disabled
 * redirects/retries/compression/cookies, bounded timeouts and response size.
 */
@Component
public class SafeHttpClient implements HttpTransport {

    public static final String HTTP_TIMEOUT = "HTTP_TIMEOUT";
    public static final String HTTP_UNAVAILABLE = "HTTP_UNAVAILABLE";

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int HARD_MAX_RESPONSE_TIMEOUT_MS = 30_000;
    private static final int MAX_RESPONSE_HEADERS = 100;
    private static final int MAX_HEADER_VALUE_CHARS = 4096;

    private final SsrfGuard guard;
    private final PinnedDnsResolver dnsResolver = new PinnedDnsResolver();
    private final CloseableHttpClient httpClient;
    private final int maxResponseBytes;

    public SafeHttpClient(SsrfGuard guard, ExecutionProperties properties) {
        this.guard = Objects.requireNonNull(guard, "guard");
        Objects.requireNonNull(properties, "properties");
        this.maxResponseBytes = properties.maxHttpResponseBytes();
        PoolingHttpClientConnectionManager connectionManager =
                PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(dnsResolver)
                        .setMaxConnTotal(50)
                        .setMaxConnPerRoute(10)
                        .build();
        this.httpClient = HttpClients.custom()
                .setConnectionManager(connectionManager)
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableContentCompression()
                .disableAuthCaching()
                .build();
    }

    @Override
    public HttpResponseData send(HttpRequestData request) {
        Objects.requireNonNull(request, "request");
        SsrfGuard.ValidatedTarget target = guard.validate(request.url());
        dnsResolver.prune();
        dnsResolver.register(target.host(), target.addresses());
        HttpUriRequestBase httpRequest = new HttpUriRequestBase(request.method(), target.uri());
        for (Map.Entry<String, String> header : request.headers().entrySet()) {
            httpRequest.setHeader(header.getKey(), header.getValue());
        }
        if (request.body() != null) {
            ContentType contentType = parseContentType(request.headers().get("Content-Type"));
            httpRequest.setEntity(new ByteArrayEntity(request.body(), contentType));
        }
        int timeoutMs = Math.max(1, Math.min(request.timeoutMs(), HARD_MAX_RESPONSE_TIMEOUT_MS));
        RequestConfig config = RequestConfig.custom()
                .setConnectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .setConnectionRequestTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .setResponseTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .setRedirectsEnabled(false)
                .setContentCompressionEnabled(false)
                .setExpectContinueEnabled(false)
                .build();
        httpRequest.setConfig(config);
        try {
            return httpClient.execute(httpRequest, this::readResponse);
        } catch (SocketTimeoutException | ConnectionRequestTimeoutException ex) {
            throw new RetryableActionException(HTTP_TIMEOUT, "HTTP request timed out.");
        } catch (IOException ex) {
            throw new RetryableActionException(HTTP_UNAVAILABLE, "HTTP request failed due to a network error.");
        } catch (RuntimeException ex) {
            if (ex instanceof RetryableActionException || ex instanceof com.trigrid.action.NonRetryableActionException) {
                throw ex;
            }
            throw new RetryableActionException(HTTP_UNAVAILABLE, "HTTP request failed.");
        }
    }

    private HttpResponseData readResponse(ClassicHttpResponse response) throws IOException {
        int status = response.getCode();
        Map<String, String> headers = new LinkedHashMap<>();
        for (Header header : response.getHeaders()) {
            if (headers.size() >= MAX_RESPONSE_HEADERS) {
                break;
            }
            String name = header.getName().toLowerCase(Locale.ROOT);
            String value = header.getValue();
            if (value != null && value.length() > MAX_HEADER_VALUE_CHARS) {
                value = value.substring(0, MAX_HEADER_VALUE_CHARS);
            }
            headers.merge(name, value == null ? "" : value, (existing, next) -> existing + ", " + next);
        }
        byte[] body = new byte[0];
        boolean truncated = false;
        HttpEntity entity = response.getEntity();
        if (entity != null) {
            try (InputStream input = entity.getContent()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int remaining = maxResponseBytes;
                while (remaining > 0) {
                    int read = input.read(buffer, 0, Math.min(buffer.length, remaining));
                    if (read < 0) {
                        break;
                    }
                    output.write(buffer, 0, read);
                    remaining -= read;
                }
                if (remaining == 0 && input.read() >= 0) {
                    truncated = true;
                }
                body = output.toByteArray();
            }
        }
        return new HttpResponseData(status, headers, body, truncated);
    }

    private static ContentType parseContentType(String raw) {
        if (raw == null || raw.isBlank()) {
            return ContentType.APPLICATION_JSON;
        }
        try {
            return ContentType.parse(raw);
        } catch (RuntimeException ex) {
            return ContentType.APPLICATION_OCTET_STREAM;
        }
    }

    @PreDestroy
    void close() throws IOException {
        httpClient.close();
    }
}
