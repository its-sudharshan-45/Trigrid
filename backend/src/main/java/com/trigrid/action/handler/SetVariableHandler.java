package com.trigrid.action.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * {@code ACTION_SET_VARIABLE}: evaluates {@code assignments} (already resolved
 * against the execution context by the engine) and publishes them as workflow
 * variables via its step output {@code {"variables": {...}}}. The engine applies
 * the output to the live context and replays it on resume.
 */
@Component
public class SetVariableHandler implements ActionHandler {

    public static final String TYPE = "ACTION_SET_VARIABLE";

    private final ObjectMapper objectMapper;

    public SetVariableHandler(ObjectMapper objectMapper) {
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
        JsonNode assignments = config.get("assignments");
        if (assignments == null || !assignments.isObject() || assignments.isEmpty()) {
            throw new InvalidNodeConfigException("'assignments' must be a non-empty object");
        }
    }

    @Override
    public ActionResult execute(ActionContext ctx) {
        JsonNode assignments = ctx.resolvedConfig() == null ? null : ctx.resolvedConfig().get("assignments");
        if (assignments == null || !assignments.isObject() || assignments.isEmpty()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Set-variable assignments are required.");
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        assignments.fields().forEachRemaining(entry ->
                variables.put(entry.getKey(), objectMapper.convertValue(entry.getValue(), Object.class)));
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("variables", variables);
        return ActionResult.success(output);
    }
}
