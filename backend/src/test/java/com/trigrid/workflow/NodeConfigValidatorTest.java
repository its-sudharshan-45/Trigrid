package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.DoubleNode;
import com.trigrid.workflow.NodeConfigValidator.IntegrationReference;
import com.trigrid.workflow.WorkflowValidator.ValidationError;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NodeConfigValidatorTest {

    private static final String NODE_ID = "node_1";
    private static final UUID INTEGRATION_ID =
            UUID.fromString("7d9c2f41-3b55-4f0e-a2c8-1e0b9d6a4c33");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void validate_ignoresUnknownAndNullTypes_andManualRequiresNoConfig() throws Exception {
        List<ValidationError> errors = new ArrayList<>();
        assertThat(NodeConfigValidator.validate(NODE_ID, null, objectMapper.createObjectNode(), errors))
                .isEmpty();
        assertThat(errors).isEmpty();

        assertThat(NodeConfigValidator.validate(NODE_ID, "ACTION_UNKNOWN", objectMapper.createObjectNode(), errors))
                .isEmpty();
        assertThat(errors).isEmpty();

        assertThat(NodeConfigValidator.validate(NODE_ID, "TRIGGER_MANUAL", null, errors)).isEmpty();
        assertThat(NodeConfigValidator.validate(NODE_ID, "TRIGGER_MANUAL", objectMapper.createObjectNode(), errors))
                .isEmpty();
        assertThat(errors).isEmpty();
    }

    // ---- TRIGGER_WEBHOOK ----

    @Test
    void validate_webhook_acceptsOptionalAndBoundaryValues() throws Exception {
        assertNoErrors("TRIGGER_WEBHOOK", "{}");
        assertNoErrors("TRIGGER_WEBHOOK", "{\"requireSignature\":true}");
        assertNoErrors("TRIGGER_WEBHOOK", "{\"requireSignature\":false,\"dedupeIdenticalBodiesSeconds\":0}");
        assertNoErrors("TRIGGER_WEBHOOK", "{\"dedupeIdenticalBodiesSeconds\":300}");
        assertNoErrors("TRIGGER_WEBHOOK", "{\"dedupeIdenticalBodiesSeconds\":60.0}");
        assertNoErrors("TRIGGER_WEBHOOK", "{\"requireSignature\":null,\"dedupeIdenticalBodiesSeconds\":null}");
    }

    @Test
    void validate_webhook_rejectsInvalidTypesAndBounds() throws Exception {
        assertSingleError(
                validate("TRIGGER_WEBHOOK", "{\"requireSignature\":\"yes\"}"),
                "INVALID_CONFIG",
                "'requireSignature' must be a boolean");

        for (String config : List.of(
                "{\"dedupeIdenticalBodiesSeconds\":-1}",
                "{\"dedupeIdenticalBodiesSeconds\":301}",
                "{\"dedupeIdenticalBodiesSeconds\":30.5}",
                "{\"dedupeIdenticalBodiesSeconds\":\"60\"}",
                "{\"dedupeIdenticalBodiesSeconds\":true}")) {
            assertSingleError(
                    validate("TRIGGER_WEBHOOK", config),
                    "INVALID_CONFIG",
                    "'dedupeIdenticalBodiesSeconds' must be an integer between 0 and 300");
        }
    }

    // ---- TRIGGER_SCHEDULE ----

    @Test
    void validate_schedule_requiresCronOrInterval() throws Exception {
        assertSingleError(validate("TRIGGER_SCHEDULE", "{}"), "MISSING_FIELD", "'cron' or 'intervalSeconds' is required");
        assertSingleError(
                validate("TRIGGER_SCHEDULE", "{\"cron\":null,\"intervalSeconds\":null}"),
                "MISSING_FIELD",
                "'cron' or 'intervalSeconds' is required");

        List<ValidationError> nullConfigErrors = new ArrayList<>();
        NodeConfigValidator.validate(NODE_ID, "TRIGGER_SCHEDULE", null, nullConfigErrors);
        assertSingleError(nullConfigErrors, "MISSING_FIELD", "'cron' or 'intervalSeconds' is required");
    }

    @Test
    void validate_schedule_checksCronFormatLengthAndBlankValues() throws Exception {
        assertNoErrors("TRIGGER_SCHEDULE", "{\"cron\":\"0 0 9 * * *\"}");
        assertNoErrors("TRIGGER_SCHEDULE", "{\"cron\":\"0 0 9 * * *\",\"timezone\":\"Asia/Kolkata\"}");

        assertSingleError(validate("TRIGGER_SCHEDULE", "{\"cron\":\"\"}"), "MISSING_FIELD", "'cron' is required");
        assertSingleError(validate("TRIGGER_SCHEDULE", "{\"cron\":\"   \"}"), "MISSING_FIELD", "'cron' is required");
        assertSingleError(
                validate("TRIGGER_SCHEDULE", "{\"cron\":123}"), "INVALID_CONFIG", "'cron' must be a string");
        assertSingleError(
                validate("TRIGGER_SCHEDULE", "{\"cron\":\"not a cron\"}"),
                "INVALID_CONFIG",
                "'cron' is not a valid cron expression");
        assertSingleError(
                validate("TRIGGER_SCHEDULE", "{\"cron\":\"0 0 9 * * *" + " ".repeat(90) + "\"}"),
                "INVALID_CONFIG",
                "'cron' must be at most 100 characters");
    }

    @Test
    void validate_schedule_checksIntervalMinimumAndIntegerType() throws Exception {
        assertNoErrors("TRIGGER_SCHEDULE", "{\"intervalSeconds\":60}");
        assertNoErrors("TRIGGER_SCHEDULE", "{\"intervalSeconds\":900}");
        assertNoErrors("TRIGGER_SCHEDULE", "{\"intervalSeconds\":60.0}");

        for (String config : List.of(
                "{\"intervalSeconds\":59}",
                "{\"intervalSeconds\":0}",
                "{\"intervalSeconds\":-60}")) {
            assertSingleError(
                    validate("TRIGGER_SCHEDULE", config),
                    "INVALID_CONFIG",
                    "'intervalSeconds' must be at least 60");
        }
        for (String config : List.of(
                "{\"intervalSeconds\":\"60\"}",
                "{\"intervalSeconds\":60.5}",
                "{\"intervalSeconds\":true}")) {
            assertSingleError(
                    validate("TRIGGER_SCHEDULE", config),
                    "INVALID_CONFIG",
                    "'intervalSeconds' must be an integer");
        }
    }

    @Test
    void validate_schedule_checksTimezone() throws Exception {
        assertNoErrors("TRIGGER_SCHEDULE", "{\"cron\":\"0 0 9 * * *\",\"timezone\":\"UTC\"}");
        assertNoErrors("TRIGGER_SCHEDULE", "{\"cron\":\"0 0 9 * * *\",\"timezone\":null}");

        for (String config : List.of(
                "{\"cron\":\"0 0 9 * * *\",\"timezone\":\" \"}",
                "{\"cron\":\"0 0 9 * * *\",\"timezone\":\"\"}",
                "{\"cron\":\"0 0 9 * * *\",\"timezone\":123}",
                "{\"cron\":\"0 0 9 * * *\",\"timezone\":\"Not/AZone\"}")) {
            assertSingleError(
                    validate("TRIGGER_SCHEDULE", config),
                    "INVALID_CONFIG",
                    "'timezone' must be a valid IANA time zone");
        }
    }

    @Test
    void validate_schedule_reportsInvalidIntervalAlongsideValidCron() throws Exception {
        assertSingleError(
                validate("TRIGGER_SCHEDULE", "{\"cron\":\"0 0 9 * * *\",\"intervalSeconds\":30}"),
                "INVALID_CONFIG",
                "'intervalSeconds' must be at least 60");
    }

    // ---- TRIGGER_APP_EVENT ----

    @Test
    void validate_appEvent_requiresSupportedEventName() throws Exception {
        assertNoErrors("TRIGGER_APP_EVENT", "{\"eventName\":\"USER_REGISTERED\"}");

        assertSingleError(validate("TRIGGER_APP_EVENT", "{}"), "MISSING_FIELD", "'eventName' is required");
        assertSingleError(validate("TRIGGER_APP_EVENT", "{\"eventName\":\"   \"}"), "MISSING_FIELD", "'eventName' is required");
        assertSingleError(
                validate("TRIGGER_APP_EVENT", "{\"eventName\":5}"),
                "INVALID_CONFIG",
                "'eventName' must be a string");
        assertSingleError(
                validate("TRIGGER_APP_EVENT", "{\"eventName\":\"UNKNOWN_EVENT\"}"),
                "INVALID_CONFIG",
                "'eventName' is not a supported application event");
    }

    // ---- CONDITION ----

    @Test
    void validate_condition_acceptsEveryOperatorAndLiteralType() throws Exception {
        assertNoErrors("CONDITION", """
                {
                  "logic": "OR",
                  "rules": [
                    { "left": "{{trigger.a}}", "operator": "EQUALS", "right": "x" },
                    { "left": "{{trigger.b}}", "operator": "NOT_EQUALS", "right": 1 },
                    { "left": "{{trigger.c}}", "operator": "GREATER_THAN", "right": 1.5 },
                    { "left": "{{trigger.d}}", "operator": "LESS_THAN", "right": true },
                    { "left": "{{trigger.e}}", "operator": "CONTAINS", "right": "y" },
                    { "left": "{{trigger.f}}", "operator": "IS_EMPTY" },
                    { "left": "{{trigger.g}}", "operator": "IS_NOT_EMPTY", "right": "ignored" }
                  ]
                }
                """);
    }

    @Test
    void validate_condition_requiresLogicAndRulesArray() throws Exception {
        String validRule = "{\"left\":\"a\",\"operator\":\"EQUALS\",\"right\":1}";

        assertSingleError(
                validate("CONDITION", "{\"rules\":[" + validRule + "]}"),
                "MISSING_FIELD",
                "'logic' is required");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"XOR\",\"rules\":[" + validRule + "]}"),
                "INVALID_CONFIG",
                "'logic' must be one of AND, OR");
        assertSingleError(
                validate("CONDITION", "{\"logic\":5,\"rules\":[" + validRule + "]}"),
                "INVALID_CONFIG",
                "'logic' must be a string");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\"}"),
                "MISSING_FIELD",
                "'rules' is required");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\",\"rules\":{}}"),
                "INVALID_CONFIG",
                "'rules' must be an array");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\",\"rules\":[]}"),
                "INVALID_CONFIG",
                "'rules' must contain at least one rule");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\",\"rules\":[1]}"),
                "INVALID_CONFIG",
                "'rules[0]' must be an object");
    }

    @Test
    void validate_condition_checksEachRuleFields() throws Exception {
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\",\"rules\":[{\"operator\":\"EQUALS\",\"right\":1}]}"),
                "MISSING_FIELD",
                "'rules[0].left' is required");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\",\"rules\":[{\"left\":\" \",\"operator\":\"EQUALS\",\"right\":1}]}"),
                "MISSING_FIELD",
                "'rules[0].left' is required");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\",\"rules\":[{\"left\":5,\"operator\":\"EQUALS\",\"right\":1}]}"),
                "INVALID_CONFIG",
                "'rules[0].left' must be a string");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\",\"rules\":[{\"left\":\"a\"}]}"),
                "MISSING_FIELD",
                "'rules[0].operator' is required");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\",\"rules\":[{\"left\":\"a\",\"operator\":\"LIKE\",\"right\":1}]}"),
                "INVALID_CONFIG",
                "'rules[0].operator' must be one of");
        assertSingleError(
                validate("CONDITION", "{\"logic\":\"AND\",\"rules\":[{\"left\":\"a\",\"operator\":\"EQUALS\"}]}"),
                "MISSING_FIELD",
                "'rules[0].right' is required for operator EQUALS");
        for (String right : List.of("{}", "[]")) {
            assertSingleError(
                    validate("CONDITION", "{\"logic\":\"AND\",\"rules\":[{\"left\":\"a\",\"operator\":\"EQUALS\",\"right\":"
                            + right + "}]}"),
                    "INVALID_CONFIG",
                    "'rules[0].right' must be a string, number, or boolean");
        }
    }

    @Test
    void validate_condition_acceptsBlankTextualRightOperand() throws Exception {
        assertNoErrors("CONDITION",
                "{\"logic\":\"AND\",\"rules\":[{\"left\":\"a\",\"operator\":\"EQUALS\",\"right\":\" \"}]}");
    }

    // ---- ACTION_SEND_EMAIL ----

    @Test
    void validate_email_acceptsValidConfig_andRecordsIntegrationReference() throws Exception {
        String config = """
                {
                  "integrationId": "%s",
                  "to": "customer@example.com",
                  "subject": "Welcome",
                  "body": "Thanks for joining",
                  "cc": "   "
                }
                """.formatted(INTEGRATION_ID);
        List<ValidationError> errors = new ArrayList<>();
        List<IntegrationReference> references = NodeConfigValidator.validate(
                "email_1", "ACTION_SEND_EMAIL", config(config), errors);

        assertThat(errors).isEmpty();
        assertThat(references).containsExactly(new IntegrationReference("email_1", INTEGRATION_ID));
    }

    @Test
    void validate_email_requiresIntegrationIdAndContentFields() throws Exception {
        String valid = """
                {
                  "integrationId": "%s",
                  "to": "customer@example.com",
                  "subject": "Welcome",
                  "body": "Thanks for joining"
                }
                """.formatted(INTEGRATION_ID);

        assertThat(validate("ACTION_SEND_EMAIL", "{}"))
                .extracting(ValidationError::message)
                .containsExactly(
                        "'integrationId' is required",
                        "'to' is required",
                        "'subject' is required",
                        "'body' is required");
        String requiredContent = "\"to\":\"a@b.com\",\"subject\":\"Hi\",\"body\":\"Body\"";
        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{" + requiredContent + "}"),
                "MISSING_FIELD",
                "'integrationId' is required");
        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{\"integrationId\":\"  \"," + requiredContent + "}"),
                "MISSING_FIELD",
                "'integrationId' is required");
        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{\"integrationId\":123," + requiredContent + "}"),
                "INVALID_CONFIG",
                "'integrationId' must be a valid UUID");
        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{\"integrationId\":\"not-a-uuid\"," + requiredContent + "}"),
                "INVALID_CONFIG",
                "'integrationId' must be a valid UUID");

        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{\"integrationId\":\"" + INTEGRATION_ID
                        + "\",\"subject\":\"Hi\",\"body\":\"Body\"}"),
                "MISSING_FIELD",
                "'to' is required");
        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{\"integrationId\":\"" + INTEGRATION_ID
                        + "\",\"to\":\"a@b.com\",\"subject\":\"Hi\",\"body\":\"Body\",\"to\":5}"),
                "INVALID_CONFIG",
                "'to' must be a string");
        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{\"integrationId\":\"" + INTEGRATION_ID
                        + "\",\"to\":\"a@b.com\",\"body\":\"Body\"}"),
                "MISSING_FIELD",
                "'subject' is required");
        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{\"integrationId\":\"" + INTEGRATION_ID
                        + "\",\"to\":\"a@b.com\",\"subject\":\"  \",\"body\":\"Body\"}"),
                "MISSING_FIELD",
                "'subject' is required");
        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{\"integrationId\":\"" + INTEGRATION_ID
                        + "\",\"to\":\"a@b.com\",\"subject\":\"Hi\"}"),
                "MISSING_FIELD",
                "'body' is required");
        assertSingleError(
                validate("ACTION_SEND_EMAIL", "{\"integrationId\":\"" + INTEGRATION_ID
                        + "\",\"to\":\"a@b.com\",\"subject\":\"Hi\",\"body\":\"Body\",\"cc\":5}"),
                "INVALID_CONFIG",
                "'cc' must be a string");
        assertNoErrors("ACTION_SEND_EMAIL", valid);
    }

    // ---- ACTION_HTTP_REQUEST ----

    @Test
    void validate_http_acceptsMethodsAndOptionalFields() throws Exception {
        for (String method : List.of("GET", "POST", "PUT", "PATCH", "DELETE")) {
            assertNoErrors(
                    "ACTION_HTTP_REQUEST",
                    "{\"method\":\"" + method + "\",\"url\":\"https://example.com\"}");
        }
        assertNoErrors("ACTION_HTTP_REQUEST", """
                {
                  "method": "POST",
                  "url": "https://example.com/hook",
                  "integrationId": "%s",
                  "headers": { "Authorization": "Bearer token" },
                  "query": { "page": "1" },
                  "timeoutMs": 100.0
                }
                """.formatted(INTEGRATION_ID));
        assertNoErrors(
                "ACTION_HTTP_REQUEST",
                "{\"method\":\"GET\",\"url\":\"https://example.com\",\"headers\":null,\"query\":null,"
                        + "\"integrationId\":null,\"timeoutMs\":null}");
    }

    @Test
    void validate_http_checksMethodUrlOptionalObjectsAndTimeout() throws Exception {
        assertSingleError(
                validate("ACTION_HTTP_REQUEST", "{\"url\":\"https://example.com\"}"),
                "MISSING_FIELD",
                "'method' is required");
        assertSingleError(
                validate("ACTION_HTTP_REQUEST", "{\"method\":5,\"url\":\"https://example.com\"}"),
                "INVALID_CONFIG",
                "'method' must be a string");
        assertSingleError(
                validate("ACTION_HTTP_REQUEST", "{\"method\":\"get\",\"url\":\"https://example.com\"}"),
                "INVALID_CONFIG",
                "'method' must be one of DELETE, GET, PATCH, POST, PUT");
        assertSingleError(
                validate("ACTION_HTTP_REQUEST", "{\"method\":\"GET\"}"),
                "MISSING_FIELD",
                "'url' is required");
        assertSingleError(
                validate("ACTION_HTTP_REQUEST", "{\"method\":\"GET\",\"url\":\"  \"}"),
                "MISSING_FIELD",
                "'url' is required");
        assertSingleError(
                validate("ACTION_HTTP_REQUEST", "{\"method\":\"GET\",\"url\":123}"),
                "INVALID_CONFIG",
                "'url' must be a string");

        assertSingleError(
                validate("ACTION_HTTP_REQUEST", "{\"method\":\"GET\",\"url\":\"https://example.com\",\"headers\":[]}"),
                "INVALID_CONFIG",
                "'headers' must be an object");
        assertSingleError(
                validate("ACTION_HTTP_REQUEST", "{\"method\":\"GET\",\"url\":\"https://example.com\",\"query\":\"x\"}"),
                "INVALID_CONFIG",
                "'query' must be an object");

        for (String timeout : List.of("0", "-1", "1.5", "\"100\"", "true")) {
            assertSingleError(
                    validate("ACTION_HTTP_REQUEST",
                            "{\"method\":\"GET\",\"url\":\"https://example.com\",\"timeoutMs\":" + timeout + "}"),
                    "INVALID_CONFIG",
                    "'timeoutMs' must be a positive integer");
        }
    }

    @Test
    void validate_http_checksOptionalIntegrationId() throws Exception {
        List<ValidationError> errors = new ArrayList<>();
        List<IntegrationReference> references = NodeConfigValidator.validate(
                "http_1",
                "ACTION_HTTP_REQUEST",
                config("{\"method\":\"GET\",\"url\":\"https://example.com\",\"integrationId\":\""
                        + INTEGRATION_ID + "\"}"),
                errors);
        assertThat(errors).isEmpty();
        assertThat(references).containsExactly(new IntegrationReference("http_1", INTEGRATION_ID));

        for (String integrationId : List.of("\"\"", "\"  \"", "\"not-a-uuid\"", "5", "true")) {
            List<ValidationError> invalidErrors = validate(
                    "ACTION_HTTP_REQUEST",
                    "{\"method\":\"GET\",\"url\":\"https://example.com\",\"integrationId\":" + integrationId + "}");
            assertSingleError(invalidErrors, "INVALID_CONFIG", "'integrationId' must be a valid UUID");
        }
    }

    // ---- ACTION_DATABASE ----

    @Test
    void validate_database_checksOperationCollectionKeyAndFields() throws Exception {
        assertNoErrors("ACTION_DATABASE", "{\"operation\":\"READ\",\"collection\":\"customers\",\"key\":\"id\"}");
        assertNoErrors("ACTION_DATABASE", "{\"operation\":\"DELETE\",\"collection\":\"customers_1\",\"key\":\"id\"}");
        assertNoErrors("ACTION_DATABASE", "{\"operation\":\"DELETE\",\"collection\":\"customers-1\",\"key\":\"id\","
                + "\"fields\":{}}");
        assertNoErrors("ACTION_DATABASE", "{\"operation\":\"UPSERT\",\"collection\":\"customers\",\"key\":\"id\","
                + "\"fields\":{\"a\":1}}");
        assertNoErrors("ACTION_DATABASE", "{\"operation\":\"READ\",\"collection\":\"" + "a".repeat(80)
                + "\",\"key\":\"id\"}");

        assertSingleError(
                validate("ACTION_DATABASE", "{\"collection\":\"customers\",\"key\":\"id\"}"),
                "MISSING_FIELD",
                "'operation' is required");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"DROP\",\"collection\":\"customers\",\"key\":\"id\"}"),
                "INVALID_CONFIG",
                "'operation' must be one of DELETE, READ, UPSERT");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":1,\"collection\":\"customers\",\"key\":\"id\"}"),
                "INVALID_CONFIG",
                "'operation' must be a string");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"READ\",\"key\":\"id\"}"),
                "MISSING_FIELD",
                "'collection' is required");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"READ\",\"collection\":\" \",\"key\":\"id\"}"),
                "MISSING_FIELD",
                "'collection' is required");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"READ\",\"collection\":5,\"key\":\"id\"}"),
                "INVALID_CONFIG",
                "'collection' must be a string");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"READ\",\"collection\":\"customers\"}"),
                "MISSING_FIELD",
                "'key' is required");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"READ\",\"collection\":\"customers\",\"key\":\" \"}"),
                "MISSING_FIELD",
                "'key' is required");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"READ\",\"collection\":\"customers\",\"key\":5}"),
                "INVALID_CONFIG",
                "'key' must be a string");

        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"UPSERT\",\"collection\":\"customers\",\"key\":\"id\"}"),
                "MISSING_FIELD",
                "'fields' is required for UPSERT");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"UPSERT\",\"collection\":\"customers\",\"key\":\"id\","
                        + "\"fields\":[]}"),
                "INVALID_CONFIG",
                "'fields' must be an object");
        assertSingleError(
                validate("ACTION_DATABASE", "{\"operation\":\"READ\",\"collection\":\"customers\",\"key\":\"id\","
                        + "\"fields\":[]}"),
                "INVALID_CONFIG",
                "'fields' must be an object");
    }

    @Test
    void validate_database_rejectsInvalidCollectionNames() throws Exception {
        for (String collection : List.of("Customers", "customers;", "../x", "a b", "customers.1", "a".repeat(81))) {
            assertSingleError(
                    validate("ACTION_DATABASE",
                            "{\"operation\":\"READ\",\"collection\":\"" + collection + "\",\"key\":\"id\"}"),
                    "INVALID_CONFIG",
                    "'collection' must match ^[a-z0-9_-]{1,80}$");
        }
    }

    // ---- ACTION_NOTIFICATION, ACTION_DELAY, ACTION_LOG ----

    @Test
    void validate_notification_checksTitleAndMessage() throws Exception {
        assertNoErrors("ACTION_NOTIFICATION", "{\"title\":\"Alert\",\"message\":\"Something happened\"}");

        assertSingleError(validate("ACTION_NOTIFICATION", "{\"message\":\"Body\"}"), "MISSING_FIELD", "'title' is required");
        assertSingleError(
                validate("ACTION_NOTIFICATION", "{\"title\":\" \",\"message\":\"Body\"}"),
                "MISSING_FIELD",
                "'title' is required");
        assertSingleError(
                validate("ACTION_NOTIFICATION", "{\"title\":5,\"message\":\"Body\"}"),
                "INVALID_CONFIG",
                "'title' must be a string");
        assertSingleError(validate("ACTION_NOTIFICATION", "{\"title\":\"Title\"}"), "MISSING_FIELD", "'message' is required");
        assertSingleError(
                validate("ACTION_NOTIFICATION", "{\"title\":\"Title\",\"message\":\" \"}"),
                "MISSING_FIELD",
                "'message' is required");
        assertSingleError(
                validate("ACTION_NOTIFICATION", "{\"title\":\"Title\",\"message\":true}"),
                "INVALID_CONFIG",
                "'message' must be a string");
    }

    @Test
    void validate_delay_requiresIntegerWithinBounds() throws Exception {
        assertNoErrors("ACTION_DELAY", "{\"durationSeconds\":1}");
        assertNoErrors("ACTION_DELAY", "{\"durationSeconds\":3600}");
        assertNoErrors("ACTION_DELAY", "{\"durationSeconds\":60.0}");

        assertSingleError(validate("ACTION_DELAY", "{}"), "MISSING_FIELD", "'durationSeconds' is required");
        assertSingleError(
                validate("ACTION_DELAY", "{\"durationSeconds\":null}"),
                "MISSING_FIELD",
                "'durationSeconds' is required");
        for (String config : List.of(
                "{\"durationSeconds\":\"60\"}",
                "{\"durationSeconds\":1.5}",
                "{\"durationSeconds\":true}")) {
            assertSingleError(
                    validate("ACTION_DELAY", config),
                    "INVALID_CONFIG",
                    "'durationSeconds' must be an integer");
        }
        for (String config : List.of(
                "{\"durationSeconds\":0}",
                "{\"durationSeconds\":-1}",
                "{\"durationSeconds\":3601}")) {
            assertSingleError(
                    validate("ACTION_DELAY", config),
                    "INVALID_CONFIG",
                    "'durationSeconds' must be between 1 and 3600");
        }
    }

    @Test
    void validate_log_checksMessageAndOptionalLevel() throws Exception {
        assertNoErrors("ACTION_LOG", "{\"message\":\"Hello\"}");
        for (String level : List.of("DEBUG", "INFO", "WARN", "ERROR")) {
            assertNoErrors("ACTION_LOG", "{\"message\":\"Hello\",\"level\":\"" + level + "\"}");
        }
        assertNoErrors("ACTION_LOG", "{\"message\":\"Hello\",\"level\":null}");

        assertSingleError(validate("ACTION_LOG", "{}"), "MISSING_FIELD", "'message' is required");
        assertSingleError(validate("ACTION_LOG", "{\"message\":\"  \"}"), "MISSING_FIELD", "'message' is required");
        assertSingleError(
                validate("ACTION_LOG", "{\"message\":5}"), "INVALID_CONFIG", "'message' must be a string");
        for (String level : List.of("\"TRACE\"", "\"info\"", "1", "true")) {
            assertSingleError(
                    validate("ACTION_LOG", "{\"message\":\"Hello\",\"level\":" + level + "}"),
                    "INVALID_CONFIG",
                    "'level' must be one of DEBUG, ERROR, INFO, WARN");
        }
    }

    // ---- Numeric helpers ----

    @Test
    void integralValue_acceptsWholeNumbersInLongRange_andRejectsEverythingElse() throws Exception {
        assertThat(NodeConfigValidator.integralValue(config("60"))).isEqualTo(60L);
        assertThat(NodeConfigValidator.integralValue(config("-60"))).isEqualTo(-60L);
        assertThat(NodeConfigValidator.integralValue(config("60.0"))).isEqualTo(60L);
        assertThat(NodeConfigValidator.integralValue(config("60.5"))).isNull();
        assertThat(NodeConfigValidator.integralValue(config("\"60\""))).isNull();
        assertThat(NodeConfigValidator.integralValue(config("true"))).isNull();
        assertThat(NodeConfigValidator.integralValue(config("null"))).isNull();
        assertThat(NodeConfigValidator.integralValue(null)).isNull();
        assertThat(NodeConfigValidator.integralValue(objectMapper.getNodeFactory()
                        .numberNode(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE))))
                .isNull();
        assertThat(NodeConfigValidator.integralValue(DoubleNode.valueOf(Double.NaN))).isNull();
        assertThat(NodeConfigValidator.integralValue(DoubleNode.valueOf(Double.POSITIVE_INFINITY))).isNull();
    }

    @Test
    void numberValue_acceptsFiniteNumbers_andRejectsOtherValues() throws Exception {
        assertThat(NodeConfigValidator.numberValue(config("1.5"))).isEqualTo(1.5);
        assertThat(NodeConfigValidator.numberValue(config("3"))).isEqualTo(3.0);
        assertThat(NodeConfigValidator.numberValue(config("\"1.5\""))).isNull();
        assertThat(NodeConfigValidator.numberValue(config("null"))).isNull();
        assertThat(NodeConfigValidator.numberValue(null)).isNull();
        assertThat(NodeConfigValidator.numberValue(DoubleNode.valueOf(Double.NaN))).isNull();
        assertThat(NodeConfigValidator.numberValue(DoubleNode.valueOf(Double.NEGATIVE_INFINITY))).isNull();
    }

    private void assertNoErrors(String type, String configJson) throws Exception {
        List<ValidationError> errors = new ArrayList<>();
        NodeConfigValidator.validate(NODE_ID, type, config(configJson), errors);
        assertThat(errors).as("config=%s", configJson).isEmpty();
    }

    private List<ValidationError> validate(String type, String configJson) throws Exception {
        List<ValidationError> errors = new ArrayList<>();
        NodeConfigValidator.validate(NODE_ID, type, config(configJson), errors);
        return errors;
    }

    private static void assertSingleError(
            List<ValidationError> errors, String expectedCode, String expectedMessagePart) {
        assertThat(errors).hasSize(1);
        ValidationError error = errors.get(0);
        assertThat(error.nodeId()).isEqualTo(NODE_ID);
        assertThat(error.code()).isEqualTo(expectedCode);
        assertThat(error.message()).contains(expectedMessagePart);
    }

    private JsonNode config(String json) throws Exception {
        return objectMapper.readTree(json);
    }
}
