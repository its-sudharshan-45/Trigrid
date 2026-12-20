package com.trigrid.workflow;

import static com.trigrid.workflow.WorkflowValidationCodes.INVALID_CONFIG;
import static com.trigrid.workflow.WorkflowValidationCodes.MISSING_FIELD;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.validation.NodeSpecRegistry;
import com.trigrid.workflow.WorkflowValidator.ValidationError;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.scheduling.support.CronExpression;

/**
 * Full-validation checks for the configuration of each supported node type.
 * Required fields and value ranges are only checked during full validation;
 * basic shape checks (config must be a JSON object) happen during parsing.
 */
final class NodeConfigValidator {

    private static final Set<String> HTTP_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> DATABASE_OPERATIONS = Set.of("READ", "UPSERT", "DELETE");
    private static final Set<String> LOG_LEVELS = Set.of("DEBUG", "INFO", "WARN", "ERROR");
    private static final Set<String> CONDITION_LOGIC = Set.of("AND", "OR");
    private static final Set<String> CONDITION_OPERATORS = Set.of(
            "EQUALS", "NOT_EQUALS", "GREATER_THAN", "LESS_THAN", "CONTAINS", "IS_EMPTY", "IS_NOT_EMPTY");
    private static final Set<String> OPERATORS_WITHOUT_RIGHT = Set.of("IS_EMPTY", "IS_NOT_EMPTY");
    private static final Pattern COLLECTION_PATTERN = Pattern.compile("[a-z0-9_-]{1,80}");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private NodeConfigValidator() {}

    record IntegrationReference(String nodeId, UUID integrationId) {}

    static List<IntegrationReference> validate(
            String nodeId, String type, JsonNode config, List<ValidationError> errors) {
        List<IntegrationReference> references = new ArrayList<>();
        if (type == null) {
            return references;
        }
        switch (type) {
            case "TRIGGER_WEBHOOK" -> validateWebhook(nodeId, config, errors);
            case "TRIGGER_MANUAL" -> { /* No configuration fields required. */ }
            case "TRIGGER_SCHEDULE" -> validateSchedule(nodeId, config, errors);
            case "TRIGGER_APP_EVENT" -> validateAppEvent(nodeId, config, errors);
            case "CONDITION" -> validateCondition(nodeId, config, errors);
            case "ACTION_SEND_EMAIL" -> validateEmail(nodeId, config, references, errors);
            case "ACTION_HTTP_REQUEST" -> validateHttp(nodeId, config, references, errors);
            case "ACTION_DATABASE" -> validateDatabase(nodeId, config, errors);
            case "ACTION_NOTIFICATION" -> validateNotification(nodeId, config, errors);
            case "ACTION_DELAY" -> validateDelay(nodeId, config, errors);
            case "ACTION_LOG" -> validateLog(nodeId, config, errors);
            default -> { /* Unknown types are reported by the main validator. */ }
        }
        return references;
    }

    private static void validateWebhook(String nodeId, JsonNode config, List<ValidationError> errors) {
        JsonNode requireSignature = field(config, "requireSignature");
        if (!isAbsent(requireSignature) && !requireSignature.isBoolean()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'requireSignature' must be a boolean"));
        }
        JsonNode dedupe = field(config, "dedupeIdenticalBodiesSeconds");
        if (!isAbsent(dedupe)) {
            Long value = integralValue(dedupe);
            if (value == null || value < 0 || value > 300) {
                errors.add(error(nodeId, INVALID_CONFIG,
                        "'dedupeIdenticalBodiesSeconds' must be an integer between 0 and 300"));
            }
        }
    }

    private static void validateSchedule(String nodeId, JsonNode config, List<ValidationError> errors) {
        JsonNode cronNode = field(config, "cron");
        JsonNode intervalNode = field(config, "intervalSeconds");
        boolean hasCron = !isAbsent(cronNode);
        boolean hasInterval = !isAbsent(intervalNode);
        if (!hasCron && !hasInterval) {
            errors.add(error(nodeId, MISSING_FIELD, "'cron' or 'intervalSeconds' is required"));
        }
        if (hasCron) {
            if (!cronNode.isTextual()) {
                errors.add(error(nodeId, INVALID_CONFIG, "'cron' must be a string"));
            } else if (cronNode.asText().isBlank()) {
                errors.add(error(nodeId, MISSING_FIELD, "'cron' is required"));
            } else if (cronNode.asText().length() > 100) {
                errors.add(error(nodeId, INVALID_CONFIG, "'cron' must be at most 100 characters"));
            } else {
                try {
                    CronExpression.parse(cronNode.asText());
                } catch (IllegalArgumentException ex) {
                    errors.add(error(nodeId, INVALID_CONFIG, "'cron' is not a valid cron expression"));
                }
            }
        }
        if (hasInterval) {
            Long interval = integralValue(intervalNode);
            if (interval == null) {
                errors.add(error(nodeId, INVALID_CONFIG, "'intervalSeconds' must be an integer"));
            } else if (interval < 60) {
                errors.add(error(nodeId, INVALID_CONFIG, "'intervalSeconds' must be at least 60"));
            }
        }
        JsonNode timezoneNode = field(config, "timezone");
        if (!isAbsent(timezoneNode)) {
            if (!timezoneNode.isTextual() || timezoneNode.asText().isBlank()) {
                errors.add(error(nodeId, INVALID_CONFIG, "'timezone' must be a valid IANA time zone"));
            } else {
                try {
                    ZoneId.of(timezoneNode.asText());
                } catch (DateTimeException ex) {
                    errors.add(error(nodeId, INVALID_CONFIG, "'timezone' must be a valid IANA time zone"));
                }
            }
        }
    }

