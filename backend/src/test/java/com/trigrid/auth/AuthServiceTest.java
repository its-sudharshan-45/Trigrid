package com.trigrid.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.trigrid.auth.dto.LoginRequest;
import com.trigrid.auth.dto.LoginResponse;
import com.trigrid.auth.dto.RegisterRequest;
import com.trigrid.auth.dto.RegisterResponse;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.user.UserAuthView;
import com.trigrid.user.UserProfile;
import com.trigrid.user.UserService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-02-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String DUMMY_HASH = "dummy-bcrypt-hash";

    private UserService userService;
    private JwtService jwtService;
    private PasswordEncoder passwordEncoder;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        jwtService = mock(JwtService.class);
        passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.encode(anyString())).thenReturn(DUMMY_HASH);
        authService = new AuthService(userService, jwtService, passwordEncoder, CLOCK);
    }

    @Test
    void register_normalizesEmailTrimsNameAndHashesPassword() {
        UUID id = UUID.randomUUID();
        RegisterRequest request = new RegisterRequest(
                "  Asha@Example.COM ", "S3cure-Passw0rd!", "  Asha Kumar  ");
        when(userService.emailExists("asha@example.com")).thenReturn(false);
        when(passwordEncoder.encode("S3cure-Passw0rd!")).thenReturn("bcrypt-hash");
        when(userService.createUser("asha@example.com", "bcrypt-hash", "Asha Kumar"))
                .thenReturn(new UserProfile(id, "asha@example.com", "Asha Kumar", "USER", NOW));

        RegisterResponse response = authService.register(request);

        assertThat(response.id()).isEqualTo(id);
        assertThat(response.email()).isEqualTo("asha@example.com");
        assertThat(response.fullName()).isEqualTo("Asha Kumar");
        assertThat(response.role()).isEqualTo("USER");
        verify(userService).createUser("asha@example.com", "bcrypt-hash", "Asha Kumar");
        verify(userService, never()).createUser(anyString(), eq("S3cure-Passw0rd!"), anyString());
    }

    @Test
    void register_rejectsDuplicateEmailWith409Code() {
        when(userService.emailExists("asha@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("ASHA@example.com", "S3cure-Passw0rd!", "Asha Kumar")))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.EMAIL_ALREADY_REGISTERED);
        verify(passwordEncoder, never()).encode("S3cure-Passw0rd!");
        verify(userService, never()).createUser(anyString(), anyString(), anyString());
    }

    @Test
    void register_mapsConcurrentUniqueViolationToDuplicateEmail() {
        when(userService.emailExists("asha@example.com")).thenReturn(false);
        when(passwordEncoder.encode("S3cure-Passw0rd!")).thenReturn("bcrypt-hash");
        when(userService.createUser(anyString(), anyString(), anyString()))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("asha@example.com", "S3cure-Passw0rd!", "Asha Kumar")))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.EMAIL_ALREADY_REGISTERED);
    }

    @Test
    void register_collectsValidationViolations() {
        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("not-an-email", "weak", " A ")))
                .isInstanceOfSatisfying(ValidationException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    @SuppressWarnings("unchecked")
                    List<FieldViolation> details = (List<FieldViolation>) ex.details();
                    assertThat(details).extracting(FieldViolation::field)
                            .contains("email", "fullName", "password");
                });
        verifyNoInteractions(userService);
    }

    @Test
    void register_rejectsPasswordEqualToEmail() {
        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("asha1@example.com", "asha1@example.com", "Asha Kumar")))
                .isInstanceOfSatisfying(ValidationException.class, ex -> {
                    @SuppressWarnings("unchecked")
                    List<FieldViolation> details = (List<FieldViolation>) ex.details();
                    assertThat(details).anyMatch(detail ->
                            detail.field().equals("password") && detail.message().contains("equal to the email"));
                });
        verifyNoInteractions(userService);
    }

    @Test
    void login_runsDummyComparisonAndReturnsGenericError_whenEmailUnknown() {
        when(userService.findAuthByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(new LoginRequest(" Nobody@Example.com ", "SomePassw0rd!")))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);

        verify(passwordEncoder).matches(anyString(), eq(DUMMY_HASH));
        verify(passwordEncoder, never()).matches("SomePassw0rd!", DUMMY_HASH);
        verify(jwtService, never()).issueAccessToken(org.mockito.ArgumentMatchers.any(), anyString());
        verify(userService, never()).recordSuccessfulLogin(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void login_returnsGenericError_whenPasswordWrongOrAccountDisabled() {
        UUID userId = UUID.randomUUID();
        UserAuthView account = new UserAuthView(
                userId, "asha@example.com", "Asha Kumar", "real-hash", "USER", true);
        when(userService.findAuthByEmail("asha@example.com")).thenReturn(Optional.of(account));
        when(passwordEncoder.matches("Wrong-Passw0rd", "real-hash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(
                new LoginRequest("asha@example.com", "Wrong-Passw0rd")))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);
        verify(jwtService, never()).issueAccessToken(org.mockito.ArgumentMatchers.any(), anyString());

        UserAuthView disabled = new UserAuthView(
                userId, "asha@example.com", "Asha Kumar", "real-hash", "USER", false);
        when(userService.findAuthByEmail("asha@example.com")).thenReturn(Optional.of(disabled));

        assertThatThrownBy(() -> authService.login(
                new LoginRequest("asha@example.com", "S3cure-Passw0rd!")))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);
        verify(passwordEncoder, never()).matches(eq("S3cure-Passw0rd!"), anyString());
        verify(jwtService, never()).issueAccessToken(org.mockito.ArgumentMatchers.any(), anyString());
    }

    @Test
    void login_issuesTokenAndRecordsLastLogin_whenCredentialsValid() {
        UUID userId = UUID.randomUUID();
        UserAuthView account = new UserAuthView(
                userId, "asha@example.com", "Asha Kumar", "real-hash", "USER", true);
        when(userService.findAuthByEmail("asha@example.com")).thenReturn(Optional.of(account));
        when(passwordEncoder.matches("S3cure-Passw0rd!", "real-hash")).thenReturn(true);
        when(jwtService.issueAccessToken(userId, "USER")).thenReturn("signed.jwt.token");
        when(jwtService.accessTokenTtlSeconds()).thenReturn(1800L);

        LoginResponse response = authService.login(
                new LoginRequest(" ASHA@Example.com ", "S3cure-Passw0rd!"));

        assertThat(response.accessToken()).isEqualTo("signed.jwt.token");
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresIn()).isEqualTo(1800L);
        assertThat(response.user().email()).isEqualTo("asha@example.com");
        assertThat(response.user().fullName()).isEqualTo("Asha Kumar");
        verify(userService).recordSuccessfulLogin(userId, NOW);
        verify(jwtService).issueAccessToken(userId, "USER");
    }

    @Test
    void login_treatsOverlongPasswordAsInvalidCredentialsWithoutComparingRealHash() {
        UUID userId = UUID.randomUUID();
        UserAuthView account = new UserAuthView(
                userId, "asha@example.com", "Asha Kumar", "real-hash", "USER", true);
        when(userService.findAuthByEmail("asha@example.com")).thenReturn(Optional.of(account));

        assertThatThrownBy(() -> authService.login(
                new LoginRequest("asha@example.com", "a1".repeat(50))))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.INVALID_CREDENTIALS);
        verify(passwordEncoder).matches(anyString(), eq(DUMMY_HASH));
        verify(passwordEncoder, never()).matches(anyString(), eq("real-hash"));
    }
}
