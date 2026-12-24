package com.trigrid.integration.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.integration.IntegrationStatus;
import com.trigrid.integration.IntegrationType;
import java.time.Instant;
import java.util.UUID;

public record IntegrationResponse(
        UUID id,
        String name,
        IntegrationType type,
        JsonNode config,
        boolean hasSecret,
        IntegrationStatus status,
        Instant lastTestedAt,
        Instant createdAt,
        Instant updatedAt) {}
