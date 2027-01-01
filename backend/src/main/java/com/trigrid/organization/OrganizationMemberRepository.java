package com.trigrid.organization;

import com.trigrid.common.security.OrganizationRole;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrganizationMemberRepository extends JpaRepository<OrganizationMember, UUID> {

    Optional<OrganizationMember> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    List<OrganizationMember> findByOrganizationIdOrderByJoinedAtAsc(UUID organizationId);

    List<OrganizationMember> findByUserIdOrderByJoinedAtAsc(UUID userId);

    List<OrganizationMember> findByOrganizationIdInAndUserId(Collection<UUID> organizationIds, UUID userId);

    boolean existsByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    long countByOrganizationId(UUID organizationId);

    /** Phase 12: batch member counts for list views (avoids one count query per organization). */
    @Query("""
            select m.organizationId, count(m)
            from OrganizationMember m
            where m.organizationId in :organizationIds
            group by m.organizationId
            """)
    List<Object[]> countByOrganizationIdInGrouped(@Param("organizationIds") Collection<UUID> organizationIds);

    void deleteByOrganizationId(UUID organizationId);

    default boolean existsByOrganizationIdAndUserIdAndRole(UUID organizationId, UUID userId, OrganizationRole role) {
        return findByOrganizationIdAndUserId(organizationId, userId)
                .map(m -> m.getRole() == role).orElse(false);
    }
}
