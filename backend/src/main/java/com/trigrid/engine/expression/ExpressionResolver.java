package com.trigrid.engine.expression;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/**
 * Path-only {@code {{path}}} expression resolver (no arbitrary code execution).
 */
public interface ExpressionResolver {

    JsonNode resolve(JsonNode config, Map<String, Object> context);
}

