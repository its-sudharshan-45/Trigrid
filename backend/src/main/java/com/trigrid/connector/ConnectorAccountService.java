package com.trigrid.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.port.ConnectedAccountOwnershipPort;
import com.trigrid.common.port.ConnectedAccountUsagePort;
import com.trigrid.connector.dto.ConnectedAccountResponse;
import com.trigrid.integration.CredentialEncryptionService;
import com.trigrid.oauth.ConnectedAccount;
import com.trigrid.oauth.ConnectedAccountRepository;
import com.trigrid.oauth.OAuthProvider;
import com.trigrid.oauth.OAuthProviderClient;
import com.trigrid.oauth.OAuthTokenService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 8: owner-scoped connected-account management (list/get/test/disconnect,
 * editor resource listing). Implements {@link ConnectedAccountOwnershipPort}
 * for workflow validation.
 */
@Slf4j
@Service
public class ConnectorAccountService implements ConnectedAccountOwnershipPort {

    private final ConnectedAccountRepository repository;
    private final OAuthTokenService tokenService;
    private final OAuthProviderClient client;
    private final CredentialEncryptionService encryption;
    private final ConnectorRegistry connectorRegistry;
    private final ConnectedAccountUsagePort usagePort;
    private final ObjectMapper objectMapper;

    @Autowired
    public ConnectorAccountService(ConnectedAccountRepository repository, OAuthTokenService tokenService,
                                   OAuthProviderClient client, CredentialEncryptionService encryption,
                                   ConnectorRegistry connectorRegistry,
                                   ObjectProvider<ConnectedAccountUsagePort> usagePortProvider,
                                   ObjectMapper objectMapper) {
        this(repository, tokenService, client, encryption, connectorRegistry,
                usagePortProvider.getIfAvailable(), objectMapper);
    }

    ConnectorAccountService(ConnectedAccountRepository repository, OAuthTokenService tokenService,
                            OAuthProviderClient client, CredentialEncryptionService encryption,
                            ConnectorRegistry connectorRegistry, ConnectedAccountUsagePort usagePort,
                            ObjectMapper objectMapper) {
        this.repository = Objects.requireNonNull(repository);
        this.tokenService = Objects.requireNonNull(tokenService);
        this.client = Objects.requireNonNull(client);
        this.encryption = Objects.requireNonNull(encryption);
        this.connectorRegistry = Objects.requireNonNull(connectorRegistry);
        this.usagePort = usagePort;
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isOwnedBy(UUID connectedAccountId, UUID ownerId) {
        return connectedAccountId != null && ownerId != null
                && repository.existsByIdAndOwnerId(connectedAccountId, ownerId);
    }

    @Transactional(readOnly = true)
    public List<ConnectedAccountResponse> list(UUID ownerId) {
        return repository.findByOwnerIdOrderByCreatedAtDesc(ownerId).stream()
                .map(ConnectedAccountResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<ConnectedAccountResponse> list(UUID ownerId, OAuthProvider provider) {
        return repository.findByOwnerIdAndProviderOrderByCreatedAtDesc(ownerId, provider).stream()
                .map(ConnectedAccountResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public long countByProvider(UUID ownerId, OAuthProvider provider) {
        return repository.findByOwnerIdAndProviderOrderByCreatedAtDesc(ownerId, provider).size();
    }

    @Transactional(readOnly = true)
    public ConnectedAccountResponse get(UUID ownerId, UUID accountId) {
        return ConnectedAccountResponse.from(loadOwned(ownerId, accountId));
    }

    /** Connectivity test: ensures a valid token (refreshing if needed) and fetches identity. */
    @Transactional(readOnly = true)
    public ConnectedAccountResponse test(UUID ownerId, UUID accountId) {
        ConnectedAccount account = loadOwned(ownerId, accountId);
        String token = tokenService.getValidAccessToken(ownerId, accountId, account.getProvider());
        try {
            client.fetchIdentity(account.getProvider(), token);
        } catch (RuntimeException ex) {
            throw new RetryableActionException("PROVIDER_UNAVAILABLE", "Provider identity check failed.");
        }
        return ConnectedAccountResponse.from(account);
    }

    /** Editor resource listing via the connector's read operations. */
    public Map<String, Object> listResources(UUID ownerId, UUID accountId, String kind) {
        ConnectedAccount account = tokenService.loadOwned(ownerId, accountId, null);
        ApplicationConnector connector = connectorRegistry.find(account.getProvider())
                .orElseThrow(() -> new TrigridException(ErrorCode.OAUTH_PROVIDER_NOT_FOUND));
        String accessToken = tokenService.getValidAccessToken(ownerId, accountId, account.getProvider());
        ObjectNode config = objectMapper.createObjectNode();
        String operation = switch (account.getProvider()) {
            case GOOGLE -> "LIST_SPREADSHEETS";
            case SLACK -> "LIST_CHANNELS";
            case GITHUB -> "LIST_REPOSITORIES";
        };
        config.put("operation", operation);
        if (kind != null && !kind.isBlank()) config.put("kind", kind);
        ApplicationConnector.ConnectorContext ctx = new ApplicationConnector.ConnectorContext(
                ownerId, accountId, account.getProvider(), "resources:" + accountId, null, null, accessToken);
        ApplicationConnector.ConnectorResult result = connector.execute(ctx, config);
        return result.output() == null ? Map.of() : result.output();
    }

    @Transactional
    public void disconnect(UUID ownerId, UUID accountId) {
        if (usagePort != null && usagePort.isUsedByActiveWorkflow(accountId, ownerId)) {
            throw new TrigridException(ErrorCode.ACCOUNT_IN_USE);
        }
        ConnectedAccount account = loadOwned(ownerId, accountId);
        // Best-effort provider revocation; local deletion proceeds regardless.
        try {
            String token = account.getAccessTokenEncrypted() == null ? null
                    : encryption.decryptWithAad(account.accessAad(), account.getAccessTokenEncrypted());
            if (token != null) client.revoke(account.getProvider(), token);
        } catch (RuntimeException ex) {
            log.warn("OAuth revoke on disconnect failed accountId={} errorType={}",
                    accountId, ex.getClass().getSimpleName());
        }
        repository.delete(account);
        repository.flush();
        log.info("Connected account disconnected accountId={} ownerId={} provider={}",
                accountId, ownerId, account.getProvider());
    }

    @Transactional(readOnly = true)
    public ConnectedAccount loadOwned(UUID ownerId, UUID accountId) {
        return repository.findByIdAndOwnerId(accountId, ownerId)
                .orElseThrow(() -> new TrigridException(ErrorCode.ACCOUNT_NOT_FOUND));
    }

    /** Non-retryable helper for handlers/tests that prefer typed exceptions. */
    static NonRetryableActionException notConnected() {
        return new NonRetryableActionException(OAuthTokenService.ACCOUNT_NOT_CONNECTED,
                "Connected account was not found.");
    }
}
