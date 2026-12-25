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
@Table(name = "step_attempts", schema = "trigrid")
public class StepAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "execution_id", nullable = false, updatable = false)
    private UUID executionId;

    @Column(name = "step_id")
    private UUID stepId;

    @Column(name = "node_id", nullable = false, length = 64)
    private String nodeId;

    @Column(name = "attempt_no", nullable = false)
    private int attemptNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private StepStatus status = StepStatus.RUNNING;

    @Column(name = "error_code", length = 60)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_kind", length = 20)
    private FailureKind failureKind;

    @Column(name = "outcome_uncertain", nullable = false)
    private boolean outcomeUncertain;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected StepAttempt() {}

    public StepAttempt(UUID executionId, UUID stepId, String nodeId, int attemptNo, Instant startedAt) {
        this.executionId = executionId;
        this.stepId = stepId;
        this.nodeId = nodeId;
        this.attemptNo = attemptNo;
        this.startedAt = startedAt;
        this.status = StepStatus.RUNNING;
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = Instant.now();
    }

    public void markFinished(StepStatus s, String code, String msg, FailureKind kind, boolean uncertain, Instant now) {
        this.status = s;
        this.errorCode = code;
        this.errorMessage = msg;
        this.failureKind = kind;
        this.outcomeUncertain = uncertain;
        this.finishedAt = now;
        this.durationMs = startedAt == null ? null : Math.max(0L, now.toEpochMilli() - startedAt.toEpochMilli());
    }

    public UUID getId() { return id; }
    public UUID getExecutionId() { return executionId; }
    public UUID getStepId() { return stepId; }
    public String getNodeId() { return nodeId; }
    public int getAttemptNo() { return attemptNo; }
    public StepStatus getStatus() { return status; }
    public String getErrorCode() { return errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public FailureKind getFailureKind() { return failureKind; }
    public boolean isOutcomeUncertain() { return outcomeUncertain; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public Long getDurationMs() { return durationMs; }
    public Instant getCreatedAt() { return createdAt; }
}
