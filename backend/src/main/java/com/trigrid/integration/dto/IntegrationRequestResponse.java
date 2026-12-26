package com.trigrid.integration.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.integration.IntegrationRequest;
import java.time.Instant;
import java.util.UUID;

public record IntegrationRequestResponse(
        UUID id,
        String direction,
        String kind,
        UUID workflowId,
        UUID executionId,
        String nodeId,
        UUID integrationId,
        String method,
        String url,
        Integer statusCode,
        boolean success,
        boolean duplicate,
        String errorCode,
        String errorMessage,
        String responseBodySnippet,
        Long durationMs,
        int attempt,
        JsonNode headers,
        Instant createdAt) {

    public static IntegrationRequestResponse from(IntegrationRequest r) {
        return new IntegrationRequestResponse(
                r.getId(), r.getDirection(), r.getKind(), r.getWorkflowId(), r.getExecutionId(),
                r.getNodeId(), r.getIntegrationId(), r.getMethod(), r.getUrl(), r.getStatusCode(),
                r.isSuccess(), r.isDuplicate(), r.getErrorCode(), r.getErrorMessage(),
                r.getResponseBodySnippet(), r.getDurationMs(), r.getAttempt(), r.getHeaders(),
                r.getCreatedAt());
    }
}
