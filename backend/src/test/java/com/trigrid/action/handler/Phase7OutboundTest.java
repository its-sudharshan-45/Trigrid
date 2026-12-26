package com.trigrid.action.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionResult;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.action.http.HttpRequestData;
import com.trigrid.action.http.HttpResponseData;
import com.trigrid.action.http.HttpTransport;
import com.trigrid.integration.IntegrationRequestRecord;
import com.trigrid.integration.IntegrationRequestRecorder;
import com.trigrid.integration.IntegrationService;
import com.trigrid.integration.auth.ApiKeyAuthenticator;
import com.trigrid.integration.auth.BearerTokenAuthenticator;
import com.trigrid.integration.auth.NoneAuthenticator;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class Phase7OutboundTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID EXECUTION = UUID.randomUUID();

    private ActionContext ctx(String json) throws Exception {
        return new ActionContext(objectMapper.readTree(json), EXECUTION, "node_1",
                EXECUTION + ":node_1", OWNER, Map.of());
    }

    @Test
    void outboundWebhookRejectsGetAndDelegatesPostWithDeliveryHeader() throws Exception {
        HttpRequestHandler http = mock(HttpRequestHandler.class);
        when(http.execute(any())).thenReturn(ActionResult.success(Map.of("status", 200)));
        OutboundWebhookHandler handler = new OutboundWebhookHandler(http);

        assertThatThrownBy(() -> handler.execute(ctx(
                "{\"method\":\"GET\",\"url\":\"https://93.184.216.34/hook\"}")))
                .isInstanceOfSatisfying(NonRetryableActionException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo("INVALID_NODE_CONFIG"));

        ActionResult result = handler.execute(ctx(
                "{\"url\":\"https://93.184.216.34/hook\",\"body\":{\"a\":1}}"));
        assertThat(result.output().get("status")).isEqualTo(200);

        ArgumentCaptor<ActionContext> captor = ArgumentCaptor.forClass(ActionContext.class);
        verify(http).execute(captor.capture());
        var delegated = captor.getValue();
        assertThat(delegated.resolvedConfig().get("method").asText()).isEqualTo("POST");
        assertThat(delegated.resolvedConfig().path("headers").get("X-Trigrid-Delivery-Id").asText())
                .isEqualTo(EXECUTION + ":node_1");
        assertThat(delegated.metadata().get("integrationRequestKind"))
                .isEqualTo(IntegrationRequestRecord.KIND_OUTBOUND_WEBHOOK);
    }

    @Test
    void outboundWebhookValidateRejectsGet() throws Exception {
        OutboundWebhookHandler handler = new OutboundWebhookHandler(mock(HttpRequestHandler.class));
        assertThatThrownBy(() -> handler.validate(objectMapper.readTree(
                "{\"method\":\"GET\",\"url\":\"https://92.184.216.34/hook\"}")))
                .isInstanceOf(com.trigrid.action.InvalidNodeConfigException.class);
    }

    @Test
    void httpHandlerRecordsSuccessAndFailureOutcomes() throws Exception {
        IntegrationService integrations = mock(IntegrationService.class);
        HttpTransport transport = mock(HttpTransport.class);
        IntegrationRequestRecorder recorder = mock(IntegrationRequestRecorder.class);
        HttpRequestHandler handler = new HttpRequestHandler(integrations, transport, objectMapper,
                List.of(new BearerTokenAuthenticator(), new ApiKeyAuthenticator(), new NoneAuthenticator()),
                recorder);

        when(transport.send(any(HttpRequestData.class))).thenReturn(new HttpResponseData(
                201, Map.of(), "{\"ok\":true}".getBytes(StandardCharsets.UTF_8), false));
        handler.execute(ctx("{\"method\":\"POST\",\"url\":\"https://93.184.216.34/hook\"}"));

        ArgumentCaptor<IntegrationRequestRecord> captor =
                ArgumentCaptor.forClass(IntegrationRequestRecord.class);
        verify(recorder).record(captor.capture());
        assertThat(captor.getValue().success()).isTrue();
        assertThat(captor.getValue().statusCode()).isEqualTo(201);
        assertThat(captor.getValue().kind()).isEqualTo(IntegrationRequestRecord.KIND_HTTP_REQUEST);
        assertThat(captor.getValue().executionId()).isEqualTo(EXECUTION);

        when(transport.send(any(HttpRequestData.class))).thenReturn(new HttpResponseData(
                503, Map.of(), "down".getBytes(StandardCharsets.UTF_8), false));
        assertThatThrownBy(() -> handler.execute(ctx(
                "{\"method\":\"POST\",\"url\":\"https://93.184.216.34/hook\"}")))
                .isInstanceOf(RetryableActionException.class);
        verify(recorder, org.mockito.Mockito.times(2)).record(captor.capture());
        IntegrationRequestRecord failure = captor.getValue();
        assertThat(failure.success()).isFalse();
        assertThat(failure.statusCode()).isEqualTo(503);
        assertThat(failure.errorCode()).isEqualTo("HTTP_UNAVAILABLE");
        assertThat(failure.responseBodySnippet()).isEqualTo("down");
    }
}
