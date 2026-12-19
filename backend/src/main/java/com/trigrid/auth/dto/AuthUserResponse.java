package com.trigrid.auth.dto;

import com.trigrid.user.UserAuthView;

public record AuthUserResponse(
        java.util.UUID id,
        String email,
        String fullName,
        String role) {

    public static AuthUserResponse from(UserAuthView view) {
        return new AuthUserResponse(view.id(), view.email(), view.fullName(), view.role());
    }
}
