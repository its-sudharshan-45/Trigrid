package com.trigrid.user;

import java.util.UUID;

/**
 * Authentication-facing view of an account. Only the auth module uses the password hash
 * to verify credentials; the hash is never serialized to API responses.
 */
public record UserAuthView(
        UUID id,
        String email,
        String fullName,
        String passwordHash,
        String role,
        boolean enabled) {}
