package com.trigrid.oauth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.http.HttpRequestData;
import com.trigrid.action.http.HttpResponseData;
import com.trigrid.action.http.HttpTransport;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Phase 8: OAuth token/identity calls over the SSRF-safe {@link HttpTransport}
 * (fixed provider hosts only). Response bodies are parsed but never logged;
 * error mapping distinguishes permanent auth failures from transient ones.
 */
@Slf4j
@Component
public class HttpOAuthProviderClient implements OAuthProviderClient {

    private static final int TIMEOUT_MS = 10_000;

    private final HttpTransport transport;
    private final ObjectMapper objectMapper;
    private final OAuthProperties properties;

    public HttpOAuthProviderClient(HttpTransport transport, ObjectMapper objectMapper, OAuthProperties properties) {
        this.transport = transport;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Override
    public TokenResponse exchangeCode(OAuthProvider provider, String code, String codeVerifier, String redirectUri) {
        OAuthProperties.Provider cfg = requireConfigured(provider);
        Map<String, String> form = new LinkedHashMap<>();
        Map<String, String> json = Map.of();
        if (provider == OAuthProvider.GITHUB) {
            Map<String, String> body = new LinkedHashMap<>();
            body.put("client_id", cfg.clientId());
            body.put("client_secret", cfg.clientSecret());
            body.put("code", code);
            if (redirectUri != null) body.put("redirect_uri", redirectUri);
            if (codeVerifier != null) body.put("code_verifier", codeVerifier);
            return parseToken(provider, sendJson(provider.tokenUrl(), body, githubHeaders()));
        }
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("client_id", cfg.clientId());
        form.put("client_secret", cfg.clientSecret());
        if (redirectUri != null) form.put("redirect_uri", redirectUri);
        if (codeVerifier != null) form.put("code_verifier", codeVerifier);
        return parseToken(provider, sendForm(provider.tokenUrl(), form));
    }

    @Override
    public TokenResponse refresh(OAuthProvider provider, String refreshToken) {
        OAuthProperties.Provider cfg = requireConfigured(provider);
        if (provider == OAuthProvider.GITHUB) {
            Map<String, String> body = new LinkedHashMap<>();
            body.put("client_id", cfg.clientId());
            body.put("client_secret", cfg.clientSecret());
            body.put("grant_type", "refresh_token");
            body.put("refresh_token", refreshToken);
            return parseToken(provider, sendJson(provider.tokenUrl(), body, githubHeaders()));
        }
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "refresh_token");
        form.put("refresh_token", refreshToken);
        form.put("client_id", cfg.clientId());
        form.put("client_secret", cfg.clientSecret());
        return parseToken(provider, sendForm(provider.tokenUrl(), form));
    }

    @Override
    public void revoke(OAuthProvider provider, String accessToken) {
        try {
            OAuthProperties.Provider cfg = properties.provider(provider);
            if (!cfg.configured() || accessToken == null || accessToken.isBlank()) return;
            switch (provider) {
                case GOOGLE -> {
                    Map<String, String> form = Map.of("token", accessToken);
                    sendForm(provider.revokeUrl(), form);
                }
                case SLACK -> {
                    Map<String, String> form = new LinkedHashMap<>();
                    form.put("token", accessToken);
                    form.put("client_id", cfg.clientId());
                    form.put("client_secret", cfg.clientSecret());
                    sendForm(provider.revokeUrl(), form);
                }
                case GITHUB -> {
                    String url = "https://api.github.com/applications/" + cfg.clientId() + "/token";
                    Map<String, String> headers = githubHeaders();
                    headers.put("Authorization", "Basic " + Base64.getEncoder()
                            .encodeToString((cfg.clientId() + ":" + cfg.clientSecret()).getBytes(StandardCharsets.UTF_8)));
                    transport.send(new HttpRequestData("DELETE", url, headers,
                            objectMapper.writeValueAsBytes(Map.of("access_token", accessToken)), TIMEOUT_MS));
                }
            }
        } catch (Exception ex) {
            // Best-effort revocation: local disconnect proceeds regardless.
            log.warn("OAuth revoke failed provider={} errorType={}", provider, ex.getClass().getSimpleName());
        }
    }

    @Override
    public ExternalIdentity fetchIdentity(OAuthProvider provider, String accessToken) {
        return switch (provider) {
            case GOOGLE -> {
                JsonNode node = sendGet("https://openidconnect.googleapis.com/v1/userinfo", accessToken, Map.of());
                yield new ExternalIdentity(text(node, "sub"), null, text(node, "name"), text(node, "email"));
            }
            case SLACK -> {
                JsonNode node = sendPostEmpty("https://slack.com/api/auth.test", accessToken);
                String team = text(node, "team_id");
                String user = text(node, "user_id");
                yield new ExternalIdentity(team + ":" + user, team, text(node, "user"), null);
            }
            case GITHUB -> {
                JsonNode node = sendGet("https://api.github.com/user", accessToken, githubHeaders());
                String login = text(node, "login");
                yield new ExternalIdentity(text(node, "id"), null,
                        blankToNull(text(node, "name")) != null ? text(node, "name") : login, text(node, "email"));
            }
        };
    }

    // --- transport helpers -------------------------------------------------

    private OAuthProperties.Provider requireConfigured(OAuthProvider provider) {
        OAuthProperties.Provider cfg = properties.provider(provider);
        if (!cfg.configured()) {
            throw new OAuthProviderException(OAuthProviderException.Kind.INVALID_CLIENT, null,
                    "OAuth provider is not configured.");
        }
        return cfg;
    }

