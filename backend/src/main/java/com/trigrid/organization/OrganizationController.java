package com.trigrid.organization;

import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import com.trigrid.organization.dto.OrganizationDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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

/**
 * Phase 10 organization/team endpoints. All are authenticated (JWT) and
 * authorization is enforced in {@link OrganizationService}. The active
 * organization for resource APIs is selected via the {@code X-Organization-Id}
 * header (see {@code POST /api/organizations/active}).
 */
@RestController
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
@Tag(name = "Organizations", description = "Organization, membership and invitation management")
public class OrganizationController {

    private final OrganizationService service;

    public OrganizationController(OrganizationService service) {
        this.service = service;
    }

    @Operation(summary = "Create an organization (creator becomes OWNER)")
    @PostMapping("/api/organizations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<OrganizationDtos.OrganizationResponse> create(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody OrganizationDtos.CreateOrganizationRequest request) {
        return ApiResponse.ok(service.create(currentUser.id(), request.name(), request.description()));
    }

    @Operation(summary = "List organizations accessible to the authenticated user")
    @GetMapping("/api/organizations")
    public ApiResponse<List<OrganizationDtos.OrganizationResponse>> list(
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(service.listMine(currentUser.id()));
    }

    @Operation(summary = "View organization details (member only)")
    @GetMapping("/api/organizations/{id}")
    public ApiResponse<OrganizationDtos.OrganizationResponse> get(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(service.get(currentUser.id(), id));
    }

    @Operation(summary = "Update organization name/description (OWNER/ADMIN)")
    @PutMapping("/api/organizations/{id}")
    public ApiResponse<OrganizationDtos.OrganizationResponse> update(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @Valid @RequestBody OrganizationDtos.UpdateOrganizationRequest request) {
        return ApiResponse.ok(service.update(currentUser.id(), id, request.name(), request.description()));
    }

    @Operation(summary = "Delete organization (OWNER only)")
    @DeleteMapping("/api/organizations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        service.delete(currentUser.id(), id);
    }

    @Operation(summary = "Validate and return an organization to mark active on the client")
    @PostMapping("/api/organizations/active")
    public ApiResponse<OrganizationDtos.OrganizationResponse> setActive(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody OrganizationDtos.SetActiveOrganizationRequest request) {
        return ApiResponse.ok(service.setActive(currentUser.id(), request.organizationId()));
    }

    @Operation(summary = "Leave an organization (owner cannot leave)")
    @PostMapping("/api/organizations/{id}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        service.leave(currentUser.id(), id);
    }

    @Operation(summary = "List organization members (member only)")
    @GetMapping("/api/organizations/{id}/members")
    public ApiResponse<List<OrganizationDtos.MemberResponse>> members(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(service.listMembers(currentUser.id(), id));
    }

    @Operation(summary = "Change a member role (OWNER/ADMIN; no escalation, owner immutable)")
    @PutMapping("/api/organizations/{id}/members/{userId}/role")
    public ApiResponse<OrganizationDtos.MemberResponse> updateRole(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @PathVariable UUID userId,
            @Valid @RequestBody OrganizationDtos.UpdateRoleRequest request) {
        return ApiResponse.ok(service.updateRole(currentUser.id(), id, userId, request.role()));
    }

    @Operation(summary = "Remove a member (OWNER/ADMIN)")
    @DeleteMapping("/api/organizations/{id}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @PathVariable UUID userId) {
        service.removeMember(currentUser.id(), id, userId);
    }

    @Operation(summary = "Invite a user by email (OWNER/ADMIN). Raw token/link returned once.")
    @PostMapping("/api/organizations/{id}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<OrganizationDtos.CreatedInvitationResponse> invite(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @Valid @RequestBody OrganizationDtos.InviteRequest request) {
        return ApiResponse.ok(service.invite(currentUser.id(), id, request.email(), request.role()));
    }

    @Operation(summary = "List invitations for an organization (OWNER/ADMIN)")
    @GetMapping("/api/organizations/{id}/invitations")
    public ApiResponse<List<OrganizationDtos.InvitationResponse>> invitations(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(service.listInvitations(currentUser.id(), id));
    }

    @Operation(summary = "Cancel a pending invitation (OWNER/ADMIN)")
    @DeleteMapping("/api/organizations/{id}/invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelInvitation(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @PathVariable UUID invitationId) {
        service.cancelInvitation(currentUser.id(), id, invitationId);
    }

    @Operation(summary = "Pending invitations for the authenticated user's email")
    @GetMapping("/api/organization-invitations/mine")
    public ApiResponse<List<OrganizationDtos.InvitationResponse>> myInvitations(
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(service.myInvitations(currentUser.id()));
    }

    @Operation(summary = "Preview an invitation by token (no membership created)")
    @GetMapping("/api/organization-invitations/preview")
    public ApiResponse<OrganizationDtos.InvitationPreviewResponse> preview(
            @RequestParam String token) {
        return ApiResponse.ok(service.preview(token));
    }

    @Operation(summary = "Accept an invitation by token (invited email must match the account)")
    @PostMapping("/api/organization-invitations/accept")
    public ApiResponse<OrganizationDtos.MemberResponse> accept(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody OrganizationDtos.TokenRequest request) {
        return ApiResponse.ok(service.acceptInvitation(currentUser.id(), request.token()));
    }

    @Operation(summary = "Reject an invitation by token")
    @PostMapping("/api/organization-invitations/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reject(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody OrganizationDtos.TokenRequest request) {
        service.rejectInvitation(currentUser.id(), request.token());
    }
}
