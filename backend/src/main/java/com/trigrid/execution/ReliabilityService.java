package com.trigrid.execution;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.execution.dto.ExecutionAttemptResponse;
import com.trigrid.execution.dto.ExecutionPage;
import com.trigrid.execution.dto.ExecutionSummaryResponse;
import com.trigrid.execution.dto.ReliabilityStatsResponse;
import com.trigrid.common.port.AuditRecorderPort;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import com.trigrid.common.security.OrganizationPermission;
import java.util.Map;
import com.trigrid.execution.dto.StepAttemptResponse;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner-scoped reliability operations: attempt history, failed list, stats,
 * cancellation, and controlled manual re-execution (new row; original preserved).
 */
@Slf4j
@Service
public class ReliabilityService {

    private final ExecutionRepository executionRepository;
    private final AttemptHistoryService attemptHistory;
    private final ExecutionLifecycleService lifecycleService;
    private final ExecutionJobQueue jobQueue;

    /** Phase 10: optional in unit tests (null = legacy owner-only behavior). */
    private OrganizationAccessPort organizationAccessPort;
    private WorkflowRepository workflowRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setWorkflowRepository(WorkflowRepository workflowRepository) {
        this.workflowRepository = workflowRepository;
    }

    /** Phase 11: optional in unit tests (null = no audit recording). */
    private AuditRecorderPort auditRecorderPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAuditRecorderPort(AuditRecorderPort auditRecorderPort) {
        this.auditRecorderPort = auditRecorderPort;
    }

    /** Phase 11: organization of an execution, derived via its workflow (as in Phase 10 scoping). */
    private UUID organizationIdOf(Execution execution) {
        if (execution == null || workflowRepository == null) {
            return null;
        }
        return workflowRepository.findById(execution.getWorkflowId())
                .map(Workflow::getOrganizationId)
                .orElse(null);
    }

    private void recordExecutionAudit(
            UUID actorId, Execution execution, AuditActionType action, Map<String, Object> metadata) {
        if (auditRecorderPort != null && execution != null) {
            auditRecorderPort.record(AuditRecorderPort.AuditEventCommand.of(
                    actorId, organizationIdOf(execution), action,
                    AuditResourceType.EXECUTION, execution.getId(), null)
                    .withMetadata(metadata));
        }
    }

    public ReliabilityService(
            ExecutionRepository executionRepository,
            AttemptHistoryService attemptHistory,
            ExecutionLifecycleService lifecycleService,
            ExecutionJobQueue jobQueue) {
        this.executionRepository = Objects.requireNonNull(executionRepository);
        this.attemptHistory = Objects.requireNonNull(attemptHistory);
        this.lifecycleService = Objects.requireNonNull(lifecycleService);
        this.jobQueue = Objects.requireNonNull(jobQueue);
    }

