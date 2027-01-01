package com.trigrid.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.port.AuditRecorderPort;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.port.WebhookSecretPort;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import com.trigrid.common.security.OrganizationContextHolder;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.workflow.WorkflowValidator.ValidationError;
import com.trigrid.workflow.WorkflowValidator.ValidationResult;
import com.trigrid.workflow.dto.ActivateWorkflowRequest;
import com.trigrid.workflow.dto.CreateWorkflowRequest;
import com.trigrid.workflow.dto.RestoreWorkflowVersionRequest;
import com.trigrid.workflow.dto.RotateWebhookSecretResponse;
import com.trigrid.workflow.dto.RotateWebhookTokenResponse;
import com.trigrid.workflow.dto.UpdateWorkflowRequest;
import com.trigrid.workflow.dto.WorkflowCreatedResponse;
import com.trigrid.workflow.dto.WorkflowDefinition;
import com.trigrid.workflow.dto.WorkflowResponse;
import com.trigrid.workflow.dto.WorkflowStatusResponse;
import com.trigrid.workflow.dto.WorkflowSummaryResponse;
import com.trigrid.workflow.dto.WorkflowValidationDetail;
import com.trigrid.workflow.dto.WorkflowVersionResponse;
import com.trigrid.workflow.dto.WorkflowVersionSummaryResponse;
import jakarta.persistence.criteria.Predicate;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Workflow CRUD operations: create with an initial immutable version, get, list
 * with pagination/search/filter, and soft delete.
 *
 * <p>Every operation is scoped to the authenticated owner. Missing workflows and
 * workflows owned by another user both produce {@code 404 WORKFLOW_NOT_FOUND} so
 * resource existence is never disclosed.</p>
 */
@Slf4j
@Service
public class WorkflowService {

    public static final int MAX_NAME_LENGTH = 150;
    public static final int MAX_DESCRIPTION_LENGTH = 1000;
    public static final int MAX_CHANGE_NOTE_LENGTH = 255;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private static final Set<String> SORTABLE_FIELDS = Set.of("updatedAt", "createdAt", "name", "status");
    private static final char LIKE_ESCAPE = '\\';
    private static final Sort DEFAULT_SORT =
            Sort.by(Sort.Direction.DESC, "updatedAt").and(Sort.by(Sort.Direction.ASC, "id"));

    private final WorkflowRepository workflowRepository;
    private final WorkflowVersionRepository workflowVersionRepository;
    private final WorkflowValidator workflowValidator;
    private final WorkflowDefinitionJsonMapper definitionJsonMapper;
    private final WorkflowTriggerManager workflowTriggerManager;
    private final Clock clock;
    private final WebhookSecretPort webhookSecretPort;
    private final WebhookTokenService webhookTokenService;

    /** Phase 10: optional in unit tests (null = legacy owner-only behavior). */
    private OrganizationAccessPort organizationAccessPort;

    @Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    /** Phase 11: optional in unit tests (null = no audit recording). */
    private AuditRecorderPort auditRecorderPort;

    @Autowired(required = false)
    public void setAuditRecorderPort(AuditRecorderPort auditRecorderPort) {
        this.auditRecorderPort = auditRecorderPort;
    }

    private void recordWorkflowAudit(
            UUID actorId, Workflow workflow, AuditActionType action, Map<String, Object> metadata) {
        if (auditRecorderPort != null && workflow != null) {
            auditRecorderPort.record(AuditRecorderPort.AuditEventCommand.of(
                    actorId, workflow.getOrganizationId(), action,
                    AuditResourceType.WORKFLOW, workflow.getId(), workflow.getName())
                    .withMetadata(metadata));
        }
    }

    public WorkflowService(
            WorkflowRepository workflowRepository,
            WorkflowVersionRepository workflowVersionRepository,
            WorkflowValidator workflowValidator,
            WorkflowDefinitionJsonMapper definitionJsonMapper,
            WorkflowTriggerManager workflowTriggerManager,
            Clock clock) {
        this(workflowRepository, workflowVersionRepository, workflowValidator, definitionJsonMapper,
                workflowTriggerManager, clock, null, null);
    }

    @Autowired
    public WorkflowService(
            WorkflowRepository workflowRepository,
            WorkflowVersionRepository workflowVersionRepository,
            WorkflowValidator workflowValidator,
            WorkflowDefinitionJsonMapper definitionJsonMapper,
            WorkflowTriggerManager workflowTriggerManager,
            Clock clock,
            WebhookSecretPort webhookSecretPort,
            WebhookTokenService webhookTokenService) {
        this.workflowRepository = workflowRepository;
        this.workflowVersionRepository = workflowVersionRepository;
        this.workflowValidator = workflowValidator;
        this.definitionJsonMapper = definitionJsonMapper;
        this.workflowTriggerManager = workflowTriggerManager;
        this.clock = clock;
        this.webhookSecretPort = webhookSecretPort;
        this.webhookTokenService = webhookTokenService;
    }