    private Map<String, String> githubHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/vnd.github+json");
        h.put("X-GitHub-Api-Version", "2022-11-28");
        h.put("User-Agent", "Trigrid-OAuth");
        return h;
    }

    private JsonNode sendGet(String url, String bearer, Map<String, String> extra) {
        Map<String, String> headers = new LinkedHashMap<>(extra);
        if (bearer != null) headers.put("Authorization", "Bearer " + bearer);
        return handle(providerFor(url), transport.send(new HttpRequestData("GET", url, headers, null, TIMEOUT_MS)));
    }

    private JsonNode sendPostEmpty(String url, String bearer) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + bearer);
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        return handle(OAuthProvider.SLACK,
                transport.send(new HttpRequestData("POST", url, headers, new byte[0], TIMEOUT_MS)));
    }

    private JsonNode sendForm(String url, Map<String, String> form) {
        StringBuilder sb = new StringBuilder();
        form.forEach((k, v) -> {
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(k, StandardCharsets.UTF_8)).append('=')
              .append(URLEncoder.encode(v, StandardCharsets.UTF_8));
        });
        Map<String, String> headers = Map.of("Content-Type", "application/x-www-form-urlencoded");
        return handle(providerFor(url), transport.send(
                new HttpRequestData("POST", url, headers, sb.toString().getBytes(StandardCharsets.UTF_8), TIMEOUT_MS)));
    }

    private JsonNode sendJson(String url, Map<String, String> body, Map<String, String> headers) {
        try {
            return handle(OAuthProvider.GITHUB, transport.send(new HttpRequestData("POST", url, headers,
                    objectMapper.writeValueAsBytes(body), TIMEOUT_MS)));
        } catch (OAuthProviderException ex) {
            throw ex;
        } catch (com.trigrid.action.RetryableActionException | com.trigrid.action.NonRetryableActionException ex) {
            throw ex;
        } catch (Exception ex) {
            throw transientError(null);
        }
    }

    private JsonNode handle(OAuthProvider provider, HttpResponseData resp) {
        JsonNode node = parse(resp);
        int status = resp.status();
        String errorText = firstText(node, "error", "error_description", "message");
        if (status >= 200 && status < 300) {
            if (provider == OAuthProvider.SLACK && node != null && node.has("ok") && !node.path("ok").asBoolean()) {
                throw mapError(provider, status, text(node, "error"));
            }
            if (provider == OAuthProvider.GITHUB && node != null && node.has("error")) {
                throw mapError(provider, status, text(node, "error"));
            }
            return node;
        }
        throw mapError(provider, status, errorText);
    }

    private OAuthProviderException mapError(OAuthProvider provider, int status, String errorText) {
        String e = errorText == null ? "" : errorText.toLowerCase(java.util.Locale.ROOT);
        if (status == 429) {
            return new OAuthProviderException(OAuthProviderException.Kind.RATE_LIMITED, status,
                    "OAuth provider rate limited the request.");
        }
        if (status >= 500) {
            return new OAuthProviderException(OAuthProviderException.Kind.TRANSIENT, status,
                    "OAuth provider is temporarily unavailable.");
        }
        if (e.contains("invalid_grant") || e.contains("bad_refresh_token")
                || e.contains("refresh_token_expired") || e.contains("token_revoked") || e.contains("invalid_auth")) {
            return new OAuthProviderException(OAuthProviderException.Kind.INVALID_GRANT, status,
                    "OAuth grant is no longer valid.");
        }
        if (e.contains("invalid_client") || e.contains("client_secret") || e.contains("unauthorized_client")) {
            return new OAuthProviderException(OAuthProviderException.Kind.INVALID_CLIENT, status,
                    "OAuth client configuration is invalid.");
        }
        if (status == 401 || e.contains("invalid_code") || e.contains("bad_verification_code")) {
            return new OAuthProviderException(OAuthProviderException.Kind.AUTHORIZATION_FAILED, status,
                    "OAuth authorization failed.");
        }
        return new OAuthProviderException(OAuthProviderException.Kind.REJECTED, status,
                "OAuth provider rejected the request.");
    }

    private OAuthProviderException transientError(Integer status) {
        return new OAuthProviderException(OAuthProviderException.Kind.TRANSIENT, status,
                "OAuth provider is temporarily unavailable.");
    }

    private TokenResponse parseToken(OAuthProvider provider, JsonNode node) {
        if (node == null || text(node, "access_token").isBlank()) {
            throw new OAuthProviderException(OAuthProviderException.Kind.REJECTED, null,
                    "OAuth provider did not return an access token.");
        }
        Long expires = node.hasNonNull("expires_in") ? node.path("expires_in").asLong() : null;
        String scopes = text(node, "scope");
        if (scopes.isBlank()) scopes = text(node, "scopes");
        return new TokenResponse(text(node, "access_token"), blankToNull(text(node, "refresh_token")),
                expires, blankToNull(text(node, "token_type")), blankToNull(scopes));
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

    private OAuthProvider providerFor(String url) {
        if (url.contains("googleapis")) return OAuthProvider.GOOGLE;
        if (url.contains("slack.com")) return OAuthProvider.SLACK;
        return OAuthProvider.GITHUB;
    }

    private static String text(JsonNode node, String field) {
        if (node == null) return "";
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) return "";
        return v.isTextual() ? v.asText() : v.asText("");
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String f : fields) {
            String t = text(node, f);
            if (!t.isBlank()) return t;
        }
        return null;
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s; }
}
