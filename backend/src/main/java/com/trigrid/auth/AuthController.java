package com.trigrid.auth;

import com.trigrid.auth.dto.AuthUserResponse;
import com.trigrid.auth.dto.GoogleConfigResponse;
import com.trigrid.auth.dto.GoogleLoginRequest;
import com.trigrid.auth.dto.LoginRequest;
import com.trigrid.auth.dto.LoginResponse;
import com.trigrid.auth.dto.RegisterRequest;
import com.trigrid.auth.dto.RegisterResponse;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final AuthRateLimiter authRateLimiter;

    public AuthController(AuthService authService, GoogleAuthService googleAuthService) {
        this(authService, googleAuthService, null);
    }

    @Autowired
    public AuthController(
            AuthService authService, GoogleAuthService googleAuthService, AuthRateLimiter authRateLimiter) {
        this.authService = authService;
        this.googleAuthService = googleAuthService;
        this.authRateLimiter = authRateLimiter;
    }

    /** Phase 12: per-remote-address limiting on unauthenticated auth endpoints. */
    private void requireAuthAllowed(HttpServletRequest request) {
        if (authRateLimiter != null && !authRateLimiter.tryAcquire(request.getRemoteAddr())) {
            throw new TrigridException(ErrorCode.RATE_LIMITED);
        }
    }

    @GetMapping("/google/config")
    public ApiResponse<GoogleConfigResponse> googleConfig() {
        return ApiResponse.ok(googleAuthService.config());
    }

    @PostMapping("/google")
    public ApiResponse<LoginResponse> googleLogin(
            @Valid @RequestBody GoogleLoginRequest request, HttpServletRequest httpRequest) {
        requireAuthAllowed(httpRequest);
        return ApiResponse.ok(googleAuthService.loginWithGoogle(request.accessToken()));
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RegisterResponse> register(
            @Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest) {
        requireAuthAllowed(httpRequest);
        return ApiResponse.ok(authService.register(request));
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(
            @Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        requireAuthAllowed(httpRequest);
        return ApiResponse.ok(authService.login(request));
    }

    @GetMapping("/me")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
    public ApiResponse<AuthUserResponse> me(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(authService.me(currentUser.id()));
    }
}
