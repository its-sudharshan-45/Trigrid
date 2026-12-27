package com.trigrid.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.port.ConnectedAccountUsagePort;
import java.util.Iterator;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Phase 8: {@link ConnectedAccountUsagePort} implementation. Scans the owner's
 * ACTIVE workflows' active-version definitions for {@code connectedAccountId}
 * references (mirrors {@link ActiveWorkflowIntegrationUsage}).
 */
@Component
public class ActiveWorkflowConnectorUsage implements ConnectedAccountUsagePort {

    private final WorkflowRepository workflowRepository;

    public ActiveWorkflowConnectorUsage(WorkflowRepository workflowRepository) {
        this.workflowRepository = workflowRepository;
    }

    @Override
    public boolean isUsedByActiveWorkflow(UUID connectedAccountId, UUID ownerId) {
        if (connectedAccountId == null || ownerId == null) return false;
        String target = connectedAccountId.toString();
        return workflowRepository
                .findAllByOwnerIdAndStatusAndDeletedAtIsNull(ownerId, WorkflowStatus.ACTIVE)
                .stream()
                .anyMatch(w -> w.getActiveVersion() != null
                        && references(w.getActiveVersion().getDefinition(), target));
    }

    static boolean references(JsonNode definition, String target) {
        if (definition == null) return false;
        if (definition.isObject()) {
            JsonNode ref = definition.get("connectedAccountId");
            if (ref != null && ref.isTextual() && target.equalsIgnoreCase(ref.asText().trim())) {
                return true;
            }
            Iterator<java.util.Map.Entry<String, JsonNode>> fields = definition.fields();
            while (fields.hasNext()) {
                if (references(fields.next().getValue(), target)) return true;
            }
        } else if (definition.isArray()) {
            for (JsonNode item : definition) {
                if (references(item, target)) return true;
            }
        }
        return false;
    }
}
