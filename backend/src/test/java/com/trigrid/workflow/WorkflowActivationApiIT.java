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
import java.time.ZoneId;
import java.time.ZonedDateTime;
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
import org.springframework.scheduling.support.CronExpression;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end HTTP, persistence, validation, and ownership tests for workflow
 * activation/deactivation, trigger provisioning/synchronization, and hashed
 * webhook token storage.
 */
class WorkflowActivationApiIT extends IntegrationTestBase {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;
    private static final String WEBHOOK_URL_PREFIX = "http://localhost:8080/api/webhooks/";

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
    void activate_webhookDraft_enablesTrigger_returnsContract_andDoesNotLeakTokenInOtherResponses()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        JsonNode created = createWorkflow(
                auth,
                "Webhook Flow",
                definitionWithActionConfig(
                        "TRIGGER_WEBHOOK",
                        "hook_1",
                        Map.of("requireSignature", true),
                        validLogConfig()));
        UUID workflowId = UUID.fromString(created.path("id").asText());
        String webhookUrl = created.path("webhook").path("url").asText();
        String webhookToken = webhookUrl.substring(WEBHOOK_URL_PREFIX.length());
        String hash = WebhookTokenService.hash(webhookToken);

        assertThat(webhookUrl).isEqualTo(WEBHOOK_URL_PREFIX + webhookToken);
        assertThat(created.path("webhook").path("tokenShownOnce").asBoolean()).isTrue();
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(false);
        assertThat(triggerRow(workflowId).get("webhook_token_hash")).isEqualTo(hash);

