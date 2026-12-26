package com.trigrid.action.handler;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.action.http.HttpRequestData;
import com.trigrid.action.http.HttpResponseData;
import com.trigrid.action.http.HttpTransport;
import com.trigrid.integration.ActionIntegration;
import com.trigrid.integration.IntegrationAuthenticator;
import com.trigrid.integration.IntegrationRequestRecord;
import com.trigrid.integration.IntegrationRequestRecorder;
import com.trigrid.integration.IntegrationService;
import com.trigrid.integration.IntegrationStatus;
import com.trigrid.integration.IntegrationType;
import com.trigrid.integration.auth.ApiKeyAuthenticator;
import com.trigrid.integration.auth.BearerTokenAuthenticator;
import com.trigrid.integration.auth.NoneAuthenticator;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Performs an outbound HTTP request with expression-resolved configuration,
 * optional integration auth, SSRF validation via {@link HttpTransport}, and
 * bounded response handling per 06_WORKFLOW_ENGINE.md and 07_SECURITY.md §8.
 */
@Slf4j
@Component
public class HttpRequestHandler implements ActionHandler {

    public static final String TYPE = "ACTION_HTTP_REQUEST";
    public static final String INVALID_NODE_CONFIG = "INVALID_NODE_CONFIG";
    public static final String INTEGRATION_NOT_FOUND = "INTEGRATION_NOT_FOUND";
    public static final String INTEGRATION_DISABLED = "INTEGRATION_DISABLED";
    public static final String INTEGRATION_INVALID = "INTEGRATION_INVALID";
    public static final String HTTP_REDIRECT_BLOCKED = "HTTP_REDIRECT_BLOCKED";
    public static final String HTTP_REQUEST_REJECTED = "HTTP_REQUEST_REJECTED";
    public static final String HTTP_UNAVAILABLE = "HTTP_UNAVAILABLE";

    private static final Set<String> ALLOWED_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> BLOCKED_HEADERS = Set.of(
            "host",
            "content-length",
            "transfer-encoding",
            "connection",
            "keep-alive",
            "proxy-connection",
            "te",
            "trailer",
            "upgrade",
            "expect",
            "proxy-authenticate",
            "proxy-authorization");
    private static final Set<Integer> RETRYABLE_STATUSES = Set.of(408, 425, 429, 500, 502, 503, 504);
    private static final Set<String> AUTH_TYPES = Set.of("BEARER", "API_KEY", "NONE");
    private static final Pattern HEADER_NAME = Pattern.compile("^[!#$%&'*+.^_`|~0-9A-Za-z-]{1,64}$");
    private static final Pattern INTEGRATION_AUTH_HEADER_FORBIDDEN = Pattern.compile(
            "^(host|content-length|connection|transfer-encoding|cookie|authorization)$",
            Pattern.CASE_INSENSITIVE);
    private static final int MAX_HEADERS = 50;
    private static final int MAX_HEADER_VALUE_CHARS = 1024;
    private static final int MAX_QUERY_PARAMS = 50;
    private static final int MAX_PARAM_NAME_CHARS = 200;
    private static final int MAX_PARAM_VALUE_CHARS = 2048;
    private static final int MAX_URL_CHARS = 4096;
    private static final int MAX_BODY_BYTES = 256 * 1024;
    private static final int DEFAULT_TIMEOUT_MS = 10_000;
    private static final int MAX_TIMEOUT_MS = 30_000;

    private final IntegrationService integrationService;
    private final HttpTransport httpTransport;
    private final ObjectMapper objectMapper;
    private final Map<String, IntegrationAuthenticator> authenticators;
    private final IntegrationRequestRecorder recorder;

    public HttpRequestHandler(
            IntegrationService integrationService,
            HttpTransport httpTransport,
            ObjectMapper objectMapper) {
        this(integrationService, httpTransport, objectMapper,
                List.of(new BearerTokenAuthenticator(), new ApiKeyAuthenticator(), new NoneAuthenticator()), null);
    }

