package com.trigrid.integration;

import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import com.trigrid.integration.dto.CreateIntegrationRequest;
import com.trigrid.integration.dto.IntegrationProviderResponse;
import com.trigrid.integration.dto.IntegrationResponse;
import com.trigrid.integration.dto.IntegrationTestResponse;
import com.trigrid.integration.dto.UpdateIntegrationRequest;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/integrations")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class IntegrationController {

    private final IntegrationService integrationService;
    private final IntegrationProviderRegistry providerRegistry;

    public IntegrationController(
            IntegrationService integrationService, IntegrationProviderRegistry providerRegistry) {
        this.integrationService = integrationService;
        this.providerRegistry = providerRegistry;
    }

    @GetMapping
    public ApiResponse<List<IntegrationResponse>> list(
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(integrationService.list(currentUser.id()));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<IntegrationResponse> create(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestBody CreateIntegrationRequest request) {
        return ApiResponse.ok(integrationService.create(currentUser.id(), request));
    }

    @GetMapping("/{id}")
    public ApiResponse<IntegrationResponse> get(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(integrationService.get(currentUser.id(), id));
    }

    @PutMapping("/{id}")
    public ApiResponse<IntegrationResponse> update(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @RequestBody UpdateIntegrationRequest request) {
        return ApiResponse.ok(integrationService.update(currentUser.id(), id, request));
    }

    @GetMapping("/providers")
    public ApiResponse<List<IntegrationProviderResponse>> providers() {
        return ApiResponse.ok(
                providerRegistry.all().stream().map(IntegrationProviderResponse::from).toList());
    }

    @PostMapping("/{id}/test")
    public ApiResponse<IntegrationTestResponse> test(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(integrationService.test(currentUser.id(), id));
    }

    @PostMapping("/{id}/activate")
    public ApiResponse<IntegrationResponse> activate(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(integrationService.activate(currentUser.id(), id));
    }

    @PostMapping("/{id}/deactivate")
    public ApiResponse<IntegrationResponse> deactivate(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(integrationService.deactivate(currentUser.id(), id));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        integrationService.delete(currentUser.id(), id);
    }
}
