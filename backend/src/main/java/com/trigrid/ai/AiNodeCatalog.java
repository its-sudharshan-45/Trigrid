package com.trigrid.ai;

import com.trigrid.common.validation.NodeSpecRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase 9: static per-type configuration field spec for the supported node
 * types. Types and connector operations come from {@link NodeSpecRegistry}
 * and the live connector registry at catalog-build time; the field lists
 * mirror the backend {@code NodeConfigValidator} required/allowed fields and
 * are used both to prompt the AI and to sanitize its output.
 */
final class AiNodeCatalog {

    record NodeSpec(String type, String category, List<String> allowedFields, List<String> requiredFields,
                    String notes) {}

    private static final Map<String, NodeSpec> SPECS = new LinkedHashMap<>();

    static {
        add(new NodeSpec("TRIGGER_WEBHOOK", "trigger",
                List.of("requireSignature", "dedupeIdenticalBodiesSeconds"), List.of(),
                "Config may be empty."));
        add(new NodeSpec("TRIGGER_MANUAL", "trigger", List.of(), List.of(), "Config must be {}."));
        add(new NodeSpec("TRIGGER_SCHEDULE", "trigger",
                List.of("cron", "intervalSeconds", "timezone"), List.of(),
                "Exactly one of cron or intervalSeconds is required; intervalSeconds >= 60. "
                        + "cron uses Spring 6-field format, e.g. '0 0 9 * * *'."));
        add(new NodeSpec("TRIGGER_APP_EVENT", "trigger",
                List.of("eventName"), List.of("eventName"),
                "eventName must be one of " + NodeSpecRegistry.SUPPORTED_APP_EVENTS + "."));
        add(new NodeSpec("CONDITION", "condition",
                List.of("logic", "rules"), List.of("logic", "rules"),
                "logic is AND or OR. Each rule: {left, operator, right?}; operator in "
                        + "EQUALS, NOT_EQUALS, GREATER_THAN, LESS_THAN, CONTAINS, IS_EMPTY, IS_NOT_EMPTY. "
                        + "right is required except for IS_EMPTY/IS_NOT_EMPTY. Edges from a CONDITION "
                        + "must set sourceHandle 'true' or 'false'."));
        add(new NodeSpec("ACTION_SEND_EMAIL", "action",
                List.of("integrationId", "to", "subject", "body", "cc"),
                List.of("integrationId", "to", "subject", "body"),
                "integrationId must be an id from the user's integrations list, or '' when none fits."));
        add(new NodeSpec("ACTION_HTTP_REQUEST", "action",
                List.of("method", "url", "headers", "query", "body", "integrationId", "timeoutMs"),
                List.of("method", "url"), "method is GET/POST/PUT/PATCH/DELETE."));
        add(new NodeSpec("ACTION_OUTBOUND_WEBHOOK", "action",
                List.of("method", "url", "headers", "query", "body", "integrationId", "timeoutMs"),
                List.of("url"), "method is POST/PUT/PATCH/DELETE (default POST when omitted)."));
        add(new NodeSpec("ACTION_DATABASE", "action",
                List.of("operation", "collection", "key", "fields"),
                List.of("operation", "collection", "key"),
                "operation is READ/UPSERT/DELETE; collection matches [a-z0-9_-]{1,80}; fields is a "
                        + "required object for UPSERT."));
        add(new NodeSpec("ACTION_NOTIFICATION", "action",
                List.of("title", "message"), List.of("title", "message"), "In-app notification."));
        add(new NodeSpec("ACTION_DELAY", "action",
                List.of("durationSeconds"), List.of("durationSeconds"),
                "durationSeconds must be between 1 and 3600. For longer waits, chain several "
                        + "ACTION_DELAY nodes (e.g. 24 hours = 24 chained 3600-second delays)."));
        add(new NodeSpec("ACTION_LOG", "action",
                List.of("message", "level"), List.of("message"), "level is DEBUG/INFO/WARN/ERROR."));
        add(new NodeSpec("CONTROL_PARALLEL", "control",
                List.of("failurePolicy"), List.of(),
                "Must have at least 2 outgoing branch edges (max 8). failurePolicy is COLLECT or FAIL_FAST."));
        add(new NodeSpec("CONTROL_JOIN", "control", List.of(), List.of(),
                "Merge point for parallel branches; the only node allowed multiple incoming edges. "
                        + "Must have at least 1 incoming edge."));
        add(new NodeSpec("CONTROL_LOOP", "control",
                List.of("source", "maxIterations"), List.of("source"),
                "source is an expression resolving to an array, e.g. {{trigger.body.items}}. Max 1000 "
                        + "iterations. Exactly one outgoing edge with sourceHandle 'body', at most one "
                        + "with sourceHandle 'done'."));
        add(new NodeSpec("ACTION_SET_VARIABLE", "action",
                List.of("assignments"), List.of("assignments"),
                "assignments is a non-empty object of literal or {{...}} template values."));
        add(new NodeSpec("ACTION_TRANSFORM", "action",
                List.of("assignments", "operations"), List.of(),
                "At least one of assignments (object) or operations (non-empty array of "
                        + "{op: UPPERCASE|LOWERCASE|TRIM, source, target}) is required."));
        add(new NodeSpec("ACTION_SUB_WORKFLOW", "action",
                List.of("workflowId", "input"), List.of("workflowId"),
                "workflowId must be an id from the user's workflows list, or '' when none fits."));
        add(new NodeSpec("ACTION_GOOGLE_SHEETS", "connector",
                List.of("operation", "connectedAccountId", "spreadsheetId", "range", "title", "values"),
                List.of("operation", "connectedAccountId"),
                "Operations: " + NodeSpecRegistry.GOOGLE_SHEETS_OPERATIONS
                        + ". connectedAccountId must be a Google connected-account id from the list, or ''."));
        add(new NodeSpec("ACTION_SLACK", "connector",
                List.of("operation", "connectedAccountId", "channel", "text", "threadTs", "blocks"),
                List.of("operation", "connectedAccountId"),
                "Operations: " + NodeSpecRegistry.SLACK_OPERATIONS
                        + ". connectedAccountId must be a Slack connected-account id from the list, or ''."));
        add(new NodeSpec("ACTION_GITHUB", "connector",
                List.of("operation", "connectedAccountId", "repo", "title", "body", "labels", "issueNumber"),
                List.of("operation", "connectedAccountId"),
                "Operations: " + NodeSpecRegistry.GITHUB_OPERATIONS
                        + ". connectedAccountId must be a GitHub connected-account id from the list, or ''."));
    }

