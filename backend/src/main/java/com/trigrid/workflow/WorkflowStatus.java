package com.trigrid.workflow;

/**
 * Lifecycle state of a workflow. Persisted as a string by {@link Workflow}.
 */
public enum WorkflowStatus {
    DRAFT,
    ACTIVE,
    INACTIVE
}
