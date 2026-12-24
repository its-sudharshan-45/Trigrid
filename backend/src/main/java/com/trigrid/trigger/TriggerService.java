package com.trigrid.trigger;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/**
 * Unified entry point for all trigger types (webhook, manual, schedule, app event).
 * Enforces eligibility, idempotency, execution creation, and job queue publication.
 */
public interface TriggerService {

    ExecutionCreationResult fire(TriggerRequest request);

    record TriggerRequest(
            UUID workflowId,
            String triggerType,
            JsonNode payload,
            String idempotencyKey,
            UUID userId,
            Integer version) {

        public TriggerRequest(
                UUID workflowId,
                String triggerType,
                JsonNode payload,
                String idempotencyKey,
                UUID userId) {
            this(workflowId, triggerType, payload, idempotencyKey, userId, null);
        }
    }

    record ExecutionCreationResult(UUID executionId, String status, boolean duplicate) {}
}

