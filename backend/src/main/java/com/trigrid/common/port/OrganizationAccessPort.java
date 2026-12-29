package com.trigrid.common.port;

import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.common.security.OrganizationRole;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Phase 10 centralized authorization port, implemented by the organization module.
 * Other modules call this instead of depending on organization persistence,
 * which keeps the ArchUnit slice graph acyclic.
 *
 * <p>Semantics: a {@code null}/empty organization id means a legacy personal
 * resource owned by {@code resourceOwnerId}; access then requires ownership.
 * A non-null organization id requires membership; non-members must be hidden
 * behind 404 by callers ({@link #isMember} checks), while insufficient role
 * for a member yields 403 via {@link #requirePermission}.</p>
 */
public interface OrganizationAccessPort {

    /** Role of the user in the organization, if a member. */
    Optional<OrganizationRole> roleOf(UUID userId, UUID organizationId);

    boolean isMember(UUID userId, UUID organizationId);

    /** All organization ids the user belongs to (empty if none / legacy-only account). */
    Set<UUID> organizationIdsOf(UUID userId);

    /** Default organization: the one the user owns if any, else first membership, else empty. */
    Optional<UUID> defaultOrganizationIdOf(UUID userId);

    /**
     * Resolves the effective organization for an operation: the requested id
     * (validated as a membership; non-member -> ORGANIZATION_NOT_FOUND),
     * otherwise the user's default organization, otherwise empty (legacy).
     */
    Optional<UUID> resolveOrganization(UUID userId, UUID requestedOrganizationId);

    /** Resolves like {@link #resolveOrganization} and additionally requires a permission. */
    Optional<UUID> resolveOrganizationWithPermission(
            UUID userId, UUID requestedOrganizationId, OrganizationPermission permission);

    /**
     * Requires {@code permission} on an organization-scoped resource.
     * Legacy (org == null): requires {@code resourceOwnerId == userId}, else throws
     * ACCESS_DENIED (callers that hide existence check ownership first).
     * Org resource: non-member -> ORGANIZATION_NOT_FOUND is NOT thrown here;
     * callers use {@link #isMember} for hiding, this throws ACCESS_DENIED when
     * the role lacks the permission.
     */
    void requirePermission(UUID userId, UUID organizationId, UUID resourceOwnerId,
                           OrganizationPermission permission);

    /** True when the user may read a resource (owner for legacy, any member role for org). */
    boolean canRead(UUID userId, UUID organizationId, UUID resourceOwnerId);

    /** Creates a personal organization for users with no memberships yet; returns its id if created/exists. */
    Optional<UUID> ensurePersonalOrganization(UUID userId);
}
