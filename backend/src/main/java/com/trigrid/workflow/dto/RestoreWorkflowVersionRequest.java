package com.trigrid.workflow.dto;

import jakarta.validation.constraints.Size;

/**
 * Optional request body for restoring an earlier version as a new immutable version.
 */
public record RestoreWorkflowVersionRequest(
        @Size(max = 255, message = "must be at most 255 characters")
        String changeNote) {}