    private static void validateAppEvent(String nodeId, JsonNode config, List<ValidationError> errors) {
        String eventName = requireText(nodeId, config, "eventName", "eventName", errors);
        if (eventName != null && !NodeSpecRegistry.SUPPORTED_APP_EVENTS.contains(eventName)) {
            errors.add(error(nodeId, INVALID_CONFIG, "'eventName' is not a supported application event"));
        }
    }

    private static void validateCondition(String nodeId, JsonNode config, List<ValidationError> errors) {
        requireEnum(nodeId, config, "logic", "logic", CONDITION_LOGIC, errors);
        JsonNode rules = field(config, "rules");
        if (isAbsent(rules)) {
            errors.add(error(nodeId, MISSING_FIELD, "'rules' is required"));
            return;
        }
        if (!rules.isArray()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'rules' must be an array"));
            return;
        }
        if (rules.isEmpty()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'rules' must contain at least one rule"));
            return;
        }
        for (int i = 0; i < rules.size(); i++) {
            JsonNode rule = rules.get(i);
            String rulePath = "rules[" + i + "]";
            if (rule == null || !rule.isObject()) {
                errors.add(error(nodeId, INVALID_CONFIG, "'" + rulePath + "' must be an object"));
                continue;
            }
            requireText(nodeId, rule, "left", rulePath + ".left", errors);
            String operator = requireEnum(
                    nodeId, rule, "operator", rulePath + ".operator", CONDITION_OPERATORS, errors);
            if (operator != null && !OPERATORS_WITHOUT_RIGHT.contains(operator)) {
                JsonNode right = rule.get("right");
                if (isAbsent(right)) {
                    errors.add(error(nodeId, MISSING_FIELD,
                            "'" + rulePath + ".right' is required for operator " + operator));
                } else if (!right.isTextual() && !right.isNumber() && !right.isBoolean()) {
                    errors.add(error(nodeId, INVALID_CONFIG,
                            "'" + rulePath + ".right' must be a string, number, or boolean"));
                }
            }
        }
    }

    private static void validateEmail(
            String nodeId, JsonNode config, List<IntegrationReference> references, List<ValidationError> errors) {
        validateIntegrationId(nodeId, config, true, references, errors);
        requireText(nodeId, config, "to", "to", errors);
        requireText(nodeId, config, "subject", "subject", errors);
        requireText(nodeId, config, "body", "body", errors);
        validateOptionalText(nodeId, config, "cc", "cc", true, errors);
    }

    private static void validateHttp(
            String nodeId, JsonNode config, List<IntegrationReference> references, List<ValidationError> errors) {
        String method = requireText(nodeId, config, "method", "method", errors);
        if (method != null && !HTTP_METHODS.contains(method)) {
            errors.add(error(nodeId, INVALID_CONFIG, "'method' must be one of " + sorted(HTTP_METHODS)));
        }
        requireText(nodeId, config, "url", "url", errors);
        validateIntegrationId(nodeId, config, false, references, errors);
        validateOptionalObject(nodeId, config, "headers", errors);
        validateOptionalObject(nodeId, config, "query", errors);
        JsonNode timeoutNode = field(config, "timeoutMs");
        if (!isAbsent(timeoutNode)) {
            Long timeout = integralValue(timeoutNode);
            if (timeout == null || timeout <= 0) {
                errors.add(error(nodeId, INVALID_CONFIG, "'timeoutMs' must be a positive integer"));
            }
        }
    }

    private static void validateDatabase(String nodeId, JsonNode config, List<ValidationError> errors) {
        String operation = requireEnum(
                nodeId, config, "operation", "operation", DATABASE_OPERATIONS, errors);
        String collection = requireText(nodeId, config, "collection", "collection", errors);
        if (collection != null && !COLLECTION_PATTERN.matcher(collection).matches()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'collection' must match ^[a-z0-9_-]{1,80}$"));
        }
        requireText(nodeId, config, "key", "key", errors);
        JsonNode fields = field(config, "fields");
        if ("UPSERT".equals(operation)) {
            if (isAbsent(fields)) {
                errors.add(error(nodeId, MISSING_FIELD, "'fields' is required for UPSERT"));
            } else if (!fields.isObject()) {
                errors.add(error(nodeId, INVALID_CONFIG, "'fields' must be an object"));
            }
        } else if (!isAbsent(fields) && !fields.isObject()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'fields' must be an object"));
        }
    }

