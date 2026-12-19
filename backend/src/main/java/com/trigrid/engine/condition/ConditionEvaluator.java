package com.trigrid.engine.condition;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/**
 * Evaluates CONDITION node rules (AND/OR groups, type-aware comparisons) and selects branch.
 */
public interface ConditionEvaluator {

    boolean evaluate(JsonNode conditionConfig, Map<String, Object> context);
}

