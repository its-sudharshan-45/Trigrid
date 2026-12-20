package com.trigrid.workflow.dto;

/**
 * A single node in the workflow graph. {@code type} remains a string so validation
 * can report unsupported node types with the node's ID instead of failing JSON
 * deserialization. {@code config} is kept as a JSON tree because each node type
 * owns its configuration schema and is validated by its handler/engine component.
 */
public record WorkflowNode(
        String id,
        String type,
        WorkflowPosition position,
        WorkflowNodeData data) {}
