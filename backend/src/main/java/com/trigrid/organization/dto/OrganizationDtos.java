package com.trigrid.organization.dto;

import com.trigrid.common.security.OrganizationRole;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** Phase 10 organization/team DTOs. */
public final class OrganizationDtos {

    private OrganizationDtos() {}

    @Schema(description = "Create organization request")
    public record CreateOrganizationRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 1000) String description) {}

    @Schema(description = "Update organization request")
    public record UpdateOrganizationRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 1000) String description) {}

    @Schema(description = "Organization summary. The caller's role is included when known.")
    public record OrganizationResponse(
            UUID id,
            String name,
            String description,
            UUID ownerId,
            OrganizationRole role,
            long memberCount,
            Instant createdAt,
            Instant updatedAt) {}

    public record MemberResponse(
            UUID id,
            UUID organizationId,
            UUID userId,
            String email,
            String fullName,
            OrganizationRole role,
            UUID invitedBy,
            Instant joinedAt) {}

    @Schema(description = "Invite a user by email. OWNER role cannot be granted by invitation.")
    public record InviteRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotNull OrganizationRole role) {}

    public record InvitationResponse(
            UUID id,
            UUID organizationId,
            String email,
            OrganizationRole role,
            String status,
            Instant expiresAt,
            UUID invitedBy,
            Instant respondedAt,
            Instant createdAt) {}

    @Schema(description = "Returned once at invitation creation. The raw token is never stored or logged.")
    public record CreatedInvitationResponse(
            UUID id,
            UUID organizationId,
            String email,
            OrganizationRole role,
            String status,
            Instant expiresAt,
            @Schema(description = "Invitation token (shown once; only its SHA-256 hash is persisted)") String token,
            @Schema(description = "Shareable invitation link") String invitationLink) {}

    public record UpdateRoleRequest(@NotNull OrganizationRole role) {}

    public record SetActiveOrganizationRequest(@NotNull UUID organizationId) {}

    public record TokenRequest(@NotBlank String token) {}

    @Schema(description = "Invitation preview shown before accepting (no membership created).")
    public record InvitationPreviewResponse(
            UUID organizationId,
            String organizationName,
            String email,
            OrganizationRole role,
            Instant expiresAt) {}
}
