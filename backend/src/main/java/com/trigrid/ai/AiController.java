package com.trigrid.ai;

import com.trigrid.ai.dto.AiDtos.AiStatusResponse;
import com.trigrid.ai.dto.AiDtos.ApproveWorkflowRequest;
import com.trigrid.ai.dto.AiDtos.DebugExecutionResponse;
import com.trigrid.ai.dto.AiDtos.GenerateWorkflowRequest;
import com.trigrid.ai.dto.AiDtos.GenerateWorkflowResponse;
import com.trigrid.ai.dto.AiDtos.SuggestConnectionsRequest;
import com.trigrid.ai.dto.AiDtos.SuggestConnectionsResponse;
import com.trigrid.ai.dto.AiDtos.ValidateWorkflowRequest;
import com.trigrid.ai.dto.AiDtos.ValidationReport;
import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import com.trigrid.workflow.dto.WorkflowCreatedResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Phase 9 AI endpoints. All are authenticated (JWT) and owner-scoped inside
 * the services. Generation returns a draft only — nothing is created,
 * activated, or executed until the user explicitly approves via
 * {@code POST /workflows/approve}, which stores an inactive draft through
 * the existing workflow service.
 */
@RestController
@RequestMapping("/api/ai")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class AiController {

    private final AiWorkflowService workflowService;
    private final AiDebugService debugService;

    public AiController(AiWorkflowService workflowService, AiDebugService debugService) {
        this.workflowService = workflowService;
        this.debugService = debugService;
    }

    @GetMapping("/status")
    public ApiResponse<AiStatusResponse> status(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(new AiStatusResponse(
                workflowService.isConfigured(),
                workflowService.isConfigured() ? workflowService.model() : null));
    }

    @PostMapping("/workflows/generate")
    public ApiResponse<GenerateWorkflowResponse> generate(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody GenerateWorkflowRequest request) {
        return ApiResponse.ok(workflowService.generate(currentUser.id(), request));
    }

    @PostMapping("/workflows/validate")
    public ApiResponse<ValidationReport> validate(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody ValidateWorkflowRequest request) {
        return ApiResponse.ok(workflowService.validate(currentUser.id(), request));
    }

    @PostMapping("/workflows/suggest-connections")
    public ApiResponse<SuggestConnectionsResponse> suggestConnections(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody SuggestConnectionsRequest request) {
        return ApiResponse.ok(workflowService.suggestConnections(currentUser.id(), request));
    }

    @PostMapping("/workflows/approve")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkflowCreatedResponse> approve(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody ApproveWorkflowRequest request) {
        return ApiResponse.ok(workflowService.approve(currentUser.id(), request));
    }

    @PostMapping("/executions/{executionId}/explain")
    public ApiResponse<DebugExecutionResponse> explain(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID executionId) {
        return ApiResponse.ok(debugService.explain(currentUser.id(), executionId));
    }
}
