package com.trigrid.engine.condition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.config.ExecutionProperties;
import com.trigrid.engine.expression.PathExpressionResolver;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DefaultConditionEvaluatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final PathExpressionResolver resolver = new PathExpressionResolver(
            objectMapper,
            new ExecutionProperties(null, null, null, null, null, null, false, null, null, null, null, null, null, null, null, null, null));
    private final DefaultConditionEvaluator evaluator = new DefaultConditionEvaluator(resolver);

    private Map<String, Object> context() throws Exception {
        var body = objectMapper.readTree("""
                { "plan": "pro-annual", "seats": 5, "email": "a@b.com", "trialEnds": "2026-01-15" }
                """);
        return Map.of("trigger", Map.of("body", body));
    }

    private boolean eval(String configJson) throws Exception {
        return evaluator.evaluate(objectMapper.readTree(configJson), context());
    }

    @Test
    void equalsWithNumericStringCoercionAgainstNumber() throws Exception {
        // left resolves to number 5; right is the string "5" -> coerces against number.
        assertThat(eval("""
                { "logic": "AND", "rules": [
                    { "left": "{{trigger.body.seats}}", "operator": "EQUALS", "right": "5" }
                ] }
                """)).isTrue();
    }

    @Test
    void containsAndComparisonOperators() throws Exception {
        assertThat(eval("""
                { "logic": "AND", "rules": [
                    { "left": "{{trigger.body.plan}}", "operator": "CONTAINS", "right": "pro" },
                    { "left": "{{trigger.body.seats}}", "operator": "GREATER_THAN", "right": 3 }
                ] }
                """)).isTrue();
        assertThat(eval("""
                { "logic": "AND", "rules": [
                    { "left": "{{trigger.body.seats}}", "operator": "GREATER_THAN", "right": 9 }
                ] }
                """)).isFalse();
    }

    @Test
    void orLogicMatchesAnyRule() throws Exception {
        assertThat(eval("""
                { "logic": "OR", "rules": [
                    { "left": "{{trigger.body.plan}}", "operator": "EQUALS", "right": "free" },
                    { "left": "{{trigger.body.email}}", "operator": "IS_NOT_EMPTY" }
                ] }
                """)).isTrue();
    }

    @Test
    void isEmptyDetectsMissingAndBlank() throws Exception {
        assertThat(eval("""
                { "logic": "AND", "rules": [
                    { "left": "{{trigger.body.missing}}", "operator": "IS_EMPTY" }
                ] }
                """)).isTrue();
    }

    @Test
    void isoDatesCompareChronologically() throws Exception {
        assertThat(eval("""
                { "logic": "AND", "rules": [
                    { "left": "{{trigger.body.trialEnds}}", "operator": "LESS_THAN", "right": "2026-06-01" }
                ] }
                """)).isTrue();
    }

    @Test
    void unsupportedComparisonFailsWithTypeError() throws Exception {
        assertThatThrownBy(() -> eval("""
                { "logic": "AND", "rules": [
                    { "left": "{{trigger.body.plan}}", "operator": "GREATER_THAN", "right": 3 }
                ] }
                """))
                .isInstanceOfSatisfying(ConditionEvaluationException.class,
                        ex -> org.assertj.core.api.Assertions.assertThat(ex.errorCode())
                                .isEqualTo("CONDITION_TYPE_ERROR"));
    }

    @Test
    void invalidLogicAndEmptyRulesFail() throws Exception {
        assertThatThrownBy(() -> eval("""
{ "logic": "XOR", "rules": [] }
"""))
                .isInstanceOf(ConditionEvaluationException.class);
    }
}
