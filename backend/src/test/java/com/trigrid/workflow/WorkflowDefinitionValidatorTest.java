package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.common.port.IntegrationOwnershipPort;
import com.trigrid.workflow.WorkflowValidator.ValidationError;
import com.trigrid.workflow.WorkflowValidator.ValidationResult;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class WorkflowDefinitionValidatorTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_OWNER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID INTEGRATION_ID = UUID.fromString("7d9c2f41-3b55-4f0e-a2c8-1e0b9d6a4c33");
    private static final UUID OTHER_INTEGRATION_ID = UUID.fromString("8e0d3a52-4c66-4f1f-b3d9-2f1c0e7b5d44");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WorkflowDefinitionValidator allowAllValidator =
            new WorkflowDefinitionValidator(objectMapper, (integrationId, ownerId) -> true);

    // ---- VAL-01..VAL-12 ----

    @Test
    void validate_full_returnsValid_forCompleteDefinition() {
        ValidationResult result = validateFull(baseDefinition());

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void validate_full_acceptsDocumentedCustomerOnboardingExample() throws Exception {
        JsonNode definition = objectMapper.readTree("""
                {
                  "schemaVersion": 1,
                  "settings": {
                    "timeoutSeconds": 300,
                    "retryPolicy": { "maxRetries": 3, "initialDelayMs": 5000, "multiplier": 2.0,
                                     "maxDelayMs": 60000, "jitter": 0.1 }
                  },
                  "nodes": [
                    { "id": "trigger_1", "type": "TRIGGER_WEBHOOK",
                      "position": { "x": 60, "y": 140 }, "data": { "label": "New customer", "config": {} } },
                    { "id": "cond_1", "type": "CONDITION",
                      "position": { "x": 300, "y": 140 },
                      "data": { "label": "Has email?", "config": {
                        "logic": "AND",
                        "rules": [ { "left": "{{trigger.body.email}}", "operator": "IS_NOT_EMPTY" } ] } } },
                    { "id": "email_1", "type": "ACTION_SEND_EMAIL",
                      "position": { "x": 560, "y": 60 },
                      "data": { "label": "Welcome email", "config": {
                        "integrationId": "7d9c2f41-3b55-4f0e-a2c8-1e0b9d6a4c33",
                        "to": "{{trigger.body.email}}",
                        "subject": "Welcome, {{trigger.body.name}}!",
                        "body": "Thanks for joining Trigrid." } } },
                    { "id": "db_1", "type": "ACTION_DATABASE",
                      "position": { "x": 820, "y": 60 },
                      "data": { "label": "Save customer", "config": {
                        "operation": "UPSERT", "collection": "customers",
                        "key": "{{trigger.body.email}}",
                        "fields": { "name": "{{trigger.body.name}}",
                                    "emailStatus": "{{nodes.email_1.output.status}}" } } } },
                    { "id": "log_1", "type": "ACTION_LOG",
                      "position": { "x": 560, "y": 240 },
                      "data": { "label": "Log invalid", "config": {
                        "level": "WARN", "message": "Customer payload had no email" } } }
                  ],
                  "edges": [
                    { "id": "e1", "source": "trigger_1", "target": "cond_1" },
                    { "id": "e2", "source": "cond_1", "sourceHandle": "true", "target": "email_1" },
                    { "id": "e3", "source": "email_1", "target": "db_1" },
                    { "id": "e4", "source": "cond_1", "sourceHandle": "false", "target": "log_1" }
                  ]
                }
                """);

        ValidationResult result = validateFull(definition);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void validate_full_reportsNoTrigger_whenNoTriggerNodeExists() {
        ObjectNode definition = definitionWithNodes(
                node("log_1", "ACTION_LOG", "{\"message\":\"ok\"}"),
                node("log_2", "ACTION_LOG", "{\"message\":\"ok\"}"));
        addEdge(definition, "log_1", "log_2");

        assertHasCode(validateFull(definition), "NO_TRIGGER");
    }

    @Test
    void validate_full_reportsMultipleTriggers_whenMoreThanOneTriggerExists() {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("trigger_2", "TRIGGER_WEBHOOK", "{}"),
                node("log_1", "ACTION_LOG", "{\"message\":\"ok\"}"));
        addEdge(definition, "trigger_1", "log_1");

        assertHasCode(validateFull(definition), "MULTIPLE_TRIGGERS");
    }

    @Test
    void validate_full_reportsInvalidEdge_whenEdgeReferencesMissingNode() {
        ObjectNode definition = baseDefinition();
        addEdge(definition, "log_1", "missing_1");

        ValidationResult result = validateFull(definition);

        assertHasCode(result, "INVALID_EDGE");
        assertThat(result.errors()).anySatisfy(error -> {
            assertThat(error.code()).isEqualTo("INVALID_EDGE");
            assertThat(error.message()).contains("missing_1");
        });
    }

    @Test
    void validate_full_reportsInvalidEdge_forSelfLoop() {
        ObjectNode definition = baseDefinition();
        addEdge(definition, "log_1", "log_1");

        assertHasCode(validateFull(definition), "INVALID_EDGE");
    }

    @Test
    void validate_full_reportsCycle_whenGraphContainsALoop() {
        ObjectNode definition = baseDefinition();
        ObjectNode cycleA = node("cycle_a", "ACTION_LOG", "{\"message\":\"a\"}");
        ObjectNode cycleB = node("cycle_b", "ACTION_LOG", "{\"message\":\"b\"}");
        ((ArrayNode) definition.get("nodes")).add(cycleA);
        ((ArrayNode) definition.get("nodes")).add(cycleB);
        addEdge(definition, "cycle_a", "cycle_b");
        addEdge(definition, "cycle_b", "cycle_a");

        assertHasCode(validateFull(definition), "CYCLE_DETECTED");
    }

    @Test
    void validate_full_reportsUnreachableNode_whenActionIsDisconnected() {
        ObjectNode definition = baseDefinition();
        ((ArrayNode) definition.get("nodes"))
                .add(node("log_2", "ACTION_LOG", "{\"message\":\"disconnected\"}"));

        ValidationResult result = validateFull(definition);

        assertHasCode(result, "UNREACHABLE_NODE");
        assertThat(result.errors()).anySatisfy(error -> {
            assertThat(error.nodeId()).isEqualTo("log_2");
            assertThat(error.message()).isEqualTo("Node is not connected to the trigger");
        });
    }

    @Test
    void validate_full_reportsMultipleIncomingEdges_whenNodeHasTwoParents() {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("log_1", "ACTION_LOG", "{\"message\":\"first\"}"),
                node("log_2", "ACTION_LOG", "{\"message\":\"second\"}"));
        addEdge(definition, "trigger_1", "log_1");
        addEdge(definition, "trigger_1", "log_2");
        addEdge(definition, "log_1", "log_2");

        ValidationResult result = validateFull(definition);

        assertHasCode(result, "MULTIPLE_INCOMING_EDGES");
        assertThat(result.errors()).anySatisfy(error -> {
            assertThat(error.code()).isEqualTo("MULTIPLE_INCOMING_EDGES");
            assertThat(error.nodeId()).isEqualTo("log_2");
        });
    }

    @Test
    void validate_full_reportsMissingField_whenEmailLacksRecipient() {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("email_1", "ACTION_SEND_EMAIL",
                        "{\"integrationId\":\"7d9c2f41-3b55-4f0e-a2c8-1e0b9d6a4c33\","
                                + "\"subject\":\"Hi\",\"body\":\"Body\"}"));
        addEdge(definition, "trigger_1", "email_1");

        ValidationResult result = validateFull(definition);

        assertHasCode(result, "MISSING_FIELD");
        assertThat(result.errors()).anySatisfy(error -> {
            assertThat(error.nodeId()).isEqualTo("email_1");
            assertThat(error.code()).isEqualTo("MISSING_FIELD");
            assertThat(error.message()).isEqualTo("'to' is required");
        });
    }

    @Test
    void validate_full_reportsInvalidExpression_whenReferencingDownstreamNode() {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("log_1", "ACTION_LOG", "{\"message\":\"{{nodes.log_2.output.status}}\"}"),
                node("log_2", "ACTION_LOG", "{\"message\":\"done\"}"));
        addEdge(definition, "trigger_1", "log_1");
        addEdge(definition, "log_1", "log_2");

        ValidationResult result = validateFull(definition);

        assertHasCode(result, "INVALID_EXPRESSION");
        assertThat(result.errors()).anySatisfy(error -> {
            assertThat(error.nodeId()).isEqualTo("log_1");
            assertThat(error.code()).isEqualTo("INVALID_EXPRESSION");
        });
    }

    @Test
    void validate_full_reportsIntegrationNotOwned_whenPortRejectsOwnership() {
        AtomicReference<UUID> queriedIntegration = new AtomicReference<>();
        AtomicReference<UUID> queriedOwner = new AtomicReference<>();
        WorkflowDefinitionValidator validator = new WorkflowDefinitionValidator(
                objectMapper, (integrationId, ownerId) -> {
                    queriedIntegration.set(integrationId);
                    queriedOwner.set(ownerId);
                    return false;
                });
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("email_1", "ACTION_SEND_EMAIL",
                        "{\"integrationId\":\"" + INTEGRATION_ID
                                + "\",\"to\":\"a@example.com\",\"subject\":\"Hi\",\"body\":\"Hello\"}"));
        addEdge(definition, "trigger_1", "email_1");

        ValidationResult result = validator.validate(definition, OWNER_ID, true);

        assertHasCode(result, "INTEGRATION_NOT_OWNED");
        assertThat(result.errors()).anySatisfy(error -> {
            assertThat(error.nodeId()).isEqualTo("email_1");
            assertThat(error.code()).isEqualTo("INTEGRATION_NOT_OWNED");
        });
        assertThat(queriedIntegration.get()).isEqualTo(INTEGRATION_ID);
        assertThat(queriedOwner.get()).isEqualTo(OWNER_ID);
    }

    @Test
    void validate_full_failsClosed_whenOwnershipPortIsUnavailable() {
        WorkflowDefinitionValidator validator = new WorkflowDefinitionValidator(
                objectMapper, (IntegrationOwnershipPort) null);
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("email_1", "ACTION_SEND_EMAIL",
                        "{\"integrationId\":\"" + INTEGRATION_ID
                                + "\",\"to\":\"a@example.com\",\"subject\":\"Hi\",\"body\":\"Hello\"}"));
        addEdge(definition, "trigger_1", "email_1");

        assertHasCode(validator.validate(definition, OWNER_ID, true), "INTEGRATION_NOT_OWNED");
    }

    @Test
    void validate_full_reportsUnknownNodeType_forUnsupportedType() {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("script_1", "ACTION_RUN_SCRIPT", "{}"));
        addEdge(definition, "trigger_1", "script_1");

        ValidationResult result = validateFull(definition);

        assertHasCode(result, "UNKNOWN_NODE_TYPE");
        assertThat(result.errors()).anySatisfy(error -> {
            assertThat(error.nodeId()).isEqualTo("script_1");
            assertThat(error.code()).isEqualTo("UNKNOWN_NODE_TYPE");
        });
    }

    @Test
    void validate_full_collectsMultipleProblemsAtOnce() {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("email_1", "ACTION_SEND_EMAIL",
                        "{\"integrationId\":\"" + INTEGRATION_ID
                                + "\",\"subject\":\"Hi\",\"body\":\"Body\"}"),
                node("log_2", "ACTION_LOG", "{\"message\":\"{{ T(java.lang.Runtime) }}\"}"));
        addEdge(definition, "trigger_1", "email_1");
        addEdge(definition, "trigger_1", "missing_1");

        ValidationResult result = validateFull(definition);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).extracting(ValidationError::code)
                .contains("MISSING_FIELD", "UNREACHABLE_NODE", "INVALID_EDGE", "INVALID_EXPRESSION");
    }

    @Test
    void validate_full_reportsLimitError_whenDefinitionHasMoreThan100Nodes() {
        ObjectNode definition = objectMapper.createObjectNode();
        definition.put("schemaVersion", 1);
        ArrayNode nodes = definition.putArray("nodes");
        nodes.add(node("trigger_1", "TRIGGER_MANUAL", "{}"));
        for (int i = 0; i < 100; i++) {
            nodes.add(node("log_" + i, "ACTION_LOG", "{\"message\":\"ok\"}"));
        }
        definition.putArray("edges");

        ValidationResult result = validateFull(definition);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(error -> {
            assertThat(error.code()).isEqualTo("INVALID_CONFIG");
            assertThat(error.message()).contains("100 nodes");
        });
    }

    // ---- Light validation (draft save) ----

    @Test
    void validate_light_acceptsIncompleteDraftGraph() {
        ObjectNode definition = definitionWithNodes(
                node("email_1", "ACTION_SEND_EMAIL", "{}"));
        addEdge(definition, "email_1", "not_created_yet");

        ValidationResult result = allowAllValidator.validate(definition, OWNER_ID, false);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void validate_light_stillRejectsUnknownNodeTypesAndMalformedShape() {
        ObjectNode unknownType = definitionWithNodes(node("script_1", "ACTION_RUN_SCRIPT", "{}"));
        assertHasCode(allowAllValidator.validate(unknownType, OWNER_ID, false), "UNKNOWN_NODE_TYPE");

        ObjectNode duplicateIds = definitionWithNodes(
                node("log_1", "ACTION_LOG", "{}"), node("log_1", "ACTION_LOG", "{}"));
        assertHasCode(allowAllValidator.validate(duplicateIds, OWNER_ID, false), "INVALID_CONFIG");

        ObjectNode badId = definitionWithNodes(node("bad id!", "ACTION_LOG", "{}"));
        assertHasCode(allowAllValidator.validate(badId, OWNER_ID, false), "INVALID_CONFIG");

        ObjectNode nonObjectNode = definitionWithNodes();
        ((ArrayNode) nonObjectNode.get("nodes")).add("not-an-object");
        assertHasCode(allowAllValidator.validate(nonObjectNode, OWNER_ID, false), "INVALID_CONFIG");

        ObjectNode badConfig = objectMapper.createObjectNode();
        badConfig.put("schemaVersion", 1);
        ObjectNode node = badConfig.putArray("nodes").addObject();
        node.put("id", "log_1");
        node.put("type", "ACTION_LOG");
        node.putObject("data").put("config", "not-an-object");
        assertHasCode(allowAllValidator.validate(badConfig, OWNER_ID, false), "INVALID_CONFIG");
    }

    @Test
    void validate_rejectsNullAndNonObjectDefinitions() {
        assertHasCode(allowAllValidator.validate(null, OWNER_ID, false), "MISSING_FIELD");
        assertHasCode(allowAllValidator.validate(objectMapper.createArrayNode(), OWNER_ID, true),
                "INVALID_CONFIG");
    }

    @Test
    void validate_rejectsMalformedTopLevelCollectionsAndEdges() {
        ObjectNode badNodes = objectMapper.createObjectNode();
        badNodes.put("schemaVersion", 1);
        badNodes.put("nodes", "not-an-array");
        assertHasCode(allowAllValidator.validate(badNodes, OWNER_ID, true), "INVALID_CONFIG");

        ObjectNode badEdges = baseDefinition();
        badEdges.put("edges", "not-an-array");
        assertHasCode(allowAllValidator.validate(badEdges, OWNER_ID, true), "INVALID_CONFIG");

        ObjectNode missingEdgeFields = baseDefinition();
        ((ArrayNode) missingEdgeFields.get("edges")).addObject().put("id", "e9");
        assertHasCode(allowAllValidator.validate(missingEdgeFields, OWNER_ID, true), "INVALID_EDGE");

        ObjectNode nonObjectEdge = baseDefinition();
        ((ArrayNode) nonObjectEdge.get("edges")).add("not-an-object");
        assertHasCode(allowAllValidator.validate(nonObjectEdge, OWNER_ID, true), "INVALID_EDGE");
    }

    @Test
    void validate_reportsDefinitionSizeAndCountLimits() {
        ObjectNode huge = baseDefinition();
        ((ObjectNode) huge.get("nodes").get(1).get("data")).put("label", "x".repeat(512 * 1024));
        assertThat(allowAllValidator.validate(huge, OWNER_ID, false).errors())
                .anySatisfy(error -> {
                    assertThat(error.code()).isEqualTo("INVALID_CONFIG");
                    assertThat(error.message()).contains("512 KB");
                });

        ObjectNode tooManyEdges = baseDefinition();
        for (int i = 0; i < 200; i++) {
            addEdge(tooManyEdges, "log_1", "log_1");
        }
        assertThat(allowAllValidator.validate(tooManyEdges, OWNER_ID, false).errors())
                .anySatisfy(error -> {
                    assertThat(error.code()).isEqualTo("INVALID_CONFIG");
                    assertThat(error.message()).contains("200 edges");
                });
    }

    // ---- Node configuration rules ----

    @Test
    void validate_full_checksScheduleConfiguration() {
        assertValidSingleNode(node("trigger_1", "TRIGGER_SCHEDULE",
                "{\"cron\":\"0 0 9 * * *\",\"timezone\":\"Asia/Kolkata\"}"));
        assertValidSingleNode(node("trigger_1", "TRIGGER_SCHEDULE", "{\"intervalSeconds\":60}"));

        assertHasCode(validateSingleNode(node("trigger_1", "TRIGGER_SCHEDULE", "{}")), "MISSING_FIELD");
        assertHasCode(validateSingleNode(node("trigger_1", "TRIGGER_SCHEDULE",
                "{\"intervalSeconds\":59}")), "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "TRIGGER_SCHEDULE",
                "{\"intervalSeconds\":\"60\"}")), "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "TRIGGER_SCHEDULE",
                "{\"cron\":\"not a cron\"}")), "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "TRIGGER_SCHEDULE",
                "{\"cron\":\"0 0 9 * * *\",\"timezone\":\"Nonexistent/Zone\"}")), "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "TRIGGER_SCHEDULE",
                "{\"cron\":\"0 0 9 * * *" + " ".repeat(90) + "\"}")), "INVALID_CONFIG");
    }

    @Test
    void validate_full_checksAppEventAndWebhookConfiguration() {
        assertValidSingleNode(node("trigger_1", "TRIGGER_APP_EVENT",
                "{\"eventName\":\"USER_REGISTERED\"}"));
        assertValidSingleNode(node("trigger_1", "TRIGGER_WEBHOOK", "{\"requireSignature\":true}"));

        assertHasCode(validateSingleNode(node("trigger_1", "TRIGGER_APP_EVENT", "{}")), "MISSING_FIELD");
        assertHasCode(validateSingleNode(node("trigger_1", "TRIGGER_APP_EVENT",
                "{\"eventName\":\"UNKNOWN_EVENT\"}")), "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "TRIGGER_WEBHOOK",
                "{\"requireSignature\":\"yes\"}")), "INVALID_CONFIG");
    }

    @Test
    void validate_full_checksConditionConfiguration() {
        String validCondition = "{\"logic\":\"AND\",\"rules\":["
                + "{\"left\":\"{{trigger.body.email}}\",\"operator\":\"IS_NOT_EMPTY\"},"
                + "{\"left\":\"{{trigger.body.age}}\",\"operator\":\"GREATER_THAN\",\"right\":18}]}";
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("cond_1", "CONDITION", validCondition),
                node("log_1", "ACTION_LOG", "{\"message\":\"ok\"}"));
        addEdge(definition, "trigger_1", "cond_1");
        addEdge(definition, "cond_1", "log_1", "true");
        assertThat(validateFull(definition).valid()).isTrue();

        ObjectNode conditionNoLogic = baseDefinition();
        ((ObjectNode) conditionNoLogic.get("nodes").get(1)).put("type", "CONDITION");
        ((ObjectNode) conditionNoLogic.get("nodes").get(1)).put("id", "cond_1");
        ((ObjectNode) conditionNoLogic.get("nodes").get(1)).set("data",
                node("cond_1", "CONDITION", "{\"rules\":[]}").get("data"));
        assertHasCode(validateFull(conditionNoLogic), "MISSING_FIELD");

        assertInvalidConditionConfig("{\"logic\":\"XOR\",\"rules\":[{\"left\":\"a\",\"operator\":\"EQUALS\",\"right\":1}]}");
        assertInvalidConditionConfig("{\"logic\":\"AND\",\"rules\":[]}");
        assertInvalidConditionConfig("{\"logic\":\"AND\",\"rules\":[{\"operator\":\"EQUALS\",\"right\":1}]}");
        assertInvalidConditionConfig("{\"logic\":\"AND\",\"rules\":[{\"left\":\"a\",\"operator\":\"LIKE\",\"right\":1}]}");
        assertInvalidConditionConfig("{\"logic\":\"AND\",\"rules\":[{\"left\":\"a\",\"operator\":\"EQUALS\"}]}");
        assertInvalidConditionConfig("{\"logic\":\"AND\",\"rules\":[{\"left\":\"a\",\"operator\":\"EQUALS\",\"right\":{}}]}");
    }

    @Test
    void validate_full_checksHttpDatabaseNotificationDelayAndLogConfiguration() {
        assertValidSingleNode(node("trigger_1", "ACTION_HTTP_REQUEST",
                "{\"method\":\"GET\",\"url\":\"https://example.com\"}"));
        assertValidSingleNode(node("trigger_1", "ACTION_DATABASE",
                "{\"operation\":\"READ\",\"collection\":\"customers_1\",\"key\":\"id\"}"));
        assertValidSingleNode(node("trigger_1", "ACTION_DATABASE",
                "{\"operation\":\"UPSERT\",\"collection\":\"customers\",\"key\":\"id\",\"fields\":{\"a\":1}}"));
        assertValidSingleNode(node("trigger_1", "ACTION_NOTIFICATION",
                "{\"title\":\"Title\",\"message\":\"Body\"}"));
        assertValidSingleNode(node("trigger_1", "ACTION_DELAY", "{\"durationSeconds\":3600}"));
        assertValidSingleNode(node("trigger_1", "ACTION_LOG",
                "{\"message\":\"Hello {{trigger.body.name}}\",\"level\":\"INFO\"}"));

        assertHasCode(validateSingleNode(node("trigger_1", "ACTION_HTTP_REQUEST",
                "{\"method\":\"TRACE\",\"url\":\"https://example.com\"}")), "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "ACTION_HTTP_REQUEST",
                "{\"method\":\"GET\"}")), "MISSING_FIELD");
        assertHasCode(validateSingleNode(node("trigger_1", "ACTION_HTTP_REQUEST",
                "{\"method\":\"GET\",\"url\":\"https://example.com\",\"integrationId\":\"not-a-uuid\"}")),
                "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "ACTION_DATABASE",
                "{\"operation\":\"UPSERT\",\"collection\":\"customers\",\"key\":\"id\"}")), "MISSING_FIELD");
        assertHasCode(validateSingleNode(node("trigger_1", "ACTION_NOTIFICATION",
                "{\"title\":\"Title\"}")), "MISSING_FIELD");
        assertHasCode(validateSingleNode(node("trigger_1", "ACTION_DELAY",
                "{\"durationSeconds\":0}")), "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "ACTION_DELAY",
                "{\"durationSeconds\":3601}")), "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "ACTION_LOG",
                "{\"message\":\"Hello\",\"level\":\"TRACE\"}")), "INVALID_CONFIG");
        assertHasCode(validateSingleNode(node("trigger_1", "ACTION_LOG", "{}")), "MISSING_FIELD");
    }

    @Test
    void validate_full_rejectsInvalidDatabaseCollectionNames() {
        List<String> invalidCollections = List.of("users; DROP", "../x", "a".repeat(81), "UPPER");
        for (String collection : invalidCollections) {
            String config = "{\"operation\":\"READ\",\"collection\":\"" + collection + "\",\"key\":\"id\"}";
            ValidationResult result = validateSingleNode(
                    node("trigger_1", "ACTION_DATABASE", config));
            assertThat(result.errors())
                    .as("collection=%s", collection)
                    .anySatisfy(error -> {
                        assertThat(error.code()).isEqualTo("INVALID_CONFIG");
                        assertThat(error.message()).contains("collection");
                    });
        }
    }

    // ---- Edge handles, expressions, settings, and ownership ----

    @Test
    void validate_full_validatesConditionEdgeHandles() {
        ObjectNode valid = conditionDefinition("true", "false");
        assertThat(validateFull(valid).valid()).isTrue();

        assertHasCode(validateFull(conditionDefinition(null, "false")), "INVALID_EDGE");
        assertHasCode(validateFull(conditionDefinition("maybe", "false")), "INVALID_EDGE");

        ObjectNode nonConditionWithHandle = baseDefinition();
        ((ObjectNode) ((ArrayNode) nonConditionWithHandle.get("edges")).get(0)).put("sourceHandle", "true");
        assertHasCode(validateFull(nonConditionWithHandle), "INVALID_EDGE");
    }

    @Test
    void validate_full_checksExpressionSyntaxRootsAndReferences() {
        List<String> invalidMessages = List.of(
                "{{trigger.body.email",
                "{{}}",
                "{{trigger..body}}",
                "{{ T(java.lang.Runtime).getRuntime().exec('x') }}",
                "{{unknown.path}}",
                "{{nodes.missing.output}}",
                "{{nodes.log_1.output}}");
        for (String message : invalidMessages) {
            ObjectNode definition = definitionWithNodes(
                    node("trigger_1", "TRIGGER_MANUAL", "{}"),
                    node("log_1", "ACTION_LOG", "{\"message\":\"" + message.replace("\"", "\\\"") + "\"}"));
            addEdge(definition, "trigger_1", "log_1");
            ValidationResult result = validateFull(definition);
            assertThat(result.errors())
                    .as("message=%s", message)
                    .anySatisfy(error -> assertThat(error.code()).isEqualTo("INVALID_EXPRESSION"));
        }

        ObjectNode validExpressions = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("log_1", "ACTION_LOG", "{\"message\":\"ok\"}"),
                node("log_2", "ACTION_LOG",
                        "{\"message\":\"{{nodes.log_1.output.logged}} {{trigger.body.name}} "
                                + "{{execution.id}} {{now}} \\\\{{literal}}\"}"));
        addEdge(validExpressions, "trigger_1", "log_1");
        addEdge(validExpressions, "log_1", "log_2");
        assertThat(validateFull(validExpressions).valid()).isTrue();
    }

    @Test
    void validate_full_checksSettingsTimeoutAndRetryPolicies() {
        ObjectNode valid = baseDefinition();
        ObjectNode settings = valid.putObject("settings");
        settings.put("timeoutSeconds", 900);
        ObjectNode retry = settings.putObject("retryPolicy");
        retry.put("maxRetries", 10);
        retry.put("initialDelayMs", 0);
        retry.put("multiplier", 1.5);
        retry.put("maxDelayMs", 60000);
        retry.put("jitter", 1.0);
        assertThat(validateFull(valid).valid()).isTrue();

        ObjectNode invalidSettings = baseDefinition();
        invalidSettings.putObject("settings").put("timeoutSeconds", 901);
        assertHasCode(validateFull(invalidSettings), "INVALID_CONFIG");

        ObjectNode invalidRetries = baseDefinition();
        invalidRetries.putObject("settings").putObject("retryPolicy").put("maxRetries", 11);
        assertHasCode(validateFull(invalidRetries), "INVALID_CONFIG");

        ObjectNode invalidNodeRetry = baseDefinition();
        ObjectNode logData = (ObjectNode) ((ArrayNode) invalidNodeRetry.get("nodes")).get(1).get("data");
        logData.putObject("retry").put("maxRetries", 11);
        ValidationResult result = validateFull(invalidNodeRetry);
        assertHasCode(result, "INVALID_CONFIG");
        assertThat(result.errors()).anySatisfy(error -> assertThat(error.nodeId()).isEqualTo("log_1"));
    }

    @Test
    void validate_full_checksOptionalHttpIntegrationOwnership() {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("http_1", "ACTION_HTTP_REQUEST",
                        "{\"method\":\"GET\",\"url\":\"https://example.com\",\"integrationId\":\""
                                + OTHER_INTEGRATION_ID + "\"}"));
        addEdge(definition, "trigger_1", "http_1");
        WorkflowDefinitionValidator validator = new WorkflowDefinitionValidator(
                objectMapper,
                (integrationId, ownerId) -> OWNER_ID.equals(ownerId)
                        && INTEGRATION_ID.equals(integrationId)
                        && !OTHER_INTEGRATION_ID.equals(integrationId));

        ValidationResult result = validator.validate(definition, OWNER_ID, true);

        assertHasCode(result, "INTEGRATION_NOT_OWNED");
        assertThat(result.errors()).anySatisfy(error -> assertThat(error.nodeId()).isEqualTo("http_1"));
        assertThat(validator.validate(definition, OTHER_OWNER_ID, true).errors())
                .anySatisfy(error -> assertThat(error.code()).isEqualTo("INTEGRATION_NOT_OWNED"));
    }

    @Test
    void validate_full_acceptsOwnedIntegrationsAndChecksEachReference() {
        UUID secondOwnedIntegrationId = UUID.fromString("9f1e4b63-5d77-4a20-84ea-3a2d1f8c6e55");
        List<String> ownershipChecks = new java.util.ArrayList<>();
        WorkflowDefinitionValidator validator = new WorkflowDefinitionValidator(
                objectMapper, (integrationId, ownerId) -> {
                    ownershipChecks.add(integrationId + ":" + ownerId);
                    return OWNER_ID.equals(ownerId)
                            && (INTEGRATION_ID.equals(integrationId)
                                    || secondOwnedIntegrationId.equals(integrationId));
                });
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("email_1", "ACTION_SEND_EMAIL",
                        "{\"integrationId\":\"" + INTEGRATION_ID
                                + "\",\"to\":\"a@example.com\",\"subject\":\"Hi\",\"body\":\"Hello\"}"),
                node("http_1", "ACTION_HTTP_REQUEST",
                        "{\"method\":\"GET\",\"url\":\"https://example.com\",\"integrationId\":\""
                                + secondOwnedIntegrationId + "\"}"));
        addEdge(definition, "trigger_1", "email_1");
        addEdge(definition, "email_1", "http_1");

        ValidationResult result = validator.validate(definition, OWNER_ID, true);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(ownershipChecks).containsExactly(
                INTEGRATION_ID + ":" + OWNER_ID,
                secondOwnedIntegrationId + ":" + OWNER_ID);
    }

    @Test
    void validate_light_skipsIntegrationOwnershipPort() {
        AtomicReference<UUID> queriedIntegration = new AtomicReference<>();
        WorkflowDefinitionValidator validator = new WorkflowDefinitionValidator(
                objectMapper, (integrationId, ownerId) -> {
                    queriedIntegration.set(integrationId);
                    return false;
                });
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("email_1", "ACTION_SEND_EMAIL",
                        "{\"integrationId\":\"" + INTEGRATION_ID
                                + "\",\"to\":\"a@example.com\",\"subject\":\"Hi\",\"body\":\"Hello\"}"));
        addEdge(definition, "trigger_1", "email_1");

        ValidationResult result = validator.validate(definition, OWNER_ID, false);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(queriedIntegration.get()).isNull();
    }

    @Test
    void validate_full_requiresOwnerToVerifyOwnership() {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("email_1", "ACTION_SEND_EMAIL",
                        "{\"integrationId\":\"" + INTEGRATION_ID
                                + "\",\"to\":\"a@example.com\",\"subject\":\"Hi\",\"body\":\"Hello\"}"));
        addEdge(definition, "trigger_1", "email_1");

        assertHasCode(allowAllValidator.validate(definition, null, true), "INTEGRATION_NOT_OWNED");
    }

    // ---- Helpers ----

    private ValidationResult validateFull(JsonNode definition) {
        return allowAllValidator.validate(definition, OWNER_ID, true);
    }

    private ObjectNode baseDefinition() {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("log_1", "ACTION_LOG", "{\"message\":\"ok\"}"));
        addEdge(definition, "trigger_1", "log_1");
        return definition;
    }

    private ObjectNode conditionDefinition(String trueHandle, String falseHandle) {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("cond_1", "CONDITION",
                        "{\"logic\":\"AND\",\"rules\":[{\"left\":\"{{trigger.body.email}}\","
                                + "\"operator\":\"IS_EMPTY\"}]}"),
                node("log_true", "ACTION_LOG", "{\"message\":\"true\"}"),
                node("log_false", "ACTION_LOG", "{\"message\":\"false\"}"));
        addEdge(definition, "trigger_1", "cond_1");
        addEdge(definition, "cond_1", "log_true", trueHandle);
        addEdge(definition, "cond_1", "log_false", falseHandle);
        return definition;
    }

    private ValidationResult validateSingleNode(ObjectNode node) {
        String type = node.get("type").asText();
        if (com.trigrid.common.validation.NodeSpecRegistry.TRIGGER_TYPES.contains(type)) {
            return validateFull(definitionWithNodes(node));
        }
        ObjectNode definition = definitionWithNodes(
                node("trigger_auto", "TRIGGER_MANUAL", "{}"), node);
        addEdge(definition, "trigger_auto", node.get("id").asText());
        return validateFull(definition);
    }

    private void assertValidSingleNode(ObjectNode node) {
        ValidationResult result = validateSingleNode(node);
        assertThat(result.errors()).as("errors for %s", node.get("type").asText()).isEmpty();
        assertThat(result.valid()).isTrue();
    }

    private void assertInvalidConditionConfig(String config) {
        ObjectNode definition = definitionWithNodes(
                node("trigger_1", "TRIGGER_MANUAL", "{}"),
                node("cond_1", "CONDITION", config),
                node("log_1", "ACTION_LOG", "{\"message\":\"ok\"}"));
        addEdge(definition, "trigger_1", "cond_1");
        addEdge(definition, "cond_1", "log_1", "true");
        assertThat(validateFull(definition).errors())
                .as("condition config=%s", config)
                .anySatisfy(error -> {
                    assertThat(error.code()).isIn("INVALID_CONFIG", "MISSING_FIELD");
                    assertThat(error.nodeId()).isEqualTo("cond_1");
                });
    }

    private ObjectNode definitionWithNodes(ObjectNode... nodes) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("schemaVersion", 1);
        ArrayNode nodeArray = root.putArray("nodes");
        for (ObjectNode node : nodes) {
            nodeArray.add(node);
        }
        root.putArray("edges");
        return root;
    }

    private ObjectNode node(String id, String type, String configJson) {
        return node(id, type, config(configJson));
    }

    private ObjectNode node(String id, String type, JsonNode config) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("id", id);
        node.put("type", type);
        ObjectNode data = node.putObject("data");
        data.put("label", id);
        data.set("config", config);
        return node;
    }

    private void addEdge(ObjectNode definition, String source, String target) {
        addEdge(definition, source, target, null);
    }

    private void addEdge(ObjectNode definition, String source, String target, String sourceHandle) {
        ObjectNode edge = ((ArrayNode) definition.get("edges")).addObject();
        edge.put("source", source);
        edge.put("target", target);
        if (sourceHandle != null) {
            edge.put("sourceHandle", sourceHandle);
        }
    }

    private JsonNode config(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid test JSON: " + json, ex);
        }
    }

    private static void assertHasCode(ValidationResult result, String code) {
        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).extracting(ValidationError::code).contains(code);
    }
}
