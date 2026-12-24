package com.trigrid.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.trigrid.common.util.SensitiveDataMasker;
import com.trigrid.common.util.SensitiveJsonMasker;
import com.trigrid.config.ExecutionProperties;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Masks and size-limits step inputs/outputs, log metadata, and error messages
 * before persistence per 06_WORKFLOW_ENGINE.md §18.
 */
@Component
public class ExecutionPayloadProcessor {

    public static final String TRUNCATED_FLAG = "_truncated";
    public static final String PREVIEW_FIELD = "preview";

    private final SensitiveDataMasker textMasker;
    private final SensitiveJsonMasker jsonMasker;
    private final ObjectMapper objectMapper;
    private final int maxPayloadBytes;

    public ExecutionPayloadProcessor(
            SensitiveDataMasker textMasker,
            SensitiveJsonMasker jsonMasker,
            ObjectMapper objectMapper,
            ExecutionProperties properties) {
        this.textMasker = Objects.requireNonNull(textMasker, "textMasker");
        this.jsonMasker = Objects.requireNonNull(jsonMasker, "jsonMasker");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.maxPayloadBytes = properties.maxStepPayloadBytes();
    }

    public int maxPayloadBytes() {
        return maxPayloadBytes;
    }

    public JsonNode prepareValue(Object value) {
        if (value == null) {
            return null;
        }
        JsonNode tree = value instanceof JsonNode node ? node : objectMapper.valueToTree(value);
        return prepareNode(tree);
    }

    public JsonNode prepareNode(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            return value;
        }
        JsonNode masked = jsonMasker.maskNode(value);
        String serialized;
        try {
            serialized = objectMapper.writeValueAsString(masked);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize execution payload.", ex);
        }
        if (serialized.getBytes(StandardCharsets.UTF_8).length <= maxPayloadBytes) {
            return masked;
        }
        return truncatedEnvelope(serialized);
    }

    public String sanitizeMessage(String message, int maxChars) {
        if (message == null) {
            return null;
        }
        String masked = textMasker.maskText(message);
        if (masked.length() <= maxChars) {
            return masked;
        }
        return masked.substring(0, Math.max(0, maxChars - 3)) + "...";
    }

    private JsonNode truncatedEnvelope(String serialized) {
        int previewLimit = Math.max(32, maxPayloadBytes / 4);
        String preview = truncateUtf8(serialized, previewLimit);
        while (true) {
            ObjectNode envelope = objectMapper.createObjectNode();
            envelope.put(TRUNCATED_FLAG, true);
            envelope.set(PREVIEW_FIELD, TextNode.valueOf(preview));
            if (serializedSize(envelope) <= maxPayloadBytes || preview.isEmpty()) {
                return envelope;
            }
            preview = preview.substring(0, preview.length() / 2);
        }
    }

    private int serializedSize(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node).getBytes(StandardCharsets.UTF_8).length;
        } catch (JsonProcessingException ex) {
            return Integer.MAX_VALUE;
        }
    }

    private static String truncateUtf8(String value, int maxBytes) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return value;
        }
        int length = value.length();
        int bytesUsed = 0;
        int index = 0;
        while (index < length) {
            int codePoint = value.codePointAt(index);
            int charCount = Character.charCount(codePoint);
            int byteCount = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
            if (bytesUsed + byteCount > maxBytes) {
                break;
            }
            bytesUsed += byteCount;
            index += charCount;
        }
        return value.substring(0, index);
    }
}
