package com.trigrid.organization;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrganizationInvitationRepository extends JpaRepository<OrganizationInvitation, UUID> {

    Optional<OrganizationInvitation> findByTokenHash(String tokenHash);

    List<OrganizationInvitation> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

    List<OrganizationInvitation> findByEmailAndStatusOrderByCreatedAtDesc(String email, OrganizationInvitation.Status status);

    boolean existsByOrganizationIdAndEmailIgnoreCaseAndStatus(UUID organizationId, String email, OrganizationInvitation.Status status);

    void deleteByOrganizationId(UUID organizationId);
}
