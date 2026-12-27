package com.trigrid.oauth;

import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.integration.CredentialEncryptionService;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 8: returns a valid (decrypted, in-memory only) access token for a
 * connected account, refreshing transparently when needed.
 *
 * <p>Concurrency: a per-account striped lock serializes refreshers in-process;
 * the account row's {@code @Version} plus a ciphertext re-check after the
 * provider call guards against rotation races across instances. Refresh-token
 * rotation: a replacement refresh token from the provider replaces the stored
 * one; absence keeps the existing ciphertext (Google semantics).</p>
 */
@Slf4j
@Service
public class OAuthTokenService {

    public static final String ACCOUNT_NOT_CONNECTED = "ACCOUNT_NOT_CONNECTED";
    public static final String ACCOUNT_RECONNECT_REQUIRED = "ACCOUNT_RECONNECT_REQUIRED";
    public static final String PROVIDER_UNAVAILABLE = "PROVIDER_UNAVAILABLE";
    public static final String PROVIDER_RATE_LIMITED = "PROVIDER_RATE_LIMITED";

    private static final long SKEW_SECONDS = 60;

    private final ConnectedAccountRepository repository;
    private final OAuthProviderClient client;
    private final CredentialEncryptionService encryption;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, Object> locks = new ConcurrentHashMap<>();

    public OAuthTokenService(ConnectedAccountRepository repository, OAuthProviderClient client,
                             CredentialEncryptionService encryption, Clock clock) {
        this.repository = repository;
        this.client = client;
        this.encryption = encryption;
        this.clock = clock;
    }

