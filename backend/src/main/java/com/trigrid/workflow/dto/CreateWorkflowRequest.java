package com.trigrid.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body for creating a workflow with its initial immutable version.
 *
 * <p>The definition stays as a raw JSON tree so the workflow validator can report
 * structural shape errors as field-level validation failures instead of deserialization
 * errors. Save-time validation is deliberately light: incomplete draft graphs are
 * accepted, while unknown node types and malformed documents are rejected.</p>
 */
public record CreateWorkflowRequest(
        @NotBlank(message = "must not be blank")
        @Size(max = 150, message = "must be at most 150 characters")
        String name,
        @Size(max = 1000, message = "must be at most 1000 characters")
        String description,
        @NotNull(message = "is required")
        JsonNode definition) {}
