package com.trigrid.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.audit.dto.AuditDtos;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.port.AuditRecorderPort;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.common.util.SensitiveJsonMasker;
import com.trigrid.user.User;
import com.trigrid.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 11: centralized audit recording and organization activity reads.
 *
 * <p>Recording: {@link #record} participates in the caller's transaction
 * (call after the mutation is flushed); {@link #recordDenied} uses
 * {@code REQUIRES_NEW} + best-effort swallowing so denial events survive the
 * caller's rollback and never mask the original error. Everything persisted
 * is masked with {@link SensitiveJsonMasker} and truncated.</p>
 *
 * <p>Reads require {@link OrganizationPermission#VIEW_AUDIT_LOG}
 * (OWNER/ADMIN) on the organization named in the path: non-members get
 * {@code ORGANIZATION_NOT_FOUND} (existence hiding), members without the
 * permission get {@code ACCESS_DENIED}. Records are append-only; no
 * update/delete is offered anywhere.</p>
 */
@Slf4j
@Service
public class AuditService implements AuditRecorderPort {

    public static final int MAX_PAGE_SIZE = 100;
    static final int MAX_METADATA_CHARS = 8192;
    static final int MAX_DESCRIPTION_CHARS = 500;
    static final int MAX_NAME_CHARS = 255;
    static final int MAX_REQUEST_ID_CHARS = 64;

    private final AuditLogRepository repository;
    private final UserRepository userRepository;
    private final SensitiveJsonMasker masker;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /**
     * Phase 10 port, resolved lazily (null = fail closed on reads). A plain
     * setter/constructor injection here would create a bean cycle:
     * {@code OrganizationService} setter-injects {@code AuditRecorderPort}
     * while this service needs {@code OrganizationAccessPort} for reads.
     */
    private OrganizationAccessPort organizationAccessPort;
    private org.springframework.beans.factory.ObjectProvider<OrganizationAccessPort>
            organizationAccessProvider;

    /**
     * Test/manual override only. Deliberately NOT {@code @Autowired}: an
     * autowired setter here recreates the OrganizationService cycle; Spring
     * wiring uses the lazy {@link org.springframework.beans.factory.ObjectProvider} instead.
     */
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    @Autowired
    public AuditService(
            AuditLogRepository repository,
            UserRepository userRepository,
            SensitiveJsonMasker masker,
            ObjectMapper objectMapper,
            Clock clock,
            org.springframework.beans.factory.ObjectProvider<OrganizationAccessPort> organizationAccessProvider) {
        this(repository, userRepository, masker, objectMapper, clock);
        this.organizationAccessProvider = organizationAccessProvider;
    }

    public AuditService(
            AuditLogRepository repository,
            UserRepository userRepository,
            SensitiveJsonMasker masker,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository");
        this.masker = Objects.requireNonNull(masker, "masker");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.organizationAccessProvider = null;
    }

    private OrganizationAccessPort organizationAccessPort() {
        if (organizationAccessPort != null) {
            return organizationAccessPort;
        }
        return organizationAccessProvider == null ? null : organizationAccessProvider.getIfAvailable();
    }

    // ---------- recording ----------

    @Override
    @Transactional
    public void record(AuditEventCommand command) {
        AuditLog event = build(command);
        if (event != null) {
            repository.saveAndFlush(event);
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDenied(AuditEventCommand command) {
        try {
            AuditLog event = build(command);
            if (event != null) {
                repository.saveAndFlush(event);
            }
        } catch (RuntimeException ex) {
            // Best-effort: a failed denial record never masks the original denial.
            log.warn("Failed to record audit denial action={} organizationId={} actorId={} errorType={}",
                    command == null ? null : command.actionType(),
                    command == null ? null : command.organizationId(),
                    command == null ? null : command.actorId(),
                    ex.getClass().getSimpleName());
        }
    }

    private AuditLog build(AuditEventCommand command) {
        if (command == null || command.actionType() == null || command.resourceType() == null) {
            return null;
        }
        String actorEmail = null;
        String actorDisplayName = null;
        if (command.actorId() != null) {
            User actor = userRepository.findById(command.actorId()).orElse(null);
            if (actor != null) {
                actorEmail = truncate(maskText(actor.getEmail()), MAX_NAME_CHARS);
                actorDisplayName = truncate(maskText(actor.getFullName()), MAX_NAME_CHARS);
            }
        }
        String resourceName = truncate(maskText(command.resourceName()), MAX_NAME_CHARS);
        String description = truncate(
                maskText(AuditDescriptions.describe(command.actionType(), command.resourceType(), resourceName)),
                MAX_DESCRIPTION_CHARS);
        return new AuditLog(
                command.organizationId(),
                command.actorId(),
                actorEmail,
                actorDisplayName,
                command.actionType(),
                command.resourceType(),
                command.resourceId(),
                resourceName,
                description,
                sanitizeMetadata(command.metadata()),
                truncate(MDC.get("traceId"), MAX_REQUEST_ID_CHARS),
                clock.instant());
    }

    JsonNode sanitizeMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        JsonNode masked = masker.maskValue(metadata);
        if (masked == null) {
            return null;
        }
        if (masked.toString().length() > MAX_METADATA_CHARS) {
            return objectMapper.createObjectNode().put("truncated", true);
        }
        return masked;
    }

    String maskText(String text) {
        if (text == null) {
            return null;
        }
        JsonNode masked = masker.maskValue(text);
        return masked == null ? text : masked.asText(text);
    }

    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    // ---------- reads ----------

    @Transactional(readOnly = true)
    public AuditDtos.AuditEventPage list(
            UUID actorId,
            UUID organizationId,
            AuditActionType actionType,
            UUID actorFilterId,
            AuditResourceType resourceType,
            Instant from,
            Instant to,
            int page,
            int size,
            String sortParam) {
        UUID orgId = requireAuditAccess(actorId, organizationId);
        List<FieldViolation> violations = new ArrayList<>();
        if (page < 0) {
            violations.add(new FieldViolation("page", "must be zero or greater"));
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            violations.add(new FieldViolation("size", "must be between 1 and " + MAX_PAGE_SIZE));
        }
        if (from != null && to != null && from.isAfter(to)) {
            violations.add(new FieldViolation("from", "must be on or before 'to'"));
        }
        Sort sort = parseSort(sortParam, violations);
        if (!violations.isEmpty()) {
            throw new ValidationException(violations);
        }
        Page<AuditLog> result = repository.findAll(
                AuditLogSpecifications.feed(orgId, actionType, actorFilterId, resourceType, from, to),
                PageRequest.of(page, size, sort));
        List<AuditDtos.AuditEventResponse> items = result.getContent().stream()
                .map(AuditDtos.AuditEventResponse::from)
                .toList();
        return new AuditDtos.AuditEventPage(
                items, result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public AuditDtos.AuditEventResponse get(UUID actorId, UUID organizationId, UUID eventId) {
        UUID orgId = requireAuditAccess(actorId, organizationId);
        AuditLog event = repository.findByIdAndOrganizationId(eventId, orgId)
                .orElseThrow(() -> new TrigridException(ErrorCode.AUDIT_EVENT_NOT_FOUND));
        return AuditDtos.AuditEventResponse.from(event);
    }

    private UUID requireAuditAccess(UUID actorId, UUID organizationId) {
        OrganizationAccessPort port = organizationAccessPort();
        if (port == null || organizationId == null) {
            // Fail closed: without the Phase 10 port, audit reads are unavailable.
            throw new TrigridException(ErrorCode.ACCESS_DENIED);
        }
        return port
                .resolveOrganizationWithPermission(actorId, organizationId, OrganizationPermission.VIEW_AUDIT_LOG)
                .orElseThrow(() -> new TrigridException(ErrorCode.ORGANIZATION_NOT_FOUND));
    }

    private Sort parseSort(String sortParam, List<FieldViolation> violations) {
        String value = sortParam == null || sortParam.isBlank() ? "createdAt,desc" : sortParam.trim();
        String[] parts = value.split(",", -1);
        String field = parts[0].trim();
        String direction = parts.length > 1 ? parts[1].trim() : "desc";
        if (parts.length > 2 || !"createdAt".equals(field)
                || !("asc".equalsIgnoreCase(direction) || "desc".equalsIgnoreCase(direction))) {
            violations.add(new FieldViolation("sort", "must be 'createdAt,asc' or 'createdAt,desc'"));
            return Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"));
        }
        Sort.Direction dir = "asc".equalsIgnoreCase(direction) ? Sort.Direction.ASC : Sort.Direction.DESC;
        return Sort.by(dir, "createdAt").and(Sort.by(dir, "id"));
    }
}
