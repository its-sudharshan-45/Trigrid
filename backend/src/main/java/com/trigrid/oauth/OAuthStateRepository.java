package com.trigrid.oauth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persistence for single-use OAuth states. */
public interface OAuthStateRepository extends JpaRepository<OAuthAuthorizationState, UUID> {

    Optional<OAuthAuthorizationState> findByStateHash(String stateHash);

    /** Atomic single-consume: exactly one concurrent callback can win. */
    @Modifying
    @Query("""
            update OAuthAuthorizationState s set s.consumedAt = :now
            where s.stateHash = :hash and s.consumedAt is null and s.expiresAt > :now
            """)
    int consume(@Param("hash") String hash, @Param("now") Instant now);

    @Modifying
    @Query("delete from OAuthAuthorizationState s where s.ownerId = :ownerId and s.expiresAt < :now")
    int deleteExpiredForOwner(@Param("ownerId") UUID ownerId, @Param("now") Instant now);
}
