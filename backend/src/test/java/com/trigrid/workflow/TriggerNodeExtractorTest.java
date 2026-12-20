package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TriggerNodeExtractorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void extract_findsUniqueTriggerNodeAnyType_withConfigCopy() throws Exception {
        record Case(String nodeType, WorkflowTriggerType expectedType) {}
        for (Case testCase : new Case[] {
                new Case("TRIGGER_WEBHOOK", WorkflowTriggerType.WEBHOOK),
                new Case("TRIGGER_MANUAL", WorkflowTriggerType.MANUAL),
                new Case("TRIGGER_SCHEDULE", WorkflowTriggerType.SCHEDULE),
                new Case("TRIGGER_APP_EVENT", WorkflowTriggerType.APP_EVENT)}) {
            JsonNode definition = objectMapper.readTree("""
                    {
                      "schemaVersion": 1,
                      "nodes": [
                        { "id": "log_1", "type": "ACTION_LOG", "data": { "config": { "message": "hi" } } },
                        {
                          "id": "trigger_1",
                          "type": "%s",
                          "data": { "label": "Trigger", "config": { "key": "value" } }
                        }
                      ]
                    }
                    """.formatted(testCase.nodeType()));

            Optional<TriggerNodeExtractor.TriggerNodeSpec> result = TriggerNodeExtractor.extract(definition);

            assertThat(result).isPresent();
            TriggerNodeExtractor.TriggerNodeSpec spec = result.get();
            assertThat(spec.nodeId()).isEqualTo("trigger_1");
            assertThat(spec.type()).isEqualTo(testCase.expectedType());
            assertThat(spec.config().path("key").asText()).isEqualTo("value");

            // Config is defensively copied.
            ((ObjectNode) definition.path("nodes").get(1).path("data").path("config")).put("key", "mutated");
            assertThat(spec.config().path("key").asText()).isEqualTo("value");
        }
    }

    @Test
    void extract_missingOrNonObjectConfig_yieldsEmptyObjectConfig() throws Exception {
        JsonNode missingConfig = objectMapper.readTree("""
                { "schemaVersion": 1, "nodes": [ { "id": "t1", "type": "TRIGGER_MANUAL" } ] }
                """);
        JsonNode arrayConfig = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [ { "id": "t1", "type": "TRIGGER_WEBHOOK", "data": { "config": [] } } ]
                }
                """);

        assertThat(TriggerNodeExtractor.extract(missingConfig).orElseThrow().config().isObject()).isTrue();
        assertThat(TriggerNodeExtractor.extract(missingConfig).orElseThrow().config().isEmpty()).isTrue();
        assertThat(TriggerNodeExtractor.extract(arrayConfig).orElseThrow().config().isObject()).isTrue();
        assertThat(TriggerNodeExtractor.extract(arrayConfig).orElseThrow().config().isEmpty()).isTrue();
    }

    @Test
    void extract_noTrigger_returnsEmpty() throws Exception {
        JsonNode definition = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [ { "id": "log_1", "type": "ACTION_LOG", "data": { "config": { "message": "hi" } } } ]
                }
                """);

        assertThat(TriggerNodeExtractor.extract(definition)).isEmpty();
    }

    @Test
    void extract_multipleTriggers_returnsEmpty() throws Exception {
        JsonNode definition = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "nodes": [
                    { "id": "t1", "type": "TRIGGER_WEBHOOK", "data": { "config": {} } },
                    { "id": "t2", "type": "TRIGGER_MANUAL", "data": { "config": {} } }
                  ]
                }
                """);

        assertThat(TriggerNodeExtractor.extract(definition)).isEmpty();
    }

    @Test
    void extract_invalidTriggerId_returnsEmpty() throws Exception {
        JsonNode blankId = objectMapper.readTree("""
                { "nodes": [ { "id": "  ", "type": "TRIGGER_MANUAL" } ] }
                """);
        JsonNode numericId = objectMapper.readTree("""
                { "nodes": [ { "id": 7, "type": "TRIGGER_MANUAL" } ] }
                """);
        JsonNode missingId = objectMapper.readTree("""
                { "nodes": [ { "type": "TRIGGER_MANUAL" } ] }
                """);

        assertThat(TriggerNodeExtractor.extract(blankId)).isEmpty();
        assertThat(TriggerNodeExtractor.extract(numericId)).isEmpty();
        assertThat(TriggerNodeExtractor.extract(missingId)).isEmpty();
    }

    @Test
    void extract_malformedDefinitions_returnsEmpty() throws Exception {
        JsonNode arrayDefinition = objectMapper.readTree("[]");
        JsonNode missingNodes = objectMapper.readTree("{\"schemaVersion\":1}");
        JsonNode nonArrayNodes = objectMapper.readTree("{\"nodes\":\"not-an-array\"}");
        JsonNode nullNodeElement = objectMapper.readTree("{\"nodes\":[null,7]}");

        assertThat(TriggerNodeExtractor.extract(null)).isEmpty();
        assertThat(TriggerNodeExtractor.extract(JsonNodeFactory.instance.nullNode())).isEmpty();
        assertThat(TriggerNodeExtractor.extract(arrayDefinition)).isEmpty();
        assertThat(TriggerNodeExtractor.extract(missingNodes)).isEmpty();
        assertThat(TriggerNodeExtractor.extract(nonArrayNodes)).isEmpty();
        assertThat(TriggerNodeExtractor.extract(nullNodeElement)).isEmpty();
    }

    @Test
    void triggerType_mapsSupportedTypesAndRejectsOthers() throws Exception {
        assertThat(TriggerNodeExtractor.triggerType(objectMapper.getNodeFactory().textNode("TRIGGER_WEBHOOK")))
                .isEqualTo(WorkflowTriggerType.WEBHOOK);
        assertThat(TriggerNodeExtractor.triggerType(objectMapper.getNodeFactory().textNode("TRIGGER_MANUAL")))
                .isEqualTo(WorkflowTriggerType.MANUAL);
        assertThat(TriggerNodeExtractor.triggerType(objectMapper.getNodeFactory().textNode("TRIGGER_SCHEDULE")))
                .isEqualTo(WorkflowTriggerType.SCHEDULE);
        assertThat(TriggerNodeExtractor.triggerType(objectMapper.getNodeFactory().textNode("TRIGGER_APP_EVENT")))
                .isEqualTo(WorkflowTriggerType.APP_EVENT);
        assertThat(TriggerNodeExtractor.triggerType(objectMapper.getNodeFactory().textNode("CONDITION")))
                .isNull();
        assertThat(TriggerNodeExtractor.triggerType(objectMapper.getNodeFactory().textNode("TRIGGER_UNKNOWN")))
                .isNull();
        assertThat(TriggerNodeExtractor.triggerType(objectMapper.getNodeFactory().numberNode(1)))
                .isNull();
        assertThat(TriggerNodeExtractor.triggerType(null)).isNull();
    }
}
