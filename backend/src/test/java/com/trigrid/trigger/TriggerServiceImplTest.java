package com.trigrid.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.execution.ExecutionJob;
import com.trigrid.execution.ExecutionJobQueue;
import com.trigrid.execution.ExecutionLifecycleService;
import com.trigrid.execution.ExecutionLifecycleService.ExecutionCreation;
import com.trigrid.execution.ExecutionStatus;
import com.trigrid.execution.ExecutionTriggerType;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowRepository;
import com.trigrid.workflow.WorkflowStatus;
import com.trigrid.workflow.WorkflowValidator;
import com.trigrid.workflow.WorkflowValidator.ValidationError;
import com.trigrid.workflow.WorkflowValidator.ValidationResult;
import com.trigrid.workflow.WorkflowVersion;
import com.trigrid.workflow.WorkflowVersionRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TriggerServiceImplTest {

    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final WorkflowVersionRepository versionRepository = mock(WorkflowVersionRepository.class);
    private final WorkflowValidator validator = mock(WorkflowValidator.class);
    private final ExecutionLifecycleService lifecycle = mock(ExecutionLifecycleService.class);
    private final ExecutionJobQueue queue = mock(ExecutionJobQueue.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final TriggerServiceImpl service =
            new TriggerServiceImpl(workflowRepository, versionRepository, validator, lifecycle, queue);

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID WORKFLOW_ID = UUID.randomUUID();

    @Test
    void manualRunUsesLatestVersionValidatesAndEnqueues() throws Exception {
        Workflow workflow = mock(Workflow.class);
        when(workflow.getId()).thenReturn(WORKFLOW_ID);
        when(workflow.getLatestVersion()).thenReturn(3);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER))
                .thenReturn(Optional.of(workflow));

        WorkflowVersion version = mock(WorkflowVersion.class);
        UUID versionId = UUID.randomUUID();
        when(version.getId()).thenReturn(versionId);
        when(version.getDefinition()).thenReturn(objectMapper.readTree("""
{ "nodes": [] }
"""));
        when(versionRepository.findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                WORKFLOW_ID, 3, OWNER)).thenReturn(Optional.of(version));
        when(validator.validate(any(), eq(OWNER), eq(true)))
                .thenReturn(new ValidationResult(true, List.of()));

        UUID executionId = UUID.randomUUID();
        when(lifecycle.create(eq(WORKFLOW_ID), eq(versionId), eq(ExecutionTriggerType.MANUAL), any(), eq(null)))
                .thenReturn(new ExecutionCreation(
                        executionId, ExecutionStatus.PENDING, false, WORKFLOW_ID, versionId));

        var payload = objectMapper.readTree("""
{ "email": "a@b.com" }
""");
        var result = service.fire(new TriggerService.TriggerRequest(
                WORKFLOW_ID, "MANUAL", payload, null, OWNER, null));

        assertThat(result.executionId()).isEqualTo(executionId);
        assertThat(result.status()).isEqualTo("PENDING");
        assertThat(result.duplicate()).isFalse();
        verify(queue).enqueue(new ExecutionJob(executionId, 1));
    }

    @Test
    void manualRunRejectsOtherOwnersWorkflowWith404() {
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.fire(new TriggerService.TriggerRequest(
                WORKFLOW_ID, "MANUAL", null, null, OWNER, null)))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND));
        verify(queue, never()).enqueue(any());
    }

    @Test
    void manualRunFailsValidationWith422AndDetails() throws Exception {
        Workflow workflow = mock(Workflow.class);
        when(workflow.getId()).thenReturn(WORKFLOW_ID);
        when(workflow.getLatestVersion()).thenReturn(1);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER))
                .thenReturn(Optional.of(workflow));
        WorkflowVersion version = mock(WorkflowVersion.class);
        when(version.getDefinition()).thenReturn(objectMapper.readTree("""
{ "nodes": [] }
"""));
        when(versionRepository.findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                WORKFLOW_ID, 1, OWNER)).thenReturn(Optional.of(version));
        when(validator.validate(any(), eq(OWNER), eq(true))).thenReturn(new ValidationResult(
                false,
                List.of(new ValidationError("email_1", "MISSING_FIELD", "'to' is required"))));

        assertThatThrownBy(() -> service.fire(new TriggerService.TriggerRequest(
                WORKFLOW_ID, "MANUAL", null, "key-1", OWNER, null)))
                .isInstanceOfSatisfying(TrigridException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.WORKFLOW_INVALID);
                    assertThat(ex.details()).isNotNull();
                });
        verify(queue, never()).enqueue(any());
    }

    @Test
    void manualRunHonoursExplicitVersionAndDuplicateSkipsEnqueue() throws Exception {
        Workflow workflow = mock(Workflow.class);
        when(workflow.getId()).thenReturn(WORKFLOW_ID);
        when(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(WORKFLOW_ID, OWNER))
                .thenReturn(Optional.of(workflow));
        WorkflowVersion version = mock(WorkflowVersion.class);
        UUID versionId = UUID.randomUUID();
        when(version.getId()).thenReturn(versionId);
        when(version.getDefinition()).thenReturn(objectMapper.readTree("""
{ "nodes": [] }
"""));
        when(versionRepository.findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                WORKFLOW_ID, 2, OWNER)).thenReturn(Optional.of(version));
        when(validator.validate(any(), eq(OWNER), eq(true)))
                .thenReturn(new ValidationResult(true, List.of()));
        UUID executionId = UUID.randomUUID();
        when(lifecycle.create(eq(WORKFLOW_ID), eq(versionId), eq(ExecutionTriggerType.MANUAL), any(), eq("k")))
                .thenReturn(new ExecutionCreation(
                        executionId, ExecutionStatus.SUCCESS, true, WORKFLOW_ID, versionId));

        var result = service.fire(new TriggerService.TriggerRequest(
                WORKFLOW_ID, "MANUAL", null, "k", OWNER, 2));

        assertThat(result.duplicate()).isTrue();
        assertThat(result.status()).isEqualTo("SUCCESS");
        verify(queue, never()).enqueue(any());
    }

    @Test
    void webhookOnInactiveWorkflowFailsWith409() {
        Workflow workflow = mock(Workflow.class);
        when(workflow.getStatus()).thenReturn(WorkflowStatus.INACTIVE);
        when(workflowRepository.findRuntimeById(WORKFLOW_ID)).thenReturn(Optional.of(workflow));

        assertThatThrownBy(() -> service.fire(new TriggerService.TriggerRequest(
                WORKFLOW_ID, "WEBHOOK", null, "evt-1", null, null)))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.WORKFLOW_NOT_ACTIVE));
        verify(queue, never()).enqueue(any());
    }

    @Test
    void webhookOnActiveWorkflowUsesActiveVersion() throws Exception {
        Workflow workflow = mock(Workflow.class);
        WorkflowVersion active = mock(WorkflowVersion.class);
        UUID versionId = UUID.randomUUID();
        when(active.getId()).thenReturn(versionId);
        when(workflow.getId()).thenReturn(WORKFLOW_ID);
        when(workflow.getStatus()).thenReturn(WorkflowStatus.ACTIVE);
        when(workflow.getActiveVersion()).thenReturn(active);
        when(workflowRepository.findRuntimeById(WORKFLOW_ID)).thenReturn(Optional.of(workflow));

        UUID executionId = UUID.randomUUID();
        when(lifecycle.create(eq(WORKFLOW_ID), eq(versionId), eq(ExecutionTriggerType.WEBHOOK), any(), eq("evt-9")))
                .thenReturn(new ExecutionCreation(
                        executionId, ExecutionStatus.PENDING, false, WORKFLOW_ID, versionId));

        var payload = objectMapper.readTree("""
{ "email": "a@b.com" }
""");
        var result = service.fire(new TriggerService.TriggerRequest(
                WORKFLOW_ID, "WEBHOOK", payload, "evt-9", null, null));

        assertThat(result.executionId()).isEqualTo(executionId);
        ArgumentCaptor<ExecutionJob> captor = ArgumentCaptor.forClass(ExecutionJob.class);
        verify(queue).enqueue(captor.capture());
        assertThat(captor.getValue().executionId()).isEqualTo(executionId);
        assertThat(captor.getValue().attempt()).isEqualTo(1);
    }
}
