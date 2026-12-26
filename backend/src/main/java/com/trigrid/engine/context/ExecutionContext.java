package com.trigrid.engine.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Mutable execution context passed to expression resolution and condition
 * evaluation. The map shape matches 06_WORKFLOW_ENGINE.md §4.2:
 * {@code trigger}, {@code nodes}, {@code execution}, and {@code now}.
 *
 * <p>Phase 6 adds {@code variables} (workflow-level variables, seeded from
 * definition settings and updated by ACTION_SET_VARIABLE) and {@code loop}
 * (current iteration item/index inside a CONTROL_LOOP body). {@link #fork()}
 * deep-copies the context for parallel branches and loop iterations.</p>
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
        values.putIfAbsent("variables", new LinkedHashMap<String, Object>());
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

    public JsonNode nodeOutput(String nodeId) {
        Object entry = nodeValues.get(nodeId);
        if (entry instanceof Map<?, ?> map) {
            Object output = map.get("output");
            if (output instanceof JsonNode json) {
                return json.deepCopy();
            }
        }
        return JsonNodeFactory.instance.nullNode();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> variables() {
        Object vars = values.get("variables");
        if (vars instanceof Map<?, ?>) {
            return (Map<String, Object>) vars;
        }
        Map<String, Object> created = new LinkedHashMap<>();
        values.put("variables", created);
        return created;
    }

    public void setVariable(String name, JsonNode value) {
        variables().put(
                Objects.requireNonNull(name, "name"),
                value == null || value.isMissingNode() ? JsonNodeFactory.instance.nullNode() : value.deepCopy());
    }

    /** Applies a SET_VARIABLE step output ({@code {"variables": {...}}}) to this context. */
    public void applyVariables(JsonNode variablesObject) {
        if (variablesObject == null || !variablesObject.isObject()) {
            return;
        }
        variablesObject.fields().forEachRemaining(entry -> setVariable(entry.getKey(), entry.getValue()));
    }

    public void setLoop(JsonNode item, int index) {
        Map<String, Object> loop = new LinkedHashMap<>();
        loop.put("item", item == null || item.isMissingNode() ? JsonNodeFactory.instance.nullNode() : item.deepCopy());
        loop.put("index", index);
        values.put("loop", loop);
    }

    public void clearLoop() {
        values.remove("loop");
    }

    /** Deep copy for parallel branches / loop iterations; mutations stay local until merged back. */
    public ExecutionContext fork() {
        return new ExecutionContext(deepCopyMap(values));
    }

    /** Merges node outputs and variables from a finished branch/iteration back into this context. */
    public void mergeFrom(ExecutionContext other) {
        Objects.requireNonNull(other, "other");
        other.nodeValues.forEach((nodeId, entry) -> {
            if (entry instanceof Map<?, ?> map) {
                Map<String, Object> copy = new LinkedHashMap<>();
                map.forEach((k, v) -> copy.put(String.valueOf(k), deepCopyValue(v)));
                nodeValues.put(nodeId, copy);
            }
        });
        variables().putAll(other.variables());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopyMap(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((k, v) -> copy.put(k, deepCopyValue(v)));
        return copy;
    }

    private static Object deepCopyValue(Object value) {
        if (value instanceof JsonNode json) {
            return json.deepCopy();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(String.valueOf(k), deepCopyValue(v)));
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(ExecutionContext::deepCopyValue).toList();
        }
        return value;
    }
}
