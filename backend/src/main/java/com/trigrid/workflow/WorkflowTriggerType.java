package com.trigrid.workflow;

/**
 * Supported trigger kinds. Persisted as a string by {@link WorkflowTrigger}.
 */
public enum WorkflowTriggerType {
    WEBHOOK,
    MANUAL,
    SCHEDULE,
    APP_EVENT
}
