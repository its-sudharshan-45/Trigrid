package com.trigrid.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GoogleLoginRequest(
        @NotBlank(message = "must not be blank")
        @Size(max = 8192, message = "must be at most 8192 characters")
        String accessToken) {}