    @Autowired
    public HttpRequestHandler(
            IntegrationService integrationService,
            HttpTransport httpTransport,
            ObjectMapper objectMapper,
            List<IntegrationAuthenticator> authenticators,
            IntegrationRequestRecorder recorder) {
        this.integrationService = Objects.requireNonNull(integrationService, "integrationService");
        this.httpTransport = Objects.requireNonNull(httpTransport, "httpTransport");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        Map<String, IntegrationAuthenticator> byType = new java.util.HashMap<>();
        if (authenticators != null) {
            authenticators.forEach(a -> byType.put(a.authType(), a));
        }
        this.authenticators = Map.copyOf(byType);
        this.recorder = recorder;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(JsonNode config) throws InvalidNodeConfigException {
        if (config == null || !config.isObject()) {
            throw new InvalidNodeConfigException("'config' must be an object");
        }
        JsonNode method = config.get("method");
        if (method == null || !method.isTextual() || !ALLOWED_METHODS.contains(method.asText())) {
            throw new InvalidNodeConfigException("'method' must be one of GET, POST, PUT, PATCH, DELETE");
        }
        JsonNode url = config.get("url");
        if (url == null || !url.isTextual() || url.asText().isBlank()) {
            throw new InvalidNodeConfigException("'url' is required");
        }
        JsonNode integrationId = config.get("integrationId");
        if (integrationId != null && !integrationId.isNull() && parseIntegrationId(integrationId) == null) {
            throw new InvalidNodeConfigException("'integrationId' must be a valid UUID");
        }
        validateOptionalObject(config, "headers");
        validateOptionalObject(config, "query");
        JsonNode timeout = config.get("timeoutMs");
        if (timeout != null && !timeout.isNull()) {
            if (!timeout.isIntegralNumber() || timeout.longValue() <= 0) {
                throw new InvalidNodeConfigException("'timeoutMs' must be a positive integer");
            }
        }
    }

    @Override
    public ActionResult execute(ActionContext ctx) {
        long startedNanos = System.nanoTime();
        RecordState state = new RecordState();
        try {
            return executeInternal(ctx, state, startedNanos);
        } catch (RetryableActionException ex) {
            recordPreTransportFailure(ctx, state, startedNanos, ex.errorCode(), ex.getMessage());
            throw ex;
        } catch (NonRetryableActionException ex) {
            recordPreTransportFailure(ctx, state, startedNanos, ex.errorCode(), ex.getMessage());
            throw ex;
        }
    }

    private ActionResult executeInternal(ActionContext ctx, RecordState state, long startedNanos) {
        JsonNode config = ctx.resolvedConfig();
        if (config == null || !config.isObject()) {
            throw invalidConfig("HTTP action configuration is missing.");
        }
        String method = requireText(config.get("method"), "method", 10);
        if (!ALLOWED_METHODS.contains(method)) {
            throw invalidConfig("'method' must be one of GET, POST, PUT, PATCH, DELETE.");
        }
        String rawUrl = requireText(config.get("url"), "url", MAX_URL_CHARS);
        if (rawUrl.indexOf('#') >= 0) {
            throw invalidConfig("'url' must not include a fragment.");
        }
        UUID integrationId = parseIntegrationId(config.get("integrationId"));
        ActionIntegration integration = null;
        String url = rawUrl;
        if (integrationId != null) {
            integration = loadIntegration(ctx.ownerId(), integrationId);
            url = resolveAgainstBaseUrl(rawUrl, integration.config());
        } else if (config.has("integrationId") && !config.get("integrationId").isNull()) {
            throw invalidConfig("'integrationId' must be a valid UUID.");
        }
        url = appendQuery(url, config.get("query"));

        TreeMap<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        readHeaders(config.get("headers"), headers);
        if (integration != null) {
            applyIntegrationAuth(ctx, integration, headers);
        }
        String operationKey = operationKey(ctx);
        headers.put("Idempotency-Key", operationKey);

        byte[] body = serializeBody(config.get("body"));
        if (body != null && !headers.containsKey("Content-Type")) {
            JsonNode bodyNode = config.get("body");
            headers.put(
                    "Content-Type",
                    bodyNode != null && bodyNode.isTextual()
                            ? "text/plain; charset=UTF-8"
                            : "application/json");
        }
        int timeoutMs = readTimeout(config.get("timeoutMs"));

        HttpResponseData response;
        try {
            response = httpTransport.send(new HttpRequestData(
                    method,
                    url,
                    new LinkedHashMap<>(headers),
                    body,
                    timeoutMs));
        } catch (NonRetryableActionException ex) {
            if ("DESTINATION_BLOCKED".equals(ex.errorCode())) {
                log.warn(
                        "Blocked outbound HTTP destination ownerId={} executionId={} nodeId={} reason={}",
                        ctx.ownerId(),
                        ctx.executionId(),
                        ctx.nodeId(),
                        ex.getMessage());
            }
            recordRequest(state, ctx, integrationId, method, url, null, false,
                    ex.errorCode(), ex.getMessage(), null, headers, startedNanos);
            throw ex;
        } catch (RetryableActionException ex) {
            recordRequest(state, ctx, integrationId, method, url, null, false,
                    ex.errorCode(), ex.getMessage(), null, headers, startedNanos);
            throw ex;
        } catch (RuntimeException ex) {
            recordRequest(state, ctx, integrationId, method, url, null, false,
                    HTTP_UNAVAILABLE, "HTTP request failed.", null, headers, startedNanos);
            throw new RetryableActionException(HTTP_UNAVAILABLE, "HTTP request failed.");
        }
        try {
            ActionResult result = toResult(response);
            recordRequest(state, ctx, integrationId, method, url, response.status(), true,
                    null, null, null, headers, startedNanos);
            return result;
        } catch (RetryableActionException ex) {
            recordRequest(state, ctx, integrationId, method, url, response.status(), false,
                    ex.errorCode(), ex.getMessage(), snippet(response), headers, startedNanos);
            throw ex;
        } catch (NonRetryableActionException ex) {
            recordRequest(state, ctx, integrationId, method, url, response.status(), false,
                    ex.errorCode(), ex.getMessage(), snippet(response), headers, startedNanos);
            throw ex;
        }
    }

    private void recordPreTransportFailure(
            ActionContext ctx, RecordState state, long startedNanos, String errorCode, String message) {
        if (state.done || recorder == null || ctx == null || ctx.ownerId() == null) {
            return;
        }
        JsonNode config = ctx.resolvedConfig();
        String method = config != null && config.get("method") != null && config.get("method").isTextual()
                ? config.get("method").asText() : null;
        String url = config != null && config.get("url") != null && config.get("url").isTextual()
                ? config.get("url").asText() : null;
        UUID integrationId = config == null ? null : parseIntegrationId(config.get("integrationId"));
        recordRequest(state, ctx, integrationId, method, url, null, false, errorCode, message, null,
                Map.of(), startedNanos);
    }

    private void recordRequest(
            RecordState state, ActionContext ctx, UUID integrationId, String method, String url,
            Integer status, boolean success, String errorCode, String errorMessage,
            String snippet, Map<String, String> headers, long startedNanos) {
        if (state.done) {
            return;
        }
        state.done = true;
        if (recorder == null || ctx == null || ctx.ownerId() == null) {
            return;
        }
        String kind = IntegrationRequestRecord.KIND_HTTP_REQUEST;
        int attempt = 1;
        if (ctx.metadata() != null) {
            Object kindValue = ctx.metadata().get("integrationRequestKind");
            if (kindValue instanceof String s && !s.isBlank()) {
                kind = s;
            }
            Object attemptValue = ctx.metadata().get("attempt");
            if (attemptValue instanceof Number n) {
                attempt = Math.max(1, n.intValue());
            }
        }
        try {
            recorder.record(new IntegrationRequestRecord(
                    ctx.ownerId(), IntegrationRequestRecord.OUTBOUND, kind,
                    null, ctx.executionId(), ctx.nodeId(), integrationId,
                    method, url, status, success, false, errorCode, errorMessage, snippet,
                    (System.nanoTime() - startedNanos) / 1_000_000, attempt,
                    headers == null || headers.isEmpty() ? null : objectMapper.valueToTree(new LinkedHashMap<>(headers))));
        } catch (RuntimeException ignored) {
            // Recording is best-effort and must never affect execution.
        }
    }

    private static String snippet(HttpResponseData response) {
        if (response == null || response.body() == null || response.body().length == 0) {
            return null;
        }
        String text = new String(response.body(), StandardCharsets.UTF_8);
        return text.length() > 4096 ? text.substring(0, 4096) : text;
    }

    private static final class RecordState {
        private boolean done;
    }

    private ActionIntegration loadIntegration(UUID ownerId, UUID integrationId) {
        if (ownerId == null) {
            throw new NonRetryableActionException(
                    INTEGRATION_NOT_FOUND, "HTTP integration was not found.");
        }
        ActionIntegration integration = integrationService
                .findForAction(ownerId, integrationId)
                .orElseThrow(() -> new NonRetryableActionException(
                        INTEGRATION_NOT_FOUND, "HTTP integration was not found."));
        if (integration.type() != IntegrationType.HTTP_API) {
            throw new NonRetryableActionException(
                    INTEGRATION_NOT_FOUND, "HTTP integration was not found.");
        }
        if (integration.status() != IntegrationStatus.ACTIVE) {
            throw new NonRetryableActionException(
                    INTEGRATION_DISABLED, "HTTP integration is disabled.");
        }
        return integration;
    }

    private void applyIntegrationAuth(
            ActionContext ctx,
            ActionIntegration integration,
            TreeMap<String, String> headers) {
        JsonNode integrationConfig = integration.config();
        if (integrationConfig == null || !integrationConfig.isObject()) {
            throw new NonRetryableActionException(
                    INTEGRATION_INVALID, "HTTP integration configuration is missing.");
        }
        String authType = textOrDefault(integrationConfig.get("authType"), "BEARER");
        if (!AUTH_TYPES.contains(authType)) {
            throw new NonRetryableActionException(
                    INTEGRATION_INVALID, "HTTP integration auth type is invalid.");
        }
        IntegrationAuthenticator authenticator = authenticators.get(authType);
        if (authenticator == null) {
            throw new NonRetryableActionException(
                    INTEGRATION_INVALID, "HTTP integration auth type is invalid.");
        }
        if ("NONE".equals(authType)) {
            return;
        }
        if (integration.credentialId() == null) {
            throw new NonRetryableActionException(
                    INTEGRATION_INVALID, "HTTP integration has no stored credential.");
        }
        String apiKeyHeader = null;
        if ("API_KEY".equals(authType)) {
            apiKeyHeader = textOrDefault(integrationConfig.get("apiKeyHeader"), "X-API-Key");
            if (!HEADER_NAME.matcher(apiKeyHeader).matches()
                    || BLOCKED_HEADERS.contains(apiKeyHeader.toLowerCase(java.util.Locale.ROOT))
                    || INTEGRATION_AUTH_HEADER_FORBIDDEN.matcher(apiKeyHeader).matches()) {
                throw new NonRetryableActionException(
                        INTEGRATION_INVALID, "HTTP integration API key header is invalid.");
            }
        }
        String headerName = apiKeyHeader;
        authenticator.apply(() -> {
            String secret;
            try {
                secret = integrationService.decryptCredential(ctx.ownerId(), integration.credentialId());
            } catch (RuntimeException ex) {
                throw new NonRetryableActionException(
                        INTEGRATION_INVALID, "HTTP integration credential could not be read.");
            }
            if (secret == null || secret.isBlank() || hasControlChars(secret)) {
                throw new NonRetryableActionException(
                        INTEGRATION_INVALID, "HTTP integration credential is invalid.");
            }
            return secret;
        }, headerName, headers);
    }

    private String resolveAgainstBaseUrl(String rawUrl, JsonNode integrationConfig) {
        if (rawUrl.startsWith("//") || rawUrl.indexOf('\\') >= 0 || hasSchemePrefix(rawUrl)) {
            throw invalidConfig("'url' must be relative when integrationId is used.");
        }
        String baseUrl = integrationConfig == null ? null : textOrNull(integrationConfig.get("baseUrl"));
        if (baseUrl == null) {
            throw new NonRetryableActionException(
                    INTEGRATION_INVALID, "HTTP integration base URL is missing.");
        }
        baseUrl = baseUrl.trim();
        try {
            URI base = new URI(baseUrl);
            if (base.getScheme() == null
                    || (!base.getScheme().equalsIgnoreCase("http")
                            && !base.getScheme().equalsIgnoreCase("https"))
                    || base.getHost() == null
                    || base.getRawUserInfo() != null
                    || base.getRawFragment() != null) {
                throw new NonRetryableActionException(
                        INTEGRATION_INVALID, "HTTP integration base URL is invalid.");
            }
        } catch (URISyntaxException ex) {
            throw new NonRetryableActionException(
                    INTEGRATION_INVALID, "HTTP integration base URL is invalid.");
        }
        String pathPart = rawUrl.contains("?") ? rawUrl.substring(0, rawUrl.indexOf('?')) : rawUrl;
        for (String segment : pathPart.split("/", -1)) {
            if ("..".equals(segment)) {
                throw invalidConfig("'url' must not contain parent directory segments.");
            }
        }
        if (rawUrl.startsWith("?")) {
            return stripTrailingSlash(baseUrl) + rawUrl;
        }
        String relative = rawUrl;
        while (relative.startsWith("/")) {
            relative = relative.substring(1);
        }
        return stripTrailingSlash(baseUrl) + "/" + relative;
    }

    private String appendQuery(String url, JsonNode query) {
        if (query == null || query.isNull()) {
            return url;
        }
        if (!query.isObject()) {
            throw invalidConfig("'query' must be an object.");
        }
        if (query.size() > MAX_QUERY_PARAMS) {
            throw invalidConfig("'query' contains too many parameters.");
        }
        if (query.isEmpty()) {
            return url;
        }
        StringBuilder builder = new StringBuilder(url);
        boolean hasQuery = url.indexOf('?') >= 0;
        char last = url.charAt(url.length() - 1);
        String separator = !hasQuery ? "?" : (last == '?' || last == '&' ? "" : "&");
        Iterator<Map.Entry<String, JsonNode>> fields = query.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String name = field.getKey();
            if (name == null || name.isBlank() || name.length() > MAX_PARAM_NAME_CHARS || hasControlChars(name)) {
                throw invalidConfig("'query' contains an invalid parameter name.");
            }
            JsonNode valueNode = field.getValue();
            if (valueNode == null || valueNode.isNull()) {
                continue;
            }
            if (!valueNode.isTextual() && !valueNode.isNumber() && !valueNode.isBoolean()) {
                throw invalidConfig("'query' parameter values must be scalars.");
            }
            String value = valueNode.asText();
            if (value.length() > MAX_PARAM_VALUE_CHARS) {
                throw invalidConfig("'query' parameter value is too long.");
            }
            builder.append(separator)
                    .append(URLEncoder.encode(name, StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
            separator = "&";
            if (builder.length() > MAX_URL_CHARS) {
                throw invalidConfig("Resolved URL exceeds the maximum length.");
            }
        }
        return builder.toString();
    }

    private static void readHeaders(JsonNode headersNode, TreeMap<String, String> headers) {
        if (headersNode == null || headersNode.isNull()) {
            return;
        }
        if (!headersNode.isObject()) {
            throw invalidConfig("'headers' must be an object.");
        }
        if (headersNode.size() > MAX_HEADERS) {
            throw invalidConfig("'headers' contains too many headers.");
        }
        Iterator<Map.Entry<String, JsonNode>> fields = headersNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String name = field.getKey();
            if (name == null
                    || !HEADER_NAME.matcher(name).matches()
                    || BLOCKED_HEADERS.contains(name.toLowerCase(java.util.Locale.ROOT))) {
                throw invalidConfig("'headers' contains a blocked or invalid header name.");
            }
            JsonNode valueNode = field.getValue();
            if (valueNode == null || valueNode.isNull()) {
                continue;
            }
            if (!valueNode.isTextual() && !valueNode.isNumber() && !valueNode.isBoolean()) {
                throw invalidConfig("Header values must be scalar.");
            }
            String value = valueNode.asText();
            if (value.length() > MAX_HEADER_VALUE_CHARS || hasControlChars(value)) {
                throw invalidConfig("Header value is invalid or too long.");
            }
            headers.put(name, value);
        }
    }

    private byte[] serializeBody(JsonNode bodyNode) {
        if (bodyNode == null || bodyNode.isNull()) {
            return null;
        }
        try {
            byte[] bytes = bodyNode.isTextual()
                    ? bodyNode.asText().getBytes(StandardCharsets.UTF_8)
                    : objectMapper.writeValueAsBytes(bodyNode);
            if (bytes.length > MAX_BODY_BYTES) {
                throw invalidConfig("Request body exceeds the maximum size.");
            }
            return bytes;
        } catch (JsonProcessingException ex) {
            throw invalidConfig("Request body could not be serialized.");
        }
    }

    private ActionResult toResult(HttpResponseData response) {
        int status = response.status();
        if (status >= 200 && status < 300) {
            Map<String, Object> output = new LinkedHashMap<>();
            output.put("status", status);
            output.put("headers", new LinkedHashMap<>(response.headers()));
            JsonNode parsedBody = parseBody(response);
            output.put("body", parsedBody);
            if (response.truncated()) {
                output.put("truncated", true);
            }
            return ActionResult.success(output);
        }
        if (status >= 300 && status < 400) {
            throw new NonRetryableActionException(
                    HTTP_REDIRECT_BLOCKED, "HTTP redirects are not followed.");
        }
        if (RETRYABLE_STATUSES.contains(status)) {
            throw new RetryableActionException(
                    HTTP_UNAVAILABLE, "HTTP request failed with status " + status + ".");
        }
        throw new NonRetryableActionException(
                HTTP_REQUEST_REJECTED, "HTTP request failed with status " + status + ".");
    }

    private JsonNode parseBody(HttpResponseData response) {
        byte[] bytes = response.body();
        if (response.truncated()) {
            return TextNode.valueOf(new String(bytes, StandardCharsets.UTF_8));
        }
        if (bytes.length == 0) {
            return TextNode.valueOf("");
        }
        try {
            JsonNode parsed = objectMapper.readTree(bytes);
            return parsed == null ? TextNode.valueOf(new String(bytes, StandardCharsets.UTF_8)) : parsed;
        } catch (java.io.IOException ex) {
            return TextNode.valueOf(new String(bytes, StandardCharsets.UTF_8));
        }
    }

    private static int readTimeout(JsonNode timeoutNode) {
        if (timeoutNode == null || timeoutNode.isNull()) {
            return DEFAULT_TIMEOUT_MS;
        }
        if (!timeoutNode.isIntegralNumber() || timeoutNode.longValue() <= 0) {
            throw invalidConfig("'timeoutMs' must be a positive integer.");
        }
        long requested = timeoutNode.longValue();
        return (int) Math.min(requested, MAX_TIMEOUT_MS);
    }

    private static String operationKey(ActionContext ctx) {
        String key = ctx.operationKey();
        if (key == null || key.isBlank()) {
            key = ctx.executionId() + ":" + ctx.nodeId();
        }
        return key.length() > 255 ? key.substring(0, 255) : key;
    }

    private static UUID parseIntegrationId(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual() || value.asText().isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.asText());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static void validateOptionalObject(JsonNode config, String field) {
        JsonNode value = config.get(field);
        if (value != null && !value.isNull() && !value.isObject()) {
            throw new InvalidNodeConfigException("'" + field + "' must be an object");
        }
    }

    private static String requireText(JsonNode value, String field, int maxLength) {
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw invalidConfig("'" + field + "' is required.");
        }
        String text = value.asText();
        if (text.length() > maxLength) {
            throw invalidConfig("'" + field + "' exceeds the maximum length.");
        }
        return text;
    }

    private static String textOrDefault(JsonNode value, String fallback) {
        String text = textOrNull(value);
        return text == null ? fallback : text;
    }

    private static String textOrNull(JsonNode value) {
        if (value == null || !value.isTextual()) {
            return null;
        }
        String text = value.asText().trim();
        return text.isEmpty() ? null : text;
    }

    private static boolean hasSchemePrefix(String url) {
        int colon = url.indexOf(':');
        if (colon <= 0) {
            return false;
        }
        char first = url.charAt(0);
        if (!Character.isLetter(first)) {
            return false;
        }
        for (int i = 1; i < colon; i++) {
            char c = url.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '+' && c != '-' && c != '.') {
                return false;
            }
        }
        return true;
    }

    private static boolean hasControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                return true;
            }
        }
        return false;
    }

    private static String stripTrailingSlash(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static NonRetryableActionException invalidConfig(String message) {
        return new NonRetryableActionException(INVALID_NODE_CONFIG, message);
    }
}