    private static void validateNotification(String nodeId, JsonNode config, List<ValidationError> errors) {
        requireText(nodeId, config, "title", "title", errors);
        requireText(nodeId, config, "message", "message", errors);
    }

    private static void validateDelay(String nodeId, JsonNode config, List<ValidationError> errors) {
        JsonNode value = field(config, "durationSeconds");
        if (isAbsent(value)) {
            errors.add(error(nodeId, MISSING_FIELD, "'durationSeconds' is required"));
            return;
        }
        Long duration = integralValue(value);
        if (duration == null) {
            errors.add(error(nodeId, INVALID_CONFIG, "'durationSeconds' must be an integer"));
        } else if (duration < 1 || duration > 3600) {
            errors.add(error(nodeId, INVALID_CONFIG, "'durationSeconds' must be between 1 and 3600"));
        }
    }

    private static void validateLog(String nodeId, JsonNode config, List<ValidationError> errors) {
        requireText(nodeId, config, "message", "message", errors);
        JsonNode level = field(config, "level");
        if (!isAbsent(level)) {
            if (!level.isTextual() || !LOG_LEVELS.contains(level.asText())) {
                errors.add(error(nodeId, INVALID_CONFIG, "'level' must be one of " + sorted(LOG_LEVELS)));
            }
        }
    }

    private static void validateIntegrationId(
            String nodeId,
            JsonNode config,
            boolean required,
            List<IntegrationReference> references,
            List<ValidationError> errors) {
        JsonNode value = field(config, "integrationId");
        if (isAbsent(value)) {
            if (required) {
                errors.add(error(nodeId, MISSING_FIELD, "'integrationId' is required"));
            }
            return;
        }
        if (!value.isTextual() || value.asText().isBlank()) {
            if (required && value.isTextual()) {
                errors.add(error(nodeId, MISSING_FIELD, "'integrationId' is required"));
            } else {
                errors.add(error(nodeId, INVALID_CONFIG, "'integrationId' must be a valid UUID"));
            }
            return;
        }
        String text = value.asText();
        if (!UUID_PATTERN.matcher(text).matches()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'integrationId' must be a valid UUID"));
            return;
        }
        references.add(new IntegrationReference(nodeId, UUID.fromString(text)));
    }

    private static String requireText(
            String nodeId, JsonNode config, String fieldName, String path, List<ValidationError> errors) {
        JsonNode value = field(config, fieldName);
        if (isAbsent(value)) {
            errors.add(error(nodeId, MISSING_FIELD, "'" + path + "' is required"));
            return null;
        }
        if (!value.isTextual()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'" + path + "' must be a string"));
            return null;
        }
        String text = value.asText();
        if (text.isBlank()) {
            errors.add(error(nodeId, MISSING_FIELD, "'" + path + "' is required"));
            return null;
        }
        return text;
    }

    private static void validateOptionalText(
            String nodeId,
            JsonNode config,
            String fieldName,
            String path,
            boolean allowBlank,
            List<ValidationError> errors) {
        JsonNode value = field(config, fieldName);
        if (isAbsent(value)) {
            return;
        }
        if (!value.isTextual()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'" + path + "' must be a string"));
        } else if (!allowBlank && value.asText().isBlank()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'" + path + "' must not be blank"));
        }
    }

    private static void validateOptionalObject(
            String nodeId, JsonNode config, String fieldName, List<ValidationError> errors) {
        JsonNode value = field(config, fieldName);
        if (!isAbsent(value) && !value.isObject()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'" + fieldName + "' must be an object"));
        }
    }

    private static String requireEnum(
            String nodeId,
            JsonNode config,
            String fieldName,
            String path,
            Set<String> allowed,
            List<ValidationError> errors) {
        String text = requireText(nodeId, config, fieldName, path, errors);
        if (text == null) {
            return null;
        }
        if (!allowed.contains(text)) {
            errors.add(error(nodeId, INVALID_CONFIG, "'" + path + "' must be one of " + sorted(allowed)));
            return null;
        }
        return text;
    }

    private static JsonNode field(JsonNode config, String name) {
        return config == null ? null : config.get(name);
    }

    private static boolean isAbsent(JsonNode value) {
        return value == null || value.isNull() || value.isMissingNode();
    }

    static Long integralValue(JsonNode value) {
        if (value == null || !value.isNumber()) {
            return null;
        }
        if (value.isIntegralNumber()) {
            return value.canConvertToLong() ? value.longValue() : null;
        }
        double number = value.doubleValue();
        if (!Double.isFinite(number) || number != Math.rint(number)
                || number < Long.MIN_VALUE || number > Long.MAX_VALUE) {
            return null;
        }
        return (long) number;
    }

    static Double numberValue(JsonNode value) {
        if (value == null || !value.isNumber()) {
            return null;
        }
        double number = value.doubleValue();
        return Double.isFinite(number) ? number : null;
    }

    private static String sorted(Set<String> values) {
        return values.stream().sorted().collect(Collectors.joining(", "));
    }

    private static ValidationError error(String nodeId, String code, String message) {
        return new ValidationError(nodeId, code, message);
    }
}