    @Transactional(readOnly = true)
    public List<ExecutionAttemptResponse> attempts(UUID ownerId, UUID executionId) {
        requireAccessible(ownerId, executionId, OrganizationPermission.READ_EXECUTIONS);
        return attemptHistory.executionAttempts(executionId).stream()
                .map(a -> new ExecutionAttemptResponse(a.getId(), a.getExecutionId(), a.getAttemptNo(),
                        a.getTriggeredBy(), a.getStatus(), a.getErrorCode(), a.getErrorMessage(),
                        a.getFailureKind(), a.getNextRetryAt(), a.getStartedAt(), a.getFinishedAt(),
                        a.getDurationMs(), a.getCreatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<StepAttemptResponse> retries(UUID ownerId, UUID executionId) {
        requireAccessible(ownerId, executionId, OrganizationPermission.READ_EXECUTIONS);
        return attemptHistory.stepAttempts(executionId).stream()
                .map(a -> new StepAttemptResponse(a.getId(), a.getExecutionId(), a.getStepId(), a.getNodeId(),
                        a.getAttemptNo(), a.getStatus(), a.getErrorCode(), a.getErrorMessage(),
                        a.getFailureKind(), a.isOutcomeUncertain(), a.getStartedAt(), a.getFinishedAt(),
                        a.getDurationMs(), a.getCreatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public ExecutionPage<ExecutionSummaryResponse> failed(UUID ownerId, int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));
        Page<Execution> result = executionRepository.findFailedByOwner(ownerId, PageRequest.of(p, s));
        List<ExecutionSummaryResponse> items = result.getContent().stream()
                .map(e -> new ExecutionSummaryResponse(e.getId(), e.getWorkflowId(), null, null, e.getStatus(),
                        e.getTriggerType(), e.getFailedNodeId(), e.getErrorCode(), e.getStartedAt(),
                        e.getFinishedAt(), e.getDurationMs(), e.getCreatedAt(), e.getCurrentAttempt(),
                        e.getMaxAttempts(), e.getNextRetryAt(), e.getFailureKind(), e.getRetryOfExecutionId(),
                        e.getParentExecutionId(), e.getParentNodeId(), e.getDepth()))
                .toList();
        return new ExecutionPage<>(items, result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ReliabilityStatsResponse stats(UUID ownerId) {
        long total = executionRepository.countByOwner(ownerId);
        long succeeded = executionRepository.countByOwnerAndStatus(ownerId, ExecutionStatus.SUCCESS);
        long failed = executionRepository.countByOwnerAndStatus(ownerId, ExecutionStatus.FAILED);
        double rate = total == 0 ? 0.0 : (double) succeeded / (double) total;
        return new ReliabilityStatsResponse(
                total,
                executionRepository.countByOwnerAndStatus(ownerId, ExecutionStatus.PENDING),
                executionRepository.countByOwnerAndStatus(ownerId, ExecutionStatus.RUNNING),
                executionRepository.countByOwnerAndStatus(ownerId, ExecutionStatus.RETRYING),
                succeeded,
                failed,
                executionRepository.countByOwnerAndStatus(ownerId, ExecutionStatus.CANCELLED),
                rate,
                executionRepository.avgDurationByOwner(ownerId),
                executionRepository.countByOwnerAndFailureKind(ownerId, FailureKind.RETRYABLE),
                executionRepository.countByOwnerAndFailureKind(ownerId, FailureKind.NON_RETRYABLE),
                executionRepository.countByOwnerAndFailureKind(ownerId, FailureKind.TIMEOUT),
                executionRepository.countRecoveredByOwner(ownerId),
                executionRepository.countRetriedByOwner(ownerId));
    }

    @Transactional
    public Execution cancel(UUID ownerId, UUID executionId) {
        requireAccessible(ownerId, executionId, OrganizationPermission.EXECUTE_WORKFLOWS);
        Execution result = lifecycleService.requestCancellation(executionId);
        recordExecutionAudit(ownerId, result, AuditActionType.EXECUTION_CANCEL_REQUESTED,
                Map.of("workflowId", String.valueOf(result.getWorkflowId()),
                        "status", result.getStatus() == null ? "" : result.getStatus().name()));
        log.info("execution cancel requested via API executionId={}", executionId);
        return result;
    }

    @Transactional
    public ExecutionLifecycleService.ExecutionCreation retry(UUID ownerId, UUID executionId) {
        Execution original = requireAccessible(ownerId, executionId, OrganizationPermission.READ_EXECUTIONS);
        if (!original.getStatus().isTerminal()) {
            throw new TrigridException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Only terminal executions can be manually retried.");
        }
        var creation = lifecycleService.createRetry(
                original.getWorkflowId(), original.getWorkflowVersionId(),
                original.getTriggerPayload(), original.getId());
        if (!creation.duplicate()) {
            jobQueue.enqueue(new ExecutionJob(creation.executionId(), 1));
        }
        recordExecutionAudit(ownerId, original, AuditActionType.EXECUTION_RETRY_REQUESTED,
                Map.of("workflowId", String.valueOf(original.getWorkflowId()),
                        "newExecutionId", String.valueOf(creation.executionId()),
                        "duplicate", creation.duplicate()));
        log.info("manual retry created executionId={} retryOf={}", creation.executionId(), executionId);
        return creation;
    }

    private Execution requireAccessible(UUID actorId, UUID executionId, OrganizationPermission permission) {
        if (organizationAccessPort == null || workflowRepository == null) {
            return executionRepository.findOwnedById(executionId, actorId)
                    .orElseThrow(() -> new TrigridException(ErrorCode.EXECUTION_NOT_FOUND));
        }
        Execution execution = executionRepository.findById(executionId)
                .orElseThrow(() -> new TrigridException(ErrorCode.EXECUTION_NOT_FOUND));
        Workflow workflow = workflowRepository.findByIdAndDeletedAtIsNull(execution.getWorkflowId())
                .orElseThrow(() -> new TrigridException(ErrorCode.EXECUTION_NOT_FOUND));
        if (workflow.getOrganizationId() == null) {
            if (!actorId.equals(workflow.getOwnerId())) {
                throw new TrigridException(ErrorCode.EXECUTION_NOT_FOUND);
            }
            return execution;
        }
        if (!organizationAccessPort.isMember(actorId, workflow.getOrganizationId())) {
            throw new TrigridException(ErrorCode.EXECUTION_NOT_FOUND);
        }
        organizationAccessPort.requirePermission(
                actorId, workflow.getOrganizationId(), workflow.getOwnerId(), permission);
        return execution;
    }

    private Execution requireOwned(UUID ownerId, UUID executionId) {
        return requireAccessible(ownerId, executionId, OrganizationPermission.READ_EXECUTIONS);
    }
}
