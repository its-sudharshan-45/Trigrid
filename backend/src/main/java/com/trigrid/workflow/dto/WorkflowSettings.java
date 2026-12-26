package com.trigrid.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Workflow-level execution defaults. Fields are nullable so omitted values can be
 * distinguished from explicit zeros and resolved by validation/execution defaults.
 *
 * <p>Phase 6 adds optional workflow-level {@code variables}: literal or
 * {@code {{...}}} template values seeded into the execution context before the
 * first node runs. Absent (all pre-Phase-6 definitions) means no variables.</p>
 */
public record WorkflowSettings(
        Integer timeoutSeconds,
        WorkflowRetryPolicy retryPolicy,
        Map<String, JsonNode> variables) {

    public WorkflowSettings {
        if (variables == null) {
            variables = null;
        } else {
            Map<String, JsonNode> copy = new LinkedHashMap<>();
            variables.forEach((k, v) -> copy.put(k, v == null ? null : v.deepCopy()));
            variables = copy;
        }
    }

    /** Back-compat constructor for pre-Phase-6 callers/tests. */
    public WorkflowSettings(Integer timeoutSeconds, WorkflowRetryPolicy retryPolicy) {
        this(timeoutSeconds, retryPolicy, null);
    }
}
