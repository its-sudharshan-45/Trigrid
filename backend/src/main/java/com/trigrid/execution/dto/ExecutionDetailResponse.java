package com.trigrid.execution.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.execution.ExecutionStatus;
import com.trigrid.execution.ExecutionTriggerType;
import com.trigrid.execution.FailureKind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ExecutionDetailResponse(
        UUID id,
        UUID workflowId,
        String workflowName,
        Integer workflowVersion,
        ExecutionStatus status,
        ExecutionTriggerType triggerType,
        JsonNode triggerPayload,
        String failedNodeId,
        String errorCode,
        String errorMessage,
        UUID retryOfExecutionId,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        Instant createdAt,
        List<ExecutionStepResponse> steps,
        int currentAttempt,
        int maxAttempts,
        Instant nextRetryAt,
        FailureKind failureKind,
        Instant cancelRequestedAt,
        int recoveryCount,
        Instant leaseExpiresAt,
        String lockedBy,
        UUID parentExecutionId,
        String parentNodeId,
        int depth) {

    public ExecutionDetailResponse(
            UUID id, UUID workflowId, String workflowName, Integer workflowVersion,
            ExecutionStatus status, ExecutionTriggerType triggerType, JsonNode triggerPayload,
            String failedNodeId, String errorCode, String errorMessage, UUID retryOfExecutionId,
            Instant startedAt, Instant finishedAt, Long durationMs, Instant createdAt,
            List<ExecutionStepResponse> steps) {
        this(id, workflowId, workflowName, workflowVersion, status, triggerType, triggerPayload,
                failedNodeId, errorCode, errorMessage, retryOfExecutionId, startedAt, finishedAt,
                durationMs, createdAt, steps, 1, 1, null, null, null, 0, null, null, null, null, 0);
    }
}
