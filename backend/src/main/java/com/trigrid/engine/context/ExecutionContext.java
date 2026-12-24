package com.trigrid.engine.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Mutable execution context passed to expression resolution and condition
 * evaluation. The map shape matches 06_WORKFLOW_ENGINE.md §4.2:
 * {@code trigger}, {@code nodes}, {@code execution}, and {@code now}.
 */
public final class ExecutionContext {

    private final Map<String, Object> values;
    private final Map<String, Object> nodeValues;

    @SuppressWarnings("unchecked")
    ExecutionContext(Map<String, Object> values) {
        this.values = Objects.requireNonNull(values, "values");
        Object nodes = values.get("nodes");
        if (!(nodes instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Execution context is missing the nodes map.");
        }
        this.nodeValues = (Map<String, Object>) nodes;
    }

    public Map<String, Object> asMap() {
        return values;
    }

    public void setNow(Instant now) {
        Objects.requireNonNull(now, "now");
        values.put("now", now.toString());
    }

    public void recordNodeOutput(String nodeId, JsonNode output) {
        Objects.requireNonNull(nodeId, "nodeId");
        Map<String, Object> nodeEntry = new LinkedHashMap<>();
        nodeEntry.put(
                "output",
                output == null || output.isMissingNode() ? JsonNodeFactory.instance.nullNode() : output.deepCopy());
        nodeValues.put(nodeId, nodeEntry);
    }
}
