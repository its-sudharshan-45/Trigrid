package com.trigrid.common.security;

/** Phase 10: organization-scoped role. Distinct from the platform-level {@code UserRole}. */
public enum OrganizationRole {
    OWNER,
    ADMIN,
    EDITOR,
    VIEWER;

    public boolean hasPermission(OrganizationPermission permission) {
        return permission != null && permission.grantedTo(this);
    }

    public int rank() {
        return switch (this) {
            case OWNER -> 4;
            case ADMIN -> 3;
            case EDITOR -> 2;
            case VIEWER -> 1;
        };
    }
}
