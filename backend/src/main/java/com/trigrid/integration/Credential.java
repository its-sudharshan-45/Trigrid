package com.trigrid.integration;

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
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Encrypted secret mapped to {@code trigrid.credentials}.
 *
 * <p>{@code secretEncrypted} is Base64({@code iv || ciphertext || tag}) from
 * AES-256-GCM; plaintext secrets are never stored or logged.</p>
 */
@Entity
@Table(name = "credentials", schema = "trigrid")
public class Credential {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "organization_id", updatable = false)
    private UUID organizationId;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 30)
    private CredentialType type;

    @Column(name = "secret_encrypted", nullable = false, columnDefinition = "text")
    private String secretEncrypted;

    @Column(name = "key_version", nullable = false)
    private short keyVersion = 1;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Credential() {
        // Required by JPA.
    }

    public Credential(UUID ownerId, UUID organizationId, String name, CredentialType type, String placeholderEncrypted) {
        this(ownerId, name, type, placeholderEncrypted);
        this.organizationId = organizationId;
    }

    public Credential(UUID ownerId, String name, CredentialType type, String placeholderEncrypted) {
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.name = Objects.requireNonNull(name, "name");
        this.type = Objects.requireNonNull(type, "type");
        this.secretEncrypted = Objects.requireNonNull(placeholderEncrypted, "placeholderEncrypted");
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void updateEncryptedSecret(String secretEncrypted, int keyVersion) {
        this.secretEncrypted = Objects.requireNonNull(secretEncrypted, "secretEncrypted");
        this.keyVersion = (short) keyVersion;
    }

    public void updateType(CredentialType type) {
        this.type = Objects.requireNonNull(type, "type");
    }

    public UUID getId() {
        return id;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public String getName() {
        return name;
    }

    public CredentialType getType() {
        return type;
    }

    public String getSecretEncrypted() {
        return secretEncrypted;
    }

    public short getKeyVersion() {
        return keyVersion;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
