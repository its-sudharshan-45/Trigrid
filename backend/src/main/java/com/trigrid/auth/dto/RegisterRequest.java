package com.trigrid.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank(message = "must not be blank")
        @Size(max = 255, message = "must be at most 255 characters")
        String email,

        @NotBlank(message = "must not be blank")
        @Size(max = 72, message = "must be at most 72 characters")
        String password,

        @NotBlank(message = "must not be blank")
        @Size(max = 120, message = "must be at most 120 characters")
        String fullName) {}
