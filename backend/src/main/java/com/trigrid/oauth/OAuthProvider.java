package com.trigrid.oauth;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Phase 8: supported OAuth 2.0 providers. Endpoints/scopes live here so the
 *  framework stays provider-agnostic and adding a provider is data, not flow code. */
public enum OAuthProvider {
    GOOGLE("google", "Google Sheets",
            "https://accounts.google.com/o/oauth2/v2/auth",
            "https://oauth2.googleapis.com/token",
            "https://oauth2.googleapis.com/revoke",
            List.of("https://www.googleapis.com/auth/spreadsheets",
                    "https://www.googleapis.com/auth/drive.readonly",
                    "openid", "email"),
            true),
    SLACK("slack", "Slack",
            "https://slack.com/oauth/v2/authorize",
            "https://slack.com/api/oauth.v2.access",
            "https://slack.com/api/auth.revoke",
            List.of("channels:read", "chat:write"),
            false),
    GITHUB("github", "GitHub",
            "https://github.com/login/oauth/authorize",
            "https://github.com/login/oauth/access_token",
            null,
            List.of("repo"),
            true);

    private final String key;
    private final String displayName;
    private final String authorizationUrl;
    private final String tokenUrl;
    private final String revokeUrl;
    private final List<String> scopes;
    private final boolean pkceSupported;

    OAuthProvider(String key, String displayName, String authorizationUrl, String tokenUrl,
                  String revokeUrl, List<String> scopes, boolean pkceSupported) {
        this.key = key;
        this.displayName = displayName;
        this.authorizationUrl = authorizationUrl;
        this.tokenUrl = tokenUrl;
        this.revokeUrl = revokeUrl;
        this.scopes = scopes;
        this.pkceSupported = pkceSupported;
    }

    public String key() { return key; }
    public String displayName() { return displayName; }
    public String authorizationUrl() { return authorizationUrl; }
    public String tokenUrl() { return tokenUrl; }
    public String revokeUrl() { return revokeUrl; }
    public List<String> scopes() { return scopes; }
    public boolean pkceSupported() { return pkceSupported; }

    /** Scope separator differs per provider in the authorize URL (Google/Slack space-or-comma tolerant; GitHub space). */
    public String scopeParam() {
        return this == SLACK ? String.join(",", scopes) : String.join(" ", scopes);
    }

    public static Optional<OAuthProvider> fromKey(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        String k = raw.trim().toLowerCase(Locale.ROOT);
        for (OAuthProvider p : values()) {
            if (p.key.equals(k)) return Optional.of(p);
        }
        return Optional.empty();
    }
}
