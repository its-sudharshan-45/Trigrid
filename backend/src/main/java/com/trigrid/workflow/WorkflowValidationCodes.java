package com.trigrid.workflow;

/**
 * Validation error codes returned in {@link WorkflowValidator.ValidationError}
 * and exposed as {@code 422 WORKFLOW_INVALID} details.
 */
final class WorkflowValidationCodes {

    static final String MISSING_FIELD = "MISSING_FIELD";
    static final String UNKNOWN_NODE_TYPE = "UNKNOWN_NODE_TYPE";
    static final String NO_TRIGGER = "NO_TRIGGER";
    static final String MULTIPLE_TRIGGERS = "MULTIPLE_TRIGGERS";
    static final String UNREACHABLE_NODE = "UNREACHABLE_NODE";
    static final String CYCLE_DETECTED = "CYCLE_DETECTED";
    static final String INVALID_EDGE = "INVALID_EDGE";
    static final String MULTIPLE_INCOMING_EDGES = "MULTIPLE_INCOMING_EDGES";
    static final String INVALID_EXPRESSION = "INVALID_EXPRESSION";
    static final String INTEGRATION_NOT_OWNED = "INTEGRATION_NOT_OWNED";
    static final String INVALID_CONFIG = "INVALID_CONFIG";
    static final String SUB_WORKFLOW_NOT_OWNED = "SUB_WORKFLOW_NOT_OWNED";
    static final String CONNECTOR_NOT_OWNED = "CONNECTOR_NOT_OWNED";

    private WorkflowValidationCodes() {}
}
