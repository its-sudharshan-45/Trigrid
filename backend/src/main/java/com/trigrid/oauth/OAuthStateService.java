package com.trigrid.oauth;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.integration.CredentialEncryptionService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 8: issues and consumes single-use OAuth state values (CSRF + replay
 * protection). Raw state is returned to the caller exactly once; only its
 * SHA-256 hash is persisted. PKCE verifiers are encrypted at rest.
 */
@Service
public class OAuthStateService {

    public record Issued(String rawState, String codeVerifier, String codeChallenge, Instant expiresAt) {}

    public record Consumed(UUID ownerId, OAuthProvider provider, String codeVerifier, String redirectUri) {}

    private final OAuthStateRepository repository;
    private final CredentialEncryptionService encryption;
    private final OAuthProperties properties;
    private final SecureRandom secureRandom;
    private final Clock clock;

    public OAuthStateService(OAuthStateRepository repository, CredentialEncryptionService encryption,
                             OAuthProperties properties, SecureRandom secureRandom, Clock clock) {
        this.repository = repository;
        this.encryption = encryption;
        this.properties = properties;
        this.secureRandom = secureRandom;
        this.clock = clock;
    }

    @Transactional
    public Issued issue(UUID ownerId, OAuthProvider provider, String redirectUri) {
        Instant now = clock.instant();
        repository.deleteExpiredForOwner(ownerId, now);
        byte[] raw = new byte[32];
        secureRandom.nextBytes(raw);
        String rawState = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        String verifier = provider.pkceSupported() ? PkceSupport.generateVerifier(secureRandom) : null;
        Instant expiresAt = now.plusSeconds((long) properties.stateTtlMinutes() * 60);
        OAuthAuthorizationState state = new OAuthAuthorizationState(
                ownerId, provider, sha256Hex(rawState), redirectUri, provider.scopeParam(), expiresAt);
        OAuthAuthorizationState saved = repository.saveAndFlush(state);
        if (verifier != null) {
            saved.setCodeVerifierEncrypted(encryption.encryptWithAad(saved.verifierAad(), verifier));
            repository.saveAndFlush(saved);
        }
        return new Issued(rawState, verifier, verifier == null ? null : PkceSupport.challengeS256(verifier), expiresAt);
    }

    @Transactional
    public Consumed consume(String rawState, OAuthProvider expectedProvider) {
        if (rawState == null || rawState.isBlank()) {
            throw new TrigridException(ErrorCode.OAUTH_STATE_INVALID);
        }
        String hash = sha256Hex(rawState);
        OAuthAuthorizationState state = repository.findByStateHash(hash)
                .orElseThrow(() -> new TrigridException(ErrorCode.OAUTH_STATE_INVALID));
        if (state.getProvider() != expectedProvider) {
            throw new TrigridException(ErrorCode.OAUTH_STATE_INVALID);
        }
        int consumed = repository.consume(hash, clock.instant());
        if (consumed != 1) {
            throw new TrigridException(ErrorCode.OAUTH_STATE_INVALID);
        }
        String verifier = state.getCodeVerifierEncrypted() == null ? null
                : encryption.decryptWithAad(state.verifierAad(), state.getCodeVerifierEncrypted());
        return new Consumed(state.getOwnerId(), state.getProvider(), verifier, state.getRedirectUri());
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }
}
