package com.trigrid.workflow;

import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import com.trigrid.workflow.dto.ActivateWorkflowRequest;
import com.trigrid.workflow.dto.CreateWorkflowRequest;
import com.trigrid.workflow.dto.RestoreWorkflowVersionRequest;
import com.trigrid.workflow.dto.RotateWebhookSecretResponse;
import com.trigrid.workflow.dto.RotateWebhookTokenResponse;
import com.trigrid.workflow.dto.UpdateWorkflowRequest;
import com.trigrid.workflow.dto.WorkflowCreatedResponse;
import com.trigrid.workflow.dto.WorkflowResponse;
import com.trigrid.workflow.dto.WorkflowStatusResponse;
import com.trigrid.workflow.dto.WorkflowSummaryResponse;
import com.trigrid.workflow.dto.WorkflowVersionResponse;
import com.trigrid.workflow.dto.WorkflowVersionSummaryResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/workflows")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class WorkflowController {

    private final WorkflowService workflowService;

    public WorkflowController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkflowCreatedResponse> create(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody CreateWorkflowRequest request) {
        return ApiResponse.ok(workflowService.create(currentUser.id(), request));
    }

    @GetMapping
    public ApiResponse<List<WorkflowSummaryResponse>> list(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) WorkflowStatus status,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String sort) {
        WorkflowPage result = workflowService.list(currentUser.id(), page, size, status, q, sort);
        return ApiResponse.ok(
                result.items(),
                new ApiResponse.PaginationMeta(
                        result.page(), result.size(), result.totalElements(), result.totalPages()));
    }

    @GetMapping("/{id}")
    public ApiResponse<WorkflowResponse> get(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(workflowService.get(currentUser.id(), id));
    }

    @PutMapping("/{id}")
    public ApiResponse<WorkflowSummaryResponse> update(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @Valid @RequestBody UpdateWorkflowRequest request) {
        return ApiResponse.ok(workflowService.update(currentUser.id(), id, request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        workflowService.delete(currentUser.id(), id);
    }

    @GetMapping("/{id}/versions")
    public ApiResponse<List<WorkflowVersionSummaryResponse>> listVersions(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(workflowService.listVersions(currentUser.id(), id));
    }

    @GetMapping("/{id}/versions/{n}")
    public ApiResponse<WorkflowVersionResponse> getVersion(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @PathVariable int n) {
        return ApiResponse.ok(workflowService.getVersion(currentUser.id(), id, n));
    }

    @PostMapping("/{id}/versions/{n}/restore")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkflowVersionResponse> restoreVersion(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @PathVariable int n,
            @Valid @RequestBody(required = false) RestoreWorkflowVersionRequest request) {
        return ApiResponse.ok(workflowService.restoreVersion(currentUser.id(), id, n, request));
    }

    @PostMapping("/{id}/activate")
    public ApiResponse<WorkflowStatusResponse> activate(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) ActivateWorkflowRequest request) {
        return ApiResponse.ok(workflowService.activate(currentUser.id(), id, request));
    }

    @PostMapping("/{id}/webhook-token/rotate")
    public ApiResponse<RotateWebhookTokenResponse> rotateWebhookToken(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(workflowService.rotateWebhookToken(currentUser.id(), id));
    }

    @PostMapping("/{id}/webhook-secret/rotate")
    public ApiResponse<RotateWebhookSecretResponse> rotateWebhookSecret(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(workflowService.rotateWebhookSecret(currentUser.id(), id));
    }

    @PostMapping("/{id}/deactivate")
    public ApiResponse<WorkflowStatusResponse> deactivate(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(workflowService.deactivate(currentUser.id(), id));
    }
}
