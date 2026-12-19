package com.trigrid.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(
        @NotBlank(message = "must not be blank")
        @Size(max = 72, message = "must be at most 72 characters")
        String currentPassword,

        @NotBlank(message = "must not be blank")
        @Size(min = 10, max = 72, message = "must be between 10 and 72 characters")
        String newPassword) {}
