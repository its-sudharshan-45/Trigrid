package com.trigrid.user.dto;

import com.trigrid.user.UserProfile;
import java.util.UUID;

public record UserResponse(
        UUID id,
        String email,
        String fullName,
        String role) {

    public static UserResponse from(UserProfile profile) {
        return new UserResponse(
                profile.id(), profile.email(), profile.fullName(), profile.role());
    }
}
