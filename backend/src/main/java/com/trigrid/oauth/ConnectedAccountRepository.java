package com.trigrid.oauth;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Owner-scoped persistence for connected accounts. Never fetch by id alone. */
public interface ConnectedAccountRepository extends JpaRepository<ConnectedAccount, UUID> {

    List<ConnectedAccount> findByOwnerIdOrderByCreatedAtDesc(UUID ownerId);

    List<ConnectedAccount> findByOrganizationIdInOrderByCreatedAtDesc(Collection<UUID> organizationIds);

    List<ConnectedAccount> findByOrganizationIdInAndProviderOrderByCreatedAtDesc(Collection<UUID> organizationIds, OAuthProvider provider);

    List<ConnectedAccount> findByOwnerIdAndProviderOrderByCreatedAtDesc(UUID ownerId, OAuthProvider provider);

    Optional<ConnectedAccount> findByIdAndOwnerId(UUID id, UUID ownerId);

    boolean existsByIdAndOwnerId(UUID id, UUID ownerId);

    boolean existsByIdAndOwnerIdAndProvider(UUID id, UUID ownerId, OAuthProvider provider);

    Optional<ConnectedAccount> findByOwnerIdAndProviderAndExternalAccountId(
            UUID ownerId, OAuthProvider provider, String externalAccountId);
}
