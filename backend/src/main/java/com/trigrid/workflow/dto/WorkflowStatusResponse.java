package com.trigrid.workflow.dto;

import com.trigrid.workflow.WorkflowStatus;
import java.util.UUID;

/**
 * Response returned after activating or deactivating a workflow.
 */
public record WorkflowStatusResponse(
        UUID id, WorkflowStatus status, Integer activeVersion) {}
