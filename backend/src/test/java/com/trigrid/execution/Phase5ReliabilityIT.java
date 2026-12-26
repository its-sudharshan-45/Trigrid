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

/** Phase 5 reliability: attempts history, failed list, stats, cancel, manual retry, ownership. */
class Phase5ReliabilityIT extends IntegrationTestBase {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JwtService jwtService;
    @Autowired private ExecutionTaskPoller taskPoller;
    @Autowired private ExecutionRecoveryService recoveryService;
    @Autowired private ExecutionLifecycleService lifecycleService;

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
    void success_recordsAttemptHistory_andStats_andRetryCreatesNewExecution() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID workflowId = createWorkflow(auth, "Reliable Log", logDefinition());

        MvcResult run = mockMvc.perform(post("/api/workflows/{id}/run", workflowId)
                        .header(AUTH, auth).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isAccepted()).andReturn();
        UUID executionId = UUID.fromString(parse(run).path("data").path("executionId").asText());
        awaitStatus(executionId, "SUCCESS");

        // (Durable-task claiming is exercised explicitly in pollerClaimsPersistedTask below:
        // on success the pending wakeup task is cancelled by the lifecycle, by design.)

        mockMvc.perform(get("/api/executions/{id}/attempts", executionId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].attemptNo").value(1))
                .andExpect(jsonPath("$.data[0].status").value("SUCCESS"));
        mockMvc.perform(get("/api/executions/{id}/retries", executionId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.nodeId=='log_1')].status").value("SUCCESS"));
        mockMvc.perform(get("/api/executions/reliability").header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalExecutions").value(1))
                .andExpect(jsonPath("$.data.succeeded").value(1));

        // Manual retry: new execution, original preserved.
        MvcResult retry = mockMvc.perform(post("/api/executions/{id}/retry", executionId).header(AUTH, auth))
                .andExpect(status().isAccepted()).andReturn();
        UUID retryId = UUID.fromString(parse(retry).path("data").path("executionId").asText());
        assertThat(retryId).isNotEqualTo(executionId);
        awaitStatus(retryId, "SUCCESS");
        UUID retryOf = jdbcTemplate.queryForObject(
                "SELECT retry_of_execution_id FROM trigrid.executions WHERE id = ?", UUID.class, retryId);
        assertThat(retryOf).isEqualTo(executionId);
        String originalStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM trigrid.executions WHERE id = ?", String.class, executionId);
        assertThat(originalStatus).isEqualTo("SUCCESS");
    }

    @Test
    void unsupportedAction_deadLetteredIntoFailedList() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID workflowId = createWorkflow(auth, "Delay Flow", delayDefinition());
        MvcResult run = mockMvc.perform(post("/api/workflows/{id}/run", workflowId)
                        .header(AUTH, auth).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isAccepted()).andReturn();
        UUID executionId = UUID.fromString(parse(run).path("data").path("executionId").asText());
        awaitStatus(executionId, "FAILED");

        mockMvc.perform(get("/api/executions/failed").header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(executionId.toString()))
                .andExpect(jsonPath("$.data[0].failureKind").value("NON_RETRYABLE"));
        mockMvc.perform(get("/api/executions/{id}/attempts", executionId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("FAILED"));
    }

    @Test
    void cancelPending_andOwnershipEnforced() throws Exception {
        UUID owner = insertUser("owner@example.com");
        UUID other = insertUser("other@example.com");
        String auth = bearer(owner);
        String otherAuth = bearer(other);
        UUID workflowId = createWorkflow(auth, "Cancellable", logDefinition());
        UUID versionId = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.workflow_versions WHERE workflow_id = ? ORDER BY version_number DESC LIMIT 1",
                UUID.class, workflowId);
        UUID pendingId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.executions (id, workflow_id, workflow_version_id, trigger_type, status) "
                        + "VALUES (?, ?, ?, 'MANUAL', 'PENDING')",
                pendingId, workflowId, versionId);

