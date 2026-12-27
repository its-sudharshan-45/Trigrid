package com.trigrid.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.action.http.HttpRequestData;
import com.trigrid.action.http.HttpResponseData;
import com.trigrid.action.http.HttpTransport;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Phase 8: shared provider-API transport over the SSRF-safe HttpTransport.
 * URLs are built by connector code from fixed provider templates; user values
 * are path/query-encoded by callers. Status mapping mirrors the HTTP action:
 * transient (429/5xx/timeout/network) retryable via Phase 5, permanent
 * (auth/scope/validation) non-retryable. Bodies are masked by recording.
 */
@Component
public class ProviderHttp {

    public static final String PROVIDER_UNAVAILABLE = "PROVIDER_UNAVAILABLE";
    public static final String PROVIDER_RATE_LIMITED = "PROVIDER_RATE_LIMITED";
    public static final String PROVIDER_REQUEST_REJECTED = "PROVIDER_REQUEST_REJECTED";
    public static final String PROVIDER_AUTHORIZATION_FAILED = "PROVIDER_AUTHORIZATION_FAILED";
    public static final String PROVIDER_INSUFFICIENT_SCOPES = "PROVIDER_INSUFFICIENT_SCOPES";
    public static final String PROVIDER_NOT_FOUND = "PROVIDER_NOT_FOUND";

    private static final int TIMEOUT_MS = 15_000;

    private final HttpTransport transport;
    private final ObjectMapper objectMapper;

    public ProviderHttp(HttpTransport transport, ObjectMapper objectMapper) {
        this.transport = transport;
        this.objectMapper = objectMapper;
    }

    public record Call(JsonNode body, String method, String url, int status) {}

    public Call send(String method, String url, Map<String, String> headers, JsonNode jsonBody) {
        byte[] body = null;
        if (jsonBody != null) {
            try {
                body = objectMapper.writeValueAsBytes(jsonBody);
            } catch (Exception ex) {
                throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Request body could not be serialized.");
            }
        }
        HttpResponseData resp;
        try {
            resp = transport.send(new HttpRequestData(method, url, headers, body, TIMEOUT_MS));
        } catch (RetryableActionException ex) {
            throw new RetryableActionException(PROVIDER_UNAVAILABLE, "Provider request failed due to a network error.");
        }
        JsonNode parsed = parse(resp);
        int status = resp.status();
        if (status >= 200 && status < 300) {
            return new Call(parsed, method, url, status);
        }
        throw mapError(status, textOf(parsed));
    }

    /** Slack returns HTTP 200 with {ok:false,error:...}; callers invoke this on success bodies. */
    public void requireSlackOk(JsonNode body) {
        if (body != null && body.has("ok") && !body.path("ok").asBoolean()) {
            String err = text(body, "error");
            String e = err.toLowerCase(Locale.ROOT);
            if (e.contains("rate") || e.contains("ratelimited")) {
                throw new RetryableActionException(PROVIDER_RATE_LIMITED, "Slack rate limited the request.");
            }
            if (e.contains("invalid_auth") || e.contains("token_revoked") || e.contains("account_inactive")
                    || e.contains("not_authed")) {
                throw new NonRetryableActionException(PROVIDER_AUTHORIZATION_FAILED,
                        "Slack authorization failed; reconnect the account.");
            }
            if (e.contains("missing_scope") || e.contains("no_permission") || e.contains("scope")) {
                throw new NonRetryableActionException(PROVIDER_INSUFFICIENT_SCOPES,
                        "Connected account lacks the required Slack scope.");
            }
            throw new NonRetryableActionException(PROVIDER_REQUEST_REJECTED,
                    "Slack rejected the request: " + err);
        }
    }

    RuntimeException mapError(int status, String errorText) {
        String e = errorText == null ? "" : errorText.toLowerCase(Locale.ROOT);
        if (status == 429 || e.contains("ratelimitexceeded") || e.contains("rate_limit") || e.contains("secondary rate")) {
            return new RetryableActionException(PROVIDER_RATE_LIMITED, "Provider rate limited the request.");
        }
        if (status >= 500 || status == 408 || status == 425) {
            return new RetryableActionException(PROVIDER_UNAVAILABLE, "Provider request failed with status " + status + ".");
        }
        if (status == 401) {
            return new NonRetryableActionException(PROVIDER_AUTHORIZATION_FAILED,
                    "Provider authorization failed; reconnect the account.");
        }
        if (status == 403) {
            if (e.contains("scope") || e.contains("permission") || e.contains("forbidden") || e.contains("access")) {
                return new NonRetryableActionException(PROVIDER_INSUFFICIENT_SCOPES,
                        "Connected account lacks permission for this operation.");
            }
            return new NonRetryableActionException(PROVIDER_INSUFFICIENT_SCOPES,
                    "Connected account lacks permission for this operation.");
        }
        if (status == 404) {
            return new NonRetryableActionException(PROVIDER_NOT_FOUND, "Provider resource was not found.");
        }
        return new NonRetryableActionException(PROVIDER_REQUEST_REJECTED,
                "Provider rejected the request with status " + status + ".");
    }

    private JsonNode parse(HttpResponseData resp) {
        if (resp.body() == null || resp.body().length == 0) return objectMapper.createObjectNode();
        try {
            JsonNode n = objectMapper.readTree(resp.body());
            return n == null ? objectMapper.createObjectNode() : n;
        } catch (Exception ex) {
            return objectMapper.createObjectNode();
        }
    }

    private String textOf(JsonNode node) {
        if (node == null) return "";
        StringBuilder sb = new StringBuilder();
        collect(node, sb, 0);
        return sb.toString();
    }

    private void collect(JsonNode node, StringBuilder sb, int depth) {
        if (node == null || depth > 4) return;
        if (node.isTextual()) sb.append(node.asText()).append(' ');
        else if (node.isObject()) node.forEach(v -> collect(v, sb, depth + 1));
        else if (node.isArray()) node.forEach(v -> collect(v, sb, depth + 1));
    }

    public static String text(JsonNode node, String field) {
        if (node == null) return "";
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? "" : v.asText("");
    }

    public ObjectMapper objectMapper() { return objectMapper; }

    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
