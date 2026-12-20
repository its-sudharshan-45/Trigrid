package com.trigrid.workflow.dto;

import com.trigrid.workflow.WorkflowStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Response returned after creating a workflow and its first version.
 *
 * <p>{@code webhook} is present only when the initial definition contains a
 * webhook trigger. Its plaintext token is returned once here; only the SHA-256
 * hash is stored on the corresponding trigger row.</p>
 */
public record WorkflowCreatedResponse(
        UUID id,
        String name,
        WorkflowStatus status,
        int latestVersion,
        WebhookInfo webhook,
        Instant createdAt) {

    public record WebhookInfo(String url, boolean tokenShownOnce) {}
}
