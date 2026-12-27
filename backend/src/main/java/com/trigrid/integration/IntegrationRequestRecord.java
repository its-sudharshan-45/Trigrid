package com.trigrid.integration;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/** Phase 7: value carrier handed to {@link IntegrationRequestRecorder}. */
public record IntegrationRequestRecord(
        UUID ownerId,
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
        JsonNode headers) {

    public static final String KIND_WEBHOOK_INBOUND = "WEBHOOK_INBOUND";
    public static final String KIND_HTTP_REQUEST = "HTTP_REQUEST";
    public static final String KIND_OUTBOUND_WEBHOOK = "OUTBOUND_WEBHOOK";
    public static final String KIND_INTEGRATION_TEST = "INTEGRATION_TEST";
    public static final String KIND_GOOGLE_SHEETS = "GOOGLE_SHEETS";
    public static final String KIND_SLACK = "SLACK";
    public static final String KIND_GITHUB = "GITHUB";
    public static final String INBOUND = "INBOUND";
    public static final String OUTBOUND = "OUTBOUND";
}
