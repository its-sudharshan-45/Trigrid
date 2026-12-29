package com.trigrid.connector;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.common.security.OrganizationContextHolder;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.config.OpenApiConfig;
import com.trigrid.connector.dto.AuthorizeResponse;
import com.trigrid.connector.dto.ConnectedAccountResponse;
import com.trigrid.connector.dto.ConnectorDirectoryResponse;
import com.trigrid.oauth.OAuthFlowService;
import com.trigrid.oauth.OAuthProvider;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Phase 8: connector directory, authorize initiation, and connected accounts. */
@RestController
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class ConnectorController {

    private final ConnectorRegistry connectorRegistry;
    private final ConnectorAccountService accountService;
    private final OAuthFlowService flowService;

    public ConnectorController(ConnectorRegistry connectorRegistry, ConnectorAccountService accountService,
                               OAuthFlowService flowService) {
        this.connectorRegistry = connectorRegistry;
        this.accountService = accountService;
        this.flowService = flowService;
    }

    /** Phase 10: optional; null in unit tests = legacy behavior. */
    private OrganizationAccessPort organizationAccessPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    private void requireManageConnectedAccounts(UUID actorId) {
        if (organizationAccessPort != null) {
            organizationAccessPort.resolveOrganizationWithPermission(
                    actorId, OrganizationContextHolder.get(), OrganizationPermission.MANAGE_CONNECTED_ACCOUNTS);
        }
    }

    @GetMapping("/api/connectors")
    public ApiResponse<List<ConnectorDirectoryResponse>> directory(
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(connectorRegistry.all().stream()
                .map(c -> ConnectorDirectoryResponse.from(c, flowService.isConfigured(c.provider()),
                        accountService.countByProvider(currentUser.id(), c.provider())))
                .toList());
    }

    @PostMapping("/api/connectors/{provider}/authorize")
    public ApiResponse<AuthorizeResponse> authorize(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable String provider) {
        requireManageConnectedAccounts(currentUser.id());
        OAuthProvider parsed = parseProvider(provider);
        return ApiResponse.ok(AuthorizeResponse.from(flowService.authorize(currentUser.id(), parsed)));
    }

    @GetMapping("/api/connected-accounts")
    public ApiResponse<List<ConnectedAccountResponse>> accounts(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam(value = "provider", required = false) String provider) {
        if (provider == null || provider.isBlank()) {
            return ApiResponse.ok(accountService.list(currentUser.id()));
        }
        return ApiResponse.ok(accountService.list(currentUser.id(), parseProvider(provider)));
    }

    @GetMapping("/api/connected-accounts/{id}")
    public ApiResponse<ConnectedAccountResponse> account(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(accountService.get(currentUser.id(), id));
    }

    @PostMapping("/api/connected-accounts/{id}/test")
    public ApiResponse<ConnectedAccountResponse> test(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(accountService.test(currentUser.id(), id));
    }

    @PostMapping("/api/connected-accounts/{id}/reconnect")
    public ApiResponse<AuthorizeResponse> reconnect(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        requireManageConnectedAccounts(currentUser.id());
        ConnectedAccountResponse account = accountService.get(currentUser.id(), id);
        OAuthProvider provider = parseProvider(account.provider());
        return ApiResponse.ok(AuthorizeResponse.from(flowService.authorize(currentUser.id(), provider)));
    }

    @GetMapping("/api/connected-accounts/{id}/resources")
    public ApiResponse<Map<String, Object>> resources(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id,
            @RequestParam(value = "kind", required = false) String kind) {
        return ApiResponse.ok(accountService.listResources(currentUser.id(), id, kind));
    }

    @DeleteMapping("/api/connected-accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disconnect(@AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        accountService.disconnect(currentUser.id(), id);
    }

    private static OAuthProvider parseProvider(String raw) {
        return OAuthProvider.fromKey(raw)
                .orElseThrow(() -> new TrigridException(ErrorCode.OAUTH_PROVIDER_NOT_FOUND));
    }
}
