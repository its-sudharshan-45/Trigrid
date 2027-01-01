package com.trigrid.organization;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.port.AuditRecorderPort;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.common.security.OrganizationRole;
import com.trigrid.organization.dto.OrganizationDtos;
import com.trigrid.user.User;
import com.trigrid.user.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 10: organization CRUD, membership, secure invitations and the
 * centralized authorization port used by other modules.
 *
 * <p>Security invariants: non-members always see ORGANIZATION_NOT_FOUND
 * (existence hiding); role checks happen here, never in the frontend;
 * invitation tokens are SecureRandom, stored only as SHA-256 hashes, expire,
 * are single-use, and can only be redeemed by the invited email's account;
 * raw tokens are never logged.</p>
 */
@Slf4j
@Service
@Transactional(readOnly = true)
public class OrganizationService implements OrganizationAccessPort {

    public static final int MAX_NAME_LENGTH = 120;
    static final int TOKEN_BYTES = 32;

    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository memberRepository;
    private final OrganizationInvitationRepository invitationRepository;
    private final UserRepository userRepository;
    private final Clock clock;
    private final long invitationTtlDays;
    private final String frontendBaseUrl;

    /** Phase 11: optional in unit tests (null = no audit recording). */
    private AuditRecorderPort auditRecorderPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAuditRecorderPort(AuditRecorderPort auditRecorderPort) {
        this.auditRecorderPort = auditRecorderPort;
    }

    public OrganizationService(
            OrganizationRepository organizationRepository,
            OrganizationMemberRepository memberRepository,
            OrganizationInvitationRepository invitationRepository,
            UserRepository userRepository,
            Clock clock,
            @Value("${trigrid.organization.invitation-ttl-days:7}") long invitationTtlDays,
            @Value("${trigrid.public-base-url:http://localhost:8080}") String frontendBaseUrl) {
        this.organizationRepository = Objects.requireNonNull(organizationRepository);
        this.memberRepository = Objects.requireNonNull(memberRepository);
        this.invitationRepository = Objects.requireNonNull(invitationRepository);
        this.userRepository = Objects.requireNonNull(userRepository);
        this.clock = Objects.requireNonNull(clock);
        this.invitationTtlDays = Math.max(1, Math.min(90, invitationTtlDays));
        this.frontendBaseUrl = frontendBaseUrl == null ? "" : frontendBaseUrl.replaceAll("/+$", "");
    }

    // ---------- OrganizationAccessPort ----------

    @Override
    public Optional<OrganizationRole> roleOf(UUID userId, UUID organizationId) {
        if (userId == null || organizationId == null) return Optional.empty();
        return memberRepository.findByOrganizationIdAndUserId(organizationId, userId)
                .map(OrganizationMember::getRole);
    }

    @Override
    public boolean isMember(UUID userId, UUID organizationId) {
        return roleOf(userId, organizationId).isPresent();
    }

    @Override
    public Set<UUID> organizationIdsOf(UUID userId) {
        if (userId == null) return Set.of();
        return memberRepository.findByUserIdOrderByJoinedAtAsc(userId).stream()
                .map(OrganizationMember::getOrganizationId).collect(Collectors.toSet());
    }

    @Override
    public Optional<UUID> defaultOrganizationIdOf(UUID userId) {
        if (userId == null) return Optional.empty();
        List<OrganizationMember> mine = memberRepository.findByUserIdOrderByJoinedAtAsc(userId);
        if (mine.isEmpty()) return Optional.empty();
        return mine.stream()
                .filter(m -> m.getRole() == OrganizationRole.OWNER)
                .map(OrganizationMember::getOrganizationId)
                .findFirst()
                .or(() -> Optional.of(mine.get(0).getOrganizationId()));
    }

    @Override
    public Optional<UUID> resolveOrganization(UUID userId, UUID requestedOrganizationId) {
        if (requestedOrganizationId != null) {
            if (!isMember(userId, requestedOrganizationId)) {
                recordAuditDenied(userId, requestedOrganizationId, AuditActionType.AUTHORIZATION_FAILURE,
                        Map.of("via", "resolveOrganization"));
                throw new TrigridException(ErrorCode.ORGANIZATION_NOT_FOUND);
            }
            return Optional.of(requestedOrganizationId);
        }
        return defaultOrganizationIdOf(userId);
    }