    private AiNodeCatalog() {}

    private static void add(NodeSpec spec) {
        SPECS.put(spec.type(), spec);
    }

    static boolean isSupported(String type) {
        return type != null && SPECS.containsKey(type);
    }

    static NodeSpec spec(String type) {
        return SPECS.get(type);
    }

    static Set<String> supportedTypes() {
        return SPECS.keySet();
    }

    static List<NodeSpec> all() {
        return List.copyOf(SPECS.values());
    }

    static String labelFor(String type) {
        return switch (type) {
            case "TRIGGER_WEBHOOK" -> "Webhook trigger";
            case "TRIGGER_MANUAL" -> "Manual trigger";
            case "TRIGGER_SCHEDULE" -> "Schedule trigger";
            case "TRIGGER_APP_EVENT" -> "App event trigger";
            case "CONDITION" -> "Condition";
            case "CONTROL_PARALLEL" -> "Parallel branches";
            case "CONTROL_JOIN" -> "Join";
            case "CONTROL_LOOP" -> "Loop";
            case "ACTION_SEND_EMAIL" -> "Send email";
            case "ACTION_HTTP_REQUEST" -> "HTTP request";
            case "ACTION_OUTBOUND_WEBHOOK" -> "Outbound webhook";
            case "ACTION_DATABASE" -> "Database";
            case "ACTION_NOTIFICATION" -> "Notification";
            case "ACTION_DELAY" -> "Delay";
            case "ACTION_LOG" -> "Log";
            case "ACTION_SET_VARIABLE" -> "Set variable";
            case "ACTION_TRANSFORM" -> "Transform";
            case "ACTION_SUB_WORKFLOW" -> "Sub-workflow";
            case "ACTION_GOOGLE_SHEETS" -> "Google Sheets";
            case "ACTION_SLACK" -> "Slack";
            case "ACTION_GITHUB" -> "GitHub";
            default -> type;
        };
    }
}
