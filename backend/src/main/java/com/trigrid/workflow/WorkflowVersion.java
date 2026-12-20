package com.trigrid.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Immutable snapshot of a workflow definition, mapped to
 * {@code trigrid.workflow_versions}.
 *
 * <p>Rows are append-only: editing a workflow inserts a new version. There are no
 * public setters and every mapped column except the generated identifier is marked
 * {@code updatable = false}.</p>
 */
@Entity
@Table(name = "workflow_versions", schema = "trigrid")
public class WorkflowVersion {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workflow_id", nullable = false, updatable = false)
    private Workflow workflow;

    @Column(name = "version_number", nullable = false, updatable = false)
    private int versionNumber;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "definition", nullable = false, updatable = false, columnDefinition = "jsonb")
    private JsonNode definition;

    @Column(name = "schema_version", nullable = false, updatable = false)
    private int schemaVersion;

    @Column(name = "change_note", length = 255, updatable = false)
    private String changeNote;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected WorkflowVersion() {
        // Required by JPA.
    }

    public WorkflowVersion(
            Workflow workflow,
            int versionNumber,
            JsonNode definition,
            String changeNote,
            UUID createdBy) {
        this(workflow, versionNumber, definition, CURRENT_SCHEMA_VERSION, changeNote, createdBy);
    }

    public WorkflowVersion(
            Workflow workflow,
            int versionNumber,
            JsonNode definition,
            int schemaVersion,
            String changeNote,
            UUID createdBy) {
        if (versionNumber < 1) {
            throw new IllegalArgumentException("versionNumber must be at least 1.");
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be at least 1.");
        }
        this.workflow = Objects.requireNonNull(workflow, "workflow");
        this.versionNumber = versionNumber;
        this.definition = Objects.requireNonNull(definition, "definition").deepCopy();
        this.schemaVersion = schemaVersion;
        this.changeNote = changeNote;
        this.createdBy = Objects.requireNonNull(createdBy, "createdBy");
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Workflow getWorkflow() {
        return workflow;
    }

    public int getVersionNumber() {
        return versionNumber;
    }

    public JsonNode getDefinition() {
        return definition;
    }

    public int getSchemaVersion() {
        return schemaVersion;
    }

    public String getChangeNote() {
        return changeNote;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
