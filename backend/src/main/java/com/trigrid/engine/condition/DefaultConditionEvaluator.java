package com.trigrid.engine.condition;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.TextNode;
import com.trigrid.engine.expression.PathExpressionResolver;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Evaluates CONDITION node rules per 06_WORKFLOW_ENGINE.md §8.
 *
 * <p>All comparisons are type-aware. Numeric strings coerce only when compared
 * against an actual number; booleans are never coerced from strings. Dates are
 * compared chronologically when both operands are ISO-8601 strings. Unsupported
 * comparisons fail with {@code CONDITION_TYPE_ERROR}.</p>
 */
@Component
public class DefaultConditionEvaluator implements ConditionEvaluator {

    public static final String CONDITION_TYPE_ERROR = "CONDITION_TYPE_ERROR";

    private final PathExpressionResolver expressionResolver;

    public DefaultConditionEvaluator(PathExpressionResolver expressionResolver) {
        this.expressionResolver = Objects.requireNonNull(expressionResolver, "expressionResolver");
    }

    @Override
    public boolean evaluate(JsonNode conditionConfig, Map<String, Object> context) {
        if (conditionConfig == null || !conditionConfig.isObject()) {
            throw typeError("Condition configuration must be an object.");
        }
        JsonNode logicNode = conditionConfig.get("logic");
        String logic = logicNode == null || !logicNode.isTextual() ? "AND" : logicNode.asText();
        if (!"AND".equals(logic) && !"OR".equals(logic)) {
            throw typeError("Condition logic must be AND or OR.");
        }
        JsonNode rules = conditionConfig.get("rules");
        if (rules == null || !rules.isArray() || rules.isEmpty()) {
            throw typeError("Condition rules must be a non-empty array.");
        }
        List<Boolean> results = new ArrayList<>();
        for (JsonNode rule : rules) {
            results.add(evaluateRule(rule, context));
        }
        return "AND".equals(logic) ? results.stream().allMatch(Boolean.TRUE::equals) : results.stream().anyMatch(Boolean.TRUE::equals);
    }

    private boolean evaluateRule(JsonNode rule, Map<String, Object> context) {
        if (rule == null || !rule.isObject()) {
            throw typeError("Condition rule must be an object.");
        }
        String operator = rule.path("operator").asText("");
        JsonNode leftNode = rule.get("left");
        JsonNode rightNode = rule.get("right");
        JsonNode left = resolveOperand(leftNode, context);
        JsonNode right = rightNode == null ? null : resolveOperand(rightNode, context);
        return apply(operator, left, right);
    }

    private JsonNode resolveOperand(JsonNode operand, Map<String, Object> context) {
        if (operand == null || operand.isNull() || operand.isMissingNode()) {
            return JsonNodeFactory.instance.nullNode();
        }
        if (operand.isTextual()) {
            return expressionResolver.resolveTemplate(operand.asText(), context);
        }
        return operand;
    }

    private boolean apply(String operator, JsonNode left, JsonNode right) {
        return switch (operator) {
            case "IS_EMPTY" -> isEmpty(left);
            case "IS_NOT_EMPTY" -> !isEmpty(left);
            case "EQUALS" -> equalsValues(requireRight(operator, right), left, right);
            case "NOT_EQUALS" -> !equalsValues(requireRight(operator, right), left, right);
            case "GREATER_THAN" -> compare(requireRight(operator, right), left, right) > 0;
            case "LESS_THAN" -> compare(requireRight(operator, right), left, right) < 0;
            case "CONTAINS" -> contains(requireRight(operator, right), left, right);
            default -> throw typeError("Unsupported condition operator: " + operator);
        };
    }

    private JsonNode requireRight(String operator, JsonNode right) {
        if (right == null) {
            throw typeError("Operator " + operator + " requires a right operand.");
        }
        return right;
    }

