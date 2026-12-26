package com.trigrid.action.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * {@code ACTION_TRANSFORM}: builds a new object from whitelist operations over
 * already-resolved values. Supported ops: {@code UPPERCASE}, {@code LOWERCASE},
 * {@code TRIM} (string transforms of {@code source}) and template
 * {@code assignments}. No code evaluation; sources are resolved paths/templates.
 */
@Component
public class TransformHandler implements ActionHandler {

    public static final String TYPE = "ACTION_TRANSFORM";
    public static final Set<String> OPERATIONS = Set.of("UPPERCASE", "LOWERCASE", "TRIM");

    private final ObjectMapper objectMapper;

    public TransformHandler(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(JsonNode config) throws InvalidNodeConfigException {
        if (config == null || !config.isObject()) {
            throw new InvalidNodeConfigException("'config' must be an object");
        }
        boolean hasAssignments = config.hasNonNull("assignments");
        boolean hasOperations = config.hasNonNull("operations");
        if (!hasAssignments && !hasOperations) {
            throw new InvalidNodeConfigException("Transform requires 'assignments' or 'operations'");
        }
        if (hasAssignments && !config.get("assignments").isObject()) {
            throw new InvalidNodeConfigException("'assignments' must be an object");
        }
        if (hasOperations) {
            JsonNode ops = config.get("operations");
            if (!ops.isArray() || ops.isEmpty()) {
                throw new InvalidNodeConfigException("'operations' must be a non-empty array");
            }
            for (JsonNode op : ops) {
                String name = op == null || !op.isObject() ? null : op.path("op").asText(null);
                if (name == null || !OPERATIONS.contains(name)) {
                    throw new InvalidNodeConfigException("'op' must be one of " + OPERATIONS);
                }
                if (op.get("target") == null || !op.get("target").isTextual() || op.get("target").asText().isBlank()) {
                    throw new InvalidNodeConfigException("Each operation requires a 'target'");
                }
            }
        }
    }

    @Override
    public ActionResult execute(ActionContext ctx) {
        JsonNode config = ctx.resolvedConfig();
        if (config == null || !config.isObject()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Transform config is missing.");
        }
        Map<String, Object> output = new LinkedHashMap<>();
        JsonNode assignments = config.get("assignments");
        if (assignments != null && assignments.isObject()) {
            assignments.fields().forEachRemaining(entry ->
                    output.put(entry.getKey(), objectMapper.convertValue(entry.getValue(), Object.class)));
        }
        JsonNode ops = config.get("operations");
        if (ops != null && ops.isArray()) {
            for (JsonNode op : ops) {
                String opName = op.path("op").asText("");
                String target = op.path("target").asText("");
                JsonNode source = op.get("source");
                String text = source == null || source.isNull() ? "" : source.isTextual() ? source.asText() : source.toString();
                String transformed = switch (opName) {
                    case "UPPERCASE" -> text.toUpperCase(Locale.ROOT);
                    case "LOWERCASE" -> text.toLowerCase(Locale.ROOT);
                    case "TRIM" -> text.trim();
                    default -> throw new NonRetryableActionException(
                            "INVALID_NODE_CONFIG", "Unsupported transform operation: " + opName);
                };
                output.put(target, transformed);
            }
        }
        if (output.isEmpty()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Transform produced no output fields.");
        }
        return ActionResult.success(output);
    }
}
