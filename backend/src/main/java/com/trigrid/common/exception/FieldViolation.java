package com.trigrid.common.exception;

/**
 * A single field-level validation problem returned in the error envelope's {@code details} array.
 */
public record FieldViolation(String field, String message) {}
