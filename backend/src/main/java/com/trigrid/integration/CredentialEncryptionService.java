package com.trigrid.integration;

import com.trigrid.config.TrigridProperties;
import io.jsonwebtoken.io.Decoders;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * AES-256-GCM encryption for credential secrets per 07_SECURITY.md §6.
 *
 * <p>Each encryption uses a fresh 12-byte random IV and binds the ciphertext to
 * {@code credentialId:ownerId} via AAD. Stored format is
 * {@code base64(iv || ciphertext || tag)}. Failures never include secret
 * material or the underlying key.</p>
 */
@Service
public class CredentialEncryptionService {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private final SecretKeySpec key;
    /** Prior key retained for decrypt-only during rotation (Phase 12); empty when unset. */
    private final List<SecretKeySpec> decryptKeys;
    private final int keyVersion;
    private final SecureRandom secureRandom;

    public CredentialEncryptionService(
            TrigridProperties properties, SecureRandom secureRandom) {
        Objects.requireNonNull(properties, "properties");
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
        TrigridProperties.EncryptionProperties encryption = properties.encryption();
        if (encryption == null || encryption.key() == null || encryption.key().isBlank()) {
            throw new IllegalStateException("TRIGRID_ENCRYPTION_KEY is not configured.");
        }
        byte[] keyBytes;
        try {
            keyBytes = Decoders.BASE64.decode(encryption.key().trim());
        } catch (RuntimeException ex) {
            throw new IllegalStateException("TRIGRID_ENCRYPTION_KEY is not valid Base64.", ex);
        }
        if (keyBytes.length != 32) {
            throw new IllegalStateException("TRIGRID_ENCRYPTION_KEY must be 32 bytes.");
        }
        if (encryption.keyVersion() < 1) {
            throw new IllegalStateException("TRIGRID_ENCRYPTION_KEY_VERSION must be at least 1.");
        }
        this.key = new SecretKeySpec(keyBytes, "AES");
        this.keyVersion = encryption.keyVersion();
        List<SecretKeySpec> keys = new ArrayList<>();
        keys.add(this.key);
        if (encryption.previousKey() != null && !encryption.previousKey().isBlank()) {
            byte[] previousBytes;
            try {
                previousBytes = Decoders.BASE64.decode(encryption.previousKey().trim());
            } catch (RuntimeException ex) {
                throw new IllegalStateException(
                        "TRIGRID_ENCRYPTION_PREVIOUS_KEY is not valid Base64.", ex);
            }
            if (previousBytes.length != 32) {
                throw new IllegalStateException("TRIGRID_ENCRYPTION_PREVIOUS_KEY must be 32 bytes.");
            }
            keys.add(new SecretKeySpec(previousBytes, "AES"));
        }
        this.decryptKeys = Collections.unmodifiableList(keys);
    }

    public int currentKeyVersion() {
        return keyVersion;
    }

    public String encrypt(UUID credentialId, UUID ownerId, String plaintext) {
        Objects.requireNonNull(credentialId, "credentialId");
        Objects.requireNonNull(ownerId, "ownerId");
        return encryptWithAad(credentialId + ":" + ownerId, plaintext);
    }

    /** Phase 7: encrypt with a caller-supplied AAD context (e.g. webhook HMAC secrets). */
    public String encryptWithAad(String aadContext, String plaintext) {
        Objects.requireNonNull(aadContext, "aadContext");
        Objects.requireNonNull(plaintext, "plaintext");
        byte[] iv = new byte[IV_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aadContext.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Credential could not be encrypted.", ex);
        }
    }

    public String decrypt(Credential credential) {
        Objects.requireNonNull(credential, "credential");
        if (credential.getId() == null || credential.getOwnerId() == null) {
            throw new IllegalStateException("Credential identifier is required for decryption.");
        }
        return decryptWithAad(
                credential.getId() + ":" + credential.getOwnerId(), credential.getSecretEncrypted());
    }

    /** Phase 7: decrypt with a caller-supplied AAD context (e.g. webhook HMAC secrets). */
    public String decryptWithAad(String aadContext, String ciphertextBase64) {
        Objects.requireNonNull(aadContext, "aadContext");
        Objects.requireNonNull(ciphertextBase64, "ciphertextBase64");
        try {
            byte[] combined = Base64.getDecoder().decode(ciphertextBase64);
            if (combined.length <= IV_BYTES) {
                throw new IllegalStateException("Credential ciphertext is malformed.");
            }
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, IV_BYTES);
            // Phase 12 rotation: try the current key first, then the retained prior key.
            // AES-GCM tag verification makes a wrong-key attempt fail closed, so falling
            // back cannot silently return wrong plaintext.
            GeneralSecurityException lastFailure = null;
            for (SecretKeySpec decryptKey : decryptKeys) {
                try {
                    Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                    cipher.init(Cipher.DECRYPT_MODE, decryptKey, new GCMParameterSpec(TAG_BITS, iv));
                    cipher.updateAAD(aadContext.getBytes(StandardCharsets.UTF_8));
                    byte[] plaintext = cipher.doFinal(combined, IV_BYTES, combined.length - IV_BYTES);
                    return new String(plaintext, StandardCharsets.UTF_8);
                } catch (GeneralSecurityException ex) {
                    lastFailure = ex;
                }
            }
            throw new IllegalStateException("Credential could not be decrypted.", lastFailure);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Credential could not be decrypted.");
        }
    }

    private static byte[] aad(UUID credentialId, UUID ownerId) {
        return (credentialId + ":" + ownerId).getBytes(StandardCharsets.UTF_8);
    }
}
