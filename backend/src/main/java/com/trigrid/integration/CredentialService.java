package com.trigrid.integration;

import com.trigrid.config.TrigridProperties;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Credential persistence + encryption boundary. Plaintext secrets only exist
 * transiently while encrypting or inside an action handler while calling out.
 */
@Service
public class CredentialService {

    public static final int MAX_SECRET_LENGTH = 4096;

    private final CredentialRepository credentialRepository;
    private final CredentialEncryptionService encryptionService;

    public CredentialService(
            CredentialRepository credentialRepository, CredentialEncryptionService encryptionService) {
        this.credentialRepository = Objects.requireNonNull(credentialRepository, "credentialRepository");
        this.encryptionService = Objects.requireNonNull(encryptionService, "encryptionService");
    }

    @Transactional
    public Credential create(UUID ownerId, CredentialType type, String secret) {
        return create(ownerId, null, type, secret);
    }

    /** Phase 10: create a credential tied to an organization (secrets stay encrypted, AAD by credential id). */
    @Transactional
    public Credential create(UUID ownerId, UUID organizationId, CredentialType type, String secret) {
        Credential placeholder = new Credential(
                ownerId, organizationId, "credential-" + UUID.randomUUID(), type, "");
        Credential saved = credentialRepository.saveAndFlush(placeholder);
        String encrypted = encryptionService.encrypt(saved.getId(), ownerId, secret);
        saved.updateEncryptedSecret(encrypted, encryptionService.currentKeyVersion());
        return credentialRepository.saveAndFlush(saved);
    }

    @Transactional
    public Credential update(Credential credential, CredentialType type, String newSecret) {
        credential.updateType(type);
        if (newSecret != null) {
            String encrypted = encryptionService.encrypt(credential.getId(), credential.getOwnerId(), newSecret);
            credential.updateEncryptedSecret(encrypted, encryptionService.currentKeyVersion());
        }
        return credentialRepository.saveAndFlush(credential);
    }

    @Transactional
    public void delete(Credential credential) {
        credentialRepository.delete(credential);
        credentialRepository.flush();
    }

    @Transactional(readOnly = true)
    public Optional<Credential> findOwned(UUID ownerId, UUID credentialId) {
        return credentialRepository.findByIdAndOwnerId(credentialId, ownerId);
    }

    @Transactional(readOnly = true)
    public String decrypt(UUID ownerId, UUID credentialId) {
        Credential credential = credentialRepository
                .findByIdAndOwnerId(credentialId, ownerId)
                .orElseThrow(() -> new IllegalStateException("Credential is not available."));
        return encryptionService.decrypt(credential);
    }
}
