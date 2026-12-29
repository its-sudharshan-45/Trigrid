package com.trigrid.integration;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * External service configuration mapped to {@code trigrid.integrations}.
 * Non-secret settings live in {@code config}; the optional secret lives in the
 * referenced {@link Credential} row.
 */
@Entity
@Table(name = "integrations", schema = "trigrid")
public class Integration {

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
    private IntegrationType type;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config", nullable = false, columnDefinition = "jsonb")
    private JsonNode config;

    @Column(name = "credential_id")
    private UUID credentialId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private IntegrationStatus status = IntegrationStatus.ACTIVE;

    @Column(name = "last_tested_at")
    private Instant lastTestedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Integration() {
        // Required by JPA.
    }

    public Integration(
            UUID ownerId, String name, IntegrationType type, JsonNode config, UUID credentialId) {
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.name = Objects.requireNonNull(name, "name");
        this.type = Objects.requireNonNull(type, "type");
        this.config = Objects.requireNonNull(config, "config").deepCopy();
        this.credentialId = credentialId;
        this.status = IntegrationStatus.ACTIVE;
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

    public Integration(UUID ownerId, UUID organizationId, String name, IntegrationType type, JsonNode config, UUID credentialId) {
        this(ownerId, name, type, config, credentialId);
        this.organizationId = organizationId;
    }

    public void updateDetails(String name, IntegrationType type, JsonNode config, UUID credentialId) {
        this.name = Objects.requireNonNull(name, "name");
        this.type = Objects.requireNonNull(type, "type");
        this.config = Objects.requireNonNull(config, "config").deepCopy();
        this.credentialId = credentialId;
    }

    public void updateCredentialId(UUID credentialId) {
        this.credentialId = credentialId;
    }

    public void updateStatus(IntegrationStatus status) {
        this.status = Objects.requireNonNull(status, "status");
    }

    public void markTested(Instant instant) {
        this.lastTestedAt = instant;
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

    public IntegrationType getType() {
        return type;
    }

    public JsonNode getConfig() {
        return config == null ? null : config.deepCopy();
    }

    public UUID getCredentialId() {
        return credentialId;
    }

    public IntegrationStatus getStatus() {
        return status;
    }

    public Instant getLastTestedAt() {
        return lastTestedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
