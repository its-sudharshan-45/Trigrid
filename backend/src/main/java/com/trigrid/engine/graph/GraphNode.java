package com.trigrid.engine.graph;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.trigrid.workflow.dto.WorkflowRetryPolicy;

/** Immutable runtime view of one node from a workflow definition. */
public record GraphNode(String id, String type, String label, JsonNode config, int order, WorkflowRetryPolicy retry) {

    public GraphNode(String id, String type, String label, JsonNode config, int order) {
        this(id, type, label, config, order, null);
    }

    public GraphNode {
        config = config == null || config.isNull() || config.isMissingNode()
                ? JsonNodeFactory.instance.objectNode()
                : config.deepCopy();
    }

    @Override
    public JsonNode config() {
        return config.deepCopy();
    }
}
