package com.trigrid.execution.dto;

import com.trigrid.execution.FailureKind;
import com.trigrid.execution.StepStatus;
import java.time.Instant;
import java.util.UUID;

public record StepAttemptResponse(
        UUID id,
        UUID executionId,
        UUID stepId,
        String nodeId,
        int attemptNo,
        StepStatus status,
        String errorCode,
        String errorMessage,
        FailureKind failureKind,
        boolean outcomeUncertain,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        Instant createdAt) {}
