package com.trigrid.action.handler;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.execution.RecordLimitExceededException;
import com.trigrid.execution.RecordStoreService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Owner-scoped JSON record operations backed exclusively by
 * {@link RecordStoreService} (JPA/system table, parameterized queries only).
 */
@Component
public class DatabaseActionHandler implements ActionHandler {

    public static final String TYPE = "ACTION_DATABASE";
    public static final int MAX_RECORD_BYTES = 64 * 1024;
    public static final int MAX_KEY_LENGTH = 255;

    private static final Set<String> OPERATIONS = Set.of("READ", "UPSERT", "DELETE");
    private static final Pattern COLLECTION_PATTERN = Pattern.compile("^[a-z0-9_-]{1,80}$");

    private final RecordStoreService recordStoreService;
    private final ObjectMapper objectMapper;

    public DatabaseActionHandler(RecordStoreService recordStoreService, ObjectMapper objectMapper) {
        this.recordStoreService = Objects.requireNonNull(recordStoreService, "recordStoreService");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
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
        JsonNode operation = config.get("operation");
        if (operation == null || !operation.isTextual() || !OPERATIONS.contains(operation.asText())) {
            throw new InvalidNodeConfigException("'operation' must be one of DELETE, READ, UPSERT");
        }
        JsonNode collection = config.get("collection");
        if (collection == null || !collection.isTextual() || !COLLECTION_PATTERN.matcher(collection.asText()).matches()) {
            throw new InvalidNodeConfigException("'collection' must match ^[a-z0-9_-]{1,80}$");
        }
        JsonNode key = config.get("key");
        if (key == null || !key.isTextual() || key.asText().isBlank() || key.asText().length() > MAX_KEY_LENGTH) {
            throw new InvalidNodeConfigException("'key' must be a non-blank string of at most 255 characters");
        }
        JsonNode fields = config.get("fields");
        if ("UPSERT".equals(operation.asText())) {
            if (fields == null || !fields.isObject()) {
                throw new InvalidNodeConfigException("'fields' is required for UPSERT");
            }
        } else if (fields != null && !fields.isNull() && !fields.isObject()) {
            throw new InvalidNodeConfigException("'fields' must be an object");
        }
    }

    @Override
    public ActionResult execute(ActionContext ctx) {
        JsonNode config = ctx.resolvedConfig();
        if (config == null || !config.isObject()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Database action config is missing.");
        }
        String operation = requireText(config, "operation", 20);
        if (!OPERATIONS.contains(operation)) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Unsupported database operation.");
        }
        String collection = requireText(config, "collection", 80);
        if (!COLLECTION_PATTERN.matcher(collection).matches()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Database collection name is invalid.");
        }
        String key = requireText(config, "key", MAX_KEY_LENGTH);
        if (ctx.ownerId() == null) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "Database action requires an owner.");
        }

        Map<String, Object> output = new LinkedHashMap<>();
        try {
            switch (operation) {
                case "READ" -> {
                    JsonNode record = recordStoreService
                            .read(ctx.ownerId(), collection, key)
                            .orElse(null);
                    output.put("affected", record == null ? 0 : 1);
                    output.put("record", record);
                }
                case "UPSERT" -> {
                    JsonNode fields = config.get("fields");
                    if (fields == null || !fields.isObject()) {
                        throw new NonRetryableActionException(
                                "INVALID_NODE_CONFIG", "UPSERT requires a fields object.");
                    }
                    enforceRecordSize(fields);
                    JsonNode saved = recordStoreService.upsert(ctx.ownerId(), collection, key, fields);
                    output.put("affected", 1);
                    output.put("record", saved);
                }
                case "DELETE" -> {
                    int affected = recordStoreService.delete(ctx.ownerId(), collection, key);
                    output.put("affected", affected);
                    output.put("record", null);
                }
                default -> throw new NonRetryableActionException(
                        "INVALID_NODE_CONFIG", "Unsupported database operation.");
            }
        } catch (RecordLimitExceededException ex) {
            throw new NonRetryableActionException("RECORD_LIMIT_EXCEEDED", ex.getMessage());
        } catch (NonRetryableActionException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new NonRetryableActionException("DATABASE_OPERATION_FAILED", "Database record operation failed.", ex);
        }
        return ActionResult.success(output);
    }

    private void enforceRecordSize(JsonNode fields) {
        try {
            if (objectMapper.writeValueAsBytes(fields).length > MAX_RECORD_BYTES) {
                throw new NonRetryableActionException(
                        "RECORD_TOO_LARGE", "Record data exceeds the 64 KB limit.");
            }
        } catch (JsonProcessingException ex) {
            throw new NonRetryableActionException(
                    "INVALID_NODE_CONFIG", "Record fields could not be serialized.", ex);
        }
    }

    private static String requireText(JsonNode config, String field, int maxLength) {
        JsonNode value = config.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()
                || value.asText().length() > maxLength) {
            throw new NonRetryableActionException(
                    "INVALID_NODE_CONFIG", "Database action field '" + field + "' is invalid.");
        }
        return value.asText();
    }
}
