package com.trigrid.execution.dto;

import com.trigrid.execution.ExecutionStatus;
import com.trigrid.execution.ExecutionTriggerType;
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
        Instant createdAt) {}
