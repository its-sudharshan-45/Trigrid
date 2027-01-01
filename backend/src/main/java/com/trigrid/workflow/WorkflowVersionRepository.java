package com.trigrid.workflow;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence access for immutable workflow versions.
 *
 * <p>Versions have no owner column of their own, so every ownership-aware query
 * traverses {@code workflow_id -> workflows.owner_id} and excludes soft-deleted
 * workflows. Versions are append-only; callers only need lookup and insert.</p>
 */
public interface WorkflowVersionRepository extends JpaRepository<WorkflowVersion, UUID> {

    Optional<WorkflowVersion> findByIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
            UUID id, UUID ownerId);

    Optional<WorkflowVersion> findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
            UUID workflowId, int versionNumber, UUID ownerId);

    List<WorkflowVersion> findByWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNullOrderByVersionNumberDesc(
            UUID workflowId, UUID ownerId);

    /** Phase 10 org-accessible variants; callers verify workflow access first. */
    Optional<WorkflowVersion> findByIdAndWorkflowDeletedAtIsNull(UUID id);

    Optional<WorkflowVersion> findByWorkflowIdAndVersionNumberAndWorkflowDeletedAtIsNull(UUID workflowId, int versionNumber);

    List<WorkflowVersion> findByWorkflowIdAndWorkflowDeletedAtIsNullOrderByVersionNumberDesc(UUID workflowId);

    /** Phase 12: batch variants for teammate-owned workflow versions in list views. */
    @Query("""
            select v
            from WorkflowVersion v
            join fetch v.workflow w
            where w.id in :workflowIds
              and w.deletedAt is null
            order by w.id asc, v.versionNumber desc
            """)
    List<WorkflowVersion> findByWorkflowIdInAndWorkflowDeletedAtIsNullOrderByVersionNumberDesc(
            @Param("workflowIds") Collection<UUID> workflowIds);

    @Query("""
            select v
            from WorkflowVersion v
            join fetch v.workflow w
            where v.id in :ids
              and w.deletedAt is null
            """)
    List<WorkflowVersion> findByIdInAndWorkflowDeletedAtIsNull(@Param("ids") Collection<UUID> ids);

    @Query("""
            select coalesce(max(v.versionNumber), 0)
            from WorkflowVersion v
            where v.workflow.id = :workflowId
              and v.workflow.ownerId = :ownerId
              and v.workflow.deletedAt is null
            """)
    int findMaxVersionNumber(
            @Param("workflowId") UUID workflowId, @Param("ownerId") UUID ownerId);

    @Query("""
            select v
            from WorkflowVersion v
            join fetch v.workflow w
            where w.id in :workflowIds
              and w.ownerId = :ownerId
              and w.deletedAt is null
            order by w.id asc, v.versionNumber desc
            """)
    List<WorkflowVersion> findOwnedVersionsForWorkflows(
            @Param("workflowIds") Collection<UUID> workflowIds,
            @Param("ownerId") UUID ownerId);

    @Query("""
            select v
            from WorkflowVersion v
            join fetch v.workflow w
            where v.id in :ids
              and w.ownerId = :ownerId
              and w.deletedAt is null
            """)
    List<WorkflowVersion> findOwnedByIds(
            @Param("ids") Collection<UUID> ids, @Param("ownerId") UUID ownerId);

    @Query("""
            select v
            from WorkflowVersion v
            join fetch v.workflow w
            where v.id = :id
              and w.ownerId = :ownerId
              and w.deletedAt is null
            """)
    Optional<WorkflowVersion> findOwnedRuntimeById(
            @Param("id") UUID id, @Param("ownerId") UUID ownerId);

    @Query("""
            select v
            from WorkflowVersion v
            join fetch v.workflow w
            where v.id = :id
            """)
    Optional<WorkflowVersion> findRuntimeById(@Param("id") UUID id);
}
