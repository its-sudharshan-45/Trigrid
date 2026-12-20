package com.trigrid.workflow.dto;

import jakarta.validation.constraints.Min;

/**
 * Optional request body for activating a workflow.
 *
 * <p>When {@code version} is omitted the latest saved version is activated.</p>
 */
public record ActivateWorkflowRequest(
        @Min(value = 1, message = "must be at least 1") Integer version) {}
