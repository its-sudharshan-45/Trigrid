package com.trigrid.common.validation;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Password policy shared by registration and password change:
 * 10-72 characters, at least one letter and one digit, and not equal to the email.
 *
 * <p>The byte-length check mirrors BCrypt's 72-byte input limit so multi-byte passwords
 * are rejected rather than silently truncated.</p>
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 10;
    public static final int MAX_LENGTH = 72;

    private PasswordPolicy() {}

    public static List<String> violations(String password, String email) {
        List<String> errors = new ArrayList<>();
        if (password == null) {
            errors.add("must not be null");
            return errors;
        }
        if (password.length() < MIN_LENGTH) {
            errors.add("must be at least " + MIN_LENGTH + " characters");
        }
        if (password.length() > MAX_LENGTH || password.getBytes(StandardCharsets.UTF_8).length > MAX_LENGTH) {
            errors.add("must be at most " + MAX_LENGTH + " characters");
        }
        boolean hasLetter = password.chars().anyMatch(Character::isLetter);
        boolean hasDigit = password.chars().anyMatch(Character::isDigit);
        if (!hasLetter) {
            errors.add("must contain at least one letter");
        }
        if (!hasDigit) {
            errors.add("must contain at least one digit");
        }
        if (email != null && !email.isBlank() && password.equalsIgnoreCase(email.trim())) {
            errors.add("must not be equal to the email");
        }
        return errors;
    }

    public static boolean isValid(String password, String email) {
        return violations(password, email).isEmpty();
    }
}
