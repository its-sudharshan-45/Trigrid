package com.trigrid.execution.dto;

import com.trigrid.execution.ExecutionStatus;
import com.trigrid.execution.FailureKind;
import java.time.Instant;
import java.util.UUID;

public record ExecutionAttemptResponse(
        UUID id,
        UUID executionId,
        int attemptNo,
        String triggeredBy,
        ExecutionStatus status,
        String errorCode,
        String errorMessage,
        FailureKind failureKind,
        Instant nextRetryAt,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        Instant createdAt) {}
