package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.validation.NodeSpecRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

/**
 * Crash recovery. Never blindly restarts every RUNNING row: expired-lease
 * executions whose in-flight step may have had an uncertain external outcome
 * (e.g. email send with no provider idempotency) are failed terminally for
 * manual re-execution; safe-to-replay types are rescheduled as RETRYING.
 */
@Slf4j
@Service
public class ExecutionRecoveryService {

    /** Max rows processed per recovery category per sweep (next sweep continues). */
    static final int RECOVERY_BATCH_SIZE = 200;

    /** Node types safe to replay after a crash (idempotent or provider-keyed). */
    public static final Set<String> SAFE_REPLAY_TYPES = Set.of(
            "CONDITION", "ACTION_LOG", "ACTION_DATABASE", "ACTION_HTTP_REQUEST", "ACTION_OUTBOUND_WEBHOOK",
            // Phase 6: pure/no-external-effect types are safe to replay. ACTION_SUB_WORKFLOW
            // is deliberately excluded (child side effects are unknown mid-crash).
            "ACTION_SET_VARIABLE", "ACTION_TRANSFORM", "CONTROL_PARALLEL", "CONTROL_JOIN", "CONTROL_LOOP");

    /** Phase 8: connector node types. Safe-to-replay only for read-only operations
     *  (provider write APIs have no idempotency keys, so a mid-crash write is
     *  uncertain and must dead-letter for manual retry, like email). */
    public static final Set<String> CONNECTOR_NODE_TYPES = Set.of(
            "ACTION_GOOGLE_SHEETS", "ACTION_SLACK", "ACTION_GITHUB");

    private final ExecutionRepository executionRepository;
    private final ExecutionStepRepository stepRepository;
    private final ExecutionLifecycleService lifecycleService;
    private final ExecutionStepService stepService;
    private final DurableTaskService taskService;
    private final Clock clock;
    private final TransactionTemplate requiresNew;

