package com.trigrid.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.port.AuditRecorderPort;
import com.trigrid.common.port.AuditRecorderPort.AuditEventCommand;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.common.security.OrganizationRole;
import com.trigrid.common.util.DefaultSensitiveDataMasker;
import com.trigrid.common.util.SensitiveJsonMasker;
import com.trigrid.organization.OrganizationInvitationRepository;
import com.trigrid.organization.OrganizationMember;
import com.trigrid.organization.OrganizationMemberRepository;
import com.trigrid.organization.OrganizationRepository;
import com.trigrid.organization.OrganizationService;
import com.trigrid.user.User;
import com.trigrid.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.jpa.domain.Specification;

/** Phase 11 unit tests: redaction, recording semantics, permission matrix, read validation. */
class Phase11AuditTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final UUID ORG = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID ACTOR = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID VIEWER = UUID.fromString("44444444-4444-4444-4444-444444444444");

    private AuditLogRepository repository;
    private UserRepository userRepository;
    private OrganizationAccessPort organizationAccessPort;
    private AuditService service;

    @BeforeEach
    void setUp() {
        repository = mock(AuditLogRepository.class);
        userRepository = mock(UserRepository.class);
        organizationAccessPort = mock(OrganizationAccessPort.class);
        service = new AuditService(
                repository,
                userRepository,
                new SensitiveJsonMasker(new DefaultSensitiveDataMasker(), new ObjectMapper()),
                new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        service.setOrganizationAccessPort(organizationAccessPort);
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.findById(ACTOR)).thenReturn(Optional.of(user(ACTOR, "owner@example.com", "Olivia Owner")));
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    private User user(UUID id, String email, String fullName) {
        try {
            var ctor = User.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            User u = ctor.newInstance();
            var f = User.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(u, id);
            u.setEmail(email);
            u.setFullName(fullName);
            return u;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // ----- permission matrix -----

    @Test
    void viewAuditLog_grantedToOwnerAndAdminOnly() {
        assertThat(OrganizationPermission.VIEW_AUDIT_LOG.grantedTo(OrganizationRole.OWNER)).isTrue();
        assertThat(OrganizationPermission.VIEW_AUDIT_LOG.grantedTo(OrganizationRole.ADMIN)).isTrue();
        assertThat(OrganizationPermission.VIEW_AUDIT_LOG.grantedTo(OrganizationRole.EDITOR)).isFalse();
        assertThat(OrganizationPermission.VIEW_AUDIT_LOG.grantedTo(OrganizationRole.VIEWER)).isFalse();
        assertThat(OrganizationPermission.VIEW_AUDIT_LOG.grantedTo(null)).isFalse();
    }

    // ----- descriptions -----

    @Test
    void descriptions_useResourceNameOrGenericSubject() {
        assertThat(AuditDescriptions.describe(
                AuditActionType.WORKFLOW_CREATED, AuditResourceType.WORKFLOW, "Daily Report"))
                .isEqualTo("'Daily Report' was created");
        assertThat(AuditDescriptions.describe(
                AuditActionType.ORGANIZATION_DELETED, AuditResourceType.ORGANIZATION, null))
                .isEqualTo("An organization was deleted");
        assertThat(AuditDescriptions.describe(
                AuditActionType.ACCESS_DENIED, AuditResourceType.ORGANIZATION, null))
                .isEqualTo("Access was denied for An organization");
    }

    // ----- redaction -----

    @Test
    void sanitizeMetadata_masksSensitiveKeysAndTextSecrets() {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("password", "hunter2-secret");
        metadata.put("apiKey", "sk-live-123456");
        metadata.put("nested", Map.of("refreshToken", "rt-value-999", "note", "ok"));
        metadata.put("header", "Authorization: Bearer abcdefghij.klm.nop");
        metadata.put("safe", "visible");

        JsonNode masked = service.sanitizeMetadata(metadata);
        String serialized = masked.toString();
        assertThat(serialized)
                .doesNotContain("hunter2-secret")
                .doesNotContain("sk-live-123456")
                .doesNotContain("rt-value-999")
                .doesNotContain("abcdefghij")
                .contains("visible").contains("***");
    }

    @Test
    void sanitizeMetadata_oversizedBecomesTruncatedMarker() {
        JsonNode masked = service.sanitizeMetadata(Map.of("blob", "x".repeat(20_000)));
        assertThat(masked.path("truncated").asBoolean()).isTrue();
        assertThat(masked.toString().length()).isLessThan(100);
    }

    @Test
    void sanitizeMetadata_emptyIsNull() {
        assertThat(service.sanitizeMetadata(Map.of())).isNull();
        assertThat(service.sanitizeMetadata(null)).isNull();
    }

    @Test
    void maskText_masksBearerTokensInResourceNames() {
        assertThat(service.maskText("Bearer abcdefghij.klm"))
                .doesNotContain("abcdefghij").contains("Bearer ***");
    }

    // ----- recording -----

    @Test
    void record_snapshotsActorAndStampsRequestId() {
        MDC.put("traceId", "req-1234");
        service.record(AuditEventCommand.of(
                ACTOR, ORG, AuditActionType.ORGANIZATION_CREATED,
                AuditResourceType.ORGANIZATION, ORG, "Acme")
                .withMetadata(Map.of("token", "should-not-persist-1")));

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository).saveAndFlush(captor.capture());
        AuditLog saved = captor.getValue();
        assertThat(saved.getActorEmail()).isEqualTo("owner@example.com");
        assertThat(saved.getActorDisplayName()).isEqualTo("Olivia Owner");
        assertThat(saved.getRequestId()).isEqualTo("req-1234");
        assertThat(saved.getCreatedAt()).isEqualTo(NOW);
        assertThat(saved.getDescription()).isEqualTo("'Acme' was created");
        assertThat(saved.getMetadata().toString()).doesNotContain("should-not-persist-1").contains("\"***\"");
    }

    @Test
    void record_nullCommandIsIgnored() {
        service.record(null);
        assertThatCode(() -> service.recordDenied(null)).doesNotThrowAnyException();
    }

    @Test
    void recordDenied_swallowsPersistenceFailure() {
        when(repository.saveAndFlush(any())).thenThrow(new RuntimeException("db down"));
        assertThatCode(() -> service.recordDenied(AuditEventCommand.of(
                ACTOR, ORG, AuditActionType.ACCESS_DENIED,
                AuditResourceType.ORGANIZATION, ORG, null)))
                .doesNotThrowAnyException();
    }

    // ----- read authorization + validation -----

    @Test
    void list_nonMember_propagatesOrganizationNotFound() {
        when(organizationAccessPort.resolveOrganizationWithPermission(
                any(), any(), any())).thenThrow(new TrigridException(ErrorCode.ORGANIZATION_NOT_FOUND));
        assertThatThrownBy(() -> service.list(
                ACTOR, ORG, null, null, null, null, null, 0, 20, null))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND));
    }

    @Test
    void list_memberWithoutViewAuditLog_propagatesAccessDenied() {
        when(organizationAccessPort.resolveOrganizationWithPermission(
                any(), any(), any())).thenThrow(new TrigridException(ErrorCode.ACCESS_DENIED));
        assertThatThrownBy(() -> service.list(
                VIEWER, ORG, null, null, null, null, null, 0, 20, null))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    @Test
    void list_invalidPagingRangeAndSort_rejected() {
        when(organizationAccessPort.resolveOrganizationWithPermission(
                any(), any(), any())).thenReturn(Optional.of(ORG));
        assertThatThrownBy(() -> service.list(ACTOR, ORG, null, null, null, null, null, -1, 20, null))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.list(ACTOR, ORG, null, null, null, null, null, 0, 101, null))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.list(
                ACTOR, ORG, null, null, null, NOW.plusSeconds(60), NOW, 0, 20, null))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.list(ACTOR, ORG, null, null, null, null, null, 0, 20, "actorId,desc"))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void list_valid_returnsPageFromSpecificationQuery() {
        when(organizationAccessPort.resolveOrganizationWithPermission(
                any(), any(), any())).thenReturn(Optional.of(ORG));
        when(repository.findAll(any(Specification.class),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(new PageImpl<>(java.util.List.of()));
        var page = service.list(ACTOR, ORG, AuditActionType.WORKFLOW_CREATED, ACTOR,
                AuditResourceType.WORKFLOW, NOW.minusSeconds(3600), NOW.plusSeconds(3600), 0, 20, "createdAt,asc");
        assertThat(page.items()).isEmpty();
        assertThat(page.totalElements()).isZero();
    }

    @Test
    void get_unknownOrCrossOrg_throwsAuditEventNotFound() {
        when(organizationAccessPort.resolveOrganizationWithPermission(
                any(), any(), any())).thenReturn(Optional.of(ORG));
        when(repository.findByIdAndOrganizationId(any(), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(ACTOR, ORG, UUID.randomUUID()))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.AUDIT_EVENT_NOT_FOUND));
    }

    // ----- OrganizationService denial hooks (Phase 10 port) -----

    @Test
    void organizationService_deniedPermission_recordsAccessDenied() {
        OrganizationMemberRepository memberRepository = mock(OrganizationMemberRepository.class);
        var orgService = new OrganizationService(
                mock(OrganizationRepository.class), memberRepository,
                mock(OrganizationInvitationRepository.class), mock(UserRepository.class),
                Clock.fixed(NOW, ZoneOffset.UTC), 7, "http://localhost:5173");
        AuditRecorderPort recorder = mock(AuditRecorderPort.class);
        orgService.setAuditRecorderPort(recorder);

        OrganizationMember viewerMember = new OrganizationMember(ORG, VIEWER, OrganizationRole.VIEWER, null, NOW);
        when(memberRepository.findByOrganizationIdAndUserId(ORG, VIEWER)).thenReturn(Optional.of(viewerMember));

        assertThatThrownBy(() -> orgService.requirePermission(
                VIEWER, ORG, null, OrganizationPermission.VIEW_AUDIT_LOG))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        ArgumentCaptor<AuditEventCommand> captor = ArgumentCaptor.forClass(AuditEventCommand.class);
        verify(recorder).recordDenied(captor.capture());
        assertThat(captor.getValue().actionType()).isEqualTo(AuditActionType.ACCESS_DENIED);
        assertThat(captor.getValue().organizationId()).isEqualTo(ORG);
        assertThat(captor.getValue().metadata()).containsEntry("permission", "VIEW_AUDIT_LOG");
    }

    @Test
    void organizationService_nonMember_recordsAuthorizationFailure() {
        OrganizationMemberRepository memberRepository = mock(OrganizationMemberRepository.class);
        var orgService = new OrganizationService(
                mock(OrganizationRepository.class), memberRepository,
                mock(OrganizationInvitationRepository.class), mock(UserRepository.class),
                Clock.fixed(NOW, ZoneOffset.UTC), 7, "http://localhost:5173");
        AuditRecorderPort recorder = mock(AuditRecorderPort.class);
        orgService.setAuditRecorderPort(recorder);
        when(memberRepository.findByOrganizationIdAndUserId(ORG, VIEWER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orgService.requirePermission(
                VIEWER, ORG, null, OrganizationPermission.VIEW_AUDIT_LOG))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND));

        ArgumentCaptor<AuditEventCommand> captor = ArgumentCaptor.forClass(AuditEventCommand.class);
        verify(recorder).recordDenied(captor.capture());
        assertThat(captor.getValue().actionType()).isEqualTo(AuditActionType.AUTHORIZATION_FAILURE);
    }
}
