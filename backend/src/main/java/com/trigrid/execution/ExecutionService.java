package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.OrganizationContextHolder;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.common.util.SensitiveJsonMasker;
import com.trigrid.execution.dto.ExecutionDetailResponse;
import com.trigrid.execution.dto.ExecutionLogResponse;
import com.trigrid.execution.dto.ExecutionPage;
import com.trigrid.execution.dto.ExecutionStepResponse;
import com.trigrid.execution.dto.ExecutionSummaryResponse;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowRepository;
import com.trigrid.workflow.WorkflowVersion;
import com.trigrid.workflow.WorkflowVersionRepository;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner-scoped read API for executions and their logs.
 *
 * <p>Every lookup traverses {@code executions.workflow_id -> workflows.owner_id}
 * and excludes soft-deleted workflows, returning {@code 404 EXECUTION_NOT_FOUND}
 * for resources owned by another user.</p>
 */
@Service
public class ExecutionService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private final ExecutionRepository executionRepository;
    private final ExecutionStepRepository executionStepRepository;
    private final ExecutionLogService executionLogService;
    private final WorkflowRepository workflowRepository;
    private final WorkflowVersionRepository workflowVersionRepository;
    private final SensitiveJsonMasker jsonMasker;

    /** Phase 10: optional in unit tests (null = legacy owner-only behavior). */
    private OrganizationAccessPort organizationAccessPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    public ExecutionService(
            ExecutionRepository executionRepository,
            ExecutionStepRepository executionStepRepository,
            ExecutionLogService executionLogService,
            WorkflowRepository workflowRepository,
            WorkflowVersionRepository workflowVersionRepository,
            SensitiveJsonMasker jsonMasker) {
        this.executionRepository = Objects.requireNonNull(executionRepository, "executionRepository");
        this.executionStepRepository = Objects.requireNonNull(executionStepRepository, "executionStepRepository");
        this.executionLogService = Objects.requireNonNull(executionLogService, "executionLogService");
        this.workflowRepository = Objects.requireNonNull(workflowRepository, "workflowRepository");
        this.workflowVersionRepository =
                Objects.requireNonNull(workflowVersionRepository, "workflowVersionRepository");
        this.jsonMasker = Objects.requireNonNull(jsonMasker, "jsonMasker");
    }

    @Transactional(readOnly = true)
    public ExecutionPage<ExecutionSummaryResponse> list(
            UUID ownerId,
            UUID workflowId,
            ExecutionStatus status,
            Instant from,
            Instant to,
            int page,
            int size) {
        validatePage(page, size, from, to);
        if (workflowId != null) {
            loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.READ_EXECUTIONS);
        } else {
            resolveActiveOrganization(ownerId, OrganizationPermission.READ_EXECUTIONS);
        }
        return listInternal(ownerId, workflowId, status, from, to, page, size);
    }

    @Transactional(readOnly = true)
    public ExecutionPage<ExecutionSummaryResponse> listForWorkflow(
            UUID ownerId,
            UUID workflowId,
            ExecutionStatus status,
            Instant from,
            Instant to,
            int page,
            int size) {
        validatePage(page, size, from, to);
        loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.READ_EXECUTIONS);
        return listInternal(ownerId, workflowId, status, from, to, page, size);
    }

    private ExecutionPage<ExecutionSummaryResponse> listInternal(
            UUID ownerId,
            UUID workflowId,
            ExecutionStatus status,
            Instant from,
            Instant to,
            int page,
            int size) {
        PageRequest pageable = PageRequest.of(
                page,
                size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        java.util.Optional<UUID> activeOrg = resolveActiveOrganization(ownerId, OrganizationPermission.READ_EXECUTIONS);
        java.util.Set<UUID> visibleOrgs = organizationAccessPort == null
                ? java.util.Set.of() : organizationAccessPort.organizationIdsOf(ownerId);
        Page<Execution> result = executionRepository.findAll(
                ownedExecutionSpecification(ownerId, workflowId, status, from, to, activeOrg, visibleOrgs), pageable);
        List<ExecutionSummaryResponse> items = toSummaries(result.getContent(), ownerId);
        return new ExecutionPage<>(
                items, result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ExecutionDetailResponse getDetail(UUID ownerId, UUID executionId) {
        Execution execution = loadAccessibleExecution(ownerId, executionId, OrganizationPermission.READ_EXECUTIONS);
        Workflow workflow = workflowRepository
                .findByIdAndOwnerIdAndDeletedAtIsNull(execution.getWorkflowId(), ownerId)
                .or(() -> workflowRepository.findByIdAndDeletedAtIsNull(execution.getWorkflowId()))
                .orElse(null);
        WorkflowVersion version = workflowVersionRepository
                .findByIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                        execution.getWorkflowVersionId(), ownerId)
                .or(() -> workflowVersionRepository.findByIdAndWorkflowDeletedAtIsNull(execution.getWorkflowVersionId()))
                .orElse(null);
        List<ExecutionStepResponse> steps = executionStepRepository
                .findByExecutionIdOrderBySequenceNoAscIdAsc(executionId)
                .stream()
                .map(this::toStepResponse)
                .toList();
        return new ExecutionDetailResponse(
                execution.getId(),
                execution.getWorkflowId(),
                workflow == null ? null : workflow.getName(),
                version == null ? null : version.getVersionNumber(),
                execution.getStatus(),
                execution.getTriggerType(),
                maskNode(execution.getTriggerPayload()),
                execution.getFailedNodeId(),
                execution.getErrorCode(),
                execution.getErrorMessage(),
                execution.getRetryOfExecutionId(),
                execution.getStartedAt(),
                execution.getFinishedAt(),
                execution.getDurationMs(),
                execution.getCreatedAt(),
                steps,
                execution.getCurrentAttempt(),
                execution.getMaxAttempts(),
                execution.getNextRetryAt(),
                execution.getFailureKind(),
                execution.getCancelRequestedAt(),
                execution.getRecoveryCount(),
                execution.getLeaseExpiresAt(),
                execution.getLockedBy(),
                execution.getParentExecutionId(),
                execution.getParentNodeId(),
                execution.getDepth());
    }

    @Transactional(readOnly = true)
    public ExecutionPage<ExecutionLogResponse> listLogs(
            UUID ownerId, UUID executionId, ExecutionLogLevel level, int page, int size) {
        if (page < 0 || size < 1 || size > ExecutionLogService.MAX_PAGE_SIZE) {
            List<FieldViolation> violations = new ArrayList<>();
            if (page < 0) {
                violations.add(new FieldViolation("page", "must be zero or greater"));
            }
            if (size < 1 || size > ExecutionLogService.MAX_PAGE_SIZE) {
                violations.add(new FieldViolation(
                        "size", "must be between 1 and " + ExecutionLogService.MAX_PAGE_SIZE));
            }
            throw new ValidationException(violations);
        }
        loadAccessibleExecution(ownerId, executionId, OrganizationPermission.READ_EXECUTIONS);
        Page<ExecutionLog> logs = executionLogService.list(executionId, level, page, size);
        Map<UUID, String> stepNodeIds = new HashMap<>();
        for (ExecutionStep step :
                executionStepRepository.findByExecutionIdOrderBySequenceNoAscIdAsc(executionId)) {
            if (step.getId() != null && step.getNodeId() != null) {
                stepNodeIds.put(step.getId(), step.getNodeId());
            }
        }
        List<ExecutionLogResponse> items = logs.getContent().stream()
                .map(log -> new ExecutionLogResponse(
                        log.getId(),
                        log.getExecutionId(),
                        log.getStepId(),
                        resolveStepNodeId(log, stepNodeIds),
                        log.getLevel(),
                        log.getMessage(),
                        maskNode(log.getMetadata()),
                        log.getCreatedAt()))
                .toList();
        return new ExecutionPage<>(
                items, logs.getNumber(), logs.getSize(), logs.getTotalElements(), logs.getTotalPages());
    }

    private List<ExecutionSummaryResponse> toSummaries(List<Execution> executions, UUID ownerId) {
        if (executions.isEmpty()) {
            return List.of();
        }
        Set<UUID> workflowIds = new LinkedHashSet<>();
        Set<UUID> versionIds = new LinkedHashSet<>();
        for (Execution execution : executions) {
            workflowIds.add(execution.getWorkflowId());
            versionIds.add(execution.getWorkflowVersionId());
        }
        Map<UUID, Workflow> workflows = new HashMap<>();
        for (Workflow workflow :
                workflowRepository.findByIdInAndOwnerIdAndDeletedAtIsNull(workflowIds, ownerId)) {
            workflows.put(workflow.getId(), workflow);
        }
        Map<UUID, WorkflowVersion> versions = new HashMap<>();
        for (WorkflowVersion version : workflowVersionRepository.findOwnedByIds(versionIds, ownerId)) {
            versions.put(version.getId(), version);
        }
        if (organizationAccessPort != null) {
            for (UUID wid : workflowIds) {
                workflows.computeIfAbsent(wid,
                        id -> workflowRepository.findByIdAndDeletedAtIsNull(id).orElse(null));
            }
            workflows.values().removeIf(java.util.Objects::isNull);
            for (UUID vid : versionIds) {
                versions.computeIfAbsent(vid,
                        id -> workflowVersionRepository.findByIdAndWorkflowDeletedAtIsNull(id).orElse(null));
            }
            versions.values().removeIf(java.util.Objects::isNull);
        }
        return executions.stream()
                .map(execution -> {
                    Workflow workflow = workflows.get(execution.getWorkflowId());
                    WorkflowVersion version = versions.get(execution.getWorkflowVersionId());
                    return new ExecutionSummaryResponse(
                            execution.getId(),
                            execution.getWorkflowId(),
                            workflow == null ? null : workflow.getName(),
                            version == null ? null : version.getVersionNumber(),
                            execution.getStatus(),
                            execution.getTriggerType(),
                            execution.getFailedNodeId(),
                            execution.getErrorCode(),
                            execution.getStartedAt(),
                            execution.getFinishedAt(),
                            execution.getDurationMs(),
                            execution.getCreatedAt(),
                            execution.getCurrentAttempt(),
                            execution.getMaxAttempts(),
                            execution.getNextRetryAt(),
                            execution.getFailureKind(),
                            execution.getRetryOfExecutionId(),
                            execution.getParentExecutionId(),
                            execution.getParentNodeId(),
                            execution.getDepth());
                })
                .toList();
    }

    private ExecutionStepResponse toStepResponse(ExecutionStep step) {
        return new ExecutionStepResponse(
                step.getNodeId(),
                step.getNodeType(),
                step.getNodeName(),
                step.getStatus(),
                step.getAttempt(),
                maskNode(step.getInput()),
                maskNode(step.getOutput()),
                step.getErrorCode(),
                step.getErrorMessage(),
                step.getDurationMs(),
                step.getStartedAt(),
                step.getFinishedAt(),
                step.getMaxAttempts(),
                step.getResumeAt(),
                step.getFailureKind(),
                step.getOperationKey(),
                step.isOutcomeUncertain(),
                step.getInvocationKey(),
                step.getBranchKey());
    }

    private static String resolveStepNodeId(ExecutionLog log, Map<UUID, String> stepNodeIds) {
        if (log.getStepId() != null) {
            String nodeId = stepNodeIds.get(log.getStepId());
            if (nodeId != null) {
                return nodeId;
            }
        }
        JsonNode metadata = log.getMetadata();
        if (metadata != null && metadata.isObject()) {
            JsonNode nodeId = metadata.get("nodeId");
            if (nodeId != null && nodeId.isTextual() && !nodeId.asText().isBlank()) {
                return nodeId.asText();
            }
        }
        return null;
    }

    private JsonNode maskNode(JsonNode node) {
        return node == null ? null : jsonMasker.maskNode(node);
    }

    private static void validatePage(int page, int size, Instant from, Instant to) {
        List<FieldViolation> violations = new ArrayList<>();
        if (page < 0) {
            violations.add(new FieldViolation("page", "must be zero or greater"));
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            violations.add(new FieldViolation("size", "must be between 1 and " + MAX_PAGE_SIZE));
        }
        if (from != null && to != null && from.isAfter(to)) {
            violations.add(new FieldViolation("from", "must not be after 'to'"));
        }
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }
    }

    // ---------- Phase 10 organization access ----------

    private java.util.Optional<UUID> resolveActiveOrganization(UUID actorId, OrganizationPermission permission) {
        if (organizationAccessPort == null) {
            return java.util.Optional.empty();
        }
        return organizationAccessPort.resolveOrganizationWithPermission(
                actorId, OrganizationContextHolder.get(), permission);
    }

    private Workflow loadAccessibleWorkflow(UUID actorId, UUID workflowId, OrganizationPermission permission) {
        if (organizationAccessPort == null) {
            return workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(workflowId, actorId)
                    .orElseThrow(() -> new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND));
        }
        Workflow workflow = workflowRepository.findByIdAndDeletedAtIsNull(workflowId)
                .orElseThrow(() -> new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND));
        if (workflow.getOrganizationId() == null) {
            if (!actorId.equals(workflow.getOwnerId())) {
                throw new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND);
            }
            return workflow;
        }
        if (!organizationAccessPort.isMember(actorId, workflow.getOrganizationId())) {
            throw new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND);
        }
        organizationAccessPort.requirePermission(
                actorId, workflow.getOrganizationId(), workflow.getOwnerId(), permission);
        return workflow;
    }

    private Execution loadAccessibleExecution(UUID actorId, UUID executionId, OrganizationPermission permission) {
        if (organizationAccessPort == null) {
            return executionRepository.findOwnedById(executionId, actorId)
                    .orElseThrow(() -> new TrigridException(ErrorCode.EXECUTION_NOT_FOUND));
        }
        Execution execution = executionRepository.findById(executionId)
                .orElseThrow(() -> new TrigridException(ErrorCode.EXECUTION_NOT_FOUND));
        try {
            loadAccessibleWorkflow(actorId, execution.getWorkflowId(), permission);
        } catch (TrigridException ex) {
            // Execution-scoped calls hide existence as EXECUTION_NOT_FOUND (Phase 1-9 contract);
            // permission failures (403) for members still propagate.
            if (ex.errorCode() == ErrorCode.WORKFLOW_NOT_FOUND) {
                throw new TrigridException(ErrorCode.EXECUTION_NOT_FOUND);
            }
            throw ex;
        }
        return execution;
    }

    /** Phase 10: organization of an execution's workflow (null for legacy), after access check. */
    @Transactional(readOnly = true)
    public UUID organizationIdOfExecution(UUID actorId, UUID executionId) {
        Execution execution = loadAccessibleExecution(actorId, executionId, OrganizationPermission.READ_EXECUTIONS);
        return workflowRepository.findByIdAndDeletedAtIsNull(execution.getWorkflowId())
                .map(Workflow::getOrganizationId).orElse(null);
    }

    private static Specification<Execution> ownedExecutionSpecification(
            UUID ownerId,
            UUID workflowId,
            ExecutionStatus status,
            Instant from,
            Instant to) {
        return ownedExecutionSpecification(ownerId, workflowId, status, from, to, java.util.Optional.empty(), java.util.Set.of());
    }

    private static Specification<Execution> ownedExecutionSpecification(
            UUID ownerId,
            UUID workflowId,
            ExecutionStatus status,
            Instant from,
            Instant to,
            java.util.Optional<UUID> activeOrganizationId,
            java.util.Set<UUID> visibleOrganizationIds) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            Subquery<UUID> ownedWorkflow = query.subquery(UUID.class);
            Root<Workflow> workflowRoot = ownedWorkflow.from(Workflow.class);
            ownedWorkflow.select(workflowRoot.get("id"));
            if (activeOrganizationId.isPresent()) {
                ownedWorkflow.where(
                        cb.equal(workflowRoot.get("id"), root.get("workflowId")),
                        cb.isNull(workflowRoot.get("deletedAt")),
                        cb.or(
                                cb.equal(workflowRoot.get("organizationId"), activeOrganizationId.get()),
                                cb.and(cb.isNull(workflowRoot.get("organizationId")),
                                        cb.equal(workflowRoot.get("ownerId"), ownerId))));
            } else if (visibleOrganizationIds != null && !visibleOrganizationIds.isEmpty()) {
                ownedWorkflow.where(
                        cb.equal(workflowRoot.get("id"), root.get("workflowId")),
                        cb.isNull(workflowRoot.get("deletedAt")),
                        cb.or(
                                cb.equal(workflowRoot.get("ownerId"), ownerId),
                                workflowRoot.get("organizationId").in(visibleOrganizationIds)));
            } else {
                ownedWorkflow.where(
                        cb.equal(workflowRoot.get("id"), root.get("workflowId")),
                        cb.equal(workflowRoot.get("ownerId"), ownerId),
                        cb.isNull(workflowRoot.get("deletedAt")));
            }
            predicates.add(cb.exists(ownedWorkflow));
            if (workflowId != null) {
                predicates.add(cb.equal(root.get("workflowId"), workflowId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.<Instant>get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.<Instant>get("createdAt"), to));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
