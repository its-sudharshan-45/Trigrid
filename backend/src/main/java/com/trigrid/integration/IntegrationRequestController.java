package com.trigrid.integration;

import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import com.trigrid.integration.dto.IntegrationRequestResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Phase 7: owner-scoped integration request history. */
@RestController
@RequestMapping("/api/integration-requests")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class IntegrationRequestController {

    private final IntegrationRequestRecorder recorder;

    public IntegrationRequestController(IntegrationRequestRecorder recorder) {
        this.recorder = recorder;
    }

    @GetMapping
    public ApiResponse<List<IntegrationRequestResponse>> list(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam(required = false) String direction,
            @RequestParam(required = false) UUID workflowId,
            @RequestParam(required = false) UUID executionId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Page<IntegrationRequest> result = recorder.list(
                currentUser.id(), direction, workflowId, executionId, PageRequest.of(safePage, safeSize));
        return ApiResponse.ok(
                result.getContent().stream().map(IntegrationRequestResponse::from).toList(),
                new ApiResponse.PaginationMeta(
                        result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages()));
    }
}
