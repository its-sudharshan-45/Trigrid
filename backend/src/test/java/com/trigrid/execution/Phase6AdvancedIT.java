package com.trigrid.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

/** Phase 6: conditional merge, parallel branches, loops, variables/transforms, sub-workflows. */
class Phase6AdvancedIT extends IntegrationTestBase {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JwtService jwtService;

    @BeforeEach
    void cleanDatabase() {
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
    void conditionBranchesMergeAtJoin_variablesAndTransformResolve() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID workflowId = createWorkflow(auth, "Merge Flow", mergeDefinition());

        UUID executionId = run(auth, workflowId, Map.of("plan", "pro"));
        awaitStatus(executionId, "SUCCESS");

        assertThat(stepStatus(executionId, "setvar_true")).isEqualTo("SUCCESS");
        assertThat(stepStatus(executionId, "setvar_false")).isEqualTo("SKIPPED");
        assertThat(stepStatus(executionId, "join_1")).isEqualTo("SUCCESS");
        // Transform: assignments copied + UPPERCASE op over the merged variable.
        assertThat(stepOutputText(executionId, "transform_1")).contains("\"upper\": \"PRO\"");
        // Log node consumed transform output.
        assertThat(stepInputText(executionId, "log_after")).contains("PRO");
    }

    @Test
    void parallelBranchesRunAndJoinSynchronizes() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID workflowId = createWorkflow(auth, "Parallel Flow", parallelDefinition(false));

        UUID executionId = run(auth, workflowId, Map.of());
        awaitStatus(executionId, "SUCCESS");