    @Override
    public Optional<UUID> resolveOrganizationWithPermission(
            UUID userId, UUID requestedOrganizationId, OrganizationPermission permission) {
        Optional<UUID> org = resolveOrganization(userId, requestedOrganizationId);
        org.ifPresent(id -> requirePermission(userId, id, null, permission));
        return org;
    }

    @Override
    public void requirePermission(UUID userId, UUID organizationId, UUID resourceOwnerId,
                                  OrganizationPermission permission) {
        if (organizationId == null) {
            // Legacy personal resource: only its owner may act.
            if (resourceOwnerId == null || !resourceOwnerId.equals(userId)) {
                throw new TrigridException(ErrorCode.ACCESS_DENIED);
            }
            return;
        }
        OrganizationRole role = roleOf(userId, organizationId).orElse(null);
        if (role == null) {
            recordAuditDenied(userId, organizationId, AuditActionType.AUTHORIZATION_FAILURE,
                    Map.of("permission", permission.name()));
            throw new TrigridException(ErrorCode.ORGANIZATION_NOT_FOUND);
        }
        if (!role.hasPermission(permission)) {
            recordAuditDenied(userId, organizationId, AuditActionType.ACCESS_DENIED,
                    Map.of("permission", permission.name()));
            throw new TrigridException(ErrorCode.ACCESS_DENIED);
        }
    }

    @Override
    public boolean canRead(UUID userId, UUID organizationId, UUID resourceOwnerId) {
        if (userId == null) return false;
        if (organizationId == null) return userId.equals(resourceOwnerId);
        return isMember(userId, organizationId);
    }

    @Override
    @Transactional
    public Optional<UUID> ensurePersonalOrganization(UUID userId) {
        if (userId == null || !memberRepository.findByUserIdOrderByJoinedAtAsc(userId).isEmpty()) {
            return defaultOrganizationIdOf(userId);
        }
        Organization org = createOrganizationInternal(userId, "Personal workspace", null);
        return Optional.of(org.getId());
    }

    // ---------- Organization CRUD ----------

    @Transactional
    public OrganizationDtos.OrganizationResponse create(UUID userId, String name, String description) {
        validateName(name);
        Organization org = createOrganizationInternal(userId, name.trim(), description);
        recordAudit(userId, org.getId(), AuditActionType.ORGANIZATION_CREATED,
                AuditResourceType.ORGANIZATION, org.getId(), org.getName(),
                Map.of("memberCount", 1));
        log.info("Organization created organizationId={} ownerId={}", org.getId(), userId);
        return toResponse(org, OrganizationRole.OWNER, 1);
    }

    private Organization createOrganizationInternal(UUID userId, String name, String description) {
        Organization org = organizationRepository.saveAndFlush(new Organization(userId, name, description));
        try {
            memberRepository.saveAndFlush(new OrganizationMember(
                    org.getId(), userId, OrganizationRole.OWNER, null, clock.instant()));
        } catch (DataIntegrityViolationException ex) {
            throw new TrigridException(ErrorCode.MEMBER_ALREADY_EXISTS,
                    ErrorCode.MEMBER_ALREADY_EXISTS.defaultMessage(), ex);
        }
        return org;
    }

    /** Lists organizations the user belongs to; auto-provisions a personal org for brand-new users. */
    @Transactional
    public List<OrganizationDtos.OrganizationResponse> listMine(UUID userId) {
        // Phase 12: single membership fetch + batch org/count lookups (was 2N+1 queries).
        List<OrganizationMember> memberships = memberRepository.findByUserIdOrderByJoinedAtAsc(userId);
        if (memberships.isEmpty()) {
            ensurePersonalOrganization(userId);
            memberships = memberRepository.findByUserIdOrderByJoinedAtAsc(userId);
        }
        if (memberships.isEmpty()) {
            return List.of();
        }
        List<UUID> organizationIds = memberships.stream().map(OrganizationMember::getOrganizationId).toList();
        java.util.Map<UUID, Organization> organizationsById = new java.util.HashMap<>();
        organizationRepository.findAllById(organizationIds).forEach(o -> organizationsById.put(o.getId(), o));
        java.util.Map<UUID, Long> memberCounts = new java.util.HashMap<>();
        for (Object[] row : memberRepository.countByOrganizationIdInGrouped(organizationIds)) {
            memberCounts.put((UUID) row[0], (Long) row[1]);
        }
        return memberships.stream()
                .map(m -> {
                    Organization org = organizationsById.get(m.getOrganizationId());
                    return org == null ? null
                            : toResponse(org, m.getRole(), memberCounts.getOrDefault(org.getId(), 0L));
                })
                .filter(Objects::nonNull)
                .toList();
    }

