package com.trigrid.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.ai.dto.AiDtos.MissingCredential;
import com.trigrid.common.util.SensitiveJsonMasker;
import com.trigrid.common.validation.NodeSpecRegistry;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Phase 9: deterministic sanitization of AI-generated workflow definitions.
 * Drops unsupported node types and unknown config fields, replaces invented
 * resource IDs with a blank (later reported as a missing credential) so the
 * draft can be edited, masks secret-looking values, normalizes settings,
 * edge handles, ids, and layout positions. The backend
 * {@code WorkflowValidator} remains the final authority after this pass.
 */
@Component
public class AiDraftSanitizer {

    record Result(JsonNode definition, List<String> droppedNotes, List<MissingCredential> missingCredentials) {}

    private static final Set<String> CONNECTOR_TYPES = Set.of(
            "ACTION_GOOGLE_SHEETS", "ACTION_SLACK", "ACTION_GITHUB");

    private final ObjectMapper objectMapper;
    private final SensitiveJsonMasker jsonMasker;

    public AiDraftSanitizer(ObjectMapper objectMapper, SensitiveJsonMasker jsonMasker) {
        this.objectMapper = objectMapper;
        this.jsonMasker = jsonMasker;
    }

    public Result sanitize(JsonNode raw, AiCatalogService.UserResources resources) {
        List<String> notes = new ArrayList<>();
        List<MissingCredential> missing = new ArrayList<>();
        if (raw == null || !raw.isObject()) {
            throw new IllegalArgumentException("AI response did not contain a workflow definition object.");
        }

        Map<String, String> typeByNodeId = new LinkedHashMap<>();
        ArrayNode nodes = objectMapper.createArrayNode();
        JsonNode rawNodes = raw.path("nodes");
        if (rawNodes.isArray()) {
            Set<String> usedIds = new HashSet<>();
            for (JsonNode rawNode : rawNodes) {
                if (rawNode == null || !rawNode.isObject()) {
                    notes.add("Dropped a malformed node entry.");
                    continue;
                }
                String type = textOrNull(rawNode.get("type"));
                String requestedId = textOrNull(rawNode.get("id"));
                if (!AiNodeCatalog.isSupported(type)) {
                    notes.add("Dropped unsupported node type '" + (type == null ? "?" : type)
                            + "'" + (requestedId == null ? "" : " (id '" + requestedId + "')")
                            + ": Trigrid does not support it.");
                    continue;
                }
                String id = uniqueId(requestedId, type, usedIds, notes);
                typeByNodeId.put(id, type);

                ObjectNode node = objectMapper.createObjectNode();
                node.put("id", id);
                node.put("type", type);
                ObjectNode data = node.putObject("data");
                JsonNode rawData = rawNode.path("data");
                String label = truncate(textOrNull(rawData.path("label")), 150);
                data.put("label", label == null || label.isBlank() ? AiNodeCatalog.labelFor(type) : label);
                data.set("config", sanitizedConfig(type, id, rawData.path("config"), resources, missing));
                JsonNode rawRetry = rawData.get("retry");
                if (rawRetry != null && rawRetry.isObject()) {
                    data.set("retry", sanitizeRetryPolicy(rawRetry));
                }
                nodes.add(node);
            }
        }

        ArrayNode edges = objectMapper.createArrayNode();
        JsonNode rawEdges = raw.path("edges");
        if (rawEdges.isArray()) {
            Set<String> seenEdges = new HashSet<>();
            Set<String> usedEdgeIds = new HashSet<>();
            int counter = 0;
            for (JsonNode rawEdge : rawEdges) {
                if (rawEdge == null || !rawEdge.isObject()) {
                    continue;
                }
                String source = textOrNull(rawEdge.get("source"));
                String target = textOrNull(rawEdge.get("target"));
                if (source == null || target == null || !typeByNodeId.containsKey(source)
                        || !typeByNodeId.containsKey(target)) {
                    notes.add("Dropped an edge referencing an unknown node.");
                    continue;
                }
                if (source.equals(target)) {
                    notes.add("Dropped a self-loop edge on node '" + source + "'.");
                    continue;
                }
                String handle = sanitizedHandle(typeByNodeId.get(source), textOrNull(rawEdge.get("sourceHandle")));
                String key = source + "->" + target + ":" + handle;
                if (!seenEdges.add(key)) {
                    continue;
                }
                counter++;
                String edgeId = textOrNull(rawEdge.get("id"));
                if (edgeId == null || !edgeId.matches("[a-zA-Z0-9_-]{1,64}") || !usedEdgeIds.add(edgeId)) {
                    edgeId = "edge_" + counter;
                    while (!usedEdgeIds.add(edgeId)) {
                        counter++;
                        edgeId = "edge_" + counter;
                    }
                }
                ObjectNode edge = objectMapper.createObjectNode();
                edge.put("id", edgeId);
                edge.put("source", source);
                edge.put("target", target);
                if (handle != null) {
                    edge.put("sourceHandle", handle);
                }
                edges.add(edge);
            }
        }

        ObjectNode definition = objectMapper.createObjectNode();
        definition.put("schemaVersion", 1);
        definition.set("settings", sanitizedSettings(raw.path("settings"), jsonMasker, objectMapper));
        definition.set("nodes", nodes);
        definition.set("edges", edges);
        layout(nodes, edges);
        return new Result(definition, List.copyOf(notes), List.copyOf(missing));
    }

