package com.trigrid.workflow.dto;

/**
 * Retry configuration at workflow level or as a partial override on an individual
 * node. Nullable components represent omitted JSON fields and inherit the default
 * when resolved.
 */
public record WorkflowRetryPolicy(
        Integer maxRetries,
        Long initialDelayMs,
        Double multiplier,
        Long maxDelayMs,
        Double jitter) {}
