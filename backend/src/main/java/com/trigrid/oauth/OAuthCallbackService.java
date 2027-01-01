package com.trigrid.oauth;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.port.AuditRecorderPort;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import java.util.Map;
import com.trigrid.integration.CredentialEncryptionService;
import java.time.Clock;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 8: handles the provider callback. State is the credential binding the
 * browser redirect to the initiating user; consumption is atomic, so replayed
 * or cross-user callbacks fail closed. Codes/tokens are never logged.
 */
@Slf4j
@Service
public class OAuthCallbackService {

    private final OAuthStateService stateService;
    private final OAuthProviderClient client;
    private final ConnectedAccountRepository repository;
    private final CredentialEncryptionService encryption;
    private final Clock clock;

    /** Phase 10: optional; stamps the initiating user's default organization on new accounts. */
    private OrganizationAccessPort organizationAccessPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    /** Phase 11: optional in unit tests (null = no audit recording). */
    private AuditRecorderPort auditRecorderPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAuditRecorderPort(AuditRecorderPort auditRecorderPort) {
        this.auditRecorderPort = auditRecorderPort;
    }

    public OAuthCallbackService(OAuthStateService stateService, OAuthProviderClient client,
                                ConnectedAccountRepository repository, CredentialEncryptionService encryption,
                                Clock clock) {
        this.stateService = stateService;
        this.client = client;
        this.repository = repository;
        this.encryption = encryption;
        this.clock = clock;
    }

    @Transactional
    public ConnectedAccount handleCallback(OAuthProvider provider, String code, String state) {
        if (code == null || code.isBlank()) {
            throw new TrigridException(ErrorCode.OAUTH_STATE_INVALID);
        }
        OAuthStateService.Consumed consumed = stateService.consume(state, provider);
        OAuthProviderClient.TokenResponse tokens;
        OAuthProviderClient.ExternalIdentity identity;
        try {
            tokens = client.exchangeCode(provider, code, consumed.codeVerifier(), consumed.redirectUri());
            identity = client.fetchIdentity(provider, tokens.accessToken());
        } catch (OAuthProviderException ex) {
            log.warn("OAuth callback exchange failed provider={} kind={}", provider, ex.kind());
            throw new TrigridException(ErrorCode.OAUTH_STATE_INVALID);
        } catch (RuntimeException ex) {
            log.warn("OAuth callback exchange failed provider={} errorType={}", provider, ex.getClass().getSimpleName());
            throw new TrigridException(ErrorCode.OAUTH_STATE_INVALID);
        }
        if (identity == null || identity.externalAccountId() == null || identity.externalAccountId().isBlank()) {
            throw new TrigridException(ErrorCode.OAUTH_STATE_INVALID);
        }
        Instant now = clock.instant();
        Instant expiresAt = tokens.expiresInSeconds() == null ? null : now.plusSeconds(tokens.expiresInSeconds());
        java.util.Optional<ConnectedAccount> existing = repository
                .findByOwnerIdAndProviderAndExternalAccountId(consumed.ownerId(), provider, identity.externalAccountId());
        boolean newlyConnected = existing.isEmpty();
        ConnectedAccount account = existing
                .orElseGet(() -> repository.saveAndFlush(new ConnectedAccount(
                        consumed.ownerId(), provider, identity.externalAccountId(), "")));
        String accessEnc = encryption.encryptWithAad(account.accessAad(), tokens.accessToken());
        String refreshEnc = tokens.refreshToken() == null ? null
                : encryption.encryptWithAad(account.refreshAad(), tokens.refreshToken());
        if (account.getOrganizationId() == null && organizationAccessPort != null) {
            organizationAccessPort.defaultOrganizationIdOf(consumed.ownerId())
                    .ifPresent(account::setOrganizationId);
        }
        account.updateIdentity(identity.externalTeamId(), identity.displayName(), identity.email());
        account.applyTokens(accessEnc, refreshEnc, tokens.tokenType(), tokens.scopes(), expiresAt, now);
        ConnectedAccount saved = repository.saveAndFlush(account);
        if (newlyConnected && auditRecorderPort != null) {
            // Never tokens/codes: provider + display name only. Reconnects of an
            // existing row intentionally emit no duplicate event.
            auditRecorderPort.record(AuditRecorderPort.AuditEventCommand.of(
                    consumed.ownerId(), saved.getOrganizationId(),
                    AuditActionType.CONNECTED_ACCOUNT_CONNECTED,
                    AuditResourceType.CONNECTED_ACCOUNT, saved.getId(),
                    identity.displayName() != null && !identity.displayName().isBlank()
                            ? identity.displayName() : provider.name())
                    .withMetadata(Map.of("provider", provider.name())));
        }
        log.info("OAuth connected provider={} accountId={} ownerId={}", provider, saved.getId(), consumed.ownerId());
        return saved;
    }
}
