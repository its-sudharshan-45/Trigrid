package com.trigrid.engine.graph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.workflow.WorkflowDefinitionJsonMapper;
import com.trigrid.workflow.dto.WorkflowDefinition;
import org.junit.jupiter.api.Test;

class ExecutionGraphTest {

    private final WorkflowDefinitionJsonMapper mapper =
            new WorkflowDefinitionJsonMapper(new ObjectMapper());

    private WorkflowDefinition definition(String json) throws Exception {
        return mapper.fromJson(new ObjectMapper().readTree(json));
    }

    @Test
    void buildsGraphWithTriggerAndBranchEdges() throws Exception {
        WorkflowDefinition def = definition("""
                {
                  "schemaVersion": 1,
                  "settings": { "timeoutSeconds": 60 },
                  "nodes": [
                    { "id": "trig", "type": "TRIGGER_MANUAL", "data": { "label": "Manual", "config": {} } },
                    { "id": "cond", "type": "CONDITION", "data": { "label": "Check", "config": {} } },
                    { "id": "a", "type": "ACTION_LOG", "data": { "label": "A", "config": {} } },
                    { "id": "b", "type": "ACTION_LOG", "data": { "label": "B", "config": {} } }
                  ],
                  "edges": [
                    { "id": "e1", "source": "trig", "target": "cond" },
                    { "id": "e2", "source": "cond", "target": "a", "sourceHandle": "true" },
                    { "id": "e3", "source": "cond", "target": "b", "sourceHandle": "false" }
                  ]
                }
                """);

        ExecutionGraph graph = ExecutionGraph.from(def);

        assertThat(graph.triggerNodeId()).isEqualTo("trig");
        assertThat(graph.timeoutSeconds()).isEqualTo(60);
        assertThat(graph.outgoing("trig")).extracting(GraphEdge::target).containsExactly("cond");
        assertThat(graph.outgoingForBranch("cond", "true")).extracting(GraphEdge::target).containsExactly("a");
        assertThat(graph.outgoingForBranch("cond", "false")).extracting(GraphEdge::target).containsExactly("b");
        assertThat(graph.node("a").order()).isEqualTo(2);
    }

    @Test
    void rejectsMissingTrigger() throws Exception {
        WorkflowDefinition def = definition("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "a", "type": "ACTION_LOG", "data": { "label": "A", "config": {} } }
                  ],
                  "edges": []
                }
                """);

        assertThatThrownBy(() -> ExecutionGraph.from(def))
                .isInstanceOf(InvalidGraphException.class);
    }

    @Test
    void rejectsEdgeToUnknownNodeAndSelfLoopAndDuplicates() throws Exception {
        WorkflowDefinition unknown = definition("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "trig", "type": "TRIGGER_MANUAL", "data": { "label": "M", "config": {} } }
                  ],
                  "edges": [ { "id": "e1", "source": "trig", "target": "ghost" } ]
                }
                """);
        assertThatThrownBy(() -> ExecutionGraph.from(unknown))
                .isInstanceOf(InvalidGraphException.class);

        WorkflowDefinition selfLoop = definition("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "trig", "type": "TRIGGER_MANUAL", "data": { "label": "M", "config": {} } }
                  ],
                  "edges": [ { "id": "e1", "source": "trig", "target": "trig" } ]
                }
                """);
        assertThatThrownBy(() -> ExecutionGraph.from(selfLoop))
                .isInstanceOf(InvalidGraphException.class);

        WorkflowDefinition duplicate = definition("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "trig", "type": "TRIGGER_MANUAL", "data": { "label": "M", "config": {} } },
                    { "id": "trig", "type": "ACTION_LOG", "data": { "label": "A", "config": {} } }
                  ],
                  "edges": []
                }
                """);
        assertThatThrownBy(() -> ExecutionGraph.from(duplicate))
                .isInstanceOf(InvalidGraphException.class);
    }
}
