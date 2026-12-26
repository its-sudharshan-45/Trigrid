package com.trigrid.execution.dto;

import com.trigrid.execution.ExecutionStatus;
import com.trigrid.execution.ExecutionTriggerType;
import com.trigrid.execution.FailureKind;
import java.time.Instant;
import java.util.UUID;

public record ExecutionSummaryResponse(
        UUID id,
        UUID workflowId,
        String workflowName,
        Integer workflowVersion,
        ExecutionStatus status,
        ExecutionTriggerType triggerType,
        String failedNodeId,
        String errorCode,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        Instant createdAt,
        int currentAttempt,
        int maxAttempts,
        Instant nextRetryAt,
        FailureKind failureKind,
        UUID retryOfExecutionId,
        UUID parentExecutionId,
        String parentNodeId,
        int depth) {

    public ExecutionSummaryResponse(
            UUID id, UUID workflowId, String workflowName, Integer workflowVersion,
            ExecutionStatus status, ExecutionTriggerType triggerType, String failedNodeId,
            String errorCode, Instant startedAt, Instant finishedAt, Long durationMs, Instant createdAt) {
        this(id, workflowId, workflowName, workflowVersion, status, triggerType, failedNodeId,
                errorCode, startedAt, finishedAt, durationMs, createdAt, 1, 1, null, null, null, null, null, 0);
    }
}
