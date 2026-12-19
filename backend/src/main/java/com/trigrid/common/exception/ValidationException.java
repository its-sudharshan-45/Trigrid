package com.trigrid.common.exception;

import java.util.List;

/**
 * Raised for request bodies that deserialize correctly but fail business validation rules.
 * Carries a list of {@link FieldViolation} records so the client can show errors next to fields.
 */
public class ValidationException extends TrigridException {

    public ValidationException(String message, List<FieldViolation> violations) {
        super(ErrorCode.VALIDATION_FAILED, message, List.copyOf(violations));
    }

    public ValidationException(List<FieldViolation> violations) {
        this("Request validation failed.", violations);
    }
}
