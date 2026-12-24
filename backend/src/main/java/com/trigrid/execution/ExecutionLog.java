package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Append-only execution log line mapped to {@code trigrid.execution_logs}.
 *
 * <p>Messages and metadata are masked by {@link ExecutionLogService} before
 * persistence.</p>
 */
@Entity
@Table(name = "execution_logs", schema = "trigrid")
public class ExecutionLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "execution_id", nullable = false, updatable = false)
    private UUID executionId;

    @Column(name = "step_id")
    private UUID stepId;

    @Enumerated(EnumType.STRING)
    @Column(name = "level", nullable = false, length = 10)
    private ExecutionLogLevel level;

    @Column(name = "message", nullable = false, columnDefinition = "text")
    private String message;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", columnDefinition = "jsonb")
    private JsonNode metadata;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ExecutionLog() {
        // Required by JPA.
    }

    public ExecutionLog(
            UUID executionId,
            UUID stepId,
            ExecutionLogLevel level,
            String message,
            JsonNode metadata,
            Instant createdAt) {
        this.executionId = executionId;
        this.stepId = stepId;
        this.level = level;
        this.message = message;
        this.metadata = metadata == null ? null : metadata.deepCopy();
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public UUID getExecutionId() {
        return executionId;
    }

    public UUID getStepId() {
        return stepId;
    }

    public ExecutionLogLevel getLevel() {
        return level;
    }

    public String getMessage() {
        return message;
    }

    public JsonNode getMetadata() {
        return metadata == null ? null : metadata.deepCopy();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
