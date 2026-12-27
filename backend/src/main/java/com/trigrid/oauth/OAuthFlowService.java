package com.trigrid.oauth;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.config.TrigridProperties;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Phase 8: builds provider authorization URLs and resolves the single,
 * server-fixed redirect URI per provider (never user-supplied).
 */
@Service
public class OAuthFlowService {

    public record AuthorizeResult(String authorizationUrl, Instant expiresAt) {}

    private final OAuthProperties properties;
    private final TrigridProperties trigridProperties;
    private final OAuthStateService stateService;

    public OAuthFlowService(OAuthProperties properties, TrigridProperties trigridProperties,
                            OAuthStateService stateService) {
        this.properties = properties;
        this.trigridProperties = trigridProperties;
        this.stateService = stateService;
    }

    public boolean isConfigured(OAuthProvider provider) {
        return properties.provider(provider).configured();
    }

    public String redirectUri(OAuthProvider provider) {
        String base = trigridProperties.publicBaseUrl() == null ? "" : trigridProperties.publicBaseUrl().trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/api/oauth/callback/" + provider.key();
    }

    public String frontendBaseUrl() {
        String configured = properties.frontendBaseUrl();
        if (configured != null && !configured.isBlank()) {
            String v = configured.trim();
            while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
            return v;
        }
        if (trigridProperties.cors() != null && trigridProperties.cors().allowedOrigins() != null) {
            for (String origin : trigridProperties.cors().allowedOrigins()) {
                if (origin != null && !origin.isBlank()) {
                    String v = origin.trim();
                    while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
                    return v;
                }
            }
        }
        return "";
    }

    public AuthorizeResult authorize(UUID ownerId, OAuthProvider provider) {
        OAuthProperties.Provider cfg = properties.provider(provider);
        if (!cfg.configured()) {
            throw new TrigridException(ErrorCode.OAUTH_NOT_CONFIGURED);
        }
        String redirectUri = redirectUri(provider);
        OAuthStateService.Issued issued = stateService.issue(ownerId, provider, redirectUri);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("client_id", cfg.clientId());
        params.put("redirect_uri", redirectUri);
        params.put("response_type", "code");
        params.put("scope", provider.scopeParam());
        params.put("state", issued.rawState());
        if (issued.codeChallenge() != null) {
            params.put("code_challenge", issued.codeChallenge());
            params.put("code_challenge_method", "S256");
        }
        switch (provider) {
            case GOOGLE -> {
                params.put("access_type", "offline");
                params.put("prompt", "consent");
            }
            case GITHUB -> {
                // No extra params; PKCE above.
            }
            case SLACK -> {
                // user_scope intentionally unused: bot token via chat:write/channels:read.
            }
        }
        StringBuilder url = new StringBuilder(provider.authorizationUrl()).append('?');
        boolean first = true;
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (!first) url.append('&');
            first = false;
            url.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
               .append('=')
               .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return new AuthorizeResult(url.toString(), issued.expiresAt());
    }
}
