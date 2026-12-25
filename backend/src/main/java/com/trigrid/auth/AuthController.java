package com.trigrid.auth;

import com.trigrid.auth.dto.AuthUserResponse;
import com.trigrid.auth.dto.GoogleConfigResponse;
import com.trigrid.auth.dto.GoogleLoginRequest;
import com.trigrid.auth.dto.LoginRequest;
import com.trigrid.auth.dto.LoginResponse;
import com.trigrid.auth.dto.RegisterRequest;
import com.trigrid.auth.dto.RegisterResponse;
import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final GoogleAuthService googleAuthService;

    public AuthController(AuthService authService, GoogleAuthService googleAuthService) {
        this.authService = authService;
        this.googleAuthService = googleAuthService;
    }

    @GetMapping("/google/config")
    public ApiResponse<GoogleConfigResponse> googleConfig() {
        return ApiResponse.ok(googleAuthService.config());
    }

    @PostMapping("/google")
    public ApiResponse<LoginResponse> googleLogin(@Valid @RequestBody GoogleLoginRequest request) {
        return ApiResponse.ok(googleAuthService.loginWithGoogle(request.accessToken()));
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ApiResponse.ok(authService.register(request));
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ApiResponse.ok(authService.login(request));
    }

    @GetMapping("/me")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
    public ApiResponse<AuthUserResponse> me(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(authService.me(currentUser.id()));
    }
}
