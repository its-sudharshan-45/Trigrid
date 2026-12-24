package com.trigrid.execution;

/** Trigger source recorded on each execution row. */
public enum ExecutionTriggerType {
    WEBHOOK,
    MANUAL,
    SCHEDULE,
    APP_EVENT,
    RETRY
}
