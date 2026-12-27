package com.trigrid.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.IntegrationTestBase;
import com.trigrid.action.http.HttpRequestData;
import com.trigrid.action.http.HttpResponseData;
import com.trigrid.action.http.HttpTransport;
import com.trigrid.auth.JwtService;
import com.trigrid.oauth.OAuthProvider;
import com.trigrid.oauth.OAuthProviderClient;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Phase 8: OAuth authorize/callback -> connected account -> workflow connector
 *  action, with mocked provider token/transport seams (no real credentials). */
class Phase8ConnectorsIT extends IntegrationTestBase {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;
    static final List<HttpRequestData> SENT = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class StubConfig {
        @Bean
        @Primary
        HttpTransport stubTransport() {
            return request -> {
                SENT.add(request);
                String url = request.url();
                String payload = "{}";
                if (url.contains("chat.postMessage")) payload = "{\"ok\":true,\"channel\":\"C1\",\"ts\":\"111.1\"}";
                else if (url.contains("conversations.list")) payload = "{\"ok\":true,\"channels\":[{\"id\":\"C1\",\"name\":\"general\"}]}";
                else if (url.contains("/issues")) payload = "{\"number\":3,\"html_url\":\"https://github.com/o/r/issues/3\"}";
                else if (url.contains("sheets.googleapis.com")) payload = "{\"values\":[[\"a\"]]}";
                return new HttpResponseData(200, Map.of("Content-Type", "application/json"),
                        payload.getBytes(StandardCharsets.UTF_8), false);
            };
        }

        @Bean
        @Primary
        OAuthProviderClient stubOAuthClient() {
            return new OAuthProviderClient() {
                @Override public TokenResponse exchangeCode(OAuthProvider p, String code, String verifier, String redirect) {
                    return new TokenResponse("stub-access-" + p.key(), "stub-refresh", 3600L, "Bearer", "scope-a");
                }
                @Override public TokenResponse refresh(OAuthProvider p, String rt) {
                    return new TokenResponse("stub-access-refreshed", "stub-refresh-2", 3600L, "Bearer", "scope-a");
                }
                @Override public void revoke(OAuthProvider p, String token) { /* no-op */ }
                @Override public ExternalIdentity fetchIdentity(OAuthProvider p, String token) {
                    return switch (p) {
                        case GOOGLE -> new ExternalIdentity("google-sub-1", null, "Gina User", "gina@example.com");
                        case SLACK -> new ExternalIdentity("T1:U1", "T1", "gina", null);
                        case GITHUB -> new ExternalIdentity("42", null, "octo", "octo@example.com");
                    };
                }
            };
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JwtService jwtService;

    @BeforeEach
    void clean() {
        SENT.clear();
        jdbcTemplate.execute(
                "TRUNCATE TABLE trigrid.integration_requests, trigrid.execution_logs, trigrid.execution_steps, "
                        + "trigrid.executions, trigrid.workflow_triggers, trigrid.workflow_versions, "
                        + "trigrid.workflows, trigrid.connected_accounts, trigrid.oauth_authorization_states, "
                        + "trigrid.integrations, trigrid.credentials, trigrid.users CASCADE");
    }

    @Test
    void oauthConnectThenWorkflowSlackActionEndToEnd() throws Exception {
        UUID owner = insertUser("owner8@example.com");
        String auth = bearer(owner);

        // Directory lists configured providers without secrets.
        MvcResult dir = mockMvc.perform(get("/api/connectors").header(AUTH, auth))
                .andExpect(status().isOk()).andReturn();
        assertThat(dir.getResponse().getContentAsString()).contains("\"provider\":\"google\"")
                .doesNotContain("test-google-secret");

        // Authorize (Google, PKCE S256) then callback.
        MvcResult authz = mockMvc.perform(post("/api/connectors/google/authorize").header(AUTH, auth))
                .andExpect(status().isOk()).andReturn();
        String authorizeUrl = parse(authz).path("data").path("authorizationUrl").asText();
        assertThat(authorizeUrl).contains("accounts.google.com").contains("code_challenge")
                .contains("code_challenge_method=S256");
        String state = queryParam(authorizeUrl, "state");
        assertThat(state).isNotBlank();

        mockMvc.perform(get("/api/oauth/callback/google").queryParam("code", "code-1").queryParam("state", state))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION,
                        org.hamcrest.Matchers.containsString("/integrations?oauth=success&provider=google")));

        // Replay of the same state fails closed (error redirect, still one account).
        mockMvc.perform(get("/api/oauth/callback/google").queryParam("code", "code-1").queryParam("state", state))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION,
                        org.hamcrest.Matchers.containsString("oauth=error")));

        MvcResult accounts = mockMvc.perform(get("/api/connected-accounts").header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].provider").value("google"))
                .andExpect(jsonPath("$.data[0].email").value("gina@example.com"))
                .andReturn();
        String accountsBody = accounts.getResponse().getContentAsString();
        assertThat(accountsBody).doesNotContain("stub-access").doesNotContain("stub-refresh");
        UUID accountId = UUID.fromString(parse(accounts).path("data").path(0).path("id").asText());
        Integer encrypted = jdbcTemplate.queryForObject(
                "SELECT CASE WHEN access_token_encrypted LIKE '%stub-access%' THEN 1 ELSE 0 END FROM trigrid.connected_accounts WHERE id = ?",
                Integer.class, accountId);
        assertThat(encrypted).isEqualTo(0);

        // Workflow: manual -> Slack send with interpolation, using the connected account.
        Map<String, Object> definition = definition(List.of(
                node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                node("slack_1", "ACTION_SLACK", "Notify", Map.of(
                        "operation", "SEND_MESSAGE",
                        "connectedAccountId", accountId.toString(),
                        "channel", "C1",
                        "text", "Deploy finished: {{trigger.body.msg}}"))),
            List.of(edge("e1", "trig_1", "slack_1")));
        UUID workflowId = createWorkflow(auth, "Notify Flow", definition);
        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());

        // Slack account for the connector (separate provider account of same owner).
        UUID slackAccount = connectAccount(auth, "slack");

        Map<String, Object> slackDefinition = definition(List.of(
                node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                node("slack_1", "ACTION_SLACK", "Notify", Map.of(
                        "operation", "SEND_MESSAGE",
                        "connectedAccountId", slackAccount.toString(),
                        "channel", "C1",
                        "text", "Deploy finished: {{trigger.body.msg}}"))),
            List.of(edge("e1", "trig_1", "slack_1")));
        UUID slackWorkflow = createWorkflow(auth, "Slack Flow", slackDefinition);
        mockMvc.perform(post("/api/workflows/{id}/activate", slackWorkflow).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        MvcResult run = mockMvc.perform(post("/api/workflows/{id}/run", slackWorkflow).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("payload", Map.of("msg", "v1.2")))))
                .andExpect(status().isAccepted()).andReturn();
        UUID executionId = UUID.fromString(parse(run).path("data").path("executionId").asText());
        awaitStatus(executionId, "SUCCESS");

        HttpRequestData slackCall = SENT.stream()
                .filter(r -> r.url().contains("chat.postMessage")).findFirst().orElseThrow();
        assertThat(new String(slackCall.body(), StandardCharsets.UTF_8)).contains("Deploy finished: v1.2");
        assertThat(slackCall.headers()).containsEntry("Authorization", "Bearer stub-access-slack");
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.integration_requests WHERE kind='SLACK' AND execution_id = ? AND success=true",
                Integer.class, executionId);
        assertThat(rows).isEqualTo(1);

        // Cross-owner: account invisible and not disconnectable.
        UUID other = insertUser("other8@example.com");
        mockMvc.perform(get("/api/connected-accounts/{id}", slackAccount).header(AUTH, bearer(other)))
                .andExpect(status().isNotFound());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                        "/api/connected-accounts/{id}", slackAccount).header(AUTH, bearer(other)))
                .andExpect(status().isNotFound());

        // Disconnect blocked while ACTIVE workflow references the account.
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                        "/api/connected-accounts/{id}", slackAccount).header(AUTH, auth))
                .andExpect(status().isConflict());
    }

    @Test
    void foreignConnectedAccountRejectedAtActivation() throws Exception {
        UUID owner = insertUser("owner9@example.com");
        UUID other = insertUser("other9@example.com");
        String auth = bearer(owner);
        UUID otherAccount = connectAccount(bearer(other), "github");

        Map<String, Object> definition = definition(List.of(
                node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                node("gh_1", "ACTION_GITHUB", "Issue", Map.of(
                        "operation", "CREATE_ISSUE",
                        "connectedAccountId", otherAccount.toString(),
                        "repo", "octo/hello", "title", "Bug"))),
            List.of(edge("e1", "trig_1", "gh_1")));
        UUID workflowId = createWorkflow(auth, "Foreign GH", definition);
        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnprocessableEntity());
    }

    // --- helpers ---

    private UUID connectAccount(String auth, String provider) throws Exception {
        MvcResult authz = mockMvc.perform(post("/api/connectors/{p}/authorize", provider).header(AUTH, auth))
                .andExpect(status().isOk()).andReturn();
        String url = parse(authz).path("data").path("authorizationUrl").asText();
        String state = queryParam(url, "state");
        mockMvc.perform(get("/api/oauth/callback/{p}", provider).queryParam("code", "c").queryParam("state", state))
                .andExpect(status().isFound());
        MvcResult accounts = mockMvc.perform(get("/api/connected-accounts?provider={p}", provider).header(AUTH, auth))
                .andExpect(status().isOk()).andReturn();
        return UUID.fromString(parse(accounts).path("data").path(0).path("id").asText());
    }

    private String queryParam(String url, String name) {
        int i = url.indexOf(name + "=");
        assertThat(i).isGreaterThan(0);
        int end = url.indexOf('&', i);
        String raw = end < 0 ? url.substring(i + name.length() + 1) : url.substring(i + name.length() + 1, end);
        return URLDecoder.decode(raw, StandardCharsets.UTF_8);
    }

    private void awaitStatus(UUID id, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        String s = null;
        while (System.currentTimeMillis() < deadline) {
            s = jdbcTemplate.queryForObject("SELECT status FROM trigrid.executions WHERE id = ?", String.class, id);
            if (expected.equals(s)) return;
            Thread.sleep(100);
        }
        String detail = "";
        try {
            detail = jdbcTemplate.queryForObject(
                    "SELECT coalesce(error_code,'') || '|' || coalesce(error_message,'') FROM trigrid.executions WHERE id = ?",
                    String.class, id);
        } catch (RuntimeException ignored) {}
        throw new AssertionError("Execution " + id + " did not reach " + expected + " (last=" + s + ", error=" + detail + ")");
    }

    private UUID createWorkflow(String auth, String name, Map<String, Object> definition) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/workflows").header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", name, "definition", definition))))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(parse(r).path("data").path("id").asText());
    }

    private Map<String, Object> node(String id, String type, String label, Map<String, Object> config) {
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("id", id);
        n.put("position", Map.of("x", 10, "y", 10));
        n.put("data", Map.of("label", label, "config", config));
        n.put("type", type);
        return n;
    }

    private Map<String, Object> edge(String id, String s, String t) {
        return Map.of("id", id, "source", s, "target", t);
    }

    private Map<String, Object> definition(List<Map<String, Object>> nodes, List<Map<String, Object>> edges) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("settings", Map.of("timeoutSeconds", 300));
        d.put("nodes", nodes);
        d.put("edges", edges);
        return d;
    }

    private UUID insertUser(String email) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO trigrid.users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                id, email, "test-only-hash", "Test User");
        return id;
    }

    private String bearer(UUID userId) { return "Bearer " + jwtService.issueAccessToken(userId, "USER"); }
    private String json(Object v) throws Exception { return objectMapper.writeValueAsString(v); }
    private JsonNode parse(MvcResult r) throws Exception {
        return objectMapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
