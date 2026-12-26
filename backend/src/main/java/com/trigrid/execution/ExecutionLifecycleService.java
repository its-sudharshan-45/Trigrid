package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.config.ExecutionProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Single writer for execution status transitions and initial creation.
 *
 * <p>Creation runs in a {@code REQUIRES_NEW} transaction so a duplicate
 * idempotency-key insert (unique partial index) is caught after commit and the
 * winning execution is returned with {@code duplicate = true}. Every status
 * change is validated by {@link ExecutionStateMachine} and writes a log line in
 * the same transaction.</p>
 */
@Slf4j
@Service
public class ExecutionLifecycleService {

    public static final String WORKER_ID = "in-process-" + UUID.randomUUID().toString().substring(0, 8);

    private final ExecutionRepository executionRepository;
    private final ExecutionLogService logService;
    private final ExecutionPayloadProcessor payloadProcessor;
    private final ExecutionProperties properties;
    private final AttemptHistoryService attemptHistory;
    private final IdempotencyService idempotencyService;
    private final DurableTaskService taskService;
    private final Clock clock;
    private final TransactionTemplate requiresNew;

    public ExecutionLifecycleService(
            ExecutionRepository executionRepository,
            ExecutionLogService logService,
            ExecutionPayloadProcessor payloadProcessor,
            PlatformTransactionManager transactionManager,
            Clock clock,
            ExecutionProperties properties,
            AttemptHistoryService attemptHistory,
            IdempotencyService idempotencyService,
            DurableTaskService taskService) {
        this.executionRepository = Objects.requireNonNull(executionRepository, "executionRepository");
        this.logService = Objects.requireNonNull(logService, "logService");
        this.payloadProcessor = Objects.requireNonNull(payloadProcessor, "payloadProcessor");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.attemptHistory = Objects.requireNonNull(attemptHistory, "attemptHistory");
        this.idempotencyService = Objects.requireNonNull(idempotencyService, "idempotencyService");
        this.taskService = Objects.requireNonNull(taskService, "taskService");
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public ExecutionCreation create(
            UUID workflowId,
            UUID workflowVersionId,
            ExecutionTriggerType triggerType,
            JsonNode triggerPayload,
            String idempotencyKey) {
        return create(workflowId, workflowVersionId, triggerType, triggerPayload, idempotencyKey, null, null, 0);
    }

    /** Phase 6: create with parent linkage for sub-workflow executions. */
    public ExecutionCreation create(
            UUID workflowId,
            UUID workflowVersionId,
            ExecutionTriggerType triggerType,
            JsonNode triggerPayload,
            String idempotencyKey,
            UUID parentExecutionId,
            String parentNodeId,
            int depth) {
        return create(workflowId, workflowVersionId, triggerType, triggerPayload, idempotencyKey,
                parentExecutionId, parentNodeId, depth, null);
    }

    /** Phase 7: create with optional trigger metadata (webhook envelope). */
    public ExecutionCreation create(
            UUID workflowId,
            UUID workflowVersionId,
            ExecutionTriggerType triggerType,
            JsonNode triggerPayload,
            String idempotencyKey,
            UUID parentExecutionId,
            String parentNodeId,
            int depth,
            JsonNode triggerMetadata) {
        Objects.requireNonNull(workflowId, "workflowId");
        Objects.requireNonNull(workflowVersionId, "workflowVersionId");
        Objects.requireNonNull(triggerType, "triggerType");
        String normalizedKey = normalizeIdempotencyKey(idempotencyKey);
        JsonNode storedPayload = triggerPayload == null
                ? Execution.emptyPayload()
                : triggerPayload.deepCopy();
        try {
            return requiresNew.execute(status -> {
                Execution execution = new Execution(
                        workflowId, workflowVersionId, triggerType, storedPayload, normalizedKey);
                if (parentExecutionId != null || depth > 0) {
                    execution.setParent(parentExecutionId, parentNodeId, depth);
                }
                if (triggerMetadata != null) {
                    execution.setTriggerMetadata(triggerMetadata);
                }
                Execution saved = executionRepository.saveAndFlush(execution);
                logService.log(
                        saved.getId(),
                        null,
                        ExecutionLogLevel.INFO,
                        "Execution created (" + triggerType + ").",
                        null);
                if (normalizedKey != null) {
                    idempotencyService.record(workflowId, normalizedKey, saved.getId());
                }
                attemptHistory.startExecutionAttempt(saved.getId(), 1, triggerType == ExecutionTriggerType.RETRY ? "MANUAL_RETRY" : "INITIAL");
                taskService.scheduleExecute(saved.getId());
                return new ExecutionCreation(saved.getId(), saved.getStatus(), false, workflowId, workflowVersionId);
            });
        } catch (DataIntegrityViolationException ex) {
            if (normalizedKey == null) {
                throw ex;
            }
            return requiresNew.execute(status -> {
                Execution existing = executionRepository
                        .findByWorkflowIdAndIdempotencyKey(workflowId, normalizedKey)
                        .orElseThrow(() -> ex);
                return new ExecutionCreation(
                        existing.getId(),
                        existing.getStatus(),
                        true,
                        existing.getWorkflowId(),
                        existing.getWorkflowVersionId());
            });
        }
    }

    public ExecutionCreation createRetry(
            UUID workflowId, UUID workflowVersionId, JsonNode payload, UUID retryOfExecutionId) {
        String key = "retry:" + retryOfExecutionId + ":" + clock.instant().toEpochMilli();
        ExecutionCreation inner = create(workflowId, workflowVersionId, ExecutionTriggerType.RETRY, payload, key);
        if (!inner.duplicate()) {
            requiresNew.execute(status -> {
                Execution e = executionRepository.findById(inner.executionId()).orElseThrow();
                e.setRetryOfExecutionId(retryOfExecutionId);
                executionRepository.saveAndFlush(e);
                return null;
            });
        }
        return inner;
    }

    /**
     * Atomically claims an execution under a row lock with a unique per-claim
     * token. PENDING/RETRYING(due)/expired-lease RUNNING may be claimed; a
     * RUNNING execution with an unexpired lease is never returned — including
     * to duplicate wakeups in the same JVM (direct enqueue + poller dispatch),
     * which previously both ran the engine and failed on the @Version check.
     */
    @Transactional
    public Optional<Execution> claimForRun(UUID executionId) {
        Execution execution = executionRepository.findByIdForUpdate(executionId).orElse(null);
        if (execution == null || execution.getStatus().isTerminal()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        Instant lease = now.plusSeconds(properties.leaseSeconds());
        String claimToken = WORKER_ID + ":" + UUID.randomUUID();
        String triggeredBy;
        int attemptNo;
        switch (execution.getStatus()) {
            case PENDING -> {
                attemptNo = Math.max(1, execution.getCurrentAttempt());
                triggeredBy = execution.getTriggerType() == ExecutionTriggerType.RETRY ? "MANUAL_RETRY" : "INITIAL";
                execution.markRunning(claimToken, now, lease, attemptNo);
            }
            case RETRYING -> {
                if (execution.getNextRetryAt() != null && execution.getNextRetryAt().isAfter(now)) {
                    return Optional.empty();
                }
                if (execution.getCancelRequestedAt() != null) {
                    execution.markCancelled(now);
                    executionRepository.saveAndFlush(execution);
                    return Optional.empty();
                }
                attemptNo = execution.getCurrentAttempt() + 1;
                triggeredBy = "RETRY";
                execution.markRunning(claimToken, now, lease, attemptNo);
            }
            case RUNNING -> {
                boolean expired = execution.getLeaseExpiresAt() == null || !execution.getLeaseExpiresAt().isAfter(now);
                if (!expired) {
                    // Owned by a live claim (this JVM's duplicate wakeup or another instance).
                    return Optional.empty();
                }
                attemptNo = Math.max(1, execution.getCurrentAttempt());
                triggeredBy = "RECOVERY";
                log.warn("Reclaiming expired-lease execution executionId={} previousWorker={}", executionId, execution.getLockedBy());
                execution.markRunning(claimToken, now, lease, attemptNo);
            }
            default -> {
                return Optional.empty();
            }
        }
        Execution saved = executionRepository.saveAndFlush(execution);
        attemptHistory.startExecutionAttempt(saved.getId(), attemptNo, triggeredBy);
        logService.log(saved.getId(), null, ExecutionLogLevel.INFO,
                "Execution claimed attempt=" + attemptNo + " triggeredBy=" + triggeredBy + ".", null);
        return Optional.of(saved);
    }

    @Transactional
    public void renewLease(UUID executionId) {
        // Callers in parallel branches must not invoke this concurrently (the
        // @Version check would race); the engine only renews from its main thread.
        executionRepository.findById(executionId).ifPresent(e -> {
            if (e.getStatus() == ExecutionStatus.RUNNING && e.getLockedBy() != null
                    && e.getLockedBy().startsWith(WORKER_ID)) {
                e.renewLease(clock.instant().plusSeconds(properties.leaseSeconds()));
                executionRepository.save(e);
            }
        });
    }

    @Transactional
    public Execution markRetrying(
            UUID executionId, String failedNodeId, String code, String message,
            FailureKind kind, Instant nextRetryAt, int maxAttempts) {
        Execution execution = requireExecution(executionId);
        if (execution.getStatus().isTerminal() || execution.getStatus() == ExecutionStatus.RETRYING) {
            return execution;
        }
        String safeCode = code == null || code.isBlank() ? "INTERNAL_ERROR" : code;
        String safeMessage = payloadProcessor.sanitizeMessage(
                message == null || message.isBlank() ? safeCode : message, 2000);
        execution.setMaxAttempts(Math.max(1, maxAttempts));
        execution.markRetrying(nextRetryAt, kind == null ? FailureKind.RETRYABLE : kind,
                truncateCode(safeCode), safeMessage);
        // failedNodeId is preserved via step history + error fields; executions.failed_node_id set on terminal fail
        Execution saved = executionRepository.saveAndFlush(execution);
        attemptHistory.finishExecutionAttempt(saved.getId(), saved.getCurrentAttempt(),
                ExecutionStatus.RETRYING, safeCode, safeMessage, saved.getFailureKind(), nextRetryAt);
        taskService.scheduleRetry(saved.getId(), nextRetryAt, saved.getCurrentAttempt() + 1);
        logService.log(saved.getId(), null, ExecutionLogLevel.WARN,
                "Execution scheduled for retry at " + nextRetryAt + ": " + safeCode + " - " + safeMessage, null);
        log.info("execution retry scheduled executionId={} nodeId={} attempt={} nextRetryAt={} errorCode={}",
                executionId, failedNodeId, saved.getCurrentAttempt(), nextRetryAt, safeCode);
        return saved;
    }

    @Transactional
    public Execution requestCancellation(UUID executionId) {
        Execution execution = requireExecution(executionId);
        if (execution.getStatus().isTerminal()) {
            return execution;
        }
        Instant now = clock.instant();
        if (execution.getStatus() == ExecutionStatus.PENDING || execution.getStatus() == ExecutionStatus.RETRYING) {
            execution.markCancelled(now);
            Execution saved = executionRepository.saveAndFlush(execution);
            taskService.cancelForExecution(saved.getId());
            attemptHistory.finishExecutionAttempt(saved.getId(), saved.getCurrentAttempt(),
                    ExecutionStatus.CANCELLED, "CANCELLED", "Execution cancelled.", FailureKind.CANCELLED, null);
            logService.log(saved.getId(), null, ExecutionLogLevel.WARN, "Execution cancelled.", null);
            return saved;
        }
        execution.requestCancellation(now);
        Execution saved = executionRepository.saveAndFlush(execution);
        logService.log(saved.getId(), null, ExecutionLogLevel.WARN, "Cancellation requested.", null);
        log.info("execution cancellation requested executionId={}", executionId);
        return saved;
    }

    @Transactional
    public Execution markRunning(UUID executionId) {
        Execution execution = requireExecution(executionId);
        if (execution.getStatus() != ExecutionStatus.PENDING) {
            return execution;
        }
        Instant now = clock.instant();
        execution.markRunning(WORKER_ID, now);
        Execution saved = executionRepository.saveAndFlush(execution);
        logService.log(saved.getId(), null, ExecutionLogLevel.INFO, "Execution started.", null);
        return saved;
    }

    @Transactional
    public Execution markSucceeded(UUID executionId) {
        Execution execution = requireExecution(executionId);
        if (execution.getStatus() == ExecutionStatus.SUCCESS) {
            return execution;
        }
        if (execution.getStatus().isTerminal()) {
            return execution;
        }
        Instant now = clock.instant();
        execution.markSucceeded(now);
        Execution saved = executionRepository.saveAndFlush(execution);
        attemptHistory.finishExecutionAttempt(saved.getId(), saved.getCurrentAttempt(),
                ExecutionStatus.SUCCESS, null, null, null, null);
        taskService.cancelForExecution(saved.getId());
        logService.log(
                saved.getId(),
                null,
                ExecutionLogLevel.INFO,
                "Execution completed successfully in " + saved.getDurationMs() + " ms.",
                null);
        return saved;
    }

    @Transactional
    public Execution markFailed(
            UUID executionId, String failedNodeId, String errorCode, String errorMessage) {
        return markFailed(executionId, failedNodeId, errorCode, errorMessage, null);
    }

    @Transactional
    public Execution markFailed(
            UUID executionId, String failedNodeId, String errorCode, String errorMessage, FailureKind kind) {
        Execution execution = requireExecution(executionId);
        if (execution.getStatus().isTerminal()) {
            return execution;
        }
        if (execution.getStatus() == ExecutionStatus.PENDING) {
            // Failures can only be recorded after the worker has started the execution.
            execution.changeStatus(ExecutionStatus.RUNNING);
        }
        Instant now = clock.instant();
        String safeCode = errorCode == null || errorCode.isBlank() ? "INTERNAL_ERROR" : errorCode;
        String safeMessage = payloadProcessor.sanitizeMessage(
                errorMessage == null || errorMessage.isBlank() ? safeCode : errorMessage, 2000);
        execution.setFailureKind(kind);
        execution.markFailed(failedNodeId, truncateCode(safeCode), safeMessage, now);
        Execution saved = executionRepository.saveAndFlush(execution);
        attemptHistory.finishExecutionAttempt(saved.getId(), saved.getCurrentAttempt(),
                ExecutionStatus.FAILED, safeCode, safeMessage, kind, null);
        taskService.cancelForExecution(saved.getId());
        log.error("execution permanently failed executionId={} nodeId={} attempt={} errorCode={} failureKind={}",
                executionId, failedNodeId, saved.getCurrentAttempt(), safeCode, kind);
        logService.log(
                saved.getId(),
                null,
                ExecutionLogLevel.ERROR,
                "Execution failed"
                        + (failedNodeId == null ? "" : " at node '" + failedNodeId + "'")
                        + ": "
                        + safeCode
                        + " - "
                        + safeMessage,
                null);
        return saved;
    }

    @Transactional
    public Execution markCancelled(UUID executionId) {
        Execution execution = requireExecution(executionId);
        if (execution.getStatus().isTerminal()) {
            return execution;
        }
        execution.setFailureKind(FailureKind.CANCELLED);
        execution.markCancelled(clock.instant());
        Execution saved = executionRepository.saveAndFlush(execution);
        attemptHistory.finishExecutionAttempt(saved.getId(), saved.getCurrentAttempt(),
                ExecutionStatus.CANCELLED, "CANCELLED", "Execution cancelled.", FailureKind.CANCELLED, null);
        taskService.cancelForExecution(saved.getId());
        logService.log(saved.getId(), null, ExecutionLogLevel.WARN, "Execution cancelled.", null);
        return saved;
    }

    private Execution requireExecution(UUID executionId) {
        return executionRepository
                .findById(executionId)
                .orElseThrow(() -> new IllegalStateException("Execution not found: " + executionId));
    }

    private static String normalizeIdempotencyKey(String key) {
        if (key == null) {
            return null;
        }
        String trimmed = key.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > 255 ? trimmed.substring(0, 255) : trimmed;
    }

    private static String truncateCode(String code) {
        return code.length() > 60 ? code.substring(0, 60) : code;
    }

    public record ExecutionCreation(
            UUID executionId,
            ExecutionStatus status,
            boolean duplicate,
            UUID workflowId,
            UUID workflowVersionId) {}
}
