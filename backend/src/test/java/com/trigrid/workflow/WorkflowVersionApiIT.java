package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.IntegrationTestBase;
import com.trigrid.auth.JwtService;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
 * End-to-end HTTP, persistence, immutability, ownership, and trigger-sync tests
 * for workflow version history, detail retrieval, and restore.
 */
class WorkflowVersionApiIT extends IntegrationTestBase {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;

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
        jdbcTemplate.execute(
                "TRUNCATE TABLE trigrid.workflow_triggers, trigrid.workflow_versions, "
                        + "trigrid.workflows, trigrid.users CASCADE");
    }

    @Test
    void versionHistory_getAndRestore_preserveImmutableRowsAndActiveTrigger() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);

        JsonNode created = createWorkflow(
                auth,
                "Versioned Flow",
                definition("TRIGGER_MANUAL", "manual_1", Map.of(), "v1"));
        UUID workflowId = UUID.fromString(created.path("id").asText());
        assertThat(created.path("latestVersion").asInt()).isEqualTo(1);

        MvcResult v2Update = updateWorkflow(
                auth,
                workflowId,
                updateBody(
                        "Versioned Flow",
                        "v2 description",
                        "Add webhook",
                        1,
                        definition(
                                "TRIGGER_WEBHOOK",
                                "hook_2",
                                Map.of("requireSignature", true),
                                "v2")));
        assertThat(v2Update.getResponse().getStatus()).isEqualTo(200);
        Map<String, Object> v2Trigger = triggerRow(workflowId);
        assertThat(v2Trigger.get("type")).isEqualTo("WEBHOOK");
        assertThat(v2Trigger.get("enabled")).isEqualTo(false);
        String webhookHash = (String) v2Trigger.get("webhook_token_hash");
        assertThat(webhookHash).matches("[0-9a-f]{64}");

        // Activate version 2 so the active version differs from the latest after v3 is saved.
        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(2));
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(true);
        assertThat(triggerRow(workflowId).get("webhook_token_hash")).isEqualTo(webhookHash);

        MvcResult v3Update = updateWorkflow(
                auth,
                workflowId,
                updateBody(
                        "Versioned Flow",
                        "v3 description",
                        "Try schedule",
                        2,
                        definition(
                                "TRIGGER_SCHEDULE",
                                "cron_3",
                                Map.of("cron", "0 0 9 * * *", "timezone", "Asia/Kolkata"),
                                "v3")));
        assertThat(v3Update.getResponse().getStatus()).isEqualTo(200);
        JsonNode v3Data = parse(v3Update).path("data");
        assertThat(v3Data.path("latestVersion").asInt()).isEqualTo(3);
        assertThat(v3Data.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(triggerRow(workflowId).get("node_id")).isEqualTo("hook_2");
        assertThat(triggerRow(workflowId).get("type")).isEqualTo("WEBHOOK");
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(true);
        assertThat(triggerRow(workflowId).get("webhook_token_hash")).isEqualTo(webhookHash);

        Map<String, Object> v1RowBefore = versionRow(workflowId, 1);
        Map<String, Object> v2RowBefore = versionRow(workflowId, 2);
        Map<String, Object> v3RowBefore = versionRow(workflowId, 3);
        UUID v2Id = (UUID) v2RowBefore.get("id");

        MvcResult listResult = mockMvc.perform(
                        get("/api/workflows/{id}/versions", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].number").value(3))
                .andExpect(jsonPath("$.data[0].changeNote").value("Try schedule"))
                .andExpect(jsonPath("$.data[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data[0].isActive").value(false))
                .andExpect(jsonPath("$.data[1].number").value(2))
                .andExpect(jsonPath("$.data[1].changeNote").value("Add webhook"))
                .andExpect(jsonPath("$.data[1].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data[1].isActive").value(true))
                .andExpect(jsonPath("$.data[2].number").value(1))
                .andExpect(jsonPath("$.data[2].changeNote").doesNotExist())
                .andExpect(jsonPath("$.data[2].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data[2].isActive").value(false))
                .andReturn();
        JsonNode listed = parse(listResult).path("data");
        assertThat(listed.get(0).has("active")).isFalse();
        assertThat(listed.get(0).has("id")).isFalse();

        mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, 1).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.number").value(1))
                .andExpect(jsonPath("$.data.changeNote").doesNotExist())
                .andExpect(jsonPath("$.data.schemaVersion").value(1))
                .andExpect(jsonPath("$.data.isActive").value(false))
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data.definition.schemaVersion").value(1))
                .andExpect(jsonPath("$.data.definition.nodes[0].id").value("manual_1"))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_MANUAL"))
                .andExpect(jsonPath("$.data.definition.nodes[1].data.config.message").value("v1"))
                .andExpect(jsonPath("$.data.definition.edges[0].source").value("manual_1"))
                .andExpect(jsonPath("$.data.definition.edges[0].target").value("log_1"));

        mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, 2).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.number").value(2))
                .andExpect(jsonPath("$.data.changeNote").value("Add webhook"))
                .andExpect(jsonPath("$.data.isActive").value(true))
                .andExpect(jsonPath("$.data.definition.nodes[0].id").value("hook_2"))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_WEBHOOK"));

        mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, 3).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.number").value(3))
                .andExpect(jsonPath("$.data.isActive").value(false))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_SCHEDULE"));

        Map<String, Object> restoreBody = new LinkedHashMap<>();
        restoreBody.put("changeNote", "Back to manual");
        mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 1)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(restoreBody)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.data.number").value(4))
                .andExpect(jsonPath("$.data.changeNote").value("Back to manual"))
                .andExpect(jsonPath("$.data.schemaVersion").value(1))
                .andExpect(jsonPath("$.data.isActive").value(false))
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data.definition.nodes[0].id").value("manual_1"))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_MANUAL"))
                .andExpect(jsonPath("$.data.definition.nodes[1].data.config.message").value("v1"));

        Map<String, Object> workflowAfterRestore = workflowRow(workflowId);
        assertThat(workflowAfterRestore.get("latest_version")).isEqualTo(4);
        assertThat(workflowAfterRestore.get("status")).isEqualTo("ACTIVE");
        assertThat(workflowAfterRestore.get("active_version_id")).isEqualTo(v2Id);
        assertThat(versionRow(workflowId, 1)).isEqualTo(v1RowBefore);
        assertThat(versionRow(workflowId, 2)).isEqualTo(v2RowBefore);
        assertThat(versionRow(workflowId, 3)).isEqualTo(v3RowBefore);
        Map<String, Object> restoredRow = versionRow(workflowId, 4);
        assertThat(restoredRow.get("version_number")).isEqualTo(4);
        assertThat(restoredRow.get("schema_version")).isEqualTo(1);
        assertThat(restoredRow.get("change_note")).isEqualTo("Back to manual");
        assertThat(restoredRow.get("created_by")).isEqualTo(ownerId);
        assertThat(restoredRow.get("created_at")).isNotNull();
        assertThat(objectMapper.readTree((String) restoredRow.get("definition")))
                .isEqualTo(objectMapper.readTree((String) v1RowBefore.get("definition")));
        assertThat(versionCount(workflowId)).isEqualTo(4);
        assertThat(triggerRow(workflowId).get("node_id")).isEqualTo("hook_2");
        assertThat(triggerRow(workflowId).get("type")).isEqualTo("WEBHOOK");
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(true);
        assertThat(triggerRow(workflowId).get("webhook_token_hash")).isEqualTo(webhookHash);
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        mockMvc.perform(get("/api/workflows/{id}/versions", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(4))
                .andExpect(jsonPath("$.data[0].number").value(4))
                .andExpect(jsonPath("$.data[0].changeNote").value("Back to manual"))
                .andExpect(jsonPath("$.data[0].isActive").value(false))
                .andExpect(jsonPath("$.data[1].number").value(3))
                .andExpect(jsonPath("$.data[1].isActive").value(false))
                .andExpect(jsonPath("$.data[2].number").value(2))
                .andExpect(jsonPath("$.data[2].isActive").value(true))
                .andExpect(jsonPath("$.data[3].number").value(1))
                .andExpect(jsonPath("$.data[3].isActive").value(false));

        // Deactivation retains active_version_id but no version is active while inactive.
        mockMvc.perform(post("/api/workflows/{id}/deactivate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(2));
        mockMvc.perform(get("/api/workflows/{id}/versions", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].isActive").value(false))
                .andExpect(jsonPath("$.data[1].isActive").value(false))
                .andExpect(jsonPath("$.data[2].isActive").value(false))
                .andExpect(jsonPath("$.data[3].isActive").value(false));
        mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, 2).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isActive").value(false));

        // Restoring while inactive syncs the trigger row to the restored definition.
        mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 3)
                        .header(AUTH, auth))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.number").value(5))
                .andExpect(jsonPath("$.data.changeNote").doesNotExist())
                .andExpect(jsonPath("$.data.isActive").value(false))
                .andExpect(jsonPath("$.data.definition.nodes[0].id").value("cron_3"))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_SCHEDULE"));
        Map<String, Object> afterInactiveRestore = workflowRow(workflowId);
        assertThat(afterInactiveRestore.get("latest_version")).isEqualTo(5);
        assertThat(afterInactiveRestore.get("status")).isEqualTo("INACTIVE");
        assertThat(afterInactiveRestore.get("active_version_id")).isEqualTo(v2Id);
        Map<String, Object> scheduleTrigger = triggerRow(workflowId);
        assertThat(scheduleTrigger.get("node_id")).isEqualTo("cron_3");
        assertThat(scheduleTrigger.get("type")).isEqualTo("SCHEDULE");
        assertThat(scheduleTrigger.get("enabled")).isEqualTo(false);
        assertThat(scheduleTrigger.get("cron_expression")).isEqualTo("0 0 9 * * *");
        assertThat(scheduleTrigger.get("timezone")).isEqualTo("Asia/Kolkata");
        assertThat(scheduleTrigger.get("next_fire_at")).isNull();
        assertThat(scheduleTrigger.get("webhook_token_hash")).isNull();
        assertThat(scheduleTrigger.get("event_name")).isNull();
        assertThat(triggerCount(workflowId)).isEqualTo(1);
        Map<String, Object> v5Row = versionRow(workflowId, 5);
        assertThat(v5Row.get("change_note")).isNull();
        assertThat(v5Row.get("schema_version")).isEqualTo(1);
        assertThat(v5Row.get("created_by")).isEqualTo(ownerId);
        assertThat(objectMapper.readTree((String) v5Row.get("definition")))
                .isEqualTo(objectMapper.readTree((String) v3RowBefore.get("definition")));
        assertThat(versionCount(workflowId)).isEqualTo(5);
    }

    @Test
    void versionEndpoints_requireAuthentication_enforceOwnershipAndSoftDelete() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID otherId = insertUser("other@example.com");
        String auth = bearer(ownerId);
        String otherAuth = bearer(otherId);
        JsonNode created = createWorkflow(
                auth,
                "Private Flow",
                definition("TRIGGER_MANUAL", "manual_1", Map.of(), "v1"));
        UUID workflowId = UUID.fromString(created.path("id").asText());
        Map<String, Object> workflowBefore = workflowRow(workflowId);
        Map<String, Object> triggerBefore = triggerRow(workflowId);

        mockMvc.perform(get("/api/workflows/{id}/versions", workflowId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, 1))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 1))
                .andExpect(status().isUnauthorized());

        assertError(
                mockMvc.perform(get("/api/workflows/{id}/versions", workflowId)
                                .header(AUTH, otherAuth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, 1)
                                .header(AUTH, otherAuth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 1)
                                .header(AUTH, otherAuth)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");

        UUID unknownWorkflowId = UUID.randomUUID();
        assertError(
                mockMvc.perform(get("/api/workflows/{id}/versions", unknownWorkflowId)
                                .header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(get("/api/workflows/{id}/versions/{n}", unknownWorkflowId, 1)
                                .header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", unknownWorkflowId, 1)
                                .header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");

        assertThat(workflowRow(workflowId)).isEqualTo(workflowBefore);
        assertThat(triggerRow(workflowId)).isEqualTo(triggerBefore);
        assertThat(versionCount(workflowId)).isEqualTo(1);

        mockMvc.perform(put("/api/workflows/{id}", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(updateBody(
                                "Private Flow",
                                null,
                                "second",
                                1,
                                definition("TRIGGER_MANUAL", "manual_2", Map.of(), "v2")))))
                .andExpect(status().isOk());
        assertThat(versionCount(workflowId)).isEqualTo(2);

        mockMvc.perform(delete("/api/workflows/{id}", workflowId).header(AUTH, auth))
                .andExpect(status().isNoContent());
        Map<String, Object> deletedWorkflow = workflowRow(workflowId);
        assertThat(deletedWorkflow.get("deleted_at")).isNotNull();

        assertError(
                mockMvc.perform(get("/api/workflows/{id}/versions", workflowId).header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, 1)
                                .header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 1)
                                .header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");

        assertThat(workflowRow(workflowId)).isEqualTo(deletedWorkflow);
        assertThat(versionCount(workflowId)).isEqualTo(2);
    }

    @Test
    void versionEndpoints_validatePathAndBody_andBodylessRestoreSucceeds() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        JsonNode created = createWorkflow(
                auth,
                "Validated Flow",
                definition("TRIGGER_MANUAL", "manual_1", Map.of(), "v1"));
        UUID workflowId = UUID.fromString(created.path("id").asText());
        Map<String, Object> workflowBefore = workflowRow(workflowId);
        Map<String, Object> triggerBefore = triggerRow(workflowId);
        Map<String, Object> version1Before = versionRow(workflowId, 1);

        assertValidationFailed(
                mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, 0)
                                .header(AUTH, auth))
                        .andReturn(),
                "n");
        assertValidationFailed(
                mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, "abc")
                                .header(AUTH, auth))
                        .andReturn(),
                "n");
        assertError(
                mockMvc.perform(get("/api/workflows/{id}/versions/{n}", workflowId, 2)
                                .header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");

        assertValidationFailed(
                mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 0)
                                .header(AUTH, auth)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                        .andReturn(),
                "n");
        assertValidationFailed(
                mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, "abc")
                                .header(AUTH, auth))
                        .andReturn(),
                "n");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 2)
                                .header(AUTH, auth)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");

        Map<String, Object> longNoteBody = new LinkedHashMap<>();
        longNoteBody.put("changeNote", "x".repeat(256));
        assertValidationFailed(
                mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 1)
                                .header(AUTH, auth)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json(longNoteBody)))
                        .andReturn(),
                "changeNote");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 1)
                                .header(AUTH, auth)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"changeNote\":"))
                        .andReturn(),
                400,
                "MALFORMED_JSON");

        assertThat(workflowRow(workflowId)).isEqualTo(workflowBefore);
        assertThat(triggerRow(workflowId)).isEqualTo(triggerBefore);
        assertThat(versionCount(workflowId)).isEqualTo(1);

        // No request body (and no Content-Type) is accepted for a plain restore.
        mockMvc.perform(post("/api/workflows/{id}/versions/{n}/restore", workflowId, 1)
                        .header(AUTH, auth))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.number").value(2))
                .andExpect(jsonPath("$.data.changeNote").doesNotExist())
                .andExpect(jsonPath("$.data.schemaVersion").value(1))
                .andExpect(jsonPath("$.data.definition.nodes[0].id").value("manual_1"))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_MANUAL"))
                .andExpect(jsonPath("$.data.isActive").value(false));

        assertThat(workflowRow(workflowId).get("latest_version")).isEqualTo(2);
        assertThat(versionCount(workflowId)).isEqualTo(2);
        Map<String, Object> restoredRow = versionRow(workflowId, 2);
        assertThat(restoredRow.get("change_note")).isNull();
        assertThat(restoredRow.get("schema_version")).isEqualTo(1);
        assertThat(restoredRow.get("created_by")).isEqualTo(ownerId);
        assertThat(versionRow(workflowId, 1)).isEqualTo(version1Before);
    }

    @Test
    void restoreVersion_concurrentVersionNumberConflict_returns409WithoutAdvancingLatestVersion()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        JsonNode created = createWorkflow(
                auth,
                "Conflicting Flow",
                definition("TRIGGER_MANUAL", "manual_1", Map.of(), "v1"));
        UUID workflowId = UUID.fromString(created.path("id").asText());
        Map<String, Object> workflowBefore = workflowRow(workflowId);
        Map<String, Object> triggerBefore = triggerRow(workflowId);
        Map<String, Object> version1Before = versionRow(workflowId, 1);

        jdbcTemplate.update(
                "INSERT INTO trigrid.workflow_versions "
                        + "(workflow_id, version_number, definition, schema_version, change_note, created_by) "
                        + "VALUES (?, ?, ?::jsonb, 1, ?, ?)",
                workflowId,
                2,
                json(definition("TRIGGER_MANUAL", "manual_1", Map.of(), "conflict row")),
                "pre-existing",
                ownerId);
        Map<String, Object> conflictRowBefore = versionRow(workflowId, 2);

        MvcResult result = mockMvc.perform(
                        post("/api/workflows/{id}/versions/{n}/restore", workflowId, 1)
                                .header(AUTH, auth)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"changeNote\":\"should conflict\"}"))
                .andReturn();

        assertError(result, 409, "VERSION_CONFLICT");
        assertThat(workflowRow(workflowId)).isEqualTo(workflowBefore);
        assertThat(triggerRow(workflowId)).isEqualTo(triggerBefore);
        assertThat(versionRow(workflowId, 1)).isEqualTo(version1Before);
        assertThat(versionRow(workflowId, 2)).isEqualTo(conflictRowBefore);
        assertThat(versionCount(workflowId)).isEqualTo(2);
        assertThat(workflowRow(workflowId).get("latest_version")).isEqualTo(1);
    }

    private JsonNode createWorkflow(String auth, String name, Map<String, Object> definition)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/workflows")
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(workflowBody(name, null, definition))))
                .andExpect(status().isCreated())
                .andReturn();
        return parse(result).path("data");
    }

    private MvcResult updateWorkflow(String auth, UUID workflowId, Map<String, Object> body)
            throws Exception {
        return mockMvc.perform(put("/api/workflows/{id}", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(body)))
                .andReturn();
    }

    private Map<String, Object> definition(
            String triggerNodeType,
            String triggerId,
            Map<String, Object> triggerConfig,
            String logMessage) {
        Map<String, Object> trigger = new LinkedHashMap<>();
        trigger.put("id", triggerId);
        trigger.put("type", triggerNodeType);
        trigger.put("position", Map.of("x", 60, "y", 140));
        trigger.put("data", Map.of("label", "Trigger", "config", triggerConfig));
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("id", "log_1");
        log.put("type", "ACTION_LOG");
        log.put("position", Map.of("x", 300, "y", 140));
        log.put("data", Map.of("label", "Log", "config", Map.of("message", logMessage, "level", "INFO")));

        Map<String, Object> definition = new LinkedHashMap<>();
        definition.put("schemaVersion", 1);
        definition.put("settings", Map.of(
                "timeoutSeconds", 300,
                "retryPolicy", Map.of(
                        "maxRetries", 3,
                        "initialDelayMs", 5000,
                        "multiplier", 2.0,
                        "maxDelayMs", 60000)));
        definition.put("nodes", List.of(trigger, log));
        definition.put("edges", List.of(Map.of(
                "id", "e1",
                "source", triggerId,
                "target", "log_1")));
        return definition;
    }

    private Map<String, Object> workflowBody(
            String name, String description, Map<String, Object> definition) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        if (description != null) {
            body.put("description", description);
        }
        body.put("definition", definition);
        return body;
    }

    private Map<String, Object> updateBody(
            String name, String description, String changeNote, Integer baseVersion, Object definition) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        if (description != null) {
            body.put("description", description);
        }
        if (changeNote != null) {
            body.put("changeNote", changeNote);
        }
        if (baseVersion != null) {
            body.put("baseVersion", baseVersion);
        }
        if (definition != null) {
            body.put("definition", definition);
        }
        return body;
    }

    private UUID insertUser(String email) {
        UUID userId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                userId,
                email,
                "test-only-hash",
                "Test User");
        return userId;
    }

    private String bearer(UUID userId) {
        return "Bearer " + jwtService.issueAccessToken(userId, "USER");
    }

    private Map<String, Object> workflowRow(UUID workflowId) {
        return jdbcTemplate.queryForMap(
                "SELECT id, owner_id, name, description, status, latest_version, active_version_id, "
                        + "created_at, updated_at, deleted_at FROM trigrid.workflows WHERE id = ?",
                workflowId);
    }

    private Map<String, Object> versionRow(UUID workflowId, int versionNumber) {
        return jdbcTemplate.queryForMap(
                "SELECT id, workflow_id, version_number, definition::text AS definition, "
                        + "schema_version, change_note, created_by, created_at "
                        + "FROM trigrid.workflow_versions WHERE workflow_id = ? AND version_number = ?",
                workflowId,
                versionNumber);
    }

    private int versionCount(UUID workflowId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.workflow_versions WHERE workflow_id = ?",
                Integer.class,
                workflowId);
        return count == null ? 0 : count;
    }

    private Map<String, Object> triggerRow(UUID workflowId) {
        return jdbcTemplate.queryForMap(
                "SELECT id, workflow_id, node_id, type, config::text AS config, webhook_token_hash, "
                        + "webhook_secret_enc, cron_expression, timezone, event_name, next_fire_at, "
                        + "last_fired_at, enabled "
                        + "FROM trigrid.workflow_triggers WHERE workflow_id = ?",
                workflowId);
    }

    private int triggerCount(UUID workflowId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.workflow_triggers WHERE workflow_id = ?",
                Integer.class,
                workflowId);
        return count == null ? 0 : count;
    }

    private void assertError(MvcResult result, int expectedStatus, String expectedCode) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(expectedStatus);
        JsonNode response = parse(result);
        assertThat(response.path("success").asBoolean()).isFalse();
        JsonNode error = response.path("error");
        assertThat(error.path("code").asText()).isEqualTo(expectedCode);
        assertThat(error.path("traceId").asText()).isNotBlank();
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("Exception")
                .doesNotContain("SQL");
    }

    private void assertValidationFailed(MvcResult result, String expectedField) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        JsonNode response = parse(result);
        assertThat(response.path("success").asBoolean()).isFalse();
        JsonNode error = response.path("error");
        assertThat(error.path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(error.path("message").asText()).isEqualTo("Request validation failed.");
        assertThat(error.path("traceId").asText()).isNotBlank();
        List<String> fields = new ArrayList<>();
        error.path("details").forEach(detail -> fields.add(detail.path("field").asText()));
        assertThat(fields).contains(expectedField);
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("Exception")
                .doesNotContain("com.fasterxml");
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private JsonNode parse(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
