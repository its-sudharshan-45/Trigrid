package com.trigrid.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class UserServiceTest {

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;
    private UserService userService;
    private User user;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        userService = new UserService(userRepository, passwordEncoder);
        user = mock(User.class);
        when(user.getId()).thenReturn(USER_ID);
        when(user.getEmail()).thenReturn("asha@example.com");
        when(user.getPasswordHash()).thenReturn("old-hash");
        when(user.getRole()).thenReturn(UserRole.USER);
        when(user.getCreatedAt()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
    }

    @Test
    void updateProfile_trimsNameAndRejectsShortNames() {
        AtomicReference<String> currentFullName = new AtomicReference<>("Asha Kumar");
        when(user.getFullName()).thenAnswer(invocation -> currentFullName.get());
        doAnswer(invocation -> {
            currentFullName.set(invocation.getArgument(0));
            return null;
        }).when(user).setFullName(anyString());
        when(userRepository.saveAndFlush(user)).thenReturn(user);

        UserProfile profile = userService.updateProfile(USER_ID, "  Asha K.  ");

        assertThat(profile.fullName()).isEqualTo("Asha K.");
        verify(user).setFullName("Asha K.");

        assertThatThrownBy(() -> userService.updateProfile(USER_ID, " A "))
                .isInstanceOfSatisfying(ValidationException.class, ex -> {
                    @SuppressWarnings("unchecked")
                    List<FieldViolation> details = (List<FieldViolation>) ex.details();
                    assertThat(details).containsExactly(new FieldViolation(
                            "fullName", "must be between 2 and 120 characters"));
                });
        verify(user, never()).setFullName(" A ");
    }

    @Test
    void changePassword_rejectsIncorrectCurrentPassword() {
        when(passwordEncoder.matches("wrong-current", "old-hash")).thenReturn(false);

        assertThatThrownBy(() -> userService.changePassword(
                USER_ID, "wrong-current", "N3w-Secure-Passw0rd!"))
                .isInstanceOf(TrigridException.class)
                .extracting(ex -> ((TrigridException) ex).errorCode())
                .isEqualTo(ErrorCode.CURRENT_PASSWORD_INCORRECT);
        verify(passwordEncoder, never()).encode(any());
        verify(user, never()).setPasswordHash(any());
    }

    @Test
    void changePassword_enforcesPasswordPolicyOnNewPassword() {
        when(passwordEncoder.matches("S3cure-Passw0rd!", "old-hash")).thenReturn(true);

        assertThatThrownBy(() -> userService.changePassword(
                USER_ID, "S3cure-Passw0rd!", "asha@example.com"))
                .isInstanceOfSatisfying(ValidationException.class, ex -> {
                    @SuppressWarnings("unchecked")
                    List<FieldViolation> details = (List<FieldViolation>) ex.details();
                    assertThat(details).anyMatch(detail ->
                            detail.field().equals("newPassword")
                                    && detail.message().contains("equal to the email"));
                });
        verify(passwordEncoder, never()).encode(any());
        verify(user, never()).setPasswordHash(any());
    }

    @Test
    void changePassword_hashesAndStoresNewPassword_whenCurrentPasswordMatches() {
        when(passwordEncoder.matches("S3cure-Passw0rd!", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("N3w-Secure-Passw0rd!")).thenReturn("new-hash");

        userService.changePassword(USER_ID, "S3cure-Passw0rd!", "N3w-Secure-Passw0rd!");

        verify(user).setPasswordHash("new-hash");
        verify(userRepository).saveAndFlush(user);
    }
}
