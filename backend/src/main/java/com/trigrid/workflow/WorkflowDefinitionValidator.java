package com.trigrid.workflow;

import static com.trigrid.workflow.NodeConfigValidator.integralValue;
import static com.trigrid.workflow.NodeConfigValidator.numberValue;
import static com.trigrid.workflow.WorkflowValidationCodes.CYCLE_DETECTED;
import static com.trigrid.workflow.WorkflowValidationCodes.INTEGRATION_NOT_OWNED;
import static com.trigrid.workflow.WorkflowValidationCodes.INVALID_CONFIG;
import static com.trigrid.workflow.WorkflowValidationCodes.INVALID_EDGE;
import static com.trigrid.workflow.WorkflowValidationCodes.MISSING_FIELD;
import static com.trigrid.workflow.WorkflowValidationCodes.MULTIPLE_INCOMING_EDGES;
import static com.trigrid.workflow.WorkflowValidationCodes.MULTIPLE_TRIGGERS;
import static com.trigrid.workflow.WorkflowValidationCodes.NO_TRIGGER;
import static com.trigrid.workflow.WorkflowValidationCodes.UNKNOWN_NODE_TYPE;
import static com.trigrid.workflow.WorkflowValidationCodes.CONNECTOR_NOT_OWNED;
import static com.trigrid.workflow.WorkflowValidationCodes.UNREACHABLE_NODE;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.port.ConnectedAccountOwnershipPort;
import com.trigrid.common.port.IntegrationOwnershipPort;
import com.trigrid.common.port.WorkflowOwnershipPort;
import com.trigrid.common.validation.NodeSpecRegistry;
import com.trigrid.workflow.NodeConfigValidator.ConnectorReference;
import com.trigrid.workflow.NodeConfigValidator.IntegrationReference;
import com.trigrid.workflow.dto.WorkflowDefinition;
import com.trigrid.workflow.WorkflowValidator.ValidationError;
import com.trigrid.workflow.WorkflowValidator.ValidationResult;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Default {@link WorkflowValidator}.
 *
 * <p>Light validation (save) checks document shape, limits, node IDs, and
 * supported node types so incomplete draft graphs can still be stored. Full
 * validation (activation, manual run, AI drafts) additionally verifies graph
 * rules, node configuration, expressions, and integration ownership. Every
 * error found is collected; the first error never short-circuits the rest.</p>
 */
@Component
public class WorkflowDefinitionValidator implements WorkflowValidator {

    static final int MAX_DEFINITION_BYTES = 512 * 1024;
    static final int MAX_NODES = 100;
    static final int MAX_EDGES = 200;

    private static final Pattern NODE_ID_PATTERN = Pattern.compile("[a-zA-Z0-9_-]{1,64}");

    private final ObjectMapper objectMapper;
    private final IntegrationOwnershipPort integrationOwnershipPort;
    private final WorkflowOwnershipPort workflowOwnershipPort;
    private final ConnectedAccountOwnershipPort connectedAccountOwnershipPort;

    @Autowired
    public WorkflowDefinitionValidator(
            ObjectMapper objectMapper,
            ObjectProvider<IntegrationOwnershipPort> integrationOwnershipPortProvider,
            ObjectProvider<WorkflowOwnershipPort> workflowOwnershipPortProvider,
            ObjectProvider<ConnectedAccountOwnershipPort> connectedAccountOwnershipPortProvider) {
        this(objectMapper,
                integrationOwnershipPortProvider.getIfAvailable(),
                workflowOwnershipPortProvider.getIfAvailable(),
                connectedAccountOwnershipPortProvider.getIfAvailable());
    }

    WorkflowDefinitionValidator(ObjectMapper objectMapper, IntegrationOwnershipPort integrationOwnershipPort) {
        this(objectMapper, integrationOwnershipPort, null, null);
    }

    WorkflowDefinitionValidator(
            ObjectMapper objectMapper,
            IntegrationOwnershipPort integrationOwnershipPort,
            WorkflowOwnershipPort workflowOwnershipPort) {
        this(objectMapper, integrationOwnershipPort, workflowOwnershipPort, null);
    }

