package com.trigrid.execution;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owns execution/step attempt-history rows (Phase 5). Separate from lifecycle transitions. */
@Slf4j
@Service
public class AttemptHistoryService {

    private final ExecutionAttemptRepository executionAttempts;
    private final StepAttemptRepository stepAttempts;
    private final Clock clock;

    public AttemptHistoryService(
            ExecutionAttemptRepository executionAttempts,
            StepAttemptRepository stepAttempts,
            Clock clock) {
        this.executionAttempts = Objects.requireNonNull(executionAttempts);
        this.stepAttempts = Objects.requireNonNull(stepAttempts);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public ExecutionAttempt startExecutionAttempt(UUID executionId, int attemptNo, String triggeredBy) {
        return executionAttempts.findByExecutionIdAndAttemptNo(executionId, attemptNo)
                .orElseGet(() -> {
                    ExecutionAttempt a = new ExecutionAttempt(executionId, attemptNo, triggeredBy);
                    a.markRunning(clock.instant());
                    return executionAttempts.save(a);
                });
    }

    @Transactional
    public void finishExecutionAttempt(
            UUID executionId, int attemptNo, ExecutionStatus status,
            String code, String message, FailureKind kind, Instant nextRetryAt) {
        executionAttempts.findByExecutionIdAndAttemptNo(executionId, attemptNo).ifPresent(a -> {
            a.markFinished(status, code, message, kind, nextRetryAt, clock.instant());
            executionAttempts.save(a);
        });
    }

    @Transactional
    public StepAttempt startStepAttempt(UUID executionId, UUID stepId, String nodeId, int attemptNo) {
        StepAttempt a = new StepAttempt(executionId, stepId, nodeId, attemptNo, clock.instant());
        return stepAttempts.save(a);
    }

    @Transactional
    public void finishStepAttempt(
            UUID executionId, String nodeId, int attemptNo, StepStatus status,
            String code, String message, FailureKind kind, boolean uncertain) {
        finishStepAttempt(executionId, null, nodeId, attemptNo, status, code, message, kind, uncertain);
    }

    /** Phase 6: finish the attempt row of a specific step (loop iterations share nodeId). */
    @Transactional
    public void finishStepAttempt(
            UUID executionId, UUID stepId, String nodeId, int attemptNo, StepStatus status,
            String code, String message, FailureKind kind, boolean uncertain) {
        List<StepAttempt> all = stepAttempts.findByExecutionIdAndNodeIdOrderByAttemptNoAsc(executionId, nodeId);
        all.stream()
                .filter(a -> a.getStatus() == StepStatus.RUNNING
                        && a.getAttemptNo() == attemptNo
                        && (stepId == null || stepId.equals(a.getStepId())))
                .findFirst()
                .ifPresent(a -> {
                    a.markFinished(status, code, message, kind, uncertain, clock.instant());
                    stepAttempts.save(a);
                });
    }

    @Transactional
    public void markStepAttemptsUncertain(UUID executionId, String nodeId) {
        Instant now = clock.instant();
        for (StepAttempt a : stepAttempts.findByExecutionIdAndNodeIdOrderByAttemptNoAsc(executionId, nodeId)) {
            if (a.getStatus() == StepStatus.RUNNING) {
                a.markFinished(StepStatus.FAILED, "UNCERTAIN_OUTCOME", "Outcome uncertain after lease expiry", FailureKind.UNKNOWN, true, now);
                stepAttempts.save(a);
            }
        }
    }

    @Transactional(readOnly = true)
    public List<ExecutionAttempt> executionAttempts(UUID executionId) {
        return executionAttempts.findByExecutionIdOrderByAttemptNoAsc(executionId);
    }

    @Transactional(readOnly = true)
    public List<StepAttempt> stepAttempts(UUID executionId) {
        return stepAttempts.findByExecutionIdOrderByCreatedAtAsc(executionId);
    }
}
