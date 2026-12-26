package com.trigrid.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.common.util.DefaultSensitiveDataMasker;
import com.trigrid.common.util.SensitiveJsonMasker;
import com.trigrid.config.ExecutionProperties;
import com.trigrid.workflow.WebhookTokenService;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowStatus;
import com.trigrid.workflow.WorkflowTrigger;
import com.trigrid.workflow.WorkflowTriggerRepository;
import com.trigrid.workflow.WorkflowTriggerType;
import com.trigrid.workflow.WorkflowVersion;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class Phase7WebhookTest {

    private static final String TOKEN = "trg_TESTTOKEN0123456789abcdefghijklmnopqrstu";
    private static final UUID WORKFLOW_ID = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WorkflowTriggerRepository triggerRepository = mock(WorkflowTriggerRepository.class);
    private final TriggerService triggerService = mock(TriggerService.class);

    private ExecutionProperties props() {
        return new ExecutionProperties(null, null, 1024, null, null, null, false, null, null, null, null, null, null, null, null, null, null);
    }

    private WebhookIngestionService service(Clock clock) {
        return new WebhookIngestionService(
                triggerRepository, triggerService, objectMapper, props(), clock,
                new WebhookSignatureVerifier(clock),
                new WebhookRateLimiter(false, 60, clock),
                null, null,
                new SensitiveJsonMasker(new DefaultSensitiveDataMasker(), objectMapper));
    }

    private WorkflowTrigger trigger(String configJson) throws Exception {
        Workflow workflow = mock(Workflow.class);
        when(workflow.getId()).thenReturn(WORKFLOW_ID);
        when(workflow.getOwnerId()).thenReturn(OWNER);
        when(workflow.getStatus()).thenReturn(WorkflowStatus.ACTIVE);
        when(workflow.getActiveVersion()).thenReturn(mock(WorkflowVersion.class));
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "trig_1", WorkflowTriggerType.WEBHOOK, objectMapper.readTree(configJson));
        trigger.updateWebhookCredentials(WebhookTokenService.hash(TOKEN), null);
        trigger.enable();
        when(triggerRepository.findByWebhookTokenHash(any())).thenReturn(Optional.of(trigger));
        return trigger;
    }

    @Test
    void signatureVerifierAcceptsValidAndRejectsTamperedOrStale() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(clock);
        String secret = "whsec_test-secret";
        byte[] body = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);
        String timestamp = String.valueOf(NOW.getEpochSecond());
        String signature = "sha256=" + HexFormat.of().formatHex(
                WebhookSignatureVerifier.sign(timestamp, secret, body));

        assertThat(verifier.verify(timestamp, signature, secret, body)).isTrue();
        assertThat(verifier.verify(timestamp, signature, secret,
                "{\"a\":2}".getBytes(StandardCharsets.UTF_8))).isFalse();
        String stale = String.valueOf(NOW.getEpochSecond() - 600);
        String staleSig = "sha256=" + HexFormat.of().formatHex(
                WebhookSignatureVerifier.sign(stale, secret, body));
        assertThat(verifier.verify(stale, staleSig, secret, body)).isFalse();
        assertThat(verifier.verify(timestamp, null, secret, body)).isFalse();
        assertThat(verifier.verify("not-a-number", signature, secret, body)).isFalse();
    }

    @Test
    void rateLimiterAllowsBurstThenBlocksWithinWindow() {
        WebhookRateLimiter limiter = new WebhookRateLimiter(true, 2, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(limiter.tryAcquire("hash")).isTrue();
        assertThat(limiter.tryAcquire("hash")).isTrue();
        assertThat(limiter.tryAcquire("hash")).isFalse();
        assertThat(limiter.tryAcquire("other-hash")).isTrue();
    }

    @Test
    void getWebhookUsesQueryAsPayloadAndCapturesMetadata() throws Exception {
        trigger("{}");
        UUID executionId = UUID.randomUUID();
        when(triggerService.fire(any())).thenReturn(
                new TriggerService.ExecutionCreationResult(executionId, "PENDING", false));
        ObjectNode query = objectMapper.createObjectNode();
        query.put("q", "hello");
        query.put("page", "2");

        service(Clock.fixed(NOW, ZoneOffset.UTC)).ingest(TOKEN, new WebhookIngestionService.WebhookDelivery(
                "GET", new byte[0], null, "evt-get-1", null, null, Map.of(), query, "q=hello&page=2"));

        ArgumentCaptor<TriggerService.TriggerRequest> captor =
                ArgumentCaptor.forClass(TriggerService.TriggerRequest.class);
        org.mockito.Mockito.verify(triggerService).fire(captor.capture());
        assertThat(captor.getValue().payload().get("q").asText()).isEqualTo("hello");
        assertThat(captor.getValue().idempotencyKey()).isEqualTo("evt-get-1");
        assertThat(captor.getValue().metadata().get("method").asText()).isEqualTo("GET");
        assertThat(captor.getValue().metadata().path("query").get("q").asText()).isEqualTo("hello");
    }

    @Test
    void capturedHeadersExcludeAuthorizationAndCookie() {
        WebhookIngestionService service = service(Clock.fixed(NOW, ZoneOffset.UTC));
        var captured = service.captureHeaders(Map.of(
                "Authorization", List.of("Bearer secret-token"),
                "Cookie", List.of("session=abc"),
                "X-Custom-Source", List.of("crm"),
                "Content-Type", List.of("application/json")));
        assertThat(captured.has("authorization")).isFalse();
        assertThat(captured.has("cookie")).isFalse();
        assertThat(captured.get("x-custom-source").asText()).isEqualTo("crm");
        assertThat(captured.get("content-type").asText()).isEqualTo("application/json");
    }

    @Test
    void identicalBodiesDedupeWithinConfiguredWindow() throws Exception {
        trigger("{\"dedupeIdenticalBodiesSeconds\": 60}");
        when(triggerService.fire(any())).thenReturn(
                new TriggerService.ExecutionCreationResult(UUID.randomUUID(), "PENDING", false));
        WebhookIngestionService service = service(Clock.fixed(NOW, ZoneOffset.UTC));
        byte[] body = "{\"event\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        service.ingest(TOKEN, body, "application/json", null);
        service.ingest(TOKEN, body, "application/json", null);

        ArgumentCaptor<TriggerService.TriggerRequest> captor =
                ArgumentCaptor.forClass(TriggerService.TriggerRequest.class);
        org.mockito.Mockito.verify(triggerService, org.mockito.Mockito.times(2)).fire(captor.capture());
        List<String> keys = captor.getAllValues().stream().map(TriggerService.TriggerRequest::idempotencyKey).toList();
        assertThat(keys.get(0)).isNotNull().startsWith("body:");
        assertThat(keys.get(1)).isEqualTo(keys.get(0));
    }

    @Test
    void requireSignatureWithoutSecretStillFailsClosed() throws Exception {
        trigger("{\"requireSignature\": true}");
        WebhookIngestionService service = service(Clock.fixed(NOW, ZoneOffset.UTC));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.ingest(
                TOKEN, "{}".getBytes(StandardCharsets.UTF_8), "application/json", null))
                .isInstanceOfSatisfying(com.trigrid.common.exception.TrigridException.class,
                        ex -> assertThat(ex.errorCode())
                                .isEqualTo(com.trigrid.common.exception.ErrorCode.WEBHOOK_SIGNATURE_INVALID));
    }
}
