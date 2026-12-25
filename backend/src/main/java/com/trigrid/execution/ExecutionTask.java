package com.trigrid.execution;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "execution_tasks", schema = "trigrid")
public class ExecutionTask {

    public enum TaskType { EXECUTE, RETRY }
    public enum TaskStatus { PENDING, CLAIMED, DONE, FAILED, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "execution_id", nullable = false, updatable = false)
    private UUID executionId;

    @Column(name = "task_type", nullable = false, length = 20)
    private String taskType = TaskType.EXECUTE.name();

    @Column(name = "status", nullable = false, length = 20)
    private String status = TaskStatus.PENDING.name();

    @Column(name = "scheduled_for", nullable = false)
    private Instant scheduledFor;

    @Column(name = "claimed_by", length = 100)
    private String claimedBy;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "attempt_no", nullable = false)
    private int attemptNo = 1;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected ExecutionTask() {}

    public ExecutionTask(UUID executionId, TaskType type, Instant scheduledFor, int attemptNo) {
        this.executionId = executionId;
        this.taskType = type.name();
        this.scheduledFor = scheduledFor;
        this.attemptNo = attemptNo;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
        if (scheduledFor == null) scheduledFor = now;
    }

    @PreUpdate
    void onUpdate() { updatedAt = Instant.now(); }

    public void markClaimed(String worker, Instant lease, Instant now) {
        this.status = TaskStatus.CLAIMED.name();
        this.claimedBy = worker;
        this.leaseExpiresAt = lease;
        this.claimedAt = now;
    }

    public void markDone(Instant now) {
        this.status = TaskStatus.DONE.name();
        this.completedAt = now;
    }

    public void markFailed(String error, Instant now) {
        this.status = TaskStatus.FAILED.name();
        this.lastError = error;
        this.completedAt = now;
    }

    public void reschedule(Instant when) {
        this.status = TaskStatus.PENDING.name();
        this.scheduledFor = when;
        this.claimedBy = null;
        this.leaseExpiresAt = null;
    }

    public UUID getId() { return id; }
    public UUID getExecutionId() { return executionId; }
    public String getTaskType() { return taskType; }
    public String getStatus() { return status; }
    public Instant getScheduledFor() { return scheduledFor; }
    public String getClaimedBy() { return claimedBy; }
    public Instant getLeaseExpiresAt() { return leaseExpiresAt; }
    public int getAttemptNo() { return attemptNo; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getClaimedAt() { return claimedAt; }
    public Instant getCompletedAt() { return completedAt; }
}
