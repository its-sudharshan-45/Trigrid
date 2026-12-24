package com.trigrid.common.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Recursively masks sensitive fields in JSON payloads before they are stored in
 * step inputs/outputs, logs, or returned by the API.
 *
 * <p>Key matching is intentionally conservative and runs on normalized field
 * names; textual values are additionally passed through the text masker so
 * secrets embedded in strings are redacted too.</p>
 */
@Component
public class SensitiveJsonMasker {

    private static final String[] SENSITIVE_KEY_PARTS = {
        "password",
        "passwd",
        "passphrase",
        "secret",
        "token",
        "apikey",
        "authorization",
        "credential",
        "cookie",
        "signature",
        "privatekey"
    };

    private final SensitiveDataMasker textMasker;
    private final ObjectMapper objectMapper;

    public SensitiveJsonMasker(SensitiveDataMasker textMasker, ObjectMapper objectMapper) {
        this.textMasker = Objects.requireNonNull(textMasker, "textMasker");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public JsonNode maskNode(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return node;
        }
        if (node.isObject()) {
            ObjectNode copy = objectMapper.createObjectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (isSensitiveKey(field.getKey())) {
                    copy.set(field.getKey(), TextNode.valueOf(SensitiveDataMasker.MASK));
                } else {
                    copy.set(field.getKey(), maskNode(field.getValue()));
                }
            }
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = objectMapper.createArrayNode();
            for (JsonNode item : node) {
                copy.add(maskNode(item));
            }
            return copy;
        }
        if (node.isTextual()) {
            String masked = textMasker.maskText(node.asText());
            return masked.equals(node.asText()) ? node : TextNode.valueOf(masked);
        }
        return node;
    }

    public JsonNode maskValue(Object value) {
        if (value == null) {
            return null;
        }
        JsonNode tree = value instanceof JsonNode jsonNode ? jsonNode : objectMapper.valueToTree(value);
        return maskNode(tree);
    }

    public static boolean isSensitiveKey(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        String normalized = key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        for (String part : SENSITIVE_KEY_PARTS) {
            if (normalized.contains(part)) {
                return true;
            }
        }
        return false;
    }
}
