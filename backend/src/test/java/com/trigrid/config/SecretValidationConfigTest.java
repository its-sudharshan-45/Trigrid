package com.trigrid.config;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.util.List;
import org.junit.jupiter.api.Test;

class SecretValidationConfigTest {

    private static final String VALID_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    @Test
    void acceptsA32ByteBase64Key() {
        assertThatNoException().isThrownBy(() -> new SecretValidationConfig(properties(VALID_KEY, 1)));
    }

    @Test
    void rejectsMissingOrMalformedKeysWithoutLeakingTheValue() {
        assertThatIllegalStateException()
                .isThrownBy(() -> new SecretValidationConfig(properties(" ", 1)))
                .withMessageContaining("TRIGRID_ENCRYPTION_KEY");
        assertThatIllegalStateException()
                .isThrownBy(() -> new SecretValidationConfig(properties("not-base64!!", 1)))
                .withMessageContaining("TRIGRID_ENCRYPTION_KEY");
        assertThatIllegalStateException()
                .isThrownBy(() -> new SecretValidationConfig(
                        properties("c2hvcnQta2V5", 1)))
                .withMessageContaining("32 bytes");
        assertThatIllegalStateException()
                .isThrownBy(() -> new SecretValidationConfig(properties(VALID_KEY, 0)))
                .withMessageContaining("TRIGRID_ENCRYPTION_KEY_VERSION");
    }

    private static TrigridProperties properties(String key, int keyVersion) {
        return new TrigridProperties(
                "inprocess",
                "http://localhost:8080",
                new TrigridProperties.CorsProperties(List.of("http://localhost:5173")),
                new TrigridProperties.JwtProperties(
                        "dGVzdC1vbmx5LTM2LWJ5dGVzLWp3dC1zZWNyZXQta2V5LWZvci1jaS0wMQ==", 30, "trigrid"),
                new TrigridProperties.EncryptionProperties(key, keyVersion, null),
                new TrigridProperties.RateLimitProperties(false),
                new TrigridProperties.AiProperties(null, null, null, null, null, null));
    }
}
