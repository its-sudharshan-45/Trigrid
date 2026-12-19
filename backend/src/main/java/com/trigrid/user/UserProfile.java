package com.trigrid.user;

import java.time.Instant;
import java.util.UUID;

/**
 * Public, non-sensitive user profile DTO returned by the user service.
 * Password hashes never leave the service layer through this record.
 */
public record UserProfile(
        UUID id,
        String email,
        String fullName,
        String role,
        Instant createdAt) {}
