package com.trigrid.audit;

import com.trigrid.audit.dto.AuditDtos;
import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Phase 11 organization audit/activity endpoints. Read-only by design:
 * audit records are append-only and no endpoint modifies or deletes them.
 * Authorization (membership + VIEW_AUDIT_LOG) is enforced in
 * {@link AuditService} via the Phase 10 organization port.
 */
@RestController
@RequestMapping("/api/organizations/{organizationId}")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
@Tag(name = "Audit", description = "Organization audit log and activity feed (OWNER/ADMIN only)")
public class AuditController {

    private final AuditService service;

    public AuditController(AuditService service) {
        this.service = service;
    }

    @Operation(summary = "List organization audit events (activity feed; OWNER/ADMIN)")
    @GetMapping({"/audit-logs", "/activity"})
    public ApiResponse<java.util.List<AuditDtos.AuditEventResponse>> list(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) AuditActionType actionType,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(required = false) AuditResourceType resourceType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String sort) {
        AuditDtos.AuditEventPage result = service.list(
                currentUser.id(), organizationId, actionType, actorId, resourceType, from, to, page, size, sort);
        return ApiResponse.ok(result.items(), new ApiResponse.PaginationMeta(
                result.page(), result.size(), result.totalElements(), result.totalPages()));
    }

    @Operation(summary = "Get one audit event in this organization (OWNER/ADMIN)")
    @GetMapping("/audit-logs/{eventId}")
    public ApiResponse<AuditDtos.AuditEventResponse> get(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID organizationId,
            @PathVariable UUID eventId) {
        return ApiResponse.ok(service.get(currentUser.id(), organizationId, eventId));
    }
}
