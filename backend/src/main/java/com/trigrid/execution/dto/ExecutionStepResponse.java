package com.trigrid.execution.dto;

import com.fasterxml.jackson.databind.JsonNode;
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
        Instant finishedAt) {}
