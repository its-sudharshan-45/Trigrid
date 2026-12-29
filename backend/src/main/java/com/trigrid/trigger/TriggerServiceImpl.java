package com.trigrid.trigger;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.execution.Execution;
import com.trigrid.execution.ExecutionJob;
import com.trigrid.execution.ExecutionJobQueue;
import com.trigrid.execution.ExecutionLifecycleService;
import com.trigrid.execution.ExecutionLifecycleService.ExecutionCreation;
import com.trigrid.execution.ExecutionTriggerType;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowRepository;
import com.trigrid.workflow.WorkflowStatus;
import com.trigrid.workflow.dto.WorkflowValidationDetail;
import com.trigrid.workflow.WorkflowValidator;
import com.trigrid.workflow.WorkflowValidator.ValidationResult;
import com.trigrid.workflow.WorkflowVersion;
import com.trigrid.workflow.WorkflowVersionRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Unified trigger entry point (docs/05_API_DOCUMENTATION.md §6.7/§7 and
 * docs/06_WORKFLOW_ENGINE.md §6). Manual runs work for any non-deleted workflow
 * against the latest (or requested) version after full validation; webhook,
 * schedule, and app-event triggers require an {@code ACTIVE} workflow and run
 * its active version.
 */
@Slf4j
@Service
public class TriggerServiceImpl implements TriggerService {

    private final WorkflowRepository workflowRepository;
    private final WorkflowVersionRepository workflowVersionRepository;
    private final WorkflowValidator workflowValidator;
    private final ExecutionLifecycleService lifecycleService;
    private final ExecutionJobQueue jobQueue;

    /** Phase 10: optional in unit tests (null = legacy owner-only behavior). */
    private OrganizationAccessPort organizationAccessPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    public TriggerServiceImpl(
            WorkflowRepository workflowRepository,
            WorkflowVersionRepository workflowVersionRepository,
            WorkflowValidator workflowValidator,
            ExecutionLifecycleService lifecycleService,
            ExecutionJobQueue jobQueue) {
        this.workflowRepository = Objects.requireNonNull(workflowRepository, "workflowRepository");
        this.workflowVersionRepository =
                Objects.requireNonNull(workflowVersionRepository, "workflowVersionRepository");
        this.workflowValidator = Objects.requireNonNull(workflowValidator, "workflowValidator");
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService");
        this.jobQueue = Objects.requireNonNull(jobQueue, "jobQueue");
    }

    @Override
    public ExecutionCreationResult fire(TriggerRequest request) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(request.workflowId(), "workflowId");
        ExecutionTriggerType triggerType = parseTriggerType(request.triggerType());

        JsonNode payload = request.payload() == null
                ? Execution.emptyPayload()
                : request.payload().deepCopy();

        return switch (triggerType) {
            case MANUAL -> fireManual(request, payload);
            case WEBHOOK, SCHEDULE, APP_EVENT -> fireActive(request, triggerType, payload);
            case RETRY -> throw new ValidationException(List.of(
                    new FieldViolation("triggerType", "RETRY triggers cannot be fired directly")));
            case SUB_WORKFLOW -> throw new ValidationException(List.of(
                    new FieldViolation("triggerType", "SUB_WORKFLOW triggers cannot be fired directly")));
        };
    }

    private ExecutionCreationResult fireManual(TriggerRequest request, JsonNode payload) {
        if (request.userId() == null) {
            throw new ValidationException(List.of(
                    new FieldViolation("userId", "is required for manual runs")));
        }
        if (request.version() != null && request.version() < 1) {
            throw new ValidationException(List.of(
                    new FieldViolation("version", "must be at least 1")));
        }
        Workflow workflow = loadAccessibleForManualRun(request.workflowId(), request.userId());

        int versionNumber = request.version() != null ? request.version() : workflow.getLatestVersion();
        WorkflowVersion version = workflowVersionRepository
                .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                        workflow.getId(), versionNumber, request.userId())
                .or(() -> workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowDeletedAtIsNull(workflow.getId(), versionNumber))
                .orElseThrow(() -> new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND));

        // Runtime references (integrations/accounts) resolve against the workflow owner,
        // exactly like the execution engine; actors only need EXECUTE permission.
        // Legacy runs validate as the actor (the owner, enforced above).
        UUID validationOwnerId = organizationAccessPort != null && workflow.getOrganizationId() != null
                ? workflow.getOwnerId()
                : request.userId();
        ValidationResult validation =
                workflowValidator.validate(version.getDefinition(), validationOwnerId, true);
        if (!validation.valid()) {
            List<WorkflowValidationDetail> details = validation.errors().stream()
                    .map(error -> new WorkflowValidationDetail(
                            error.nodeId(), error.code(), error.message()))
                    .toList();
            throw new TrigridException(
                    ErrorCode.WORKFLOW_INVALID, ErrorCode.WORKFLOW_INVALID.defaultMessage(), details);
        }

        return createAndEnqueue(
                workflow.getId(), version.getId(), ExecutionTriggerType.MANUAL, payload,
                request.idempotencyKey());
    }

    private Workflow loadAccessibleForManualRun(UUID workflowId, UUID actorId) {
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
                actorId, workflow.getOrganizationId(), workflow.getOwnerId(), OrganizationPermission.EXECUTE_WORKFLOWS);
        return workflow;
    }

    private ExecutionCreationResult fireActive(
            TriggerRequest request, ExecutionTriggerType triggerType, JsonNode payload) {
        Workflow workflow = workflowRepository
                .findRuntimeById(request.workflowId())
                .orElseThrow(() -> new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND));
        if (workflow.getStatus() != WorkflowStatus.ACTIVE || workflow.getActiveVersion() == null) {
            throw new TrigridException(ErrorCode.WORKFLOW_NOT_ACTIVE);
        }
        WorkflowVersion activeVersion = workflow.getActiveVersion();
        return createAndEnqueue(
                workflow.getId(), activeVersion.getId(), triggerType, payload, request.idempotencyKey(),
                request.metadata());
    }

    private ExecutionCreationResult createAndEnqueue(
            UUID workflowId,
            UUID workflowVersionId,
            ExecutionTriggerType triggerType,
            JsonNode payload,
            String idempotencyKey) {
        return createAndEnqueue(workflowId, workflowVersionId, triggerType, payload, idempotencyKey, null);
    }

    private ExecutionCreationResult createAndEnqueue(
            UUID workflowId,
            UUID workflowVersionId,
            ExecutionTriggerType triggerType,
            JsonNode payload,
            String idempotencyKey,
            JsonNode metadata) {
        ExecutionCreation creation = metadata == null
                ? lifecycleService.create(workflowId, workflowVersionId, triggerType, payload, idempotencyKey)
                : lifecycleService.create(
                        workflowId, workflowVersionId, triggerType, payload, idempotencyKey, null, null, 0, metadata);
        if (!creation.duplicate()) {
            jobQueue.enqueue(new ExecutionJob(creation.executionId(), 1));
        }
        log.info(
                "Execution triggered workflowId={} executionId={} type={} duplicate={}",
                workflowId, creation.executionId(), triggerType, creation.duplicate());
        return new ExecutionCreationResult(
                creation.executionId(), creation.status().name(), creation.duplicate());
    }

    private static ExecutionTriggerType parseTriggerType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException(List.of(
                    new FieldViolation("triggerType", "is required")));
        }
        try {
            return ExecutionTriggerType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(List.of(
                    new FieldViolation("triggerType", "has an unsupported value")));
        }
    }
}
