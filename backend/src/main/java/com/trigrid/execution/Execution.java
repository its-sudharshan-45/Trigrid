package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One workflow run, mapped to {@code trigrid.executions}.
 *
 * <p>Workflow/version references are stored as raw UUIDs so this entity does not
 * pull lazy associations across module boundaries. All status changes are
 * performed by {@link ExecutionLifecycleService} after consulting
 * {@link ExecutionStateMachine}.</p>
 */
@Entity
@Table(name = "executions", schema = "trigrid")
public class Execution {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "workflow_id", nullable = false, updatable = false)
    private UUID workflowId;

    @Column(name = "workflow_version_id", nullable = false, updatable = false)
    private UUID workflowVersionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, length = 30, updatable = false)
    private ExecutionTriggerType triggerType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ExecutionStatus status = ExecutionStatus.PENDING;

    @Column(name = "idempotency_key", length = 255, updatable = false)
    private String idempotencyKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "trigger_payload", columnDefinition = "jsonb", updatable = false)
    private JsonNode triggerPayload;

    /** Phase 7: webhook envelope (method/query/allow-listed headers); null for other triggers. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "trigger_metadata", columnDefinition = "jsonb", updatable = false)
    private JsonNode triggerMetadata;

    @Column(name = "retry_of_execution_id")
    private UUID retryOfExecutionId;

    @Column(name = "failed_node_id", length = 64)
    private String failedNodeId;

    @Column(name = "error_code", length = 60)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "locked_by", length = 100)
    private String lockedBy;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "current_attempt", nullable = false)
    private int currentAttempt = 1;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 4;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_kind", length = 20)
    private FailureKind failureKind;

    @Column(name = "cancel_requested_at")
    private Instant cancelRequestedAt;

    @Column(name = "recovery_count", nullable = false)
    private int recoveryCount = 0;

    @Column(name = "last_recovery_at")
    private Instant lastRecoveryAt;

    @Column(name = "idempotency_expires_at")
    private Instant idempotencyExpiresAt;

    /** Phase 6: parent execution when this run was started by ACTION_SUB_WORKFLOW. */
    @Column(name = "parent_execution_id")
    private UUID parentExecutionId;

    @Column(name = "parent_node_id", length = 64)
    private String parentNodeId;

    /** Phase 6: nesting depth (0 = top-level). Capped by AdvancedWorkflowProperties. */
    @Column(name = "depth", nullable = false)
    private int depth = 0;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Execution() {
        // Required by JPA.
    }

    public Execution(
            UUID workflowId,
            UUID workflowVersionId,
            ExecutionTriggerType triggerType,
            JsonNode triggerPayload,
            String idempotencyKey) {
        this.workflowId = Objects.requireNonNull(workflowId, "workflowId");
        this.workflowVersionId = Objects.requireNonNull(workflowVersionId, "workflowVersionId");
        this.triggerType = Objects.requireNonNull(triggerType, "triggerType");
        this.triggerPayload = triggerPayload == null ? null : triggerPayload.deepCopy();
        this.idempotencyKey = idempotencyKey;
        this.status = ExecutionStatus.PENDING;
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

    void changeStatus(ExecutionStatus next) {
        ExecutionStateMachine.assertTransition(this.status, next);
        this.status = Objects.requireNonNull(next, "next");
    }

    void markRunning(String workerId, Instant now) {
        changeStatus(ExecutionStatus.RUNNING);
        if (this.startedAt == null) {
            this.startedAt = now;
        }
        this.lockedBy = workerId;
        this.leaseExpiresAt = now.plusSeconds(120);
        this.nextRetryAt = null;
    }

    void markRunning(String workerId, Instant now, Instant leaseExpiresAt, int attemptNo) {
        if (this.status == ExecutionStatus.RETRYING) {
            changeStatus(ExecutionStatus.RUNNING);
        } else if (this.status == ExecutionStatus.RUNNING) {
            // lease reclaim: already RUNNING, ownership transferred by caller after expiry check
        } else {
            changeStatus(ExecutionStatus.RUNNING);
        }
        if (this.startedAt == null) this.startedAt = now;
        this.lockedBy = workerId;
        this.leaseExpiresAt = leaseExpiresAt;
        this.nextRetryAt = null;
        if (attemptNo > 0) this.currentAttempt = attemptNo;
    }

    void renewLease(Instant leaseExpiresAt) {
        this.leaseExpiresAt = leaseExpiresAt;
    }

    void markRetrying(Instant nextRetryAt, FailureKind kind, String code, String message) {
        changeStatus(ExecutionStatus.RETRYING);
        this.nextRetryAt = nextRetryAt;
        this.failureKind = kind;
        this.errorCode = code;
        this.errorMessage = message;
        this.lockedBy = null;
        this.leaseExpiresAt = null;
        this.finishedAt = null;
    }

    void recordRecovery(Instant now) {
        this.recoveryCount++;
        this.lastRecoveryAt = now;
    }

    void requestCancellation(Instant now) {
        if (this.cancelRequestedAt == null) this.cancelRequestedAt = now;
    }

    void setTriggerMetadata(JsonNode metadata) {
        this.triggerMetadata = metadata == null ? null : metadata.deepCopy();
    }

    void setRetryOfExecutionId(UUID retryOf) {
        this.retryOfExecutionId = retryOf;
    }

    void setParent(UUID parentExecutionId, String parentNodeId, int depth) {
        this.parentExecutionId = parentExecutionId;
        this.parentNodeId = parentNodeId;
        this.depth = Math.max(0, depth);
    }

    void setMaxAttempts(int max) { this.maxAttempts = Math.max(1, max); }
    void setFailureKind(FailureKind k) { this.failureKind = k; }
    void setIdempotencyExpiresAt(Instant t) { this.idempotencyExpiresAt = t; }

    void markSucceeded(Instant now) {
        changeStatus(ExecutionStatus.SUCCESS);
        finish(now);
    }

    void markFailed(String nodeId, String code, String message, Instant now) {
        changeStatus(ExecutionStatus.FAILED);
        this.failedNodeId = nodeId;
        this.errorCode = code;
        this.errorMessage = message;
        finish(now);
    }

    void markCancelled(Instant now) {
        changeStatus(ExecutionStatus.CANCELLED);
        finish(now);
    }

    private void finish(Instant now) {
        this.finishedAt = now;
        Instant base = startedAt != null ? startedAt : createdAt;
        this.durationMs = base == null ? 0L : Math.max(0L, now.toEpochMilli() - base.toEpochMilli());
        this.lockedBy = null;
        this.leaseExpiresAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkflowId() {
        return workflowId;
    }

    public UUID getWorkflowVersionId() {
        return workflowVersionId;
    }

    public ExecutionTriggerType getTriggerType() {
        return triggerType;
    }

    public ExecutionStatus getStatus() {
        return status;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public JsonNode getTriggerPayload() {
        return triggerPayload == null ? null : triggerPayload.deepCopy();
    }

    public JsonNode getTriggerMetadata() {
        return triggerMetadata == null ? null : triggerMetadata.deepCopy();
    }

    public UUID getRetryOfExecutionId() {
        return retryOfExecutionId;
    }

    public String getFailedNodeId() {
        return failedNodeId;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public String getLockedBy() {
        return lockedBy;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public Long getDurationMs() {
        return durationMs;
    }

    public long getRowVersion() {
        return rowVersion;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public int getCurrentAttempt() { return currentAttempt; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getNextRetryAt() { return nextRetryAt; }
    public FailureKind getFailureKind() { return failureKind; }
    public Instant getCancelRequestedAt() { return cancelRequestedAt; }
    public int getRecoveryCount() { return recoveryCount; }
    public Instant getLastRecoveryAt() { return lastRecoveryAt; }
    public Instant getIdempotencyExpiresAt() { return idempotencyExpiresAt; }
    public UUID getParentExecutionId() { return parentExecutionId; }
    public String getParentNodeId() { return parentNodeId; }
    public int getDepth() { return depth; }

    public static JsonNode emptyPayload() {
        return JsonNodeFactory.instance.objectNode();
    }
}
