package com.trigrid.workflow.dto;

/**
 * Canvas coordinates for a workflow node. The execution engine ignores these
 * values; they exist so the editor can round-trip layout.
 */
public record WorkflowPosition(double x, double y) {}
