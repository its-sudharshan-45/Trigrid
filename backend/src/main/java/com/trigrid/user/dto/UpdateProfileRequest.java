package com.trigrid.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @NotBlank(message = "must not be blank")
        @Size(min = 2, max = 120, message = "must be between 2 and 120 characters")
        String fullName) {}