    @Transactional
    public WorkflowCreatedResponse create(UUID ownerId, CreateWorkflowRequest request) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(request, "request");

        String name = request.name() == null ? "" : request.name().trim();
        String description = request.description();
        List<FieldViolation> violations = new ArrayList<>();
        validateName(name, violations);
        validateDescription(description, violations);
        addDefinitionValidationViolations(request.definition(), ownerId, violations);
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }

        JsonNode definitionJson = canonicalDefinitionJson(request.definition());

        if (workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndDeletedAtIsNull(ownerId, name)) {
            throw new TrigridException(ErrorCode.WORKFLOW_NAME_TAKEN);
        }

        Workflow workflow = new Workflow(ownerId, resolveOrganizationForWrite(ownerId).orElse(null), name, description);
        WorkflowVersion initialVersion = new WorkflowVersion(workflow, 1, definitionJson, null, ownerId);
        workflow.addVersion(initialVersion);
        Optional<WorkflowTriggerManager.IssuedWebhook> issuedWebhook =
                workflowTriggerManager.provisionOnCreate(workflow, definitionJson);

        Workflow saved;
        try {
            saved = workflowRepository.saveAndFlush(workflow);
        } catch (DataIntegrityViolationException ex) {
            // The partial unique index on (owner_id, lower(name)) is the final concurrency guard.
            log.warn("Workflow creation conflict for ownerId={}", ownerId);
            throw new TrigridException(
                    ErrorCode.WORKFLOW_NAME_TAKEN, ErrorCode.WORKFLOW_NAME_TAKEN.defaultMessage(), ex);
        }

        recordWorkflowAudit(ownerId, saved, AuditActionType.WORKFLOW_CREATED, Map.of("version", 1));
        log.info("Workflow created workflowId={} ownerId={}", saved.getId(), ownerId);
        WorkflowCreatedResponse.WebhookInfo webhook = issuedWebhook
                .map(webhookInfo ->
                        new WorkflowCreatedResponse.WebhookInfo(webhookInfo.url(), true))
                .orElse(null);
        return new WorkflowCreatedResponse(
                saved.getId(),
                saved.getName(),
                saved.getStatus(),
                saved.getLatestVersion(),
                webhook,
                saved.getCreatedAt());
    }

    @Transactional
    public WorkflowSummaryResponse update(UUID ownerId, UUID workflowId, UpdateWorkflowRequest request) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(workflowId, "workflowId");
        Objects.requireNonNull(request, "request");

        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.MANAGE_WORKFLOWS);

        String name = request.name() == null ? "" : request.name().trim();
        String description = request.description();
        String changeNote = request.changeNote();
        Integer baseVersion = request.baseVersion();
        List<FieldViolation> violations = new ArrayList<>();
        validateName(name, violations);
        validateDescription(description, violations);
        if (changeNote != null && changeNote.length() > MAX_CHANGE_NOTE_LENGTH) {
            violations.add(new FieldViolation(
                    "changeNote", "must be at most " + MAX_CHANGE_NOTE_LENGTH + " characters"));
        }
        if (baseVersion == null) {
            violations.add(new FieldViolation("baseVersion", "is required"));
        } else if (baseVersion < 1) {
            violations.add(new FieldViolation("baseVersion", "must be at least 1"));
        }
        addDefinitionValidationViolations(request.definition(), ownerId, violations);
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }

        JsonNode definitionJson = canonicalDefinitionJson(request.definition());

        if (baseVersion.intValue() != workflow.getLatestVersion()) {
            throw new TrigridException(ErrorCode.VERSION_CONFLICT);
        }
        if (workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndIdNotAndDeletedAtIsNull(
                ownerId, name, workflowId)) {
            throw new TrigridException(ErrorCode.WORKFLOW_NAME_TAKEN);
        }

        int nextVersionNumber = workflow.getLatestVersion() + 1;
        WorkflowVersion newVersion = new WorkflowVersion(
                workflow, nextVersionNumber, definitionJson, changeNote, ownerId);
        try {
            workflowVersionRepository.saveAndFlush(newVersion);
        } catch (DataIntegrityViolationException ex) {
            // Concurrent saves based on the same version race on
            // (workflow_id, version_number); the unique constraint picks one winner.
            log.warn(
                    "Workflow version conflict workflowId={} baseVersion={}",
                    workflowId,
                    baseVersion);
            throw new TrigridException(
                    ErrorCode.VERSION_CONFLICT, ErrorCode.VERSION_CONFLICT.defaultMessage(), ex);
        }

        workflow.updateDetails(name, description);
        workflow.recordLatestVersion(nextVersionNumber);
        if (workflow.getStatus() != WorkflowStatus.ACTIVE) {
            workflowTriggerManager.syncForInactiveWorkflow(workflow, definitionJson);
        }
        try {
            workflowRepository.saveAndFlush(workflow);
        } catch (DataIntegrityViolationException ex) {
            // The partial unique index on (owner_id, lower(name)) covers concurrent renames.
            log.warn("Workflow update name conflict workflowId={} ownerId={}", workflowId, ownerId);
            throw new TrigridException(
                    ErrorCode.WORKFLOW_NAME_TAKEN, ErrorCode.WORKFLOW_NAME_TAKEN.defaultMessage(), ex);
        }

        JsonNode selectedDefinition = workflow.getStatus() == WorkflowStatus.ACTIVE
                        && workflow.getActiveVersion() != null
                ? workflow.getActiveVersion().getDefinition()
                : definitionJson;
        recordWorkflowAudit(ownerId, workflow, AuditActionType.WORKFLOW_UPDATED,
                Map.of("version", nextVersionNumber));
        log.info(
                "Workflow updated workflowId={} version={} ownerId={}",
                workflowId,
                nextVersionNumber,
                ownerId);
        return new WorkflowSummaryResponse(
                workflow.getId(),
                workflow.getName(),
                workflow.getDescription(),
                workflow.getStatus(),
                deriveTriggerType(selectedDefinition),
                workflow.getLatestVersion(),
                null,
                workflow.getUpdatedAt());
    }

    @Transactional(readOnly = true)
    public WorkflowResponse get(UUID ownerId, UUID workflowId) {
        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.READ_WORKFLOWS);
        WorkflowVersion version = resolveSelectedVersion(workflow, ownerId);
        WorkflowDefinition definition = readDefinition(workflow, version);
        WorkflowTriggerType triggerType = deriveTriggerType(version.getDefinition());
        WorkflowResponse.TriggerInfo trigger = triggerType == null
                ? null
                : new WorkflowResponse.TriggerInfo(
                        triggerType, workflowTriggerManager.isEnabled(workflow, triggerType));
        Integer activeVersion = workflow.getActiveVersion() == null
                ? null
                : workflow.getActiveVersion().getVersionNumber();
        return new WorkflowResponse(
                workflow.getId(),
                workflow.getName(),
                workflow.getDescription(),
                workflow.getStatus(),
                workflow.getLatestVersion(),
                activeVersion,
                definition,
                trigger,
                workflow.getCreatedAt(),
                workflow.getUpdatedAt());
    }

    @Transactional
    public WorkflowStatusResponse activate(
            UUID ownerId, UUID workflowId, ActivateWorkflowRequest request) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(workflowId, "workflowId");

        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.MANAGE_WORKFLOWS);
        int versionNumber = request == null || request.version() == null
                ? workflow.getLatestVersion()
                : request.version();
        WorkflowVersion version = findAccessibleVersion(workflowId, versionNumber, ownerId)
                .orElseThrow(() -> new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND));
        ValidationResult validation = workflowValidator.validate(version.getDefinition(), ownerId, true);
        if (!validation.valid()) {
            throw invalidWorkflowException(validation);
        }

        workflow.activate(version);
        workflowTriggerManager.activate(workflow, version.getDefinition(), clock.instant());
        String issuedSecret = provisionWebhookSecretIfRequired(workflow, ownerId);
        workflowRepository.saveAndFlush(workflow);
        recordWorkflowAudit(ownerId, workflow, AuditActionType.WORKFLOW_ACTIVATED,
                Map.of("version", version.getVersionNumber()));
        log.info(
                "Workflow activated workflowId={} version={} ownerId={}",
                workflowId,
                version.getVersionNumber(),
                ownerId);
        return new WorkflowStatusResponse(
                workflow.getId(), workflow.getStatus(), version.getVersionNumber(), issuedSecret);
    }

    /**
     * Phase 7: when the activated definition requires webhook signatures and
     * no secret is stored yet, provision one (shown once in the response).
     */
    private String provisionWebhookSecretIfRequired(Workflow workflow, UUID ownerId) {
        if (webhookSecretPort == null) {
            return null;
        }
        WorkflowTrigger trigger = webhookTrigger(workflow);
        if (trigger == null || trigger.getWebhookSecretEnc() != null) {
            return null;
        }
        JsonNode config = trigger.getConfig();
        JsonNode requireSignature = config == null ? null : config.get("requireSignature");
        if (requireSignature == null || !requireSignature.isBoolean() || !requireSignature.booleanValue()) {
            return null;
        }
        WebhookSecretPort.GeneratedSecret generated =
                webhookSecretPort.provision(workflow.getId(), ownerId);
        trigger.updateWebhookCredentials(trigger.getWebhookTokenHash(), generated.encrypted());
        return generated.plaintext();
    }

    @Transactional
    public RotateWebhookTokenResponse rotateWebhookToken(UUID ownerId, UUID workflowId) {
        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.MANAGE_WORKFLOWS);
        WorkflowTrigger trigger = webhookTrigger(workflow);
        if (trigger == null || webhookTokenService == null) {
            throw new TrigridException(ErrorCode.WEBHOOK_NOT_FOUND);
        }
        WebhookTokenService.GeneratedToken generated = webhookTokenService.generate();
        trigger.updateWebhookCredentials(generated.tokenHash(), trigger.getWebhookSecretEnc());
        workflowRepository.saveAndFlush(workflow);
        recordWorkflowAudit(ownerId, workflow, AuditActionType.WORKFLOW_WEBHOOK_SECRET_ROTATED,
                Map.of("credentialType", "TOKEN"));
        log.info("Webhook token rotated workflowId={} ownerId={}", workflowId, ownerId);
        return new RotateWebhookTokenResponse(webhookTokenService.webhookUrl(generated.token()), true);
    }

    @Transactional
    public RotateWebhookSecretResponse rotateWebhookSecret(UUID ownerId, UUID workflowId) {
        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.MANAGE_WORKFLOWS);
        WorkflowTrigger trigger = webhookTrigger(workflow);
        if (trigger == null || trigger.getWebhookTokenHash() == null || webhookSecretPort == null) {
            throw new TrigridException(ErrorCode.WEBHOOK_NOT_FOUND);
        }
        WebhookSecretPort.GeneratedSecret generated =
                webhookSecretPort.provision(workflow.getId(), ownerId);
        trigger.updateWebhookCredentials(trigger.getWebhookTokenHash(), generated.encrypted());
        workflowRepository.saveAndFlush(workflow);
        recordWorkflowAudit(ownerId, workflow, AuditActionType.WORKFLOW_WEBHOOK_SECRET_ROTATED,
                Map.of("credentialType", "SECRET"));
        log.info("Webhook secret rotated workflowId={} ownerId={}", workflowId, ownerId);
        return new RotateWebhookSecretResponse(generated.plaintext(), true);
    }

    private static WorkflowTrigger webhookTrigger(Workflow workflow) {
        return workflow.getTriggers().stream()
                .filter(t -> t.getType() == WorkflowTriggerType.WEBHOOK)
                .findFirst()
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public List<WorkflowVersionSummaryResponse> listVersions(UUID ownerId, UUID workflowId) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(workflowId, "workflowId");

        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.READ_WORKFLOWS);
        return listAccessibleVersions(workflowId, ownerId)
                .stream()
                .map(version -> new WorkflowVersionSummaryResponse(
                        version.getVersionNumber(),
                        version.getChangeNote(),
                        version.getCreatedAt(),
                        isVersionActive(workflow, version)))
                .toList();
    }

    @Transactional(readOnly = true)
    public WorkflowVersionResponse getVersion(UUID ownerId, UUID workflowId, int versionNumber) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(workflowId, "workflowId");

        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.READ_WORKFLOWS);
        if (versionNumber < 1) {
            throw new ValidationException(List.of(new FieldViolation("n", "must be at least 1")));
        }
        WorkflowVersion version = findAccessibleVersion(workflowId, versionNumber, ownerId)
                .orElseThrow(() -> new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND));
        return toVersionResponse(workflow, version);
    }

    @Transactional
    public WorkflowStatusResponse deactivate(UUID ownerId, UUID workflowId) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(workflowId, "workflowId");

        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.MANAGE_WORKFLOWS);
        workflow.deactivate();
        workflowTriggerManager.disableAll(workflow);
        workflowRepository.saveAndFlush(workflow);
        Integer activeVersion = workflow.getActiveVersion() == null
                ? null
                : workflow.getActiveVersion().getVersionNumber();
        recordWorkflowAudit(ownerId, workflow, AuditActionType.WORKFLOW_DEACTIVATED, Map.of());
        log.info("Workflow deactivated workflowId={} ownerId={}", workflowId, ownerId);
        return new WorkflowStatusResponse(workflow.getId(), workflow.getStatus(), activeVersion);
    }

    @Transactional
    public WorkflowVersionResponse restoreVersion(
            UUID ownerId,
            UUID workflowId,
            int sourceVersionNumber,
            RestoreWorkflowVersionRequest request) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(workflowId, "workflowId");

        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.MANAGE_WORKFLOWS);
        String changeNote = request == null ? null : request.changeNote();
        List<FieldViolation> violations = new ArrayList<>();
        if (sourceVersionNumber < 1) {
            violations.add(new FieldViolation("n", "must be at least 1"));
        }
        if (changeNote != null && changeNote.length() > MAX_CHANGE_NOTE_LENGTH) {
            violations.add(new FieldViolation(
                    "changeNote", "must be at most " + MAX_CHANGE_NOTE_LENGTH + " characters"));
        }
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }

        WorkflowVersion sourceVersion = findAccessibleVersion(workflowId, sourceVersionNumber, ownerId)
                .orElseThrow(() -> new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND));

        int nextVersionNumber = workflow.getLatestVersion() + 1;
        JsonNode restoredDefinition = sourceVersion.getDefinition();
        WorkflowVersion restoredVersion = new WorkflowVersion(
                workflow,
                nextVersionNumber,
                restoredDefinition,
                sourceVersion.getSchemaVersion(),
                changeNote,
                ownerId);
        try {
            workflowVersionRepository.saveAndFlush(restoredVersion);
        } catch (DataIntegrityViolationException ex) {
            // Concurrent saves race on (workflow_id, version_number); the unique
            // constraint keeps the history append-only with a single winner.
            log.warn(
                    "Workflow restore version conflict workflowId={} sourceVersion={}",
                    workflowId,
                    sourceVersionNumber);
            throw new TrigridException(
                    ErrorCode.VERSION_CONFLICT, ErrorCode.VERSION_CONFLICT.defaultMessage(), ex);
        }

        workflow.recordLatestVersion(nextVersionNumber);
        if (workflow.getStatus() != WorkflowStatus.ACTIVE) {
            workflowTriggerManager.syncForInactiveWorkflow(workflow, restoredDefinition);
        }
        try {
            workflowRepository.saveAndFlush(workflow);
        } catch (DataIntegrityViolationException ex) {
            log.warn("Workflow restore save conflict workflowId={} ownerId={}", workflowId, ownerId);
            throw new TrigridException(
                    ErrorCode.VERSION_CONFLICT, ErrorCode.VERSION_CONFLICT.defaultMessage(), ex);
        }

        log.info(
                "Workflow version restored workflowId={} sourceVersion={} newVersion={} ownerId={}",
                workflowId,
                sourceVersionNumber,
                nextVersionNumber,
                ownerId);
        return toVersionResponse(workflow, restoredVersion);
    }

    @Transactional(readOnly = true)
    public WorkflowPage list(
            UUID ownerId,
            int page,
            int size,
            WorkflowStatus status,
            String query,
            String sortParam) {
        List<FieldViolation> violations = new ArrayList<>();
        if (page < 0) {
            violations.add(new FieldViolation("page", "must be zero or greater"));
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            violations.add(new FieldViolation("size", "must be between 1 and " + MAX_PAGE_SIZE));
        }
        Sort sort = parseSort(sortParam, violations);
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }

        Pageable pageable = PageRequest.of(page, size, sort);
        // Phase 10: scope to the active organization when one is selected;
        // otherwise own workflows plus workflows of organizations the user belongs to.
        Optional<UUID> activeOrg = organizationAccessPort == null
                ? Optional.empty()
                : organizationAccessPort.resolveOrganizationWithPermission(
                        ownerId, OrganizationContextHolder.get(), OrganizationPermission.READ_WORKFLOWS);
        java.util.Set<UUID> visibleOrgs = organizationAccessPort == null
                ? Set.of()
                : organizationAccessPort.organizationIdsOf(ownerId);
        Page<Workflow> result = workflowRepository.findAll(
                ownedWorkflowSpecification(ownerId, status, normalizeSearch(query), activeOrg, visibleOrgs), pageable);
        Map<UUID, WorkflowVersion> selectedVersions =
                loadSelectedVersions(result.getContent(), ownerId);
        List<WorkflowSummaryResponse> items = result.getContent().stream()
                .map(workflow -> toSummary(workflow, selectedVersions.get(workflow.getId())))
                .toList();
        return new WorkflowPage(
                items,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages());
    }

    @Transactional
    public void delete(UUID ownerId, UUID workflowId) {
        Workflow workflow = loadAccessibleWorkflow(ownerId, workflowId, OrganizationPermission.MANAGE_WORKFLOWS);
        workflow.softDelete(clock.instant());
        for (WorkflowTrigger trigger : workflow.getTriggers()) {
            trigger.disable();
        }
        workflowRepository.saveAndFlush(workflow);
        recordWorkflowAudit(ownerId, workflow, AuditActionType.WORKFLOW_DELETED, Map.of());
        log.info("Workflow soft-deleted workflowId={} ownerId={}", workflowId, ownerId);
    }

    private Workflow loadOwnedWorkflow(UUID ownerId, UUID workflowId) {
        return workflowRepository
                .findByIdAndOwnerIdAndDeletedAtIsNull(workflowId, ownerId)
                .orElseThrow(() -> new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND));
    }

    // ---------- Phase 10 organization access ----------

    private Optional<UUID> resolveOrganizationForWrite(UUID userId) {
        if (organizationAccessPort == null) {
            return Optional.empty();
        }
        return organizationAccessPort.resolveOrganizationWithPermission(
                userId, OrganizationContextHolder.get(), OrganizationPermission.MANAGE_WORKFLOWS);
    }

    /**
     * Loads a workflow the actor may access. Legacy (org == null): owner only.
     * Org workflow: non-member gets 404 (existence hiding); member without the
     * permission gets 403 from the port.
     */
    private Workflow loadAccessibleWorkflow(UUID ownerId, UUID workflowId, OrganizationPermission permission) {
        if (organizationAccessPort == null) {
            return loadOwnedWorkflow(ownerId, workflowId);
        }
        Workflow workflow = workflowRepository.findByIdAndDeletedAtIsNull(workflowId)
                .orElseThrow(() -> new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND));
        if (workflow.getOrganizationId() == null) {
            if (!ownerId.equals(workflow.getOwnerId())) {
                throw new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND);
            }
            return workflow;
        }
        if (!organizationAccessPort.isMember(ownerId, workflow.getOrganizationId())) {
            throw new TrigridException(ErrorCode.WORKFLOW_NOT_FOUND);
        }
        organizationAccessPort.requirePermission(
                ownerId, workflow.getOrganizationId(), workflow.getOwnerId(), permission);
        return workflow;
    }

    private Optional<WorkflowVersion> findAccessibleVersion(UUID workflowId, int versionNumber, UUID actorId) {
        Optional<WorkflowVersion> owned = workflowVersionRepository
                .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                        workflowId, versionNumber, actorId);
        if (owned.isPresent() || organizationAccessPort == null) {
            return owned;
        }
        return workflowVersionRepository
                .findByWorkflowIdAndVersionNumberAndWorkflowDeletedAtIsNull(workflowId, versionNumber);
    }

    private List<WorkflowVersion> listAccessibleVersions(UUID workflowId, UUID actorId) {
        List<WorkflowVersion> owned = workflowVersionRepository
                .findByWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNullOrderByVersionNumberDesc(
                        workflowId, actorId);
        if (!owned.isEmpty() || organizationAccessPort == null) {
            return owned;
        }
        return workflowVersionRepository
                .findByWorkflowIdAndWorkflowDeletedAtIsNullOrderByVersionNumberDesc(workflowId);
    }

    private static TrigridException invalidWorkflowException(ValidationResult validation) {
        List<WorkflowValidationDetail> details = validation.errors().stream()
                .map(error -> new WorkflowValidationDetail(
                        error.nodeId(), error.code(), error.message()))
                .toList();
        return new TrigridException(
                ErrorCode.WORKFLOW_INVALID,
                ErrorCode.WORKFLOW_INVALID.defaultMessage(),
                details);
    }

    private static void validateName(String name, List<FieldViolation> violations) {
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            violations.add(new FieldViolation(
                    "name", "must be between 1 and " + MAX_NAME_LENGTH + " characters"));
        }
    }

    private static void validateDescription(String description, List<FieldViolation> violations) {
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            violations.add(new FieldViolation(
                    "description", "must be at most " + MAX_DESCRIPTION_LENGTH + " characters"));
        }
    }

    private JsonNode canonicalDefinitionJson(JsonNode definition) {
        try {
            WorkflowDefinition canonicalDefinition = definitionJsonMapper.fromJson(definition);
            return definitionJsonMapper.toJson(canonicalDefinition);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(List.of(new FieldViolation("definition", "has an invalid shape")));
        }
    }

    private void addDefinitionValidationViolations(
            JsonNode definition, UUID ownerId, List<FieldViolation> violations) {
        ValidationResult result = workflowValidator.validate(definition, ownerId, false);
        for (ValidationError error : result.errors()) {
            violations.add(new FieldViolation("definition", formatValidationError(error)));
        }
    }

    private static String formatValidationError(ValidationError error) {
        StringBuilder message = new StringBuilder();
        if (error.nodeId() != null && !error.nodeId().isBlank()) {
            message.append("node '").append(error.nodeId()).append("': ");
        }
        message.append(error.code()).append(" - ").append(error.message());
        return message.toString();
    }

    private WorkflowVersion resolveSelectedVersion(Workflow workflow, UUID ownerId) {
        if (workflow.getStatus() == WorkflowStatus.ACTIVE && workflow.getActiveVersion() != null) {
            UUID activeVersionId = workflow.getActiveVersion().getId();
            Optional<WorkflowVersion> owned = workflowVersionRepository
                    .findByIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(activeVersionId, ownerId);
            if (owned.isPresent() || organizationAccessPort == null) {
                return owned.orElseThrow(() -> unreadableVersion(workflow));
            }
            return workflowVersionRepository.findByIdAndWorkflowDeletedAtIsNull(activeVersionId)
                    .orElseThrow(() -> unreadableVersion(workflow));
        }
        return findAccessibleVersion(workflow.getId(), workflow.getLatestVersion(), ownerId)
                .orElseThrow(() -> unreadableVersion(workflow));
    }

    private WorkflowVersionResponse toVersionResponse(Workflow workflow, WorkflowVersion version) {
        return new WorkflowVersionResponse(
                version.getVersionNumber(),
                version.getChangeNote(),
                version.getCreatedAt(),
                version.getSchemaVersion(),
                readDefinition(workflow, version),
                isVersionActive(workflow, version));
    }

    /**
     * A version is active only while the workflow itself is active. Deactivation
     * retains {@code active_version_id} for history, but no version executes then.
     */
    private static boolean isVersionActive(Workflow workflow, WorkflowVersion version) {
        return workflow.getStatus() == WorkflowStatus.ACTIVE
                && workflow.getActiveVersion() != null
                && workflow.getActiveVersion().getVersionNumber() == version.getVersionNumber();
    }

    private WorkflowDefinition readDefinition(Workflow workflow, WorkflowVersion version) {
        try {
            return definitionJsonMapper.fromJson(version.getDefinition());
        } catch (IllegalArgumentException ex) {
            log.error(
                    "Stored workflow definition is unreadable workflowId={} versionId={}",
                    workflow.getId(),
                    version.getId());
            throw new TrigridException(
                    ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.defaultMessage(), ex);
        }
    }

    private static TrigridException unreadableVersion(Workflow workflow) {
        return new TrigridException(ErrorCode.INTERNAL_ERROR);
    }

    private Map<UUID, WorkflowVersion> loadSelectedVersions(List<Workflow> workflows, UUID ownerId) {
        if (workflows.isEmpty()) {
            return Map.of();
        }
        List<UUID> workflowIds = workflows.stream().map(Workflow::getId).toList();
        List<WorkflowVersion> versions =
                new ArrayList<>(workflowVersionRepository.findOwnedVersionsForWorkflows(workflowIds, ownerId));
        if (organizationAccessPort != null) {
            // Phase 10: include versions of organization workflows owned by teammates.
            // Phase 12: one batch query for all teammate workflows (was one query per workflow).
            List<UUID> teammateWorkflowIds = workflows.stream()
                    .filter(w -> !ownerId.equals(w.getOwnerId()))
                    .map(Workflow::getId)
                    .toList();
            if (!teammateWorkflowIds.isEmpty()) {
                versions.addAll(workflowVersionRepository
                        .findByWorkflowIdInAndWorkflowDeletedAtIsNullOrderByVersionNumberDesc(teammateWorkflowIds));
            }
        }
        Map<UUID, List<WorkflowVersion>> byWorkflow = new HashMap<>();
        for (WorkflowVersion version : versions) {
            byWorkflow
                    .computeIfAbsent(version.getWorkflow().getId(), ignored -> new ArrayList<>())
                    .add(version);
        }

        Map<UUID, WorkflowVersion> selected = new HashMap<>();
        for (Workflow workflow : workflows) {
            List<WorkflowVersion> candidates = byWorkflow.getOrDefault(workflow.getId(), List.of());
            WorkflowVersion chosen = null;
            if (workflow.getStatus() == WorkflowStatus.ACTIVE && workflow.getActiveVersion() != null) {
                UUID activeId = workflow.getActiveVersion().getId();
                chosen = candidates.stream()
                        .filter(version -> version.getId().equals(activeId))
                        .findFirst()
                        .orElse(null);
            }
            if (chosen == null) {
                int latestVersion = workflow.getLatestVersion();
                chosen = candidates.stream()
                        .filter(version -> version.getVersionNumber() == latestVersion)
                        .findFirst()
                        .orElse(candidates.isEmpty() ? null : candidates.get(0));
            }
            if (chosen != null) {
                selected.put(workflow.getId(), chosen);
            }
        }
        return selected;
    }

    private static WorkflowSummaryResponse toSummary(Workflow workflow, WorkflowVersion version) {
        WorkflowTriggerType triggerType =
                version == null ? null : deriveTriggerType(version.getDefinition());
        return new WorkflowSummaryResponse(
                workflow.getId(),
                workflow.getName(),
                workflow.getDescription(),
                workflow.getStatus(),
                triggerType,
                workflow.getLatestVersion(),
                null,
                workflow.getUpdatedAt());
    }

    private static WorkflowTriggerType deriveTriggerType(JsonNode definition) {
        if (definition == null || !definition.isObject()) {
            return null;
        }
        JsonNode nodes = definition.get("nodes");
        if (nodes == null || !nodes.isArray()) {
            return null;
        }
        for (JsonNode node : nodes) {
            if (node == null || !node.isObject()) {
                continue;
            }
            JsonNode typeNode = node.get("type");
            if (typeNode == null || !typeNode.isTextual()) {
                continue;
            }
            WorkflowTriggerType type = switch (typeNode.asText()) {
                case "TRIGGER_WEBHOOK" -> WorkflowTriggerType.WEBHOOK;
                case "TRIGGER_MANUAL" -> WorkflowTriggerType.MANUAL;
                case "TRIGGER_SCHEDULE" -> WorkflowTriggerType.SCHEDULE;
                case "TRIGGER_APP_EVENT" -> WorkflowTriggerType.APP_EVENT;
                default -> null;
            };
            if (type != null) {
                return type;
            }
        }
        return null;
    }

    private static Specification<Workflow> ownedWorkflowSpecification(
            UUID ownerId, WorkflowStatus status, String search) {
        return ownedWorkflowSpecification(ownerId, status, search, Optional.empty(), Set.of());
    }

    private static Specification<Workflow> ownedWorkflowSpecification(
            UUID ownerId, WorkflowStatus status, String search,
            Optional<UUID> activeOrganizationId, Set<UUID> visibleOrganizationIds) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (activeOrganizationId.isPresent()) {
                predicates.add(cb.or(
                        cb.equal(root.get("organizationId"), activeOrganizationId.get()),
                        cb.and(cb.isNull(root.get("organizationId")), cb.equal(root.get("ownerId"), ownerId))));
            } else if (visibleOrganizationIds != null && !visibleOrganizationIds.isEmpty()) {
                predicates.add(cb.or(
                        cb.equal(root.get("ownerId"), ownerId),
                        root.get("organizationId").in(visibleOrganizationIds)));
            } else {
                predicates.add(cb.equal(root.get("ownerId"), ownerId));
            }
            predicates.add(cb.isNull(root.get("deletedAt")));
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (search != null) {
                String pattern = "%" + escapeLike(search.toLowerCase(Locale.ROOT)) + "%";
                Predicate nameMatch = cb.like(cb.lower(root.<String>get("name")), pattern, LIKE_ESCAPE);
                Predicate descriptionMatch =
                        cb.like(cb.lower(root.<String>get("description")), pattern, LIKE_ESCAPE);
                predicates.add(cb.or(nameMatch, descriptionMatch));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static Sort parseSort(String sortParam, List<FieldViolation> violations) {
        if (sortParam == null || sortParam.isBlank()) {
            return DEFAULT_SORT;
        }
        String[] parts = sortParam.trim().split(",", -1);
        String field = parts[0].trim();
        if (parts.length > 2 || !SORTABLE_FIELDS.contains(field)) {
            violations.add(invalidSortViolation());
            return DEFAULT_SORT;
        }
        Sort.Direction direction;
        if (parts.length == 1) {
            direction = Sort.Direction.ASC;
        } else {
            String rawDirection = parts[1].trim();
            if ("asc".equalsIgnoreCase(rawDirection)) {
                direction = Sort.Direction.ASC;
            } else if ("desc".equalsIgnoreCase(rawDirection)) {
                direction = Sort.Direction.DESC;
            } else {
                violations.add(invalidSortViolation());
                return DEFAULT_SORT;
            }
        }
        return Sort.by(direction, field).and(Sort.by(Sort.Direction.ASC, "id"));
    }

    private static FieldViolation invalidSortViolation() {
        return new FieldViolation(
                "sort", "must use a supported field (updatedAt, createdAt, name, status) and direction asc or desc");
    }

    private static String normalizeSearch(String query) {
        if (query == null) {
            return null;
        }
        String trimmed = query.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
