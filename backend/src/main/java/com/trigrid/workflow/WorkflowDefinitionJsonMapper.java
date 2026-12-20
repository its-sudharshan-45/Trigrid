package com.trigrid.workflow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.workflow.dto.WorkflowDefinition;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Converts between the typed {@link WorkflowDefinition} DTO used at API/service
 * boundaries and the {@link JsonNode} document persisted in JSONB.
 *
 * <p>Uses the application {@link ObjectMapper} so serialization inclusion and
 * unknown-property settings stay consistent with the HTTP layer. Invalid JSON
 * shapes are reported as {@link IllegalArgumentException}; callers decide whether
 * that is a request validation failure or corrupted persisted data.</p>
 */
@Component
public class WorkflowDefinitionJsonMapper {

    private final ObjectMapper objectMapper;

    public WorkflowDefinitionJsonMapper(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public JsonNode toJson(WorkflowDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        return objectMapper.valueToTree(definition);
    }

    public WorkflowDefinition fromJson(JsonNode definition) {
        if (definition == null || !definition.isObject()) {
            throw new IllegalArgumentException("Workflow definition must be a JSON object.");
        }
        try {
            return objectMapper.treeToValue(definition, WorkflowDefinition.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Workflow definition JSON is invalid.", ex);
        }
    }
}
