package com.trigrid.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.port.AuditRecorderPort;
import com.trigrid.common.port.ConnectedAccountOwnershipPort;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import com.trigrid.common.security.OrganizationContextHolder;
import com.trigrid.common.security.OrganizationPermission;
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

    /** Phase 10: optional in unit tests (null = legacy owner-only behavior). */
    private OrganizationAccessPort organizationAccessPort;

    @Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    /** Phase 11: optional in unit tests (null = no audit recording). */
    private AuditRecorderPort auditRecorderPort;

    @Autowired(required = false)
    public void setAuditRecorderPort(AuditRecorderPort auditRecorderPort) {
        this.auditRecorderPort = auditRecorderPort;
    }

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
        if (connectedAccountId == null || ownerId == null) {
            return false;
        }
        if (repository.existsByIdAndOwnerId(connectedAccountId, ownerId)) {
            return true;
        }
        if (organizationAccessPort == null) {
            return false;
        }
        return repository.findById(connectedAccountId)
                .map(a -> a.getOrganizationId() != null
                        && organizationAccessPort.canRead(ownerId, a.getOrganizationId(), a.getOwnerId()))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public List<ConnectedAccountResponse> list(UUID ownerId) {
        return accessibleAccounts(ownerId, null).stream()
                .map(ConnectedAccountResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<ConnectedAccountResponse> list(UUID ownerId, OAuthProvider provider) {
        return accessibleAccounts(ownerId, provider).stream()
                .map(ConnectedAccountResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public long countByProvider(UUID ownerId, OAuthProvider provider) {
        return accessibleAccounts(ownerId, provider).size();
    }

    private List<ConnectedAccount> accessibleAccounts(UUID actorId, OAuthProvider provider) {
        java.util.List<ConnectedAccount> owned = provider == null
                ? repository.findByOwnerIdOrderByCreatedAtDesc(actorId)
                : repository.findByOwnerIdAndProviderOrderByCreatedAtDesc(actorId, provider);
        if (organizationAccessPort == null) {
            return owned;
        }
        java.util.Optional<UUID> activeOrg = organizationAccessPort.resolveOrganizationWithPermission(
                actorId, OrganizationContextHolder.get(), OrganizationPermission.READ_CONNECTED_ACCOUNTS);
        java.util.Map<UUID, ConnectedAccount> byId = new java.util.LinkedHashMap<>();
        owned.forEach(a -> byId.put(a.getId(), a));
        java.util.Set<UUID> orgIds = organizationAccessPort.organizationIdsOf(actorId);
        if (!orgIds.isEmpty()) {
            java.util.List<ConnectedAccount> orgAccounts = provider == null
                    ? repository.findByOrganizationIdInOrderByCreatedAtDesc(orgIds)
                    : repository.findByOrganizationIdInAndProviderOrderByCreatedAtDesc(orgIds, provider);
            orgAccounts.forEach(a -> byId.put(a.getId(), a));
        }
        return byId.values().stream()
                .filter(a -> activeOrg.isEmpty()
                        || a.getOrganizationId() == null && a.getOwnerId().equals(actorId)
                        || activeOrg.get().equals(a.getOrganizationId()))
                .sorted(java.util.Comparator.comparing(
                        ConnectedAccount::getCreatedAt,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .toList();
    }

    @Transactional(readOnly = true)
    public ConnectedAccountResponse get(UUID ownerId, UUID accountId) {
        return ConnectedAccountResponse.from(loadAccessible(ownerId, accountId, OrganizationPermission.READ_CONNECTED_ACCOUNTS));
    }

    /** Connectivity test: ensures a valid token (refreshing if needed) and fetches identity. */
    @Transactional(readOnly = true)
    public ConnectedAccountResponse test(UUID ownerId, UUID accountId) {
        ConnectedAccount account = loadAccessible(ownerId, accountId, OrganizationPermission.MANAGE_CONNECTED_ACCOUNTS);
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
        ConnectedAccount accessible = loadAccessible(ownerId, accountId, OrganizationPermission.READ_CONNECTED_ACCOUNTS);
        UUID tokenOwnerId = accessible.getOwnerId();
        ConnectedAccount account = tokenService.loadOwned(tokenOwnerId, accountId, null);
        ApplicationConnector connector = connectorRegistry.find(account.getProvider())
                .orElseThrow(() -> new TrigridException(ErrorCode.OAUTH_PROVIDER_NOT_FOUND));
        String accessToken = tokenService.getValidAccessToken(tokenOwnerId, accountId, account.getProvider());
        ObjectNode config = objectMapper.createObjectNode();
        String operation = switch (account.getProvider()) {
            case GOOGLE -> "LIST_SPREADSHEETS";
            case SLACK -> "LIST_CHANNELS";
            case GITHUB -> "LIST_REPOSITORIES";
        };
        config.put("operation", operation);
        if (kind != null && !kind.isBlank()) config.put("kind", kind);
        ApplicationConnector.ConnectorContext ctx = new ApplicationConnector.ConnectorContext(
                tokenOwnerId, accountId, account.getProvider(), "resources:" + accountId, null, null, accessToken);
        ApplicationConnector.ConnectorResult result = connector.execute(ctx, config);
        return result.output() == null ? Map.of() : result.output();
    }

    @Transactional
    public void disconnect(UUID ownerId, UUID accountId) {
        ConnectedAccount account = loadAccessible(ownerId, accountId, OrganizationPermission.MANAGE_CONNECTED_ACCOUNTS);
        if (usagePort != null && usagePort.isUsedByActiveWorkflow(accountId, account.getOwnerId())) {
            throw new TrigridException(ErrorCode.ACCOUNT_IN_USE);
        }
        // Best-effort provider revocation; local deletion proceeds regardless.
        try {
            String token = account.getAccessTokenEncrypted() == null ? null
                    : encryption.decryptWithAad(account.accessAad(), account.getAccessTokenEncrypted());
            if (token != null) client.revoke(account.getProvider(), token);
        } catch (RuntimeException ex) {
            log.warn("OAuth revoke on disconnect failed accountId={} errorType={}",
                    accountId, ex.getClass().getSimpleName());
        }
        String displayName = account.getDisplayName();
        UUID organizationId = account.getOrganizationId();
        OAuthProvider provider = account.getProvider();
        repository.delete(account);
        repository.flush();
        if (auditRecorderPort != null) {
            auditRecorderPort.record(AuditRecorderPort.AuditEventCommand.of(
                    ownerId, organizationId, AuditActionType.CONNECTED_ACCOUNT_DISCONNECTED,
                    AuditResourceType.CONNECTED_ACCOUNT, accountId,
                    displayName != null && !displayName.isBlank() ? displayName
                            : provider == null ? null : provider.name())
                    .withMetadata(Map.of("provider", provider == null ? "" : provider.name())));
        }
        log.info("Connected account disconnected accountId={} ownerId={} provider={}",
                accountId, ownerId, account.getProvider());
    }

    @Transactional(readOnly = true)
    public ConnectedAccount loadAccessible(UUID actorId, UUID accountId, OrganizationPermission permission) {
        if (organizationAccessPort == null) {
            return loadOwned(actorId, accountId);
        }
        ConnectedAccount account = repository.findById(accountId)
                .orElseThrow(() -> new TrigridException(ErrorCode.ACCOUNT_NOT_FOUND));
        if (account.getOrganizationId() == null) {
            if (!actorId.equals(account.getOwnerId())) {
                throw new TrigridException(ErrorCode.ACCOUNT_NOT_FOUND);
            }
            return account;
        }
        if (!organizationAccessPort.isMember(actorId, account.getOrganizationId())) {
            throw new TrigridException(ErrorCode.ACCOUNT_NOT_FOUND);
        }
        organizationAccessPort.requirePermission(
                actorId, account.getOrganizationId(), account.getOwnerId(), permission);
        return account;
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
