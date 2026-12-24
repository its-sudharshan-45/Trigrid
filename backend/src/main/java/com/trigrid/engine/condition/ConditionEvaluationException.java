package com.trigrid.engine.condition;

/** Raised when a condition operator cannot be applied to its operand types. */
public class ConditionEvaluationException extends RuntimeException {

    private final String errorCode;

    public ConditionEvaluationException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
