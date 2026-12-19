package com.trigrid.common.exception;

import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.response.ApiResponse.ErrorDetail;
import jakarta.validation.ConstraintViolationException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Maps every exception to the standard error envelope.
 * Responses never contain stack traces, SQL, internal class names, or secrets.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(TrigridException.class)
    public ResponseEntity<ApiResponse<Void>> handleTrigridException(TrigridException ex) {
        String traceId = resolveTraceId();
        ErrorCode code = ex.errorCode();
        if (code.status().is5xxServerError()) {
            log.error("Request failed with {} [traceId={}]", code.name(), traceId, ex);
        }
        return errorResponse(code.status(), code, ex.getMessage(), ex.details(), traceId);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodArgumentNotValid(MethodArgumentNotValidException ex) {
        List<FieldViolation> details = new ArrayList<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            details.add(new FieldViolation(fieldError.getField(), defaultMessage(fieldError.getDefaultMessage())));
        }
        ex.getBindingResult().getGlobalErrors().forEach(error ->
                details.add(new FieldViolation(error.getObjectName(), defaultMessage(error.getDefaultMessage()))));
        return errorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.VALIDATION_FAILED,
                ErrorCode.VALIDATION_FAILED.defaultMessage(),
                details,
                resolveTraceId());
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolation(ConstraintViolationException ex) {
        List<FieldViolation> details = ex.getConstraintViolations().stream()
                .map(violation -> new FieldViolation(
                        violation.getPropertyPath().toString(),
                        defaultMessage(violation.getMessage())))
                .toList();
        return errorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.VALIDATION_FAILED,
                ErrorCode.VALIDATION_FAILED.defaultMessage(),
                details,
                resolveTraceId());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadableMessage(HttpMessageNotReadableException ex) {
        // Do not log the parser exception body; it can echo fragments of untrusted input.
        return errorResponse(
                ErrorCode.MALFORMED_JSON.status(),
                ErrorCode.MALFORMED_JSON,
                ErrorCode.MALFORMED_JSON.defaultMessage(),
                null,
                resolveTraceId());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        List<FieldViolation> details = List.of(
                new FieldViolation(ex.getName(), "has an invalid value"));
        return errorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.VALIDATION_FAILED,
                ErrorCode.VALIDATION_FAILED.defaultMessage(),
                details,
                resolveTraceId());
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParameter(MissingServletRequestParameterException ex) {
        List<FieldViolation> details = List.of(
                new FieldViolation(ex.getParameterName(), "is required"));
        return errorResponse(
                HttpStatus.BAD_REQUEST,
                ErrorCode.VALIDATION_FAILED,
                ErrorCode.VALIDATION_FAILED.defaultMessage(),
                details,
                resolveTraceId());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResourceFound(NoResourceFoundException ex) {
        return errorResponse(
                ErrorCode.RESOURCE_NOT_FOUND.status(),
                ErrorCode.RESOURCE_NOT_FOUND,
                ErrorCode.RESOURCE_NOT_FOUND.defaultMessage(),
                null,
                resolveTraceId());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return errorResponse(
                ErrorCode.METHOD_NOT_ALLOWED.status(),
                ErrorCode.METHOD_NOT_ALLOWED,
                ErrorCode.METHOD_NOT_ALLOWED.defaultMessage(),
                null,
                resolveTraceId());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex) {
        return errorResponse(
                ErrorCode.UNSUPPORTED_MEDIA_TYPE.status(),
                ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                ErrorCode.UNSUPPORTED_MEDIA_TYPE.defaultMessage(),
                null,
                resolveTraceId());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException ex) {
        return errorResponse(
                ErrorCode.ACCESS_DENIED.status(),
                ErrorCode.ACCESS_DENIED,
                ErrorCode.ACCESS_DENIED.defaultMessage(),
                null,
                resolveTraceId());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex) {
        String traceId = resolveTraceId();
        log.error("Unhandled exception [traceId={}]", traceId, ex);
        ErrorCode code = ErrorCode.INTERNAL_ERROR;
        return errorResponse(
                code.status(), code, code.defaultMessage(), null, traceId);
    }

    private ResponseEntity<ApiResponse<Void>> errorResponse(
            HttpStatus status, ErrorCode code, String message, Object details, String traceId) {
        return ResponseEntity.status(status)
                .body(ApiResponse.error(new ErrorDetail(code.name(), message, details, traceId)));
    }

    private String defaultMessage(String message) {
        return message == null || message.isBlank() ? "is invalid" : message;
    }

    private String resolveTraceId() {
        String traceId = MDC.get("traceId");
        return traceId != null ? traceId : UUID.randomUUID().toString().substring(0, 12);
    }
}
