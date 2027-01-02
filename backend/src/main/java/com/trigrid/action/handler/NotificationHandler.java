package com.trigrid.action.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.notification.Notification;
import com.trigrid.notification.NotificationService;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * {@code ACTION_NOTIFICATION}: creates an in-app notification for the
 * workflow owner. Title/message arrive already expression-resolved by the
 * engine. (Deliberately not in the recovery safe-replay set: replaying after
 * a crash would create a duplicate notification, like email sends.)
 */
@Component
public class NotificationHandler implements ActionHandler {

    public static final String TYPE = "ACTION_NOTIFICATION";

    private final NotificationService notificationService;

    public NotificationHandler(NotificationService notificationService) {
        this.notificationService = Objects.requireNonNull(notificationService, "notificationService");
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
        requireText(config, "title");
        requireText(config, "message");
    }

    @Override
    public ActionResult execute(ActionContext ctx) {
        JsonNode config = ctx.resolvedConfig();
        if (config == null || !config.isObject()
                || !isText(config.get("title")) || !isText(config.get("message"))) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Notification title and message are required.");
        }
        if (ctx.ownerId() == null) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Notification owner is missing.");
        }
        Notification created = notificationService.create(
                ctx.ownerId(), ctx.executionId(), ctx.nodeId(),
                config.get("title").asText(), config.get("message").asText());
        return ActionResult.success(Map.of("notificationId", created.getId().toString()));
    }

    private static void requireText(JsonNode config, String field) throws InvalidNodeConfigException {
        if (!isText(config.get(field))) {
            throw new InvalidNodeConfigException("'" + field + "' is required");
        }
    }

    private static boolean isText(JsonNode node) {
        return node != null && node.isTextual() && !node.asText().isBlank();
    }
}
