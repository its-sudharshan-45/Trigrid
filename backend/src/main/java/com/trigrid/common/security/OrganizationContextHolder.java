package com.trigrid.common.security;

import java.util.UUID;

/**
 * Phase 10: per-request active organization id, copied from the
 * {@code X-Organization-Id} header by {@code OrganizationContextFilter}.
 * The id is not a secret; membership is always re-verified in the backend.
 */
public final class OrganizationContextHolder {

    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

    private OrganizationContextHolder() {}

    public static UUID get() {
        return CURRENT.get();
    }

    public static void set(UUID organizationId) {
        if (organizationId == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(organizationId);
        }
    }

    public static void clear() {
        CURRENT.remove();
    }
}
