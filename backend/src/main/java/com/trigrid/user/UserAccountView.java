package com.trigrid.user;

import java.util.UUID;

/**
 * Minimal account state checked by the JWT authentication filter on each request.
 */
public record UserAccountView(UUID id, String role, boolean enabled) {}
