package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkflowTriggerTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String TOKEN_HASH = "a".repeat(64);

    @Test
    void constructor_defaultsEmptyConfigUtcTimezoneAndDisabledFlag() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);

        WorkflowTrigger trigger = new WorkflowTrigger(workflow, "trigger_1", WorkflowTriggerType.MANUAL, null);

        assertThat(trigger.getWorkflow()).isSameAs(workflow);
        assertThat(trigger.getNodeId()).isEqualTo("trigger_1");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.MANUAL);
        assertThat(trigger.getConfig().isObject()).isTrue();
        assertThat(trigger.getConfig().isEmpty()).isTrue();
        assertThat(trigger.getTimezone()).isEqualTo("UTC");
        assertThat(trigger.isEnabled()).isFalse();
    }

    @Test
    void updateConfig_copiesJson_soLaterMutationCannotChangeStoredConfig() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        ObjectNode config = JsonNodeFactory.instance.objectNode();
        config.put("channel", "email");

        WorkflowTrigger trigger = new WorkflowTrigger(workflow, "trigger_1", WorkflowTriggerType.WEBHOOK, config);
        config.put("channel", "sms");

        assertThat(trigger.getConfig().path("channel").asText()).isEqualTo("email");

        ObjectNode replacement = JsonNodeFactory.instance.objectNode();
        replacement.put("channel", "webhook");
        trigger.updateConfig(replacement);
        replacement.put("channel", "changed");

        assertThat(trigger.getConfig().path("channel").asText()).isEqualTo("webhook");
    }

    @Test
    void updateSchedule_storesCronNextFireAt_andDefaultsBlankTimezoneToUtc() {
        WorkflowTrigger trigger = manualTrigger();
        Instant nextFireAt = Instant.parse("2026-12-20T00:00:00Z");

        trigger.updateSchedule("0 0 9 * * *", "  ", nextFireAt);

        assertThat(trigger.getCronExpression()).isEqualTo("0 0 9 * * *");
        assertThat(trigger.getTimezone()).isEqualTo("UTC");
        assertThat(trigger.getNextFireAt()).isEqualTo(nextFireAt);
    }

    @Test
    void updateSchedule_allowsNullCronForIntervalSchedule_andClearScheduleResetsColumns() {
        WorkflowTrigger trigger = manualTrigger();

        trigger.updateSchedule(null, "Asia/Kolkata", Instant.parse("2026-12-20T03:30:00Z"));

        assertThat(trigger.getCronExpression()).isNull();
        assertThat(trigger.getTimezone()).isEqualTo("Asia/Kolkata");
        assertThat(trigger.getNextFireAt()).isEqualTo(Instant.parse("2026-12-20T03:30:00Z"));

        trigger.clearSchedule();

        assertThat(trigger.getCronExpression()).isNull();
        assertThat(trigger.getTimezone()).isEqualTo("UTC");
        assertThat(trigger.getNextFireAt()).isNull();
    }

    @Test
    void updateDetails_replacesNodeTypeAndCopiedConfig() {
        WorkflowTrigger trigger = manualTrigger();
        ObjectNode config = JsonNodeFactory.instance.objectNode();
        config.put("cron", "0 0 9 * * *");

        trigger.updateDetails("cron_1", WorkflowTriggerType.SCHEDULE, config);
        config.put("cron", "mutated");

        assertThat(trigger.getNodeId()).isEqualTo("cron_1");
        assertThat(trigger.getType()).isEqualTo(WorkflowTriggerType.SCHEDULE);
        assertThat(trigger.getConfig().path("cron").asText()).isEqualTo("0 0 9 * * *");
    }

    @Test
    void updateWebhookCredentials_storesHashAndEncryptedSecret() {
        WorkflowTrigger trigger = manualTrigger();

        trigger.updateWebhookCredentials(TOKEN_HASH, "encrypted-secret");

        assertThat(trigger.getWebhookTokenHash()).isEqualTo(TOKEN_HASH);
        assertThat(trigger.getWebhookSecretEnc()).isEqualTo("encrypted-secret");
    }

    @Test
    void clearWebhookCredentials_removesHashAndEncryptedSecret() {
        WorkflowTrigger trigger = manualTrigger();
        trigger.updateWebhookCredentials(TOKEN_HASH, "encrypted-secret");

        trigger.clearWebhookCredentials();

        assertThat(trigger.getWebhookTokenHash()).isNull();
        assertThat(trigger.getWebhookSecretEnc()).isNull();
    }

    @Test
    void updateWebhookCredentials_rejectsMissingHash() {
        WorkflowTrigger trigger = manualTrigger();

        assertThatThrownBy(() -> trigger.updateWebhookCredentials(null, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void updateAppEvent_storesEventName_andClearAppEventRemovesIt() {
        WorkflowTrigger trigger = manualTrigger();

        trigger.updateAppEvent("customer.created");

        assertThat(trigger.getEventName()).isEqualTo("customer.created");

        trigger.clearAppEvent();
        assertThat(trigger.getEventName()).isNull();
    }

    @Test
    void enableAndDisable_toggleEnabledFlag() {
        WorkflowTrigger trigger = manualTrigger();

        trigger.enable();
        assertThat(trigger.isEnabled()).isTrue();

        trigger.disable();
        assertThat(trigger.isEnabled()).isFalse();
    }

    @Test
    void recordFiring_updatesLastFiredAndNextFireTimestamps() {
        WorkflowTrigger trigger = manualTrigger();
        Instant firedAt = Instant.parse("2026-12-19T09:00:00Z");
        Instant nextFireAt = Instant.parse("2026-12-20T09:00:00Z");

        trigger.recordFiring(firedAt, nextFireAt);

        assertThat(trigger.getLastFiredAt()).isEqualTo(firedAt);
        assertThat(trigger.getNextFireAt()).isEqualTo(nextFireAt);
    }

    @Test
    void lifecycleCallbacks_populateUtcTimestamps() {
        WorkflowTrigger trigger = manualTrigger();

        trigger.onCreate();

        assertThat(trigger.getCreatedAt()).isNotNull();
        assertThat(trigger.getUpdatedAt()).isNotNull();

        trigger.onUpdate();
        assertThat(trigger.getUpdatedAt()).isNotNull();
    }

    private static WorkflowTrigger manualTrigger() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        return new WorkflowTrigger(
                workflow, "trigger_1", WorkflowTriggerType.MANUAL, JsonNodeFactory.instance.objectNode());
    }
}
