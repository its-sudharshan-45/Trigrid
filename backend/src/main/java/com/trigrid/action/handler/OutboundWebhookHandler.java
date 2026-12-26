package com.trigrid.action.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.integration.IntegrationRequestRecord;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Phase 7: sends a workflow event to an external URL (POST/PUT/PATCH/DELETE).
 * Delegates to {@link HttpRequestHandler} so SSRF protection, timeouts,
 * integration auth, retry classification, and request recording are shared.
 * Adds an {@code X-Trigrid-Delivery-Id} header carrying the stable operation
 * key so receivers can deduplicate deliveries.
 */
@Component
public class OutboundWebhookHandler implements ActionHandler {

    public static final String TYPE = "ACTION_OUTBOUND_WEBHOOK";

    private static final Set<String> ALLOWED_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final HttpRequestHandler httpRequestHandler;

    public OutboundWebhookHandler(HttpRequestHandler httpRequestHandler) {
        this.httpRequestHandler = Objects.requireNonNull(httpRequestHandler, "httpRequestHandler");
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(JsonNode config) throws InvalidNodeConfigException {
        httpRequestHandler.validate(config);
        JsonNode method = config.get("method");
        if (method != null && method.isTextual() && !ALLOWED_METHODS.contains(method.asText())) {
            throw new InvalidNodeConfigException(
                    "'method' must be one of POST, PUT, PATCH, DELETE for outbound webhooks");
        }
    }

    @Override
    public ActionResult execute(ActionContext ctx) {
        JsonNode config = ctx.resolvedConfig();
        if (config == null || !config.isObject()) {
            throw new NonRetryableActionException(
                    HttpRequestHandler.INVALID_NODE_CONFIG, "Outbound webhook configuration is missing.");
        }
        ObjectNode copy = (ObjectNode) config.deepCopy();
        JsonNode methodNode = copy.get("method");
        String method = methodNode != null && methodNode.isTextual() ? methodNode.asText() : "POST";
        if (!ALLOWED_METHODS.contains(method)) {
            throw new NonRetryableActionException(
                    HttpRequestHandler.INVALID_NODE_CONFIG,
                    "'method' must be one of POST, PUT, PATCH, DELETE for outbound webhooks.");
        }
        if (methodNode == null) {
            copy.put("method", "POST");
        }
        JsonNode headersNode = copy.get("headers");
        ObjectNode headers = headersNode != null && headersNode.isObject()
                ? (ObjectNode) headersNode
                : copy.objectNode();
        headers.put("X-Trigrid-Delivery-Id", operationKey(ctx));
        copy.set("headers", headers);

        Map<String, Object> metadata = new LinkedHashMap<>();
        if (ctx.metadata() != null) {
            metadata.putAll(ctx.metadata());
        }
        metadata.put("integrationRequestKind", IntegrationRequestRecord.KIND_OUTBOUND_WEBHOOK);
        ActionContext delegated = new ActionContext(
                copy, ctx.executionId(), ctx.nodeId(), ctx.operationKey(), ctx.ownerId(), metadata);
        return httpRequestHandler.execute(delegated);
    }

    private static String operationKey(ActionContext ctx) {
        String key = ctx.operationKey();
        if (key == null || key.isBlank()) {
            key = ctx.executionId() + ":" + ctx.nodeId();
        }
        return key.length() > 255 ? key.substring(0, 255) : key;
    }
}
