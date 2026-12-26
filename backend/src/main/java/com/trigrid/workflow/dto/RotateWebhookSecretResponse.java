package com.trigrid.workflow.dto;

/** Phase 7: newly generated webhook HMAC secret — shown once, never persisted in plaintext. */
public record RotateWebhookSecretResponse(String secret, boolean tokenShownOnce) {}
