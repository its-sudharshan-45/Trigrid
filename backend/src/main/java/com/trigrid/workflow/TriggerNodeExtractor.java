package com.trigrid.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.Optional;

/**
 * Extracts the single trigger node from a workflow definition.
 *
 * <p>Light save-time validation permits incomplete drafts, so zero or multiple
 * trigger nodes simply yield no trigger specification until a valid definition
 * is saved or activated.</p>
 */
final class TriggerNodeExtractor {

    private TriggerNodeExtractor() {}

    static Optional<TriggerNodeSpec> extract(JsonNode definition) {
        if (definition == null || !definition.isObject()) {
            return Optional.empty();
        }
        JsonNode nodes = definition.get("nodes");
        if (nodes == null || !nodes.isArray()) {
            return Optional.empty();
        }
        TriggerNodeSpec found = null;
        for (JsonNode node : nodes) {
            if (node == null || !node.isObject()) {
                continue;
            }
            WorkflowTriggerType type = triggerType(node.get("type"));
            if (type == null) {
                continue;
            }
            if (found != null) {
                return Optional.empty();
            }
            JsonNode idNode = node.get("id");
            if (idNode == null || !idNode.isTextual() || idNode.asText().isBlank()) {
                return Optional.empty();
            }
            found = new TriggerNodeSpec(idNode.asText(), type, copyConfig(node.path("data").path("config")));
        }
        return Optional.ofNullable(found);
    }

    static WorkflowTriggerType triggerType(JsonNode typeNode) {
        if (typeNode == null || !typeNode.isTextual()) {
            return null;
        }
        return switch (typeNode.asText()) {
            case "TRIGGER_WEBHOOK" -> WorkflowTriggerType.WEBHOOK;
            case "TRIGGER_MANUAL" -> WorkflowTriggerType.MANUAL;
            case "TRIGGER_SCHEDULE" -> WorkflowTriggerType.SCHEDULE;
            case "TRIGGER_APP_EVENT" -> WorkflowTriggerType.APP_EVENT;
            default -> null;
        };
    }

    private static JsonNode copyConfig(JsonNode config) {
        if (config == null || !config.isObject()) {
            return JsonNodeFactory.instance.objectNode();
        }
        return config.deepCopy();
    }

    record TriggerNodeSpec(String nodeId, WorkflowTriggerType type, JsonNode config) {}
}