    private JsonNode sanitizedConfig(String type, String nodeId, JsonNode rawConfig,
                                     AiCatalogService.UserResources resources, List<MissingCredential> missing) {
        ObjectNode config = objectMapper.createObjectNode();
        if (rawConfig != null && rawConfig.isObject()) {
            Set<String> allowed = Set.copyOf(AiNodeCatalog.spec(type).allowedFields());
            Iterator<Map.Entry<String, JsonNode>> fields = rawConfig.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (allowed.contains(field.getKey())) {
                    config.set(field.getKey(), field.getValue());
                }
            }
        }
        // Resource references: only ids the owner actually has may survive.
        Set<String> allowed = Set.copyOf(AiNodeCatalog.spec(type).allowedFields());
        boolean emailRequired = "ACTION_SEND_EMAIL".equals(type);
        if (allowed.contains("integrationId")) {
            enforceResource(config, "integrationId", resources.integrationIds(), nodeId, "INTEGRATION",
                    "No matching integration is configured; select one in the editor.", missing, emailRequired);
        }
        if (allowed.contains("connectedAccountId")) {
            enforceResource(config, "connectedAccountId", resources.connectedAccountIds(), nodeId,
                    "CONNECTED_ACCOUNT", "No matching connected account is configured; connect one in Integrations.",
                    missing, true);
        }
        if (allowed.contains("workflowId")) {
            enforceResource(config, "workflowId", resources.workflowIds(), nodeId, "SUB_WORKFLOW",
                    "No matching workflow is available; select one of your workflows in the editor.", missing, true);
        }
        return jsonMasker.maskNode(config);
    }

    private void enforceResource(ObjectNode config, String field, Set<UUID> allowed, String nodeId,
                                 String kind, String message, List<MissingCredential> missing,
                                 boolean required) {
        JsonNode value = config.get(field);
        if (value == null || value.isNull()) {
            if (required) {
                // Materialize as "" so the frontend schema (string required) parses;
                // the deterministic missing-credential scan reports it to the user.
                config.put(field, "");
            }
            return;
        }
        String text = value.isTextual() ? value.asText().trim() : "";
        UUID parsed = parseUuid(text);
        if (parsed != null && allowed.contains(parsed)) {
            config.put(field, parsed.toString());
            return;
        }
        if (required) {
            if (!text.isEmpty()) {
                missing.add(new MissingCredential(nodeId, kind, message));
            }
            config.put(field, "");
        } else {
            config.remove(field);
        }
    }


    /** Deterministic missing-credential scan of a sanitized definition (independent of AI claims). */
    public List<MissingCredential> findMissingCredentials(JsonNode definition) {
        List<MissingCredential> missing = new ArrayList<>();
        JsonNode nodes = definition == null ? null : definition.path("nodes");
        if (nodes == null || !nodes.isArray()) {
            return missing;
        }
        for (JsonNode node : nodes) {
            String id = textOrNull(node.path("id"));
            String type = textOrNull(node.path("type"));
            JsonNode config = node.path("data").path("config");
            if ("ACTION_SEND_EMAIL".equals(type) && isBlankOrInvalidUuid(config.path("integrationId"))) {
                missing.add(new MissingCredential(id, "INTEGRATION",
                        "Email node needs an integration; select or create one in Integrations."));
            }
            if (type != null && CONNECTOR_TYPES.contains(type) && isBlankOrInvalidUuid(config.path("connectedAccountId"))) {
                missing.add(new MissingCredential(id, "CONNECTED_ACCOUNT",
                        "Connector node needs a connected account; connect one in Integrations."));
            }
            if ("ACTION_SUB_WORKFLOW".equals(type) && isBlankOrInvalidUuid(config.path("workflowId"))) {
                missing.add(new MissingCredential(id, "SUB_WORKFLOW",
                        "Sub-workflow node needs one of your workflows; select it in the editor."));
            }
            if ("ACTION_HTTP_REQUEST".equals(type) || "ACTION_OUTBOUND_WEBHOOK".equals(type)) {
                JsonNode integrationId = config.path("integrationId");
                if (!integrationId.isMissingNode() && !integrationId.isNull()
                        && isBlankOrInvalidUuid(integrationId)) {
                    missing.add(new MissingCredential(id, "INTEGRATION",
                            "Optional integration reference was cleared because it is not one of yours."));
                }
            }
        }
        return missing;
    }

    private static boolean isBlankOrInvalidUuid(JsonNode value) {
        return value == null || value.isNull() || value.isMissingNode()
                || !value.isTextual() || parseUuid(value.asText().trim()) == null;
    }

    static UUID parseUuid(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private String uniqueId(String requested, String type, Set<String> usedIds, List<String> notes) {
        String base = requested != null && requested.matches("[a-zA-Z0-9_-]{1,64}")
                ? requested
                : slug(type);
        String candidate = base;
        int suffix = 2;
        while (!usedIds.add(candidate)) {
            candidate = base + "_" + suffix++;
            notes.add("Renamed duplicate node id '" + base + "' to '" + candidate + "'.");
        }
        return candidate;
    }

    private static String slug(String type) {
        return type.toLowerCase().replace("trigger_", "").replace("action_", "").replace("control_", "");
    }

    private static String sanitizedHandle(String sourceType, String handle) {
        if (NodeSpecRegistry.CONDITION_TYPES.contains(sourceType)) {
            return "true".equals(handle) || "false".equals(handle) ? handle : "true";
        }
        if ("CONTROL_LOOP".equals(sourceType)) {
            return "done".equals(handle) ? "done" : "body";
        }
        return null;
    }

    static ObjectNode sanitizedSettings(JsonNode raw, SensitiveJsonMasker masker, ObjectMapper mapper) {
        ObjectNode settings = mapper.createObjectNode();
        long timeout = 300;
        if (raw != null && raw.isObject() && raw.path("timeoutSeconds").isIntegralNumber()) {
            timeout = Math.max(1, Math.min(900, raw.path("timeoutSeconds").asLong()));
        }
        settings.put("timeoutSeconds", timeout);
        JsonNode retry = raw != null && raw.isObject() ? raw.path("retryPolicy") : null;
        settings.set("retryPolicy", retry != null && retry.isObject() && !retry.isEmpty()
                ? sanitizeRetryPolicy(retry) : defaultRetryPolicy(mapper));
        if (raw != null && raw.isObject() && raw.path("variables").isObject()) {
            ObjectNode variables = mapper.createObjectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = raw.path("variables").fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (field.getKey().matches("[A-Za-z0-9_-]{1,64}")) {
                    variables.set(field.getKey(), field.getValue());
                }
            }
            if (!variables.isEmpty()) {
                settings.set("variables", masker.maskNode(variables));
            }
        }
        return settings;
    }

    static ObjectNode defaultRetryPolicy(ObjectMapper mapper) {
        ObjectNode retry = mapper.createObjectNode();
        retry.put("maxRetries", 3);
        retry.put("initialDelayMs", 5000);
        retry.put("multiplier", 2.0);
        retry.put("maxDelayMs", 60000);
        retry.put("jitter", 0.1);
        return retry;
    }

    static ObjectNode sanitizeRetryPolicy(JsonNode raw) {
        // Keep only well-typed fields; the workflow validator range-checks values.
        ObjectNode out = raw.deepCopy();
        List<String> fieldNames = new ArrayList<>();
        out.fieldNames().forEachRemaining(fieldNames::add);
        Iterator<String> names = fieldNames.iterator();
        Set<String> allowed = Set.of("maxRetries", "initialDelayMs", "multiplier", "maxDelayMs", "jitter");
        while (names.hasNext()) {
            String name = names.next();
            JsonNode value = out.get(name);
            boolean integral = name.equals("maxRetries") || name.equals("initialDelayMs") || name.equals("maxDelayMs");
            if (!allowed.contains(name) || (integral && !value.isIntegralNumber())
                    || (!integral && !value.isNumber())) {
                out.remove(name);
            }
        }
        return out;
    }

    /** Assigns positions by longest-path depth from the trigger(s), then order. */
    private void layout(ArrayNode nodes, ArrayNode edges) {
        Map<String, JsonNode> byId = new LinkedHashMap<>();
        for (JsonNode node : nodes) {
            byId.put(node.path("id").asText(), node);
        }
        Map<String, List<String>> outgoing = new HashMap<>();
        Map<String, Integer> indegree = new HashMap<>();
        byId.keySet().forEach(id -> { outgoing.put(id, new ArrayList<>()); indegree.put(id, 0); });
        for (JsonNode edge : edges) {
            String source = edge.path("source").asText();
            String target = edge.path("target").asText();
            if (outgoing.containsKey(source) && indegree.containsKey(target)) {
                outgoing.get(source).add(target);
                indegree.merge(target, 1, Integer::sum);
            }
        }
        Map<String, Integer> depth = new HashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        byId.keySet().forEach(id -> depth.put(id, 0));
        indegree.forEach((id, deg) -> { if (deg == 0) { queue.add(id); } });
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (String target : outgoing.getOrDefault(current, List.of())) {
                depth.merge(target, depth.get(current) + 1, Math::max);
                if (indegree.merge(target, -1, Integer::sum) == 0) {
                    queue.add(target);
                }
            }
        }
        Map<Integer, Integer> laneByDepth = new HashMap<>();
        for (JsonNode node : nodes) {
            ObjectNode mutable = (ObjectNode) node;
            JsonNode existing = node.get("position");
            if (existing != null && existing.isObject() && existing.path("x").isNumber()
                    && existing.path("y").isNumber()) {
                continue;
            }
            int d = depth.getOrDefault(node.path("id").asText(), 0);
            int lane = laneByDepth.merge(d, 1, Integer::sum) - 1;
            ObjectNode position = objectMapper.createObjectNode();
            position.put("x", 80 + d * 280);
            position.put("y", 80 + lane * 180);
            mutable.set("position", position);
        }
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() && !node.asText().isBlank() ? node.asText().trim() : null;
    }

    private static String truncate(String value, int max) {
        return value == null ? null : (value.length() <= max ? value : value.substring(0, max));
    }
}
