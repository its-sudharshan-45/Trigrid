package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.trigrid.config.TrigridProperties;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkflowTriggerManagerTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant NOW = Instant.parse("2026-12-19T10:15:30Z");
    private static final String BASE_URL = "https://api.trigrid.test";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private WorkflowTriggerManager manager;

    @BeforeEach
    void setUp() {
        manager = new WorkflowTriggerManager(
                new WebhookTokenService(
                        new SecureRandom(),
                        new TrigridProperties("inprocess", BASE_URL, null, null, null, null, null)),
                new ScheduleTriggerCalculator());
    }

    @Test
    void provisionOnCreate_webhook_generatesHashedTokenDisabledTriggerAndReturnsOneTimeUrl() throws Exception {
        Workflow workflow = newWorkflow();
        JsonNode definition = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "hook_1",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "label": "Hook", "config": { "requireSignature": true } }
                    }
                  ]
                }
                """);

        Optional<WorkflowTriggerManager.IssuedWebhook> issued = manager.provisionOnCreate(workflow, definition);

        assertThat(issued).isPresent();
        String urlPrefix = BASE_URL + "/api/webhooks/";
        assertThat(issued.get().url()).startsWith(urlPrefix);
        String token = issued.get().url().substring(urlPrefix.length());
        assertThat(token).matches("trg_[A-Za-z0-9_-]{43}");

        assertThat(workflow.getTriggers()).hasSize(1);
        WorkflowTrigger trigger = workflow.getTriggers().get(0);
        assertThat(trigger.getWorkflow()).isSameAs(workflow);
        assertThat(trigger.getNodeId()).isEqualTo("hook_1");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.getConfig().path("requireSignature").asBoolean()).isTrue();
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(WebhookTokenService.hash(token)).hasSize(64);
        assertThat(trigger.getWebhookSecretEnc()).isNull();
        assertThat(trigger.isEnabled()).isFalse();
        assertThat(trigger.getCronExpression()).isNull();
        assertThat(trigger.getEventName()).isNull();
        assertThat(trigger.getNextFireAt()).isNull();
    }

    @Test
    void provisionOnCreate_schedule_setsScheduleMetadataWithoutWebhookToken() throws Exception {
        Workflow workflow = newWorkflow();
        JsonNode definition = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "cron_1",
                      "type": "TRIGGER_SCHEDULE",
                      "data": {
                        "label": "Daily",
                        "config": { "cron": "0 0 9 * * *", "timezone": "Asia/Kolkata" }
                      }
                    }
                  ]
                }
                """);

        Optional<WorkflowTriggerManager.IssuedWebhook> issued = manager.provisionOnCreate(workflow, definition);

        assertThat(issued).isEmpty();
        assertThat(workflow.getTriggers()).hasSize(1);
        WorkflowTrigger trigger = workflow.getTriggers().get(0);
        assertThat(trigger.getNodeId()).isEqualTo("cron_1");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.SCHEDULE);
        assertThat(trigger.getCronExpression()).isEqualTo("0 0 9 * * *");
        assertThat(trigger.getTimezone()).isEqualTo("Asia/Kolkata");
        assertThat(trigger.getNextFireAt()).isNull();
        assertThat(trigger.getWebhookTokenHash()).isNull();
        assertThat(trigger.getEventName()).isNull();
        assertThat(trigger.isEnabled()).isFalse();
    }

    @Test
    void provisionOnCreate_appEventAndManual_setTypeSpecificMetadata() throws Exception {
        Workflow appEventWorkflow = newWorkflow();
        JsonNode appEventDefinition = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "event_1",
                      "type": "TRIGGER_APP_EVENT",
                      "data": { "label": "Event", "config": { "eventName": "USER_REGISTERED" } }
                    }
                  ]
                }
                """);

        assertThat(manager.provisionOnCreate(appEventWorkflow, appEventDefinition)).isEmpty();
        WorkflowTrigger appEventTrigger = appEventWorkflow.getTriggers().get(0);
        assertThat(appEventTrigger.getType()).isEqualTo(WorkflowTriggerType.APP_EVENT);
        assertThat(appEventTrigger.getEventName()).isEqualTo("USER_REGISTERED");
        assertThat(appEventTrigger.getWebhookTokenHash()).isNull();
        assertThat(appEventTrigger.getCronExpression()).isNull();
        assertThat(appEventTrigger.isEnabled()).isFalse();

        Workflow manualWorkflow = newWorkflow();
        JsonNode manualDefinition = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "manual_1", "type": "TRIGGER_MANUAL", "data": { "config": {} } }
                  ]
                }
                """);

        assertThat(manager.provisionOnCreate(manualWorkflow, manualDefinition)).isEmpty();
        WorkflowTrigger manualTrigger = manualWorkflow.getTriggers().get(0);
        assertThat(manualTrigger.getType()).isEqualTo(WorkflowTriggerType.MANUAL);
        assertThat(manualTrigger.getEventName()).isNull();
        assertThat(manualTrigger.getWebhookTokenHash()).isNull();
        assertThat(manualTrigger.getCronExpression()).isNull();
        assertThat(manualTrigger.getNextFireAt()).isNull();
        assertThat(manualTrigger.isEnabled()).isFalse();
    }

    @Test
    void provisionOnCreate_zeroOrMultipleTriggerNodes_provisionsNothing() throws Exception {
        Workflow noTriggerWorkflow = newWorkflow();
        JsonNode noTriggerDefinition = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "log_1", "type": "ACTION_LOG", "data": { "config": { "message": "hi" } } }
                  ]
                }
                """);
        assertThat(manager.provisionOnCreate(noTriggerWorkflow, noTriggerDefinition)).isEmpty();
        assertThat(noTriggerWorkflow.getTriggers()).isEmpty();

        Workflow multipleTriggerWorkflow = newWorkflow();
        JsonNode multipleTriggerDefinition = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "hook_1", "type": "TRIGGER_WEBHOOK", "data": { "config": {} } },
                    { "id": "manual_1", "type": "TRIGGER_MANUAL", "data": { "config": {} } }
                  ]
                }
                """);
        assertThat(manager.provisionOnCreate(multipleTriggerWorkflow, multipleTriggerDefinition))
                .isEmpty();
        assertThat(multipleTriggerWorkflow.getTriggers()).isEmpty();
    }

    @Test
    void syncForInactiveWorkflow_updatesExistingTriggerAndPreservesWebhookTokenHash()
            throws Exception {
        Workflow workflow = newWorkflow();
        manager.provisionOnCreate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "hook_1",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "config": { "requireSignature": true } }
                    }
                  ]
                }
                """));
        WorkflowTrigger trigger = workflow.getTriggers().get(0);
        String originalHash = trigger.getWebhookTokenHash();
        trigger.updateWebhookCredentials(originalHash, "encrypted-secret");

        manager.syncForInactiveWorkflow(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "hook_2",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "config": { "requireSignature": false } }
                    }
                  ]
                }
                """));

        assertThat(workflow.getTriggers()).containsExactly(trigger);
        assertThat(trigger.getNodeId()).isEqualTo("hook_2");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.getConfig().path("requireSignature").asBoolean()).isFalse();
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(originalHash);
        assertThat(trigger.getWebhookSecretEnc()).isEqualTo("encrypted-secret");
        assertThat(trigger.isEnabled()).isFalse();
    }

    @Test
    void syncForInactiveWorkflow_switchingTypes_clearsAndRepopulatesColumns() throws Exception {
        Workflow workflow = newWorkflow();
        manager.provisionOnCreate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "hook_1", "type": "TRIGGER_WEBHOOK", "data": { "config": {} } }
                  ]
                }
                """));
        WorkflowTrigger trigger = workflow.getTriggers().get(0);
        String originalHash = trigger.getWebhookTokenHash();
        trigger.updateWebhookCredentials(originalHash, "encrypted-secret");

        manager.syncForInactiveWorkflow(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "cron_1",
                      "type": "TRIGGER_SCHEDULE",
                      "data": { "config": { "intervalSeconds": 300, "timezone": "Europe/London" } }
                    }
                  ]
                }
                """));
        assertThat(workflow.getTriggers()).containsExactly(trigger);
        assertThat(trigger.getNodeId()).isEqualTo("cron_1");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.SCHEDULE);
        assertThat(trigger.getWebhookTokenHash()).isNull();
        assertThat(trigger.getWebhookSecretEnc()).isNull();
        assertThat(trigger.getCronExpression()).isNull();
        assertThat(trigger.getTimezone()).isEqualTo("Europe/London");
        assertThat(trigger.getNextFireAt()).isNull();
        assertThat(trigger.getEventName()).isNull();
        assertThat(trigger.isEnabled()).isFalse();

        manager.syncForInactiveWorkflow(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "event_1",
                      "type": "TRIGGER_APP_EVENT",
                      "data": { "config": { "eventName": "USER_REGISTERED" } }
                    }
                  ]
                }
                """));
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.APP_EVENT);
        assertThat(trigger.getNodeId()).isEqualTo("event_1");
        assertThat(trigger.getEventName()).isEqualTo("USER_REGISTERED");
        assertThat(trigger.getCronExpression()).isNull();
        assertThat(trigger.getTimezone()).isEqualTo("UTC");
        assertThat(trigger.getNextFireAt()).isNull();
        assertThat(trigger.getWebhookTokenHash()).isNull();
        assertThat(trigger.isEnabled()).isFalse();

        manager.syncForInactiveWorkflow(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "manual_1", "type": "TRIGGER_MANUAL", "data": { "config": {} } }
                  ]
                }
                """));
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.MANUAL);
        assertThat(trigger.getEventName()).isNull();
        assertThat(trigger.getCronExpression()).isNull();
        assertThat(trigger.getWebhookTokenHash()).isNull();
        assertThat(trigger.isEnabled()).isFalse();

        manager.syncForInactiveWorkflow(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "hook_2", "type": "TRIGGER_WEBHOOK", "data": { "config": {} } }
                  ]
                }
                """));
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.getNodeId()).isEqualTo("hook_2");
        assertThat(trigger.getWebhookTokenHash()).isNotNull().hasSize(64).isNotEqualTo(originalHash);
        assertThat(trigger.getWebhookTokenHash()).matches("[0-9a-f]{64}");
        assertThat(trigger.getWebhookSecretEnc()).isNull();
        assertThat(trigger.getEventName()).isNull();
        assertThat(trigger.getCronExpression()).isNull();
        assertThat(trigger.isEnabled()).isFalse();
    }

    @Test
    void syncForInactiveWorkflow_createsTriggerWhenNoneExists() throws Exception {
        Workflow workflow = newWorkflow();

        manager.syncForInactiveWorkflow(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "hook_1", "type": "TRIGGER_WEBHOOK", "data": { "config": {} } }
                  ]
                }
                """));

        assertThat(workflow.getTriggers()).hasSize(1);
        WorkflowTrigger trigger = workflow.getTriggers().get(0);
        assertThat(trigger.getNodeId()).isEqualTo("hook_1");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.getWebhookTokenHash()).matches("[0-9a-f]{64}");
        assertThat(trigger.isEnabled()).isFalse();
    }

    @Test
    void syncForInactiveWorkflow_missingOrMultipleTriggers_keepsExistingTriggerUntouched()
            throws Exception {
        Workflow workflow = newWorkflow();
        manager.provisionOnCreate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "hook_1",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "config": { "requireSignature": true } }
                    }
                  ]
                }
                """));
        WorkflowTrigger trigger = workflow.getTriggers().get(0);
        String originalHash = trigger.getWebhookTokenHash();

        manager.syncForInactiveWorkflow(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "log_1", "type": "ACTION_LOG", "data": { "config": { "message": "hi" } } }
                  ]
                }
                """));
        assertThat(workflow.getTriggers()).containsExactly(trigger);
        assertThat(trigger.getNodeId()).isEqualTo("hook_1");
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(originalHash);

        manager.syncForInactiveWorkflow(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "hook_1", "type": "TRIGGER_WEBHOOK", "data": { "config": {} } },
                    { "id": "manual_1", "type": "TRIGGER_MANUAL", "data": { "config": {} } }
                  ]
                }
                """));
        assertThat(workflow.getTriggers()).containsExactly(trigger);
        assertThat(trigger.getNodeId()).isEqualTo("hook_1");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(originalHash);
        assertThat(trigger.getConfig().path("requireSignature").asBoolean()).isTrue();
        assertThat(trigger.isEnabled()).isFalse();
    }

    @Test
    void activate_webhook_enablesTriggerAndPreservesExistingHash() throws Exception {
        Workflow workflow = newWorkflow();
        manager.provisionOnCreate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "hook_1",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "config": { "requireSignature": true } }
                    }
                  ]
                }
                """));
        WorkflowTrigger trigger = workflow.getTriggers().get(0);
        String originalHash = trigger.getWebhookTokenHash();

        manager.activate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "hook_2",
                      "type": "TRIGGER_WEBHOOK",
                      "data": { "config": { "requireSignature": false } }
                    }
                  ]
                }
                """), NOW);

        assertThat(workflow.getTriggers()).containsExactly(trigger);
        assertThat(trigger.getNodeId()).isEqualTo("hook_2");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.getConfig().path("requireSignature").asBoolean()).isFalse();
        assertThat(trigger.getWebhookTokenHash()).isEqualTo(originalHash);
        assertThat(trigger.isEnabled()).isTrue();
        assertThat(trigger.getNextFireAt()).isNull();
    }

    @Test
    void activate_createsEnabledWebhookTriggerWhenNoneWasProvisioned() throws Exception {
        Workflow workflow = newWorkflow();

        manager.activate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "hook_1", "type": "TRIGGER_WEBHOOK", "data": { "config": {} } }
                  ]
                }
                """), NOW);

        assertThat(workflow.getTriggers()).hasSize(1);
        WorkflowTrigger trigger = workflow.getTriggers().get(0);
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(trigger.getWebhookTokenHash()).matches("[0-9a-f]{64}");
        assertThat(trigger.isEnabled()).isTrue();
    }

    @Test
    void activate_schedule_enablesTriggerAndComputesFirstFireAtForCronAndInterval()
            throws Exception {
        Workflow cronWorkflow = newWorkflow();
        manager.activate(cronWorkflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "cron_1",
                      "type": "TRIGGER_SCHEDULE",
                      "data": {
                        "config": { "cron": "0 0 9 * * *", "timezone": "Asia/Kolkata" }
                      }
                    }
                  ]
                }
                """), NOW);
        WorkflowTrigger cronTrigger = cronWorkflow.getTriggers().get(0);
        assertThat(cronTrigger.getType()).isEqualTo(WorkflowTriggerType.SCHEDULE);
        assertThat(cronTrigger.getCronExpression()).isEqualTo("0 0 9 * * *");
        assertThat(cronTrigger.getTimezone()).isEqualTo("Asia/Kolkata");
        assertThat(cronTrigger.getNextFireAt()).isEqualTo(Instant.parse("2026-12-20T03:30:00Z"));
        assertThat(cronTrigger.getWebhookTokenHash()).isNull();
        assertThat(cronTrigger.isEnabled()).isTrue();

        Workflow intervalWorkflow = newWorkflow();
        manager.activate(intervalWorkflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "interval_1",
                      "type": "TRIGGER_SCHEDULE",
                      "data": { "config": { "intervalSeconds": 900 } }
                    }
                  ]
                }
                """), NOW);
        WorkflowTrigger intervalTrigger = intervalWorkflow.getTriggers().get(0);
        assertThat(intervalTrigger.getCronExpression()).isNull();
        assertThat(intervalTrigger.getTimezone()).isEqualTo("UTC");
        assertThat(intervalTrigger.getNextFireAt()).isEqualTo(Instant.parse("2026-12-19T10:30:30Z"));
        assertThat(intervalTrigger.isEnabled()).isTrue();
    }

    @Test
    void activate_switchingFromWebhookToSchedule_clearsHashAndEnablesSchedule() throws Exception {
        Workflow workflow = newWorkflow();
        manager.provisionOnCreate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "hook_1", "type": "TRIGGER_WEBHOOK", "data": { "config": {} } }
                  ]
                }
                """));
        WorkflowTrigger trigger = workflow.getTriggers().get(0);
        trigger.updateWebhookCredentials(trigger.getWebhookTokenHash(), "encrypted-secret");

        manager.activate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "cron_1",
                      "type": "TRIGGER_SCHEDULE",
                      "data": { "config": { "cron": "0 0 9 * * *", "timezone": "UTC" } }
                    }
                  ]
                }
                """), NOW);

        assertThat(workflow.getTriggers()).containsExactly(trigger);
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.SCHEDULE);
        assertThat(trigger.getNodeId()).isEqualTo("cron_1");
        assertThat(trigger.getWebhookTokenHash()).isNull();
        assertThat(trigger.getWebhookSecretEnc()).isNull();
        assertThat(trigger.getCronExpression()).isEqualTo("0 0 9 * * *");
        assertThat(trigger.getNextFireAt()).isEqualTo(Instant.parse("2026-12-20T09:00:00Z"));
        assertThat(trigger.isEnabled()).isTrue();
    }

    @Test
    void activate_appEventAndManual_enableTriggerAndMaintainMetadata() throws Exception {
        Workflow appEventWorkflow = newWorkflow();
        manager.activate(appEventWorkflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "event_1",
                      "type": "TRIGGER_APP_EVENT",
                      "data": { "config": { "eventName": "USER_REGISTERED" } }
                    }
                  ]
                }
                """), NOW);
        WorkflowTrigger appEventTrigger = appEventWorkflow.getTriggers().get(0);
        assertThat(appEventTrigger.getType()).isEqualTo(WorkflowTriggerType.APP_EVENT);
        assertThat(appEventTrigger.getEventName()).isEqualTo("USER_REGISTERED");
        assertThat(appEventTrigger.getWebhookTokenHash()).isNull();
        assertThat(appEventTrigger.getNextFireAt()).isNull();
        assertThat(appEventTrigger.isEnabled()).isTrue();

        Workflow manualWorkflow = newWorkflow();
        manager.activate(manualWorkflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "manual_1", "type": "TRIGGER_MANUAL", "data": { "config": {} } }
                  ]
                }
                """), NOW);
        WorkflowTrigger manualTrigger = manualWorkflow.getTriggers().get(0);
        assertThat(manualTrigger.getType()).isEqualTo(WorkflowTriggerType.MANUAL);
        assertThat(manualTrigger.getEventName()).isNull();
        assertThat(manualTrigger.getNextFireAt()).isNull();
        assertThat(manualTrigger.isEnabled()).isTrue();
    }

    @Test
    void activate_prunesExtraTriggers_preferringExistingTriggerOfMatchingType() throws Exception {
        Workflow workflow = newWorkflow();
        WorkflowTrigger manual = new WorkflowTrigger(
                workflow, "manual_0", WorkflowTriggerType.MANUAL, JsonNodeFactory.instance.objectNode());
        WorkflowTrigger webhook = new WorkflowTrigger(
                workflow, "hook_0", WorkflowTriggerType.WEBHOOK, JsonNodeFactory.instance.objectNode());
        String hash = "a".repeat(64);
        webhook.updateWebhookCredentials(hash, null);
        workflow.addTrigger(manual);
        workflow.addTrigger(webhook);

        manager.activate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "hook_1", "type": "TRIGGER_WEBHOOK", "data": { "config": {} } }
                  ]
                }
                """), NOW);

        assertThat(workflow.getTriggers()).containsExactly(webhook);
        assertThat(webhook.getNodeId()).isEqualTo("hook_1");
        assertThat(webhook.getWebhookTokenHash()).isEqualTo(hash);
        assertThat(webhook.isEnabled()).isTrue();
    }

    @Test
    void activate_definitionWithoutUniqueTrigger_throwsBeforeMutatingWorkflow() throws Exception {
        for (String definitionJson : new String[] {
                "{\"nodes\":[{\"id\":\"log_1\",\"type\":\"ACTION_LOG\",\"data\":{\"config\":{}}}]}",
                "{\"nodes\":[{\"id\":\"hook_1\",\"type\":\"TRIGGER_WEBHOOK\"},"
                        + "{\"id\":\"manual_1\",\"type\":\"TRIGGER_MANUAL\"}]}",
                "{}"
        }) {
            Workflow workflow = newWorkflow();

            assertThatThrownBy(() -> manager.activate(workflow, objectMapper.readTree(definitionJson), NOW))
                    .as(definitionJson)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("exactly one trigger node");
            assertThat(workflow.getTriggers()).isEmpty();
        }
    }

    @Test
    void disableAll_disablesEveryTrigger_andLeavesScheduleTimestampUnchanged() throws Exception {
        Workflow workflow = newWorkflow();
        manager.activate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    {
                      "id": "cron_1",
                      "type": "TRIGGER_SCHEDULE",
                      "data": { "config": { "cron": "0 0 9 * * *", "timezone": "UTC" } }
                    }
                  ]
                }
                """), NOW);
        WorkflowTrigger first = workflow.getTriggers().get(0);
        WorkflowTrigger extra = new WorkflowTrigger(
                workflow, "manual_1", WorkflowTriggerType.MANUAL, JsonNodeFactory.instance.objectNode());
        extra.enable();
        workflow.addTrigger(extra);
        Instant scheduled = first.getNextFireAt();

        manager.disableAll(workflow);

        assertThat(first.isEnabled()).isFalse();
        assertThat(extra.isEnabled()).isFalse();
        assertThat(first.getNextFireAt()).isEqualTo(scheduled);
    }

    @Test
    void isEnabled_matchesOnlyEnabledTriggersOfRequestedType() throws Exception {
        Workflow workflow = newWorkflow();
        manager.activate(workflow, objectMapper.readTree("""
                {
                  "nodes": [
                    { "id": "manual_1", "type": "TRIGGER_MANUAL", "data": { "config": {} } }
                  ]
                }
                """), NOW);

        assertThat(manager.isEnabled(workflow, WorkflowTriggerType.MANUAL)).isTrue();
        assertThat(manager.isEnabled(workflow, WorkflowTriggerType.WEBHOOK)).isFalse();
        assertThat(manager.isEnabled(workflow, WorkflowTriggerType.SCHEDULE)).isFalse();
        assertThat(manager.isEnabled(workflow, WorkflowTriggerType.APP_EVENT)).isFalse();
        assertThat(manager.isEnabled(workflow, null)).isFalse();

        workflow.getTriggers().get(0).disable();
        assertThat(manager.isEnabled(workflow, WorkflowTriggerType.MANUAL)).isFalse();
    }

    private static Workflow newWorkflow() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        workflow.onCreate();
        return workflow;
    }
}
