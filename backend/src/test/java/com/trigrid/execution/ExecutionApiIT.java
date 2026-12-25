package com.trigrid.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.IntegrationTestBase;
import com.trigrid.auth.JwtService;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end tests for manual runs, webhook ingestion, sequential engine
 * traversal (conditions/skips), execution queries, logs, and ownership.
 * Execution is asynchronous (in-process queue), so tests poll the database
 * for a terminal status.
 */
class ExecutionApiIT extends IntegrationTestBase {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;
    private static final String WEBHOOK_PREFIX = "http://localhost:8080/api/webhooks/";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtService jwtService;

    @BeforeEach
    void cleanDatabase() {
        // Retry on deadlock: Phase 5 workers (lease claim/attempt txs) can briefly
        // hold row locks on execution tables while TRUNCATE takes AccessExclusive locks.
        for (int attempt = 1; attempt <= 10; attempt++) {
            try {
                jdbcTemplate.execute(
                        "TRUNCATE TABLE trigrid.execution_logs, trigrid.execution_steps, trigrid.executions, "
                                + "trigrid.workflow_triggers, trigrid.workflow_versions, trigrid.workflows, "
                                + "trigrid.users CASCADE");
                return;
            } catch (org.springframework.dao.PessimisticLockingFailureException ex) {
                if (attempt == 10) throw ex;
                try { Thread.sleep(100L * attempt); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw ex; }
            }
        }
    }

    @Test
    void manualRun_success_completesLogActionWithResolvedExpression() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        UUID workflowId = createWorkflow(auth, "Manual Log", manualLogDefinition());

