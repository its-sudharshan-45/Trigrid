package com.trigrid.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.IntegrationTestBase;
import com.trigrid.action.http.HttpRequestData;
import com.trigrid.action.http.HttpResponseData;
import com.trigrid.action.http.HttpTransport;
import com.trigrid.auth.JwtService;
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

/**
 * Phase 7: inbound webhook (POST + GET, dedupe) -> outbound webhook action
 * with integration auth, requesthistory recording, integration test endpoint,
 * and delete-in-use guard. Outbound HTTP is stubbed at the transport seam
 * because the SSRF guard blocks loopback destinations.
 */
class Phase7IntegrationsIT extends IntegrationTestBase {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;

    static final List<HttpRequestData> SENT = new CopyOnWriteArrayList<>();
    static volatile int RESPONSE_STATUS = 200;

    @TestConfiguration
    static class StubTransportConfig {
        @Bean
        @Primary
        HttpTransport stubHttpTransport() {
            return request -> {
                SENT.add(request);
                return new HttpResponseData(
                        RESPONSE_STATUS, Map.of("Content-Type", "application/json"),
                        "{\"received\":true}".getBytes(StandardCharsets.UTF_8), false);
            };
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JwtService jwtService;

    @BeforeEach
    void cleanDatabase() {
        SENT.clear();
        RESPONSE_STATUS = 200;
        jdbcTemplate.execute(
                "TRUNCATE TABLE trigrid.integration_requests, trigrid.execution_logs, trigrid.execution_steps, "
                        + "trigrid.executions, trigrid.workflow_triggers, trigrid.workflow_versions, "
                        + "trigrid.workflows, trigrid.integrations, trigrid.credentials, trigrid.users CASCADE");
    }

    @Test
    void webhookToOutboundWebhook_endToEndWithHistoryAndGuards() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);

        // Integration + connectivity test through the stub transport.
        MvcResult created = mockMvc.perform(post("/api/integrations").header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "name", "Hook API",
                                "type", "HTTP_API",
                                "config", Map.of("baseUrl", "https://93.184.216.34", "authType", "BEARER"),
                                "secret", "tok-secret-1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.hasSecret").value(true))
                .andReturn();
        UUID integrationId = UUID.fromString(parse(created).path("data").path("id").asText());

        mockMvc.perform(post("/api/integrations/{id}/test", integrationId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(true))
                .andExpect(jsonPath("$.data.statusCode").value(200));
        assertThat(SENT).isNotEmpty();
        assertThat(SENT.get(SENT.size() - 1).headers()).containsEntry("Authorization", "Bearer tok-secret-1");
        Integer testRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.integration_requests WHERE kind='INTEGRATION_TEST' AND success=true",
                Integer.class);
        assertThat(testRows).isEqualTo(1);

        // Workflow: webhook trigger -> outbound webhook with integration auth.
        Map<String, Object> definition = definition(
                List.of(
                        node("trig_1", "TRIGGER_WEBHOOK", "Webhook", Map.of()),
                        node("hook_1", "ACTION_OUTBOUND_WEBHOOK", "Send Hook", Map.of(
                                "method", "POST",
                                "url", "/hook",
                                "integrationId", integrationId.toString(),
                                "body", Map.of("event", "order.created", "id", "{{trigger.body.id}}")))),
                List.of(edge("e1", "trig_1", "hook_1")));
        MvcResult wfCreated = mockMvc.perform(post("/api/workflows").header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Hook Flow", "definition", definition))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode wfData = parse(wfCreated).path("data");
        UUID workflowId = UUID.fromString(wfData.path("id").asText());
        String webhookUrl = wfData.path("webhook").path("url").asText();
        String token = webhookUrl.substring(webhookUrl.lastIndexOf('/') + 1);
        assertThat(token).startsWith("trg_");

        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());

        // Inbound POST + duplicate delivery with the same event ID.
        MvcResult first = mockMvc.perform(post("/api/webhooks/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Trigrid-Event-Id", "evt-1")
                        .content("{\"id\":42}"))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID executionId = UUID.fromString(parse(first).path("data").path("executionId").asText());

        mockMvc.perform(post("/api/webhooks/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Trigrid-Event-Id", "evt-1")
                        .content("{\"id\":42}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.duplicate").value(true))
                .andExpect(jsonPath("$.data.executionId").value(executionId.toString()));

        awaitStatus(executionId, "SUCCESS");

        // Outbound call carried the interpolated body, delivery id, and auth.
        HttpRequestData outbound = SENT.stream()
                .filter(r -> r.url().contains("/hook")).findFirst().orElseThrow();
        assertThat(outbound.method()).isEqualTo("POST");
        assertThat(new String(outbound.body(), StandardCharsets.UTF_8)).contains("\"id\":42");
        assertThat(outbound.headers()).containsEntry("Authorization", "Bearer tok-secret-1");
        assertThat(outbound.headers()).containsKey("X-Trigrid-Delivery-Id");

