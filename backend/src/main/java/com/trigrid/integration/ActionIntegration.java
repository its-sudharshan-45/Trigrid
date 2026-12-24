package com.trigrid.integration;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/** Non-secret integration metadata available to runtime action handlers. */
public record ActionIntegration(
        UUID id,
        IntegrationType type,
        JsonNode config,
        IntegrationStatus status,
        UUID credentialId) {}
