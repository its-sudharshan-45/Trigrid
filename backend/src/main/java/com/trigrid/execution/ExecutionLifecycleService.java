package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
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
@Service
public class ExecutionLifecycleService {

    public static final String WORKER_ID = "in-process";

    private final ExecutionRepository executionRepository;
    private final ExecutionLogService logService;
    private final ExecutionPayloadProcessor payloadProcessor;
    private final Clock clock;
    private final TransactionTemplate requiresNew;

    public ExecutionLifecycleService(
            ExecutionRepository executionRepository,
            ExecutionLogService logService,
            ExecutionPayloadProcessor payloadProcessor,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.executionRepository = Objects.requireNonNull(executionRepository, "executionRepository");
        this.logService = Objects.requireNonNull(logService, "logService");
        this.payloadProcessor = Objects.requireNonNull(payloadProcessor, "payloadProcessor");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public ExecutionCreation create(
            UUID workflowId,
            UUID workflowVersionId,
            ExecutionTriggerType triggerType,
            JsonNode triggerPayload,
            String idempotencyKey) {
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
                Execution saved = executionRepository.saveAndFlush(execution);
                logService.log(
                        saved.getId(),
                        null,
                        ExecutionLogLevel.INFO,
                        "Execution created (" + triggerType + ").",
                        null);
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
        execution.markFailed(failedNodeId, truncateCode(safeCode), safeMessage, now);
        Execution saved = executionRepository.saveAndFlush(execution);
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
        execution.markCancelled(clock.instant());
        Execution saved = executionRepository.saveAndFlush(execution);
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
