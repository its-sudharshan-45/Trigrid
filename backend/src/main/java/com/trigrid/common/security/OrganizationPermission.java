package com.trigrid.common.security;

import java.util.EnumSet;
import java.util.Set;

/**
 * Phase 10 permission matrix (single source of truth, enforced in backend services).
 * OWNER: everything. ADMIN: members/invitations/integrations/resources, no ownership
 * transfer or org deletion. EDITOR: workflows + execution + AI, no member management.
 * VIEWER: read-only.
 */
public enum OrganizationPermission {
    VIEW_ORGANIZATION(EnumSet.allOf(OrganizationRole.class)),
    UPDATE_ORGANIZATION(EnumSet.of(OrganizationRole.OWNER, OrganizationRole.ADMIN)),
    DELETE_ORGANIZATION(EnumSet.of(OrganizationRole.OWNER)),
    MANAGE_MEMBERS(EnumSet.of(OrganizationRole.OWNER, OrganizationRole.ADMIN)),
    READ_WORKFLOWS(EnumSet.allOf(OrganizationRole.class)),
    MANAGE_WORKFLOWS(EnumSet.of(OrganizationRole.OWNER, OrganizationRole.ADMIN, OrganizationRole.EDITOR)),
    EXECUTE_WORKFLOWS(EnumSet.of(OrganizationRole.OWNER, OrganizationRole.ADMIN, OrganizationRole.EDITOR)),
    READ_EXECUTIONS(EnumSet.allOf(OrganizationRole.class)),
    DEBUG_EXECUTIONS(EnumSet.of(OrganizationRole.OWNER, OrganizationRole.ADMIN, OrganizationRole.EDITOR)),
    READ_INTEGRATIONS(EnumSet.allOf(OrganizationRole.class)),
    MANAGE_INTEGRATIONS(EnumSet.of(OrganizationRole.OWNER, OrganizationRole.ADMIN)),
    READ_CONNECTED_ACCOUNTS(EnumSet.allOf(OrganizationRole.class)),
    MANAGE_CONNECTED_ACCOUNTS(EnumSet.of(OrganizationRole.OWNER, OrganizationRole.ADMIN)),
    USE_AI(EnumSet.of(OrganizationRole.OWNER, OrganizationRole.ADMIN, OrganizationRole.EDITOR)),
    VIEW_AUDIT_LOG(EnumSet.of(OrganizationRole.OWNER, OrganizationRole.ADMIN));

    private final Set<OrganizationRole> roles;

    OrganizationPermission(Set<OrganizationRole> roles) {
        this.roles = roles;
    }

    public boolean grantedTo(OrganizationRole role) {
        return role != null && roles.contains(role);
    }
}
