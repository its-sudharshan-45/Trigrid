package com.trigrid.engine.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.trigrid.execution.Execution;
import com.trigrid.execution.ExecutionStep;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Rebuilds the trigger/execution/nodes context from the persisted execution
 * row plus successful step outputs, per 06_WORKFLOW_ENGINE.md §4.4.
 */
@Component
public class ExecutionContextFactory {

    public ExecutionContext create(
            Execution execution, UUID ownerId, List<ExecutionStep> successfulSteps, Instant now) {
        Objects.requireNonNull(execution, "execution");
        Objects.requireNonNull(now, "now");

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("trigger", buildTrigger(execution, ownerId, now));
        Map<String, Object> nodes = new LinkedHashMap<>();
        if (successfulSteps != null) {
            for (ExecutionStep step : successfulSteps) {
                if (step == null || step.getNodeId() == null || step.getOutput() == null) {
                    continue;
                }
                Map<String, Object> nodeEntry = new LinkedHashMap<>();
                nodeEntry.put("output", step.getOutput());
                nodes.put(step.getNodeId(), nodeEntry);
            }
        }
        root.put("nodes", nodes);
        root.put("execution", buildExecution(execution));
        root.put("now", now.toString());
        return new ExecutionContext(root);
    }

    private Map<String, Object> buildTrigger(Execution execution, UUID ownerId, Instant now) {
        JsonNode payload = execution.getTriggerPayload();
        Instant receivedAt = execution.getCreatedAt() == null ? now : execution.getCreatedAt();
        Map<String, Object> trigger = new LinkedHashMap<>();
        switch (execution.getTriggerType()) {
            case WEBHOOK -> {
                trigger.put("body", payloadOrEmpty(payload));
                trigger.put("eventId", execution.getIdempotencyKey());
                trigger.put("receivedAt", receivedAt.toString());
                JsonNode metadata = execution.getTriggerMetadata();
                trigger.put("headers", metadataField(metadata, "headers"));
                trigger.put("query", metadataField(metadata, "query"));
                trigger.put("method", metadata == null || metadata.get("method") == null
                        ? "POST"
                        : metadata.get("method").asText());
            }
            case MANUAL -> {
                trigger.put("body", payloadOrEmpty(payload));
                trigger.put("userId", ownerId == null ? null : ownerId.toString());
                trigger.put("receivedAt", receivedAt.toString());
            }
            case SCHEDULE -> {
                trigger.put("scheduledFor", objectField(payload, "scheduledFor"));
                trigger.put("firedAt", objectField(payload, "firedAt"));
            }
            case APP_EVENT -> {
                trigger.put("event", null);
                trigger.put("payload", payloadOrEmpty(payload));
            }
            case RETRY -> trigger.put("body", payloadOrEmpty(payload));
            case SUB_WORKFLOW -> {
                trigger.put("body", payloadOrEmpty(payload));
                trigger.put("userId", ownerId == null ? null : ownerId.toString());
                trigger.put("receivedAt", receivedAt.toString());
            }
        }
        return trigger;
    }

    private static Map<String, Object> buildExecution(Execution execution) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", execution.getId() == null ? null : execution.getId().toString());
        map.put("workflowId", execution.getWorkflowId() == null ? null : execution.getWorkflowId().toString());
        map.put(
                "workflowVersionId",
                execution.getWorkflowVersionId() == null ? null : execution.getWorkflowVersionId().toString());
        map.put("triggerType", execution.getTriggerType() == null ? null : execution.getTriggerType().name());
        map.put("createdAt", execution.getCreatedAt() == null ? null : execution.getCreatedAt().toString());
        map.put("startedAt", execution.getStartedAt() == null ? null : execution.getStartedAt().toString());
        return map;
    }

    private static JsonNode payloadOrEmpty(JsonNode payload) {
        if (payload == null || payload.isNull() || payload.isMissingNode()) {
            return JsonNodeFactory.instance.objectNode();
        }
        return payload.deepCopy();
    }

    private static JsonNode metadataField(JsonNode metadata, String field) {
        if (metadata == null || !metadata.isObject()) {
            return JsonNodeFactory.instance.objectNode();
        }
        JsonNode value = metadata.get(field);
        return value == null || value.isNull() ? JsonNodeFactory.instance.objectNode() : value.deepCopy();
    }

    private static JsonNode objectField(JsonNode payload, String field) {
        if (payload == null || !payload.isObject()) {
            return JsonNodeFactory.instance.nullNode();
        }
        JsonNode value = payload.get(field);
        return value == null ? JsonNodeFactory.instance.nullNode() : value.deepCopy();
    }
}
