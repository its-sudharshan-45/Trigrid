package com.trigrid.workflow.dto;

import com.trigrid.workflow.WorkflowStatus;
import com.trigrid.workflow.WorkflowTriggerType;
import java.time.Instant;
import java.util.UUID;

/**
 * Summary item returned by the workflow list endpoint.
 *
 * <p>{@code lastExecutionStatus} is populated once execution persistence is
 * available; until then it is omitted from JSON responses.</p>
 */
public record WorkflowSummaryResponse(
        UUID id,
        String name,
        String description,
        WorkflowStatus status,
        WorkflowTriggerType triggerType,
        int latestVersion,
        String lastExecutionStatus,
        Instant updatedAt) {}
