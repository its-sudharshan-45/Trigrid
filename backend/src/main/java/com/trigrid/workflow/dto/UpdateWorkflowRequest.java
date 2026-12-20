package com.trigrid.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body for saving an existing workflow.
 *
 * <p>Saving never mutates an existing definition: the service appends a new immutable
 * version and advances {@code latestVersion}. {@code baseVersion} is the version the
 * client edited; when it no longer matches the workflow's latest version the request is
 * rejected with {@code 409 VERSION_CONFLICT}.</p>
 *
 * <p>As with creation, save-time definition validation is deliberately light so
 * incomplete draft graphs can be stored; full structural validation runs on activation.</p>
 */
public record UpdateWorkflowRequest(
        @NotBlank(message = "must not be blank")
        @Size(max = 150, message = "must be at most 150 characters")
        String name,
        @Size(max = 1000, message = "must be at most 1000 characters")
        String description,
        @Size(max = 255, message = "must be at most 255 characters")
        String changeNote,
        @NotNull(message = "is required")
        @Min(value = 1, message = "must be at least 1")
        Integer baseVersion,
        @NotNull(message = "is required")
        JsonNode definition) {}
