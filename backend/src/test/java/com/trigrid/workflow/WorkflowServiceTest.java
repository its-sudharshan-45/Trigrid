package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.config.TrigridProperties;
import com.trigrid.workflow.WorkflowValidator.ValidationError;
import com.trigrid.workflow.WorkflowValidator.ValidationResult;
import com.trigrid.workflow.dto.ActivateWorkflowRequest;
import com.trigrid.workflow.dto.CreateWorkflowRequest;
import com.trigrid.workflow.dto.RestoreWorkflowVersionRequest;
import com.trigrid.workflow.dto.UpdateWorkflowRequest;
import com.trigrid.workflow.dto.WorkflowCreatedResponse;
import com.trigrid.workflow.dto.WorkflowResponse;
import com.trigrid.workflow.dto.WorkflowStatusResponse;
import com.trigrid.workflow.dto.WorkflowSummaryResponse;
import com.trigrid.workflow.dto.WorkflowValidationDetail;
import com.trigrid.workflow.dto.WorkflowVersionResponse;
import com.trigrid.workflow.dto.WorkflowVersionSummaryResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

class WorkflowServiceTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID WORKFLOW_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final Instant NOW = Instant.parse("2026-12-19T10:15:30Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final ObjectMapper objectMapper = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private WorkflowRepository workflowRepository;
    private WorkflowVersionRepository workflowVersionRepository;
    private WorkflowValidator workflowValidator;
    private WorkflowService workflowService;

    @BeforeEach
    void setUp() {
        workflowRepository = mock(WorkflowRepository.class);
        workflowVersionRepository = mock(WorkflowVersionRepository.class);
        workflowValidator = mock(WorkflowValidator.class);
        TrigridProperties properties = new TrigridProperties(
                "inprocess", "http://localhost:8080", null, null, null, null, null);
        WorkflowTriggerManager workflowTriggerManager = new WorkflowTriggerManager(
                new WebhookTokenService(new SecureRandom(), properties),
                new ScheduleTriggerCalculator());
        workflowService = new WorkflowService(
                workflowRepository,
                workflowVersionRepository,
                workflowValidator,
                new WorkflowDefinitionJsonMapper(objectMapper),
                workflowTriggerManager,
                CLOCK);
    }

    @Test
    void create_collectsNameDescriptionAndDefinitionErrorsBeforeSaving() {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(false, List.of(
                        new ValidationError("node_1", "UNKNOWN_NODE_TYPE", "Unsupported node type"))));

        CreateWorkflowRequest request = new CreateWorkflowRequest(
                "   ",
                "x".repeat(1001),
                objectMapper.createObjectNode().put("schemaVersion", 1));

        assertThatThrownBy(() -> workflowService.create(OWNER_ID, request))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> {
                    List<FieldViolation> details = violationsOf((ValidationException) ex);
                    assertThat(details).extracting(FieldViolation::field)
                            .containsExactly("name", "description", "definition");
                    assertThat(details.get(2).message())
                            .contains("node_1", "UNKNOWN_NODE_TYPE", "Unsupported node type");
                });

        verifyNoInteractions(workflowRepository);
    }

    @Test
    void create_rejectsDefinitionThatFailsTypedMapping() throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        JsonNode malformed = objectMapper.readTree("{\"schemaVersion\":1,\"nodes\":\"not-an-array\"}");

        assertThatThrownBy(() -> workflowService.create(
                        OWNER_ID, new CreateWorkflowRequest("Onboarding", null, malformed)))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(violationsOf((ValidationException) ex))
                        .extracting(FieldViolation::field)
                        .containsExactly("definition"));

        verifyNoInteractions(workflowRepository);
    }

    @Test
    void create_trimsName_storesCanonicalInitialVersion_andReturnsCreatedMetadata() throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndDeletedAtIsNull(OWNER_ID, "Onboarding"))
                .thenReturn(false);
        when(workflowRepository.saveAndFlush(any(Workflow.class))).thenAnswer(invocation -> {
            Workflow saved = invocation.getArgument(0);
            saved.onCreate();
            return saved;
        });
        ObjectNode definition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "log_1",
                      "type": "ACTION_LOG",
                      "data": { "label": "Log", "config": { "message": "hi" } }
                    }
                  ]
                }
                """);

        WorkflowCreatedResponse response = workflowService.create(
                OWNER_ID, new CreateWorkflowRequest("  Onboarding  ", "Welcome flow", definition));

        assertThat(response.name()).isEqualTo("Onboarding");
        assertThat(response.status()).isEqualTo(WorkflowStatus.DRAFT);
        assertThat(response.latestVersion()).isEqualTo(1);
        assertThat(response.createdAt()).isNotNull();

        ArgumentCaptor<Workflow> captor = ArgumentCaptor.forClass(Workflow.class);
        verify(workflowRepository).saveAndFlush(captor.capture());
        Workflow saved = captor.getValue();
        assertThat(saved.getOwnerId()).isEqualTo(OWNER_ID);
        assertThat(saved.getName()).isEqualTo("Onboarding");
        assertThat(saved.getDescription()).isEqualTo("Welcome flow");
        assertThat(saved.getVersions()).hasSize(1);
        WorkflowVersion version = saved.getVersions().get(0);
        assertThat(version.getVersionNumber()).isEqualTo(1);
        assertThat(version.getCreatedBy()).isEqualTo(OWNER_ID);
        assertThat(version.getDefinition().path("edges").isArray()).isTrue();
        assertThat(version.getDefinition().path("edges")).isEmpty();
        assertThat(version.getDefinition().path("nodes")).hasSize(1);
        assertThat(version.getDefinition().path("nodes").get(0).path("data").path("config")
                        .path("message").asText())
                .isEqualTo("hi");
    }

    @Test
    void create_rejectsDuplicateName_andMapsConcurrentUniqueViolation() {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndDeletedAtIsNull(OWNER_ID, "Onboarding"))
                .thenReturn(true);
        CreateWorkflowRequest request = new CreateWorkflowRequest(
                "Onboarding", null, JsonNodeFactory.instance.objectNode().put("schemaVersion", 1));

        assertThatThrownBy(() -> workflowService.create(OWNER_ID, request))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NAME_TAKEN);
        verify(workflowRepository, never()).saveAndFlush(any());

        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndDeletedAtIsNull(OWNER_ID, "Onboarding"))
                .thenReturn(false);
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate"));
        assertThatThrownBy(() -> workflowService.create(OWNER_ID, request))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NAME_TAKEN);
    }

    @Test
    void update_appendsNewImmutableVersion_updatesMetadata_andReturnsSummary() throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", "Old description");
        workflow.onCreate();
        WorkflowVersion first = new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode().put("schemaVersion", 1), null, OWNER_ID);
        workflow.addVersion(first);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndIdNotAndDeletedAtIsNull(
                        OWNER_ID, "Customer Onboarding", WORKFLOW_ID))
                .thenReturn(false);
        when(workflowRepository.saveAndFlush(any(Workflow.class))).thenAnswer(invocation -> {
            Workflow saved = invocation.getArgument(0);
            saved.onUpdate();
            return saved;
        });
        ObjectNode newDefinition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "trigger_1", "type": "TRIGGER_MANUAL", "data": { "label": "Manual" } }
                  ]
                }
                """);

        WorkflowSummaryResponse response = workflowService.update(
                OWNER_ID,
                WORKFLOW_ID,
                new UpdateWorkflowRequest(
                        "  Customer Onboarding  ",
                        "New description",
                        "Added manual trigger",
                        1,
                        newDefinition));

        assertThat(response.name()).isEqualTo("Customer Onboarding");
        assertThat(response.description()).isEqualTo("New description");
        assertThat(response.status()).isEqualTo(WorkflowStatus.DRAFT);
        assertThat(response.triggerType()).isEqualTo(WorkflowTriggerType.MANUAL);
        assertThat(response.latestVersion()).isEqualTo(2);
        assertThat(response.lastExecutionStatus()).isNull();
        assertThat(response.updatedAt()).isNotNull();
        assertThat(workflow.getName()).isEqualTo("Customer Onboarding");
        assertThat(workflow.getDescription()).isEqualTo("New description");
        assertThat(workflow.getLatestVersion()).isEqualTo(2);
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.DRAFT);
        assertThat(workflow.getVersions()).containsExactly(first);

        ArgumentCaptor<WorkflowVersion> versionCaptor = ArgumentCaptor.forClass(WorkflowVersion.class);
        verify(workflowVersionRepository).saveAndFlush(versionCaptor.capture());
        WorkflowVersion created = versionCaptor.getValue();
        assertThat(created.getWorkflow()).isSameAs(workflow);
        assertThat(created.getVersionNumber()).isEqualTo(2);
        assertThat(created.getChangeNote()).isEqualTo("Added manual trigger");
        assertThat(created.getCreatedBy()).isEqualTo(OWNER_ID);
        assertThat(created.getSchemaVersion()).isEqualTo(1);
        assertThat(created.getDefinition().path("edges").isArray()).isTrue();
        assertThat(created.getDefinition().path("edges")).isEmpty();
        assertThat(created.getDefinition().path("nodes").get(0).path("type").asText())
                .isEqualTo("TRIGGER_MANUAL");
        assertThat(first.getVersionNumber()).isEqualTo(1);
        verify(workflowRepository).saveAndFlush(workflow);
    }

    @Test
    void update_activeWorkflow_keepsActiveVersionAndStatus_andDerivesTriggerFromActiveVersion()
            throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        ObjectNode activeDefinition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "trigger_1", "type": "TRIGGER_WEBHOOK", "data": { "label": "Webhook" } }
                  ]
                }
                """);
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.onCreate();
        WorkflowVersion activeVersion =
                new WorkflowVersion(workflow, 1, activeDefinition, null, OWNER_ID);
        workflow.addVersion(activeVersion);
        workflow.activate(activeVersion);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndIdNotAndDeletedAtIsNull(
                        OWNER_ID, "Onboarding", WORKFLOW_ID))
                .thenReturn(false);
        when(workflowRepository.saveAndFlush(any(Workflow.class))).thenAnswer(invocation -> {
            Workflow saved = invocation.getArgument(0);
            saved.onUpdate();
            return saved;
        });
        ObjectNode newDefinition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "trigger_1", "type": "TRIGGER_MANUAL", "data": { "label": "Manual" } }
                  ]
                }
                """);

        WorkflowSummaryResponse response = workflowService.update(
                OWNER_ID,
                WORKFLOW_ID,
                new UpdateWorkflowRequest("Onboarding", "Updated", null, 1, newDefinition));

        assertThat(response.status()).isEqualTo(WorkflowStatus.ACTIVE);
        assertThat(response.latestVersion()).isEqualTo(2);
        assertThat(response.triggerType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.ACTIVE);
        assertThat(workflow.getActiveVersion()).isSameAs(activeVersion);
        assertThat(activeVersion.getVersionNumber()).isEqualTo(1);
        ArgumentCaptor<WorkflowVersion> captor = ArgumentCaptor.forClass(WorkflowVersion.class);
        verify(workflowVersionRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getVersionNumber()).isEqualTo(2);
        assertThat(captor.getValue().getDefinition().path("nodes").get(0).path("type").asText())
                .isEqualTo("TRIGGER_MANUAL");
        verify(workflowRepository).saveAndFlush(workflow);
    }

    @Test
    void update_rejectsStaleOrFutureBaseVersion_withVersionConflict() {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.addVersion(new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode(), null, OWNER_ID));
        workflow.addVersion(new WorkflowVersion(
                workflow, 2, objectMapper.createObjectNode(), null, OWNER_ID));
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));

        for (int baseVersion : new int[] {1, 3}) {
            UpdateWorkflowRequest request = new UpdateWorkflowRequest(
                    "Onboarding",
                    null,
                    null,
                    baseVersion,
                    objectMapper.createObjectNode().put("schemaVersion", 1));
            assertThatThrownBy(() -> workflowService.update(OWNER_ID, WORKFLOW_ID, request))
                    .isInstanceOf(TrigridException.class)
                    .extracting(ex -> ((TrigridException) ex).errorCode())
                    .isEqualTo(ErrorCode.VERSION_CONFLICT);
        }

        verifyNoInteractions(workflowVersionRepository);
        verify(workflowRepository, never())
                .existsByOwnerIdAndNameIgnoreCaseAndIdNotAndDeletedAtIsNull(any(), any(), any());
        verify(workflowRepository, never()).saveAndFlush(any());
    }

    @Test
    void update_collectsFieldAndDefinitionViolationsBeforePersisting() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.addVersion(new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode(), null, OWNER_ID));
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(false, List.of(
                        new ValidationError("bad_1", "UNKNOWN_NODE_TYPE", "Unsupported node type"))));

        UpdateWorkflowRequest request = new UpdateWorkflowRequest(
                "   ",
                "x".repeat(1001),
                "n".repeat(256),
                null,
                objectMapper.createObjectNode());

        assertThatThrownBy(() -> workflowService.update(OWNER_ID, WORKFLOW_ID, request))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> {
                    List<FieldViolation> details = violationsOf((ValidationException) ex);
                    assertThat(details)
                            .extracting(FieldViolation::field)
                            .containsExactly("name", "description", "changeNote", "baseVersion", "definition");
                    assertThat(details.get(4).message())
                            .contains("node 'bad_1'", "UNKNOWN_NODE_TYPE", "Unsupported node type");
                });

        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        UpdateWorkflowRequest zeroVersion = new UpdateWorkflowRequest(
                "Onboarding", null, null, 0, objectMapper.createObjectNode().put("schemaVersion", 1));
        assertThatThrownBy(() -> workflowService.update(OWNER_ID, WORKFLOW_ID, zeroVersion))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(violationsOf((ValidationException) ex))
                        .extracting(FieldViolation::field)
                        .containsExactly("baseVersion"));

        verifyNoInteractions(workflowVersionRepository);
        verify(workflowRepository, never()).saveAndFlush(any());
    }

    @Test
    void create_webhookTrigger_provisionsDisabledTriggerWithHashedToken_andReturnsWebhookUrl()
            throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndDeletedAtIsNull(
                        OWNER_ID, "Webhook Flow"))
                .thenReturn(false);
        when(workflowRepository.saveAndFlush(any(Workflow.class))).thenAnswer(invocation -> {
            Workflow saved = invocation.getArgument(0);
            saved.onCreate();
            return saved;
        });
        ObjectNode definition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "hook_1",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "label": "Hook", "config": { "requireSignature": true } }
                    },
                    {
                      "id": "log_1",
                      "type": "ACTION_LOG",
                      "data": { "label": "Log", "config": { "message": "hi" } }
                    }
                  ],
                  "edges": [ { "id": "e1", "source": "hook_1", "target": "log_1" } ]
                }
                """);

        WorkflowCreatedResponse response = workflowService.create(
                OWNER_ID, new CreateWorkflowRequest("Webhook Flow", null, definition));

        assertThat(response.webhook()).isNotNull();
        assertThat(response.webhook().tokenShownOnce()).isTrue();
        String url = response.webhook().url();
        String urlPrefix = "http://localhost:8080/api/webhooks/";
        assertThat(url).startsWith(urlPrefix);
        String token = url.substring(urlPrefix.length());
        assertThat(token).matches("trg_[A-Za-z0-9_-]{43}");

        ArgumentCaptor<Workflow> captor = ArgumentCaptor.forClass(Workflow.class);
        verify(workflowRepository).saveAndFlush(captor.capture());
        Workflow saved = captor.getValue();
        assertThat(saved.getTriggers()).hasSize(1);
        WorkflowTrigger trigger = saved.getTriggers().get(0);
        assertThat(trigger.getNodeId()).isEqualTo("hook_1");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.isEnabled()).isFalse();
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(WebhookTokenService.hash(token));
        assertThat(trigger.getWebhookTokenHash()).isNotEqualTo(token).hasSize(64);
        assertThat(trigger.getConfig().path("requireSignature").asBoolean()).isTrue();
        assertThat(trigger.getNextFireAt()).isNull();
    }

    @Test
    void create_scheduleTrigger_provisionsScheduleColumnsWithoutWebhookInfo() throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndDeletedAtIsNull(
                        OWNER_ID, "Scheduled Flow"))
                .thenReturn(false);
        when(workflowRepository.saveAndFlush(any(Workflow.class))).thenAnswer(invocation -> {
            Workflow saved = invocation.getArgument(0);
            saved.onCreate();
            return saved;
        });
        ObjectNode definition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "cron_1",
                      "type": "TRIGGER_SCHEDULE",
                      "data": {
                        "label": "Daily",
                        "config": { "cron": "0 0 9 * * *", "timezone": "Asia/Kolkata" }
                      }
                    },
                    {
                      "id": "log_1",
                      "type": "ACTION_LOG",
                      "data": { "label": "Log", "config": { "message": "hi" } }
                    }
                  ],
                  "edges": [ { "id": "e1", "source": "cron_1", "target": "log_1" } ]
                }
                """);

        WorkflowCreatedResponse response = workflowService.create(
                OWNER_ID, new CreateWorkflowRequest("Scheduled Flow", null, definition));

        assertThat(response.webhook()).isNull();
        ArgumentCaptor<Workflow> captor = ArgumentCaptor.forClass(Workflow.class);
        verify(workflowRepository).saveAndFlush(captor.capture());
        WorkflowTrigger trigger = captor.getValue().getTriggers().get(0);
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.SCHEDULE);
        assertThat(trigger.getNodeId()).isEqualTo("cron_1");
        assertThat(trigger.getCronExpression()).isEqualTo("0 0 9 * * *");
        assertThat(trigger.getTimezone()).isEqualTo("Asia/Kolkata");
        assertThat(trigger.getNextFireAt()).isNull();
        assertThat(trigger.getWebhookTokenHash()).isNull();
        assertThat(trigger.isEnabled()).isFalse();
    }

    @Test
    void update_rejectsDuplicateName_andMapsConcurrentUniqueViolations() throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.addVersion(new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode(), null, OWNER_ID));
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndIdNotAndDeletedAtIsNull(
                        OWNER_ID, "Taken", WORKFLOW_ID))
                .thenReturn(true);

        UpdateWorkflowRequest duplicateNameRequest = new UpdateWorkflowRequest(
                "Taken", null, null, 1, objectMapper.createObjectNode().put("schemaVersion", 1));
        assertThatThrownBy(() -> workflowService.update(OWNER_ID, WORKFLOW_ID, duplicateNameRequest))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NAME_TAKEN);
        verifyNoInteractions(workflowVersionRepository);

        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndIdNotAndDeletedAtIsNull(
                        OWNER_ID, "Available", WORKFLOW_ID))
                .thenReturn(false);
        when(workflowVersionRepository.saveAndFlush(any(WorkflowVersion.class)))
                .thenThrow(new DataIntegrityViolationException("uq_workflow_versions_wf_num"));
        UpdateWorkflowRequest versionRaceRequest = new UpdateWorkflowRequest(
                "Available", null, null, 1, objectMapper.createObjectNode().put("schemaVersion", 1));
        assertThatThrownBy(() -> workflowService.update(OWNER_ID, WORKFLOW_ID, versionRaceRequest))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);
        verify(workflowRepository, never()).saveAndFlush(any());

        when(workflowVersionRepository.saveAndFlush(any(WorkflowVersion.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenThrow(new DataIntegrityViolationException("uq_workflows_owner_name_active"));
        assertThatThrownBy(() -> workflowService.update(OWNER_ID, WORKFLOW_ID, versionRaceRequest))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NAME_TAKEN);
    }

    @Test
    void update_missingWorkflowThrowsNotFound_withoutValidatingOrSaving() {
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.empty());
        UpdateWorkflowRequest request = new UpdateWorkflowRequest(
                "Onboarding", null, null, 1, objectMapper.createObjectNode().put("schemaVersion", 1));

        assertThatThrownBy(() -> workflowService.update(OWNER_ID, WORKFLOW_ID, request))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);

        verifyNoInteractions(workflowValidator, workflowVersionRepository);
    }

    @Test
    void update_rejectsDefinitionThatFailsTypedMapping() throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.addVersion(new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode(), null, OWNER_ID));
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        JsonNode malformed = objectMapper.readTree("{\"schemaVersion\":1,\"nodes\":\"not-an-array\"}");

        assertThatThrownBy(() -> workflowService.update(
                        OWNER_ID,
                        WORKFLOW_ID,
                        new UpdateWorkflowRequest("Onboarding", null, null, 1, malformed)))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(violationsOf((ValidationException) ex))
                        .extracting(FieldViolation::field)
                        .containsExactly("definition"));

        verify(workflowVersionRepository, never()).saveAndFlush(any());
        verify(workflowRepository, never()).saveAndFlush(any());
    }

    @Test
    void list_validatesPaginationAndSortBeforeQuerying() {
        assertThatThrownBy(() -> workflowService.list(OWNER_ID, -1, 101, null, null, "password,desc"))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(violationsOf((ValidationException) ex))
                        .extracting(FieldViolation::field)
                        .containsExactly("page", "size", "sort"));

        assertThatThrownBy(() -> workflowService.list(OWNER_ID, 0, 20, null, null, "name,sideways"))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(violationsOf((ValidationException) ex))
                        .extracting(FieldViolation::field)
                        .containsExactly("sort"));

        verifyNoInteractions(workflowRepository);
    }

    @Test
    void list_usesDefaultSort_andAllowsWhitelistedSort() {
        when(workflowRepository.findAll(anySpec(), any(Pageable.class)))
                .thenAnswer(invocation -> {
                    Pageable pageable = invocation.getArgument(1);
                    return new PageImpl<>(List.of(), pageable, 0);
                });

        WorkflowPage defaultPage = workflowService.list(OWNER_ID, 0, 20, WorkflowStatus.ACTIVE, " onboard ", null);
        assertThat(defaultPage.items()).isEmpty();
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(workflowRepository).findAll(anySpec(), captor.capture());
        Pageable defaultRequest = captor.getValue();
        assertThat(defaultRequest.getPageNumber()).isZero();
        assertThat(defaultRequest.getPageSize()).isEqualTo(20);
        assertThat(defaultRequest.getSort().getOrderFor("updatedAt").getDirection())
                .isEqualTo(Sort.Direction.DESC);

        workflowService.list(OWNER_ID, 2, 50, null, null, "name,asc");
        ArgumentCaptor<Pageable> secondCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(workflowRepository, times(2)).findAll(anySpec(), secondCaptor.capture());
        Pageable secondRequest = secondCaptor.getAllValues().get(1);
        assertThat(secondRequest.getPageNumber()).isEqualTo(2);
        assertThat(secondRequest.getPageSize()).isEqualTo(50);
        assertThat(secondRequest.getSort().getOrderFor("name").getDirection())
                .isEqualTo(Sort.Direction.ASC);
    }

    @Test
    void get_returnsLatestDefinitionWithDerivedTrigger_forInactiveWorkflow() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", "Welcome");
        WorkflowVersion first = new WorkflowVersion(
                workflow,
                1,
                objectMapper.createObjectNode().put("schemaVersion", 1),
                null,
                OWNER_ID);
        WorkflowVersion second = new WorkflowVersion(
                workflow,
                2,
                objectMapper.createObjectNode().put("schemaVersion", 1),
                null,
                OWNER_ID);
        // Add a small valid-looking definition into the second version's mutable node tree.
        ObjectNode definition = (ObjectNode) second.getDefinition();
        definition.putArray("nodes").addObject()
                .put("id", "trigger_1")
                .put("type", "TRIGGER_MANUAL");
        workflow.addVersion(first);
        workflow.addVersion(second);
        workflow.activate(first);
        workflow.deactivate();
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                workflow.getId(), 2, OWNER_ID))
                .thenReturn(Optional.of(second));

        WorkflowResponse response = workflowService.get(OWNER_ID, WORKFLOW_ID);

        assertThat(response.status()).isEqualTo(WorkflowStatus.INACTIVE);
        assertThat(response.activeVersion()).isEqualTo(1);
        assertThat(response.latestVersion()).isEqualTo(2);
        assertThat(response.trigger()).isNotNull();
        assertThat(response.trigger().type()).isEqualTo(WorkflowTriggerType.MANUAL);
        assertThat(response.trigger().enabled()).isFalse();
    }

    @Test
    void update_inactiveWorkflow_syncsTriggerAndPreservesExistingWebhookTokenHash()
            throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.onCreate();
        WorkflowVersion first = new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode().put("schemaVersion", 1), null, OWNER_ID);
        workflow.addVersion(first);
        String existingHash = "a".repeat(64);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow,
                "hook_1",
                WorkflowTriggerType.WEBHOOK,
                objectMapper.createObjectNode().put("requireSignature", true));
        trigger.updateWebhookCredentials(existingHash, null);
        workflow.addTrigger(trigger);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndIdNotAndDeletedAtIsNull(
                        OWNER_ID, "Onboarding", WORKFLOW_ID))
                .thenReturn(false);
        when(workflowVersionRepository.saveAndFlush(any(WorkflowVersion.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        ObjectNode newDefinition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "hook_2",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "label": "Hook", "config": { "requireSignature": false } }
                    },
                    {
                      "id": "log_1",
                      "type": "ACTION_LOG",
                      "data": { "label": "Log", "config": { "message": "hi" } }
                    }
                  ],
                  "edges": [ { "id": "e1", "source": "hook_2", "target": "log_1" } ]
                }
                """);

        WorkflowSummaryResponse response = workflowService.update(
                OWNER_ID,
                WORKFLOW_ID,
                new UpdateWorkflowRequest("Onboarding", null, "hook tweak", 1, newDefinition));

        assertThat(response.triggerType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(workflow.getTriggers()).containsExactly(trigger);
        assertThat(trigger.getNodeId()).isEqualTo("hook_2");
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(existingHash);
        assertThat(trigger.getConfig().path("requireSignature").asBoolean()).isFalse();
        assertThat(trigger.isEnabled()).isFalse();
    }

    @Test
    void update_activeWorkflow_leavesActiveTriggerUntouched() throws Exception {
        when(workflowValidator.validate(any(), eq(OWNER_ID), eq(false)))
                .thenReturn(new ValidationResult(true, List.of()));
        ObjectNode activeDefinition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "hook_1",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "label": "Hook", "config": {} }
                    }
                  ]
                }
                """);
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.onCreate();
        WorkflowVersion activeVersion =
                new WorkflowVersion(workflow, 1, activeDefinition, null, OWNER_ID);
        workflow.addVersion(activeVersion);
        workflow.activate(activeVersion);
        String hash = "b".repeat(64);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow,
                "hook_1",
                WorkflowTriggerType.WEBHOOK,
                objectMapper.createObjectNode());
        trigger.updateWebhookCredentials(hash, null);
        trigger.enable();
        workflow.addTrigger(trigger);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndIdNotAndDeletedAtIsNull(
                        OWNER_ID, "Onboarding", WORKFLOW_ID))
                .thenReturn(false);
        when(workflowVersionRepository.saveAndFlush(any(WorkflowVersion.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        ObjectNode newDefinition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "manual_1",
                      "type": "TRIGGER_MANUAL",
                      "data": { "label": "Manual", "config": {} }
                    }
                  ]
                }
                """);

        WorkflowSummaryResponse response = workflowService.update(
                OWNER_ID,
                WORKFLOW_ID,
                new UpdateWorkflowRequest("Onboarding", null, null, 1, newDefinition));

        assertThat(response.status()).isEqualTo(WorkflowStatus.ACTIVE);
        assertThat(response.triggerType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.getNodeId()).isEqualTo("hook_1");
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(hash);
        assertThat(trigger.isEnabled()).isTrue();
    }

    @Test
    void activate_invalidDefinition_returnsWorkflowInvalidDetails_andLeavesWorkflowInactive()
            throws Exception {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        WorkflowVersion version = new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode().put("schemaVersion", 1), null, OWNER_ID);
        workflow.addVersion(version);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "trigger_1", WorkflowTriggerType.WEBHOOK, objectMapper.createObjectNode());
        workflow.addTrigger(trigger);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 1, OWNER_ID))
                .thenReturn(Optional.of(version));
        when(workflowValidator.validate(version.getDefinition(), OWNER_ID, true))
                .thenReturn(new ValidationResult(false, List.of(
                        new ValidationError("email_1", "MISSING_FIELD", "'to' is required"),
                        new ValidationError("log_2", "UNREACHABLE_NODE", "Node is not connected to the trigger"))));

        assertThatThrownBy(() -> workflowService.activate(
                        OWNER_ID, WORKFLOW_ID, new ActivateWorkflowRequest(null)))
                .isInstanceOf(TrigridException.class)
                .satisfies(ex -> {
                    TrigridException trigridException = (TrigridException) ex;
                    assertThat(trigridException.errorCode()).isEqualTo(ErrorCode.WORKFLOW_INVALID);
                    assertThat(trigridException.getMessage())
                            .isEqualTo(ErrorCode.WORKFLOW_INVALID.defaultMessage());
                    assertThat(trigridException.details()).isEqualTo(List.of(
                            new WorkflowValidationDetail("email_1", "MISSING_FIELD", "'to' is required"),
                            new WorkflowValidationDetail(
                                    "log_2",
                                    "UNREACHABLE_NODE",
                                    "Node is not connected to the trigger")));
                });

        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.DRAFT);
        assertThat(workflow.getActiveVersion()).isNull();
        assertThat(trigger.isEnabled()).isFalse();
        verify(workflowRepository, never()).saveAndFlush(any());
    }

    @Test
    void activate_defaultsToLatestVersion_enablesTriggerAndPreservesWebhookTokenHash() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        ReflectionTestUtils.setField(workflow, "id", WORKFLOW_ID);
        workflow.onCreate();
        WorkflowVersion version = new WorkflowVersion(
                workflow,
                1,
                (ObjectNode) objectMapper.createObjectNode()
                        .put("schemaVersion", 1)
                        .set("nodes", objectMapper.createArrayNode().add(
                                objectMapper.createObjectNode()
                                        .put("id", "hook_1")
                                        .put("type", "TRIGGER_WEBHOOK"))),
                null,
                OWNER_ID);
        workflow.addVersion(version);
        String hash = "c".repeat(64);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "hook_1", WorkflowTriggerType.WEBHOOK, objectMapper.createObjectNode());
        trigger.updateWebhookCredentials(hash, null);
        workflow.addTrigger(trigger);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 1, OWNER_ID))
                .thenReturn(Optional.of(version));
        when(workflowValidator.validate(version.getDefinition(), OWNER_ID, true))
                .thenReturn(new ValidationResult(true, List.of()));
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowStatusResponse response = workflowService.activate(OWNER_ID, WORKFLOW_ID, null);

        assertThat(response.id()).isEqualTo(WORKFLOW_ID);
        assertThat(response.status()).isEqualTo(WorkflowStatus.ACTIVE);
        assertThat(response.activeVersion()).isEqualTo(1);
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.ACTIVE);
        assertThat(workflow.getActiveVersion()).isSameAs(version);
        assertThat(trigger.isEnabled()).isTrue();
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(hash);
        verify(workflowRepository).saveAndFlush(workflow);
    }

    @Test
    void activate_selectedScheduleVersion_enablesTriggerAndComputesFirstFireAt() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.onCreate();
        WorkflowVersion first = new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode().put("schemaVersion", 1), null, OWNER_ID);
        ObjectMapper mapper = objectMapper;
        ObjectNode scheduleDefinition = mapper.createObjectNode().put("schemaVersion", 1);
        scheduleDefinition.putArray("nodes").addObject()
                .put("id", "cron_1")
                .put("type", "TRIGGER_SCHEDULE")
                .set("data", mapper.createObjectNode()
                        .put("label", "Daily")
                        .set("config", mapper.createObjectNode()
                                .put("cron", "0 0 9 * * *")
                                .put("timezone", "Asia/Kolkata")));
        WorkflowVersion second = new WorkflowVersion(workflow, 2, scheduleDefinition, null, OWNER_ID);
        workflow.addVersion(first);
        workflow.addVersion(second);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow,
                "cron_1",
                WorkflowTriggerType.SCHEDULE,
                mapper.createObjectNode());
        workflow.addTrigger(trigger);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 2, OWNER_ID))
                .thenReturn(Optional.of(second));
        when(workflowValidator.validate(second.getDefinition(), OWNER_ID, true))
                .thenReturn(new ValidationResult(true, List.of()));
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowStatusResponse response = workflowService.activate(
                OWNER_ID, WORKFLOW_ID, new ActivateWorkflowRequest(2));

        assertThat(response.status()).isEqualTo(WorkflowStatus.ACTIVE);
        assertThat(response.activeVersion()).isEqualTo(2);
        assertThat(workflow.getActiveVersion()).isSameAs(second);
        assertThat(trigger.isEnabled()).isTrue();
        assertThat(trigger.getCronExpression()).isEqualTo("0 0 9 * * *");
        assertThat(trigger.getTimezone()).isEqualTo("Asia/Kolkata");
        assertThat(trigger.getNextFireAt()).isEqualTo(Instant.parse("2026-12-20T03:30:00Z"));
    }

    @Test
    void activate_missingWorkflowOrVersion_returnsNotFound_withoutValidating() {
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> workflowService.activate(OWNER_ID, WORKFLOW_ID, null))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);

        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.addVersion(new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode().put("schemaVersion", 1), null, OWNER_ID));
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 5, OWNER_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> workflowService.activate(
                        OWNER_ID, WORKFLOW_ID, new ActivateWorkflowRequest(5)))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
        verifyNoInteractions(workflowValidator);
        verify(workflowRepository, never()).saveAndFlush(any());
    }

    @Test
    void deactivate_setsInactive_disablesTriggers_andRetainsActiveVersion() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        ReflectionTestUtils.setField(workflow, "id", WORKFLOW_ID);
        workflow.onCreate();
        WorkflowVersion version = new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode().put("schemaVersion", 1), null, OWNER_ID);
        workflow.addVersion(version);
        workflow.activate(version);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "hook_1", WorkflowTriggerType.WEBHOOK, objectMapper.createObjectNode());
        trigger.updateWebhookCredentials("d".repeat(64), null);
        trigger.enable();
        workflow.addTrigger(trigger);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowStatusResponse response = workflowService.deactivate(OWNER_ID, WORKFLOW_ID);

        assertThat(response.id()).isEqualTo(WORKFLOW_ID);
        assertThat(response.status()).isEqualTo(WorkflowStatus.INACTIVE);
        assertThat(response.activeVersion()).isEqualTo(1);
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.INACTIVE);
        assertThat(workflow.getActiveVersion()).isSameAs(version);
        assertThat(trigger.isEnabled()).isFalse();
        verify(workflowRepository).saveAndFlush(workflow);

        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> workflowService.deactivate(OWNER_ID, WORKFLOW_ID))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
    }

    @Test
    void get_missingWorkflowThrowsNotFound() {
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> workflowService.get(OWNER_ID, WORKFLOW_ID))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
    }

    @Test
    void delete_softDeletesWorkflow_andDisablesTriggers() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.onCreate();
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "trigger_1", WorkflowTriggerType.MANUAL, JsonNodeFactory.instance.objectNode());
        trigger.enable();
        workflow.addTrigger(trigger);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));

        workflowService.delete(OWNER_ID, WORKFLOW_ID);

        assertThat(workflow.getDeletedAt()).isEqualTo(NOW);
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.INACTIVE);
        assertThat(trigger.isEnabled()).isFalse();
        verify(workflowRepository).saveAndFlush(workflow);

        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> workflowService.delete(OWNER_ID, WORKFLOW_ID))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
    }

    @Test
    void list_returnsEmptyPageMetadata_whenRepositoryFindsNothing() {
        when(workflowRepository.findAll(anySpec(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        WorkflowPage page = workflowService.list(OWNER_ID, 0, 20, null, null, null);

        assertThat(page.items()).isEmpty();
        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(20);
        assertThat(page.totalElements()).isZero();
        assertThat(page.totalPages()).isZero();
        verify(workflowVersionRepository, never())
                .findOwnedVersionsForWorkflows(ArgumentMatchers.<Collection<UUID>>any(), any());
    }

    @Test
    void listVersions_returnsNewestFirst_andMarksOnlyActiveVersionWhenWorkflowActive() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        ReflectionTestUtils.setField(workflow, "id", WORKFLOW_ID);
        workflow.onCreate();
        WorkflowVersion first = versionWithNote(workflow, 1, "initial");
        WorkflowVersion second = versionWithNote(workflow, 2, "add email");
        WorkflowVersion third = versionWithNote(workflow, 3, "tweak");
        workflow.addVersion(first);
        workflow.addVersion(second);
        workflow.addVersion(third);
        workflow.activate(second);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNullOrderByVersionNumberDesc(
                                WORKFLOW_ID, OWNER_ID))
                .thenReturn(List.of(third, second, first));

        List<WorkflowVersionSummaryResponse> versions =
                workflowService.listVersions(OWNER_ID, WORKFLOW_ID);

        assertThat(versions).extracting(WorkflowVersionSummaryResponse::number)
                .containsExactly(3, 2, 1);
        assertThat(versions).extracting(WorkflowVersionSummaryResponse::changeNote)
                .containsExactly("tweak", "add email", "initial");
        assertThat(versions).extracting(WorkflowVersionSummaryResponse::isActive)
                .containsExactly(false, true, false);
        assertThat(versions).allSatisfy(summary -> assertThat(summary.createdAt()).isNotNull());

        workflow.deactivate();
        List<WorkflowVersionSummaryResponse> inactiveVersions =
                workflowService.listVersions(OWNER_ID, WORKFLOW_ID);
        assertThat(inactiveVersions).extracting(WorkflowVersionSummaryResponse::isActive)
                .containsExactly(false, false, false);
    }

    @Test
    void listVersions_missingOrForeignWorkflowThrowsNotFound() {
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> workflowService.listVersions(OWNER_ID, WORKFLOW_ID))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
        verifyNoInteractions(workflowVersionRepository);
    }

    @Test
    void getVersion_returnsFullDefinitionAndActiveFlag_forActiveAndLatestVersions() {
        ObjectNode activeDefinition = definition("hook_1", "TRIGGER_WEBHOOK");
        ObjectNode latestDefinition = definition("manual_1", "TRIGGER_MANUAL");
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.onCreate();
        WorkflowVersion first = new WorkflowVersion(
                workflow, 1, activeDefinition, 2, "active", OWNER_ID);
        WorkflowVersion second = new WorkflowVersion(
                workflow, 2, latestDefinition, "latest", OWNER_ID);
        first.onCreate();
        second.onCreate();
        workflow.addVersion(first);
        workflow.addVersion(second);
        workflow.activate(first);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 1, OWNER_ID))
                .thenReturn(Optional.of(first));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 2, OWNER_ID))
                .thenReturn(Optional.of(second));

        WorkflowVersionResponse active = workflowService.getVersion(OWNER_ID, WORKFLOW_ID, 1);

        assertThat(active.number()).isEqualTo(1);
        assertThat(active.changeNote()).isEqualTo("active");
        assertThat(active.schemaVersion()).isEqualTo(2);
        assertThat(active.isActive()).isTrue();
        assertThat(active.createdAt()).isNotNull();
        assertThat(active.definition().nodes()).hasSize(1);
        assertThat(active.definition().nodes().get(0).id()).isEqualTo("hook_1");

        WorkflowVersionResponse latest = workflowService.getVersion(OWNER_ID, WORKFLOW_ID, 2);

        assertThat(latest.number()).isEqualTo(2);
        assertThat(latest.changeNote()).isEqualTo("latest");
        assertThat(latest.schemaVersion()).isEqualTo(1);
        assertThat(latest.isActive()).isFalse();
        assertThat(latest.definition().nodes()).hasSize(1);
        assertThat(latest.definition().nodes().get(0).id()).isEqualTo("manual_1");
    }

    @Test
    void getVersion_rejectsNonPositiveOrMissingVersion_andMissingWorkflow() {
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> workflowService.getVersion(OWNER_ID, WORKFLOW_ID, 1))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
        verifyNoInteractions(workflowVersionRepository);

        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));

        assertThatThrownBy(() -> workflowService.getVersion(OWNER_ID, WORKFLOW_ID, 0))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(violationsOf((ValidationException) ex))
                        .extracting(FieldViolation::field)
                        .containsExactly("n"));
        verifyNoInteractions(workflowVersionRepository);

        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 9, OWNER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> workflowService.getVersion(OWNER_ID, WORKFLOW_ID, 9))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
    }

    @Test
    void restoreVersion_appendsImmutableCopy_asLatestVersion_andSyncsInactiveTrigger()
            throws Exception {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        ReflectionTestUtils.setField(workflow, "id", WORKFLOW_ID);
        workflow.onCreate();
        ObjectNode sourceDefinition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "hook_2",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "label": "Hook", "config": { "requireSignature": true } }
                    }
                  ],
                  "edges": []
                }
                """);
        WorkflowVersion first = new WorkflowVersion(
                workflow, 1, sourceDefinition, 2, "original", OWNER_ID);
        WorkflowVersion second = new WorkflowVersion(
                workflow, 2, objectMapper.createObjectNode().put("schemaVersion", 1), "later", OWNER_ID);
        first.onCreate();
        second.onCreate();
        workflow.addVersion(first);
        workflow.addVersion(second);
        String existingHash = "a".repeat(64);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "hook_1", WorkflowTriggerType.WEBHOOK, objectMapper.createObjectNode());
        trigger.updateWebhookCredentials(existingHash, null);
        workflow.addTrigger(trigger);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 1, OWNER_ID))
                .thenReturn(Optional.of(first));
        when(workflowVersionRepository.saveAndFlush(any(WorkflowVersion.class)))
                .thenAnswer(invocation -> {
                    WorkflowVersion saved = invocation.getArgument(0);
                    saved.onCreate();
                    return saved;
                });
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowVersionResponse response = workflowService.restoreVersion(
                OWNER_ID, WORKFLOW_ID, 1, new RestoreWorkflowVersionRequest("Back to original"));

        assertThat(response.number()).isEqualTo(3);
        assertThat(response.changeNote()).isEqualTo("Back to original");
        assertThat(response.schemaVersion()).isEqualTo(2);
        assertThat(response.isActive()).isFalse();
        assertThat(response.createdAt()).isNotNull();
        assertThat(response.definition().nodes()).hasSize(1);
        assertThat(response.definition().nodes().get(0).id()).isEqualTo("hook_2");
        assertThat(workflow.getLatestVersion()).isEqualTo(3);
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.DRAFT);
        assertThat(trigger.getNodeId()).isEqualTo("hook_2");
        assertThat(trigger.getConfig().path("requireSignature").asBoolean()).isTrue();
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(existingHash);
        assertThat(trigger.isEnabled()).isFalse();

        ArgumentCaptor<WorkflowVersion> captor = ArgumentCaptor.forClass(WorkflowVersion.class);
        verify(workflowVersionRepository).saveAndFlush(captor.capture());
        WorkflowVersion restored = captor.getValue();
        assertThat(restored.getWorkflow()).isSameAs(workflow);
        assertThat(restored.getVersionNumber()).isEqualTo(3);
        assertThat(restored.getSchemaVersion()).isEqualTo(2);
        assertThat(restored.getChangeNote()).isEqualTo("Back to original");
        assertThat(restored.getCreatedBy()).isEqualTo(OWNER_ID);
        assertThat(restored.getDefinition()).isEqualTo(sourceDefinition);
        assertThat(restored.getDefinition()).isNotSameAs(first.getDefinition());
        assertThat(first.getVersionNumber()).isEqualTo(1);
        verify(workflowRepository).saveAndFlush(workflow);
    }

    @Test
    void restoreVersion_activeWorkflow_appendsVersionWithoutAlteringActiveVersionOrTrigger()
            throws Exception {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        ReflectionTestUtils.setField(workflow, "id", WORKFLOW_ID);
        workflow.onCreate();
        ObjectNode activeDefinition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "hook_1",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "label": "Hook", "config": {} }
                    }
                  ]
                }
                """);
        ObjectNode newerDefinition = (ObjectNode) objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "manual_2",
                      "type": "TRIGGER_MANUAL",
                      "data": { "label": "Manual", "config": {} }
                    }
                  ]
                }
                """);
        WorkflowVersion activeVersion =
                new WorkflowVersion(workflow, 1, activeDefinition, null, OWNER_ID);
        WorkflowVersion latestVersion =
                new WorkflowVersion(workflow, 2, newerDefinition, null, OWNER_ID);
        activeVersion.onCreate();
        latestVersion.onCreate();
        workflow.addVersion(activeVersion);
        workflow.addVersion(latestVersion);
        workflow.activate(activeVersion);
        String hash = "b".repeat(64);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "hook_1", WorkflowTriggerType.WEBHOOK, objectMapper.createObjectNode());
        trigger.updateWebhookCredentials(hash, null);
        trigger.enable();
        workflow.addTrigger(trigger);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 2, OWNER_ID))
                .thenReturn(Optional.of(latestVersion));
        when(workflowVersionRepository.saveAndFlush(any(WorkflowVersion.class)))
                .thenAnswer(invocation -> {
                    WorkflowVersion saved = invocation.getArgument(0);
                    saved.onCreate();
                    return saved;
                });
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowVersionResponse response =
                workflowService.restoreVersion(OWNER_ID, WORKFLOW_ID, 2, null);

        assertThat(response.number()).isEqualTo(3);
        assertThat(response.changeNote()).isNull();
        assertThat(response.isActive()).isFalse();
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.ACTIVE);
        assertThat(workflow.getActiveVersion()).isSameAs(activeVersion);
        assertThat(workflow.getLatestVersion()).isEqualTo(3);
        assertThat(trigger.getNodeId()).isEqualTo("hook_1");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.isEnabled()).isTrue();
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(hash);
        verify(workflowRepository).saveAndFlush(workflow);
    }

    @Test
    void restoreVersion_validatesNumberAndChangeNote_beforeLoadingSource() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));

        assertThatThrownBy(() -> workflowService.restoreVersion(
                        OWNER_ID, WORKFLOW_ID, 0, new RestoreWorkflowVersionRequest(null)))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(violationsOf((ValidationException) ex))
                        .extracting(FieldViolation::field)
                        .containsExactly("n"));

        assertThatThrownBy(() -> workflowService.restoreVersion(
                        OWNER_ID, WORKFLOW_ID, 1, new RestoreWorkflowVersionRequest("x".repeat(256))))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(violationsOf((ValidationException) ex))
                        .extracting(FieldViolation::field)
                        .containsExactly("changeNote"));

        verifyNoInteractions(workflowVersionRepository);
        verify(workflowRepository, never()).saveAndFlush(any());
    }

    @Test
    void restoreVersion_missingWorkflowOrSourceVersion_returnsNotFound() {
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> workflowService.restoreVersion(OWNER_ID, WORKFLOW_ID, 1, null))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
        verifyNoInteractions(workflowVersionRepository);

        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 4, OWNER_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> workflowService.restoreVersion(OWNER_ID, WORKFLOW_ID, 4, null))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
        verify(workflowVersionRepository, never()).saveAndFlush(any());
        verify(workflowRepository, never()).saveAndFlush(any());
    }

    @Test
    void restoreVersion_mapsConcurrentVersionAndWorkflowSaveConflicts() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.onCreate();
        WorkflowVersion source = new WorkflowVersion(
                workflow, 1, definition("hook_1", "TRIGGER_WEBHOOK"), null, OWNER_ID);
        source.onCreate();
        workflow.addVersion(source);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER_ID))
                .thenReturn(Optional.of(workflow));
        when(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                WORKFLOW_ID, 1, OWNER_ID))
                .thenReturn(Optional.of(source));
        when(workflowVersionRepository.saveAndFlush(any(WorkflowVersion.class)))
                .thenThrow(new DataIntegrityViolationException("uq_workflow_versions_wf_num"));

        assertThatThrownBy(() -> workflowService.restoreVersion(OWNER_ID, WORKFLOW_ID, 1, null))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);
        verify(workflowRepository, never()).saveAndFlush(any());

        when(workflowVersionRepository.saveAndFlush(any(WorkflowVersion.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowRepository.saveAndFlush(any(Workflow.class)))
                .thenThrow(new DataIntegrityViolationException("conflict"));

        assertThatThrownBy(() -> workflowService.restoreVersion(OWNER_ID, WORKFLOW_ID, 1, null))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.VERSION_CONFLICT);
    }

    @SuppressWarnings("unchecked")
    private static Specification<Workflow> anySpec() {
        return any(Specification.class);
    }

    private WorkflowVersion versionWithNote(Workflow workflow, int number, String changeNote) {
        WorkflowVersion version = new WorkflowVersion(
                workflow,
                number,
                objectMapper.createObjectNode().put("schemaVersion", 1),
                changeNote,
                OWNER_ID);
        version.onCreate();
        return version;
    }

    private ObjectNode definition(String nodeId, String nodeType) {
        ObjectNode definition = objectMapper.createObjectNode().put("schemaVersion", 1);
        definition.putArray("nodes").addObject()
                .put("id", nodeId)
                .put("type", nodeType);
        definition.putArray("edges");
        return definition;
    }

    private static List<FieldViolation> violationsOf(ValidationException exception) {
        List<FieldViolation> violations = new ArrayList<>();
        @SuppressWarnings("unchecked")
        List<FieldViolation> details = (List<FieldViolation>) exception.details();
        violations.addAll(details);
        return violations;
    }
}
