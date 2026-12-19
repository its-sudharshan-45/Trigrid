package com.trigrid.user;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.validation.PasswordPolicy;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns user persistence, profile updates, and password changes.
 * Other modules receive DTO views rather than the JPA entity or repository.
 */
@Service
public class UserService {

    public static final int MIN_FULL_NAME_LENGTH = 2;
    public static final int MAX_FULL_NAME_LENGTH = 120;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public boolean emailExists(String normalizedEmail) {
        return userRepository.findByNormalizedEmail(normalizedEmail).isPresent();
    }

    @Transactional
    public UserProfile createUser(String normalizedEmail, String passwordHash, String fullName) {
        User user = new User();
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordHash);
        user.setFullName(fullName);
        user.setRole(UserRole.USER);
        user.setEnabled(true);
        User saved = userRepository.saveAndFlush(user);
        return toProfile(saved);
    }

    @Transactional(readOnly = true)
    public Optional<UserAuthView> findAuthByEmail(String normalizedEmail) {
        return userRepository.findByNormalizedEmail(normalizedEmail).map(this::toAuthView);
    }

    @Transactional(readOnly = true)
    public Optional<UserAccountView> findAccountById(UUID id) {
        return userRepository.findById(id)
                .map(user -> new UserAccountView(user.getId(), user.getRole().name(), user.isEnabled()));
    }

    @Transactional(readOnly = true)
    public UserProfile getProfile(UUID id) {
        return toProfile(loadUser(id));
    }

    @Transactional
    public void recordSuccessfulLogin(UUID id, Instant loggedInAt) {
        User user = loadUser(id);
        user.setLastLoginAt(loggedInAt);
    }

    @Transactional
    public UserProfile updateProfile(UUID id, String requestedFullName) {
        String fullName = requestedFullName == null ? "" : requestedFullName.trim();
        if (fullName.length() < MIN_FULL_NAME_LENGTH || fullName.length() > MAX_FULL_NAME_LENGTH) {
            throw new ValidationException(List.of(new FieldViolation(
                    "fullName",
                    "must be between " + MIN_FULL_NAME_LENGTH + " and " + MAX_FULL_NAME_LENGTH + " characters")));
        }
        User user = loadUser(id);
        user.setFullName(fullName);
        User saved = userRepository.saveAndFlush(user);
        return toProfile(saved);
    }

    @Transactional
    public void changePassword(UUID id, String currentPassword, String newPassword) {
        User user = loadUser(id);
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new TrigridException(ErrorCode.CURRENT_PASSWORD_INCORRECT);
        }
        List<String> policyViolations = PasswordPolicy.violations(newPassword, user.getEmail());
        if (!policyViolations.isEmpty()) {
            List<FieldViolation> details = policyViolations.stream()
                    .map(message -> new FieldViolation("newPassword", message))
                    .toList();
            throw new ValidationException(details);
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.saveAndFlush(user);
    }

    private User loadUser(UUID id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new TrigridException(
                        ErrorCode.TOKEN_INVALID, "Authenticated user is no longer available."));
    }

    private UserProfile toProfile(User user) {
        return new UserProfile(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole().name(),
                user.getCreatedAt());
    }

    private UserAuthView toAuthView(User user) {
        return new UserAuthView(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getPasswordHash(),
                user.getRole().name(),
                user.isEnabled());
    }
}
