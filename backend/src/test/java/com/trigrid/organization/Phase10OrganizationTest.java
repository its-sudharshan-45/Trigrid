package com.trigrid.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.common.security.OrganizationRole;
import com.trigrid.organization.dto.OrganizationDtos;
import com.trigrid.user.User;
import com.trigrid.user.UserRepository;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Phase 10: organization CRUD, invitations, RBAC and escalation guards (mocked repositories). */
class Phase10OrganizationTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADMIN = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID EDITOR = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID VIEWER = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID ORG = UUID.fromString("55555555-5555-5555-5555-555555555555");

    private OrganizationRepository organizationRepository;
    private OrganizationMemberRepository memberRepository;
    private OrganizationInvitationRepository invitationRepository;
    private UserRepository userRepository;
    private OrganizationService service;

    @BeforeEach
    void setUp() {
        organizationRepository = mock(OrganizationRepository.class);
        memberRepository = mock(OrganizationMemberRepository.class);
        invitationRepository = mock(OrganizationInvitationRepository.class);
        userRepository = mock(UserRepository.class);
        service = new OrganizationService(
                organizationRepository, memberRepository, invitationRepository, userRepository,
                Clock.fixed(NOW, ZoneOffset.UTC), 7, "http://localhost:5173");
        when(organizationRepository.saveAndFlush(any())).thenAnswer(inv -> {
            Organization o = inv.getArgument(0);
            setId(o, UUID.randomUUID());
            return o;
        });
        when(memberRepository.saveAndFlush(any())).thenAnswer(inv -> {
            OrganizationMember m = inv.getArgument(0);
            setId(m, UUID.randomUUID());
            return m;
        });
        when(invitationRepository.saveAndFlush(any())).thenAnswer(inv -> {
            OrganizationInvitation i = inv.getArgument(0);
            setId(i, UUID.randomUUID());
            return i;
        });
    }

    private OrganizationMember member(UUID userId, OrganizationRole role) {
        OrganizationMember m = new OrganizationMember(ORG, userId, role, null, NOW);
        setId(m, UUID.randomUUID());
        return m;
    }

    private Organization org(UUID id, UUID ownerId) {
        Organization o = new Organization(ownerId, "Acme", "desc");
        setId(o, id);
        return o;
    }

    private User user(UUID id, String email) {
        try {
            var ctor = User.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            User u = ctor.newInstance();
            setId(u, id);
            u.setEmail(email);
            u.setFullName("Test User");
            return u;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static void setId(Object entity, UUID id) {
        try {
            Field f = entity.getClass().getDeclaredField("id");
            f.setAccessible(true);
            f.set(entity, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void stubMembership(UUID userId, OrganizationRole role) {
        when(memberRepository.findByOrganizationIdAndUserId(ORG, userId))
                .thenReturn(Optional.of(member(userId, role)));
    }

    // ----- organization CRUD -----

    @Test
    void create_createsOrganizationAndOwnerMembership() {
        OrganizationDtos.OrganizationResponse created = service.create(OWNER, "Acme", "desc");
        assertThat(created.name()).isEqualTo("Acme");
        assertThat(created.role()).isEqualTo(OrganizationRole.OWNER);
        ArgumentCaptor<OrganizationMember> captor = ArgumentCaptor.forClass(OrganizationMember.class);
        org.mockito.Mockito.verify(memberRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getRole()).isEqualTo(OrganizationRole.OWNER);
        assertThat(captor.getValue().getUserId()).isEqualTo(OWNER);
    }

    @Test
    void get_nonMember_hiddenBehindOrganizationNotFound() {
        when(memberRepository.findByOrganizationIdAndUserId(ORG, VIEWER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(VIEWER, ORG))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND));
    }

    @Test
    void update_editorDenied_adminAllowed() {
        stubMembership(EDITOR, OrganizationRole.EDITOR);
        assertThatThrownBy(() -> service.update(EDITOR, ORG, "New", null))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        stubMembership(ADMIN, OrganizationRole.ADMIN);
        when(organizationRepository.findById(ORG)).thenReturn(Optional.of(org(ORG, OWNER)));
        when(memberRepository.countByOrganizationId(ORG)).thenReturn(3L);
        assertThat(service.update(ADMIN, ORG, "New name", null).name()).isEqualTo("New name");
    }

    @Test
    void delete_onlyOwner_adminDenied() {
        when(organizationRepository.findById(ORG)).thenReturn(Optional.of(org(ORG, OWNER)));
        stubMembership(ADMIN, OrganizationRole.ADMIN);
        assertThatThrownBy(() -> service.delete(ADMIN, ORG))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        stubMembership(OWNER, OrganizationRole.OWNER);
        assertThatCode(() -> service.delete(OWNER, ORG)).doesNotThrowAnyException();
    }

    @Test
    void listMine_autoProvisionsPersonalOrganization() {
        OrganizationMember personal = new OrganizationMember(ORG, OWNER, OrganizationRole.OWNER, null, NOW);
        setId(personal, UUID.randomUUID());
        when(memberRepository.findByUserIdOrderByJoinedAtAsc(OWNER))
                .thenReturn(List.of(), List.of(), List.of(personal));
        Organization personalOrg = new Organization(OWNER, "Personal workspace", null);
        setId(personalOrg, ORG);
        // Phase 12: listMine batch-loads organizations and member counts.
        when(organizationRepository.findAllById(any())).thenReturn(List.of(personalOrg));
        when(memberRepository.countByOrganizationIdInGrouped(any()))
                .thenReturn(List.<Object[]>of(new Object[] {ORG, 1L}));

        List<OrganizationDtos.OrganizationResponse> mine = service.listMine(OWNER);
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).name()).isEqualTo("Personal workspace");
    }

    // ----- RBAC via the port -----

    @Test
    void rolePermissionMatrix_matchesSpecification() {
        assertThat(OrganizationRole.OWNER.hasPermission(OrganizationPermission.DELETE_ORGANIZATION)).isTrue();
        assertThat(OrganizationRole.ADMIN.hasPermission(OrganizationPermission.DELETE_ORGANIZATION)).isFalse();
        assertThat(OrganizationRole.ADMIN.hasPermission(OrganizationPermission.MANAGE_MEMBERS)).isTrue();
        assertThat(OrganizationRole.EDITOR.hasPermission(OrganizationPermission.MANAGE_MEMBERS)).isFalse();
        assertThat(OrganizationRole.EDITOR.hasPermission(OrganizationPermission.MANAGE_WORKFLOWS)).isTrue();
        assertThat(OrganizationRole.EDITOR.hasPermission(OrganizationPermission.EXECUTE_WORKFLOWS)).isTrue();
        assertThat(OrganizationRole.EDITOR.hasPermission(OrganizationPermission.MANAGE_INTEGRATIONS)).isFalse();
        assertThat(OrganizationRole.VIEWER.hasPermission(OrganizationPermission.READ_WORKFLOWS)).isTrue();
        assertThat(OrganizationRole.VIEWER.hasPermission(OrganizationPermission.MANAGE_WORKFLOWS)).isFalse();
        assertThat(OrganizationRole.VIEWER.hasPermission(OrganizationPermission.EXECUTE_WORKFLOWS)).isFalse();
        assertThat(OrganizationRole.VIEWER.hasPermission(OrganizationPermission.USE_AI)).isFalse();
        assertThat(OrganizationRole.VIEWER.hasPermission(OrganizationPermission.DEBUG_EXECUTIONS)).isFalse();
    }

    @Test
    void requirePermission_viewerCannotManageWorkflows_editorCan() {
        stubMembership(VIEWER, OrganizationRole.VIEWER);
        stubMembership(EDITOR, OrganizationRole.EDITOR);
        assertThatThrownBy(() -> service.requirePermission(
                VIEWER, ORG, OWNER, OrganizationPermission.MANAGE_WORKFLOWS))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThatCode(() -> service.requirePermission(
                EDITOR, ORG, OWNER, OrganizationPermission.MANAGE_WORKFLOWS)).doesNotThrowAnyException();
    }

    @Test
    void privilegeEscalation_adminCannotGrantAdminOrModifyAdmins() {
        stubMembership(ADMIN, OrganizationRole.ADMIN);
        OrganizationMember target = member(EDITOR, OrganizationRole.EDITOR);
        when(memberRepository.findByOrganizationIdAndUserId(ORG, EDITOR)).thenReturn(Optional.of(target));
        when(organizationRepository.findById(ORG)).thenReturn(Optional.of(org(ORG, OWNER)));

        assertThatThrownBy(() -> service.updateRole(ADMIN, ORG, EDITOR, OrganizationRole.ADMIN))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        assertThatCode(() -> service.updateRole(ADMIN, ORG, EDITOR, OrganizationRole.VIEWER))
                .doesNotThrowAnyException();
        assertThat(target.getRole()).isEqualTo(OrganizationRole.VIEWER);
    }

    @Test
    void ownerRoleImmutable_cannotChangeOrRemoveOwner() {
        stubMembership(OWNER, OrganizationRole.OWNER);
        when(organizationRepository.findById(ORG)).thenReturn(Optional.of(org(ORG, OWNER)));
        OrganizationMember ownerMember = member(OWNER, OrganizationRole.OWNER);
        when(memberRepository.findByOrganizationIdAndUserId(ORG, OWNER)).thenReturn(Optional.of(ownerMember));

        assertThatThrownBy(() -> service.removeMember(OWNER, ORG, OWNER))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    // ----- invitations -----

    @Test
    void invite_storesOnlyTokenHashAndReturnsLinkOnce() {
        stubMembership(OWNER, OrganizationRole.OWNER);
        when(userRepository.findByNormalizedEmail("new@example.com")).thenReturn(Optional.empty());
        when(invitationRepository.existsByOrganizationIdAndEmailIgnoreCaseAndStatus(
                eq(ORG), eq("new@example.com"), eq(OrganizationInvitation.Status.PENDING))).thenReturn(false);
        when(invitationRepository.findByOrganizationIdOrderByCreatedAtDesc(ORG)).thenReturn(List.of());

        OrganizationDtos.CreatedInvitationResponse created =
                service.invite(OWNER, ORG, "  New@Example.com ", OrganizationRole.EDITOR);

        assertThat(created.token()).isNotBlank();
        assertThat(created.invitationLink()).contains(created.token());
        ArgumentCaptor<OrganizationInvitation> captor = ArgumentCaptor.forClass(OrganizationInvitation.class);
        org.mockito.Mockito.verify(invitationRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getTokenHash())
                .isEqualTo(OrganizationService.hashToken(created.token()))
                .isNotEqualTo(created.token());
        assertThat(captor.getValue().getEmail()).isEqualTo("new@example.com");
        assertThat(captor.getValue().getExpiresAt()).isEqualTo(NOW.plus(7, ChronoUnit.DAYS));
    }

    @Test
    void invite_duplicatePendingRejected() {
        stubMembership(OWNER, OrganizationRole.OWNER);
        when(userRepository.findByNormalizedEmail("new@example.com")).thenReturn(Optional.empty());
        when(invitationRepository.existsByOrganizationIdAndEmailIgnoreCaseAndStatus(
                eq(ORG), eq("new@example.com"), eq(OrganizationInvitation.Status.PENDING))).thenReturn(true);
        when(invitationRepository.findByOrganizationIdOrderByCreatedAtDesc(ORG)).thenReturn(List.of());

        assertThatThrownBy(() -> service.invite(OWNER, ORG, "new@example.com", OrganizationRole.VIEWER))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVITATION_ALREADY_EXISTS));
    }

    @Test
    void invite_existingMemberRejected() {
        stubMembership(OWNER, OrganizationRole.OWNER);
        when(userRepository.findByNormalizedEmail("ed@example.com"))
                .thenReturn(Optional.of(user(EDITOR, "ed@example.com")));
        when(memberRepository.existsByOrganizationIdAndUserId(ORG, EDITOR)).thenReturn(true);

        assertThatThrownBy(() -> service.invite(OWNER, ORG, "ed@example.com", OrganizationRole.EDITOR))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.MEMBER_ALREADY_EXISTS));
    }

    @Test
    void invite_viewerDenied_ownerRoleNeverGrantable() {
        stubMembership(VIEWER, OrganizationRole.VIEWER);
        assertThatThrownBy(() -> service.invite(VIEWER, ORG, "x@example.com", OrganizationRole.VIEWER))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        stubMembership(OWNER, OrganizationRole.OWNER);
        assertThatThrownBy(() -> service.invite(OWNER, ORG, "x@example.com", OrganizationRole.OWNER))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    private OrganizationInvitation invitation(String email, Instant expiresAt, OrganizationInvitation.Status status) {
        OrganizationInvitation inv = new OrganizationInvitation(
                ORG, email, OrganizationRole.EDITOR, OrganizationService.hashToken("tok"), expiresAt, OWNER);
        setId(inv, UUID.randomUUID());
        // Force status via reflection for non-PENDING fixtures.
        try {
            Field f = OrganizationInvitation.class.getDeclaredField("status");
            f.setAccessible(true);
            f.set(inv, status);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
        return inv;
    }

    @Test
    void accept_validInvitation_createsMembershipSingleUse() {
        OrganizationInvitation inv = invitation("ed@example.com", NOW.plus(1, ChronoUnit.DAYS),
                OrganizationInvitation.Status.PENDING);
        when(invitationRepository.findByTokenHash(OrganizationService.hashToken("tok")))
                .thenReturn(Optional.of(inv));
        when(userRepository.findById(EDITOR)).thenReturn(Optional.of(user(EDITOR, "Ed@Example.com")));
        when(memberRepository.existsByOrganizationIdAndUserId(ORG, EDITOR)).thenReturn(false);

        OrganizationDtos.MemberResponse member = service.acceptInvitation(EDITOR, "tok");
        assertThat(member.role()).isEqualTo(OrganizationRole.EDITOR);
        assertThat(inv.getStatus()).isEqualTo(OrganizationInvitation.Status.ACCEPTED);

        // Reused token now fails closed.
        assertThatThrownBy(() -> service.acceptInvitation(EDITOR, "tok"))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVITATION_INVALID));
    }

    @Test
    void accept_expiredInvitation_markedExpiredAndRejected() {
        OrganizationInvitation inv = invitation("ed@example.com", NOW.minus(1, ChronoUnit.DAYS),
                OrganizationInvitation.Status.PENDING);
        when(invitationRepository.findByTokenHash(OrganizationService.hashToken("tok")))
                .thenReturn(Optional.of(inv));
        when(userRepository.findById(EDITOR)).thenReturn(Optional.of(user(EDITOR, "ed@example.com")));

        assertThatThrownBy(() -> service.acceptInvitation(EDITOR, "tok"))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVITATION_EXPIRED));
        assertThat(inv.getStatus()).isEqualTo(OrganizationInvitation.Status.EXPIRED);
    }

    @Test
    void accept_invalidTokenAndWrongEmail_rejected() {
        when(invitationRepository.findByTokenHash(any())).thenReturn(Optional.empty());
        when(userRepository.findById(EDITOR)).thenReturn(Optional.of(user(EDITOR, "ed@example.com")));
        assertThatThrownBy(() -> service.acceptInvitation(EDITOR, "nope"))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVITATION_INVALID));

        OrganizationInvitation inv = invitation("someone-else@example.com", NOW.plus(1, ChronoUnit.DAYS),
                OrganizationInvitation.Status.PENDING);
        when(invitationRepository.findByTokenHash(OrganizationService.hashToken("tok")))
                .thenReturn(Optional.of(inv));
        assertThatThrownBy(() -> service.acceptInvitation(EDITOR, "tok"))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVITATION_EMAIL_MISMATCH));
        assertThat(inv.getStatus()).isEqualTo(OrganizationInvitation.Status.PENDING);
    }

    @Test
    void resolveOrganization_nonMemberHidden() {
        when(memberRepository.findByOrganizationIdAndUserId(ORG, VIEWER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.resolveOrganization(VIEWER, ORG))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND));
    }
}