    public ExecutionRecoveryService(
            ExecutionRepository executionRepository,
            ExecutionStepRepository stepRepository,
            ExecutionLifecycleService lifecycleService,
            ExecutionStepService stepService,
            DurableTaskService taskService,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.executionRepository = Objects.requireNonNull(executionRepository);
        this.stepRepository = Objects.requireNonNull(stepRepository);
        this.lifecycleService = Objects.requireNonNull(lifecycleService);
        this.stepService = Objects.requireNonNull(stepService);
        this.taskService = Objects.requireNonNull(taskService);
        this.clock = Objects.requireNonNull(clock);
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(fixedDelayString = "${trigrid.execution.recovery-interval-ms:30000}",
            initialDelayString = "${trigrid.execution.recovery-initial-delay-ms:15000}")
    public void sweep() {
        Instant now = clock.instant();
        try {
            int reclaimedTasks = taskService.reclaimExpiredClaims();
            if (reclaimedTasks > 0) log.info("recovery reclaimed expired tasks count={}", reclaimedTasks);

            // Stale PENDING with no durable task (e.g. crash between create and schedule in old flow).
            // Bounded: a large backlog must not be loaded (or processed) all at
            // once on the scheduler thread; the next sweep picks up the rest.
            var sweepPage = PageRequest.of(0, RECOVERY_BATCH_SIZE);
            for (Execution e : executionRepository.findStalePending(now.minusSeconds(10), sweepPage)) {
                try {
                    requiresNew.executeWithoutResult(s -> taskService.scheduleExecute(e.getId()));
                    log.info("recovery rescheduled stale pending executionId={}", e.getId());
                } catch (RuntimeException ex) {
                    log.warn("recovery stale pending failed executionId={} errorType={}", e.getId(), ex.getClass().getSimpleName());
                }
            }

            // Due retries whose task was lost
            for (Execution e : executionRepository.findDueRetries(now, sweepPage)) {
                try {
                    requiresNew.executeWithoutResult(s -> taskService.scheduleRetry(
                            e.getId(), e.getNextRetryAt(), e.getCurrentAttempt() + 1));
                } catch (RuntimeException ex) {
                    log.warn("recovery due retry failed executionId={} errorType={}", e.getId(), ex.getClass().getSimpleName());
                }
            }

            // Expired-lease RUNNING executions
            for (Execution e : executionRepository.findExpiredLeaseRunning(now, sweepPage)) {
                recoverOne(e.getId(), now);
            }
        } catch (RuntimeException ex) {
            log.error("recovery sweep failed errorType={}", ex.getClass().getSimpleName());
        }
    }

    /** Testable single-execution recovery. Returns true if a retry was scheduled. */
    public boolean recoverOne(UUID executionId, Instant now) {
        try {
            return Boolean.TRUE.equals(requiresNew.execute(s -> doRecoverOne(executionId, now)));
        } catch (RuntimeException ex) {
            log.warn("recovery failed executionId={} errorType={}", executionId, ex.getClass().getSimpleName());
            return false;
        }
    }

    private boolean doRecoverOne(UUID executionId, Instant now) {
        Execution execution = executionRepository.findByIdForUpdate(executionId).orElse(null);
        if (execution == null || execution.getStatus() != ExecutionStatus.RUNNING) return false;
        boolean expired = execution.getLeaseExpiresAt() == null || !execution.getLeaseExpiresAt().isAfter(now);
        if (!expired) return false;

        List<ExecutionStep> running = stepRepository.findByExecutionIdAndStatus(executionId, StepStatus.RUNNING);
        execution.recordRecovery(now);

        if (execution.getCancelRequestedAt() != null) {
            executionRepository.saveAndFlush(execution);
            lifecycleService.markCancelled(executionId);
            log.info("recovery cancelled expired executionId={}", executionId);
            return false;
        }

        boolean unsafe = running.stream().anyMatch(st -> !isSafeToReplay(st));
        for (ExecutionStep st : running) {
            stepService.markStepUncertain(st.getId());
            log.warn("recovery uncertain step executionId={} nodeId={} nodeType={} safeToReplay={}",
                    executionId, st.getNodeId(), st.getNodeType(), isSafeToReplay(st));
        }
        executionRepository.saveAndFlush(execution);

        if (unsafe) {
            ExecutionStep first = running.get(0);
            lifecycleService.markFailed(executionId, first.getNodeId(), "UNCERTAIN_OUTCOME",
                    "Execution was recovered after lease expiry with an uncertain external outcome; manual retry required.",
                    FailureKind.UNKNOWN);
            log.error("recovery dead-lettered uncertain executionId={}", executionId);
            return false;
        }

        // Safe (or no step was running): reschedule now as a retry.
        lifecycleService.markRetrying(executionId,
                running.isEmpty() ? null : running.get(0).getNodeId(),
                "RECOVERED", "Execution recovered after lease expiry.",
                FailureKind.RETRYABLE, now, Math.max(1, execution.getMaxAttempts()));
        log.info("recovery rescheduled executionId={} recoveryCount={}", executionId, execution.getRecoveryCount());
        return true;
    }

    public static boolean isSafeToReplay(ExecutionStep step) {
        if (step == null) return false;
        if (CONNECTOR_NODE_TYPES.contains(step.getNodeType())) {
            JsonNode input = step.getInput();
            JsonNode op = input == null ? null : input.get("operation");
            return op != null && op.isTextual()
                    && NodeSpecRegistry.CONNECTOR_READ_ONLY_OPERATIONS.contains(op.asText());
        }
        return SAFE_REPLAY_TYPES.contains(step.getNodeType());
    }

    /** Eligibility helper for unit tests / engine gating. */
    public static boolean isRecoverable(Execution e, Instant now, ExecutionStep runningStep) {
        if (e == null || e.getStatus() != ExecutionStatus.RUNNING) return false;
        if (e.getLeaseExpiresAt() != null && e.getLeaseExpiresAt().isAfter(now)) return false;
        return runningStep == null || isSafeToReplay(runningStep);
    }
}
