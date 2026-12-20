package com.trigrid.workflow.dto;

/**
 * Workflow-level execution defaults. Fields are nullable so omitted values can be
 * distinguished from explicit zeros and resolved by validation/execution defaults.
 */
public record WorkflowSettings(
        Integer timeoutSeconds,
        WorkflowRetryPolicy retryPolicy) {}
