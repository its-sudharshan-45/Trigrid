package com.trigrid.execution.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.execution.ExecutionStatus;
import com.trigrid.execution.ExecutionTriggerType;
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
        List<ExecutionStepResponse> steps) {}
