package com.trigrid.workflow.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/**
 * One entry in a workflow's version history.
 *
 * <p>{@code isActive} is true only when the workflow is currently {@code ACTIVE}
 * and this version is the one its triggers execute.</p>
 */
public record WorkflowVersionSummaryResponse(
        int number,
        String changeNote,
        Instant createdAt,
        @JsonProperty("isActive") boolean isActive) {}
