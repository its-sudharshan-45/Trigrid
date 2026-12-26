package com.trigrid.workflow.dto;

/** Phase 7: newly generated webhook URL — shown once (only its hash is stored). */
public record RotateWebhookTokenResponse(String url, boolean tokenShownOnce) {}
