package com.trigrid.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.oauth.OAuthProvider;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Phase 8: an application connector. Adding a provider means implementing this
 * interface plus an {@code ActionHandler} adapter — the workflow engine,
 * registries, and token machinery are unchanged.
 */
public interface ApplicationConnector {

    OAuthProvider provider();

    String displayName();

    String description();

    /** Short monogram shown in the frontend directory (no external assets). */
    String monogram();

    List<ConnectorOperation> operations();

    default ConnectorOperation operation(String id) {
        return operations().stream().filter(o -> o.id().equals(id)).findFirst().orElse(null);
    }

    /** Executes one operation. The access token is supplied by the framework
     *  (already refreshed) and must never be logged or returned. */
    ConnectorResult execute(ConnectorContext ctx, JsonNode config);

    /** Extra per-operation validation beyond required-field descriptors. */
    default void validateOperation(String operationId, JsonNode config) {}

    record ConnectorContext(
            UUID ownerId,
            UUID connectedAccountId,
            OAuthProvider provider,
            String operationKey,
            UUID executionId,
            String nodeId,
            String accessToken) {}

    record ConnectorResult(Map<String, Object> output, String method, String url, Integer statusCode) {}
}
