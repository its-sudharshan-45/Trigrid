package com.trigrid.trigger;

import com.trigrid.common.port.WebhookSecretPort;
import com.trigrid.integration.CredentialEncryptionService;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Phase 7: provisions/decrypts webhook HMAC secrets. Secrets are 32 random
 * bytes ({@code whsec_} prefixed, URL-safe Base64); only the AES-256-GCM
 * ciphertext (AAD {@code webhook:<workflowId>:<ownerId>}) is persisted in
 * {@code workflow_triggers.webhook_secret_enc}.
 */
@Service
public class WebhookSecretService implements WebhookSecretPort {

    static final String SECRET_PREFIX = "whsec_";
    private static final int SECRET_BYTES = 32;

    private final CredentialEncryptionService encryptionService;
    private final SecureRandom secureRandom;

    public WebhookSecretService(
            CredentialEncryptionService encryptionService, SecureRandom secureRandom) {
        this.encryptionService = Objects.requireNonNull(encryptionService, "encryptionService");
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
    }

    @Override
    public GeneratedSecret provision(UUID workflowId, UUID ownerId) {
        Objects.requireNonNull(workflowId, "workflowId");
        Objects.requireNonNull(ownerId, "ownerId");
        byte[] bytes = new byte[SECRET_BYTES];
        secureRandom.nextBytes(bytes);
        String plaintext = SECRET_PREFIX
                + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String encrypted = encryptionService.encryptWithAad(aad(workflowId, ownerId), plaintext);
        return new GeneratedSecret(plaintext, encrypted);
    }

    @Override
    public String decrypt(UUID workflowId, UUID ownerId, String encryptedSecret) {
        Objects.requireNonNull(workflowId, "workflowId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(encryptedSecret, "encryptedSecret");
        return encryptionService.decryptWithAad(aad(workflowId, ownerId), encryptedSecret);
    }

    static String aad(UUID workflowId, UUID ownerId) {
        return "webhook:" + workflowId + ":" + ownerId;
    }
}
