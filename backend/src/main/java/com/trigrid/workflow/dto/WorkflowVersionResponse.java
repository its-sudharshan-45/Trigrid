package com.trigrid.workflow.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/**
 * Full representation of a single immutable workflow version.
 */
public record WorkflowVersionResponse(
        int number,
        String changeNote,
        Instant createdAt,
        int schemaVersion,
        WorkflowDefinition definition,
        @JsonProperty("isActive") boolean isActive) {}
