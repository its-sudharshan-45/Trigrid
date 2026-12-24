package com.trigrid.execution;

/** Per-node execution step status per 06_WORKFLOW_ENGINE.md §7.4. */
public enum StepStatus {
    PENDING,
    RUNNING,
    WAITING,
    RETRYING,
    SUCCESS,
    FAILED,
    SKIPPED;

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == SKIPPED;
    }
}