        MvcResult run = mockMvc.perform(post("/api/workflows/{id}/run", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("payload", Map.of("email", "ravi@example.com")))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn();
        UUID executionId = UUID.fromString(parse(run).path("data").path("executionId").asText());

        awaitStatus(executionId, "SUCCESS");

        mockMvc.perform(get("/api/executions/{id}", executionId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.triggerType").value("MANUAL"))
                .andExpect(jsonPath("$.data.triggerPayload.email").value("ravi@example.com"))
                .andExpect(jsonPath("$.data.steps[0].nodeId").value("log_1"))
                .andExpect(jsonPath("$.data.steps[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.steps[0].input.message")
                        .value("Hello ravi@example.com"));

        mockMvc.perform(get("/api/executions/{id}/logs", executionId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.stepNodeId=='log_1')]").exists());

        mockMvc.perform(get("/api/executions").header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(executionId.toString()));

        mockMvc.perform(get("/api/workflows/{id}/executions", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1));
    }

    @Test
    void manualRun_invalidDefinition_returns422AndCreatesNoExecution() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        Map<String, Object> definition = manualLogDefinition();
        // Remove required log message: light save allows the draft, full run validation rejects it.
        Map<String, Object> logNode =
                ((List<Map<String, Object>>) definition.get("nodes")).get(1);
        Map<String, Object> logData =
                new LinkedHashMap<>((Map<String, Object>) logNode.get("data"));
        logData.put("config", Map.of("level", "INFO"));
        logNode.put("data", logData);
        UUID workflowId = createWorkflow(auth, "Broken Log", definition);

        mockMvc.perform(post("/api/workflows/{id}/run", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_INVALID"));

        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.executions", Integer.class);
        assertThat(count).isZero();
    }

    @Test
    void manualRun_unknownOrForeignWorkflow_returns404() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        UUID otherId = insertUser("other@example.com");
        String otherAuth = bearer(otherId);
        UUID workflowId = createWorkflow(auth, "Mine", manualLogDefinition());

        mockMvc.perform(post("/api/workflows/{id}/run", UUID.randomUUID())
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_NOT_FOUND"));

        mockMvc.perform(post("/api/workflows/{id}/run", workflowId)
                        .header(AUTH, otherAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_NOT_FOUND"));
    }

    @Test
    void webhook_successThenDuplicateEventId_returnsExistingExecution() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        JsonNode created = createWorkflowWithResponse(auth, "Hook Flow", webhookLogDefinition());
        UUID workflowId = UUID.fromString(created.path("id").asText());
        String token = created.path("webhook").path("url").asText().substring(WEBHOOK_PREFIX.length());

        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk());

        MvcResult first = mockMvc.perform(post("/api/webhooks/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Trigrid-Event-Id", "signup-1042")
                        .content(json(Map.of("email", "ravi@example.com"))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.duplicate").value(false))
                .andReturn();
        UUID executionId = UUID.fromString(parse(first).path("data").path("executionId").asText());
        awaitStatus(executionId, "SUCCESS");

        MvcResult duplicate = mockMvc.perform(post("/api/webhooks/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Trigrid-Event-Id", "signup-1042")
                        .content(json(Map.of("email", "ravi@example.com"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.duplicate").value(true))
                .andReturn();
        assertThat(parse(duplicate).path("data").path("executionId").asText())
                .isEqualTo(executionId.toString());

        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.executions WHERE workflow_id = ?",
                Integer.class, workflowId);
        assertThat(count).isEqualTo(1);

        // Without an event id there is no deduplication.
        mockMvc.perform(post("/api/webhooks/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "ravi@example.com"))))
                .andExpect(status().isAccepted());
    }

    @Test
    void webhook_inactiveReturns409_unknownToken404_nonJson415_oversized413_malformed400()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        JsonNode created = createWorkflowWithResponse(auth, "Hook Draft", webhookLogDefinition());
        String token = created.path("webhook").path("url").asText().substring(WEBHOOK_PREFIX.length());

        // Not activated yet: known token on inactive workflow.
        mockMvc.perform(post("/api/webhooks/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_NOT_ACTIVE"));

        mockMvc.perform(post("/api/webhooks/{token}", "trg_unknowntoken0123456789abcdefghijklmnop")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WEBHOOK_NOT_FOUND"));

        mockMvc.perform(post("/api/webhooks/{token}", token)
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("hello"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"));

        String oversized = "\"" + "x".repeat(300 * 1024) + "\"";
        mockMvc.perform(post("/api/webhooks/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oversized))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error.code").value("PAYLOAD_TOO_LARGE"));

        mockMvc.perform(post("/api/webhooks/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("MALFORMED_JSON"));
    }

    @Test
    void conditionBranch_skipsUnchosenSubtree() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        UUID workflowId = createWorkflow(auth, "Branching", conditionDefinition());

        MvcResult run = mockMvc.perform(post("/api/workflows/{id}/run", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("payload", Map.of("vip", false)))))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID executionId = UUID.fromString(parse(run).path("data").path("executionId").asText());
        awaitStatus(executionId, "SUCCESS");

        MvcResult detail = mockMvc.perform(get("/api/executions/{id}", executionId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, String> byNode = new LinkedHashMap<>();
        parse(detail).path("data").path("steps").forEach(step ->
                byNode.put(step.path("nodeId").asText(), step.path("status").asText()));
        assertThat(byNode)
                .containsEntry("cond_1", "SUCCESS")
                .containsEntry("log_true", "SKIPPED")
                .containsEntry("log_false", "SUCCESS");
    }

    @Test
    void unsupportedAction_failsExecutionWithActionNotSupported() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        UUID workflowId = createWorkflow(auth, "Delay Flow", delayDefinition());

        MvcResult run = mockMvc.perform(post("/api/workflows/{id}/run", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID executionId = UUID.fromString(parse(run).path("data").path("executionId").asText());
        awaitStatus(executionId, "FAILED");

        mockMvc.perform(get("/api/executions/{id}", executionId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.errorCode").value("ACTION_NOT_SUPPORTED"))
                .andExpect(jsonPath("$.data.failedNodeId").value("delay_1"));
    }

    @Test
    void executionQueries_enforceOwnership() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        UUID otherId = insertUser("other@example.com");
        String otherAuth = bearer(otherId);
        UUID workflowId = createWorkflow(auth, "Owned", manualLogDefinition());

        MvcResult run = mockMvc.perform(post("/api/workflows/{id}/run", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID executionId = UUID.fromString(parse(run).path("data").path("executionId").asText());
        awaitStatus(executionId, "SUCCESS");

        mockMvc.perform(get("/api/executions/{id}", executionId).header(AUTH, otherAuth))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("EXECUTION_NOT_FOUND"));
        mockMvc.perform(get("/api/executions/{id}/logs", executionId).header(AUTH, otherAuth))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/executions").header(AUTH, otherAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(0));
        mockMvc.perform(get("/api/executions"))
                .andExpect(status().isUnauthorized());
    }

    // --- helpers ---

    private void awaitStatus(UUID executionId, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        String status = null;
        while (System.currentTimeMillis() < deadline) {
            status = jdbcTemplate.queryForObject(
                    "SELECT status FROM trigrid.executions WHERE id = ?",
                    String.class, executionId);
            if (expected.equals(status)) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Execution " + executionId + " did not reach " + expected
                + " (last status=" + status + ")");
    }

    private UUID createWorkflow(String auth, String name, Map<String, Object> definition)
            throws Exception {
        return UUID.fromString(createWorkflowWithResponse(auth, name, definition).path("id").asText());
    }

    private JsonNode createWorkflowWithResponse(String auth, String name, Map<String, Object> definition)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("definition", definition);
        MvcResult result = mockMvc.perform(post("/api/workflows")
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(body)))
                .andExpect(status().isCreated())
                .andReturn();
        return parse(result).path("data");
    }

    private Map<String, Object> node(String id, String type, String label, Map<String, Object> config) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", id);
        node.put("type", type);
        node.put("position", Map.of("x", 10, "y", 10));
        node.put("data", Map.of("label", label, "config", config));
        return node;
    }

    private Map<String, Object> edge(String id, String source, String target) {
        Map<String, Object> edge = new LinkedHashMap<>();
        edge.put("id", id);
        edge.put("source", source);
        edge.put("target", target);
        return edge;
    }

    private Map<String, Object> edge(String id, String source, String target, String handle) {
        Map<String, Object> edge = edge(id, source, target);
        edge.put("sourceHandle", handle);
        return edge;
    }

    private Map<String, Object> definition(List<Map<String, Object>> nodes, List<Map<String, Object>> edges) {
        Map<String, Object> definition = new LinkedHashMap<>();
        definition.put("schemaVersion", 1);
        definition.put("settings", Map.of("timeoutSeconds", 300));
        definition.put("nodes", nodes);
        definition.put("edges", edges);
        return definition;
    }

    private Map<String, Object> manualLogDefinition() {
        return definition(
                List.of(
                        node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("log_1", "ACTION_LOG", "Log",
                                Map.of("message", "Hello {{trigger.body.email}}", "level", "INFO"))),
                List.of(edge("e1", "trig_1", "log_1")));
    }

    private Map<String, Object> webhookLogDefinition() {
        return definition(
                List.of(
                        node("trig_1", "TRIGGER_WEBHOOK", "Webhook", Map.of()),
                        node("log_1", "ACTION_LOG", "Log",
                                Map.of("message", "Hook {{trigger.body.email}}", "level", "INFO"))),
                List.of(edge("e1", "trig_1", "log_1")));
    }

    private Map<String, Object> conditionDefinition() {
        Map<String, Object> conditionConfig = Map.of(
                "logic", "AND",
                "rules", List.of(Map.of(
                        "left", "{{trigger.body.vip}}",
                        "operator", "EQUALS",
                        "right", true)));
        return definition(
                List.of(
                        node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("cond_1", "CONDITION", "VIP?", conditionConfig),
                        node("log_true", "ACTION_LOG", "True branch",
                                Map.of("message", "vip", "level", "INFO")),
                        node("log_false", "ACTION_LOG", "False branch",
                                Map.of("message", "not vip", "level", "INFO"))),
                List.of(
                        edge("e1", "trig_1", "cond_1"),
                        edge("e2", "cond_1", "log_true", "true"),
                        edge("e3", "cond_1", "log_false", "false")));
    }

    private Map<String, Object> delayDefinition() {
        return definition(
                List.of(
                        node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("delay_1", "ACTION_DELAY", "Delay",
                                Map.of("durationSeconds", 5))),
                List.of(edge("e1", "trig_1", "delay_1")));
    }

    private UUID insertUser(String email) {
        UUID userId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                userId, email, "test-only-hash", "Test User");
        return userId;
    }

    private String bearer(UUID userId) {
        return "Bearer " + jwtService.issueAccessToken(userId, "USER");
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private JsonNode parse(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