    @Transactional
    public OrganizationDtos.OrganizationResponse get(UUID userId, UUID organizationId) {
        OrganizationRole role = requireMember(userId, organizationId);
        Organization org = loadOrganization(organizationId);
        return toResponse(org, role, memberRepository.countByOrganizationId(organizationId));
    }

    /** Active-organization selection: validates membership; the client then sends X-Organization-Id. */
    @Transactional
    public OrganizationDtos.OrganizationResponse setActive(UUID userId, UUID organizationId) {
        return get(userId, organizationId);
    }

    @Transactional
    public OrganizationDtos.OrganizationResponse update(
            UUID userId, UUID organizationId, String name, String description) {
        requireMemberWithPermission(userId, organizationId, OrganizationPermission.UPDATE_ORGANIZATION);
        validateName(name);
        Organization org = loadOrganization(organizationId);
        String previousName = org.getName();
        org.updateDetails(name.trim(), description);
        Organization saved = organizationRepository.saveAndFlush(org);
        recordAudit(userId, organizationId, AuditActionType.ORGANIZATION_UPDATED,
                AuditResourceType.ORGANIZATION, organizationId, saved.getName(),
                Map.of("previousName", previousName, "name", saved.getName()));
        return toResponse(saved, roleOf(userId, organizationId).orElse(null),
                memberRepository.countByOrganizationId(organizationId));
    }

