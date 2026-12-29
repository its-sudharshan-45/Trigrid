package com.trigrid.workflow;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Workflow metadata and ownership, mapped to the Flyway-managed
 * {@code trigrid.workflows} table.
 *
 * <p>Ownership is stored as the raw {@code owner_id} UUID so this module does not
 * depend on the {@code user} entity. All normal lookups must go through
 * owner-scoped repository methods.</p>
 */
@Entity
@Table(name = "workflows", schema = "trigrid")
public class Workflow {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    /** Phase 10: nullable for legacy personal workflows; backfilled by migration. */
    @Column(name = "organization_id", updatable = false)
    private UUID organizationId;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "description", columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private WorkflowStatus status = WorkflowStatus.DRAFT;

    @Column(name = "latest_version", nullable = false)
    private int latestVersion = 1;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "active_version_id")
    private WorkflowVersion activeVersion;

    @OneToMany(mappedBy = "workflow", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<WorkflowVersion> versions = new ArrayList<>();

    @OneToMany(mappedBy = "workflow", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<WorkflowTrigger> triggers = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected Workflow() {
        // Required by JPA.
    }

    public Workflow(UUID ownerId, String name, String description) {
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.name = Objects.requireNonNull(name, "name");
        this.description = description;
    }

    public Workflow(UUID ownerId, UUID organizationId, String name, String description) {
        this(ownerId, name, description);
        this.organizationId = organizationId;
    }

    public void updateDetails(String name, String description) {
        this.name = Objects.requireNonNull(name, "name");
        this.description = description;
    }

    public void addVersion(WorkflowVersion version) {
        Objects.requireNonNull(version, "version");
        if (version.getWorkflow() != this) {
            throw new IllegalArgumentException("Version does not belong to this workflow.");
        }
        if (!versions.contains(version)) {
            versions.add(version);
        }
        if (version.getVersionNumber() > latestVersion) {
            latestVersion = version.getVersionNumber();
        }
    }

    public void recordLatestVersion(int versionNumber) {
        if (versionNumber <= latestVersion) {
            throw new IllegalArgumentException("Version number must advance latestVersion.");
        }
        this.latestVersion = versionNumber;
    }

    public void activate(WorkflowVersion version) {
        this.activeVersion = Objects.requireNonNull(version, "version");
        this.status = WorkflowStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = WorkflowStatus.INACTIVE;
    }

    public void softDelete(Instant timestamp) {
        this.deletedAt = Objects.requireNonNull(timestamp, "timestamp");
        this.status = WorkflowStatus.INACTIVE;
    }

    public void addTrigger(WorkflowTrigger trigger) {
        Objects.requireNonNull(trigger, "trigger");
        if (trigger.getWorkflow() != this) {
            throw new IllegalArgumentException("Trigger does not belong to this workflow.");
        }
        if (!triggers.contains(trigger)) {
            triggers.add(trigger);
        }
    }

    public void removeTrigger(WorkflowTrigger trigger) {
        Objects.requireNonNull(trigger, "trigger");
        triggers.remove(trigger);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (status == null) {
            status = WorkflowStatus.DRAFT;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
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

    public String getDescription() {
        return description;
    }

    public WorkflowStatus getStatus() {
        return status;
    }

    public int getLatestVersion() {
        return latestVersion;
    }

    public WorkflowVersion getActiveVersion() {
        return activeVersion;
    }

    public List<WorkflowVersion> getVersions() {
        return Collections.unmodifiableList(versions);
    }

    public List<WorkflowTrigger> getTriggers() {
        return Collections.unmodifiableList(triggers);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
