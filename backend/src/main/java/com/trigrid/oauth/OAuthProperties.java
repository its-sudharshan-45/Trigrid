package com.trigrid.oauth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Phase 8: OAuth provider configuration. Client secrets come only from backend
 * environment variables and are never exposed through any API response.
 * A provider with blank id/secret is simply "not configured" (graceful
 * degradation, mirroring Google sign-in); the app still boots.
 */
@ConfigurationProperties(prefix = "trigrid.oauth")
public record OAuthProperties(
        String frontendBaseUrl,
        Integer stateTtlMinutes,
        Provider google,
        Provider slack,
        Provider github) {

    public OAuthProperties {
        if (stateTtlMinutes == null || stateTtlMinutes < 1) {
            stateTtlMinutes = 10;
        }
        if (google == null) google = Provider.empty();
        if (slack == null) slack = Provider.empty();
        if (github == null) github = Provider.empty();
    }

    public Provider provider(OAuthProvider p) {
        return switch (p) {
            case GOOGLE -> google;
            case SLACK -> slack;
            case GITHUB -> github;
        };
    }

    public record Provider(String clientId, String clientSecret) {
        public static Provider empty() { return new Provider("", ""); }
        public Provider {
            clientId = clientId == null ? "" : clientId.trim();
            clientSecret = clientSecret == null ? "" : clientSecret.trim();
        }
        public boolean configured() {
            return !clientId.isBlank() && !clientSecret.isBlank();
        }
        public boolean partiallyConfigured() {
            return clientId.isBlank() != clientSecret.isBlank();
        }
    }
}