    WorkflowDefinitionValidator(
            ObjectMapper objectMapper,
            IntegrationOwnershipPort integrationOwnershipPort,
            WorkflowOwnershipPort workflowOwnershipPort,
            ConnectedAccountOwnershipPort connectedAccountOwnershipPort) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.integrationOwnershipPort = integrationOwnershipPort;
        this.workflowOwnershipPort = workflowOwnershipPort;
        this.connectedAccountOwnershipPort = connectedAccountOwnershipPort;
    }

    @Override
    public ValidationResult validate(JsonNode definition, UUID ownerId, boolean fullValidation) {
        List<ValidationError> errors = new ArrayList<>();
        if (definition == null || definition.isNull() || definition.isMissingNode()) {
            errors.add(error(null, MISSING_FIELD, "Workflow definition is required"));
            return result(errors);
        }
        if (!definition.isObject()) {
            errors.add(error(null, INVALID_CONFIG, "Workflow definition must be a JSON object"));
            return result(errors);
        }

        checkDefinitionSize(definition, errors);
        validateSchemaVersion(definition, errors);

        Map<String, ParsedNode> nodesById = new LinkedHashMap<>();
        parseNodes(definition, errors, nodesById);
        List<EdgeInfo> edges = parseEdges(definition, errors);

        if (!fullValidation) {
            return result(errors);
        }

        validateSettings(definition, errors);
        Graph graph = validateGraph(nodesById, edges, errors);

        List<IntegrationReference> integrationReferences = new ArrayList<>();
        List<ConnectorReference> connectorReferences = new ArrayList<>();
        ExpressionValidator expressionValidator = new ExpressionValidator(
                nodesById.keySet(), graph.ancestorsByNode());
        for (ParsedNode node : nodesById.values()) {
            validateNodeRetry(node, errors);
            if (node.configValid() && node.type() != null && NodeSpecRegistry.isSupportedType(node.type())) {
                integrationReferences.addAll(
                        NodeConfigValidator.validate(node.id(), node.type(), node.config(), errors));
                if (node.type() != null && (node.type().equals("ACTION_GOOGLE_SHEETS")
                        || node.type().equals("ACTION_SLACK") || node.type().equals("ACTION_GITHUB"))) {
                    NodeConfigValidator.connectorReference(node.id(), node.config())
                            .ifPresent(connectorReferences::add);
                }
            }
            if (node.configValid() && node.config() != null) {
                expressionValidator.validateConfig(node.id(), node.config(), errors);
            }
        }
        validateIntegrationOwnership(integrationReferences, ownerId, errors);
        validateConnectorOwnership(connectorReferences, ownerId, errors);
        validateSubWorkflowOwnership(nodesById, ownerId, errors);
        return result(errors);
    }

    private void checkDefinitionSize(JsonNode definition, List<ValidationError> errors) {
        try {
            byte[] serialized = objectMapper.writeValueAsBytes(definition);
            if (serialized.length > MAX_DEFINITION_BYTES) {
                errors.add(error(null, INVALID_CONFIG,
                        "Workflow definition must not exceed 512 KB"));
            }
        } catch (JsonProcessingException ex) {
            errors.add(error(null, INVALID_CONFIG, "Workflow definition could not be serialized"));
        }
    }

    private void validateSchemaVersion(JsonNode definition, List<ValidationError> errors) {
        JsonNode schemaVersion = definition.get("schemaVersion");
        if (schemaVersion == null || schemaVersion.isNull()) {
            return;
        }
        Long version = integralValue(schemaVersion);
        if (version == null || version != WorkflowDefinition.CURRENT_SCHEMA_VERSION) {
            errors.add(error(null, INVALID_CONFIG, "'schemaVersion' must be 1"));
        }
    }

    private void parseNodes(
            JsonNode definition, List<ValidationError> errors, Map<String, ParsedNode> nodesById) {
        JsonNode nodesNode = definition.get("nodes");
        if (nodesNode == null || nodesNode.isNull()) {
            return;
        }
        if (!nodesNode.isArray()) {
            errors.add(error(null, INVALID_CONFIG, "'nodes' must be an array"));
            return;
        }
        if (nodesNode.size() > MAX_NODES) {
            errors.add(error(null, INVALID_CONFIG,
                    "Workflow definition must not contain more than " + MAX_NODES + " nodes"));
        }

        Set<String> seenIds = new HashSet<>();
        for (int i = 0; i < nodesNode.size(); i++) {
            JsonNode nodeJson = nodesNode.get(i);
            if (nodeJson == null || !nodeJson.isObject()) {
                errors.add(error(null, INVALID_CONFIG, "Node at index " + i + " must be a JSON object"));
                continue;
            }

            String nodeId = parseNodeId(nodeJson, i, seenIds, errors);
            String type = parseNodeType(nodeJson, nodeId, errors);
            if (nodeId == null) {
                continue;
            }

            JsonNode data = null;
            JsonNode config = null;
            boolean configValid = true;
            JsonNode dataNode = nodeJson.get("data");
            if (dataNode != null && !dataNode.isNull()) {
                if (!dataNode.isObject()) {
                    errors.add(error(nodeId, INVALID_CONFIG, "'data' must be a JSON object"));
                    configValid = false;
                } else {
                    data = dataNode;
                    JsonNode configNode = dataNode.get("config");
                    if (configNode != null && !configNode.isNull()) {
                        if (!configNode.isObject()) {
                            errors.add(error(nodeId, INVALID_CONFIG, "'data.config' must be a JSON object"));
                            configValid = false;
                        } else {
                            config = configNode;
                        }
                    }
                }
            }
            nodesById.put(nodeId, new ParsedNode(nodeId, type, data, config, configValid));
        }
    }

    private String parseNodeId(
            JsonNode nodeJson, int index, Set<String> seenIds, List<ValidationError> errors) {
        JsonNode idNode = nodeJson.get("id");
        if (idNode == null || idNode.isNull() || (idNode.isTextual() && idNode.asText().isBlank())) {
            errors.add(error(null, MISSING_FIELD,
                    "Node at index " + index + " is missing required field 'id'"));
            return null;
        }
        if (!idNode.isTextual()) {
            errors.add(error(null, INVALID_CONFIG,
                    "Node at index " + index + " field 'id' must be a string"));
            return null;
        }
        String candidate = idNode.asText();
        if (!NODE_ID_PATTERN.matcher(candidate).matches()) {
            errors.add(error(null, INVALID_CONFIG,
                    "Node ID '" + candidate + "' must match [a-zA-Z0-9_-]{1,64}"));
            return null;
        }
        if (!seenIds.add(candidate)) {
            errors.add(error(candidate, INVALID_CONFIG,
                    "Node ID '" + candidate + "' must be unique within the definition"));
            return null;
        }
        return candidate;
    }

    private String parseNodeType(JsonNode nodeJson, String nodeId, List<ValidationError> errors) {
        JsonNode typeNode = nodeJson.get("type");
        if (typeNode == null || typeNode.isNull() || (typeNode.isTextual() && typeNode.asText().isBlank())) {
            errors.add(error(nodeId, MISSING_FIELD, "'type' is required"));
            return null;
        }
        if (!typeNode.isTextual()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'type' must be a string"));
            return null;
        }
        String type = typeNode.asText();
        if (!NodeSpecRegistry.isSupportedType(type)) {
            errors.add(error(nodeId, UNKNOWN_NODE_TYPE, "Unsupported node type '" + type + "'"));
        }
        return type;
    }

    private List<EdgeInfo> parseEdges(JsonNode definition, List<ValidationError> errors) {
        List<EdgeInfo> edges = new ArrayList<>();
        JsonNode edgesNode = definition.get("edges");
        if (edgesNode == null || edgesNode.isNull()) {
            return edges;
        }
        if (!edgesNode.isArray()) {
            errors.add(error(null, INVALID_CONFIG, "'edges' must be an array"));
            return edges;
        }
        if (edgesNode.size() > MAX_EDGES) {
            errors.add(error(null, INVALID_CONFIG,
                    "Workflow definition must not contain more than " + MAX_EDGES + " edges"));
        }
        for (int i = 0; i < edgesNode.size(); i++) {
            JsonNode edgeNode = edgesNode.get(i);
            if (edgeNode == null || !edgeNode.isObject()) {
                errors.add(error(null, INVALID_EDGE, "Edge at index " + i + " must be a JSON object"));
                continue;
            }
            String source = parseEdgeEndpoint(edgeNode, "source", i, errors);
            String target = parseEdgeEndpoint(edgeNode, "target", i, errors);
            if (source == null || target == null) {
                continue;
            }
            JsonNode handle = edgeNode.get("sourceHandle");
            if (handle != null && handle.isNull()) {
                handle = null;
            }
            edges.add(new EdgeInfo(source, target, handle));
        }
        return edges;
    }

    private String parseEdgeEndpoint(
            JsonNode edgeNode, String field, int index, List<ValidationError> errors) {
        JsonNode value = edgeNode.get(field);
        if (value == null || value.isNull() || (value.isTextual() && value.asText().isBlank())) {
            errors.add(error(null, INVALID_EDGE,
                    "Edge at index " + index + " is missing required field '" + field + "'"));
            return null;
        }
        if (!value.isTextual()) {
            errors.add(error(null, INVALID_EDGE,
                    "Edge at index " + index + " field '" + field + "' must be a string"));
            return null;
        }
        return value.asText();
    }

    private void validateSettings(JsonNode definition, List<ValidationError> errors) {
        JsonNode settings = definition.get("settings");
        if (settings == null || settings.isNull()) {
            return;
        }
        if (!settings.isObject()) {
            errors.add(error(null, INVALID_CONFIG, "'settings' must be a JSON object"));
            return;
        }
        JsonNode timeout = settings.get("timeoutSeconds");
        if (timeout != null && !timeout.isNull()) {
            Long value = integralValue(timeout);
            if (value == null) {
                errors.add(error(null, INVALID_CONFIG, "'settings.timeoutSeconds' must be an integer"));
            } else if (value < 1 || value > 900) {
                errors.add(error(null, INVALID_CONFIG,
                        "'settings.timeoutSeconds' must be between 1 and 900"));
            }
        }
        JsonNode retry = settings.get("retryPolicy");
        if (retry != null && !retry.isNull()) {
            validateRetryPolicy(null, retry, "settings.retryPolicy", errors);
        }
        JsonNode variables = settings.get("variables");
        if (variables != null && !variables.isNull()) {
            if (!variables.isObject()) {
                errors.add(error(null, INVALID_CONFIG, "'settings.variables' must be an object"));
            } else {
                variables.fieldNames().forEachRemaining(name -> {
                    if (!NodeConfigValidator.isValidVariableName(name)) {
                        errors.add(error(null, INVALID_CONFIG,
                                "Variable name '" + name + "' must match [A-Za-z0-9_-]{1,64}"));
                    }
                });
            }
        }
    }

    private void validateSubWorkflowOwnership(
            Map<String, ParsedNode> nodesById, UUID ownerId, List<ValidationError> errors) {
        for (ParsedNode node : nodesById.values()) {
            if (!"ACTION_SUB_WORKFLOW".equals(node.type()) || !node.configValid()) {
                continue;
            }
            for (UUID workflowId : NodeConfigValidator.subWorkflowReferences(node.config())) {
                if (workflowOwnershipPort == null || ownerId == null
                        || !workflowOwnershipPort.isOwnedBy(workflowId, ownerId)) {
                    errors.add(error(node.id(), WorkflowValidationCodes.SUB_WORKFLOW_NOT_OWNED,
                            "Sub-workflow is not owned by the workflow owner"));
                }
            }
        }
    }

    private void validateNodeRetry(ParsedNode node, List<ValidationError> errors) {
        if (node.data() == null || !node.data().isObject()) {
            return;
        }
        JsonNode retry = node.data().get("retry");
        if (retry != null && !retry.isNull()) {
            validateRetryPolicy(node.id(), retry, "data.retry", errors);
        }
    }

    private void validateRetryPolicy(
            String nodeId, JsonNode retry, String path, List<ValidationError> errors) {
        if (!retry.isObject()) {
            errors.add(error(nodeId, INVALID_CONFIG, "'" + path + "' must be a JSON object"));
            return;
        }
        JsonNode maxRetries = retry.get("maxRetries");
        if (maxRetries != null && !maxRetries.isNull()) {
            Long value = integralValue(maxRetries);
            if (value == null) {
                errors.add(error(nodeId, INVALID_CONFIG, "'" + path + ".maxRetries' must be an integer"));
            } else if (value < 0 || value > 10) {
                errors.add(error(nodeId, INVALID_CONFIG,
                        "'" + path + ".maxRetries' must be between 0 and 10"));
            }
        }
        validateNonNegativeInteger(nodeId, retry, path, "initialDelayMs", errors);
        validateNonNegativeInteger(nodeId, retry, path, "maxDelayMs", errors);

        JsonNode multiplier = retry.get("multiplier");
        if (multiplier != null && !multiplier.isNull()) {
            Double value = numberValue(multiplier);
            if (value == null) {
                errors.add(error(nodeId, INVALID_CONFIG, "'" + path + ".multiplier' must be a number"));
            } else if (value <= 0) {
                errors.add(error(nodeId, INVALID_CONFIG,
                        "'" + path + ".multiplier' must be greater than 0"));
            }
        }
        JsonNode jitter = retry.get("jitter");
        if (jitter != null && !jitter.isNull()) {
            Double value = numberValue(jitter);
            if (value == null) {
                errors.add(error(nodeId, INVALID_CONFIG, "'" + path + ".jitter' must be a number"));
            } else if (value < 0 || value > 1) {
                errors.add(error(nodeId, INVALID_CONFIG,
                        "'" + path + ".jitter' must be between 0 and 1"));
            }
        }
    }

    private void validateNonNegativeInteger(
            String nodeId,
            JsonNode retry,
            String path,
            String field,
            List<ValidationError> errors) {
        JsonNode valueNode = retry.get(field);
        if (valueNode == null || valueNode.isNull()) {
            return;
        }
        Long value = integralValue(valueNode);
        if (value == null) {
            errors.add(error(nodeId, INVALID_CONFIG, "'" + path + "." + field + "' must be an integer"));
        } else if (value < 0) {
            errors.add(error(nodeId, INVALID_CONFIG,
                    "'" + path + "." + field + "' must not be negative"));
        }
    }

    private Graph validateGraph(
            Map<String, ParsedNode> nodesById, List<EdgeInfo> edges, List<ValidationError> errors) {
        List<ParsedNode> triggers = nodesById.values().stream()
                .filter(node -> NodeSpecRegistry.TRIGGER_TYPES.contains(node.type()))
                .toList();
        if (triggers.isEmpty()) {
            errors.add(error(null, NO_TRIGGER,
                    "Workflow definition must contain exactly one trigger node"));
        } else if (triggers.size() > 1) {
            errors.add(error(null, MULTIPLE_TRIGGERS,
                    "Workflow definition must contain exactly one trigger node"));
        }

        Map<String, List<String>> outgoing = new LinkedHashMap<>();
        Map<String, List<String>> incoming = new LinkedHashMap<>();
        for (String nodeId : nodesById.keySet()) {
            outgoing.put(nodeId, new ArrayList<>());
            incoming.put(nodeId, new ArrayList<>());
        }

        for (EdgeInfo edge : edges) {
            ParsedNode sourceNode = nodesById.get(edge.source());
            ParsedNode targetNode = nodesById.get(edge.target());
            String errorNodeId = sourceNode != null ? edge.source() : null;
            boolean endpointsValid = true;
            if (sourceNode == null) {
                errors.add(error(errorNodeId, INVALID_EDGE,
                        "Edge source references unknown node '" + edge.source() + "'"));
                endpointsValid = false;
            }
            if (targetNode == null) {
                errors.add(error(errorNodeId, INVALID_EDGE,
                        "Edge target references unknown node '" + edge.target() + "'"));
                endpointsValid = false;
            }
            if (endpointsValid && edge.source().equals(edge.target())) {
                errors.add(error(edge.source(), INVALID_EDGE, "Self-loops are not allowed"));
                continue;
            }
            validateEdgeHandle(sourceNode, edge, errors);
            if (endpointsValid) {
                outgoing.get(edge.source()).add(edge.target());
                incoming.get(edge.target()).add(edge.source());
            }
        }

        for (ParsedNode node : nodesById.values()) {
            // Phase 6: CONTROL_JOIN is the one node type allowed multiple incoming
            // edges (branch merge). Every other node keeps the tree rule.
            if (!NodeSpecRegistry.TRIGGER_TYPES.contains(node.type())
                    && !"CONTROL_JOIN".equals(node.type())
                    && incoming.get(node.id()).size() > 1) {
                errors.add(error(node.id(), MULTIPLE_INCOMING_EDGES,
                        "Node must have exactly one incoming edge"));
            }
        }

        validateControlStructure(nodesById, edges, outgoing, errors);

        if (hasCycle(nodesById.keySet(), outgoing)) {
            errors.add(error(null, CYCLE_DETECTED, "Workflow graph must be acyclic"));
        }

        if (triggers.size() == 1) {
            Set<String> reachable = reachableFrom(triggers.get(0).id(), outgoing);
            for (String nodeId : nodesById.keySet()) {
                if (!reachable.contains(nodeId)) {
                    errors.add(error(nodeId, UNREACHABLE_NODE,
                            "Node is not connected to the trigger"));
                }
            }
        }

        Map<String, Set<String>> ancestorsByNode = new HashMap<>();
        for (String nodeId : nodesById.keySet()) {
            ancestorsByNode.put(nodeId, ancestorsOf(nodeId, incoming));
        }
        return new Graph(ancestorsByNode);
    }

    private void validateEdgeHandle(ParsedNode sourceNode, EdgeInfo edge, List<ValidationError> errors) {
        if (sourceNode == null || !NodeSpecRegistry.isSupportedType(sourceNode.type())) {
            return;
        }
        JsonNode handle = edge.sourceHandle();
        if (NodeSpecRegistry.CONDITION_TYPES.contains(sourceNode.type())) {
            if (handle == null || !handle.isTextual()
                    || (!"true".equals(handle.asText()) && !"false".equals(handle.asText()))) {
                errors.add(error(sourceNode.id(), INVALID_EDGE,
                        "Condition node edges must use sourceHandle 'true' or 'false'"));
            }
        } else if ("CONTROL_LOOP".equals(sourceNode.type())) {
            if (handle == null || !handle.isTextual()
                    || (!"body".equals(handle.asText()) && !"done".equals(handle.asText()))) {
                errors.add(error(sourceNode.id(), INVALID_EDGE,
                        "Loop node edges must use sourceHandle 'body' or 'done'"));
            }
        } else if (handle != null) {
            errors.add(error(sourceNode.id(), INVALID_EDGE,
                    "Only condition and loop node edges may specify 'sourceHandle'"));
        }
    }

    private void validateControlStructure(
            Map<String, ParsedNode> nodesById,
            List<EdgeInfo> edges,
            Map<String, List<String>> outgoing,
            List<ValidationError> errors) {
        for (ParsedNode node : nodesById.values()) {
            List<EdgeInfo> own = edges.stream()
                    .filter(e -> node.id().equals(e.source()) && nodesById.containsKey(e.target()))
                    .toList();
            if ("CONTROL_LOOP".equals(node.type())) {
                long bodyCount = own.stream().filter(e -> handleIs(e, "body")).count();
                long doneCount = own.stream().filter(e -> handleIs(e, "done")).count();
                if (bodyCount != 1) {
                    errors.add(error(node.id(), INVALID_EDGE,
                            "Loop node must have exactly one 'body' edge"));
                }
                if (doneCount > 1) {
                    errors.add(error(node.id(), INVALID_EDGE,
                            "Loop node must have at most one 'done' edge"));
                }
                if (bodyCount == 1 && doneCount == 1) {
                    String bodyTarget = own.stream().filter(e -> handleIs(e, "body")).findFirst().orElseThrow().target();
                    String doneTarget = own.stream().filter(e -> handleIs(e, "done")).findFirst().orElseThrow().target();
                    Set<String> bodyReachable = reachableFrom(bodyTarget, outgoing);
                    Set<String> doneReachable = reachableFrom(doneTarget, outgoing);
                    bodyReachable.retainAll(doneReachable);
                    if (!bodyReachable.isEmpty()) {
                        errors.add(error(node.id(), INVALID_EDGE,
                                "Loop body and 'done' paths must not converge on the same node"));
                    }
                }
            } else if ("CONTROL_PARALLEL".equals(node.type())) {
                if (own.size() < 2) {
                    errors.add(error(node.id(), INVALID_EDGE,
                            "Parallel node must have at least two branch edges"));
                }
                if (own.size() > 8) {
                    errors.add(error(node.id(), INVALID_CONFIG,
                            "Parallel node must have at most 8 branch edges"));
                }
            } else if ("CONTROL_JOIN".equals(node.type())) {
                if (incomingCount(edges, node.id()) == 0) {
                    errors.add(error(node.id(), INVALID_EDGE,
                            "Join node must have at least one incoming edge"));
                }
            }
        }
    }

    private static long incomingCount(List<EdgeInfo> edges, String nodeId) {
        return edges.stream().filter(e -> nodeId.equals(e.target())).count();
    }

    private static boolean handleIs(EdgeInfo edge, String handle) {
        return edge.sourceHandle() != null && edge.sourceHandle().isTextual()
                && handle.equals(edge.sourceHandle().asText());
    }

    private boolean hasCycle(Set<String> nodeIds, Map<String, List<String>> outgoing) {
        Map<String, Integer> indegree = new HashMap<>();
        for (String nodeId : nodeIds) {
            indegree.put(nodeId, 0);
        }
        for (List<String> targets : outgoing.values()) {
            for (String target : targets) {
                indegree.merge(target, 1, Integer::sum);
            }
        }
        Deque<String> queue = new ArrayDeque<>();
        for (String nodeId : nodeIds) {
            if (indegree.get(nodeId) == 0) {
                queue.add(nodeId);
            }
        }
        int processed = 0;
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            processed++;
            for (String target : outgoing.getOrDefault(current, List.of())) {
                int remaining = indegree.merge(target, -1, Integer::sum);
                if (remaining == 0) {
                    queue.addLast(target);
                }
            }
        }
        return processed < nodeIds.size();
    }

    private Set<String> reachableFrom(String start, Map<String, List<String>> outgoing) {
        Set<String> reachable = new LinkedHashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        reachable.add(start);
        stack.push(start);
        while (!stack.isEmpty()) {
            String current = stack.pop();
            for (String target : outgoing.getOrDefault(current, List.of())) {
                if (reachable.add(target)) {
                    stack.push(target);
                }
            }
        }
        return reachable;
    }

    private Set<String> ancestorsOf(String nodeId, Map<String, List<String>> incoming) {
        Set<String> ancestors = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>(incoming.getOrDefault(nodeId, List.of()));
        while (!stack.isEmpty()) {
            String current = stack.pop();
            if (nodeId.equals(current)) {
                continue;
            }
            if (ancestors.add(current)) {
                stack.addAll(incoming.getOrDefault(current, List.of()));
            }
        }
        return ancestors;
    }

    private void validateIntegrationOwnership(
            List<IntegrationReference> references, UUID ownerId, List<ValidationError> errors) {
        for (IntegrationReference reference : references) {
            if (integrationOwnershipPort == null || ownerId == null) {
                errors.add(error(reference.nodeId(), INTEGRATION_NOT_OWNED,
                        "Integration ownership could not be verified"));
                continue;
            }
            if (!integrationOwnershipPort.isOwnedBy(reference.integrationId(), ownerId)) {
                errors.add(error(reference.nodeId(), INTEGRATION_NOT_OWNED,
                        "Integration is not owned by the workflow owner"));
            }
        }
    }

    /** Phase 8: connector connected-account ownership (mirrors integration ownership). */
    private void validateConnectorOwnership(
            List<ConnectorReference> references, UUID ownerId, List<ValidationError> errors) {
        for (ConnectorReference reference : references) {
            if (connectedAccountOwnershipPort == null || ownerId == null) {
                errors.add(error(reference.nodeId(), CONNECTOR_NOT_OWNED,
                        "Connected account ownership could not be verified"));
                continue;
            }
            if (!connectedAccountOwnershipPort.isOwnedBy(reference.connectedAccountId(), ownerId)) {
                errors.add(error(reference.nodeId(), CONNECTOR_NOT_OWNED,
                        "Connected account is not owned by the workflow owner"));
            }
        }
    }

    private static ValidationResult result(List<ValidationError> errors) {
        return new ValidationResult(errors.isEmpty(), List.copyOf(errors));
    }

    private static ValidationError error(String nodeId, String code, String message) {
        return new ValidationError(nodeId, code, message);
    }

    private record ParsedNode(
            String id, String type, JsonNode data, JsonNode config, boolean configValid) {}

    private record EdgeInfo(String source, String target, JsonNode sourceHandle) {}

    private record Graph(Map<String, Set<String>> ancestorsByNode) {}
}
