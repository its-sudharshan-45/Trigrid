package com.trigrid.connector.slack;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.connector.ApplicationConnector;
import com.trigrid.connector.ConnectorConfigSupport;
import com.trigrid.connector.ConnectorOperation;
import com.trigrid.connector.ProviderHttp;
import com.trigrid.oauth.OAuthProvider;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Phase 8: Slack connector. Scopes: channels:read, chat:write (bot token). */
@Component
public class SlackConnector implements ApplicationConnector {

    private static final String LIST_URL = "https://slack.com/api/conversations.list?types=public_channel&limit=100";
    private static final String POST_URL = "https://slack.com/api/chat.postMessage";

    private final ProviderHttp http;

    public SlackConnector(ProviderHttp http) { this.http = http; }

    @Override public OAuthProvider provider() { return OAuthProvider.SLACK; }
    @Override public String displayName() { return "Slack"; }
    @Override public String description() { return "List channels and post messages or notifications to Slack."; }
    @Override public String monogram() { return "SL"; }

    @Override
    public List<ConnectorOperation> operations() {
        return List.of(
            new ConnectorOperation("LIST_CHANNELS", "List channels", "List accessible public channels.", true, List.of()),
            new ConnectorOperation("SEND_MESSAGE", "Send message", "Post a plain-text message to a channel.", false, List.of(
                field("channel", "Channel ID", true, "e.g. C0123456789 (use List channels)"),
                field("text", "Message text (supports {{...}})", true, "Message to post"),
                field("threadTs", "Thread timestamp", false, "Optional thread parent ts"))),
            new ConnectorOperation("SEND_FORMATTED_MESSAGE", "Send formatted message",
                    "Post a Block Kit message (text is the fallback/notification text).", false, List.of(
                field("channel", "Channel ID", true, "e.g. C0123456789"),
                field("text", "Fallback text", true, "Posted when blocks cannot render / used as notification summary"),
                field("blocks", "Blocks (JSON array)", true, "Slack Block Kit blocks as a JSON array"))));
    }

    private static ConnectorOperation.FieldDescriptor field(String n, String l, boolean req, String hint) {
        return new ConnectorOperation.FieldDescriptor(n, l, "text", req, hint);
    }

    @Override
    public ConnectorResult execute(ConnectorContext ctx, JsonNode config) {
        String op = ConnectorConfigSupport.requireText(config, "operation");
        Map<String, String> headers = Map.of(
                "Authorization", "Bearer " + ctx.accessToken(),
                "Content-Type", "application/json");
        return switch (op) {
            case "LIST_CHANNELS" -> {
                ProviderHttp.Call call = http.send("GET", LIST_URL, headers, null);
                http.requireSlackOk(call.body());
                yield new ConnectorResult(outputOf(call.body()), call.method(), call.url(), call.status());
            }
            case "SEND_MESSAGE", "SEND_FORMATTED_MESSAGE" -> {
                ObjectNode body = http.objectMapper().createObjectNode();
                body.put("channel", ConnectorConfigSupport.requireText(config, "channel"));
                body.put("text", ConnectorConfigSupport.requireText(config, "text"));
                String threadTs = ConnectorConfigSupport.optionalText(config, "threadTs", null);
                if (threadTs != null && !threadTs.isBlank()) body.put("thread_ts", threadTs);
                if (op.equals("SEND_FORMATTED_MESSAGE")) {
                    JsonNode blocks = ConnectorConfigSupport.requireNode(config, "blocks");
                    if (!blocks.isArray()) {
                        throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'blocks' must be a JSON array.");
                    }
                    body.set("blocks", blocks);
                }
                ProviderHttp.Call call = http.send("POST", POST_URL, headers, body);
                http.requireSlackOk(call.body());
                yield new ConnectorResult(outputOf(call.body()), call.method(), call.url(), call.status());
            }
            default -> throw new NonRetryableActionException("INVALID_NODE_CONFIG",
                    "'operation' is not supported by Slack connector.");
        };
    }

    private Map<String, Object> outputOf(JsonNode body) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (body != null && body.isObject()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = http.objectMapper().convertValue(body, Map.class);
            out.putAll(m);
        }
        return out;
    }
}