    /**
     * Owner-only deletion. Organization-scoped resources keep their owner_id
     * and lose organization_id via FK ON DELETE SET NULL (see migration), so
     * they fall back to legacy owner-scoped access instead of being exposed.
     */
    @Transactional
    public void delete(UUID userId, UUID organizationId) {
        Organization org = loadOrganization(organizationId);
        requireMember(userId, organizationId);
        if (!userId.equals(org.getOwnerId())
                || roleOf(userId, organizationId).orElse(null) != OrganizationRole.OWNER) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED);
        }
        // Record before deletion (same tx): the FK insert must precede the
        // org delete; ON DELETE SET NULL then detaches the surviving row.
        recordAudit(userId, organizationId, AuditActionType.ORGANIZATION_DELETED,
                AuditResourceType.ORGANIZATION, organizationId, org.getName(),
                Map.of("memberCount", memberRepository.countByOrganizationId(organizationId)));
        invitationRepository.deleteByOrganizationId(organizationId);
        memberRepository.deleteByOrganizationId(organizationId);
        organizationRepository.delete(org);
        organizationRepository.flush();
        log.info("Organization deleted organizationId={} ownerId={}", organizationId, userId);
    }

    // ---------- Members ----------

    @Transactional
    public List<OrganizationDtos.MemberResponse> listMembers(UUID userId, UUID organizationId) {
        requireMember(userId, organizationId);
        List<OrganizationMember> members =
                memberRepository.findByOrganizationIdOrderByJoinedAtAsc(organizationId);
        // Phase 12: batch-load member users instead of one findById per member.
        java.util.Map<UUID, User> usersById = new java.util.HashMap<>();
        if (!members.isEmpty()) {
            userRepository.findAllById(members.stream().map(OrganizationMember::getUserId).toList())
                    .forEach(u -> usersById.put(u.getId(), u));
        }
        return members.stream().map(m -> toMemberResponse(m, usersById.get(m.getUserId()))).toList();
    }

    @Transactional
    public OrganizationDtos.MemberResponse updateRole(
            UUID userId, UUID organizationId, UUID targetUserId, OrganizationRole newRole) {
        OrganizationRole actorRole = requireMemberWithPermission(
                userId, organizationId, OrganizationPermission.MANAGE_MEMBERS);
        Objects.requireNonNull(newRole, "role");
        Organization org = loadOrganization(organizationId);
        if (newRole == OrganizationRole.OWNER) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED, "Ownership cannot be granted via role update.");
        }
        if (userId.equals(targetUserId)) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED, "You cannot change your own role.");
        }
        OrganizationMember target = memberRepository.findByOrganizationIdAndUserId(organizationId, targetUserId)
                .orElseThrow(() -> new TrigridException(ErrorCode.ORGANIZATION_MEMBER_NOT_FOUND));
        if (target.getRole() == OrganizationRole.OWNER || targetUserId.equals(org.getOwnerId())) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED, "The organization owner role cannot be changed.");
        }
        // Privilege-escalation guard: admins may only grant EDITOR/VIEWER.
        if (actorRole != OrganizationRole.OWNER
                && (newRole.rank() >= OrganizationRole.ADMIN.rank() || target.getRole().rank() >= OrganizationRole.ADMIN.rank())) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED, "Admins cannot grant or modify ADMIN/OWNER roles.");
        }
        OrganizationRole previousRole = target.getRole();
        target.changeRole(newRole);
        memberRepository.saveAndFlush(target);
        recordAudit(userId, organizationId, AuditActionType.MEMBER_ROLE_CHANGED,
                AuditResourceType.ORGANIZATION_MEMBER, targetUserId, emailOf(targetUserId),
                Map.of("targetUserId", String.valueOf(targetUserId),
                        "previousRole", previousRole.name(), "newRole", newRole.name()));
        log.info("Organization member role changed organizationId={} targetUserId={} role={}",
                organizationId, targetUserId, newRole);
        return toMemberResponse(target);
    }

    @Transactional
    public void removeMember(UUID userId, UUID organizationId, UUID targetUserId) {
        OrganizationRole actorRole = requireMemberWithPermission(
                userId, organizationId, OrganizationPermission.MANAGE_MEMBERS);
        Organization org = loadOrganization(organizationId);
        OrganizationMember target = memberRepository.findByOrganizationIdAndUserId(organizationId, targetUserId)
                .orElseThrow(() -> new TrigridException(ErrorCode.ORGANIZATION_MEMBER_NOT_FOUND));
        if (targetUserId.equals(org.getOwnerId()) || target.getRole() == OrganizationRole.OWNER) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED, "The organization owner cannot be removed.");
        }
        if (actorRole != OrganizationRole.OWNER && target.getRole().rank() >= OrganizationRole.ADMIN.rank()) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED, "Admins cannot remove other admins.");
        }
        String targetEmail = emailOf(targetUserId);
        String previousRole = target.getRole().name();
        memberRepository.delete(target);
        memberRepository.flush();
        recordAudit(userId, organizationId, AuditActionType.MEMBER_REMOVED,
                AuditResourceType.ORGANIZATION_MEMBER, targetUserId, targetEmail,
                Map.of("targetUserId", String.valueOf(targetUserId), "previousRole", previousRole));
        log.info("Organization member removed organizationId={} targetUserId={}", organizationId, targetUserId);
    }

    /** Self-service leave (owner can never leave; ownership must be kept). */
    @Transactional
    public void leave(UUID userId, UUID organizationId) {
        Organization org = loadOrganization(organizationId);
        requireMember(userId, organizationId);
        if (userId.equals(org.getOwnerId())) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED, "The organization owner cannot leave.");
        }
        memberRepository.findByOrganizationIdAndUserId(organizationId, userId)
                .ifPresent(memberRepository::delete);
        memberRepository.flush();
        recordAudit(userId, organizationId, AuditActionType.MEMBER_LEFT,
                AuditResourceType.ORGANIZATION_MEMBER, userId, emailOf(userId), Map.of());
    }

    // ---------- Invitations ----------

    @Transactional
    public OrganizationDtos.CreatedInvitationResponse invite(
            UUID userId, UUID organizationId, String rawEmail, OrganizationRole role) {
        OrganizationRole actorRole = requireMemberWithPermission(
                userId, organizationId, OrganizationPermission.MANAGE_MEMBERS);
        Objects.requireNonNull(role, "role");
        if (role == OrganizationRole.OWNER) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED, "Ownership cannot be granted by invitation.");
        }
        if (actorRole != OrganizationRole.OWNER && role.rank() >= OrganizationRole.ADMIN.rank()) {
            throw new TrigridException(ErrorCode.ACCESS_DENIED, "Admins cannot invite ADMIN/OWNER members.");
        }
        String email = normalizeEmail(rawEmail);
        // Duplicate membership (only decidable when the invited user already has an account).
        userRepository.findByNormalizedEmail(email).ifPresent(invited -> {
            if (memberRepository.existsByOrganizationIdAndUserId(organizationId, invited.getId())) {
                throw new TrigridException(ErrorCode.MEMBER_ALREADY_EXISTS);
            }
        });
        expireStaleInvitations(organizationId);
        if (invitationRepository.existsByOrganizationIdAndEmailIgnoreCaseAndStatus(
                organizationId, email, OrganizationInvitation.Status.PENDING)) {
            throw new TrigridException(ErrorCode.INVITATION_ALREADY_EXISTS);
        }
        String token = generateToken();
        Instant expiresAt = clock.instant().plus(invitationTtlDays, ChronoUnit.DAYS);
        OrganizationInvitation invitation = invitationRepository.saveAndFlush(new OrganizationInvitation(
                organizationId, email, role, hashToken(token), expiresAt, userId));
        String link = frontendBaseUrl + "/invitations/accept?token=" + token;
        // Audit carries email/role only: never the raw token or the link.
        recordAudit(userId, organizationId, AuditActionType.MEMBER_INVITED,
                AuditResourceType.ORGANIZATION_INVITATION, invitation.getId(), email,
                Map.of("email", email, "role", role.name()));
        log.info("Organization invitation created organizationId={} invitationId={} role={}",
                organizationId, invitation.getId(), role);
        return new OrganizationDtos.CreatedInvitationResponse(
                invitation.getId(), organizationId, email, role,
                invitation.getStatus().name(), expiresAt, token, link);
    }

    @Transactional
    public List<OrganizationDtos.InvitationResponse> listInvitations(UUID userId, UUID organizationId) {
        requireMemberWithPermission(userId, organizationId, OrganizationPermission.MANAGE_MEMBERS);
        expireStaleInvitations(organizationId);
        return invitationRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId).stream()
                .map(this::toInvitationResponse).toList();
    }

    /** Pending invitations addressed to the authenticated user's email (for the invitee UI). */
    @Transactional
    public List<OrganizationDtos.InvitationResponse> myInvitations(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new TrigridException(ErrorCode.RESOURCE_NOT_FOUND));
        String email = normalizeEmail(user.getEmail());
        List<OrganizationInvitation> pending = invitationRepository
                .findByEmailAndStatusOrderByCreatedAtDesc(email, OrganizationInvitation.Status.PENDING);
        Instant now = clock.instant();
        return pending.stream()
                .filter(inv -> {
                    if (inv.isExpiredAt(now)) {
                        inv.markExpired();
                        invitationRepository.saveAndFlush(inv);
                        return false;
                    }
                    return true;
                })
                .map(this::toInvitationResponse).toList();
    }

    @Transactional
    public void cancelInvitation(UUID userId, UUID organizationId, UUID invitationId) {
        requireMemberWithPermission(userId, organizationId, OrganizationPermission.MANAGE_MEMBERS);
        OrganizationInvitation invitation = invitationRepository.findById(invitationId)
                .filter(i -> i.getOrganizationId().equals(organizationId))
                .orElseThrow(() -> new TrigridException(ErrorCode.INVITATION_NOT_FOUND));
        expireIfStale(invitation);
        if (invitation.getStatus() != OrganizationInvitation.Status.PENDING) {
            throw new TrigridException(ErrorCode.INVITATION_NOT_PENDING);
        }
        invitation.markCancelled(clock.instant());
        invitationRepository.saveAndFlush(invitation);
        recordAudit(userId, organizationId, AuditActionType.INVITATION_CANCELLED,
                AuditResourceType.ORGANIZATION_INVITATION, invitationId, invitation.getEmail(),
                Map.of("email", invitation.getEmail(), "role", invitation.getRole().name()));
    }

    /** Preview (org name/email/role) for the accept page; creates no membership. */
    @Transactional
    public OrganizationDtos.InvitationPreviewResponse preview(String rawToken) {
        OrganizationInvitation invitation = loadRedeemableInvitation(rawToken);
        String orgName = organizationRepository.findById(invitation.getOrganizationId())
                .map(Organization::getName).orElse("an organization");
        return new OrganizationDtos.InvitationPreviewResponse(
                invitation.getOrganizationId(), orgName, invitation.getEmail(),
                invitation.getRole(), invitation.getExpiresAt());
    }

    @Transactional
    public OrganizationDtos.MemberResponse acceptInvitation(UUID userId, String rawToken) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new TrigridException(ErrorCode.RESOURCE_NOT_FOUND));
        OrganizationInvitation invitation = loadRedeemableInvitation(rawToken);
        requireEmailMatches(invitation, user);
        if (memberRepository.existsByOrganizationIdAndUserId(invitation.getOrganizationId(), userId)) {
            throw new TrigridException(ErrorCode.MEMBER_ALREADY_EXISTS);
        }
        Instant now = clock.instant();
        OrganizationMember member;
        try {
            member = memberRepository.saveAndFlush(new OrganizationMember(
                    invitation.getOrganizationId(), userId, invitation.getRole(),
                    invitation.getInvitedBy(), now));
        } catch (DataIntegrityViolationException ex) {
            throw new TrigridException(ErrorCode.MEMBER_ALREADY_EXISTS,
                    ErrorCode.MEMBER_ALREADY_EXISTS.defaultMessage(), ex);
        }
        invitation.markAccepted(userId, now);
        invitationRepository.saveAndFlush(invitation);
        recordAudit(userId, invitation.getOrganizationId(), AuditActionType.MEMBER_JOINED,
                AuditResourceType.ORGANIZATION_MEMBER, userId, user.getEmail(),
                Map.of("role", invitation.getRole().name(),
                        "invitedBy", invitation.getInvitedBy() == null ? "" : String.valueOf(invitation.getInvitedBy())));
        log.info("Organization invitation accepted organizationId={} userId={} role={}",
                invitation.getOrganizationId(), userId, invitation.getRole());
        return toMemberResponse(member);
    }

    @Transactional
    public void rejectInvitation(UUID userId, String rawToken) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new TrigridException(ErrorCode.RESOURCE_NOT_FOUND));
        OrganizationInvitation invitation = loadRedeemableInvitation(rawToken);
        requireEmailMatches(invitation, user);
        invitation.markRejected(clock.instant());
        invitationRepository.saveAndFlush(invitation);
        recordAudit(userId, invitation.getOrganizationId(), AuditActionType.INVITATION_REJECTED,
                AuditResourceType.ORGANIZATION_INVITATION, invitation.getId(), invitation.getEmail(),
                Map.of("email", invitation.getEmail(), "role", invitation.getRole().name()));
    }

    // ---------- helpers ----------

    private OrganizationInvitation loadRedeemableInvitation(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new TrigridException(ErrorCode.INVITATION_INVALID);
        }
        OrganizationInvitation invitation = invitationRepository.findByTokenHash(hashToken(rawToken.trim()))
                .orElseThrow(() -> new TrigridException(ErrorCode.INVITATION_INVALID));
        if (invitation.getStatus() == OrganizationInvitation.Status.EXPIRED
                || (invitation.getStatus() == OrganizationInvitation.Status.PENDING
                        && expireIfStale(invitation))) {
            throw new TrigridException(ErrorCode.INVITATION_EXPIRED);
        }
        if (invitation.getStatus() != OrganizationInvitation.Status.PENDING) {
            // Reused/consumed token: fail closed without revealing prior state details.
            throw new TrigridException(ErrorCode.INVITATION_INVALID, "Invitation token is invalid or already used.");
        }
        return invitation;
    }

    private void requireEmailMatches(OrganizationInvitation invitation, User user) {
        if (!normalizeEmail(user.getEmail()).equals(normalizeEmail(invitation.getEmail()))) {
            throw new TrigridException(ErrorCode.INVITATION_EMAIL_MISMATCH);
        }
    }

    private boolean expireIfStale(OrganizationInvitation invitation) {
        if (invitation.isExpiredAt(clock.instant())) {
            invitation.markExpired();
            invitationRepository.saveAndFlush(invitation);
            return true;
        }
        return false;
    }

    private void expireStaleInvitations(UUID organizationId) {
        Instant now = clock.instant();
        invitationRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId).stream()
                .filter(i -> i.isExpiredAt(now))
                .forEach(i -> {
                    i.markExpired();
                    invitationRepository.saveAndFlush(i);
                });
    }

    private OrganizationRole requireMember(UUID userId, UUID organizationId) {
        Optional<OrganizationRole> role = roleOf(userId, organizationId);
        if (role.isEmpty()) {
            recordAuditDenied(userId, organizationId, AuditActionType.AUTHORIZATION_FAILURE,
                    Map.of("via", "requireMember"));
            throw new TrigridException(ErrorCode.ORGANIZATION_NOT_FOUND);
        }
        return role.get();
    }

    private OrganizationRole requireMemberWithPermission(
            UUID userId, UUID organizationId, OrganizationPermission permission) {
        OrganizationRole role = requireMember(userId, organizationId);
        if (!role.hasPermission(permission)) {
            recordAuditDenied(userId, organizationId, AuditActionType.ACCESS_DENIED,
                    Map.of("permission", permission.name()));
            throw new TrigridException(ErrorCode.ACCESS_DENIED);
        }
        return role;
    }

    // ---------- Phase 11 audit recording ----------

    private void recordAudit(
            UUID actorId,
            UUID organizationId,
            AuditActionType action,
            AuditResourceType resourceType,
            UUID resourceId,
            String resourceName,
            Map<String, Object> metadata) {
        if (auditRecorderPort != null) {
            auditRecorderPort.record(AuditRecorderPort.AuditEventCommand.of(
                    actorId, organizationId, action, resourceType, resourceId, resourceName)
                    .withMetadata(metadata));
        }
    }

    private void recordAuditDenied(
            UUID actorId, UUID organizationId, AuditActionType action, Map<String, Object> metadata) {
        if (auditRecorderPort != null) {
            auditRecorderPort.recordDenied(AuditRecorderPort.AuditEventCommand.of(
                    actorId, organizationId, action, AuditResourceType.ORGANIZATION, organizationId, null)
                    .withMetadata(metadata));
        }
    }

    private String emailOf(UUID userId) {
        return userId == null ? null
                : userRepository.findById(userId).map(User::getEmail).orElse(null);
    }

    private Organization loadOrganization(UUID organizationId) {
        return organizationRepository.findById(organizationId)
                .orElseThrow(() -> new TrigridException(ErrorCode.ORGANIZATION_NOT_FOUND));
    }

    private static void validateName(String name) {
        if (name == null || name.trim().isEmpty() || name.trim().length() > MAX_NAME_LENGTH) {
            throw new ValidationException(List.of(new FieldViolation(
                    "name", "must be between 1 and " + MAX_NAME_LENGTH + " characters")));
        }
    }

    private static String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new ValidationException(List.of(new FieldViolation("email", "is required")));
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String generateToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private OrganizationDtos.OrganizationResponse toResponse(
            Organization org, OrganizationRole role, long memberCount) {
        return new OrganizationDtos.OrganizationResponse(
                org.getId(), org.getName(), org.getDescription(), org.getOwnerId(),
                role, memberCount, org.getCreatedAt(), org.getUpdatedAt());
    }

    private OrganizationDtos.MemberResponse toMemberResponse(OrganizationMember member) {
        return toMemberResponse(member, userRepository.findById(member.getUserId()).orElse(null));
    }

    private OrganizationDtos.MemberResponse toMemberResponse(OrganizationMember member, User user) {
        return new OrganizationDtos.MemberResponse(
                member.getId(), member.getOrganizationId(), member.getUserId(),
                user == null ? null : user.getEmail(),
                user == null ? null : user.getFullName(),
                member.getRole(), member.getInvitedBy(), member.getJoinedAt());
    }

    private OrganizationDtos.InvitationResponse toInvitationResponse(OrganizationInvitation inv) {
        return new OrganizationDtos.InvitationResponse(
                inv.getId(), inv.getOrganizationId(), inv.getEmail(), inv.getRole(),
                inv.getStatus().name(), inv.getExpiresAt(), inv.getInvitedBy(),
                inv.getRespondedAt(), inv.getCreatedAt());
    }
}
