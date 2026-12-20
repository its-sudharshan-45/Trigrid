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
import java.sql.Timestamp;
import java.time.Instant;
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
 * End-to-end HTTP, persistence, validation, pagination, and ownership tests for
 * workflow create/get/list/soft-delete APIs.
 */
class WorkflowApiIT extends IntegrationTestBase {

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
    void create_persistsOwnerScopedWorkflowAndInitialVersion_andReturns201Shape() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID attackerId = insertUser("attacker@example.com");
        String token = bearer(ownerId);
        Map<String, Object> body = workflowBody(
                "  Customer Onboarding  ",
                "Welcome email and record creation",
                definition("TRIGGER_WEBHOOK", "trigger_1"));
        body.put("id", UUID.randomUUID().toString());
        body.put("ownerId", attackerId.toString());
        body.put("status", "ACTIVE");

        MvcResult result = mockMvc.perform(post("/api/workflows")
                        .header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.data.name").value("Customer Onboarding"))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.latestVersion").value(1))
                .andExpect(jsonPath("$.data.id").isNotEmpty())
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data.webhook.url").isNotEmpty())
                .andExpect(jsonPath("$.data.webhook.tokenShownOnce").value(true))
                .andExpect(jsonPath("$.data.ownerId").doesNotExist())
                .andReturn();

        JsonNode data = parse(result).path("data");
        UUID workflowId = UUID.fromString(data.path("id").asText());
        String responseBody = result.getResponse().getContentAsString();
        assertThat(responseBody).doesNotContain("attacker@example.com");
        String webhookUrl = data.path("webhook").path("url").asText();
        String webhookToken = webhookUrl.substring(webhookUrl.lastIndexOf('/') + 1);
        assertThat(webhookUrl).isEqualTo("http://localhost:8080/api/webhooks/" + webhookToken);
        assertThat(webhookToken).matches("trg_[A-Za-z0-9_-]{43}");
        assertThat(responseBody).doesNotContain(WebhookTokenService.hash(webhookToken));

        Map<String, Object> workflowRow = jdbcTemplate.queryForMap(
                "SELECT id, owner_id, name, description, status, latest_version, active_version_id, deleted_at "
                        + "FROM trigrid.workflows WHERE id = ?",
                workflowId);
        assertThat(workflowRow.get("owner_id")).isEqualTo(ownerId);
        assertThat(workflowRow.get("name")).isEqualTo("Customer Onboarding");
        assertThat(workflowRow.get("description")).isEqualTo("Welcome email and record creation");
        assertThat(workflowRow.get("status")).isEqualTo("DRAFT");
        assertThat(workflowRow.get("latest_version")).isEqualTo(1);
        assertThat(workflowRow.get("active_version_id")).isNull();
        assertThat(workflowRow.get("deleted_at")).isNull();

        Map<String, Object> versionRow = jdbcTemplate.queryForMap(
                "SELECT id, version_number, schema_version, change_note, created_by, definition::text AS definition "
                        + "FROM trigrid.workflow_versions WHERE workflow_id = ?",
                workflowId);
        assertThat(versionRow.get("version_number")).isEqualTo(1);
        assertThat(versionRow.get("schema_version")).isEqualTo(1);
        assertThat(versionRow.get("change_note")).isNull();
        assertThat(versionRow.get("created_by")).isEqualTo(ownerId);
        JsonNode storedDefinition = objectMapper.readTree((String) versionRow.get("definition"));
        assertThat(storedDefinition.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(storedDefinition.path("settings").path("timeoutSeconds").asInt()).isEqualTo(300);
        assertThat(storedDefinition.path("nodes")).hasSize(2);
        assertThat(storedDefinition.path("edges")).hasSize(1);
        assertThat(storedDefinition.path("nodes").get(1).path("id").asText()).isEqualTo("log_1");
        assertThat(storedDefinition.path("nodes").get(1).path("data").path("config").path("message").asText())
                .isEqualTo("hi");

        Map<String, Object> triggerRow = jdbcTemplate.queryForMap(
                "SELECT node_id, type, config::text AS config, webhook_token_hash, enabled, "
                        + "cron_expression, event_name, next_fire_at "
                        + "FROM trigrid.workflow_triggers WHERE workflow_id = ?",
                workflowId);
        assertThat(triggerRow.get("node_id")).isEqualTo("trigger_1");
        assertThat(triggerRow.get("type")).isEqualTo("WEBHOOK");
        assertThat(triggerRow.get("webhook_token_hash")).isEqualTo(WebhookTokenService.hash(webhookToken));
        assertThat((String) triggerRow.get("webhook_token_hash")).hasSize(64).isNotEqualTo(webhookToken);
        assertThat(triggerRow.get("enabled")).isEqualTo(false);
        assertThat(triggerRow.get("cron_expression")).isNull();
        assertThat(triggerRow.get("event_name")).isNull();
        assertThat(triggerRow.get("next_fire_at")).isNull();
        assertThat(objectMapper.readTree((String) triggerRow.get("config")).isObject()).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_triggers WHERE workflow_id = ?",
                        Integer.class,
                        workflowId))
                .isEqualTo(1);
    }

    @Test
    void workflowEndpoints_requireAuthentication() throws Exception {
        mockMvc.perform(get("/api/workflows")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(workflowBody("Onboarding", null, definition("TRIGGER_WEBHOOK", "trigger_1")))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_INVALID"));
        mockMvc.perform(get("/api/workflows/{id}", UUID.randomUUID())).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/workflows/{id}", UUID.randomUUID())).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/workflows/{id}", UUID.randomUUID())).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/workflows/{id}/activate", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/workflows/{id}/deactivate", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void create_enforcesCaseInsensitiveNameUniquenessPerOwner_andAllowsReuseAfterSoftDelete() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID otherId = insertUser("other@example.com");
        String ownerToken = bearer(ownerId);
        String otherToken = bearer(otherId);

        UUID workflowId = createWorkflowId(ownerToken, "Customer Onboarding", null, definition("TRIGGER_WEBHOOK", "trigger_1"));

        MvcResult duplicate = mockMvc.perform(post("/api/workflows")
                        .header(AUTH, ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(workflowBody(
                                "  CUSTOMER onboarding ",
                                null,
                                definition("TRIGGER_WEBHOOK", "trigger_1")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_NAME_TAKEN"))
                .andExpect(jsonPath("$.error.traceId").isNotEmpty())
                .andReturn();
        assertThat(duplicate.getResponse().getContentAsString()).doesNotContain("Exception");

        createWorkflowId(
                otherToken, "customer onboarding", null, definition("TRIGGER_WEBHOOK", "trigger_1"));
        assertThat(countWorkflows()).isEqualTo(2);

        mockMvc.perform(delete("/api/workflows/{id}", workflowId).header(AUTH, ownerToken))
                .andExpect(status().isNoContent());

        UUID recreatedId = createWorkflowId(
                ownerToken, "CUSTOMER ONBOARDING", null, definition("TRIGGER_MANUAL", "trigger_1"));
        assertThat(recreatedId).isNotEqualTo(workflowId);
        assertThat(countWorkflows()).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflows WHERE owner_id = ? AND deleted_at IS NULL",
                        Integer.class,
                        ownerId))
                .isEqualTo(1);
    }

    @Test
    void create_rejectsInvalidFieldsAndShape_withValidationEnvelopeAndNoRows() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String token = bearer(ownerId);

        MvcResult blankName = postWorkflow(token, workflowBody("   ", null, definition("TRIGGER_WEBHOOK", "trigger_1")));
        assertValidationFailed(blankName, "name");

        MvcResult longName = postWorkflow(token, workflowBody("x".repeat(151), null, definition("TRIGGER_WEBHOOK", "trigger_1")));
        assertValidationFailed(longName, "name");

        MvcResult longDescription = postWorkflow(
                token, workflowBody("Onboarding", "d".repeat(1001), definition("TRIGGER_WEBHOOK", "trigger_1")));
        assertValidationFailed(longDescription, "description");

        Map<String, Object> missingDefinition = new LinkedHashMap<>();
        missingDefinition.put("name", "Missing definition");
        MvcResult missingDefinitionResult = postWorkflow(token, missingDefinition);
        assertValidationFailed(missingDefinitionResult, "definition");

        Map<String, Object> unknownNodeType = definition("ACTION_RUN_SCRIPT", "trigger_1");
        MvcResult unknownTypeResult = postWorkflow(token, workflowBody("Unknown type", null, unknownNodeType));
        assertValidationFailed(unknownTypeResult, "definition");
        JsonNode unknownDetails = parse(unknownTypeResult).path("error").path("details");
        assertThat(unknownDetails.get(0).path("message").asText()).contains("UNKNOWN_NODE_TYPE");

        Map<String, Object> nonObjectDefinition = new LinkedHashMap<>();
        nonObjectDefinition.put("name", "Bad definition");
        nonObjectDefinition.put("definition", List.of("not", "an", "object"));
        assertValidationFailed(postWorkflow(token, nonObjectDefinition), "definition");

        Map<String, Object> badShape = new LinkedHashMap<>();
        badShape.put("schemaVersion", 1);
        badShape.put("nodes", "not-an-array");
        Map<String, Object> badShapeDefinition = new LinkedHashMap<>();
        badShapeDefinition.put("name", "Bad shape");
        badShapeDefinition.put("definition", badShape);
        assertValidationFailed(postWorkflow(token, badShapeDefinition), "definition");

        MvcResult malformed = mockMvc.perform(post("/api/workflows")
                        .header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Broken\",\"definition\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("MALFORMED_JSON"))
                .andReturn();
        assertThat(malformed.getResponse().getContentAsString()).doesNotContain("Exception");
        assertThat(countWorkflows()).isZero();

        // Save-time validation is light: an incomplete draft graph is accepted.
        Map<String, Object> incompleteDraft = new LinkedHashMap<>();
        incompleteDraft.put("schemaVersion", 1);
        incompleteDraft.put("nodes", List.of(Map.of(
                "id", "log_1",
                "type", "ACTION_LOG",
                "position", Map.of("x", 10, "y", 20),
                "data", Map.of("label", "Log", "config", Map.of("message", "hi")))));
        UUID draftId = createWorkflowId(token, "Incomplete draft", null, incompleteDraft);
        String storedDraft = jdbcTemplate.queryForObject(
                "SELECT definition::text FROM trigrid.workflow_versions WHERE workflow_id = ?",
                String.class,
                draftId);
        JsonNode storedDraftJson = objectMapper.readTree(storedDraft);
        assertThat(storedDraftJson.path("edges").isArray()).isTrue();
        assertThat(storedDraftJson.path("edges")).isEmpty();
        assertThat(countWorkflows()).isEqualTo(1);
    }

    @Test
    void get_returnsActiveOrLatestDefinition_enforcesOwnership_andValidatesPath() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID otherId = insertUser("other@example.com");
        UUID version2Id = UUID.randomUUID();
        UUID workflowId = createWorkflowId(
                bearer(ownerId),
                "Customer Onboarding",
                "Welcome flow",
                definition("TRIGGER_WEBHOOK", "trigger_1"));

        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, bearer(ownerId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(workflowId.toString()))
                .andExpect(jsonPath("$.data.name").value("Customer Onboarding"))
                .andExpect(jsonPath("$.data.description").value("Welcome flow"))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.latestVersion").value(1))
                .andExpect(jsonPath("$.data.activeVersion").doesNotExist())
                .andExpect(jsonPath("$.data.definition.schemaVersion").value(1))
                .andExpect(jsonPath("$.data.definition.nodes.length()").value(2))
                .andExpect(jsonPath("$.data.definition.edges.length()").value(1))
                .andExpect(jsonPath("$.data.trigger.type").value("WEBHOOK"))
                .andExpect(jsonPath("$.data.trigger.enabled").value(false))
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data.updatedAt").isNotEmpty());

        UUID version1Id = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.workflow_versions WHERE workflow_id = ? AND version_number = 1",
                UUID.class,
                workflowId);
        jdbcTemplate.update(
                "INSERT INTO trigrid.workflow_versions "
                        + "(id, workflow_id, version_number, definition, schema_version, change_note, created_by) "
                        + "VALUES (?, ?, 2, ?::jsonb, 1, 'second version', ?)",
                version2Id,
                workflowId,
                json(definition("TRIGGER_MANUAL", "trigger_2")),
                ownerId);
        jdbcTemplate.update(
                "UPDATE trigrid.workflows SET status = 'ACTIVE', latest_version = 2, active_version_id = ? WHERE id = ?",
                version1Id,
                workflowId);

        // ACTIVE returns the active version definition even though a newer version exists.
        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, bearer(ownerId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.latestVersion").value(2))
                .andExpect(jsonPath("$.data.activeVersion").value(1))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_WEBHOOK"))
                .andExpect(jsonPath("$.data.trigger.type").value("WEBHOOK"));

        // A deactivated workflow resolves the latest saved version.
        jdbcTemplate.update("UPDATE trigrid.workflows SET status = 'INACTIVE' WHERE id = ?", workflowId);
        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, bearer(ownerId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_MANUAL"))
                .andExpect(jsonPath("$.data.trigger.type").value("MANUAL"));

        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, bearer(otherId)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_NOT_FOUND"));
        mockMvc.perform(get("/api/workflows/{id}", UUID.randomUUID()).header(AUTH, bearer(ownerId)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_NOT_FOUND"));
        mockMvc.perform(get("/api/workflows/{id}", "not-a-uuid").header(AUTH, bearer(ownerId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.details[0].field").value("id"));
    }

    @Test
    void list_paginatesSearchesFiltersSortsAndScopesToOwner() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID otherId = insertUser("other@example.com");
        String token = bearer(ownerId);
        String otherToken = bearer(otherId);

        UUID alpha = createWorkflowId(
                token, "Alpha Onboarding", "Welcome flow", definition("TRIGGER_WEBHOOK", "trigger_1"));
        UUID beta = createWorkflowId(
                token, "Beta Billing", "100% automated", definition("TRIGGER_MANUAL", "trigger_1"));
        UUID gamma = createWorkflowId(
                token, "Gamma Archive", "old_onboarding notes", definition("TRIGGER_SCHEDULE", "trigger_1"));
        UUID otherWorkflow = createWorkflowId(
                otherToken, "Alpha Onboarding", "Other owner's flow", definition("TRIGGER_APP_EVENT", "trigger_1"));

        jdbcTemplate.update(
                "UPDATE trigrid.workflows SET status = 'ACTIVE', updated_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")),
                alpha);
        jdbcTemplate.update(
                "UPDATE trigrid.workflows SET status = 'DRAFT', updated_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-01-03T00:00:00Z")),
                beta);
        jdbcTemplate.update(
                "UPDATE trigrid.workflows SET status = 'INACTIVE', updated_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-01-02T00:00:00Z")),
                gamma);
        jdbcTemplate.update(
                "UPDATE trigrid.workflows SET updated_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-01-04T00:00:00Z")),
                otherWorkflow);

        // Default page: updatedAt desc, page 0, size 2.
        mockMvc.perform(get("/api/workflows").header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.pagination.page").value(0))
                .andExpect(jsonPath("$.pagination.size").value(20))
                .andExpect(jsonPath("$.pagination.totalElements").value(3))
                .andExpect(jsonPath("$.pagination.totalPages").value(1))
                .andExpect(jsonPath("$.data.length()").value(3));

        mockMvc.perform(get("/api/workflows").header(AUTH, token)
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.page").value(0))
                .andExpect(jsonPath("$.pagination.size").value(2))
                .andExpect(jsonPath("$.pagination.totalElements").value(3))
                .andExpect(jsonPath("$.pagination.totalPages").value(2))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(beta.toString()))
                .andExpect(jsonPath("$.data[0].name").value("Beta Billing"))
                .andExpect(jsonPath("$.data[0].description").value("100% automated"))
                .andExpect(jsonPath("$.data[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.data[0].triggerType").value("MANUAL"))
                .andExpect(jsonPath("$.data[0].latestVersion").value(1))
                .andExpect(jsonPath("$.data[0].lastExecutionStatus").doesNotExist())
                .andExpect(jsonPath("$.data[0].updatedAt").value("2026-01-03T00:00:00Z"))
                .andExpect(jsonPath("$.data[1].id").value(gamma.toString()))
                .andExpect(jsonPath("$.data[1].triggerType").value("SCHEDULE"));

        mockMvc.perform(get("/api/workflows").header(AUTH, token)
                        .param("page", "1")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(3))
                .andExpect(jsonPath("$.pagination.totalPages").value(2))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(alpha.toString()));

        // Status filter.
        mockMvc.perform(get("/api/workflows").header(AUTH, token).param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(alpha.toString()))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"));
        mockMvc.perform(get("/api/workflows").header(AUTH, token).param("status", "INACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(gamma.toString()));

        // Case-insensitive search across name and description, with literal LIKE wildcards.
        mockMvc.perform(get("/api/workflows").header(AUTH, token).param("q", "ONBOARDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(2))
                .andExpect(jsonPath("$.data[0].id").value(gamma.toString()))
                .andExpect(jsonPath("$.data[1].id").value(alpha.toString()));
        mockMvc.perform(get("/api/workflows").header(AUTH, token).param("q", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(beta.toString()));
        mockMvc.perform(get("/api/workflows").header(AUTH, token).param("q", "_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(gamma.toString()));
        mockMvc.perform(get("/api/workflows").header(AUTH, token).param("q", "   "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(3));

        // Whitelisted sorting.
        mockMvc.perform(get("/api/workflows").header(AUTH, token).param("sort", "name,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(alpha.toString()))
                .andExpect(jsonPath("$.data[1].id").value(beta.toString()))
                .andExpect(jsonPath("$.data[2].id").value(gamma.toString()));
        mockMvc.perform(get("/api/workflows").header(AUTH, token).param("sort", "updatedAt,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(alpha.toString()))
                .andExpect(jsonPath("$.data[1].id").value(gamma.toString()))
                .andExpect(jsonPath("$.data[2].id").value(beta.toString()));

        // Owner isolation.
        mockMvc.perform(get("/api/workflows").header(AUTH, otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(otherWorkflow.toString()))
                .andExpect(jsonPath("$.data[0].triggerType").value("APP_EVENT"));

        // Invalid pagination/filter/sort values return 400 VALIDATION_FAILED.
        assertListValidationError(token, Map.of("page", "-1"), "page");
        assertListValidationError(token, Map.of("size", "0"), "size");
        assertListValidationError(token, Map.of("size", "101"), "size");
        assertListValidationError(token, Map.of("sort", "password,desc"), "sort");
        assertListValidationError(token, Map.of("sort", "name,sideways"), "sort");
        assertListValidationError(token, Map.of("status", "BOGUS"), "status");

        mockMvc.perform(get("/api/workflows").header(AUTH, token).param("size", "100"))
                .andExpect(status().isOk());

        // Soft-deleted workflows disappear from list results.
        mockMvc.perform(delete("/api/workflows/{id}", beta).header(AUTH, token))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/workflows").header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(2));
    }

    @Test
    void delete_softDeletesDisablesTriggersPreservesVersions_andIsOwnerScoped() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID otherId = insertUser("other@example.com");
        String ownerToken = bearer(ownerId);
        UUID workflowId = createWorkflowId(
                ownerToken, "Customer Onboarding", null, definition("TRIGGER_MANUAL", "trigger_1"));
        jdbcTemplate.update(
                "UPDATE trigrid.workflow_triggers SET enabled = true WHERE workflow_id = ?",
                workflowId);

        mockMvc.perform(delete("/api/workflows/{id}", workflowId).header(AUTH, bearer(otherId)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_NOT_FOUND"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at FROM trigrid.workflows WHERE id = ?", Timestamp.class, workflowId))
                .isNull();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT status FROM trigrid.workflows WHERE id = ?", String.class, workflowId))
                .isEqualTo("DRAFT");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT enabled FROM trigrid.workflow_triggers WHERE workflow_id = ?",
                        Boolean.class,
                        workflowId))
                .isTrue();

        MvcResult deleted = mockMvc.perform(delete("/api/workflows/{id}", workflowId).header(AUTH, ownerToken))
                .andExpect(status().isNoContent())
                .andReturn();
        assertThat(deleted.getResponse().getContentAsString()).isEmpty();

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at FROM trigrid.workflows WHERE id = ?", Timestamp.class, workflowId))
                .isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT status FROM trigrid.workflows WHERE id = ?", String.class, workflowId))
                .isEqualTo("INACTIVE");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT enabled FROM trigrid.workflow_triggers WHERE workflow_id = ?",
                        Boolean.class,
                        workflowId))
                .isFalse();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_versions WHERE workflow_id = ?",
                        Integer.class,
                        workflowId))
                .isEqualTo(1);

        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, ownerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_NOT_FOUND"));
        mockMvc.perform(get("/api/workflows").header(AUTH, ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(0));
        mockMvc.perform(delete("/api/workflows/{id}", workflowId).header(AUTH, ownerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_NOT_FOUND"));
    }

    @Test
    void update_appendsNewImmutableVersions_updatesMetadata_andExposesLatestThroughGetAndList()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String token = bearer(ownerId);
        UUID workflowId = createWorkflowId(
                token,
                "Customer Onboarding",
                "Welcome flow",
                definition("TRIGGER_WEBHOOK", "trigger_1"));
        Map<String, Object> originalWorkflow = workflowRow(workflowId);
        Map<String, Object> originalVersion1 = versionRow(workflowId, 1);

        Map<String, Object> updatedDefinition = definition("TRIGGER_MANUAL", "trigger_1");
        updatedDefinition.remove("edges");
        updatedDefinition.remove("settings");

        MvcResult firstResult = putWorkflow(
                token,
                workflowId,
                updateBody(
                        "  Customer Onboarding v2  ",
                        "Updated flow",
                        "Added manual trigger",
                        1,
                        updatedDefinition));

        assertThat(firstResult.getResponse().getStatus()).isEqualTo(200);
        JsonNode firstResponse = parse(firstResult);
        assertThat(firstResponse.path("success").asBoolean()).isTrue();
        assertThat(firstResponse.path("error").isMissingNode()).isTrue();
        JsonNode firstData = firstResponse.path("data");
        assertThat(firstData.path("id").asText()).isEqualTo(workflowId.toString());
        assertThat(firstData.path("name").asText()).isEqualTo("Customer Onboarding v2");
        assertThat(firstData.path("description").asText()).isEqualTo("Updated flow");
        assertThat(firstData.path("status").asText()).isEqualTo("DRAFT");
        assertThat(firstData.path("triggerType").asText()).isEqualTo("MANUAL");
        assertThat(firstData.path("latestVersion").asInt()).isEqualTo(2);
        assertThat(firstData.has("lastExecutionStatus")).isFalse();
        assertThat(firstData.has("definition")).isFalse();
        assertThat(firstData.has("changeNote")).isFalse();
        assertThat(firstData.has("ownerId")).isFalse();
        assertThat(firstData.path("updatedAt").asText()).isNotBlank();
        assertThat(firstResult.getResponse().getContentAsString()).doesNotContain("owner@example.com");

        Map<String, Object> workflowAfterFirst = workflowRow(workflowId);
        assertThat(workflowAfterFirst.get("name")).isEqualTo("Customer Onboarding v2");
        assertThat(workflowAfterFirst.get("description")).isEqualTo("Updated flow");
        assertThat(workflowAfterFirst.get("status")).isEqualTo("DRAFT");
        assertThat(workflowAfterFirst.get("latest_version")).isEqualTo(2);
        assertThat(workflowAfterFirst.get("active_version_id")).isNull();
        assertThat(workflowAfterFirst.get("owner_id")).isEqualTo(ownerId);
        assertThat(workflowAfterFirst.get("created_at")).isEqualTo(originalWorkflow.get("created_at"));
        assertThat((Timestamp) workflowAfterFirst.get("updated_at"))
                .isAfterOrEqualTo((Timestamp) originalWorkflow.get("updated_at"));

        assertThat(versionRow(workflowId, 1)).isEqualTo(originalVersion1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_versions WHERE workflow_id = ?",
                        Integer.class,
                        workflowId))
                .isEqualTo(2);

        Map<String, Object> version2 = versionRow(workflowId, 2);
        assertThat(version2.get("version_number")).isEqualTo(2);
        assertThat(version2.get("schema_version")).isEqualTo(1);
        assertThat(version2.get("change_note")).isEqualTo("Added manual trigger");
        assertThat(version2.get("created_by")).isEqualTo(ownerId);
        assertThat(version2.get("created_at")).isNotNull();
        JsonNode version2Definition = objectMapper.readTree((String) version2.get("definition"));
        assertThat(version2Definition.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(version2Definition.path("nodes")).hasSize(2);
        assertThat(version2Definition.path("nodes").get(0).path("type").asText()).isEqualTo("TRIGGER_MANUAL");
        assertThat(version2Definition.path("nodes").get(1).path("data").path("config").path("message").asText())
                .isEqualTo("hi");
        assertThat(version2Definition.path("edges").isArray()).isTrue();
        assertThat(version2Definition.path("edges")).isEmpty();
        assertThat(version2Definition.has("settings")).isFalse();

        // A second save appends version 3 and never rewrites versions 1 or 2.
        Map<String, Object> secondUpdate = updateBody(
                "Customer Onboarding v3", null, null, 2, definition("TRIGGER_WEBHOOK", "trigger_1"));
        secondUpdate.put("description", null);
        MvcResult secondResult = putWorkflow(token, workflowId, secondUpdate);
        assertThat(secondResult.getResponse().getStatus()).isEqualTo(200);
        JsonNode secondData = parse(secondResult).path("data");
        assertThat(secondData.path("name").asText()).isEqualTo("Customer Onboarding v3");
        assertThat(secondData.has("description")).isFalse();
        assertThat(secondData.path("status").asText()).isEqualTo("DRAFT");
        assertThat(secondData.path("triggerType").asText()).isEqualTo("WEBHOOK");
        assertThat(secondData.path("latestVersion").asInt()).isEqualTo(3);

        Map<String, Object> workflowAfterSecond = workflowRow(workflowId);
        assertThat(workflowAfterSecond.get("name")).isEqualTo("Customer Onboarding v3");
        assertThat(workflowAfterSecond.get("description")).isNull();
        assertThat(workflowAfterSecond.get("latest_version")).isEqualTo(3);
        assertThat(versionRow(workflowId, 1)).isEqualTo(originalVersion1);
        assertThat(versionRow(workflowId, 2)).isEqualTo(version2);
        Map<String, Object> version3 = versionRow(workflowId, 3);
        assertThat(version3.get("version_number")).isEqualTo(3);
        assertThat(version3.get("change_note")).isNull();
        assertThat(version3.get("created_by")).isEqualTo(ownerId);
        JsonNode version3Definition = objectMapper.readTree((String) version3.get("definition"));
        assertThat(version3Definition.path("nodes").get(0).path("type").asText()).isEqualTo("TRIGGER_WEBHOOK");
        assertThat(version3Definition.path("edges")).hasSize(1);

        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Customer Onboarding v3"))
                .andExpect(jsonPath("$.data.description").doesNotExist())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.latestVersion").value(3))
                .andExpect(jsonPath("$.data.activeVersion").doesNotExist())
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_WEBHOOK"))
                .andExpect(jsonPath("$.data.definition.edges.length()").value(1))
                .andExpect(jsonPath("$.data.trigger.type").value("WEBHOOK"))
                .andExpect(jsonPath("$.data.trigger.enabled").value(false))
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data.updatedAt").isNotEmpty());

        mockMvc.perform(get("/api/workflows").header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].id").value(workflowId.toString()))
                .andExpect(jsonPath("$.data[0].name").value("Customer Onboarding v3"))
                .andExpect(jsonPath("$.data[0].description").doesNotExist())
                .andExpect(jsonPath("$.data[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.data[0].triggerType").value("WEBHOOK"))
                .andExpect(jsonPath("$.data[0].latestVersion").value(3))
                .andExpect(jsonPath("$.data[0].lastExecutionStatus").doesNotExist())
                .andExpect(jsonPath("$.data[0].updatedAt").isNotEmpty());
    }

    @Test
    void update_activeWorkflow_appendsVersionWithoutGoingLive_andKeepsServingActiveVersion()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String token = bearer(ownerId);
        UUID workflowId = createWorkflowId(
                token,
                "Customer Onboarding",
                "Welcome flow",
                definition("TRIGGER_WEBHOOK", "trigger_1"));
        UUID version1Id = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.workflow_versions WHERE workflow_id = ? AND version_number = 1",
                UUID.class,
                workflowId);
        jdbcTemplate.update(
                "UPDATE trigrid.workflows SET status = 'ACTIVE', active_version_id = ? WHERE id = ?",
                version1Id,
                workflowId);

        MvcResult result = putWorkflow(
                token,
                workflowId,
                updateBody(
                        "Customer Onboarding",
                        "Next version description",
                        "New manual definition",
                        1,
                        definition("TRIGGER_MANUAL", "trigger_1")));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode data = parse(result).path("data");
        assertThat(data.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(data.path("latestVersion").asInt()).isEqualTo(2);
        assertThat(data.path("triggerType").asText()).isEqualTo("WEBHOOK");
        assertThat(data.path("description").asText()).isEqualTo("Next version description");
        assertThat(data.has("activeVersion")).isFalse();
        assertThat(data.has("lastExecutionStatus")).isFalse();

        Map<String, Object> workflowRow = workflowRow(workflowId);
        assertThat(workflowRow.get("status")).isEqualTo("ACTIVE");
        assertThat(workflowRow.get("latest_version")).isEqualTo(2);
        assertThat(workflowRow.get("active_version_id")).isEqualTo(version1Id);
        assertThat(workflowRow.get("description")).isEqualTo("Next version description");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_versions WHERE workflow_id = ?",
                        Integer.class,
                        workflowId))
                .isEqualTo(2);
        Map<String, Object> version2 = versionRow(workflowId, 2);
        assertThat(version2.get("version_number")).isEqualTo(2);
        JsonNode version2Definition = objectMapper.readTree((String) version2.get("definition"));
        assertThat(version2Definition.path("nodes").get(0).path("type").asText()).isEqualTo("TRIGGER_MANUAL");

        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.latestVersion").value(2))
                .andExpect(jsonPath("$.data.activeVersion").value(1))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_WEBHOOK"))
                .andExpect(jsonPath("$.data.trigger.type").value("WEBHOOK"));
        mockMvc.perform(get("/api/workflows").header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].latestVersion").value(2))
                .andExpect(jsonPath("$.data[0].triggerType").value("WEBHOOK"));
    }

    @Test
    void update_enforcesBaseVersionAndOwnerScopedNameUniqueness() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID otherId = insertUser("other@example.com");
        String token = bearer(ownerId);
        String otherToken = bearer(otherId);
        UUID alpha = createWorkflowId(token, "Alpha", null, definition("TRIGGER_MANUAL", "trigger_1"));
        UUID beta = createWorkflowId(token, "Beta", null, definition("TRIGGER_MANUAL", "trigger_1"));
        UUID retired = createWorkflowId(token, "Retired", null, definition("TRIGGER_MANUAL", "trigger_1"));
        createWorkflowId(otherToken, "Shared Name", null, definition("TRIGGER_MANUAL", "trigger_1"));
        mockMvc.perform(delete("/api/workflows/{id}", retired).header(AUTH, token))
                .andExpect(status().isNoContent());

        assertThat(putWorkflow(
                                token,
                                alpha,
                                updateBody(
                                        "Alpha v2", null, null, 1, definition("TRIGGER_MANUAL", "trigger_1")))
                        .getResponse()
                        .getStatus())
                .isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT latest_version FROM trigrid.workflows WHERE id = ?", Integer.class, alpha))
                .isEqualTo(2);

        // Stale and future base versions conflict without appending a version.
        assertError(
                putWorkflow(
                        token,
                        alpha,
                        updateBody("Stale", null, null, 1, definition("TRIGGER_MANUAL", "trigger_1"))),
                409,
                "VERSION_CONFLICT");
        assertError(
                putWorkflow(
                        token,
                        alpha,
                        updateBody("Future", null, null, 3, definition("TRIGGER_MANUAL", "trigger_1"))),
                409,
                "VERSION_CONFLICT");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_versions WHERE workflow_id = ?",
                        Integer.class,
                        alpha))
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT name FROM trigrid.workflows WHERE id = ?", String.class, alpha))
                .isEqualTo("Alpha v2");

        // Another workflow's name (case-insensitive) is rejected.
        assertError(
                putWorkflow(
                        token,
                        alpha,
                        updateBody("  bEtA  ", null, null, 2, definition("TRIGGER_MANUAL", "trigger_1"))),
                409,
                "WORKFLOW_NAME_TAKEN");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_versions WHERE workflow_id = ?",
                        Integer.class,
                        alpha))
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT name FROM trigrid.workflows WHERE id = ?", String.class, alpha))
                .isEqualTo("Alpha v2");

        // Changing only the case of its own name is allowed.
        MvcResult selfRename = putWorkflow(
                token,
                alpha,
                updateBody("ALPHA V2", null, null, 2, definition("TRIGGER_MANUAL", "trigger_1")));
        assertThat(selfRename.getResponse().getStatus()).isEqualTo(200);
        assertThat(parse(selfRename).path("data").path("name").asText()).isEqualTo("ALPHA V2");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT latest_version FROM trigrid.workflows WHERE id = ?", Integer.class, alpha))
                .isEqualTo(3);

        // Names are unique per owner, so another owner's workflow name is available.
        MvcResult otherOwnerName = putWorkflow(
                token,
                alpha,
                updateBody("Shared Name", null, null, 3, definition("TRIGGER_MANUAL", "trigger_1")));
        assertThat(otherOwnerName.getResponse().getStatus()).isEqualTo(200);
        assertThat(parse(otherOwnerName).path("data").path("name").asText()).isEqualTo("Shared Name");

        // A soft-deleted workflow releases its name.
        MvcResult reuseDeletedName = putWorkflow(
                token,
                alpha,
                updateBody("RETIRED", null, null, 4, definition("TRIGGER_MANUAL", "trigger_1")));
        assertThat(reuseDeletedName.getResponse().getStatus()).isEqualTo(200);
        assertThat(parse(reuseDeletedName).path("data").path("latestVersion").asInt()).isEqualTo(5);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT name FROM trigrid.workflows WHERE id = ?", String.class, beta))
                .isEqualTo("Beta");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_versions WHERE workflow_id = ?",
                        Integer.class,
                        alpha))
                .isEqualTo(5);
    }

    @Test
    void update_validatesFieldsShapeAuthAndOwnership_withoutPersisting() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID otherId = insertUser("other@example.com");
        String token = bearer(ownerId);
        String otherToken = bearer(otherId);
        UUID workflowId = createWorkflowId(
                token,
                "Owned",
                "Original description",
                definition("TRIGGER_WEBHOOK", "trigger_1"));
        Map<String, Object> originalWorkflow = workflowRow(workflowId);
        Map<String, Object> originalVersion = versionRow(workflowId, 1);

        mockMvc.perform(put("/api/workflows/{id}", workflowId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(updateBody(
                                "Hacked", null, null, 1, definition("TRIGGER_MANUAL", "trigger_1")))))
                .andExpect(status().isUnauthorized());

        assertError(
                putWorkflow(
                        otherToken,
                        workflowId,
                        updateBody(
                                "Hacked", null, null, 1, definition("TRIGGER_MANUAL", "trigger_1"))),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                putWorkflow(
                        token,
                        UUID.randomUUID(),
                        updateBody(
                                "Onboarding", null, null, 1, definition("TRIGGER_MANUAL", "trigger_1"))),
                404,
                "WORKFLOW_NOT_FOUND");

        MvcResult badId = mockMvc.perform(put("/api/workflows/{id}", "not-a-uuid")
                        .header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(updateBody(
                                "Onboarding", null, null, 1, definition("TRIGGER_MANUAL", "trigger_1")))))
                .andReturn();
        assertValidationFailed(badId, "id");

        MvcResult malformed = mockMvc.perform(put("/api/workflows/{id}", workflowId)
                        .header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Broken\",\"definition\":"))
                .andReturn();
        assertError(malformed, 400, "MALFORMED_JSON");

        assertValidationFailed(
                putWorkflow(
                        token,
                        workflowId,
                        updateBody(
                                "   ", "Ok", "note", 1, definition("TRIGGER_MANUAL", "trigger_1"))),
                "name");
        assertValidationFailed(
                putWorkflow(
                        token,
                        workflowId,
                        updateBody(
                                "x".repeat(151),
                                "Ok",
                                "note",
                                1,
                                definition("TRIGGER_MANUAL", "trigger_1"))),
                "name");
        assertValidationFailed(
                putWorkflow(
                        token,
                        workflowId,
                        updateBody(
                                "Owned",
                                "d".repeat(1001),
                                "note",
                                1,
                                definition("TRIGGER_MANUAL", "trigger_1"))),
                "description");
        assertValidationFailed(
                putWorkflow(
                        token,
                        workflowId,
                        updateBody(
                                "Owned",
                                "Ok",
                                "n".repeat(256),
                                1,
                                definition("TRIGGER_MANUAL", "trigger_1"))),
                "changeNote");
        assertValidationFailed(
                putWorkflow(
                        token,
                        workflowId,
                        updateBody(
                                "Owned", "Ok", "note", null, definition("TRIGGER_MANUAL", "trigger_1"))),
                "baseVersion");
        assertValidationFailed(
                putWorkflow(
                        token,
                        workflowId,
                        updateBody(
                                "Owned", "Ok", "note", 0, definition("TRIGGER_MANUAL", "trigger_1"))),
                "baseVersion");
        assertValidationFailed(
                putWorkflow(token, workflowId, updateBody("Owned", "Ok", "note", 1, null)),
                "definition");
        assertValidationFailed(
                putWorkflow(
                        token,
                        workflowId,
                        updateBody("Owned", "Ok", "note", 1, List.of("not", "an", "object"))),
                "definition");

        MvcResult unknownNodeType = putWorkflow(
                token,
                workflowId,
                updateBody(
                        "Owned", "Ok", "note", 1, definition("ACTION_RUN_SCRIPT", "trigger_1")));
        assertValidationFailed(unknownNodeType, "definition");
        assertThat(parse(unknownNodeType)
                        .path("error")
                        .path("details")
                        .get(0)
                        .path("message")
                        .asText())
                .contains("UNKNOWN_NODE_TYPE");

        Map<String, Object> badShape = new LinkedHashMap<>();
        badShape.put("schemaVersion", 1);
        badShape.put("nodes", "not-an-array");
        assertValidationFailed(
                putWorkflow(token, workflowId, updateBody("Owned", "Ok", "note", 1, badShape)),
                "definition");

        Map<String, Object> badPosition = new LinkedHashMap<>();
        badPosition.put("schemaVersion", 1);
        badPosition.put(
                "nodes",
                List.of(Map.of(
                        "id", "trigger_1",
                        "type", "TRIGGER_MANUAL",
                        "position", "not-an-object",
                        "data", Map.of("label", "Trigger"))));
        assertValidationFailed(
                putWorkflow(token, workflowId, updateBody("Owned", "Ok", "note", 1, badPosition)),
                "definition");

        assertThat(workflowRow(workflowId)).isEqualTo(originalWorkflow);
        assertThat(versionRow(workflowId, 1)).isEqualTo(originalVersion);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_versions WHERE workflow_id = ?",
                        Integer.class,
                        workflowId))
                .isEqualTo(1);

        // Save-time validation stays light: an incomplete single-node draft is accepted.
        Map<String, Object> incompleteDraft = new LinkedHashMap<>();
        incompleteDraft.put("schemaVersion", 1);
        incompleteDraft.put(
                "nodes",
                List.of(Map.of(
                        "id", "log_1",
                        "type", "ACTION_LOG",
                        "position", Map.of("x", 10, "y", 20),
                        "data", Map.of("label", "Log", "config", Map.of("message", "hi")))));
        MvcResult draftResult = putWorkflow(
                token,
                workflowId,
                updateBody(
                        "  Owned Draft  ",
                        "Incomplete but allowed",
                        "Draft save",
                        1,
                        incompleteDraft));
        assertThat(draftResult.getResponse().getStatus()).isEqualTo(200);
        JsonNode draftData = parse(draftResult).path("data");
        assertThat(draftData.path("name").asText()).isEqualTo("Owned Draft");
        assertThat(draftData.path("description").asText()).isEqualTo("Incomplete but allowed");
        assertThat(draftData.path("latestVersion").asInt()).isEqualTo(2);
        assertThat(draftData.has("triggerType")).isFalse();
        assertThat(draftData.has("lastExecutionStatus")).isFalse();

        Map<String, Object> draftVersion = versionRow(workflowId, 2);
        JsonNode draftDefinition = objectMapper.readTree((String) draftVersion.get("definition"));
        assertThat(draftDefinition.path("edges").isArray()).isTrue();
        assertThat(draftDefinition.path("edges")).isEmpty();
        assertThat(draftDefinition.path("nodes")).hasSize(1);
        assertThat(draftDefinition.path("nodes").get(0).path("type").asText()).isEqualTo("ACTION_LOG");
        assertThat(draftDefinition.path("nodes").get(0).path("data").path("config").path("message").asText())
                .isEqualTo("hi");
        assertThat(versionRow(workflowId, 1)).isEqualTo(originalVersion);

        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Owned Draft"))
                .andExpect(jsonPath("$.data.description").value("Incomplete but allowed"))
                .andExpect(jsonPath("$.data.latestVersion").value(2))
                .andExpect(jsonPath("$.data.definition.nodes.length()").value(1))
                .andExpect(jsonPath("$.data.definition.edges.length()").value(0))
                .andExpect(jsonPath("$.data.trigger").doesNotExist());
    }

    @Test
    void update_softDeletedWorkflow_returnsNotFoundWithoutAppendingVersion() throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String token = bearer(ownerId);
        UUID workflowId = createWorkflowId(
                token,
                "Deleted Flow",
                "Old",
                definition("TRIGGER_WEBHOOK", "trigger_1"));
        mockMvc.perform(delete("/api/workflows/{id}", workflowId).header(AUTH, token))
                .andExpect(status().isNoContent());
        Map<String, Object> deletedWorkflow = workflowRow(workflowId);
        Map<String, Object> originalVersion = versionRow(workflowId, 1);

        assertError(
                putWorkflow(
                        token,
                        workflowId,
                        updateBody(
                                "Revived", null, null, 1, definition("TRIGGER_MANUAL", "trigger_1"))),
                404,
                "WORKFLOW_NOT_FOUND");

        assertThat(workflowRow(workflowId)).isEqualTo(deletedWorkflow);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_versions WHERE workflow_id = ?",
                        Integer.class,
                        workflowId))
                .isEqualTo(1);
        assertThat(versionRow(workflowId, 1)).isEqualTo(originalVersion);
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

    private Map<String, Object> definition(String triggerNodeType, String triggerId) {
        Map<String, Object> trigger = new LinkedHashMap<>();
        trigger.put("id", triggerId);
        trigger.put("type", triggerNodeType);
        trigger.put("position", Map.of("x", 60, "y", 140));
        trigger.put("data", Map.of("label", "Trigger", "config", Map.of()));
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("id", "log_1");
        log.put("type", "ACTION_LOG");
        log.put("position", Map.of("x", 300, "y", 140));
        log.put("data", Map.of("label", "Log", "config", Map.of("message", "hi", "level", "INFO")));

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

    private UUID createWorkflowId(
            String token, String name, String description, Map<String, Object> definition) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/workflows")
                        .header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(workflowBody(name, description, definition))))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(parse(result).path("data").path("id").asText());
    }

    private MvcResult postWorkflow(String token, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/api/workflows")
                        .header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(body)))
                .andReturn();
    }

    private MvcResult putWorkflow(String token, UUID workflowId, Map<String, Object> body)
            throws Exception {
        return mockMvc.perform(put("/api/workflows/{id}", workflowId)
                        .header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(body)))
                .andReturn();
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

    private void assertError(MvcResult result, int expectedStatus, String expectedCode) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(expectedStatus);
        JsonNode response = parse(result);
        assertThat(response.path("success").asBoolean()).isFalse();
        JsonNode error = response.path("error");
        assertThat(error.path("code").asText()).isEqualTo(expectedCode);
        assertThat(error.path("traceId").asText()).isNotBlank();
        assertThat(result.getResponse().getContentAsString())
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
        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("Exception")
                .doesNotContain("com.fasterxml");
    }

    private void assertListValidationError(String token, Map<String, String> params, String expectedField)
            throws Exception {
        var request = get("/api/workflows").header(AUTH, token);
        for (Map.Entry<String, String> param : params.entrySet()) {
            request = request.param(param.getKey(), param.getValue());
        }
        MvcResult result = mockMvc.perform(request).andReturn();
        assertValidationFailed(result, expectedField);
    }

    private int countWorkflows() {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM trigrid.workflows", Integer.class);
        return count == null ? 0 : count;
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private JsonNode parse(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
