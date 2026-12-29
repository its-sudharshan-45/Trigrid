package com.trigrid.ai.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Phase 9 AI request/response DTOs. Kept in one file to mirror the small surface. */
public final class AiDtos {

    private AiDtos() {}

    public record GenerateWorkflowRequest(
            @NotBlank(message = "must not be blank")
            @Size(max = 4000, message = "must be at most 4000 characters")
            String prompt,
            JsonNode existingDefinition) {}

    public record ValidateWorkflowRequest(@NotNull(message = "is required") JsonNode definition) {}

    public record SuggestConnectionsRequest(@NotNull(message = "is required") JsonNode definition) {}

    /** Explicit human approval: creates an inactive draft via the existing workflow service. */
    public record ApproveWorkflowRequest(
            @NotBlank(message = "must not be blank")
            @Size(max = 150, message = "must be at most 150 characters")
            String name,
            @Size(max = 1000, message = "must be at most 1000 characters")
            String description,
            @NotNull(message = "is required") JsonNode definition) {}

    public record AiValidationError(String nodeId, String code, String message, String suggestion) {}

    public record MissingCredential(String nodeId, String kind, String message) {}

    public record NodeSuggestion(String nodeId, String message) {}

    public record ValidationReport(
            boolean valid,
            List<AiValidationError> errors,
            List<NodeSuggestion> nodeSuggestions,
            boolean aiConfigured) {}

    public record GenerateWorkflowResponse(
            String name,
            String description,
            JsonNode definition,
            ValidationReport validation,
            List<MissingCredential> missingCredentials,
            List<String> unsupportedRequirements,
            List<String> assumptions,
            List<NodeSuggestion> nodeSuggestions) {}

    public record SuggestedEdge(String source, String target, String sourceHandle, String reason) {}

    public record RejectedEdge(String source, String target, String sourceHandle, String reason) {}

    public record SuggestConnectionsResponse(
            List<SuggestedEdge> suggestions,
            List<RejectedEdge> rejected,
            List<String> notes) {}

    public record DebugExecutionResponse(
            UUID executionId,
            String status,
            String failedNodeId,
            String summary,
            List<String> confirmedCauses,
            List<String> possibleCauses,
            List<String> suggestedActions,
            String retryAdvice) {}

    public record AiStatusResponse(boolean configured, String model) {}
}
