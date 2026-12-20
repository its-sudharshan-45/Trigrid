package com.trigrid.workflow.dto;

import java.util.List;

/**
 * Typed view of the workflow definition document stored in
 * {@code workflow_versions.definition}.
 *
 * <p>The document is intentionally transport-shaped ({@code schemaVersion},
 * {@code settings}, {@code nodes}, {@code edges}) so it can be serialized directly
 * for the canvas editor. Node-specific configuration stays as {@code JsonNode}
 * until the responsible handler or validator inspects it. Missing node/edge arrays
 * are normalized to empty immutable lists; semantic validation is performed by
 * {@code WorkflowValidator}.</p>
 */
public record WorkflowDefinition(
        int schemaVersion,
        WorkflowSettings settings,
        List<WorkflowNode> nodes,
        List<WorkflowEdge> edges) {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    public WorkflowDefinition {
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
        edges = edges == null ? List.of() : List.copyOf(edges);
    }
}