        assertThat(stepStatus(executionId, "log_a")).isEqualTo("SUCCESS");
        assertThat(stepStatus(executionId, "log_b")).isEqualTo("SUCCESS");
        assertThat(stepStatus(executionId, "join_1")).isEqualTo("SUCCESS");
        assertThat(stepStatus(executionId, "log_after")).isEqualTo("SUCCESS");
        String branchKeyA = jdbcTemplate.queryForObject(
                "SELECT branch_key FROM trigrid.execution_steps WHERE execution_id = ? AND node_id = 'log_a'",
                String.class, executionId);
        String branchKeyB = jdbcTemplate.queryForObject(
                "SELECT branch_key FROM trigrid.execution_steps WHERE execution_id = ? AND node_id = 'log_b'",
                String.class, executionId);
        assertThat(branchKeyA).isNotNull();
        assertThat(branchKeyB).isNotNull().isNotEqualTo(branchKeyA);
    }

    @Test
    void parallelCollect_completesOtherBranchBeforeFailing() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        // Branch B uses ACTION_DELAY, which has no handler (pre-existing gap) -> deterministic non-retryable failure.
        UUID workflowId = createWorkflow(auth, "Parallel Fail Flow", parallelDefinition(true));

        UUID executionId = run(auth, workflowId, Map.of());
        awaitStatus(executionId, "FAILED");

        assertThat(stepStatus(executionId, "log_a")).isEqualTo("SUCCESS");
        assertThat(stepStatus(executionId, "delay_b")).isEqualTo("FAILED");
    }

    @Test
    void loopIteratesArrayWithPerIterationSteps_andLimitFailsFast() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID workflowId = createWorkflow(auth, "Loop Flow", loopDefinition(10));

        UUID executionId = run(auth, workflowId, Map.of("items", List.of("a", "b", "c")));
        awaitStatus(executionId, "SUCCESS");

        Integer iterations = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.execution_steps WHERE execution_id = ? AND node_id = 'log_item'",
                Integer.class, executionId);
        assertThat(iterations).isEqualTo(3);
        List<String> invocationKeys = jdbcTemplate.queryForList(
                "SELECT invocation_key FROM trigrid.execution_steps WHERE execution_id = ? AND node_id = 'log_item' ORDER BY invocation_key",
                String.class, executionId);
        assertThat(invocationKeys).containsExactly("loop_1[0]/", "loop_1[1]/", "loop_1[2]/");
        assertThat(stepOutputText(executionId, "loop_1")).contains("\"count\": 3");
        // Third iteration logged the third item.
        assertThat(stepInputText(executionId, "log_item")).contains("c");

        UUID limitedId = run(auth, workflowId, Map.of("items", List.of(1, 2, 3, 4)));
        // second run uses maxIterations=10 definition; use the limited workflow instead
        awaitStatus(limitedId, "SUCCESS");
        UUID limitedWorkflow = createWorkflow(auth, "Loop Limited", loopDefinition(2));
        UUID limitedExec = run(auth, limitedWorkflow, Map.of("items", List.of(1, 2, 3, 4)));
        awaitStatus(limitedExec, "FAILED");
        String errorCode = jdbcTemplate.queryForObject(
                "SELECT error_code FROM trigrid.executions WHERE id = ?", String.class, limitedExec);
        assertThat(errorCode).isEqualTo("LOOP_LIMIT_EXCEEDED");
    }

    @Test
    void workflowLevelVariablesSeedContext() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        Map<String, Object> def = definition(
                List.of(node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("log_1", "ACTION_LOG", "Log", Map.of("message", "{{variables.prefix}} {{trigger.body.name}}"))),
                List.of(edge("e1", "trig_1", "log_1")));
        def.put("settings", Map.of("timeoutSeconds", 300, "variables", Map.of("prefix", "Hi")));
        UUID workflowId = createWorkflow(auth, "Vars Flow", def);

        UUID executionId = run(auth, workflowId, Map.of("name", "Bo"));
        awaitStatus(executionId, "SUCCESS");
        assertThat(stepInputText(executionId, "log_1")).contains("Hi Bo");
    }

    @Test
    void subWorkflowRunsChildAndReturnsOutputs_foreignChildRejectedAtActivation() throws Exception {
        UUID owner = insertUser("owner@example.com");
        UUID other = insertUser("other@example.com");
        String auth = bearer(owner);
        String otherAuth = bearer(other);

        UUID childId = createWorkflow(auth, "Child", childDefinition());
        activate(auth, childId);
        UUID foreignChildId = createWorkflow(otherAuth, "Foreign Child", childDefinition());
        activate(otherAuth, foreignChildId);

        UUID parentId = createWorkflow(auth, "Parent", parentDefinition(childId));
        UUID executionId = run(auth, parentId, Map.of("name", "Bo"));
        awaitStatus(executionId, "SUCCESS");

        assertThat(stepOutputText(executionId, "sub_1")).contains("\"logged\": true");
        UUID childExecId = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.executions WHERE parent_execution_id = ?", UUID.class, executionId);
        assertThat(childExecId).isNotNull();
        Integer depth = jdbcTemplate.queryForObject(
                "SELECT depth FROM trigrid.executions WHERE id = ?", Integer.class, childExecId);
        assertThat(depth).isEqualTo(1);

        // Foreign-owned sub-workflow reference must fail full validation (activation).
        UUID badParentId = createWorkflow(auth, "Bad Parent", parentDefinition(foreignChildId));
        mockMvc.perform(post("/api/workflows/{id}/activate", badParentId).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void invalidCondition_failsSafelyWithoutRetry() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        Map<String, Object> cond = new LinkedHashMap<>();
        cond.put("logic", "AND");
        cond.put("rules", List.of(Map.of("left", "{{trigger.body.x}}", "operator", "GREATER_THAN", "right", 3)));
        UUID workflowId = createWorkflow(auth, "Bad Cond", definition(
                List.of(node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("cond_1", "CONDITION", "Cond", cond),
                        node("log_1", "ACTION_LOG", "Log", Map.of("message", "hi"))),
                List.of(edge("e1", "trig_1", "cond_1"), edgeH("e2", "cond_1", "log_1", "true"))));

        UUID executionId = run(auth, workflowId, Map.of("x", "abc"));
        awaitStatus(executionId, "FAILED");
        String errorCode = jdbcTemplate.queryForObject(
                "SELECT error_code FROM trigrid.executions WHERE id = ?", String.class, executionId);
        assertThat(errorCode).isEqualTo("CONDITION_TYPE_ERROR");
    }

    // --- definitions ---

    private Map<String, Object> mergeDefinition() {
        Map<String, Object> cond = new LinkedHashMap<>();
        cond.put("logic", "AND");
        cond.put("rules", List.of(Map.of("left", "{{trigger.body.plan}}", "operator", "EQUALS", "right", "pro")));
        return definition(
                List.of(node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("cond_1", "CONDITION", "Plan?", cond),
                        node("setvar_true", "ACTION_SET_VARIABLE", "Set Pro", Map.of("assignments", Map.of("greeting", "PRO"))),
                        node("setvar_false", "ACTION_SET_VARIABLE", "Set Free", Map.of("assignments", Map.of("greeting", "FREE"))),
                        node("join_1", "CONTROL_JOIN", "Merge", Map.of()),
                        node("transform_1", "ACTION_TRANSFORM", "Transform", Map.of(
                                "assignments", Map.of("greetingCopy", "{{variables.greeting}}"),
                                "operations", List.of(Map.of("op", "UPPERCASE", "source", "{{variables.greeting}}", "target", "upper")))),
                        node("log_after", "ACTION_LOG", "Log", Map.of("message", "{{nodes.transform_1.output.upper}}"))),
                List.of(edge("e1", "trig_1", "cond_1"),
                        edgeH("e2", "cond_1", "setvar_true", "true"),
                        edgeH("e3", "cond_1", "setvar_false", "false"),
                        edge("e4", "setvar_true", "join_1"),
                        edge("e5", "setvar_false", "join_1"),
                        edge("e6", "join_1", "transform_1"),
                        edge("e7", "transform_1", "log_after")));
    }

    private Map<String, Object> parallelDefinition(boolean failBranchB) {
        List<Map<String, Object>> nodes = new java.util.ArrayList<>(List.of(
                node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                node("par_1", "CONTROL_PARALLEL", "Parallel", Map.of("failurePolicy", "COLLECT")),
                node("log_a", "ACTION_LOG", "Branch A", Map.of("message", "A")),
                node("join_1", "CONTROL_JOIN", "Join", Map.of()),
                node("log_after", "ACTION_LOG", "After", Map.of("message", "after"))));
        String branchBId;
        if (failBranchB) {
            nodes.add(node("delay_b", "ACTION_DELAY", "Branch B", Map.of("durationSeconds", 5)));
            branchBId = "delay_b";
        } else {
            nodes.add(node("log_b", "ACTION_LOG", "Branch B", Map.of("message", "B")));
            branchBId = "log_b";
        }
        return definition(nodes, List.of(
                edge("e1", "trig_1", "par_1"),
                edge("e2", "par_1", "log_a"),
                edge("e3", "par_1", branchBId),
                edge("e4", "log_a", "join_1"),
                edge("e5", branchBId, "join_1"),
                edge("e6", "join_1", "log_after")));
    }

    private Map<String, Object> loopDefinition(int maxIterations) {
        return definition(
                List.of(node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("loop_1", "CONTROL_LOOP", "Loop", Map.of(
                                "source", "{{trigger.body.items}}", "maxIterations", maxIterations)),
                        node("log_item", "ACTION_LOG", "Item", Map.of("message", "item={{loop.item}}")),
                        node("log_done", "ACTION_LOG", "Done", Map.of("message", "count={{nodes.loop_1.output.count}}"))),
                List.of(edge("e1", "trig_1", "loop_1"),
                        edgeH("e2", "loop_1", "log_item", "body"),
                        edgeH("e3", "loop_1", "log_done", "done")));
    }

    private Map<String, Object> childDefinition() {
        return definition(
                List.of(node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("log_child", "ACTION_LOG", "Child Log", Map.of("message", "child {{trigger.body.name}}"))),
                List.of(edge("e1", "trig_1", "log_child")));
    }

    private Map<String, Object> parentDefinition(UUID childId) {
        return definition(
                List.of(node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("sub_1", "ACTION_SUB_WORKFLOW", "Call Child", Map.of(
                                "workflowId", childId.toString(),
                                "input", Map.of("name", "{{trigger.body.name}}"))),
                        node("log_after", "ACTION_LOG", "After", Map.of(
                                "message", "logged={{nodes.sub_1.output.outputs.log_child.logged}}"))),
                List.of(edge("e1", "trig_1", "sub_1"), edge("e2", "sub_1", "log_after")));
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
        throw new AssertionError("Execution " + id + " did not reach " + expected + " (last=" + s + ")");
    }

    private String stepStatus(UUID executionId, String nodeId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM trigrid.execution_steps WHERE execution_id = ? AND node_id = ? ORDER BY invocation_key DESC LIMIT 1",
                String.class, executionId, nodeId);
    }

    private String stepOutputText(UUID executionId, String nodeId) {
        return jdbcTemplate.queryForObject(
                "SELECT output::text FROM trigrid.execution_steps WHERE execution_id = ? AND node_id = ? ORDER BY invocation_key DESC LIMIT 1",
                String.class, executionId, nodeId);
    }

    private String stepInputText(UUID executionId, String nodeId) {
        return jdbcTemplate.queryForObject(
                "SELECT input::text FROM trigrid.execution_steps WHERE execution_id = ? AND node_id = ? ORDER BY invocation_key DESC LIMIT 1",
                String.class, executionId, nodeId);
    }

    private UUID run(String auth, UUID workflowId, Map<String, Object> payload) throws Exception {
        Map<String, Object> body = Map.of("payload", payload);
        MvcResult r = mockMvc.perform(post("/api/workflows/{id}/run", workflowId).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON).content(json(body)))
                .andExpect(status().isAccepted()).andReturn();
        return UUID.fromString(parse(r).path("data").path("executionId").asText());
    }

    private void activate(String auth, UUID workflowId) throws Exception {
        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
    }

    private UUID createWorkflow(String auth, String name, Map<String, Object> definition) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("definition", definition);
        MvcResult r = mockMvc.perform(post("/api/workflows").header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON).content(json(body)))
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

    private Map<String, Object> edgeH(String id, String s, String t, String handle) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("id", id);
        e.put("source", s);
        e.put("target", t);
        e.put("sourceHandle", handle);
        return e;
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
