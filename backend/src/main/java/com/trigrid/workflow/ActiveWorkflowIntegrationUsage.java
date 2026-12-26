package com.trigrid.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.port.IntegrationUsagePort;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Phase 7: {@link IntegrationUsagePort} implementation. Scans the owner's
 * ACTIVE workflows' active-version definitions for {@code config.integrationId}
 * references. Definition sizes are bounded by workflow validation limits.
 */
@Component
public class ActiveWorkflowIntegrationUsage implements IntegrationUsagePort {

    private final WorkflowRepository workflowRepository;

    public ActiveWorkflowIntegrationUsage(WorkflowRepository workflowRepository) {
        this.workflowRepository = Objects.requireNonNull(workflowRepository, "workflowRepository");
    }

    @Override
    public boolean isUsedByActiveWorkflow(UUID integrationId, UUID ownerId) {
        if (integrationId == null || ownerId == null) {
            return false;
        }
        String target = integrationId.toString();
        return workflowRepository
                .findAllByOwnerIdAndStatusAndDeletedAtIsNull(ownerId, WorkflowStatus.ACTIVE)
                .stream()
                .anyMatch(w -> w.getActiveVersion() != null
                        && references(w.getActiveVersion().getDefinition(), target));
    }

    static boolean references(JsonNode definition, String integrationId) {
        if (definition == null) {
            return false;
        }
        if (definition.isObject()) {
            JsonNode ref = definition.get("integrationId");
            if (ref != null && ref.isTextual() && integrationId.equalsIgnoreCase(ref.asText().trim())) {
                return true;
            }
            Iterator<Map.Entry<String, JsonNode>> fields = definition.fields();
            while (fields.hasNext()) {
                if (references(fields.next().getValue(), integrationId)) {
                    return true;
                }
            }
        } else if (definition.isArray()) {
            for (JsonNode item : definition) {
                if (references(item, integrationId)) {
                    return true;
                }
            }
        }
        return false;
    }
}
