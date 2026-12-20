package com.trigrid.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

/**
 * Display metadata and type-specific configuration for a workflow node.
 *
 * <p>The config tree is defensively copied on construction so callers cannot
 * mutate a DTO after it has been mapped or validated.</p>
 */
public record WorkflowNodeData(
        String label,
        JsonNode config,
        WorkflowRetryPolicy retry) {

    public WorkflowNodeData {
        config = config == null || config.isNull() || config.isMissingNode()
                ? JsonNodeFactory.instance.objectNode()
                : config.deepCopy();
    }
}
