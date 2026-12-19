package com.trigrid.auth;

import com.trigrid.auth.dto.AuthUserResponse;
import com.trigrid.auth.dto.LoginRequest;
import com.trigrid.auth.dto.LoginResponse;
import com.trigrid.auth.dto.RegisterRequest;
import com.trigrid.auth.dto.RegisterResponse;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.validation.PasswordPolicy;
import com.trigrid.user.UserAuthView;
import com.trigrid.user.UserProfile;
import com.trigrid.user.UserService;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Registration, login, and current-user lookup.
 *
 * <p>Login failures always return the same {@code INVALID_CREDENTIALS} error and run a
 * dummy BCrypt comparison when the account does not exist (or is disabled), reducing
 * account-enumeration timing leaks.</p>
 */
@Slf4j
@Service
public class AuthService {

    private static final String DUMMY_PASSWORD = "trigrid-dummy-password-value-1";
    private static final int MAX_EMAIL_LENGTH = 255;
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
                    + "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$");

    private final UserService userService;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final String dummyPasswordHash;

    public AuthService(
            UserService userService,
            JwtService jwtService,
            PasswordEncoder passwordEncoder,
            Clock clock) {
        this.userService = userService;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.dummyPasswordHash = passwordEncoder.encode(DUMMY_PASSWORD);
    }

    public RegisterResponse register(RegisterRequest request) {
        String email = normalizeEmail(request.email());
        String fullName = request.fullName() == null ? "" : request.fullName().trim();
        List<FieldViolation> violations = new ArrayList<>();

        if (email.isEmpty() || email.length() > MAX_EMAIL_LENGTH || !EMAIL_PATTERN.matcher(email).matches()) {
            violations.add(new FieldViolation("email", "must be a valid email address"));
        }
        if (fullName.length() < 2 || fullName.length() > 120) {
            violations.add(new FieldViolation("fullName", "must be between 2 and 120 characters"));
        }
        if (request.password() == null) {
            violations.add(new FieldViolation("password", "must not be blank"));
        } else {
            PasswordPolicy.violations(request.password(), email)
                    .forEach(message -> violations.add(new FieldViolation("password", message)));
        }
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }

        if (userService.emailExists(email)) {
            throw new TrigridException(ErrorCode.EMAIL_ALREADY_REGISTERED);
        }

        String passwordHash = passwordEncoder.encode(request.password());
        try {
            UserProfile created = userService.createUser(email, passwordHash, fullName);
            log.info("User registered userId={}", created.id());
            return RegisterResponse.from(created);
        } catch (DataIntegrityViolationException ex) {
            // The unique index on lower(email) is the final guard against concurrent duplicates.
            log.warn("Registration conflict on email uniqueness");
            throw new TrigridException(
                    ErrorCode.EMAIL_ALREADY_REGISTERED,
                    ErrorCode.EMAIL_ALREADY_REGISTERED.defaultMessage(),
                    ex);
        }
    }

    public LoginResponse login(LoginRequest request) {
        String email = normalizeEmail(request.email());
        String rawPassword = request.password();
        Optional<UserAuthView> maybeAccount = userService.findAuthByEmail(email);

        if (maybeAccount.isEmpty()) {
            runDummyComparison();
            log.warn("Login failed");
            throw invalidCredentials();
        }

        UserAuthView account = maybeAccount.get();
        if (!account.enabled() || rawPassword == null || !withinBcryptLimit(rawPassword)) {
            runDummyComparison();
            log.warn("Login failed userId={}", account.id());
            throw invalidCredentials();
        }

        if (!passwordEncoder.matches(rawPassword, account.passwordHash())) {
            log.warn("Login failed userId={}", account.id());
            throw invalidCredentials();
        }

        Instant now = clock.instant();
        userService.recordSuccessfulLogin(account.id(), now);
        String accessToken = jwtService.issueAccessToken(account.id(), account.role());
        log.info("Login succeeded userId={}", account.id());
        return new LoginResponse(
                accessToken,
                "Bearer",
                jwtService.accessTokenTtlSeconds(),
                AuthUserResponse.from(account));
    }

    public AuthUserResponse me(java.util.UUID userId) {
        UserProfile profile = userService.getProfile(userId);
        return new AuthUserResponse(
                profile.id(), profile.email(), profile.fullName(), profile.role());
    }

    private void runDummyComparison() {
        passwordEncoder.matches(DUMMY_PASSWORD, dummyPasswordHash);
    }

    private static boolean withinBcryptLimit(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static TrigridException invalidCredentials() {
        return new TrigridException(ErrorCode.INVALID_CREDENTIALS);
    }
}
