package com.trigrid.organization;

import com.trigrid.common.security.OrganizationRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Phase 10: email invitation. Only the SHA-256 hash of the token is stored;
 * the raw token exists only in the create-invitation response (link flow).
 * Single-use: accept/reject/cancel moves it out of PENDING permanently.
 */
@Entity
@Table(name = "organization_invitations", schema = "trigrid")
public class OrganizationInvitation {

    public enum Status { PENDING, ACCEPTED, REJECTED, CANCELLED, EXPIRED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private OrganizationRole role;

    @Column(name = "token_hash", nullable = false, length = 64, unique = true)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "invited_by", nullable = false)
    private UUID invitedBy;

    @Column(name = "responded_at")
    private Instant respondedAt;

    @Column(name = "accepted_user_id")
    private UUID acceptedUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OrganizationInvitation() {}

    public OrganizationInvitation(UUID organizationId, String email, OrganizationRole role,
                                  String tokenHash, Instant expiresAt, UUID invitedBy) {
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId");
        this.email = Objects.requireNonNull(email, "email");
        this.role = Objects.requireNonNull(role, "role");
        this.tokenHash = Objects.requireNonNull(tokenHash, "tokenHash");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        this.invitedBy = Objects.requireNonNull(invitedBy, "invitedBy");
    }

    public boolean isExpiredAt(Instant now) {
        return status == Status.PENDING && expiresAt != null && now.isAfter(expiresAt);
    }

    public void markExpired() {
        if (status == Status.PENDING) {
            status = Status.EXPIRED;
        }
    }

    public void markAccepted(UUID userId, Instant now) {
        this.status = Status.ACCEPTED;
        this.acceptedUserId = userId;
        this.respondedAt = now;
    }

    public void markRejected(Instant now) {
        this.status = Status.REJECTED;
        this.respondedAt = now;
    }

    public void markCancelled(Instant now) {
        this.status = Status.CANCELLED;
        this.respondedAt = now;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
        if (status == null) status = Status.PENDING;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getEmail() { return email; }
    public OrganizationRole getRole() { return role; }
    public String getTokenHash() { return tokenHash; }
    public Status getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
    public UUID getInvitedBy() { return invitedBy; }
    public Instant getRespondedAt() { return respondedAt; }
    public UUID getAcceptedUserId() { return acceptedUserId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
