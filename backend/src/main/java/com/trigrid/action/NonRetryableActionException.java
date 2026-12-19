package com.trigrid.action;

public class NonRetryableActionException extends RuntimeException {

    private final String errorCode;

    public NonRetryableActionException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public NonRetryableActionException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}

