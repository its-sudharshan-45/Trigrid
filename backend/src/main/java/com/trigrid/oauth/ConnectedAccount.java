package com.trigrid.oauth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Phase 8: one user's connected external account. Tokens exist only as
 * AES-256-GCM ciphertext (AAD-bound per account/purpose via
 * {@link CredentialEncryptionService} in the owning services); they are never
 * returned by any API.
 */
@Entity
@Table(name = "connected_accounts", schema = "trigrid")
public class ConnectedAccount {

    public enum Status { CONNECTED, EXPIRED, REVOKED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "organization_id")
    private UUID organizationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, length = 30)
    private OAuthProvider provider;

    @Column(name = "external_account_id", nullable = false, length = 255)
    private String externalAccountId;

    @Column(name = "external_team_id", length = 255)
    private String externalTeamId;

    @Column(name = "display_name", length = 255)
    private String displayName;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "access_token_encrypted", nullable = false, columnDefinition = "text")
    private String accessTokenEncrypted;

    @Column(name = "refresh_token_encrypted", columnDefinition = "text")
    private String refreshTokenEncrypted;

    @Column(name = "token_type", length = 30)
    private String tokenType;

    @Column(name = "granted_scopes", columnDefinition = "text")
    private String grantedScopes;

    @Column(name = "access_expires_at")
    private Instant accessExpiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.CONNECTED;

    @Column(name = "last_refreshed_at")
    private Instant lastRefreshedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ConnectedAccount() {}

    public ConnectedAccount(UUID ownerId, OAuthProvider provider, String externalAccountId,
                            String accessTokenEncryptedPlaceholder) {
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.externalAccountId = Objects.requireNonNull(externalAccountId, "externalAccountId");
        this.accessTokenEncrypted = Objects.requireNonNull(accessTokenEncryptedPlaceholder, "placeholder");
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() { updatedAt = Instant.now(); }

    public void setOrganizationId(UUID organizationId) { this.organizationId = organizationId; }

    /** AAD context for access-token ciphertext. */
    public String accessAad() { return "oauth-account:" + id + ":" + ownerId + ":access"; }
    public String refreshAad() { return "oauth-account:" + id + ":" + ownerId + ":refresh"; }

    public void applyTokens(String accessEncrypted, String refreshEncryptedOrNull, String tokenType,
                            String grantedScopes, Instant accessExpiresAt, Instant now) {
        this.accessTokenEncrypted = accessEncrypted;
        if (refreshEncryptedOrNull != null) {
            this.refreshTokenEncrypted = refreshEncryptedOrNull;
        }
        this.tokenType = tokenType;
        if (grantedScopes != null && !grantedScopes.isBlank()) {
            this.grantedScopes = grantedScopes;
        }
        this.accessExpiresAt = accessExpiresAt;
        this.status = Status.CONNECTED;
        this.lastRefreshedAt = now;
    }

    public void updateIdentity(String externalTeamId, String displayName, String email) {
        if (externalTeamId != null) this.externalTeamId = externalTeamId;
        if (displayName != null && !displayName.isBlank()) this.displayName = displayName;
        if (email != null && !email.isBlank()) this.email = email;
    }

    public void markExpired() {
        this.status = Status.EXPIRED;
        this.refreshTokenEncrypted = null;
        this.accessExpiresAt = null;
    }

    public UUID getId() { return id; }
    public UUID getOwnerId() { return ownerId; }
    public UUID getOrganizationId() { return organizationId; }
    public OAuthProvider getProvider() { return provider; }
    public String getExternalAccountId() { return externalAccountId; }
    public String getExternalTeamId() { return externalTeamId; }
    public String getDisplayName() { return displayName; }
    public String getEmail() { return email; }
    public String getAccessTokenEncrypted() { return accessTokenEncrypted; }
    public String getRefreshTokenEncrypted() { return refreshTokenEncrypted; }
    public String getTokenType() { return tokenType; }
    public String getGrantedScopes() { return grantedScopes; }
    public Instant getAccessExpiresAt() { return accessExpiresAt; }
    public Status getStatus() { return status; }
    public Instant getLastRefreshedAt() { return lastRefreshedAt; }
    public Long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
