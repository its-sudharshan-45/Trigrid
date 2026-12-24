package com.trigrid.trigger.dto;

import java.util.UUID;

/** Response for manual runs and webhook ingestion ({@code 202}, or {@code 200} when duplicate). */
public record ExecutionStartedResponse(UUID executionId, String status, boolean duplicate) {}