        mockMvc.perform(post("/api/executions/{id}/cancel", pendingId).header(AUTH, otherAuth))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/executions/{id}/cancel", pendingId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        String dbStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM trigrid.executions WHERE id = ?", String.class, pendingId);
        assertThat(dbStatus).isEqualTo("CANCELLED");

        // Retry of a non-terminal execution is rejected.
        UUID runningId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.executions (id, workflow_id, workflow_version_id, trigger_type, status) "
                        + "VALUES (?, ?, ?, 'MANUAL', 'RUNNING')",
                runningId, workflowId, versionId);
        mockMvc.perform(post("/api/executions/{id}/retry", runningId).header(AUTH, auth))
                .andExpect(status().isConflict());
    }

    @Test
    void pollerClaimsPersistedTask_andCompletesExecution() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID workflowId = createWorkflow(auth, "Polled", logDefinition());
        UUID versionId = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.workflow_versions WHERE workflow_id = ? ORDER BY version_number DESC LIMIT 1",
                UUID.class, workflowId);
        UUID execId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.executions (id, workflow_id, workflow_version_id, trigger_type, status, trigger_payload) "
                        + "VALUES (?, ?, ?, 'MANUAL', 'PENDING', '{}'::jsonb)",
                execId, workflowId, versionId);
        UUID taskId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.execution_tasks (id, execution_id, task_type, status, scheduled_for, attempt_no) "
                        + "VALUES (?, ?, 'EXECUTE', 'PENDING', now(), 1)",
                taskId, execId);

        taskPoller.poll();
        awaitStatus(execId, "SUCCESS");
        String taskStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM trigrid.execution_tasks WHERE id = ?", String.class, taskId);
        assertThat(taskStatus).isEqualTo("DONE");
    }

    @Test
    void recovery_expiredLeaseSafeStep_reschedules_andUnsafeStep_deadLetters() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID workflowId = createWorkflow(auth, "Recoverable", logDefinition());
        UUID versionId = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.workflow_versions WHERE workflow_id = ? ORDER BY version_number DESC LIMIT 1",
                UUID.class, workflowId);

        // Safe-to-replay running LOG step + expired lease -> RETRYING with recovery_count=1
        UUID safeId = insertRunningWithStep(workflowId, versionId, "ACTION_LOG");
        boolean recovered = recoveryService.recoverOne(safeId, java.time.Instant.now());
        assertThat(recovered).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM trigrid.executions WHERE id = ?", String.class, safeId))
                .isEqualTo("RETRYING");
        assertThat(jdbcTemplate.queryForObject("SELECT recovery_count FROM trigrid.executions WHERE id = ?", Integer.class, safeId))
                .isEqualTo(1);

        // Unsafe EMAIL step -> terminal FAILED (UNCERTAIN_OUTCOME), outcome flagged
        UUID unsafeId = insertRunningWithStep(workflowId, versionId, "ACTION_SEND_EMAIL");
        boolean recoveredUnsafe = recoveryService.recoverOne(unsafeId, java.time.Instant.now());
        assertThat(recoveredUnsafe).isFalse();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM trigrid.executions WHERE id = ?", String.class, unsafeId))
                .isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject("SELECT error_code FROM trigrid.executions WHERE id = ?", String.class, unsafeId))
                .isEqualTo("UNCERTAIN_OUTCOME");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT outcome_uncertain FROM trigrid.execution_steps WHERE execution_id = ?", Boolean.class, unsafeId))
                .isTrue();
    }

    @Test
    void claim_secondClaimWhileLeasedReturnsEmpty_expiredLeaseReclaims() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID workflowId = createWorkflow(auth, "Claimable", logDefinition());
        UUID versionId = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.workflow_versions WHERE workflow_id = ? ORDER BY version_number DESC LIMIT 1",
                UUID.class, workflowId);
        UUID execId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.executions (id, workflow_id, workflow_version_id, trigger_type, status) "
                        + "VALUES (?, ?, ?, 'MANUAL', 'PENDING')",
                execId, workflowId, versionId);

        var first = lifecycleService.claimForRun(execId);
        assertThat(first).isPresent();
        assertThat(first.get().getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(first.get().getLockedBy()).isNotBlank();

        // Duplicate wakeup in the same JVM (direct enqueue + poller) must not re-claim.
        assertThat(lifecycleService.claimForRun(execId)).isEmpty();

        // Expired lease can be reclaimed.
        jdbcTemplate.update("UPDATE trigrid.executions SET lease_expires_at = now() - interval '1 second' WHERE id = ?", execId);
        var reclaimed = lifecycleService.claimForRun(execId);
        assertThat(reclaimed).isPresent();
        assertThat(reclaimed.get().getLockedBy()).isNotEqualTo(first.get().getLockedBy());
    }

    private UUID insertRunningWithStep(UUID workflowId, UUID versionId, String nodeType) {
        UUID execId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.executions (id, workflow_id, workflow_version_id, trigger_type, status, "
                        + "locked_by, lease_expires_at, started_at) VALUES (?, ?, ?, 'MANUAL', 'RUNNING', 'dead-worker', now() - interval '10 seconds', now() - interval '60 seconds')",
                execId, workflowId, versionId);
        jdbcTemplate.update(
                "INSERT INTO trigrid.execution_steps (execution_id, node_id, node_type, node_name, sequence_no, status, attempt, max_attempts, started_at) "
                        + "VALUES (?, 'node_1', ?, 'Node', 1, 'RUNNING', 1, 4, now() - interval '60 seconds')",
                execId, nodeType);
        return execId;
    }

    // --- helpers (mirrors ExecutionApiIT) ---

    private void awaitStatus(UUID id, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String s = null;
        while (System.currentTimeMillis() < deadline) {
            s = jdbcTemplate.queryForObject("SELECT status FROM trigrid.executions WHERE id = ?", String.class, id);
            if (expected.equals(s)) return;
            Thread.sleep(100);
        }
        throw new AssertionError("Execution " + id + " did not reach " + expected + " (last=" + s + ")");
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

    private Map<String, Object> definition(List<Map<String, Object>> nodes, List<Map<String, Object>> edges) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("settings", Map.of("timeoutSeconds", 300));
        d.put("nodes", nodes);
        d.put("edges", edges);
        return d;
    }

    private Map<String, Object> logDefinition() {
        return definition(
                List.of(node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("log_1", "ACTION_LOG", "Log", Map.of("message", "hi", "level", "INFO"))),
                List.of(edge("e1", "trig_1", "log_1")));
    }

    private Map<String, Object> delayDefinition() {
        return definition(
                List.of(node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("delay_1", "ACTION_DELAY", "Delay", Map.of("durationSeconds", 5))),
                List.of(edge("e1", "trig_1", "delay_1")));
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
