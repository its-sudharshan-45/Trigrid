package com.trigrid.action.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.action.email.EmailMessage;
import com.trigrid.action.email.EmailTransport;
import com.trigrid.action.http.HttpRequestData;
import com.trigrid.action.http.HttpResponseData;
import com.trigrid.action.http.HttpTransport;
import com.trigrid.execution.ExecutionLogLevel;
import com.trigrid.execution.ExecutionLogService;
import com.trigrid.integration.ActionIntegration;
import com.trigrid.integration.IntegrationService;
import com.trigrid.integration.IntegrationStatus;
import com.trigrid.integration.IntegrationType;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ActionHandlersTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID EXECUTION = UUID.randomUUID();

    private JsonNode json(String text) throws Exception {
        return objectMapper.readTree(text);
    }

    private ActionContext ctx(JsonNode config) {
        return new ActionContext(config, EXECUTION, "node_1", EXECUTION + ":node_1", OWNER, Map.of());
    }

    // --- LogHandler ---

    @Test
    void logHandlerValidatesAndLogsWithStepLink() throws Exception {
        ExecutionLogService logService = mock(ExecutionLogService.class);
        LogHandler handler = new LogHandler(logService);
        handler.validate(json("""
{ "message": "hello", "level": "WARN" }
"""));
        assertThatThrownBy(() -> handler.validate(json("""
{ "level": "WARN" }
""")))
                .isInstanceOf(InvalidNodeConfigException.class);

        UUID stepId = UUID.randomUUID();
        ActionContext context = new ActionContext(
                json("""
{ "message": "hello", "level": "WARN" }
"""),
                EXECUTION, "node_1", "op", OWNER, Map.of("stepId", stepId));
        ActionResult result = handler.execute(context);

        assertThat(result.output()).isEqualTo(Map.of("logged", true));
        verify(logService).log(
                org.mockito.ArgumentMatchers.eq(EXECUTION),
                org.mockito.ArgumentMatchers.eq(stepId),
                org.mockito.ArgumentMatchers.eq(ExecutionLogLevel.WARN),
                org.mockito.ArgumentMatchers.eq("hello"),
                any());
    }

    // --- SendEmailHandler ---

    @Test
    void emailHandlerSendsViaOwnedSmtpIntegration() throws Exception {
        IntegrationService integrations = mock(IntegrationService.class);
        EmailTransport transport = mock(EmailTransport.class);
        UUID integrationId = UUID.randomUUID();
        UUID credentialId = UUID.randomUUID();
        JsonNode smtpConfig = json("""
                {
                  "host": "smtp.example.com", "port": 587, "startTls": true,
                  "username": "no-reply@example.com", "fromAddress": "no-reply@example.com",
                  "fromName": "Trigrid"
                }
                """);
        when(integrations.findForAction(OWNER, integrationId)).thenReturn(Optional.of(
                new ActionIntegration(integrationId, IntegrationType.SMTP, smtpConfig,
                        IntegrationStatus.ACTIVE, credentialId)));
        when(integrations.decryptCredential(OWNER, credentialId)).thenReturn("smtp-secret");
        when(transport.send(any(EmailMessage.class))).thenReturn("<msg-1@smtp>");

        SendEmailHandler handler = new SendEmailHandler(integrations, transport);
        JsonNode config = json("""
                {
                  "integrationId": "%s", "to": "ravi@example.com",
                  "subject": "Welcome", "body": "Hi Ravi"
                }
                """.formatted(integrationId));

        ActionResult result = handler.execute(ctx(config));

        assertThat(result.output()).containsEntry("status", "SENT")
                .containsEntry("messageId", "<msg-1@smtp>");
        ArgumentCaptor<EmailMessage> captor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(transport).send(captor.capture());
        assertThat(captor.getValue().to()).containsExactly("ravi@example.com");
        assertThat(captor.getValue().password()).isEqualTo("smtp-secret");
    }

    @Test
    void emailHandlerRejectsUnknownAndDisabledIntegration() throws Exception {
        IntegrationService integrations = mock(IntegrationService.class);
        EmailTransport transport = mock(EmailTransport.class);
        UUID integrationId = UUID.randomUUID();
        JsonNode config = json("""
                {
                  "integrationId": "%s", "to": "a@b.com", "subject": "S", "body": "B"
                }
                """.formatted(integrationId));
        SendEmailHandler handler = new SendEmailHandler(integrations, transport);

        when(integrations.findForAction(OWNER, integrationId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> handler.execute(ctx(config)))
                .isInstanceOfSatisfying(NonRetryableActionException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo("INTEGRATION_NOT_FOUND"));

        JsonNode smtpConfig = json("""
                { "host": "smtp.example.com", "port": 25, "startTls": false,
                  "fromAddress": "a@b.com" }
                """);
        when(integrations.findForAction(OWNER, integrationId)).thenReturn(Optional.of(
                new ActionIntegration(integrationId, IntegrationType.SMTP, smtpConfig,
                        IntegrationStatus.DISABLED, null)));
        assertThatThrownBy(() -> handler.execute(ctx(config)))
                .isInstanceOfSatisfying(NonRetryableActionException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo("INTEGRATION_DISABLED"));
    }

    // --- HttpRequestHandler ---

    @Test
    void httpHandlerReturnsParsedJsonBody() throws Exception {
        IntegrationService integrations = mock(IntegrationService.class);
        HttpTransport transport = mock(HttpTransport.class);
        when(transport.send(any(HttpRequestData.class))).thenReturn(new HttpResponseData(
                200, Map.of("Content-Type", "application/json"),
                "{\"ok\":true}".getBytes(StandardCharsets.UTF_8), false));

        HttpRequestHandler handler = new HttpRequestHandler(integrations, transport, objectMapper);
        ActionResult result = handler.execute(ctx(
                json("""
{ "method": "GET", "url": "https://93.184.216.34/items" }
""")));

        assertThat(result.output().get("status")).isEqualTo(200);
        JsonNode body = objectMapper.valueToTree(result.output().get("body"));
        assertThat(body.get("ok").asBoolean()).isTrue();

        ArgumentCaptor<HttpRequestData> captor = ArgumentCaptor.forClass(HttpRequestData.class);
        verify(transport).send(captor.capture());
        assertThat(captor.getValue().headers()).containsKey("Idempotency-Key");
    }

    @Test
    void httpHandlerClassifiesStatuses() throws Exception {
        IntegrationService integrations = mock(IntegrationService.class);
        HttpTransport transport = mock(HttpTransport.class);
        HttpRequestHandler handler = new HttpRequestHandler(integrations, transport, objectMapper);
        JsonNode config = json("""
{ "method": "GET", "url": "https://93.184.216.34/items" }
""");

        when(transport.send(any(HttpRequestData.class))).thenReturn(new HttpResponseData(
                503, Map.of(), new byte[0], false));
        assertThatThrownBy(() -> handler.execute(ctx(config)))
                .isInstanceOfSatisfying(RetryableActionException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo("HTTP_UNAVAILABLE"));

        when(transport.send(any(HttpRequestData.class))).thenReturn(new HttpResponseData(
                404, Map.of(), "nope".getBytes(StandardCharsets.UTF_8), false));
        assertThatThrownBy(() -> handler.execute(ctx(config)))
                .isInstanceOfSatisfying(NonRetryableActionException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo("HTTP_REQUEST_REJECTED"));

        when(transport.send(any(HttpRequestData.class))).thenReturn(new HttpResponseData(
                302, Map.of("Location", "https://93.184.216.34/other"), new byte[0], false));
        assertThatThrownBy(() -> handler.execute(ctx(config)))
                .isInstanceOfSatisfying(NonRetryableActionException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo("HTTP_REDIRECT_BLOCKED"));
    }

    @Test
    void httpHandlerValidatesConfigAndInjectsBearerAuth() throws Exception {
        IntegrationService integrations = mock(IntegrationService.class);
        HttpTransport transport = mock(HttpTransport.class);
        HttpRequestHandler handler = new HttpRequestHandler(integrations, transport, objectMapper);

        assertThatThrownBy(() -> handler.validate(json("""
{ "method": "FETCH", "url": "https://x.test" }
""")))
                .isInstanceOf(InvalidNodeConfigException.class);
        assertThatThrownBy(() -> handler.validate(json("""
{ "method": "GET" }
""")))
                .isInstanceOf(InvalidNodeConfigException.class);

        UUID integrationId = UUID.randomUUID();
        UUID credentialId = UUID.randomUUID();
        JsonNode apiConfig = json("""
                { "baseUrl": "https://api.example.com", "authType": "BEARER" }
                """);
        when(integrations.findForAction(OWNER, integrationId)).thenReturn(Optional.of(
                new ActionIntegration(integrationId, IntegrationType.HTTP_API, apiConfig,
                        IntegrationStatus.ACTIVE, credentialId)));
        when(integrations.decryptCredential(OWNER, credentialId)).thenReturn("tok-123");
        when(transport.send(any(HttpRequestData.class))).thenReturn(new HttpResponseData(
                200, Map.of(), "{}".getBytes(StandardCharsets.UTF_8), false));

        JsonNode config = json("""
                { "method": "GET", "url": "/users", "integrationId": "%s" }
                """.formatted(integrationId));
        handler.execute(ctx(config));

        ArgumentCaptor<HttpRequestData> captor = ArgumentCaptor.forClass(HttpRequestData.class);
        verify(transport).send(captor.capture());
        assertThat(captor.getValue().url()).isEqualTo("https://api.example.com/users");
        assertThat(captor.getValue().headers().get("Authorization")).isEqualTo("Bearer tok-123");
    }
}
