package com.trigrid.config;

import io.jsonwebtoken.io.Decoders;
import org.springframework.stereotype.Component;

/**
 * Fails application startup when a required secret is missing or malformed.
 *
 * <p>The JWT signing key is validated by {@code JwtService} at construction time.
 * This component validates the AES-256 master key up front, before any feature that
 * encrypts credentials starts using it, so a bad environment never boots silently.
 * Exception messages name the environment variable but never print its value.</p>
 */
@Component
public class SecretValidationConfig {

    private static final int AES_256_KEY_BYTES = 32;

    public SecretValidationConfig(TrigridProperties properties) {
        validateEncryptionKey(properties.encryption());
    }

    private static void validateEncryptionKey(TrigridProperties.EncryptionProperties encryption) {
        if (encryption == null || encryption.key() == null || encryption.key().isBlank()) {
            throw new IllegalStateException(
                    "TRIGRID_ENCRYPTION_KEY must be set to a Base64-encoded 32-byte key.");
        }
        byte[] keyBytes;
        try {
            keyBytes = Decoders.BASE64.decode(encryption.key().trim());
        } catch (RuntimeException ex) {
            throw new IllegalStateException(
                    "TRIGRID_ENCRYPTION_KEY must be valid Base64 encoding of 32 bytes.", ex);
        }
        if (keyBytes.length != AES_256_KEY_BYTES) {
            throw new IllegalStateException(
                    "TRIGRID_ENCRYPTION_KEY must decode to exactly 32 bytes (256 bits).");
        }
        if (encryption.keyVersion() < 1) {
            throw new IllegalStateException(
                    "TRIGRID_ENCRYPTION_KEY_VERSION must be at least 1.");
        }
        validatePreviousKey(encryption.previousKey());
    }

    /** Phase 12 rotation: the retained prior key must be a valid AES-256 key when set. */
    private static void validatePreviousKey(String previousKey) {
        if (previousKey == null || previousKey.isBlank()) {
            return;
        }
        byte[] keyBytes;
        try {
            keyBytes = Decoders.BASE64.decode(previousKey.trim());
        } catch (RuntimeException ex) {
            throw new IllegalStateException(
                    "TRIGRID_ENCRYPTION_PREVIOUS_KEY must be valid Base64 encoding of 32 bytes.", ex);
        }
        if (keyBytes.length != AES_256_KEY_BYTES) {
            throw new IllegalStateException(
                    "TRIGRID_ENCRYPTION_PREVIOUS_KEY must decode to exactly 32 bytes (256 bits).");
        }
    }
}
