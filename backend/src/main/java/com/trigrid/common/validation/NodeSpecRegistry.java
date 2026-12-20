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

    public static final Set<String> ACTION_TYPES = Set.of(
            "ACTION_SEND_EMAIL",
            "ACTION_HTTP_REQUEST",
            "ACTION_DATABASE",
            "ACTION_NOTIFICATION",
            "ACTION_DELAY",
            "ACTION_LOG");

    public static final Set<String> SUPPORTED_APP_EVENTS = Set.of("USER_REGISTERED");

    private NodeSpecRegistry() {}

    public static boolean isSupportedType(String type) {
        return TRIGGER_TYPES.contains(type)
                || CONDITION_TYPES.contains(type)
                || ACTION_TYPES.contains(type);
    }
}

