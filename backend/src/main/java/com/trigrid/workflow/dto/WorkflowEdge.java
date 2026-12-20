package com.trigrid.workflow.dto;

/**
 * Directed connection between two nodes. {@code sourceHandle} is optional and is
 * restricted to {@code "true"}/{@code "false"} for condition branches by validation.
 */
public record WorkflowEdge(
        String id,
        String source,
        String target,
        String sourceHandle) {}
