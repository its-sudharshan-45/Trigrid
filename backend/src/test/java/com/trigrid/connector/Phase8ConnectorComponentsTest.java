package com.trigrid.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.ActionContext;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.action.http.HttpRequestData;
import com.trigrid.action.http.HttpResponseData;
import com.trigrid.action.http.HttpTransport;
import com.trigrid.common.validation.NodeSpecRegistry;
import com.trigrid.connector.github.GitHubConnector;
import com.trigrid.connector.google.GoogleSheetsConnector;
import com.trigrid.connector.slack.SlackConnector;
import com.trigrid.execution.ExecutionRecoveryService;
import com.trigrid.execution.ExecutionStep;
import com.trigrid.oauth.OAuthProvider;
import com.trigrid.oauth.OAuthTokenService;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class Phase8ConnectorComponentsTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<HttpRequestData> sent = new ArrayList<>();
    private int status = 200;
    private String body = "{}";

    private ProviderHttp http() {
        HttpTransport transport = req -> {
            sent.add(req);
            return new HttpResponseData(status, Map.of(), body.getBytes(StandardCharsets.UTF_8), false);
        };
        return new ProviderHttp(transport, mapper);
    }

    private JsonNode config(Map<String, Object> values) {
        return mapper.valueToTree(values);
    }

    private ApplicationConnector.ConnectorContext ctx(OAuthProvider p) {
        return new ApplicationConnector.ConnectorContext(UUID.randomUUID(), UUID.randomUUID(), p,
                "exec:node", UUID.randomUUID(), "node_1", "token-xyz");
    }

    @Test
    void googleSheetsReadAppendUpdateCreateShapes() throws Exception {
        body = "{\"values\":[[\"a\",\"b\"]]}";
        GoogleSheetsConnector sheets = new GoogleSheetsConnector(http());
        var read = sheets.execute(ctx(OAuthProvider.GOOGLE),
                config(Map.of("operation", "READ_ROWS", "spreadsheetId", "sheet1", "range", "A1:B2")));
        assertThat(read.method()).isEqualTo("GET");
        assertThat(read.url()).contains("spreadsheets/sheet1/values/A1:B2");
        assertThat(read.output()).containsKey("values");

        body = "{\"updates\":{\"updatedRows\":1}}";
        var append = sheets.execute(ctx(OAuthProvider.GOOGLE), config(Map.of(
                "operation", "APPEND_ROWS", "spreadsheetId", "sheet1",
                "values", List.of(List.of("x", "y")))));
        assertThat(append.method()).isEqualTo("POST");
        assertThat(append.url()).contains(":append");
        assertThat(new String(sent.get(sent.size() - 1).body(), StandardCharsets.UTF_8))
                .contains("\"values\":[[\"x\",\"y\"]]");

        var update = sheets.execute(ctx(OAuthProvider.GOOGLE), config(Map.of(
                "operation", "UPDATE_ROWS", "spreadsheetId", "sheet1", "range", "A1:B1",
                "values", List.of(List.of("1", "2")))));
        assertThat(update.method()).isEqualTo("PUT");

        body = "{\"spreadsheetId\":\"new1\",\"properties\":{\"title\":\"Report\"}}";
        var created = sheets.execute(ctx(OAuthProvider.GOOGLE),
                config(Map.of("operation", "CREATE_SPREADSHEET", "title", "Report")));
        assertThat(created.output()).containsEntry("spreadsheetId", "new1");
    }

    @Test
    void googleValuesMustBeArrayOfArrays() {
        GoogleSheetsConnector sheets = new GoogleSheetsConnector(http());
        assertThatThrownBy(() -> sheets.execute(ctx(OAuthProvider.GOOGLE), config(Map.of(
                "operation", "APPEND_ROWS", "spreadsheetId", "s", "values", List.of("not-a-row")))))
                .isInstanceOf(NonRetryableActionException.class);
    }

    @Test
    void slackSendAndOkFalseMapping() {
        body = "{\"ok\":true,\"channel\":\"C1\",\"ts\":\"123.4\"}";
        SlackConnector slack = new SlackConnector(http());
        var sentMsg = slack.execute(ctx(OAuthProvider.SLACK), config(Map.of(
                "operation", "SEND_MESSAGE", "channel", "C1", "text", "hello {{trigger.body.name}} resolved")));
        assertThat(sentMsg.method()).isEqualTo("POST");
        assertThat(sentMsg.output()).containsEntry("ts", "123.4");

        body = "{\"ok\":false,\"error\":\"channel_not_found\"}";
        assertThatThrownBy(() -> slack.execute(ctx(OAuthProvider.SLACK), config(Map.of(
                "operation", "SEND_MESSAGE", "channel", "C9", "text", "hi"))))
                .isInstanceOf(NonRetryableActionException.class);

        body = "{\"ok\":false,\"error\":\"ratelimited\"}";
        assertThatThrownBy(() -> slack.execute(ctx(OAuthProvider.SLACK), config(Map.of(
                "operation", "SEND_MESSAGE", "channel", "C1", "text", "hi"))))
                .isInstanceOf(RetryableActionException.class);
    }

    @Test
    void githubCreateIssueAndCommentShapesAndValidation() {
        body = "{\"number\":7,\"html_url\":\"https://github.com/o/r/issues/7\"}";
        GitHubConnector gh = new GitHubConnector(http());
        var issue = gh.execute(ctx(OAuthProvider.GITHUB), config(Map.of(
                "operation", "CREATE_ISSUE", "repo", "octo/hello", "title", "Bug", "labels", "bug,triage")));
        assertThat(issue.method()).isEqualTo("POST");
        assertThat(issue.url()).contains("/repos/octo/hello/issues");
        assertThat(new String(sent.get(sent.size() - 1).body(), StandardCharsets.UTF_8))
                .contains("\"bug\"").contains("\"triage\"");

        var comment = gh.execute(ctx(OAuthProvider.GITHUB), config(Map.of(
                "operation", "CREATE_ISSUE_COMMENT", "repo", "octo/hello", "issueNumber", 7, "body", "me too")));
        assertThat(comment.url()).contains("/issues/7/comments");

        assertThatThrownBy(() -> gh.execute(ctx(OAuthProvider.GITHUB), config(Map.of(
                "operation", "LIST_ISSUES", "repo", "noslash"))))
                .isInstanceOf(NonRetryableActionException.class);
    }

    @Test
    void providerHttpMapsPermanentVsTransient() {
        ProviderHttp h = http();
        status = 403; body = "{\"error\":{\"message\":\"insufficient permission\"}}";
        assertThatThrownBy(() -> h.send("GET", "https://www.googleapis.com/x", Map.of(), null))
                .isInstanceOf(NonRetryableActionException.class)
                .satisfies(ex -> assertThat(((NonRetryableActionException) ex).errorCode())
                        .isEqualTo(ProviderHttp.PROVIDER_INSUFFICIENT_SCOPES));
        status = 503; body = "{}";
        assertThatThrownBy(() -> h.send("GET", "https://www.googleapis.com/x", Map.of(), null))
                .isInstanceOf(RetryableActionException.class);
        status = 429;
        assertThatThrownBy(() -> h.send("GET", "https://api.github.com/x", Map.of(), null))
                .isInstanceOf(RetryableActionException.class)
                .satisfies(ex -> assertThat(((RetryableActionException) ex).errorCode())
                        .isEqualTo(ProviderHttp.PROVIDER_RATE_LIMITED));
    }

    @Test
    void handlerRejectsUnknownOperationAndMissingAccount() {
        OAuthTokenService tokens = org.mockito.Mockito.mock(OAuthTokenService.class);
        SlackActionHandler handler = new SlackActionHandler(new SlackConnector(http()), tokens, mapper);
        assertThatThrownBy(() -> handler.validate(config(Map.of(
                "operation", "DELETE_EVERYTHING", "connectedAccountId", UUID.randomUUID().toString()))))
                .isInstanceOf(com.trigrid.action.InvalidNodeConfigException.class);
        assertThatThrownBy(() -> handler.validate(config(Map.of("operation", "SEND_MESSAGE"))))
                .isInstanceOf(com.trigrid.action.InvalidNodeConfigException.class);
    }

    @Test
    void handlerExecutesWithRefreshedTokenFromTokenService() {
        body = "{\"ok\":true,\"ts\":\"9.9\"}";
        OAuthTokenService tokens = org.mockito.Mockito.mock(OAuthTokenService.class);
        UUID account = UUID.randomUUID();
        org.mockito.Mockito.when(tokens.getValidAccessToken(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(account), org.mockito.ArgumentMatchers.eq(OAuthProvider.SLACK)))
                .thenReturn("fresh-token");
        SlackActionHandler handler = new SlackActionHandler(new SlackConnector(http()), tokens, mapper);
        JsonNode cfg = config(Map.of("operation", "SEND_MESSAGE", "connectedAccountId", account.toString(),
                "channel", "C1", "text", "hi"));
        var result = handler.execute(new ActionContext(cfg, UUID.randomUUID(), "slack_1", "op1", UUID.randomUUID(), Map.of()));
        assertThat(result.output()).containsEntry("ts", "9.9");
        assertThat(sent.get(sent.size() - 1).headers()).containsEntry("Authorization", "Bearer fresh-token");
    }

    @Test
    void registryParityWithNodeSpecAndRecoveryReadOnlyRules() {
        ConnectorRegistry registry = new ConnectorRegistry(List.of(
                new GoogleSheetsConnector(http()), new SlackConnector(http()), new GitHubConnector(http())));
        assertThat(registry.find(OAuthProvider.GOOGLE).orElseThrow().operations())
                .extracting(ConnectorOperation::id)
                .containsExactlyInAnyOrderElementsOf(NodeSpecRegistry.GOOGLE_SHEETS_OPERATIONS);
        assertThat(registry.find(OAuthProvider.SLACK).orElseThrow().operations())
                .extracting(ConnectorOperation::id)
                .containsExactlyInAnyOrderElementsOf(NodeSpecRegistry.SLACK_OPERATIONS);
        assertThat(registry.find(OAuthProvider.GITHUB).orElseThrow().operations())
                .extracting(ConnectorOperation::id)
                .containsExactlyInAnyOrderElementsOf(NodeSpecRegistry.GITHUB_OPERATIONS);

        ExecutionStep read = new ExecutionStep(UUID.randomUUID(), "sheets_1", "ACTION_GOOGLE_SHEETS", "Sheets", 1);
        ReflectionTestUtils.setField(read, "input", config(Map.of("operation", "READ_ROWS")));
        assertThat(ExecutionRecoveryService.isSafeToReplay(read)).isTrue();

        ExecutionStep write = new ExecutionStep(UUID.randomUUID(), "slack_1", "ACTION_SLACK", "Slack", 1);
        ReflectionTestUtils.setField(write, "input", config(Map.of("operation", "SEND_MESSAGE")));
        assertThat(ExecutionRecoveryService.isSafeToReplay(write)).isFalse();
    }
}
