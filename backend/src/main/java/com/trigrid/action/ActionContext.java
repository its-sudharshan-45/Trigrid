package com.trigrid.action;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;

public record ActionContext(
        JsonNode resolvedConfig,
        UUID executionId,
        String nodeId,
        String operationKey,
        UUID ownerId,
        Map<String, Object> metadata) {}

