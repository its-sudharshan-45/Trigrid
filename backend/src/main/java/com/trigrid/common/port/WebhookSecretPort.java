package com.trigrid.common.port;

import java.util.UUID;

/**
 * Phase 7: webhook HMAC secret provisioning/decryption, kept in {@code common}
 * so {@code workflow} and {@code trigger} do not depend on {@code integration}
 * internals beyond this port. Implemented in the trigger module using the
 * shared AES-256-GCM encryption service. Plaintext secrets are returned once
 * at provisioning/rotation and must never be logged.
 */
public interface WebhookSecretPort {

    /** Generates a new secret, returns {plaintext, encrypted}. */
    GeneratedSecret provision(UUID workflowId, UUID ownerId);

    /** Decrypts a stored secret for signature verification. */
    String decrypt(UUID workflowId, UUID ownerId, String encryptedSecret);

    record GeneratedSecret(String plaintext, String encrypted) {}
}
