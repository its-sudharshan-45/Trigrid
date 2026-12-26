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
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Per-node execution record mapped to {@code trigrid.execution_steps}.
 *
 * <p>Stored inputs and outputs are already masked and size-limited by
 * {@link ExecutionStepService}.</p>
 */
@Entity
@Table(name = "execution_steps", schema = "trigrid")
public class ExecutionStep {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "execution_id", nullable = false, updatable = false)
    private UUID executionId;

    @Column(name = "node_id", nullable = false, length = 64, updatable = false)
    private String nodeId;

    @Column(name = "node_type", nullable = false, length = 40, updatable = false)
    private String nodeType;

    @Column(name = "node_name", length = 150)
    private String nodeName;

    @Column(name = "sequence_no", nullable = false)
    private int sequenceNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private StepStatus status = StepStatus.PENDING;

    @Column(name = "attempt", nullable = false)
    private int attempt;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 1;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input", columnDefinition = "jsonb")
    private JsonNode input;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "output", columnDefinition = "jsonb")
    private JsonNode output;

    @Column(name = "error_code", length = 60)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "resume_at")
    private Instant resumeAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_kind", length = 20)
    private FailureKind failureKind;

    @Column(name = "operation_key", length = 255)
    private String operationKey;

    @Column(name = "outcome_uncertain", nullable = false)
    private boolean outcomeUncertain;

    /** Phase 6: distinguishes loop iterations / nested invocations of the same node. Empty for ordinary steps. */
    @Column(name = "invocation_key", length = 120, nullable = false)
    private String invocationKey = "";

    /** Phase 6: parallel branch identity (e.g. "parallel_1:branch-0"), null outside parallel branches. */
    @Column(name = "branch_key", length = 120)
    private String branchKey;

    protected ExecutionStep() {
        // Required by JPA.
    }

    public ExecutionStep(
            UUID executionId,
            String nodeId,
            String nodeType,
            String nodeName,
            int sequenceNo) {
        this.executionId = Objects.requireNonNull(executionId, "executionId");
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId");
        this.nodeType = Objects.requireNonNull(nodeType, "nodeType");
        this.nodeName = nodeName;
        this.sequenceNo = sequenceNo;
    }

    void markRunning(JsonNode storedInput, Instant now) {
        this.status = StepStatus.RUNNING;
        this.attempt = this.attempt + 1;
        this.input = storedInput == null ? null : storedInput.deepCopy();
        this.startedAt = now;
        this.finishedAt = null;
        this.durationMs = null;
        this.errorCode = null;
        this.errorMessage = null;
        this.failureKind = null;
        this.resumeAt = null;
        this.outcomeUncertain = false;
    }

    void markRetrying(String code, String message, FailureKind kind, Instant resumeAt, Instant now) {
        this.status = StepStatus.RETRYING;
        this.errorCode = code;
        this.errorMessage = message;
        this.failureKind = kind;
        this.resumeAt = resumeAt;
        this.finishedAt = now;
        this.durationMs = elapsedMs(now);
    }

    void markFailed(String code, String message, FailureKind kind, Instant now) {
        this.status = StepStatus.FAILED;
        this.errorCode = code;
        this.errorMessage = message;
        this.failureKind = kind;
        this.finishedAt = now;
        this.durationMs = elapsedMs(now);
    }

    void markUncertain(Instant now) {
        this.outcomeUncertain = true;
        this.finishedAt = now;
    }

    void setMaxAttempts(int max) { this.maxAttempts = Math.max(1, max); }
    void setOperationKey(String k) { this.operationKey = k; }
    void setInvocationKey(String k) { this.invocationKey = k == null ? "" : k; }
    void setBranchKey(String k) { this.branchKey = k; }

    void markSucceeded(JsonNode storedOutput, Instant now) {
        this.status = StepStatus.SUCCESS;
        this.output = storedOutput == null ? null : storedOutput.deepCopy();
        this.finishedAt = now;
        this.durationMs = elapsedMs(now);
        this.errorCode = null;
        this.errorMessage = null;
    }

    void markFailed(String code, String message, Instant now) {
        this.status = StepStatus.FAILED;
        this.errorCode = code;
        this.errorMessage = message;
        this.finishedAt = now;
        this.durationMs = elapsedMs(now);
    }

    void markSkipped(JsonNode storedInput, Instant now) {
        if (this.status.isTerminal()) {
            return;
        }
        this.status = StepStatus.SKIPPED;
        if (this.input == null && storedInput != null) {
            this.input = storedInput.deepCopy();
        }
        this.finishedAt = now;
        this.durationMs = 0L;
    }

    private long elapsedMs(Instant now) {
        return startedAt == null ? 0L : Math.max(0L, now.toEpochMilli() - startedAt.toEpochMilli());
    }

    public UUID getId() {
        return id;
    }

    public UUID getExecutionId() {
        return executionId;
    }

    public String getNodeId() {
        return nodeId;
    }

    public String getNodeType() {
        return nodeType;
    }

    public String getNodeName() {
        return nodeName;
    }

    public int getSequenceNo() {
        return sequenceNo;
    }

    public StepStatus getStatus() {
        return status;
    }

    public int getAttempt() {
        return attempt;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public JsonNode getInput() {
        return input == null ? null : input.deepCopy();
    }

    public JsonNode getOutput() {
        return output == null ? null : output.deepCopy();
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getResumeAt() {
        return resumeAt;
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

    public FailureKind getFailureKind() { return failureKind; }
    public String getOperationKey() { return operationKey; }
    public boolean isOutcomeUncertain() { return outcomeUncertain; }
    public String getInvocationKey() { return invocationKey == null ? "" : invocationKey; }
    public String getBranchKey() { return branchKey; }
}
