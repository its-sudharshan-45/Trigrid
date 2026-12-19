package com.trigrid.common.security;

import java.util.UUID;

/**
 * Minimal authenticated principal stored in the Spring Security context.
 * Contains only the server-verified user ID and role; controllers obtain the user
 * from the database via the user service instead of trusting client-supplied IDs.
 */
public record AuthenticatedUser(UUID id, String role) {}
