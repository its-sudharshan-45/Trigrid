package com.trigrid.integration;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Owner-scoped persistence for encrypted credentials. */
public interface CredentialRepository extends JpaRepository<Credential, UUID> {

    Optional<Credential> findByIdAndOwnerId(UUID id, UUID ownerId);

    boolean existsByOwnerIdAndNameIgnoreCase(UUID ownerId, String name);
}
