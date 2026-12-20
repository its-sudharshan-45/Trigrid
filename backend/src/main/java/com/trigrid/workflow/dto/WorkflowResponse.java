package com.trigrid.workflow.dto;

import com.trigrid.workflow.WorkflowStatus;
import com.trigrid.workflow.WorkflowTriggerType;
import java.time.Instant;
import java.util.UUID;

/**
 * Full workflow metadata and the active (or latest) version definition.
 */
public record WorkflowResponse(
        UUID id,
        String name,
        String description,
        WorkflowStatus status,
        int latestVersion,
        Integer activeVersion,
        WorkflowDefinition definition,
        TriggerInfo trigger,
        Instant createdAt,
        Instant updatedAt) {

    public record TriggerInfo(WorkflowTriggerType type, boolean enabled) {}
}
