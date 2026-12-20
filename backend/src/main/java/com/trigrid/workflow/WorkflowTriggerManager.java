package com.trigrid.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.workflow.TriggerNodeExtractor.TriggerNodeSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Provisions and synchronizes the single trigger row for a workflow.
 *
 * <p>Rows are created with the workflow and kept in sync with the latest saved
 * version while the workflow is inactive. Activation configures the row from the
 * selected version, enables it, and computes its first scheduled fire time.
 * Webhook tokens are generated here; the plaintext is returned once on creation
 * while only the SHA-256 hash is stored on the trigger.</p>
 */
@Component
public class WorkflowTriggerManager {

    private static final int MAX_EVENT_NAME_LENGTH = 80;

    private final WebhookTokenService webhookTokenService;
    private final ScheduleTriggerCalculator scheduleTriggerCalculator;

    public WorkflowTriggerManager(
            WebhookTokenService webhookTokenService,
            ScheduleTriggerCalculator scheduleTriggerCalculator) {
        this.webhookTokenService = Objects.requireNonNull(webhookTokenService, "webhookTokenService");
        this.scheduleTriggerCalculator =
                Objects.requireNonNull(scheduleTriggerCalculator, "scheduleTriggerCalculator");
    }

    public Optional<IssuedWebhook> provisionOnCreate(Workflow workflow, JsonNode definition) {
        Objects.requireNonNull(workflow, "workflow");
        Optional<TriggerNodeSpec> specOptional = TriggerNodeExtractor.extract(definition);
        if (specOptional.isEmpty()) {
            return Optional.empty();
        }
        TriggerNodeSpec spec = specOptional.get();
        WorkflowTrigger trigger =
                new WorkflowTrigger(workflow, spec.nodeId(), spec.type(), spec.config());
        String issuedToken = configure(trigger, spec, false, null);
        workflow.addTrigger(trigger);
        if (issuedToken == null) {
            return Optional.empty();
        }
        return Optional.of(new IssuedWebhook(webhookTokenService.webhookUrl(issuedToken)));
    }

    public void syncForInactiveWorkflow(Workflow workflow, JsonNode definition) {
        Objects.requireNonNull(workflow, "workflow");
        Optional<TriggerNodeSpec> specOptional = TriggerNodeExtractor.extract(definition);
        if (specOptional.isEmpty()) {
            return;
        }
        TriggerNodeSpec spec = specOptional.get();
        WorkflowTrigger trigger = selectOrCreateTrigger(workflow, spec);
        configure(trigger, spec, false, null);
    }

    public void activate(Workflow workflow, JsonNode definition, Instant now) {
        Objects.requireNonNull(workflow, "workflow");
        Objects.requireNonNull(now, "now");
        TriggerNodeSpec spec = TriggerNodeExtractor.extract(definition)
                .orElseThrow(() -> new IllegalStateException(
                        "Activated workflow definition must contain exactly one trigger node."));
        WorkflowTrigger trigger = selectOrCreateTrigger(workflow, spec);
        configure(trigger, spec, true, now);
    }

    public void disableAll(Workflow workflow) {
        Objects.requireNonNull(workflow, "workflow");
        for (WorkflowTrigger trigger : workflow.getTriggers()) {
            trigger.disable();
        }
    }

    public boolean isEnabled(Workflow workflow, WorkflowTriggerType type) {
        if (type == null) {
            return false;
        }
        return workflow.getTriggers().stream()
                .anyMatch(trigger -> trigger.isEnabled() && trigger.getType() == type);
    }

    private WorkflowTrigger selectOrCreateTrigger(Workflow workflow, TriggerNodeSpec spec) {
        List<WorkflowTrigger> existing = new ArrayList<>(workflow.getTriggers());
        if (existing.isEmpty()) {
            WorkflowTrigger created =
                    new WorkflowTrigger(workflow, spec.nodeId(), spec.type(), spec.config());
            workflow.addTrigger(created);
            return created;
        }
        WorkflowTrigger selected = existing.stream()
                .filter(trigger -> trigger.getType() == spec.type())
                .findFirst()
                .orElse(existing.get(0));
        for (WorkflowTrigger trigger : existing) {
            if (trigger != selected) {
                workflow.removeTrigger(trigger);
            }
        }
        return selected;
    }

    private String configure(
            WorkflowTrigger trigger, TriggerNodeSpec spec, boolean enabled, Instant now) {
        WorkflowTriggerType previousType = trigger.getType();
        String previousHash = trigger.getWebhookTokenHash();
        trigger.updateDetails(spec.nodeId(), spec.type(), spec.config());
        String issuedToken = null;
        switch (spec.type()) {
            case WEBHOOK -> {
                trigger.clearSchedule();
                trigger.clearAppEvent();
                boolean preservesToken = previousType == WorkflowTriggerType.WEBHOOK
                        && previousHash != null
                        && !previousHash.isBlank();
                if (!preservesToken) {
                    WebhookTokenService.GeneratedToken generated = webhookTokenService.generate();
                    trigger.updateWebhookCredentials(generated.tokenHash(), null);
                    issuedToken = generated.token();
                }
            }
            case SCHEDULE -> {
                trigger.clearWebhookCredentials();
                trigger.clearAppEvent();
                ScheduleTriggerCalculator.Schedule schedule = scheduleTriggerCalculator.parse(spec.config());
                Instant nextFireAt =
                        enabled ? scheduleTriggerCalculator.firstFireAt(schedule, now) : null;
                trigger.updateSchedule(schedule.cronExpression(), schedule.timezone(), nextFireAt);
            }
            case APP_EVENT -> {
                trigger.clearWebhookCredentials();
                trigger.clearSchedule();
                String eventName = extractEventName(spec.config());
                if (eventName == null) {
                    trigger.clearAppEvent();
                } else {
                    trigger.updateAppEvent(eventName);
                }
            }
            case MANUAL -> {
                trigger.clearWebhookCredentials();
                trigger.clearSchedule();
                trigger.clearAppEvent();
            }
        }
        if (enabled) {
            trigger.enable();
        } else {
            trigger.disable();
        }
        return issuedToken;
    }

    private static String extractEventName(JsonNode config) {
        if (config == null) {
            return null;
        }
        JsonNode value = config.get("eventName");
        if (value == null || !value.isTextual()) {
            return null;
        }
        String eventName = value.asText();
        if (eventName.isBlank() || eventName.length() > MAX_EVENT_NAME_LENGTH) {
            return null;
        }
        return eventName;
    }

    public record IssuedWebhook(String url) {}
}
