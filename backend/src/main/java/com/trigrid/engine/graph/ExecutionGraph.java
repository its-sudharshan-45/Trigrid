package com.trigrid.engine.graph;

import com.trigrid.common.validation.NodeSpecRegistry;
import com.trigrid.workflow.dto.WorkflowDefinition;
import com.trigrid.workflow.dto.WorkflowEdge;
import com.trigrid.workflow.dto.WorkflowNode;
import com.trigrid.workflow.dto.WorkflowNodeData;
import com.trigrid.workflow.dto.WorkflowSettings;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Model of a workflow graph for sequential execution.
 *
 * <p>The MVP definition is a tree; this class keeps declaration order for
 * fan-out and condition branches so traversal order is deterministic across
 * restarts.</p>
 */
public final class ExecutionGraph {

    private final Map<String, GraphNode> nodesById;
    private final Map<String, List<GraphEdge>> outgoing;
    private final String triggerNodeId;
    private final Integer timeoutSeconds;
    private final com.trigrid.workflow.dto.WorkflowRetryPolicy retryPolicy;

    private ExecutionGraph(
            Map<String, GraphNode> nodesById,
            Map<String, List<GraphEdge>> outgoing,
            String triggerNodeId,
            Integer timeoutSeconds) {
        this(nodesById, outgoing, triggerNodeId, timeoutSeconds, null);
    }

    private ExecutionGraph(
            Map<String, GraphNode> nodesById,
            Map<String, List<GraphEdge>> outgoing,
            String triggerNodeId,
            Integer timeoutSeconds,
            com.trigrid.workflow.dto.WorkflowRetryPolicy retryPolicy) {
        this.retryPolicy = retryPolicy;
        this.nodesById = Collections.unmodifiableMap(nodesById);
        Map<String, List<GraphEdge>> immutableOutgoing = new LinkedHashMap<>();
        for (Map.Entry<String, List<GraphEdge>> entry : outgoing.entrySet()) {
            immutableOutgoing.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        this.outgoing = Collections.unmodifiableMap(immutableOutgoing);
        this.triggerNodeId = triggerNodeId;
        this.timeoutSeconds = timeoutSeconds;
    }

    public static ExecutionGraph from(WorkflowDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        String triggerId = null;
        List<WorkflowNode> rawNodes = definition.nodes();
        for (int index = 0; index < rawNodes.size(); index++) {
            WorkflowNode node = rawNodes.get(index);
            if (node == null) {
                throw new InvalidGraphException("Workflow definition contains a null node.");
            }
            String id = node.id();
            String type = node.type();
            if (id == null || id.isBlank() || type == null || type.isBlank()) {
                throw new InvalidGraphException("Workflow node is missing an id or type.");
            }
            if (nodes.containsKey(id)) {
                throw new InvalidGraphException("Duplicate workflow node id: " + id);
            }
            WorkflowNodeData data = node.data();
            String label = data == null ? null : data.label();
            var config = data == null ? null : data.config();
            nodes.put(id, new GraphNode(id, type, label, config, index, data == null ? null : data.retry()));
            if (NodeSpecRegistry.TRIGGER_TYPES.contains(type)) {
                if (triggerId != null) {
                    throw new InvalidGraphException("Workflow must contain exactly one trigger node.");
                }
                triggerId = id;
            }
        }
        if (triggerId == null) {
            throw new InvalidGraphException("Workflow must contain exactly one trigger node.");
        }

        Map<String, List<GraphEdge>> outgoing = new LinkedHashMap<>();
        for (String nodeId : nodes.keySet()) {
            outgoing.put(nodeId, new ArrayList<>());
        }
        List<WorkflowEdge> edges = definition.edges();
        for (WorkflowEdge edge : edges) {
            if (edge == null) {
                throw new InvalidGraphException("Workflow definition contains a null edge.");
            }
            String source = edge.source();
            String target = edge.target();
            if (source == null || target == null || !nodes.containsKey(source) || !nodes.containsKey(target)) {
                throw new InvalidGraphException("Workflow edge references an unknown node.");
            }
            if (source.equals(target)) {
                throw new InvalidGraphException("Workflow edge must not connect a node to itself.");
            }
            outgoing.get(source).add(new GraphEdge(target, edge.sourceHandle()));
        }

        WorkflowSettings settings = definition.settings();
        Integer timeoutSeconds = settings == null ? null : settings.timeoutSeconds();
        var rp = settings == null ? null : settings.retryPolicy();
        return new ExecutionGraph(nodes, outgoing, triggerId, timeoutSeconds, rp);
    }

    public String triggerNodeId() {
        return triggerNodeId;
    }

    public Integer timeoutSeconds() {
        return timeoutSeconds;
    }

    public com.trigrid.workflow.dto.WorkflowRetryPolicy retryPolicy() {
        return retryPolicy;
    }

    public GraphNode node(String nodeId) {
        GraphNode node = nodesById.get(nodeId);
        if (node == null) {
            throw new InvalidGraphException("Unknown workflow node: " + nodeId);
        }
        return node;
    }

    public boolean hasNode(String nodeId) {
        return nodesById.containsKey(nodeId);
    }

    public List<GraphEdge> outgoing(String nodeId) {
        List<GraphEdge> edges = outgoing.get(nodeId);
        if (edges == null) {
            throw new InvalidGraphException("Unknown workflow node: " + nodeId);
        }
        return edges;
    }

    public List<GraphEdge> outgoingForBranch(String nodeId, String branch) {
        List<GraphEdge> matching = new ArrayList<>();
        for (GraphEdge edge : outgoing(nodeId)) {
            if (branch.equals(edge.sourceHandle())) {
                matching.add(edge);
            }
        }
        return matching;
    }
}
