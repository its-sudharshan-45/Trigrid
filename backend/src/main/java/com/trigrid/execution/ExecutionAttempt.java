package com.trigrid.execution;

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

@Entity
@Table(name = "execution_attempts", schema = "trigrid")
public class ExecutionAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "execution_id", nullable = false, updatable = false)
    private UUID executionId;

    @Column(name = "attempt_no", nullable = false)
    private int attemptNo;

    @Column(name = "triggered_by", nullable = false, length = 20)
    private String triggeredBy = "INITIAL";

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ExecutionStatus status = ExecutionStatus.PENDING;

    @Column(name = "error_code", length = 60)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_kind", length = 20)
    private FailureKind failureKind;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ExecutionAttempt() {}

    public ExecutionAttempt(UUID executionId, int attemptNo, String triggeredBy) {
        this.executionId = executionId;
        this.attemptNo = attemptNo;
        this.triggeredBy = triggeredBy == null ? "INITIAL" : triggeredBy;
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = Instant.now();
    }

    public void markRunning(Instant now) {
        this.status = ExecutionStatus.RUNNING;
        this.startedAt = now;
    }

    public void markFinished(ExecutionStatus s, String code, String msg, FailureKind kind, Instant nextRetry, Instant now) {
        this.status = s;
        this.errorCode = code;
        this.errorMessage = msg;
        this.failureKind = kind;
        this.nextRetryAt = nextRetry;
        this.finishedAt = now;
        this.durationMs = startedAt == null ? null : Math.max(0L, now.toEpochMilli() - startedAt.toEpochMilli());
    }

    public UUID getId() { return id; }
    public UUID getExecutionId() { return executionId; }
    public int getAttemptNo() { return attemptNo; }
    public String getTriggeredBy() { return triggeredBy; }
    public ExecutionStatus getStatus() { return status; }
    public String getErrorCode() { return errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public FailureKind getFailureKind() { return failureKind; }
    public Instant getNextRetryAt() { return nextRetryAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public Long getDurationMs() { return durationMs; }
    public Instant getCreatedAt() { return createdAt; }
}
