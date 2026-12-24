package com.trigrid.engine.expression;

/** Raised when a {@code {{path}}} expression cannot be resolved safely. */
public class ExpressionResolutionException extends RuntimeException {

    private final String errorCode;

    public ExpressionResolutionException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
