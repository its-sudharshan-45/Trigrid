package com.trigrid.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import java.util.ArrayList;
import java.util.List;

/** Phase 8: shared config-reading helpers for connector handlers/connectors. */
public final class ConnectorConfigSupport {

    private ConnectorConfigSupport() {}

    public static String requireText(JsonNode config, String field) {
        JsonNode v = config == null ? null : config.get(field);
        if (v == null || !v.isTextual() || v.asText().isBlank()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'" + field + "' is required.");
        }
        return v.asText().trim();
    }

    public static String optionalText(JsonNode config, String field, String fallback) {
        JsonNode v = config == null ? null : config.get(field);
        if (v == null || v.isNull()) return fallback;
        return v.isTextual() ? v.asText() : String.valueOf(v);
    }

    public static JsonNode requireNode(JsonNode config, String field) {
        JsonNode v = config == null ? null : config.get(field);
        if (v == null || v.isNull()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'" + field + "' is required.");
        }
        return v;
    }

    /** Splits a comma-separated string (GitHub labels) or reads a string array. */
    public static List<String> stringList(JsonNode value) {
        List<String> out = new ArrayList<>();
        if (value == null || value.isNull()) return out;
        if (value.isArray()) {
            value.forEach(v -> { if (v.isTextual() && !v.asText().isBlank()) out.add(v.asText().trim()); });
            return out;
        }
        if (value.isTextual()) {
            for (String part : value.asText().split(",")) {
                if (!part.isBlank()) out.add(part.trim());
            }
        }
        return out;
    }

    public static void invalid(String message) throws InvalidNodeConfigException {
        throw new InvalidNodeConfigException(message);
    }
}
