package com.trigrid.execution;

/** Trigger source recorded on each execution row. */
public enum ExecutionTriggerType {
    WEBHOOK,
    MANUAL,
    SCHEDULE,
    APP_EVENT,
    RETRY,
    /** Phase 6: execution started by an ACTION_SUB_WORKFLOW node in a parent execution. */
    SUB_WORKFLOW
}
