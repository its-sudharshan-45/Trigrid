package com.trigrid.workflow;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence access for owned workflows.
 *
 * <p>Every lookup for a user-facing operation must include the owner ID and exclude
 * soft-deleted rows. The inherited unscoped CRUD methods exist only for framework
 * support and must not be used to load or mutate a user's workflow. Dynamic list
 * filtering uses specifications that always bind the owner ID and deleted filter.</p>
 */
public interface WorkflowRepository
        extends JpaRepository<Workflow, UUID>, JpaSpecificationExecutor<Workflow> {

    Optional<Workflow> findByIdAndOwnerIdAndDeletedAtIsNull(UUID id, UUID ownerId);

    /** Phase 10: unscoped-by-owner lookup; callers MUST verify organization/owner access. */
    Optional<Workflow> findByIdAndDeletedAtIsNull(UUID id);

    List<Workflow> findByOrganizationIdInAndDeletedAtIsNull(Collection<UUID> organizationIds);

    Page<Workflow> findByOwnerIdAndDeletedAtIsNull(UUID ownerId, Pageable pageable);

    Page<Workflow> findByOwnerIdAndStatusAndDeletedAtIsNull(
            UUID ownerId, WorkflowStatus status, Pageable pageable);

    List<Workflow> findAllByOwnerIdAndStatusAndDeletedAtIsNull(UUID ownerId, WorkflowStatus status);

    boolean existsByOwnerIdAndNameIgnoreCaseAndDeletedAtIsNull(UUID ownerId, String name);

    boolean existsByOwnerIdAndNameIgnoreCaseAndIdNotAndDeletedAtIsNull(
            UUID ownerId, String name, UUID excludedId);

    long countByOwnerIdAndStatusAndDeletedAtIsNull(UUID ownerId, WorkflowStatus status);

    List<Workflow> findByIdInAndOwnerIdAndDeletedAtIsNull(Collection<UUID> ids, UUID ownerId);

    /** Phase 12: batch unscoped-by-owner lookup for list enrichment; callers verify access. */
    List<Workflow> findByIdInAndDeletedAtIsNull(Collection<UUID> ids);

    boolean existsByIdAndOwnerIdAndDeletedAtIsNull(UUID id, UUID ownerId);

    @Query("""
            select w
            from Workflow w
            left join fetch w.activeVersion
            where w.id = :workflowId
              and w.deletedAt is null
            """)
    Optional<Workflow> findRuntimeById(@Param("workflowId") UUID workflowId);
}
