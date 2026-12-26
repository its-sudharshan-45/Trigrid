package com.trigrid.integration.dto;

import java.time.Instant;
import java.util.UUID;

/** Phase 7: result of an integration connectivity test (never contains secrets or bodies). */
public record IntegrationTestResponse(
        UUID integrationId, boolean ok, Integer statusCode, Long latencyMs, String errorCode, Instant testedAt) {}
