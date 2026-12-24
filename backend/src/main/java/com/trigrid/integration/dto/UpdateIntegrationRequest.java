package com.trigrid.integration.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.integration.IntegrationType;

public record UpdateIntegrationRequest(
        String name, IntegrationType type, JsonNode config, String secret) {}
