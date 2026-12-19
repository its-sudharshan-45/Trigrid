package com.trigrid.common.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PasswordPolicyTest {

    @Test
    void violations_returnsEmpty_whenPasswordMeetsAllRules() {
        assertThat(PasswordPolicy.violations("S3cure-Passw0rd!", "asha@example.com")).isEmpty();
        assertThat(PasswordPolicy.violations("abcd123456", "asha@example.com")).isEmpty();
        assertThat(PasswordPolicy.violations("a1" + "x".repeat(70), "asha@example.com")).isEmpty();
    }

    @Test
    void violations_reportsEachBrokenRule() {
        assertThat(PasswordPolicy.violations("short1", "asha@example.com"))
                .anyMatch(message -> message.contains("at least 10"));
        assertThat(PasswordPolicy.violations("a1" + "x".repeat(71), "asha@example.com"))
                .anyMatch(message -> message.contains("at most 72"));
        assertThat(PasswordPolicy.violations("onlyletters", "asha@example.com"))
                .anyMatch(message -> message.contains("one digit"));
        assertThat(PasswordPolicy.violations("1234567890", "asha@example.com"))
                .anyMatch(message -> message.contains("one letter"));
        assertThat(PasswordPolicy.violations("Asha1@Example.com", "asha1@example.com"))
                .anyMatch(message -> message.contains("equal to the email"));
        assertThat(PasswordPolicy.violations(null, "asha@example.com")).isNotEmpty();
    }

    @Test
    void violations_rejectsPasswordsOver72Utf8BytesEvenWhenCharacterCountIsSmaller() {
        String multiByte = "é".repeat(37) + "a1";
        assertThat(multiByte.length()).isLessThan(72);
        assertThat(PasswordPolicy.violations(multiByte, "asha@example.com"))
                .anyMatch(message -> message.contains("at most 72"));
    }

    @Test
    void isValid_matchesViolations() {
        List<String> errors = PasswordPolicy.violations("validpass1", "a@b.com");
        assertThat(errors).isEmpty();
        assertThat(PasswordPolicy.isValid("validpass1", "a@b.com")).isTrue();
        assertThat(PasswordPolicy.isValid("weak", "a@b.com")).isFalse();
    }
}
