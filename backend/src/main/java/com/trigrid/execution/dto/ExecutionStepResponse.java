package com.trigrid.execution.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.execution.FailureKind;
import com.trigrid.execution.StepStatus;
import java.time.Instant;

public record ExecutionStepResponse(
        String nodeId,
        String nodeType,
        String nodeName,
        StepStatus status,
        int attempt,
        JsonNode input,
        JsonNode output,
        String errorCode,
        String errorMessage,
        Long durationMs,
        Instant startedAt,
        Instant finishedAt,
        int maxAttempts,
        Instant resumeAt,
        FailureKind failureKind,
        String operationKey,
        boolean outcomeUncertain,
        String invocationKey,
        String branchKey) {

    public ExecutionStepResponse(
            String nodeId, String nodeType, String nodeName, StepStatus status, int attempt,
            JsonNode input, JsonNode output, String errorCode, String errorMessage,
            Long durationMs, Instant startedAt, Instant finishedAt) {
        this(nodeId, nodeType, nodeName, status, attempt, input, output, errorCode, errorMessage,
                durationMs, startedAt, finishedAt, 1, null, null, null, false, "", null);
    }
}
