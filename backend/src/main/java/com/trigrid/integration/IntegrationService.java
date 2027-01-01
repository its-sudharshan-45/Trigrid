package com.trigrid.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.port.AuditRecorderPort;
import com.trigrid.common.port.IntegrationOwnershipPort;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import com.trigrid.common.security.OrganizationContextHolder;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.common.port.IntegrationUsagePort;
import com.trigrid.common.port.OutboundHttpTestPort;
import com.trigrid.integration.IntegrationConfigValidator.ValidatedConfig;
import com.trigrid.integration.dto.CreateIntegrationRequest;
import com.trigrid.integration.dto.IntegrationResponse;
import com.trigrid.integration.dto.IntegrationTestResponse;
import com.trigrid.integration.dto.UpdateIntegrationRequest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner-scoped integration CRUD and runtime lookup for action handlers.
 *
 * <p>Secrets are write-only: create/update accept {@code secret}, store it in an
 * AES-256-GCM encrypted credential row, and responses expose only
 * {@code hasSecret}. Cross-owner access returns {@code 404 INTEGRATION_NOT_FOUND}.</p>
 */
@Slf4j
@Service
public class IntegrationService implements IntegrationOwnershipPort {

    public static final int MAX_NAME_LENGTH = 120;

    private static final int TEST_TIMEOUT_MS = 5_000;

    private final IntegrationRepository integrationRepository;
    private final CredentialRepository credentialRepository;
    private final CredentialService credentialService;
    private final IntegrationUsagePort usagePort;
    private final OutboundHttpTestPort testPort;
    private final IntegrationRequestRecorder recorder;
    private final Map<String, IntegrationAuthenticator> authenticators;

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

    private void recordIntegrationAudit(
            UUID actorId, UUID organizationId, UUID integrationId, String name,
            AuditActionType action, Map<String, Object> metadata) {
        if (auditRecorderPort != null) {
            auditRecorderPort.record(AuditRecorderPort.AuditEventCommand.of(
                    actorId, organizationId, action, AuditResourceType.INTEGRATION, integrationId, name)
                    .withMetadata(metadata));
        }
    }

    public IntegrationService(
            IntegrationRepository integrationRepository,
            CredentialRepository credentialRepository,
            CredentialService credentialService) {
        this(integrationRepository, credentialRepository, credentialService, null, null, null, List.of());
    }

