package com.trigrid.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.config.TrigridProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Phase 9: OpenAI-compatible chat-completions provider. Uses only the JDK
 * HTTP client (no new dependency). Retries transient failures (429/5xx,
 * timeouts, I/O) with exponential backoff; other 4xx fail immediately.
 * The API key is sent only as an Authorization header to the configured
 * base URL and is never logged.
 */
@Component
public class OpenAiCompatibleAiProvider implements AiProvider {

    private final TrigridProperties.AiProperties config;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @org.springframework.beans.factory.annotation.Autowired
    public OpenAiCompatibleAiProvider(TrigridProperties properties, ObjectMapper objectMapper) {
        this(properties == null ? null : properties.ai(), objectMapper, HttpClient.newHttpClient());
    }

    OpenAiCompatibleAiProvider(TrigridProperties.AiProperties config, ObjectMapper objectMapper, HttpClient httpClient) {
        this.config = config == null
                ? new TrigridProperties.AiProperties("", "", null, null, null, null) : config;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
    }

    @Override
    public Result complete(List<Message> messages) {
        if (!config.configured()) {
            throw new AiProviderException("AI provider is not configured.", false, 0);
        }
        URI endpoint = endpoint();
        String body = requestBody(messages);
        int attempts = config.maxRetries() + 1;
        AiProviderException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                HttpRequest request = HttpRequest.newBuilder(endpoint)
                        .timeout(Duration.ofSeconds(config.timeoutSeconds()))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + config.apiKey())
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    return new Result(extractContent(response.body()));
                }
                boolean retryable = status == 429 || status >= 500;
                last = new AiProviderException("AI provider responded with HTTP " + status + ".", retryable, status);
                if (!retryable) {
                    throw last;
                }
            } catch (AiProviderException ex) {
                throw ex;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AiProviderException("AI provider request was interrupted.", false, 0, ex);
            } catch (IOException | IllegalArgumentException ex) {
                // Includes HttpTimeoutException (an IOException subclass).
                last = new AiProviderException("AI provider request failed.", true, 0, ex);
            }
            if (attempt < attempts) {
                backoff(attempt);
            }
        }
        throw last == null ? new AiProviderException("AI provider request failed.", true, 0) : last;
    }

    private URI endpoint() {
        String base = config.baseUrl();
        URI uri;
        try {
            uri = URI.create(base.endsWith("/") ? base + "chat/completions" : base + "/chat/completions");
        } catch (IllegalArgumentException ex) {
            throw new AiProviderException("AI provider base URL is invalid.", false, 0, ex);
        }
        String scheme = uri.getScheme();
        String host = uri.getHost() == null ? "" : uri.getHost();
        boolean localHttp = "http".equalsIgnoreCase(scheme)
                && (host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("::1"));
        if (!"https".equalsIgnoreCase(scheme) && !localHttp) {
            // The API key travels in a header; never send it over plain HTTP to a remote host.
            throw new AiProviderException("AI provider base URL must use HTTPS.", false, 0);
        }
        return uri;
    }

    private String requestBody(List<Message> messages) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", config.model());
        root.put("temperature", 0.2);
        root.putObject("response_format").put("type", "json_object");
        ArrayNode array = root.putArray("messages");
        for (Message message : messages) {
            ObjectNode item = array.addObject();
            item.put("role", message.role());
            item.put("content", message.content() == null ? "" : message.content());
        }
        try {
            return objectMapper.writeValueAsString(root);
        } catch (Exception ex) {
            throw new AiProviderException("AI request could not be built.", false, 0, ex);
        }
    }

    private String extractContent(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (content.isTextual() && !content.asText().isBlank()) {
                return content.asText();
            }
            if (content.isArray()) {
                StringBuilder sb = new StringBuilder();
                for (JsonNode part : content) {
                    JsonNode text = part.path("text");
                    if (text.isTextual()) {
                        sb.append(text.asText());
                    }
                }
                if (!sb.isEmpty()) {
                    return sb.toString();
                }
            }
        } catch (Exception ignored) {
            // Fall through to the typed error below; the body is never logged.
        }
        throw new AiProviderException("AI provider returned an empty response.", true, 0);
    }

    private static void backoff(int attempt) {
        long delayMs = Math.min(4000L, 500L << Math.min(attempt - 1, 3));
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiProviderException("AI provider request was interrupted.", false, 0, ex);
        }
    }
}
