package com.trigrid.engine.graph;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

/** Immutable runtime view of one node from a workflow definition. */
public record GraphNode(String id, String type, String label, JsonNode config, int order) {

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
