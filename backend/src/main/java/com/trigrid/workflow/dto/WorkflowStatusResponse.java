package com.trigrid.workflow.dto;

import com.trigrid.workflow.WorkflowStatus;
import java.util.UUID;

/**
 * Response returned after activating or deactivating a workflow.
 * {@code webhookSecret} is non-null only when a webhook HMAC secret was
 * newly provisioned at activation (Phase 7) and is shown exactly once.
 */
public record WorkflowStatusResponse(
        UUID id, WorkflowStatus status, Integer activeVersion, String webhookSecret) {

    public WorkflowStatusResponse(UUID id, WorkflowStatus status, Integer activeVersion) {
        this(id, status, activeVersion, null);
    }
}
