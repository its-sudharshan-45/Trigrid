package com.trigrid.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.ai.dto.AiDtos.AiValidationError;
import com.trigrid.ai.dto.AiDtos.ApproveWorkflowRequest;
import com.trigrid.ai.dto.AiDtos.GenerateWorkflowRequest;
import com.trigrid.ai.dto.AiDtos.GenerateWorkflowResponse;
import com.trigrid.ai.dto.AiDtos.MissingCredential;
import com.trigrid.ai.dto.AiDtos.NodeSuggestion;
import com.trigrid.ai.dto.AiDtos.RejectedEdge;
import com.trigrid.ai.dto.AiDtos.SuggestConnectionsRequest;
import com.trigrid.ai.dto.AiDtos.SuggestedEdge;
import com.trigrid.ai.dto.AiDtos.SuggestConnectionsResponse;
import com.trigrid.ai.dto.AiDtos.ValidateWorkflowRequest;
import com.trigrid.ai.dto.AiDtos.ValidationReport;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.OrganizationContextHolder;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.common.validation.NodeSpecRegistry;
import com.trigrid.config.TrigridProperties;
import com.trigrid.workflow.WorkflowService;
import com.trigrid.workflow.WorkflowValidator;
import com.trigrid.workflow.dto.CreateWorkflowRequest;
import com.trigrid.workflow.dto.WorkflowCreatedResponse;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Phase 9: AI workflow generation/validation/connection suggestions.
 *
 * <p>AI output is never trusted: every draft passes {@link AiDraftSanitizer}
 * and then the deterministic {@link WorkflowValidator} (full validation),
 * whose errors are the authoritative result returned to the caller. The
 * service never creates, activates, or executes workflows; saving a draft
 * requires the separate explicit {@link #approve} call, which delegates to
 * the existing {@link WorkflowService#create} (inactive draft).</p>
 */
@Slf4j
@Service
public class AiWorkflowService {

    private final AiProvider aiProvider;
    private final AiCatalogService catalogService;
    private final AiPromptFactory promptFactory;
    private final AiResponseParser responseParser;
    private final AiDraftSanitizer sanitizer;
    private final WorkflowValidator workflowValidator;
    private final WorkflowService workflowService;
    private final AiRateLimiter rateLimiter;
    private final boolean configured;
    private final String model;

    /** Phase 10: optional in unit tests (null = legacy owner-only behavior). */
    private OrganizationAccessPort organizationAccessPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    /** AI must never bypass organization permissions (Phase 9 restrictions preserved). */
    private void requireOrganizationAiPermission(UUID actorId) {
        if (organizationAccessPort != null) {
            organizationAccessPort.resolveOrganizationWithPermission(
                    actorId, OrganizationContextHolder.get(), OrganizationPermission.USE_AI);
        }
    }

    public AiWorkflowService(AiProvider aiProvider, AiCatalogService catalogService,
                             AiPromptFactory promptFactory, AiResponseParser responseParser,
                             AiDraftSanitizer sanitizer, WorkflowValidator workflowValidator,
                             WorkflowService workflowService, AiRateLimiter rateLimiter,
                             TrigridProperties properties) {
        this.aiProvider = aiProvider;
        this.catalogService = catalogService;
        this.promptFactory = promptFactory;
        this.responseParser = responseParser;
        this.sanitizer = sanitizer;
        this.workflowValidator = workflowValidator;
        this.workflowService = workflowService;
        this.rateLimiter = rateLimiter;
        TrigridProperties.AiProperties ai = properties == null ? null : properties.ai();
        this.configured = ai != null && ai.configured();
        this.model = ai == null ? null : ai.model();
    }

    public boolean isConfigured() {
        return configured;
    }

    public String model() {
        return model;
    }

    public GenerateWorkflowResponse generate(UUID ownerId, GenerateWorkflowRequest request) {
        requireOrganizationAiPermission(ownerId);
        requireConfigured();
        acquire(ownerId);
        AiCatalogService.Catalog catalog = catalogService.catalogFor(ownerId);
        JsonNode parsed;
        try {
            AiProvider.Result result = aiProvider.complete(
                    promptFactory.generationMessages(request.prompt(), catalog.promptJson(), request.existingDefinition()));
            parsed = responseParser.parseObject(result.content());
        } catch (AiProviderException ex) {
            throw providerFailure(ex, true);
        }
        JsonNode rawDefinition = parsed.path("definition");
        if (rawDefinition == null || !rawDefinition.isObject()) {
            throw new TrigridException(ErrorCode.AI_DRAFT_INVALID,
                    "AI response did not contain a workflow definition.");
        }
        AiDraftSanitizer.Result sanitized;
        try {
            sanitized = sanitizer.sanitize(rawDefinition, catalog.resources());
        } catch (IllegalArgumentException ex) {
            throw new TrigridException(ErrorCode.AI_DRAFT_INVALID,
                    "AI-generated workflow definition is invalid.", ex);
        }

        List<String> unsupported = new ArrayList<>(AiResponseParser.stringList(parsed, "unsupportedRequirements"));
        unsupported.addAll(sanitized.droppedNotes());

        Set<MissingCredential> missing = new LinkedHashSet<>(sanitized.missingCredentials());
        missing.addAll(sanitizer.findMissingCredentials(sanitized.definition()));
        for (MissingCredential candidate : parseMissingCredentials(parsed.path("missingCredentials"))) {
            if (nodeExists(sanitized.definition(), candidate.nodeId())) {
                missing.add(candidate);
            }
        }

        ValidationReport validation = deterministicReport(ownerId, sanitized.definition(), false);
        return new GenerateWorkflowResponse(
                truncate(AiResponseParser.textOrNull(parsed, "name"), 150, "AI-generated workflow"),
                truncate(AiResponseParser.textOrNull(parsed, "description"), 1000, null),
                sanitized.definition(),
                validation,
                List.copyOf(missing),
                List.copyOf(unsupported),
                AiResponseParser.stringList(parsed, "assumptions"),
                parseNodeSuggestions(parsed.path("nodeSuggestions"), sanitized.definition()));
    }

    /**
     * Deterministic full validation is authoritative; AI suggestions are
     * best-effort enrichment. When AI is unconfigured or fails, the
     * deterministic report is still returned.
     */
    public ValidationReport validate(UUID ownerId, ValidateWorkflowRequest request) {
        requireOrganizationAiPermission(ownerId);
        JsonNode definition = request.definition();
        if (definition == null || !definition.isObject()) {
            return new ValidationReport(false,
                    List.of(new AiValidationError(null, "INVALID_CONFIG",
                            "Workflow definition must be a JSON object.", "Provide a workflow definition object.")),
                    List.of(), configured);
        }
        acquire(ownerId);
        ValidationReport base = deterministicReport(ownerId, definition, configured);
        List<NodeSuggestion> suggestions = List.of();
        if (configured) {
            try {
                AiCatalogService.Catalog catalog = catalogService.catalogFor(ownerId);
                String errorsText = base.errors().stream()
                        .map(e -> (e.nodeId() == null ? "" : e.nodeId() + " ") + e.code() + ": " + e.message())
                        .reduce("", (a, b) -> a + b + "\n");
                AiProvider.Result result = aiProvider.complete(promptFactory.validationMessages(
                        promptFactory.maskDefinition(definition), catalog.promptJson(), errorsText));
                JsonNode parsed = responseParser.parseObject(result.content());
                suggestions = parseNodeSuggestions(parsed.path("nodeSuggestions"), definition);
            } catch (RuntimeException ex) {
                log.warn("AI validation suggestions unavailable errorType={}", ex.getClass().getSimpleName());
            }
        }
        return new ValidationReport(base.valid(), base.errors(), suggestions, configured);
    }

    public SuggestConnectionsResponse suggestConnections(UUID ownerId, SuggestConnectionsRequest request) {
        requireOrganizationAiPermission(ownerId);
        requireConfigured();
        acquire(ownerId);
        JsonNode definition = request.definition();
        if (definition == null || !definition.isObject()) {
            throw new TrigridException(ErrorCode.VALIDATION_FAILED, "Workflow definition must be a JSON object.");
        }
        AiCatalogService.Catalog catalog = catalogService.catalogFor(ownerId);
        JsonNode parsed;
        try {
            AiProvider.Result result = aiProvider.complete(promptFactory.connectionMessages(
                    promptFactory.maskDefinition(definition), catalog.promptJson()));
            parsed = responseParser.parseObject(result.content());
        } catch (AiProviderException ex) {
            throw providerFailure(ex, false);
        }
        return filterSuggestions(definition, parsed);
    }

    /** Human-approval gate: stores an inactive draft through the existing workflow service. */
    public WorkflowCreatedResponse approve(UUID ownerId, ApproveWorkflowRequest request) {
        requireOrganizationAiPermission(ownerId);
        return workflowService.create(ownerId,
                new CreateWorkflowRequest(request.name(), request.description(), request.definition()));
    }

    // --- deterministic connection filtering (mirrors backend + frontend rules) ---

    SuggestConnectionsResponse filterSuggestions(JsonNode definition, JsonNode parsed) {
        Map<String, String> typeById = new java.util.LinkedHashMap<>();
        JsonNode nodes = definition.path("nodes");
        if (nodes.isArray()) {
            for (JsonNode node : nodes) {
                String id = text(node.path("id"));
                if (id != null) {
                    typeById.put(id, text(node.path("type")));
                }
            }
        }
        Map<String, List<String>> outgoing = new HashMap<>();
        Map<String, Integer> incomingCount = new HashMap<>();
        Set<String> usedHandles = new HashSet<>();
        typeById.keySet().forEach(id -> { outgoing.put(id, new ArrayList<>()); incomingCount.put(id, 0); });
        JsonNode edges = definition.path("edges");
        if (edges.isArray()) {
            for (JsonNode edge : edges) {
                String source = text(edge.path("source"));
                String target = text(edge.path("target"));
                if (source != null && target != null && typeById.containsKey(source) && typeById.containsKey(target)) {
                    outgoing.get(source).add(target);
                    incomingCount.merge(target, 1, Integer::sum);
                    String handle = text(edge.path("sourceHandle"));
                    if (handle != null) {
                        usedHandles.add(source + ":" + handle);
                    }
                }
            }
        }

        List<SuggestedEdge> accepted = new ArrayList<>();
        List<RejectedEdge> rejected = new ArrayList<>();
        JsonNode suggestions = parsed.path("suggestions");
        if (suggestions.isArray()) {
            for (JsonNode suggestion : suggestions) {
                String source = text(suggestion.path("source"));
                String target = text(suggestion.path("target"));
                String handle = text(suggestion.path("sourceHandle"));
                String reason = AiResponseParser.textOrNull(suggestion, "reason");
                String rejection = rejectionReason(source, target, handle, typeById, incomingCount, usedHandles, outgoing);
                if (rejection != null) {
                    rejected.add(new RejectedEdge(source, target, handle, rejection));
                    continue;
                }
                accepted.add(new SuggestedEdge(source, target, handle,
                        reason == null ? "Connects these nodes in execution order." : reason));
                outgoing.get(source).add(target);
                incomingCount.merge(target, 1, Integer::sum);
                if (handle != null) {
                    usedHandles.add(source + ":" + handle);
                }
            }
        }
        List<String> notes = new ArrayList<>(AiResponseParser.stringList(parsed, "notes"));
        if (typeById.values().stream().noneMatch(NodeSpecRegistry.TRIGGER_TYPES::contains)) {
            notes.add("The definition has no trigger node; add exactly one trigger before connecting nodes.");
        }
        return new SuggestConnectionsResponse(List.copyOf(accepted), List.copyOf(rejected), List.copyOf(notes));
    }

    private String rejectionReason(String source, String target, String handle, Map<String, String> typeById,
                                   Map<String, Integer> incomingCount, Set<String> usedHandles,
                                   Map<String, List<String>> outgoing) {
        if (source == null || target == null || !typeById.containsKey(source) || !typeById.containsKey(target)) {
            return "Source or target node does not exist in this workflow.";
        }
        if (source.equals(target)) {
            return "Self-loops are not allowed.";
        }
        String sourceType = typeById.get(source);
        String targetType = typeById.get(target);
        if (targetType != null && NodeSpecRegistry.TRIGGER_TYPES.contains(targetType)) {
            return "Nothing may connect into a trigger node.";
        }
        if (NodeSpecRegistry.CONDITION_TYPES.contains(sourceType)) {
            if (!"true".equals(handle) && !"false".equals(handle)) {
                return "Edges from a CONDITION node must use sourceHandle 'true' or 'false'.";
            }
            if (usedHandles.contains(source + ":" + handle)) {
                return "That condition branch already has an outgoing edge.";
            }
        } else if ("CONTROL_LOOP".equals(sourceType)) {
            if (!"body".equals(handle) && !"done".equals(handle)) {
                return "Edges from a CONTROL_LOOP node must use sourceHandle 'body' or 'done'.";
            }
            if (usedHandles.contains(source + ":" + handle)) {
                return "That loop handle already has an outgoing edge.";
            }
        } else if (handle != null) {
            return "Only CONDITION and CONTROL_LOOP edges may specify a sourceHandle.";
        }
        if (!"CONTROL_JOIN".equals(targetType) && incomingCount.getOrDefault(target, 0) > 0) {
            return "Target already has an incoming edge (only CONTROL_JOIN may merge branches).";
        }
        if (reaches(outgoing, target, source)) {
            return "This connection would create a cycle.";
        }
        return null;
    }

    private boolean reaches(Map<String, List<String>> outgoing, String from, String goal) {
        Deque<String> stack = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        stack.push(from);
        while (!stack.isEmpty()) {
            String current = stack.pop();
            if (current.equals(goal)) {
                return true;
            }
            if (seen.add(current)) {
                stack.addAll(outgoing.getOrDefault(current, List.of()));
            }
        }
        return false;
    }

    // --- helpers ---

    private void requireConfigured() {
        if (!configured) {
            throw new TrigridException(ErrorCode.AI_NOT_CONFIGURED);
        }
    }

    private void acquire(UUID ownerId) {
        if (!rateLimiter.tryAcquire(ownerId)) {
            throw new TrigridException(ErrorCode.RATE_LIMITED);
        }
    }

    private TrigridException providerFailure(AiProviderException ex, boolean forGeneration) {
        if (forGeneration && ex.statusCode() == 0 && !ex.retryable()) {
            return new TrigridException(ErrorCode.AI_DRAFT_INVALID,
                    "AI provider returned an invalid workflow draft.");
        }
        return new TrigridException(ErrorCode.AI_PROVIDER_ERROR,
                ErrorCode.AI_PROVIDER_ERROR.defaultMessage(), ex);
    }

    private ValidationReport deterministicReport(UUID ownerId, JsonNode definition, boolean aiConfiguredFlag) {
        WorkflowValidator.ValidationResult result = workflowValidator.validate(definition, ownerId, true);
        List<AiValidationError> errors = result.errors().stream()
                .map(error -> new AiValidationError(error.nodeId(), error.code(), error.message(),
                        suggestionFor(error.code())))
                .toList();
        return new ValidationReport(result.valid(), errors, List.of(), aiConfiguredFlag);
    }

    static String suggestionFor(String code) {
        return switch (code == null ? "" : code) {
            case "MISSING_FIELD" -> "Fill in the required field on this node (see the node's configuration panel).";
            case "UNKNOWN_NODE_TYPE" -> "Replace this node with a supported Trigrid node type.";
            case "NO_TRIGGER" -> "Add exactly one trigger node at the start of the workflow.";
            case "MULTIPLE_TRIGGERS" -> "Keep exactly one trigger node and remove the others.";
            case "UNREACHABLE_NODE" -> "Connect this node to the trigger through the preceding steps.";
            case "CYCLE_DETECTED" -> "Remove the connection that loops back to an earlier node.";
            case "INVALID_EDGE" -> "Check this connection: endpoints must exist, condition/loop edges need a valid sourceHandle, and loops/parallel nodes need their required branches.";
            case "MULTIPLE_INCOMING_EDGES" -> "Only CONTROL_JOIN may merge branches; reroute extra inputs through a join node.";
            case "INVALID_EXPRESSION" -> "Reference outputs of earlier nodes only, using {{nodeId.output.path}} syntax.";
            case "INTEGRATION_NOT_OWNED" -> "Select an integration you own, or create one in Integrations.";
            case "CONNECTOR_NOT_OWNED" -> "Select a connected account you own, or connect one in Integrations.";
            case "SUB_WORKFLOW_NOT_OWNED" -> "Select one of your own workflows as the sub-workflow.";
            default -> "Review this node's configuration against the supported fields for its type.";
        };
    }

    private List<MissingCredential> parseMissingCredentials(JsonNode array) {
        List<MissingCredential> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                String nodeId = AiResponseParser.textOrNull(item, "nodeId");
                String kind = AiResponseParser.textOrNull(item, "kind");
                String message = AiResponseParser.textOrNull(item, "message");
                if (nodeId != null && kind != null && message != null) {
                    out.add(new MissingCredential(nodeId, kind, message));
                }
            }
        }
        return out;
    }

    private List<NodeSuggestion> parseNodeSuggestions(JsonNode array, JsonNode definition) {
        List<NodeSuggestion> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                String nodeId = AiResponseParser.textOrNull(item, "nodeId");
                String message = AiResponseParser.textOrNull(item, "message");
                if (nodeId != null && message != null && nodeExists(definition, nodeId)) {
                    out.add(new NodeSuggestion(nodeId, truncate(message, 500, message)));
                }
            }
        }
        return List.copyOf(out);
    }

    private boolean nodeExists(JsonNode definition, String nodeId) {
        JsonNode nodes = definition == null ? null : definition.path("nodes");
        if (nodes == null || !nodes.isArray() || nodeId == null) {
            return false;
        }
        for (JsonNode node : nodes) {
            if (nodeId.equals(text(node.path("id")))) {
                return true;
            }
        }
        return false;
    }

    private static String text(JsonNode node) {
        return node != null && node.isTextual() && !node.asText().isBlank() ? node.asText().trim() : null;
    }

    private static String truncate(String value, int max, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }
}
