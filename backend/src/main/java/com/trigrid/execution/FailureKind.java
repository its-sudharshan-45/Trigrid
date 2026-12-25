package com.trigrid.execution;

public enum FailureKind {
    RETRYABLE,
    NON_RETRYABLE,
    TIMEOUT,
    CANCELLED,
    UNKNOWN;

    public boolean isRetryable() {
        return this == RETRYABLE || this == TIMEOUT;
    }
}
