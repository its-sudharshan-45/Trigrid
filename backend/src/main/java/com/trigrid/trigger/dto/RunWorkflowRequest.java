package com.trigrid.trigger.dto;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Manual-run request body. {@code payload} becomes {@code trigger.body} in the
 * execution context; {@code version} optionally overrides the latest version.
 */
public record RunWorkflowRequest(JsonNode payload, Integer version) {}
