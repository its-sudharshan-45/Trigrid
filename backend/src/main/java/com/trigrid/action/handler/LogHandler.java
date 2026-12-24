package com.trigrid.action.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.execution.ExecutionLogLevel;
import com.trigrid.execution.ExecutionLogService;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Writes a user-configured log line linked to the current execution step. */
@Component
public class LogHandler implements ActionHandler {

    public static final String TYPE = "ACTION_LOG";
    private static final Set<String> LEVELS = Set.of("DEBUG", "INFO", "WARN", "ERROR");

    private final ExecutionLogService logService;

    public LogHandler(ExecutionLogService logService) {
        this.logService = Objects.requireNonNull(logService, "logService");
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
        JsonNode message = config.get("message");
        if (message == null || !message.isTextual() || message.asText().isBlank()) {
            throw new InvalidNodeConfigException("'message' is required");
        }
        JsonNode level = config.get("level");
        if (level != null && !level.isNull()) {
            if (!level.isTextual() || !LEVELS.contains(level.asText())) {
                throw new InvalidNodeConfigException("'level' must be one of DEBUG, ERROR, INFO, WARN");
            }
        }
    }

    @Override
    public ActionResult execute(ActionContext ctx) {
        JsonNode config = ctx.resolvedConfig();
        if (config == null || !config.isObject()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Log config is missing.");
        }
        JsonNode messageNode = config.get("message");
        if (messageNode == null || !messageNode.isTextual() || messageNode.asText().isBlank()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Log message is required.");
        }
        ExecutionLogLevel level = parseLevel(config.get("level"));
        UUID stepId = stepId(ctx);
        ObjectNode metadata = ctx.nodeId() == null ? null : com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        if (metadata != null) {
            metadata.put("nodeId", ctx.nodeId());
        }
        logService.log(ctx.executionId(), stepId, level, messageNode.asText(), metadata);
        return ActionResult.success(Map.of("logged", true));
    }

    private static ExecutionLogLevel parseLevel(JsonNode level) {
        if (level == null || level.isNull()) {
            return ExecutionLogLevel.INFO;
        }
        if (!level.isTextual()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Log level is invalid.");
        }
        return switch (level.asText()) {
            case "DEBUG" -> ExecutionLogLevel.DEBUG;
            case "INFO" -> ExecutionLogLevel.INFO;
            case "WARN" -> ExecutionLogLevel.WARN;
            case "ERROR" -> ExecutionLogLevel.ERROR;
            default -> throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Log level is invalid.");
        };
    }

    private static UUID stepId(ActionContext ctx) {
        if (ctx.metadata() == null) {
            return null;
        }
        Object value = ctx.metadata().get("stepId");
        if (value instanceof UUID uuid) {
            return uuid;
        }
        if (value instanceof String text) {
            try {
                return UUID.fromString(text);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }
}