    /**
     * @throws NonRetryableActionException ACCOUNT_NOT_CONNECTED (unknown/cross-owner/wrong provider),
     *         ACCOUNT_RECONNECT_REQUIRED (revoked/expired without refresh path)
     * @throws RetryableActionException PROVIDER_UNAVAILABLE / PROVIDER_RATE_LIMITED on transient failures
     */
    public String getValidAccessToken(UUID ownerId, UUID accountId, OAuthProvider expectedProvider) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(accountId, "accountId");
        Object lock = locks.computeIfAbsent(accountId, k -> new Object());
        synchronized (lock) {
            ConnectedAccount account = loadOwned(ownerId, accountId, expectedProvider);
            Instant now = clock.instant();
            if (account.getStatus() != ConnectedAccount.Status.CONNECTED) {
                throw reconnectRequired();
            }
            if (!needsRefresh(account, now)) {
                return encryption.decryptWithAad(account.accessAad(), account.getAccessTokenEncrypted());
            }
            return refreshLocked(account, now);
        }
    }

    @Transactional(readOnly = true)
    public boolean isOwned(UUID ownerId, UUID accountId) {
        return ownerId != null && accountId != null && repository.existsByIdAndOwnerId(accountId, ownerId);
    }

    @Transactional(readOnly = true)
    public ConnectedAccount loadOwned(UUID ownerId, UUID accountId, OAuthProvider expectedProviderOrNull) {
        ConnectedAccount account = repository.findByIdAndOwnerId(accountId, ownerId)
                .orElseThrow(() -> new NonRetryableActionException(ACCOUNT_NOT_CONNECTED,
                        "Connected account was not found."));
        if (expectedProviderOrNull != null && account.getProvider() != expectedProviderOrNull) {
            throw new NonRetryableActionException(ACCOUNT_NOT_CONNECTED,
                    "Connected account belongs to a different provider.");
        }
        return account;
    }

    private boolean needsRefresh(ConnectedAccount account, Instant now) {
        return account.getAccessExpiresAt() != null
                && !account.getAccessExpiresAt().isAfter(now.plusSeconds(SKEW_SECONDS));
    }

    @Transactional
    String refreshLocked(ConnectedAccount account, Instant now) {
        String refreshToken = account.getRefreshTokenEncrypted() == null ? null
                : encryption.decryptWithAad(account.refreshAad(), account.getRefreshTokenEncrypted());
        if (refreshToken == null || refreshToken.isBlank()) {
            markExpired(account);
            throw reconnectRequired();
        }
        String refreshCipherAtClaim = account.getRefreshTokenEncrypted();
        Long versionAtClaim = account.getVersion();
        OAuthProviderClient.TokenResponse response;
        try {
            response = client.refresh(account.getProvider(), refreshToken);
        } catch (OAuthProviderException ex) {
            return handleRefreshFailure(account, ex);
        } catch (RetryableActionException ex) {
            throw new RetryableActionException(PROVIDER_UNAVAILABLE, "OAuth provider is temporarily unavailable.");
        } catch (NonRetryableActionException ex) {
            markExpired(account);
            throw reconnectRequired();
        }
        // Re-load under the (service-level) transaction to apply rotation onto current state.
        ConnectedAccount current = repository.findByIdAndOwnerId(account.getId(), account.getOwnerId())
                .orElseThrow(() -> new NonRetryableActionException(ACCOUNT_NOT_CONNECTED,
                        "Connected account was not found."));
        if (!Objects.equals(current.getRefreshTokenEncrypted(), refreshCipherAtClaim)
                || !Objects.equals(current.getVersion(), versionAtClaim)) {
            // Another refresher rotated first; prefer the freshly stored token if now valid.
            if (!needsRefresh(current, clock.instant()) && current.getStatus() == ConnectedAccount.Status.CONNECTED) {
                return encryption.decryptWithAad(current.accessAad(), current.getAccessTokenEncrypted());
            }
        }
        Instant refreshedAt = clock.instant();
        Instant expiresAt = response.expiresInSeconds() == null ? null
                : refreshedAt.plusSeconds(response.expiresInSeconds());
        String newAccess = encryption.encryptWithAad(current.accessAad(), response.accessToken());
        String newRefresh = response.refreshToken() == null ? null
                : encryption.encryptWithAad(current.refreshAad(), response.refreshToken());
        current.applyTokens(newAccess, newRefresh, response.tokenType(), response.scopes(), expiresAt, refreshedAt);
        repository.saveAndFlush(current);
        log.info("OAuth token refreshed accountId={} provider={}", current.getId(), current.getProvider());
        return response.accessToken();
    }

    private String handleRefreshFailure(ConnectedAccount account, OAuthProviderException ex) {
        switch (ex.kind()) {
            case INVALID_GRANT, AUTHORIZATION_FAILED -> {
                markExpired(account);
                throw reconnectRequired();
            }
            case RATE_LIMITED -> throw new RetryableActionException(PROVIDER_RATE_LIMITED,
                    "OAuth provider rate limited the request.");
            case TRANSIENT -> throw new RetryableActionException(PROVIDER_UNAVAILABLE,
                    "OAuth provider is temporarily unavailable.");
            case INVALID_CLIENT, REJECTED -> {
                log.warn("OAuth refresh rejected accountId={} provider={} kind={}",
                        account.getId(), account.getProvider(), ex.kind());
                throw new NonRetryableActionException("OAUTH_REFRESH_REJECTED",
                        "OAuth token refresh was rejected.");
            }
            default -> throw new RetryableActionException(PROVIDER_UNAVAILABLE,
                    "OAuth provider is temporarily unavailable.");
        }
    }

    @Transactional
    void markExpired(ConnectedAccount account) {
        ConnectedAccount current = repository.findById(account.getId()).orElse(account);
        current.markExpired();
        repository.saveAndFlush(current);
        log.info("Connected account marked expired accountId={} provider={}", account.getId(), account.getProvider());
    }

    private static NonRetryableActionException reconnectRequired() {
        return new NonRetryableActionException(ACCOUNT_RECONNECT_REQUIRED,
                "Connected account requires reconnection.");
    }
}
