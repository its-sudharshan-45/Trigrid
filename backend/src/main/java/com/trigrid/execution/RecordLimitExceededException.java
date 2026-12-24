package com.trigrid.execution;

/** Raised when a user's record store exceeds the MVP per-user record cap. */
public class RecordLimitExceededException extends RuntimeException {

    public RecordLimitExceededException(String message) {
        super(message);
    }
}
