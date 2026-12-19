package com.trigrid.auth.dto;

import com.trigrid.user.UserProfile;
import java.time.Instant;
import java.util.UUID;

public record RegisterResponse(
        UUID id,
        String email,
        String fullName,
        String role,
        Instant createdAt) {

    public static RegisterResponse from(UserProfile profile) {
        return new RegisterResponse(
                profile.id(), profile.email(), profile.fullName(), profile.role(), profile.createdAt());
    }
}
