package com.trigrid.engine;

import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.execution.FailureKind;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

/** Classifies failures into retryable vs terminal. Validation/non-retryable never retries. */
@Component
public class FailureClassifier {

    public FailureKind classify(RuntimeException ex) {
        if (ex instanceof RetryableActionException) return FailureKind.RETRYABLE;
        if (ex instanceof NonRetryableActionException) return FailureKind.NON_RETRYABLE;
        if (ex instanceof InvalidNodeConfigException) return FailureKind.NON_RETRYABLE;
        if (ex instanceof ExecutionEngineImpl.ActionTimeoutException) return FailureKind.TIMEOUT;
        Throwable c = ex;
        while (c != null) {
            if (c instanceof TimeoutException) return FailureKind.TIMEOUT;
            c = c.getCause();
        }
        return FailureKind.UNKNOWN;
    }

    public FailureKind classifyCode(String code) {
        if (code == null || code.isBlank()) return FailureKind.UNKNOWN;
        String c = code.toUpperCase();
        if (c.contains("TIMEOUT")) return FailureKind.TIMEOUT;
        return switch (c) {
            case "EXECUTION_TIMEOUT", "ACTION_TIMEOUT", "HTTP_TIMEOUT" -> FailureKind.TIMEOUT;
            case "INVALID_NODE_CONFIG", "ACTION_NOT_SUPPORTED", "WORKFLOW_INVALID",
                 "EXPRESSION_ERROR", "VALIDATION_ERROR",
                 "LOOP_LIMIT_EXCEEDED", "INVALID_LOOP_SOURCE", "SUB_WORKFLOW_DEPTH_EXCEEDED",
                 "SUB_WORKFLOW_NOT_FOUND", "SUB_WORKFLOW_NOT_ACTIVE", "SUB_WORKFLOW_CANCELLED",
                 // Phase 8: permanent connector/provider failures never retry indefinitely.
                 "ACCOUNT_NOT_CONNECTED", "ACCOUNT_RECONNECT_REQUIRED", "PROVIDER_REQUEST_REJECTED",
                 "PROVIDER_AUTHORIZATION_FAILED", "PROVIDER_INSUFFICIENT_SCOPES", "PROVIDER_NOT_FOUND",
                 "OAUTH_REFRESH_REJECTED" -> FailureKind.NON_RETRYABLE;
            default -> FailureKind.UNKNOWN;
        };
    }

    public boolean isRetryable(FailureKind kind, int attempt, int maxAttempts) {
        return kind != null && kind.isRetryable() && attempt < maxAttempts;
    }
}
