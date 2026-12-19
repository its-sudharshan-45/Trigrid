package com.trigrid.action;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Strategy contract for predefined workflow action handlers.
 * New action types are added by implementing this interface as a Spring component.
 */
public interface ActionHandler {

    String type();

    void validate(JsonNode config) throws InvalidNodeConfigException;

    ActionResult execute(ActionContext ctx)
            throws RetryableActionException, NonRetryableActionException;
}

