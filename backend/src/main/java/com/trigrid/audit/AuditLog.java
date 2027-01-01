package com.trigrid.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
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
import java.util.UUID;

/**
 * Phase 11: one append-only audit event mapped to {@code trigrid.audit_logs}.
 *
 * <p>Rows are never updated or deleted by the application (there is no
 * mutating endpoint); actor identity is snapshotted at write time so display
 * survives membership removal, and resource references are raw UUIDs so
 * history survives resource deletion. {@code organizationId} becomes null
 * (FK {@code ON DELETE SET NULL}) if the organization itself is deleted.</p>
 */
@Entity
@Table(name = "audit_logs", schema = "trigrid")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false)
    private UUID id;

    @Column(name = "organization_id", updatable = false)
    private UUID organizationId;

    @Column(name = "actor_id", updatable = false)
    private UUID actorId;

    @Column(name = "actor_email", length = 255, updatable = false)
    private String actorEmail;

    @Column(name = "actor_display_name", length = 255, updatable = false)
    private String actorDisplayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 60, updatable = false)
    private AuditActionType actionType;

    @Enumerated(EnumType.STRING)
    @Column(name = "resource_type", nullable = false, length = 60, updatable = false)
    private AuditResourceType resourceType;

    @Column(name = "resource_id", updatable = false)
    private UUID resourceId;

    @Column(name = "resource_name", length = 255, updatable = false)
    private String resourceName;

    @Column(name = "description", nullable = false, length = 500, updatable = false)
    private String description;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "metadata", columnDefinition = "jsonb", updatable = false)
    private JsonNode metadata;

    @Column(name = "request_id", length = 64, updatable = false)
    private String requestId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditLog() {
        // Required by JPA.
    }

    public AuditLog(
            UUID organizationId,
            UUID actorId,
            String actorEmail,
            String actorDisplayName,
            AuditActionType actionType,
            AuditResourceType resourceType,
            UUID resourceId,
            String resourceName,
            String description,
            JsonNode metadata,
            String requestId,
            Instant createdAt) {
        this.organizationId = organizationId;
        this.actorId = actorId;
        this.actorEmail = actorEmail;
        this.actorDisplayName = actorDisplayName;
        this.actionType = actionType;
        this.resourceType = resourceType;
        this.resourceId = resourceId;
        this.resourceName = resourceName;
        this.description = description;
        this.metadata = metadata == null ? null : metadata.deepCopy();
        this.requestId = requestId;
        this.createdAt = createdAt;
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getActorId() { return actorId; }
    public String getActorEmail() { return actorEmail; }
    public String getActorDisplayName() { return actorDisplayName; }
    public AuditActionType getActionType() { return actionType; }
    public AuditResourceType getResourceType() { return resourceType; }
    public UUID getResourceId() { return resourceId; }
    public String getResourceName() { return resourceName; }
    public String getDescription() { return description; }
    public JsonNode getMetadata() { return metadata == null ? null : metadata.deepCopy(); }
    public String getRequestId() { return requestId; }
    public Instant getCreatedAt() { return createdAt; }
}
