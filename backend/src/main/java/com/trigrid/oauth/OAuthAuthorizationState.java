package com.trigrid.oauth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Phase 8: single-use OAuth authorization state. Only the SHA-256 hash of the
 * raw state is stored; the PKCE verifier is AES-GCM encrypted (AAD-bound).
 */
@Entity
@Table(name = "oauth_authorization_states", schema = "trigrid")
public class OAuthAuthorizationState {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, length = 30)
    private OAuthProvider provider;

    @Column(name = "state_hash", nullable = false, unique = true, length = 64)
    private String stateHash;

    @Column(name = "code_verifier_encrypted", columnDefinition = "text")
    private String codeVerifierEncrypted;

    @Column(name = "redirect_uri", nullable = false, length = 500)
    private String redirectUri;

    @Column(name = "scopes", columnDefinition = "text")
    private String scopes;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected OAuthAuthorizationState() {}

    public OAuthAuthorizationState(UUID ownerId, OAuthProvider provider, String stateHash,
                                   String redirectUri, String scopes, Instant expiresAt) {
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.stateHash = Objects.requireNonNull(stateHash, "stateHash");
        this.redirectUri = Objects.requireNonNull(redirectUri, "redirectUri");
        this.scopes = scopes;
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
    }

    @PrePersist
    void onCreate() { if (createdAt == null) createdAt = Instant.now(); }

    public String verifierAad() { return "oauth-state:" + id; }

    public void setCodeVerifierEncrypted(String encrypted) { this.codeVerifierEncrypted = encrypted; }

    public UUID getId() { return id; }
    public UUID getOwnerId() { return ownerId; }
    public OAuthProvider getProvider() { return provider; }
    public String getStateHash() { return stateHash; }
    public String getCodeVerifierEncrypted() { return codeVerifierEncrypted; }
    public String getRedirectUri() { return redirectUri; }
    public String getScopes() { return scopes; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getConsumedAt() { return consumedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
