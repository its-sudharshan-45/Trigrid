package com.trigrid.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.config.ExecutionProperties;
import com.trigrid.workflow.WebhookTokenService;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowStatus;
import com.trigrid.workflow.WorkflowTrigger;
import com.trigrid.workflow.WorkflowTriggerRepository;
import com.trigrid.workflow.WorkflowTriggerType;
import com.trigrid.workflow.WorkflowVersion;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class WebhookIngestionServiceTest {

    private final WorkflowTriggerRepository triggerRepository = mock(WorkflowTriggerRepository.class);
    private final TriggerService triggerService = mock(TriggerService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WebhookIngestionService service = new WebhookIngestionService(
            triggerRepository,
            triggerService,
            objectMapper,
            new ExecutionProperties(null, null, 1024, null, null, null, false, null, null, null, null, null, null, null, null, null, null));

    private static final String TOKEN = "trg_TESTTOKEN0123456789abcdefghijklmnopqrstu";
    private static final UUID WORKFLOW_ID = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();

    private WorkflowTrigger trigger(WorkflowStatus status, boolean enabled, String configJson)
            throws Exception {
        Workflow workflow = mock(Workflow.class);
        WorkflowVersion active = mock(WorkflowVersion.class);
        when(workflow.getId()).thenReturn(WORKFLOW_ID);
        when(workflow.getOwnerId()).thenReturn(OWNER);
        when(workflow.getStatus()).thenReturn(status);
        when(workflow.getActiveVersion()).thenReturn(active);

        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "trig_1", WorkflowTriggerType.WEBHOOK, objectMapper.readTree(configJson));
        trigger.updateWebhookCredentials(WebhookTokenService.hash(TOKEN), null);
        if (enabled) {
            trigger.enable();
        }
        return trigger;
    }

    private void stubToken(WorkflowTrigger trigger) {
        when(triggerRepository.findByWebhookTokenHash(WebhookTokenService.hash(TOKEN)))
                .thenReturn(Optional.of(trigger));
    }

    @Test
    void unknownTokenReturns404() {
        when(triggerRepository.findByWebhookTokenHash(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.ingest(TOKEN, "{}".getBytes(StandardCharsets.UTF_8),
                "application/json", "evt-1"))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.WEBHOOK_NOT_FOUND));
    }

    @Test
    void inactiveWorkflowReturns409() throws Exception {
        stubToken(trigger(WorkflowStatus.INACTIVE, false, "{}"));

        assertThatThrownBy(() -> service.ingest(TOKEN, "{}".getBytes(StandardCharsets.UTF_8),
                "application/json", null))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.WORKFLOW_NOT_ACTIVE));
    }

    @Test
    void requireSignatureFailsClosedWith401() throws Exception {
        stubToken(trigger(WorkflowStatus.ACTIVE, true, "{ \"requireSignature\": true }"));

        assertThatThrownBy(() -> service.ingest(TOKEN, "{}".getBytes(StandardCharsets.UTF_8),
                "application/json", null))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.WEBHOOK_SIGNATURE_INVALID));
    }

    @Test
    void nonJsonContentTypeReturns415AndOversizedReturns413() {
        assertThatThrownBy(() -> service.ingest(TOKEN, "hello".getBytes(StandardCharsets.UTF_8),
                "text/plain", null))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE));

        byte[] oversized = new byte[2048];
        assertThatThrownBy(() -> service.ingest(TOKEN, oversized, "application/json", null))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE));
    }

    @Test
    void malformedJsonReturns400() {
        assertThatThrownBy(() -> service.ingest(TOKEN, "{not json".getBytes(StandardCharsets.UTF_8),
                "application/json", null))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.MALFORMED_JSON));
    }

    @Test
    void validWebhookFiresTriggerServiceWithEventId() throws Exception {
        stubToken(trigger(WorkflowStatus.ACTIVE, true, "{}"));
        UUID executionId = UUID.randomUUID();
        when(triggerService.fire(any())).thenReturn(
                new TriggerService.ExecutionCreationResult(executionId, "PENDING", false));

        var result = service.ingest(
                TOKEN,
                "{ \"email\": \"a@b.com\" }".getBytes(StandardCharsets.UTF_8),
                "application/json; charset=utf-8",
                "signup-1042");

        assertThat(result.executionId()).isEqualTo(executionId);
        assertThat(result.duplicate()).isFalse();
        ArgumentCaptor<TriggerService.TriggerRequest> captor =
                ArgumentCaptor.forClass(TriggerService.TriggerRequest.class);
        verify(triggerService).fire(captor.capture());
        assertThat(captor.getValue().workflowId()).isEqualTo(WORKFLOW_ID);
        assertThat(captor.getValue().triggerType()).isEqualTo("WEBHOOK");
        assertThat(captor.getValue().idempotencyKey()).isEqualTo("signup-1042");
        assertThat(captor.getValue().payload().get("email").asText()).isEqualTo("a@b.com");
        verify(triggerService).fire(eq(captor.getValue()));
    }
}