    @Autowired
    public IntegrationService(
            IntegrationRepository integrationRepository,
            CredentialRepository credentialRepository,
            CredentialService credentialService,
            IntegrationUsagePort usagePort,
            OutboundHttpTestPort testPort,
            IntegrationRequestRecorder recorder,
            List<IntegrationAuthenticator> authenticators) {
        this.integrationRepository = Objects.requireNonNull(integrationRepository, "integrationRepository");
        this.credentialRepository = Objects.requireNonNull(credentialRepository, "credentialRepository");
        this.credentialService = Objects.requireNonNull(credentialService, "credentialService");
        this.usagePort = usagePort;
        this.testPort = testPort;
        this.recorder = recorder;
        Map<String, IntegrationAuthenticator> byType = new java.util.HashMap<>();
        if (authenticators != null) {
            authenticators.forEach(a -> byType.put(a.authType(), a));
        }
        this.authenticators = Map.copyOf(byType);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isOwnedBy(UUID integrationId, UUID ownerId) {
        if (integrationId == null || ownerId == null) {
            return false;
        }
        if (integrationRepository.existsByIdAndOwnerId(integrationId, ownerId)) {
            return true;
        }
        if (organizationAccessPort == null) {
            return false;
        }
        return integrationRepository.findById(integrationId)
                .map(i -> i.getOrganizationId() != null
                        && organizationAccessPort.canRead(ownerId, i.getOrganizationId(), i.getOwnerId()))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public List<IntegrationResponse> list(UUID ownerId) {
        if (organizationAccessPort == null) {
            return integrationRepository.findByOwnerIdOrderByCreatedAtDesc(ownerId).stream()
                    .map(this::toResponse)
                    .toList();
        }
        java.util.Optional<UUID> activeOrg = organizationAccessPort.resolveOrganizationWithPermission(
                ownerId, OrganizationContextHolder.get(), OrganizationPermission.READ_INTEGRATIONS);
        java.util.Map<UUID, Integration> byId = new java.util.LinkedHashMap<>();
        integrationRepository.findByOwnerIdOrderByCreatedAtDesc(ownerId).forEach(i -> byId.put(i.getId(), i));
        java.util.Set<UUID> orgIds = organizationAccessPort.organizationIdsOf(ownerId);
        if (!orgIds.isEmpty()) {
            integrationRepository.findByOrganizationIdInOrderByCreatedAtDesc(orgIds)
                    .forEach(i -> byId.put(i.getId(), i));
        }
        return byId.values().stream()
                .filter(i -> activeOrg.isEmpty()
                        || i.getOrganizationId() == null && i.getOwnerId().equals(ownerId)
                        || activeOrg.get().equals(i.getOrganizationId()))
                .sorted(java.util.Comparator.comparing(
                        Integration::getCreatedAt,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public IntegrationResponse get(UUID ownerId, UUID integrationId) {
        return toResponse(loadAccessible(ownerId, integrationId, OrganizationPermission.READ_INTEGRATIONS));
    }

    @Transactional
    public IntegrationResponse create(UUID ownerId, CreateIntegrationRequest request) {
        Objects.requireNonNull(request, "request");
        String name = validateName(request.name());
        ValidatedConfig validated = IntegrationConfigValidator.validate(request.type(), request.config());
        String secret = validateSecret(request.secret(), validated.credentialType() != null);
        if (integrationRepository.existsByOwnerIdAndNameIgnoreCase(ownerId, name)) {
            throw new TrigridException(ErrorCode.INTEGRATION_NAME_TAKEN);
        }
        java.util.UUID organizationId = resolveOrganizationForWrite(ownerId).orElse(null);
        Credential credential = null;
        if (validated.credentialType() != null) {
            credential = credentialService.create(ownerId, organizationId, validated.credentialType(), secret);
        }
        Integration integration = new Integration(
                ownerId,
                organizationId,
                name,
                request.type(),
                validated.config(),
                credential == null ? null : credential.getId());
        Integration saved;
        try {
            saved = integrationRepository.saveAndFlush(integration);
        } catch (DataIntegrityViolationException ex) {
            log.warn("Integration creation conflict ownerId={}", ownerId);
            throw new TrigridException(
                    ErrorCode.INTEGRATION_NAME_TAKEN, ErrorCode.INTEGRATION_NAME_TAKEN.defaultMessage(), ex);
        }
        recordIntegrationAudit(ownerId, saved.getOrganizationId(), saved.getId(), saved.getName(),
                AuditActionType.INTEGRATION_CREATED, Map.of("type", saved.getType().name()));
        log.info("Integration created integrationId={} ownerId={} type={}", saved.getId(), ownerId, saved.getType());
        return toResponse(saved);
    }

    @Transactional
    public IntegrationResponse update(UUID ownerId, UUID integrationId, UpdateIntegrationRequest request) {
        Objects.requireNonNull(request, "request");
        Integration integration = loadAccessible(ownerId, integrationId, OrganizationPermission.MANAGE_INTEGRATIONS);
        String name = validateName(request.name());
        ValidatedConfig validated = IntegrationConfigValidator.validate(request.type(), request.config());
        String secret = validateSecret(
                request.secret(),
                validated.credentialType() != null && integration.getCredentialId() == null);
        if (integrationRepository.existsByOwnerIdAndNameIgnoreCaseAndIdNot(ownerId, name, integrationId)) {
            throw new TrigridException(ErrorCode.INTEGRATION_NAME_TAKEN);
        }
        UUID credentialId = integration.getCredentialId();
        if (validated.credentialType() == null) {
            if (credentialId != null) {
                Credential stale = credentialRepository.findById(credentialId).orElse(null);
                if (stale != null) {
                    credentialService.delete(stale);
                }
            }
            credentialId = null;
        } else if (credentialId == null) {
            Credential created = credentialService.create(
                    integration.getOwnerId(), integration.getOrganizationId(), validated.credentialType(), secret);
            credentialId = created.getId();
        } else {
            Credential existing = credentialRepository.findById(credentialId)
                    .orElseThrow(() -> new IllegalStateException("Integration credential is missing."));
            credentialService.update(existing, validated.credentialType(), secret);
        }
        integration.updateDetails(name, request.type(), validated.config(), credentialId);
        Integration saved;
        try {
            saved = integrationRepository.saveAndFlush(integration);
        } catch (DataIntegrityViolationException ex) {
            log.warn("Integration update conflict integrationId={} ownerId={}", integrationId, ownerId);
            throw new TrigridException(
                    ErrorCode.INTEGRATION_NAME_TAKEN, ErrorCode.INTEGRATION_NAME_TAKEN.defaultMessage(), ex);
        }
        recordIntegrationAudit(ownerId, saved.getOrganizationId(), saved.getId(), saved.getName(),
                AuditActionType.INTEGRATION_CONFIGURATION_UPDATED,
                Map.of("type", saved.getType().name(), "credentialChanged", saved.getCredentialId() != null));
        log.info("Integration updated integrationId={} ownerId={}", integrationId, ownerId);
        return toResponse(saved);
    }

    @Transactional
    public IntegrationResponse activate(UUID ownerId, UUID integrationId) {
        Integration integration = loadAccessible(ownerId, integrationId, OrganizationPermission.MANAGE_INTEGRATIONS);
        integration.updateStatus(IntegrationStatus.ACTIVE);
        Integration saved = integrationRepository.saveAndFlush(integration);
        recordIntegrationAudit(ownerId, saved.getOrganizationId(), saved.getId(), saved.getName(),
                AuditActionType.INTEGRATION_ACTIVATED, Map.of("type", saved.getType().name()));
        log.info("Integration activated integrationId={} ownerId={}", integrationId, ownerId);
        return toResponse(saved);
    }

    @Transactional
    public IntegrationResponse deactivate(UUID ownerId, UUID integrationId) {
        Integration integration = loadAccessible(ownerId, integrationId, OrganizationPermission.MANAGE_INTEGRATIONS);
        integration.updateStatus(IntegrationStatus.DISABLED);
        Integration saved = integrationRepository.saveAndFlush(integration);
        recordIntegrationAudit(ownerId, saved.getOrganizationId(), saved.getId(), saved.getName(),
                AuditActionType.INTEGRATION_DEACTIVATED, Map.of("type", saved.getType().name()));
        log.info("Integration deactivated integrationId={} ownerId={}", integrationId, ownerId);
        return toResponse(saved);
    }

    /**
     * Phase 7: connectivity test. HTTP_API issues a guarded GET to the base
     * URL (through the SSRF-safe transport port); SMTP probes host:port with
     * a TCP connect (no mail is sent). Never exposes secrets or bodies.
     */
    @Transactional
    public IntegrationTestResponse test(UUID ownerId, UUID integrationId) {
        Integration integration = loadAccessible(ownerId, integrationId, OrganizationPermission.MANAGE_INTEGRATIONS);
        Instant now = Instant.now();
        OutboundHttpTestPort.TestResult result;
        String url = null;
        String method = "GET";
        try {
            if (integration.getType() == IntegrationType.SMTP) {
                String host = textOrNull(integration.getConfig().get("host"));
                long port = integration.getConfig().get("port").asLong();
                url = host + ":" + port;
                method = null;
                result = testSmtp(host, (int) port);
            } else {
                JsonNode config = integration.getConfig();
                url = textOrNull(config.get("baseUrl"));
                if (url == null) {
                    throw new IllegalStateException("Integration base URL is missing.");
                }
                Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                applyAuthForTest(ownerId, integration, headers);
                if (testPort == null) {
                    throw new IllegalStateException("HTTP test transport is not available.");
                }
                result = testPort.testGet(url, headers, TEST_TIMEOUT_MS);
            }
        } catch (RuntimeException ex) {
            result = new OutboundHttpTestPort.TestResult(
                    false, null, 0L, "INTEGRATION_TEST_FAILED");
        }
        integration.markTested(now);
        if (integration.getStatus() != IntegrationStatus.DISABLED) {
            integration.updateStatus(result.ok() ? IntegrationStatus.ACTIVE : IntegrationStatus.ERROR);
        }
        integrationRepository.saveAndFlush(integration);
        if (recorder != null) {
            recorder.record(new IntegrationRequestRecord(
                    ownerId, IntegrationRequestRecord.OUTBOUND, IntegrationRequestRecord.KIND_INTEGRATION_TEST,
                    null, null, null, integrationId, method, url, result.statusCode(), result.ok(), false,
                    result.ok() ? null : result.errorCode(),
                    result.ok() ? null : "Integration test failed.", null, result.latencyMs(), 1, null));
        }
        log.info("Integration tested integrationId={} ownerId={} ok={} statusCode={}",
                integrationId, ownerId, result.ok(), result.statusCode());
        return new IntegrationTestResponse(
                integrationId, result.ok(), result.statusCode(), result.latencyMs(), result.errorCode(), now);
    }

    private OutboundHttpTestPort.TestResult testSmtp(String host, int port) {
        long started = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), TEST_TIMEOUT_MS);
            long latency = (System.nanoTime() - started) / 1_000_000;
            return new OutboundHttpTestPort.TestResult(true, null, latency, null);
        } catch (IOException ex) {
            long latency = (System.nanoTime() - started) / 1_000_000;
            return new OutboundHttpTestPort.TestResult(false, null, latency, "SMTP_UNAVAILABLE");
        }
    }

    private void applyAuthForTest(UUID ownerId, Integration integration, Map<String, String> headers) {
        JsonNode config = integration.getConfig();
        String authType = textOrDefault(config.get("authType"), "BEARER");
        if ("NONE".equals(authType)) {
            return;
        }
        if (integration.getCredentialId() == null) {
            throw new IllegalStateException("Integration has no stored credential.");
        }
        IntegrationAuthenticator authenticator = authenticators.get(authType);
        if (authenticator == null) {
            throw new IllegalStateException("Unsupported auth type.");
        }
        String header = textOrDefault(config.get("apiKeyHeader"), "X-API-Key");
        authenticator.apply(
                () -> credentialService.decrypt(integration.getOwnerId(), integration.getCredentialId()), header, headers);
    }

    @Transactional
    public void delete(UUID ownerId, UUID integrationId) {
        if (usagePort != null && usagePort.isUsedByActiveWorkflow(integrationId, ownerId)) {
            throw new TrigridException(ErrorCode.INTEGRATION_IN_USE);
        }
        Integration integration = loadAccessible(ownerId, integrationId, OrganizationPermission.MANAGE_INTEGRATIONS);
        UUID credentialId = integration.getCredentialId();
        String deletedName = integration.getName();
        UUID deletedOrganizationId = integration.getOrganizationId();
        String deletedType = integration.getType() == null ? "" : integration.getType().name();
        integrationRepository.delete(integration);
        integrationRepository.flush();
        if (credentialId != null) {
            credentialRepository.findById(credentialId).ifPresent(credentialService::delete);
        }
        recordIntegrationAudit(ownerId, deletedOrganizationId, integrationId, deletedName,
                AuditActionType.INTEGRATION_DELETED, Map.of("type", deletedType));
        log.info("Integration deleted integrationId={} ownerId={}", integrationId, ownerId);
    }

    /** Runtime lookup used by action handlers; returns empty for unknown/cross-owner IDs. */
    @Transactional(readOnly = true)
    public Optional<ActionIntegration> findForAction(UUID ownerId, UUID integrationId) {
        if (ownerId == null || integrationId == null) {
            return Optional.empty();
        }
        return integrationRepository
                .findByIdAndOwnerId(integrationId, ownerId)
                .map(integration -> new ActionIntegration(
                        integration.getId(),
                        integration.getType(),
                        integration.getConfig(),
                        integration.getStatus(),
                        integration.getCredentialId()));
    }

    /**
     * Decrypts a credential owned by the caller. Callers must only invoke this
     * immediately before an outbound call and must never log the returned value.
     */
    @Transactional(readOnly = true)
    public String decryptCredential(UUID ownerId, UUID credentialId) {
        return credentialService.decrypt(ownerId, credentialId);
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String text = node.asText().trim();
        return text.isEmpty() ? null : text;
    }

    private static String textOrDefault(JsonNode node, String fallback) {
        String text = textOrNull(node);
        return text == null ? fallback : text;
    }

    private java.util.Optional<UUID> resolveOrganizationForWrite(UUID userId) {
        if (organizationAccessPort == null) {
            return java.util.Optional.empty();
        }
        return organizationAccessPort.resolveOrganizationWithPermission(
                userId, OrganizationContextHolder.get(), OrganizationPermission.MANAGE_INTEGRATIONS);
    }

    private Integration loadAccessible(UUID actorId, UUID integrationId, OrganizationPermission permission) {
        if (organizationAccessPort == null) {
            return loadOwned(actorId, integrationId);
        }
        Integration integration = integrationRepository.findById(integrationId)
                .orElseThrow(() -> new TrigridException(ErrorCode.INTEGRATION_NOT_FOUND));
        if (integration.getOrganizationId() == null) {
            if (!actorId.equals(integration.getOwnerId())) {
                throw new TrigridException(ErrorCode.INTEGRATION_NOT_FOUND);
            }
            return integration;
        }
        if (!organizationAccessPort.isMember(actorId, integration.getOrganizationId())) {
            throw new TrigridException(ErrorCode.INTEGRATION_NOT_FOUND);
        }
        organizationAccessPort.requirePermission(
                actorId, integration.getOrganizationId(), integration.getOwnerId(), permission);
        return integration;
    }

    private Integration loadOwned(UUID ownerId, UUID integrationId) {
        return integrationRepository
                .findByIdAndOwnerId(integrationId, ownerId)
                .orElseThrow(() -> new TrigridException(ErrorCode.INTEGRATION_NOT_FOUND));
    }

    private static String validateName(String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            throw new ValidationException(List.of(new FieldViolation(
                    "name", "must be between 1 and " + MAX_NAME_LENGTH + " characters")));
        }
        return name;
    }

    private static String validateSecret(String rawSecret, boolean required) {
        List<FieldViolation> violations = new ArrayList<>();
        if (rawSecret == null) {
            if (required) {
                violations.add(new FieldViolation("secret", "is required for this integration type"));
            }
            if (!violations.isEmpty()) {
                throw new ValidationException(violations);
            }
            return null;
        }
        if (rawSecret.isBlank()) {
            violations.add(new FieldViolation("secret", "must not be blank"));
        } else if (rawSecret.length() > CredentialService.MAX_SECRET_LENGTH) {
            violations.add(new FieldViolation(
                    "secret", "must be at most " + CredentialService.MAX_SECRET_LENGTH + " characters"));
        }
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }
        return rawSecret;
    }

    private IntegrationResponse toResponse(Integration integration) {
        boolean hasSecret = integration.getCredentialId() != null
                && credentialRepository
                        .findByIdAndOwnerId(integration.getCredentialId(), integration.getOwnerId())
                        .isPresent();
        JsonNode safeConfig = integration.getConfig();
        return new IntegrationResponse(
                integration.getId(),
                integration.getName(),
                integration.getType(),
                safeConfig,
                hasSecret,
                integration.getStatus(),
                integration.getLastTestedAt(),
                integration.getCreatedAt(),
                integration.getUpdatedAt());
    }
}
