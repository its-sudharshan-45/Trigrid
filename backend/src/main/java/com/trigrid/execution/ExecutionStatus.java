package com.trigrid.execution;

public enum ExecutionStatus {
    PENDING,
    RUNNING,
    RETRYING,
    SUCCESS,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == CANCELLED;
    }
}