    private boolean isEmpty(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            return true;
        }
        if (value.isTextual()) {
            return value.asText().isEmpty();
        }
        if (value.isArray() || value.isObject()) {
            return value.isEmpty();
        }
        return false;
    }

    private boolean equalsValues(JsonNode ignored, JsonNode left, JsonNode right) {
        JsonNode l = left == null ? JsonNodeFactory.instance.nullNode() : left;
        JsonNode r = right == null ? JsonNodeFactory.instance.nullNode() : right;
        boolean lNull = l.isNull() || l.isMissingNode();
        boolean rNull = r.isNull() || r.isMissingNode();
        if (lNull || rNull) {
            return lNull && rNull;
        }
        if (l.isNumber() && r.isNumber()) {
            return decimal(l).compareTo(decimal(r)) == 0;
        }
        if (l.isNumber() && r.isTextual()) {
            BigDecimal parsed = parseDecimal(r.asText());
            return parsed != null && decimal(l).compareTo(parsed) == 0;
        }
        if (l.isTextual() && r.isNumber()) {
            BigDecimal parsed = parseDecimal(l.asText());
            return parsed != null && parsed.compareTo(decimal(r)) == 0;
        }
        if (l.isBoolean() || r.isBoolean()) {
            return l.isBoolean() && r.isBoolean() && l.booleanValue() == r.booleanValue();
        }
        if (l.isTextual() && r.isTextual()) {
            Instant lDate = parseDate(l.asText());
            Instant rDate = parseDate(r.asText());
            if (lDate != null && rDate != null) {
                return lDate.equals(rDate);
            }
            return l.asText().equals(r.asText());
        }
        if (l.isContainerNode() && r.isContainerNode()) {
            return l.equals(r);
        }
        return false;
    }

    private int compare(JsonNode right, JsonNode left, JsonNode rightOriginal) {
        JsonNode l = left == null ? JsonNodeFactory.instance.nullNode() : left;
        JsonNode r = right == null ? JsonNodeFactory.instance.nullNode() : right;
        if (l.isNull() || r.isNull() || l.isMissingNode() || r.isMissingNode()) {
            throw typeError("Null values cannot be ordered.");
        }
        BigDecimal lNumber = asComparableNumber(l);
        BigDecimal rNumber = asComparableNumber(r);
        if (lNumber != null && rNumber != null) {
            return lNumber.compareTo(rNumber);
        }
        if (l.isTextual() && r.isTextual()) {
            Instant lDate = parseDate(l.asText());
            Instant rDate = parseDate(r.asText());
            if (lDate != null && rDate != null) {
                return lDate.compareTo(rDate);
            }
        }
        throw typeError("Values are not comparable with an ordering operator.");
    }

    private boolean contains(JsonNode right, JsonNode left, JsonNode rightOriginal) {
        JsonNode l = left == null ? JsonNodeFactory.instance.nullNode() : left;
        if (l.isTextual()) {
            if (right == null || !right.isTextual()) {
                throw typeError("String CONTAINS requires a string right operand.");
            }
            return l.asText().contains(right.asText());
        }
        if (l.isArray()) {
            for (JsonNode item : l) {
                if (equalsValues(right, item, right)) {
                    return true;
                }
            }
            return false;
        }
        throw typeError("CONTAINS requires a string or array left operand.");
    }

    private static BigDecimal asComparableNumber(JsonNode value) {
        if (value.isNumber()) {
            return decimal(value);
        }
        if (value.isTextual()) {
            return parseDecimal(value.asText());
        }
        return null;
    }

    private static BigDecimal decimal(JsonNode value) {
        return value.isBigDecimal() ? value.decimalValue() : new BigDecimal(value.asText());
    }

    private static BigDecimal parseDecimal(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Instant parseDate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        try {
            return Instant.parse(trimmed);
        } catch (DateTimeParseException ignored) {
            // Try offset/local variants below.
        }
        try {
            return OffsetDateTime.parse(trimmed).toInstant();
        } catch (DateTimeParseException ignored) {
            // Try local variants below.
        }
        try {
            return LocalDateTime.parse(trimmed).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
            // Try date-only below.
        }
        try {
            return LocalDate.parse(trimmed).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static ConditionEvaluationException typeError(String message) {
        return new ConditionEvaluationException(CONDITION_TYPE_ERROR, message);
    }
}
