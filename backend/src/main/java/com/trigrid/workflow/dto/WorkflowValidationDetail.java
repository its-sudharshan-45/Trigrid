package com.trigrid.workflow.dto;

/**
 * One definition validation error exposed in {@code 422 WORKFLOW_INVALID} details.
 */
public record WorkflowValidationDetail(String nodeId, String code, String message) {}
