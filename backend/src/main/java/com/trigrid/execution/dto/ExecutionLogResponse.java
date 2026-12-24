package com.trigrid.execution.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.execution.ExecutionLogLevel;
import java.time.Instant;
import java.util.UUID;

public record ExecutionLogResponse(
        Long id,
        UUID executionId,
        UUID stepId,
        String stepNodeId,
        ExecutionLogLevel level,
        String message,
        JsonNode metadata,
        Instant createdAt) {}
