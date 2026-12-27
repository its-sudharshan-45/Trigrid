package com.trigrid.common.validation;

import java.util.Set;

/**
 * Shared registry of supported workflow node types so {@code workflow} validation
 * does not depend on {@code engine} or {@code action} internals.
 */
public final class NodeSpecRegistry {

    public static final Set<String> TRIGGER_TYPES = Set.of(
            "TRIGGER_WEBHOOK",
            "TRIGGER_MANUAL",
            "TRIGGER_SCHEDULE",
            "TRIGGER_APP_EVENT");

    public static final Set<String> CONDITION_TYPES = Set.of("CONDITION");

    /** Phase 6: engine-special control nodes (parallel fan-out, join, loop container). */
    public static final Set<String> CONTROL_TYPES = Set.of(
            "CONTROL_PARALLEL",
            "CONTROL_JOIN",
            "CONTROL_LOOP");

    public static final Set<String> ACTION_TYPES = Set.of(
            "ACTION_SEND_EMAIL",
            "ACTION_HTTP_REQUEST",
            "ACTION_DATABASE",
            "ACTION_NOTIFICATION",
            "ACTION_DELAY",
            "ACTION_LOG",
            "ACTION_SET_VARIABLE",
            "ACTION_TRANSFORM",
            "ACTION_SUB_WORKFLOW",
            "ACTION_OUTBOUND_WEBHOOK",
            // Phase 8: application connector actions (operation allowlists below).
            "ACTION_GOOGLE_SHEETS",
            "ACTION_SLACK",
            "ACTION_GITHUB");

    /** Phase 8: connector operation allowlists (parity-tested against the connector registry). */
    public static final Set<String> GOOGLE_SHEETS_OPERATIONS = Set.of(
            "LIST_SPREADSHEETS", "READ_ROWS", "APPEND_ROWS", "UPDATE_ROWS", "CREATE_SPREADSHEET");
    public static final Set<String> SLACK_OPERATIONS = Set.of(
            "LIST_CHANNELS", "SEND_MESSAGE", "SEND_FORMATTED_MESSAGE");
    public static final Set<String> GITHUB_OPERATIONS = Set.of(
            "LIST_REPOSITORIES", "LIST_ISSUES", "CREATE_ISSUE", "CREATE_ISSUE_COMMENT");

    /** Phase 8: read-only operations safe to replay after a crash (writes are not). */
    public static final Set<String> CONNECTOR_READ_ONLY_OPERATIONS = Set.of(
            "LIST_SPREADSHEETS", "READ_ROWS", "LIST_CHANNELS", "LIST_REPOSITORIES", "LIST_ISSUES");

    public static final Set<String> SUPPORTED_APP_EVENTS = Set.of("USER_REGISTERED");

    private NodeSpecRegistry() {}

    public static boolean isSupportedType(String type) {
        return TRIGGER_TYPES.contains(type)
                || CONDITION_TYPES.contains(type)
                || CONTROL_TYPES.contains(type)
                || ACTION_TYPES.contains(type);
    }
}

