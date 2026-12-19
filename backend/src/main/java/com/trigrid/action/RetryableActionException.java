package com.trigrid.action;

public class RetryableActionException extends RuntimeException {

    private final String errorCode;

    public RetryableActionException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public RetryableActionException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}