        // History: inbound rows (incl. duplicate flag) + outbound row linked to execution.
        Integer inboundRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.integration_requests WHERE direction='INBOUND' AND execution_id = ?",
                Integer.class, executionId);
        assertThat(inboundRows).isGreaterThanOrEqualTo(1);
        Integer duplicateRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.integration_requests WHERE direction='INBOUND' AND duplicate=true",
                Integer.class);
        assertThat(duplicateRows).isEqualTo(1);
        Integer outboundRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.integration_requests WHERE kind='OUTBOUND_WEBHOOK' AND execution_id = ? AND success=true AND status_code=200",
                Integer.class, executionId);
        assertThat(outboundRows).isEqualTo(1);

        // GET webhook: query params become the payload and are stored as metadata.
        MvcResult getResult = mockMvc.perform(get("/api/webhooks/{token}", token)
                        .queryParam("foo", "bar")
                        .queryParam("id", "7")
                        .header("X-Trigrid-Event-Id", "evt-get-1"))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID getExecutionId = UUID.fromString(parse(getResult).path("data").path("executionId").asText());
        awaitStatus(getExecutionId, "SUCCESS");
        String metadata = jdbcTemplate.queryForObject(
                "SELECT trigger_metadata::text FROM trigrid.executions WHERE id = ?", String.class, getExecutionId);
        assertThat(metadata).contains("\"method\": \"GET\"").contains("\"bar\"");
        String outboundBody2 = new String(SENT.get(SENT.size() - 1).body(), StandardCharsets.UTF_8);
        assertThat(outboundBody2).contains("\"id\":\"7\"");

        // Invalid token -> 404, no execution.
        mockMvc.perform(post("/api/webhooks/{token}", "trg_invalid").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());

        // Delete-in-use guard, then deactivate + delete succeeds.
        mockMvc.perform(delete("/api/integrations/{id}", integrationId).header(AUTH, auth))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/workflows/{id}/deactivate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/integrations/{id}", integrationId).header(AUTH, auth))
                .andExpect(status().isNoContent());

        // Cross-owner isolation.
        UUID other = insertUser("other@example.com");
        mockMvc.perform(post("/api/integrations/{id}/test", integrationId).header(AUTH, bearer(other)))
                .andExpect(status().isNotFound());
    }

    @Test
    void outboundWebhookFailureClassifies503AsRetryableExecution() throws Exception {
        UUID owner = insertUser("owner2@example.com");
        String auth = bearer(owner);
        RESPONSE_STATUS = 503;
        Map<String, Object> definition = definition(
                List.of(
                        node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("hook_1", "ACTION_OUTBOUND_WEBHOOK", "Send Hook", Map.of(
                                "method", "POST", "url", "https://93.184.216.34/hook"))),
                List.of(edge("e1", "trig_1", "hook_1")));
        UUID workflowId = createWorkflow(auth, "Failing Hook", definition);
        MvcResult run = mockMvc.perform(post("/api/workflows/{id}/run", workflowId).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("payload", Map.of()))))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID executionId = UUID.fromString(parse(run).path("data").path("executionId").asText());
        // Retryable failure -> execution RETRYING (Phase 5 backoff), history records the 503 attempt.
        awaitAnyStatus(executionId, "RETRYING", "FAILED");
        Integer failedRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.integration_requests WHERE kind='OUTBOUND_WEBHOOK' AND execution_id = ? AND success=false AND status_code=503",
                Integer.class, executionId);
        assertThat(failedRows).isGreaterThanOrEqualTo(1);
    }

    // --- helpers ---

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
        } catch (RuntimeException ignored) {
        }
        throw new AssertionError("Execution " + id + " did not reach " + expected + " (last=" + s + ", error=" + detail + ")");
    }

    private void awaitAnyStatus(UUID id, String... expected) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        String s = null;
        while (System.currentTimeMillis() < deadline) {
            s = jdbcTemplate.queryForObject("SELECT status FROM trigrid.executions WHERE id = ?", String.class, id);
            for (String candidate : expected) {
                if (candidate.equals(s)) return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Execution " + id + " did not reach any of " + List.of(expected) + " (last=" + s + ")");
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

    private String bearer(UUID userId) {
        return "Bearer " + jwtService.issueAccessToken(userId, "USER");
    }

    private String json(Object v) throws Exception { return objectMapper.writeValueAsString(v); }

    private JsonNode parse(MvcResult r) throws Exception {
        return objectMapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
