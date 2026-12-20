package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.workflow.dto.WorkflowDefinition;
import com.trigrid.workflow.dto.WorkflowEdge;
import com.trigrid.workflow.dto.WorkflowNode;
import com.trigrid.workflow.dto.WorkflowNodeData;
import com.trigrid.workflow.dto.WorkflowPosition;
import com.trigrid.workflow.dto.WorkflowRetryPolicy;
import com.trigrid.workflow.dto.WorkflowSettings;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkflowDefinitionJsonMapperTest {

    private final ObjectMapper objectMapper = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final WorkflowDefinitionJsonMapper mapper = new WorkflowDefinitionJsonMapper(objectMapper);

    @Test
    void fromJson_mapsFullDefinition_andPreservesNodeConfigTrees() throws Exception {
        JsonNode source = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "settings": {
                    "timeoutSeconds": 300,
                    "retryPolicy": {
                      "maxRetries": 3,
                      "initialDelayMs": 5000,
                      "multiplier": 2.0,
                      "maxDelayMs": 60000
                    }
                  },
                  "nodes": [
                    {
                      "id": "trigger_1",
                      "type": "TRIGGER_WEBHOOK",
                      "position": { "x": 80, "y": 120 },
                      "data": { "label": "New customer", "config": {} }
                    },
                    {
                      "id": "cond_1",
                      "type": "CONDITION",
                      "position": { "x": 320, "y": 120 },
                      "data": {
                        "label": "Has email?",
                        "config": {
                          "logic": "AND",
                          "rules": [
                            { "left": "{{trigger.body.email}}", "operator": "IS_NOT_EMPTY" },
                            { "left": "{{trigger.body.age}}", "operator": "GREATER_THAN", "right": 18 }
                          ]
                        },
                        "retry": { "maxRetries": 1 }
                      }
                    }
                  ],
                  "edges": [
                    { "id": "e1", "source": "trigger_1", "target": "cond_1" },
                    { "id": "e2", "source": "cond_1", "sourceHandle": "true", "target": "email_1" }
                  ]
                }
                """);

        WorkflowDefinition definition = mapper.fromJson(source);

        assertThat(definition.schemaVersion()).isEqualTo(1);
        assertThat(definition.settings().timeoutSeconds()).isEqualTo(300);
        assertThat(definition.settings().retryPolicy().maxRetries()).isEqualTo(3);
        assertThat(definition.settings().retryPolicy().initialDelayMs()).isEqualTo(5000L);
        assertThat(definition.settings().retryPolicy().multiplier()).isEqualTo(2.0);
        assertThat(definition.settings().retryPolicy().maxDelayMs()).isEqualTo(60000L);
        assertThat(definition.settings().retryPolicy().jitter()).isNull();

        assertThat(definition.nodes()).hasSize(2);
        WorkflowNode triggerNode = definition.nodes().get(0);
        assertThat(triggerNode.id()).isEqualTo("trigger_1");
        assertThat(triggerNode.type()).isEqualTo("TRIGGER_WEBHOOK");
        assertThat(triggerNode.position()).isEqualTo(new WorkflowPosition(80.0, 120.0));
        assertThat(triggerNode.data().label()).isEqualTo("New customer");
        assertThat(triggerNode.data().config().isObject()).isTrue();
        assertThat(triggerNode.data().config().isEmpty()).isTrue();

        WorkflowNode conditionNode = definition.nodes().get(1);
        assertThat(conditionNode.data().config().path("logic").asText()).isEqualTo("AND");
        assertThat(conditionNode.data().config().path("rules").get(1).path("right").asInt()).isEqualTo(18);
        assertThat(conditionNode.data().retry().maxRetries()).isEqualTo(1);
        assertThat(conditionNode.data().retry().jitter()).isNull();

        assertThat(definition.edges()).hasSize(2);
        assertThat(definition.edges().get(0).sourceHandle()).isNull();
        assertThat(definition.edges().get(1).sourceHandle()).isEqualTo("true");
    }

    @Test
    void toJson_thenFromJson_preservesDefinitionAndPartiallyPopulatedPolicies() {
        ObjectNode config = JsonNodeFactory.instance.objectNode();
        config.put("message", "Hello {{trigger.body.name}}");
        WorkflowDefinition original = new WorkflowDefinition(
                WorkflowDefinition.CURRENT_SCHEMA_VERSION,
                new WorkflowSettings(
                        300,
                        new WorkflowRetryPolicy(3, 5000L, 2.0, 60000L, 0.1)),
                List.of(new WorkflowNode(
                        "log_1",
                        "ACTION_LOG",
                        new WorkflowPosition(560.5, 240.25),
                        new WorkflowNodeData(
                                "Log message",
                                config,
                                new WorkflowRetryPolicy(2, null, null, null, null)))),
                List.of(new WorkflowEdge("e1", "trigger_1", "log_1", null)));

        JsonNode json = mapper.toJson(original);

        assertThat(json.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(json.path("settings").path("retryPolicy").path("jitter").asDouble()).isEqualTo(0.1);
        assertThat(json.path("nodes").get(0).path("data").path("config").path("message").asText())
                .isEqualTo("Hello {{trigger.body.name}}");
        assertThat(json.path("nodes").get(0).path("data").path("retry").has("maxRetries")).isTrue();
        assertThat(json.path("nodes").get(0).path("data").path("retry").has("jitter")).isFalse();
        assertThat(json.path("edges").get(0).has("sourceHandle")).isFalse();

        assertThat(mapper.fromJson(json)).isEqualTo(original);
    }

    @Test
    void fromJson_normalizesMissingCollectionsAndNullConfig() throws Exception {
        JsonNode source = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "trigger_1", "type": "TRIGGER_MANUAL", "data": { "config": null } },
                    { "id": "empty_data", "type": "ACTION_LOG" }
                  ]
                }
                """);

        WorkflowDefinition definition = mapper.fromJson(source);

        assertThat(definition.settings()).isNull();
        assertThat(definition.edges()).isEmpty();
        assertThat(definition.nodes()).hasSize(2);
        assertThat(definition.nodes().get(0).data().config().isObject()).isTrue();
        assertThat(definition.nodes().get(0).data().config().isEmpty()).isTrue();
        assertThat(definition.nodes().get(1).data()).isNull();
    }

    @Test
    void toJson_omitsNullOptionalFields_andWritesEmptyCollections() {
        WorkflowDefinition definition = new WorkflowDefinition(1, null, null, null);

        JsonNode json = mapper.toJson(definition);

        assertThat(json.has("settings")).isFalse();
        assertThat(json.path("nodes").isArray()).isTrue();
        assertThat(json.path("nodes")).isEmpty();
        assertThat(json.path("edges").isArray()).isTrue();
        assertThat(json.path("edges")).isEmpty();
    }

    @Test
    void fromJson_copiesConfigTrees_awayFromSourceMutation() throws Exception {
        JsonNode source = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    {
                      "id": "email_1",
                      "type": "ACTION_SEND_EMAIL",
                      "data": { "config": { "to": "{{trigger.body.email}}" } }
                    }
                  ]
                }
                """);

        WorkflowDefinition definition = mapper.fromJson(source);
        ((ObjectNode) source.at("/nodes/0/data/config")).put("to", "attacker@example.com");

        assertThat(definition.nodes().get(0).data().config().path("to").asText())
                .isEqualTo("{{trigger.body.email}}");
    }

    @Test
    void fromJson_ignoresUnknownDefinitionFields_butKeepsArbitraryNodeConfig() throws Exception {
        JsonNode source = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "futureTopLevelFlag": true,
                  "nodes": [
                    {
                      "id": "log_1",
                      "type": "ACTION_LOG",
                      "futureNodeFlag": "ignored",
                      "data": {
                        "label": "Log",
                        "config": { "message": "hi", "futureConfigOption": 42 }
                      }
                    }
                  ]
                }
                """);

        WorkflowDefinition definition = mapper.fromJson(source);

        assertThat(definition.nodes()).hasSize(1);
        JsonNode config = definition.nodes().get(0).data().config();
        assertThat(config.path("message").asText()).isEqualTo("hi");
        assertThat(config.path("futureConfigOption").asInt()).isEqualTo(42);
    }

    @Test
    void fromJson_rejectsMissingOrNonObjectAndWronglyTypedDocuments() throws Exception {
        assertThatThrownBy(() -> mapper.fromJson(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JSON object");
        assertThatThrownBy(() -> mapper.fromJson(objectMapper.readTree("[]")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JSON object");
        assertThatThrownBy(() -> mapper.fromJson(objectMapper.readTree(
                        "{\"schemaVersion\":1,\"nodes\":\"not-an-array\"}")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid");
    }

    @Test
    void toJson_rejectsNullDefinition() {
        assertThatThrownBy(() -> mapper.toJson(null))
                .isInstanceOf(NullPointerException.class);
    }
}