        MvcResult activateResult = mockMvc.perform(
                        post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.data.id").value(workflowId.toString()))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1))
                .andExpect(jsonPath("$.data.webhook").doesNotExist())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andReturn();
        String activateBody = activateResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(activateBody).doesNotContain(webhookToken).doesNotContain(hash);

        Map<String, Object> workflowRow = workflowRow(workflowId);
        assertThat(workflowRow.get("status")).isEqualTo("ACTIVE");
        assertThat(workflowRow.get("active_version_id")).isEqualTo(versionId(workflowId, 1));
        assertThat(workflowRow.get("latest_version")).isEqualTo(1);
        assertThat(workflowRow.get("deleted_at")).isNull();

        Map<String, Object> triggerRow = triggerRow(workflowId);
        assertThat(triggerRow.get("node_id")).isEqualTo("hook_1");
        assertThat(triggerRow.get("type")).isEqualTo("WEBHOOK");
        assertThat(triggerRow.get("enabled")).isEqualTo(true);
        assertThat(triggerRow.get("webhook_token_hash")).isEqualTo(hash);
        // Phase 7: requireSignature activation provisions an encrypted HMAC secret.
        assertThat(triggerRow.get("webhook_secret_enc")).isNotNull();
        String issuedSecret = objectMapper.readTree(activateBody).path("data").path("webhookSecret").asText(null);
        assertThat(issuedSecret).isNotBlank();
        assertThat(activateBody).doesNotContain((String) triggerRow.get("webhook_secret_enc"));
        assertThat(triggerRow.get("cron_expression")).isNull();
        assertThat(triggerRow.get("event_name")).isNull();
        assertThat(triggerRow.get("next_fire_at")).isNull();
        assertThat(triggerRow.get("last_fired_at")).isNull();
        JsonNode storedConfig = objectMapper.readTree((String) triggerRow.get("config"));
        assertThat(storedConfig.path("requireSignature").asBoolean()).isTrue();
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        MvcResult getResult = mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1))
                .andExpect(jsonPath("$.data.trigger.type").value("WEBHOOK"))
                .andExpect(jsonPath("$.data.trigger.enabled").value(true))
                .andReturn();
        String getBody = getResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(getBody).doesNotContain(webhookToken).doesNotContain(hash);
        assertThat(getBody).doesNotContain(issuedSecret);

        MvcResult listResult = mockMvc.perform(get("/api/workflows").header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].triggerType").value("WEBHOOK"))
                .andReturn();
        assertThat(listResult.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain(webhookToken)
                .doesNotContain(hash);
    }

    @Test
    void activateChooseVersion_deactivate_reactivateLatest_reflectsActiveVersionAndTriggerState()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        JsonNode created = createWorkflow(
                auth, "Versioned Flow", definition("TRIGGER_MANUAL", "manual_1", Map.of()));
        UUID workflowId = UUID.fromString(created.path("id").asText());
        UUID version1Id = versionId(workflowId, 1);

        Map<String, Object> scheduleDefinition = definition(
                "TRIGGER_SCHEDULE",
                "cron_1",
                Map.of("cron", "0 0 9 * * *", "timezone", "Asia/Kolkata"));
        MvcResult updateResult = putWorkflow(
                auth,
                workflowId,
                updateBody("Versioned Flow", "Version 2", "schedule version", 1, scheduleDefinition));
        assertThat(updateResult.getResponse().getStatus()).isEqualTo(200);
        assertThat(parse(updateResult).path("data").path("latestVersion").asInt()).isEqualTo(2);
        assertThat(triggerRow(workflowId).get("type")).isEqualTo("SCHEDULE");
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(false);
        assertThat(triggerRow(workflowId).get("cron_expression")).isEqualTo("0 0 9 * * *");
        assertThat(triggerRow(workflowId).get("timezone")).isEqualTo("Asia/Kolkata");
        UUID version2Id = versionId(workflowId, 2);

        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(workflowId.toString()))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1));
        assertThat(workflowRow(workflowId).get("active_version_id")).isEqualTo(version1Id);
        Map<String, Object> manualTrigger = triggerRow(workflowId);
        assertThat(manualTrigger.get("node_id")).isEqualTo("manual_1");
        assertThat(manualTrigger.get("type")).isEqualTo("MANUAL");
        assertThat(manualTrigger.get("enabled")).isEqualTo(true);
        assertThat(manualTrigger.get("cron_expression")).isNull();
        assertThat(manualTrigger.get("timezone")).isEqualTo("UTC");
        assertThat(manualTrigger.get("next_fire_at")).isNull();
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.latestVersion").value(2))
                .andExpect(jsonPath("$.data.activeVersion").value(1))
                .andExpect(jsonPath("$.data.definition.nodes[0].id").value("manual_1"))
                .andExpect(jsonPath("$.data.definition.nodes[0].type").value("TRIGGER_MANUAL"))
                .andExpect(jsonPath("$.data.trigger.type").value("MANUAL"))
                .andExpect(jsonPath("$.data.trigger.enabled").value(true));

        mockMvc.perform(post("/api/workflows/{id}/deactivate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(workflowId.toString()))
                .andExpect(jsonPath("$.data.status").value("INACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1));
        assertThat(workflowRow(workflowId).get("status")).isEqualTo("INACTIVE");
        assertThat(workflowRow(workflowId).get("active_version_id")).isEqualTo(version1Id);
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(false);

        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(2));
        assertThat(workflowRow(workflowId).get("active_version_id")).isEqualTo(version2Id);
        Map<String, Object> scheduleTrigger = triggerRow(workflowId);
        assertThat(scheduleTrigger.get("node_id")).isEqualTo("cron_1");
        assertThat(scheduleTrigger.get("type")).isEqualTo("SCHEDULE");
        assertThat(scheduleTrigger.get("enabled")).isEqualTo(true);
        assertThat(scheduleTrigger.get("cron_expression")).isEqualTo("0 0 9 * * *");
        assertThat(scheduleTrigger.get("timezone")).isEqualTo("Asia/Kolkata");
        assertThat(scheduleTrigger.get("webhook_token_hash")).isNull();
        assertThat(scheduleTrigger.get("next_fire_at")).isNotNull();
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(2))
                .andExpect(jsonPath("$.data.definition.nodes[0].id").value("cron_1"))
                .andExpect(jsonPath("$.data.trigger.type").value("SCHEDULE"))
                .andExpect(jsonPath("$.data.trigger.enabled").value(true));
    }

    @Test
    void activate_scheduleTriggers_persistsCronAndIntervalNextFireAt_andDeactivationDisablesThem()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        CronExpression cron = CronExpression.parse("0 */5 * * * *");
        ZoneId kolkata = ZoneId.of("Asia/Kolkata");

        UUID cronWorkflowId = UUID.fromString(createWorkflow(
                        auth,
                        "Cron Flow",
                        definition(
                                "TRIGGER_SCHEDULE",
                                "cron_1",
                                Map.of("cron", "0 */5 * * * *", "timezone", "Asia/Kolkata")))
                .path("id")
                .asText());
        Instant beforeCron = Instant.now().minusSeconds(2);
        mockMvc.perform(post("/api/workflows/{id}/activate", cronWorkflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        Instant afterCron = Instant.now().plusSeconds(2);

        Map<String, Object> cronTrigger = triggerRow(cronWorkflowId);
        assertThat(cronTrigger.get("type")).isEqualTo("SCHEDULE");
        assertThat(cronTrigger.get("enabled")).isEqualTo(true);
        assertThat(cronTrigger.get("cron_expression")).isEqualTo("0 */5 * * * *");
        assertThat(cronTrigger.get("timezone")).isEqualTo("Asia/Kolkata");
        assertThat(cronTrigger.get("webhook_token_hash")).isNull();
        Instant cronNextFire = nextFireAt(cronWorkflowId);
        ZonedDateTime earliest = cron.next(beforeCron.atZone(kolkata));
        ZonedDateTime latest = cron.next(afterCron.atZone(kolkata));
        assertThat(cronNextFire)
                .isAfterOrEqualTo(earliest.toInstant())
                .isBeforeOrEqualTo(latest.toInstant());

        mockMvc.perform(post("/api/workflows/{id}/deactivate", cronWorkflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INACTIVE"));
        assertThat(triggerRow(cronWorkflowId).get("enabled")).isEqualTo(false);
        assertThat(nextFireAt(cronWorkflowId)).isEqualTo(cronNextFire);
        mockMvc.perform(get("/api/workflows/{id}", cronWorkflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INACTIVE"))
                .andExpect(jsonPath("$.data.trigger.type").value("SCHEDULE"))
                .andExpect(jsonPath("$.data.trigger.enabled").value(false));

        UUID intervalWorkflowId = UUID.fromString(createWorkflow(
                        auth,
                        "Interval Flow",
                        definition(
                                "TRIGGER_SCHEDULE",
                                "interval_1",
                                Map.of("intervalSeconds", 900)))
                .path("id")
                .asText());
        Instant beforeInterval = Instant.now();
        mockMvc.perform(post("/api/workflows/{id}/activate", intervalWorkflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        Instant afterInterval = Instant.now();

        Map<String, Object> intervalTrigger = triggerRow(intervalWorkflowId);
        assertThat(intervalTrigger.get("cron_expression")).isNull();
        assertThat(intervalTrigger.get("timezone")).isEqualTo("UTC");
        assertThat(intervalTrigger.get("enabled")).isEqualTo(true);
        Instant intervalNextFire = nextFireAt(intervalWorkflowId);
        assertThat(intervalNextFire)
                .isAfterOrEqualTo(beforeInterval.plusSeconds(900))
                .isBeforeOrEqualTo(afterInterval.plusSeconds(900));

        mockMvc.perform(post("/api/workflows/{id}/deactivate", intervalWorkflowId).header(AUTH, auth))
                .andExpect(status().isOk());
        assertThat(triggerRow(intervalWorkflowId).get("enabled")).isEqualTo(false);
        assertThat(nextFireAt(intervalWorkflowId)).isEqualTo(intervalNextFire);

        mockMvc.perform(post("/api/workflows/{id}/activate", intervalWorkflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        assertThat(triggerRow(intervalWorkflowId).get("enabled")).isEqualTo(true);
        assertThat(nextFireAt(intervalWorkflowId)).isAfterOrEqualTo(intervalNextFire);
    }

    @Test
    void activate_invalidLatestVersion_returns422WithDetails_andLeavesDraftUnchanged_canActivateValidVersion()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        JsonNode created = createWorkflow(
                auth,
                "Validation Flow",
                definition("TRIGGER_WEBHOOK", "hook_1", Map.of()));
        UUID workflowId = UUID.fromString(created.path("id").asText());
        String webhookToken = created.path("webhook").path("url").asText().substring(WEBHOOK_URL_PREFIX.length());
        String hash = WebhookTokenService.hash(webhookToken);

        // Light save-time validation accepts a draft whose log action is missing required config.
        Map<String, Object> invalidDefinition = definitionWithActionConfig(
                "TRIGGER_WEBHOOK", "hook_1", Map.of(), Map.of());
        MvcResult updateResult = putWorkflow(
                auth,
                workflowId,
                updateBody("Validation Flow", "Broken v2", "missing log message", 1, invalidDefinition));
        assertThat(updateResult.getResponse().getStatus()).isEqualTo(200);
        assertThat(parse(updateResult).path("data").path("latestVersion").asInt()).isEqualTo(2);

        MvcResult activateResult = mockMvc.perform(
                        post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("WORKFLOW_INVALID"))
                .andExpect(jsonPath("$.error.message").value("Workflow definition failed validation."))
                .andExpect(jsonPath("$.error.traceId").isNotEmpty())
                .andReturn();
        String errorBody = activateResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(errorBody)
                .doesNotContain("Exception")
                .doesNotContain("SQL")
                .doesNotContain(webhookToken)
                .doesNotContain(hash);

        JsonNode details = parse(activateResult).path("error").path("details");
        assertThat(details.isArray()).isTrue();
        List<String> detailNodeIds = new ArrayList<>();
        boolean foundLogMessageError = false;
        for (JsonNode detail : details) {
            detailNodeIds.add(detail.path("nodeId").asText());
            if ("log_1".equals(detail.path("nodeId").asText())
                    && "MISSING_FIELD".equals(detail.path("code").asText())
                    && detail.path("message").asText().contains("'message' is required")) {
                foundLogMessageError = true;
            }
        }
        assertThat(foundLogMessageError).as("details=%s", details).isTrue();
        assertThat(detailNodeIds).contains("log_1");

        Map<String, Object> workflowRow = workflowRow(workflowId);
        assertThat(workflowRow.get("status")).isEqualTo("DRAFT");
        assertThat(workflowRow.get("latest_version")).isEqualTo(2);
        assertThat(workflowRow.get("active_version_id")).isNull();
        Map<String, Object> triggerRow = triggerRow(workflowId);
        assertThat(triggerRow.get("enabled")).isEqualTo(false);
        assertThat(triggerRow.get("webhook_token_hash")).isEqualTo(hash);
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1));
        assertThat(workflowRow(workflowId).get("active_version_id")).isEqualTo(versionId(workflowId, 1));
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(true);
        assertThat(triggerRow(workflowId).get("webhook_token_hash")).isEqualTo(hash);
        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1))
                .andExpect(jsonPath("$.data.latestVersion").value(2))
                .andExpect(jsonPath("$.data.definition.nodes[1].data.config.message").value("hi"))
                .andExpect(jsonPath("$.data.trigger.enabled").value(true));
    }

    @Test
    void activateAndDeactivate_enforceOwnership_auth_andRequestValidation_withoutStateChanges()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID otherId = insertUser("other@example.com");
        String auth = bearer(ownerId);
        String otherAuth = bearer(otherId);
        UUID workflowId = UUID.fromString(createWorkflow(
                        auth, "Owned Flow", definition("TRIGGER_WEBHOOK", "hook_1", Map.of()))
                .path("id")
                .asText());
        String hash = triggerRow(workflowId).get("webhook_token_hash").toString();

        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/workflows/{id}/deactivate", workflowId))
                .andExpect(status().isUnauthorized());

        assertError(
                mockMvc.perform(post("/api/workflows/{id}/activate", workflowId).header(AUTH, otherAuth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/activate", UUID.randomUUID()).header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/deactivate", workflowId).header(AUTH, otherAuth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/deactivate", UUID.randomUUID()).header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/activate", workflowId)
                                .header(AUTH, auth)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"version\":2}"))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");

        MvcResult zeroVersion = mockMvc.perform(post("/api/workflows/{id}/activate", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0}"))
                .andReturn();
        assertValidationFailed(zeroVersion, "version");

        MvcResult malformed = mockMvc.perform(post("/api/workflows/{id}/activate", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":"))
                .andReturn();
        assertError(malformed, 400, "MALFORMED_JSON");

        MvcResult nonNumericVersion = mockMvc.perform(post("/api/workflows/{id}/activate", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"not-a-number\"}"))
                .andReturn();
        assertError(nonNumericVersion, 400, "MALFORMED_JSON");

        MvcResult badId = mockMvc.perform(post("/api/workflows/{id}/activate", "not-a-uuid")
                        .header(AUTH, auth))
                .andReturn();
        assertValidationFailed(badId, "id");

        assertThat(workflowRow(workflowId).get("status")).isEqualTo("DRAFT");
        assertThat(workflowRow(workflowId).get("active_version_id")).isNull();
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(false);
        assertThat(triggerRow(workflowId).get("webhook_token_hash")).isEqualTo(hash);
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        UUID deletedWorkflowId = UUID.fromString(createWorkflow(
                        auth, "Deleted Flow", definition("TRIGGER_MANUAL", "manual_1", Map.of()))
                .path("id")
                .asText());
        mockMvc.perform(delete("/api/workflows/{id}", deletedWorkflowId).header(AUTH, auth))
                .andExpect(status().isNoContent());
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/activate", deletedWorkflowId).header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertError(
                mockMvc.perform(post("/api/workflows/{id}/deactivate", deletedWorkflowId).header(AUTH, auth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertThat(workflowRow(deletedWorkflowId).get("deleted_at")).isNotNull();
        assertThat(workflowRow(deletedWorkflowId).get("active_version_id")).isNull();
        assertThat(triggerRow(deletedWorkflowId).get("enabled")).isEqualTo(false);
    }

    @Test
    void deactivate_setsInactive_disablesTrigger_retainsActiveVersionAndToken_andIsIdempotent()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        UUID otherId = insertUser("other@example.com");
        String auth = bearer(ownerId);
        String otherAuth = bearer(otherId);
        JsonNode created = createWorkflow(
                auth, "Deactivation Flow", definition("TRIGGER_WEBHOOK", "hook_1", Map.of()));
        UUID workflowId = UUID.fromString(created.path("id").asText());
        String webhookToken = created.path("webhook").path("url").asText().substring(WEBHOOK_URL_PREFIX.length());
        String hash = WebhookTokenService.hash(webhookToken);
        UUID version1Id = versionId(workflowId, 1);

        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(true);

        assertError(
                mockMvc.perform(post("/api/workflows/{id}/deactivate", workflowId).header(AUTH, otherAuth))
                        .andReturn(),
                404,
                "WORKFLOW_NOT_FOUND");
        assertThat(workflowRow(workflowId).get("status")).isEqualTo("ACTIVE");
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(true);

        MvcResult deactivateResult = mockMvc.perform(
                        post("/api/workflows/{id}/deactivate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.data.id").value(workflowId.toString()))
                .andExpect(jsonPath("$.data.status").value("INACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1))
                .andReturn();
        assertThat(deactivateResult.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain(webhookToken)
                .doesNotContain(hash);

        Map<String, Object> workflowRow = workflowRow(workflowId);
        assertThat(workflowRow.get("status")).isEqualTo("INACTIVE");
        assertThat(workflowRow.get("active_version_id")).isEqualTo(version1Id);
        assertThat(workflowRow.get("latest_version")).isEqualTo(1);
        Map<String, Object> triggerRow = triggerRow(workflowId);
        assertThat(triggerRow.get("enabled")).isEqualTo(false);
        assertThat(triggerRow.get("type")).isEqualTo("WEBHOOK");
        assertThat(triggerRow.get("webhook_token_hash")).isEqualTo(hash);
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        mockMvc.perform(get("/api/workflows/{id}", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1))
                .andExpect(jsonPath("$.data.trigger.type").value("WEBHOOK"))
                .andExpect(jsonPath("$.data.trigger.enabled").value(false));

        mockMvc.perform(post("/api/workflows/{id}/deactivate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(1));
        assertThat(workflowRow(workflowId).get("active_version_id")).isEqualTo(version1Id);
        assertThat(triggerRow(workflowId).get("enabled")).isEqualTo(false);
    }

    @Test
    void webhookToken_onlyHashPersisted_andInactiveUpdatesSyncTriggerWhilePreservingOrRotatingHash()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);
        JsonNode created = createWorkflow(
                auth,
                "Token Flow",
                definitionWithActionConfig(
                        "TRIGGER_WEBHOOK",
                        "hook_1",
                        Map.of("requireSignature", true),
                        validLogConfig()));
        UUID workflowId = UUID.fromString(created.path("id").asText());
        String webhookUrl = created.path("webhook").path("url").asText();
        String webhookToken = webhookUrl.substring(WEBHOOK_URL_PREFIX.length());
        String originalHash = WebhookTokenService.hash(webhookToken);

        Map<String, Object> initialTrigger = triggerRow(workflowId);
        assertThat(initialTrigger.get("webhook_token_hash")).isEqualTo(originalHash);
        assertThat(initialTrigger.get("webhook_token_hash")).isNotEqualTo(webhookToken);
        assertThat(initialTrigger.get("enabled")).isEqualTo(false);
        assertThat(objectMapper.readTree((String) initialTrigger.get("config"))
                        .path("requireSignature")
                        .asBoolean())
                .isTrue();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trigrid.workflow_triggers WHERE webhook_token_hash = ?",
                        Integer.class,
                        webhookToken))
                .isZero();

        // Inactive update with another webhook node syncs metadata and keeps the existing hash.
        Map<String, Object> v2Definition = definitionWithActionConfig(
                "TRIGGER_WEBHOOK",
                "hook_2",
                Map.of("requireSignature", false),
                validLogConfig());
        MvcResult v2Result = putWorkflow(
                auth,
                workflowId,
                updateBody("Token Flow", "v2", "adjust webhook", 1, v2Definition));
        assertThat(v2Result.getResponse().getStatus()).isEqualTo(200);
        assertThat(parse(v2Result).path("data").path("triggerType").asText()).isEqualTo("WEBHOOK");
        assertThat(v2Result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain(webhookToken)
                .doesNotContain(originalHash);
        Map<String, Object> afterV2 = triggerRow(workflowId);
        assertThat(afterV2.get("node_id")).isEqualTo("hook_2");
        assertThat(afterV2.get("type")).isEqualTo("WEBHOOK");
        assertThat(afterV2.get("enabled")).isEqualTo(false);
        assertThat(afterV2.get("webhook_token_hash")).isEqualTo(originalHash);
        assertThat(objectMapper.readTree((String) afterV2.get("config"))
                        .path("requireSignature")
                        .asBoolean())
                .isFalse();
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        // Switching to MANUAL clears webhook credentials and schedule/app-event columns.
        MvcResult v3Result = putWorkflow(
                auth,
                workflowId,
                updateBody(
                        "Token Flow",
                        "v3",
                        "manual",
                        2,
                        definition("TRIGGER_MANUAL", "manual_1", Map.of())));
        assertThat(v3Result.getResponse().getStatus()).isEqualTo(200);
        Map<String, Object> afterV3 = triggerRow(workflowId);
        assertThat(afterV3.get("node_id")).isEqualTo("manual_1");
        assertThat(afterV3.get("type")).isEqualTo("MANUAL");
        assertThat(afterV3.get("webhook_token_hash")).isNull();
        assertThat(afterV3.get("webhook_secret_enc")).isNull();
        assertThat(afterV3.get("cron_expression")).isNull();
        assertThat(afterV3.get("event_name")).isNull();
        assertThat(afterV3.get("enabled")).isEqualTo(false);
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        // Switching back to WEBHOOK silently provisions a fresh hash; plaintext is never returned.
        MvcResult v4Result = putWorkflow(
                auth,
                workflowId,
                updateBody(
                        "Token Flow",
                        "v4",
                        "webhook again",
                        3,
                        definition("TRIGGER_WEBHOOK", "hook_3", Map.of())));
        assertThat(v4Result.getResponse().getStatus()).isEqualTo(200);
        String v4Body = v4Result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> afterV4 = triggerRow(workflowId);
        String rotatedHash = (String) afterV4.get("webhook_token_hash");
        assertThat(afterV4.get("node_id")).isEqualTo("hook_3");
        assertThat(afterV4.get("type")).isEqualTo("WEBHOOK");
        assertThat(afterV4.get("enabled")).isEqualTo(false);
        assertThat(rotatedHash).matches("[0-9a-f]{64}").isNotEqualTo(originalHash);
        assertThat(v4Body).doesNotContain("trg_").doesNotContain(rotatedHash);

        // An incomplete draft save leaves the existing trigger metadata in place.
        Map<String, Object> incompleteDraft = new LinkedHashMap<>();
        incompleteDraft.put("schemaVersion", 1);
        incompleteDraft.put(
                "nodes",
                List.of(Map.of(
                        "id", "log_1",
                        "type", "ACTION_LOG",
                        "position", Map.of("x", 10, "y", 20),
                        "data", Map.of("label", "Log", "config", Map.of("message", "hi")))));
        MvcResult v5Result = putWorkflow(
                auth,
                workflowId,
                updateBody("Token Flow", null, "incomplete", 4, incompleteDraft));
        assertThat(v5Result.getResponse().getStatus()).isEqualTo(200);
        assertThat(parse(v5Result).path("data").has("triggerType")).isFalse();
        Map<String, Object> afterV5 = triggerRow(workflowId);
        assertThat(afterV5.get("node_id")).isEqualTo("hook_3");
        assertThat(afterV5.get("type")).isEqualTo("WEBHOOK");
        assertThat(afterV5.get("webhook_token_hash")).isEqualTo(rotatedHash);
        assertThat(afterV5.get("enabled")).isEqualTo(false);
        assertThat(triggerCount(workflowId)).isEqualTo(1);

        // Saving a valid webhook version keeps the rotated hash; activation enables it without exposing the hash.
        MvcResult v6Result = putWorkflow(
                auth,
                workflowId,
                updateBody(
                        "Token Flow",
                        "v6",
                        "valid again",
                        5,
                        definition("TRIGGER_WEBHOOK", "hook_4", Map.of())));
        assertThat(v6Result.getResponse().getStatus()).isEqualTo(200);
        mockMvc.perform(post("/api/workflows/{id}/activate", workflowId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.activeVersion").value(6));
        Map<String, Object> activeTrigger = triggerRow(workflowId);
        assertThat(activeTrigger.get("node_id")).isEqualTo("hook_4");
        assertThat(activeTrigger.get("webhook_token_hash")).isEqualTo(rotatedHash);
        assertThat(activeTrigger.get("enabled")).isEqualTo(true);
        assertThat(triggerCount(workflowId)).isEqualTo(1);
    }

    @Test
    void create_provisionsTypeSpecificTriggerRows_andSkipsIncompleteOrMultipleTriggerDrafts()
            throws Exception {
        UUID ownerId = insertUser("owner@example.com");
        String auth = bearer(ownerId);

        JsonNode scheduleCreated = createWorkflow(
                auth,
                "Schedule Draft",
                definition(
                        "TRIGGER_SCHEDULE",
                        "cron_1",
                        Map.of("cron", "0 0 9 * * *", "timezone", "Asia/Kolkata")));
        UUID scheduleId = UUID.fromString(scheduleCreated.path("id").asText());
        assertThat(scheduleCreated.has("webhook")).isFalse();
        Map<String, Object> scheduleTrigger = triggerRow(scheduleId);
        assertThat(scheduleTrigger.get("node_id")).isEqualTo("cron_1");
        assertThat(scheduleTrigger.get("type")).isEqualTo("SCHEDULE");
        assertThat(scheduleTrigger.get("cron_expression")).isEqualTo("0 0 9 * * *");
        assertThat(scheduleTrigger.get("timezone")).isEqualTo("Asia/Kolkata");
        assertThat(scheduleTrigger.get("next_fire_at")).isNull();
        assertThat(scheduleTrigger.get("webhook_token_hash")).isNull();
        assertThat(scheduleTrigger.get("event_name")).isNull();
        assertThat(scheduleTrigger.get("enabled")).isEqualTo(false);

        JsonNode appEventCreated = createWorkflow(
                auth,
                "App Event Draft",
                definition("TRIGGER_APP_EVENT", "event_1", Map.of("eventName", "USER_REGISTERED")));
        UUID appEventId = UUID.fromString(appEventCreated.path("id").asText());
        assertThat(appEventCreated.has("webhook")).isFalse();
        Map<String, Object> appEventTrigger = triggerRow(appEventId);
        assertThat(appEventTrigger.get("node_id")).isEqualTo("event_1");
        assertThat(appEventTrigger.get("type")).isEqualTo("APP_EVENT");
        assertThat(appEventTrigger.get("event_name")).isEqualTo("USER_REGISTERED");
        assertThat(appEventTrigger.get("cron_expression")).isNull();
        assertThat(appEventTrigger.get("next_fire_at")).isNull();
        assertThat(appEventTrigger.get("webhook_token_hash")).isNull();
        assertThat(appEventTrigger.get("enabled")).isEqualTo(false);

        JsonNode manualCreated = createWorkflow(
                auth, "Manual Draft", definition("TRIGGER_MANUAL", "manual_1", Map.of()));
        UUID manualId = UUID.fromString(manualCreated.path("id").asText());
        assertThat(manualCreated.has("webhook")).isFalse();
        Map<String, Object> manualTrigger = triggerRow(manualId);
        assertThat(manualTrigger.get("node_id")).isEqualTo("manual_1");
        assertThat(manualTrigger.get("type")).isEqualTo("MANUAL");
        assertThat(manualTrigger.get("event_name")).isNull();
        assertThat(manualTrigger.get("cron_expression")).isNull();
        assertThat(manualTrigger.get("next_fire_at")).isNull();
        assertThat(manualTrigger.get("webhook_token_hash")).isNull();
        assertThat(manualTrigger.get("enabled")).isEqualTo(false);

        Map<String, Object> incompleteDraft = new LinkedHashMap<>();
        incompleteDraft.put("schemaVersion", 1);
        incompleteDraft.put(
                "nodes",
                List.of(Map.of(
                        "id", "log_1",
                        "type", "ACTION_LOG",
                        "position", Map.of("x", 10, "y", 20),
                        "data", Map.of("label", "Log", "config", Map.of("message", "hi")))));
        JsonNode incompleteCreated = createWorkflow(auth, "Incomplete Draft", incompleteDraft);
        UUID incompleteId = UUID.fromString(incompleteCreated.path("id").asText());
        assertThat(incompleteCreated.has("webhook")).isFalse();
        assertThat(triggerCount(incompleteId)).isZero();

        Map<String, Object> multipleTriggersDraft = new LinkedHashMap<>();
        multipleTriggersDraft.put("schemaVersion", 1);
        multipleTriggersDraft.put(
                "nodes",
                List.of(
                        Map.of(
                                "id", "hook_1",
                                "type", "TRIGGER_WEBHOOK",
                                "position", Map.of("x", 10, "y", 20),
                                "data", Map.of("label", "Hook", "config", Map.of())),
                        Map.of(
                                "id", "manual_1",
                                "type", "TRIGGER_MANUAL",
                                "position", Map.of("x", 10, "y", 120),
                                "data", Map.of("label", "Manual", "config", Map.of()))));
        multipleTriggersDraft.put("edges", List.of());
        JsonNode multipleCreated = createWorkflow(auth, "Multiple Trigger Draft", multipleTriggersDraft);
        UUID multipleId = UUID.fromString(multipleCreated.path("id").asText());
        assertThat(multipleCreated.has("webhook")).isFalse();
        assertThat(triggerCount(multipleId)).isZero();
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

    private Map<String, Object> definition(
            String triggerNodeType, String triggerId, Map<String, Object> triggerConfig) {
        return definitionWithActionConfig(triggerNodeType, triggerId, triggerConfig, validLogConfig());
    }

    private Map<String, Object> definitionWithActionConfig(
            String triggerNodeType,
            String triggerId,
            Map<String, Object> triggerConfig,
            Map<String, Object> logConfig) {
        Map<String, Object> trigger = new LinkedHashMap<>();
        trigger.put("id", triggerId);
        trigger.put("type", triggerNodeType);
        trigger.put("position", Map.of("x", 60, "y", 140));
        trigger.put("data", Map.of("label", "Trigger", "config", triggerConfig));
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("id", "log_1");
        log.put("type", "ACTION_LOG");
        log.put("position", Map.of("x", 300, "y", 140));
        log.put("data", Map.of("label", "Log", "config", logConfig));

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

    private static Map<String, Object> validLogConfig() {
        return Map.of("message", "hi", "level", "INFO");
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

    private MvcResult putWorkflow(String auth, UUID workflowId, Map<String, Object> body)
            throws Exception {
        return mockMvc.perform(put("/api/workflows/{id}", workflowId)
                        .header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(body)))
                .andReturn();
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
                "SELECT id, owner_id, name, status, latest_version, active_version_id, deleted_at "
                        + "FROM trigrid.workflows WHERE id = ?",
                workflowId);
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

    private UUID versionId(UUID workflowId, int versionNumber) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.workflow_versions WHERE workflow_id = ? AND version_number = ?",
                UUID.class,
                workflowId,
                versionNumber);
    }

    private Instant nextFireAt(UUID workflowId) {
        Timestamp timestamp = jdbcTemplate.queryForObject(
                "SELECT next_fire_at FROM trigrid.workflow_triggers WHERE workflow_id = ?",
                Timestamp.class,
                workflowId);
        return timestamp == null ? null : timestamp.toInstant();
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
                .doesNotContain("Exception");
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private JsonNode parse(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
