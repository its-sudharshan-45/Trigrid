package com.trigrid.integration;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Owner-scoped persistence for integrations. */
public interface IntegrationRepository extends JpaRepository<Integration, UUID> {

    List<Integration> findByOwnerIdOrderByCreatedAtDesc(UUID ownerId);

    List<Integration> findByOrganizationIdInOrderByCreatedAtDesc(Collection<UUID> organizationIds);

    Optional<Integration> findByIdAndOwnerId(UUID id, UUID ownerId);

    boolean existsByIdAndOwnerId(UUID id, UUID ownerId);

    boolean existsByOwnerIdAndNameIgnoreCase(UUID ownerId, String name);

    boolean existsByOwnerIdAndNameIgnoreCaseAndIdNot(UUID ownerId, String name, UUID excludedId);
}
