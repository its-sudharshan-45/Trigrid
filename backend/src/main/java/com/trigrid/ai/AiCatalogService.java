package com.trigrid.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.common.validation.NodeSpecRegistry;
import com.trigrid.connector.ApplicationConnector;
import com.trigrid.connector.ConnectorAccountService;
import com.trigrid.connector.ConnectorOperation;
import com.trigrid.connector.ConnectorRegistry;
import com.trigrid.connector.dto.ConnectedAccountResponse;
import com.trigrid.integration.IntegrationService;
import com.trigrid.integration.dto.IntegrationResponse;
import com.trigrid.oauth.OAuthProvider;
import com.trigrid.workflow.WorkflowService;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 9: builds the AI context catalog — supported node types/fields from
 * {@link NodeSpecRegistry}, connector operations from the live
 * {@link ConnectorRegistry}, and the caller's own integrations, connected
 * accounts, and workflows (ids + display metadata only, never secrets).
 */
@Service
public class AiCatalogService {

    record UserResources(Set<UUID> integrationIds, Set<UUID> connectedAccountIds, Set<UUID> workflowIds) {}

    record Catalog(UserResources resources, JsonNode promptJson) {}

    private static final int MAX_RESOURCES_EACH = 50;

    private final ConnectorRegistry connectorRegistry;
    private final IntegrationService integrationService;
    private final ConnectorAccountService connectorAccountService;
    private final WorkflowService workflowService;
    private final ObjectMapper objectMapper;

    public AiCatalogService(ConnectorRegistry connectorRegistry, IntegrationService integrationService,
                            ConnectorAccountService connectorAccountService, WorkflowService workflowService,
                            ObjectMapper objectMapper) {
        this.connectorRegistry = Objects.requireNonNull(connectorRegistry);
        this.integrationService = Objects.requireNonNull(integrationService);
        this.connectorAccountService = Objects.requireNonNull(connectorAccountService);
        this.workflowService = Objects.requireNonNull(workflowService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Transactional(readOnly = true)
    public Catalog catalogFor(UUID ownerId) {
        ObjectNode root = objectMapper.createObjectNode();

        ArrayNode nodes = root.putArray("supportedNodeTypes");
        for (AiNodeCatalog.NodeSpec spec : AiNodeCatalog.all()) {
            ObjectNode item = nodes.addObject();
            item.put("type", spec.type());
            item.put("category", spec.category());
            item.set("allowedConfigFields", stringArray(spec.allowedFields()));
            item.set("requiredConfigFields", stringArray(spec.requiredFields()));
            item.put("notes", spec.notes());
        }

        ArrayNode connectors = root.putArray("connectorOperations");
        for (ApplicationConnector connector : connectorRegistry.all()) {
            ObjectNode item = connectors.addObject();
            item.put("provider", connector.provider().name());
            item.put("displayName", connector.displayName());
            item.put("description", connector.description());
            item.put("nodeType", nodeTypeFor(connector.provider()));
            ArrayNode ops = item.putArray("operations");
            for (ConnectorOperation op : connector.operations()) {
                ObjectNode opNode = ops.addObject();
                opNode.put("id", op.id());
                opNode.put("label", op.label());
                opNode.put("readOnly", op.readOnly());
                ArrayNode fields = opNode.putArray("fields");
                for (ConnectorOperation.FieldDescriptor field : op.fields()) {
                    ObjectNode f = fields.addObject();
                    f.put("name", field.name());
                    f.put("required", field.required());
                    if (field.hint() != null && !field.hint().isBlank()) {
                        f.put("hint", field.hint());
                    }
                }
            }
        }

        Set<UUID> integrationIds = new LinkedHashSet<>();
        ArrayNode integrations = root.putArray("userIntegrations");
        for (IntegrationResponse integration : safeIntegrations(ownerId)) {
            integrationIds.add(integration.id());
            ObjectNode item = integrations.addObject();
            item.put("id", integration.id().toString());
            item.put("name", integration.name());
            item.put("type", String.valueOf(integration.type()));
            item.put("status", String.valueOf(integration.status()));
        }

        Set<UUID> accountIds = new LinkedHashSet<>();
        ArrayNode accounts = root.putArray("userConnectedAccounts");
        for (ConnectedAccountResponse account : safeAccounts(ownerId)) {
            accountIds.add(account.id());
            ObjectNode item = accounts.addObject();
            item.put("id", account.id().toString());
            item.put("provider", account.provider());
            if (account.displayName() != null) {
                item.put("displayName", account.displayName());
            }
            item.put("status", account.status());
        }

        Set<UUID> workflowIds = new LinkedHashSet<>();
        ArrayNode workflows = root.putArray("userWorkflows");
        try {
            workflowService.list(ownerId, 0, MAX_RESOURCES_EACH, null, null, null).items()
                    .forEach(summary -> {
                        workflowIds.add(summary.id());
                        ObjectNode item = workflows.addObject();
                        item.put("id", summary.id().toString());
                        item.put("name", summary.name());
                        item.put("status", String.valueOf(summary.status()));
                    });
        } catch (RuntimeException ignored) {
            // Resource listing is best-effort context; generation still works without it.
        }

        root.put("supportedAppEvents", String.join(",", NodeSpecRegistry.SUPPORTED_APP_EVENTS));
        return new Catalog(new UserResources(integrationIds, accountIds, workflowIds), root);
    }

    private List<IntegrationResponse> safeIntegrations(UUID ownerId) {
        try {
            List<IntegrationResponse> all = integrationService.list(ownerId);
            return all.size() <= MAX_RESOURCES_EACH ? all : all.subList(0, MAX_RESOURCES_EACH);
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private List<ConnectedAccountResponse> safeAccounts(UUID ownerId) {
        try {
            List<ConnectedAccountResponse> all = connectorAccountService.list(ownerId);
            return all.size() <= MAX_RESOURCES_EACH ? all : all.subList(0, MAX_RESOURCES_EACH);
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private ArrayNode stringArray(List<String> values) {
        ArrayNode array = objectMapper.createArrayNode();
        values.forEach(array::add);
        return array;
    }

    static String nodeTypeFor(OAuthProvider provider) {
        return switch (provider) {
            case GOOGLE -> "ACTION_GOOGLE_SHEETS";
            case SLACK -> "ACTION_SLACK";
            case GITHUB -> "ACTION_GITHUB";
        };
    }
}
