package com.trigrid.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;

/**
 * Single source of truth for validating workflow definitions (light checks on save,
 * full structural and ownership checks on activation, manual run, and AI drafts).
 */
public interface WorkflowValidator {

    ValidationResult validate(JsonNode definition, UUID ownerId, boolean fullValidation);

    record ValidationResult(boolean valid, List<ValidationError> errors) {}

    record ValidationError(String nodeId, String code, String message) {}
}

