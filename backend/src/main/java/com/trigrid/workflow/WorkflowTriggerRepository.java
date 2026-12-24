package com.trigrid.workflow;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence access for workflow triggers.
 *
 * <p>Owner-facing operations traverse the owning workflow and exclude soft-deleted
 * workflows. The webhook lookup is the one intentionally ownerless query: it is
 * keyed by the hashed capability token and still requires an enabled trigger on an
 * active, non-deleted workflow.</p>
 */
public interface WorkflowTriggerRepository extends JpaRepository<WorkflowTrigger, UUID> {

    Optional<WorkflowTrigger> findByIdAndWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
            UUID id, UUID workflowId, UUID ownerId);

    Optional<WorkflowTrigger> findByWorkflowIdAndNodeIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
            UUID workflowId, String nodeId, UUID ownerId);

    List<WorkflowTrigger> findByWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
            UUID workflowId, UUID ownerId);

    @Query("""
            select t
            from WorkflowTrigger t
            join fetch t.workflow w
            where t.webhookTokenHash = :tokenHash
              and t.enabled = true
              and w.status = com.trigrid.workflow.WorkflowStatus.ACTIVE
              and w.deletedAt is null
            """)
    Optional<WorkflowTrigger> findActiveWebhookByTokenHash(@Param("tokenHash") String tokenHash);

    /**
     * Ownerless webhook lookup that does not filter on workflow status, so ingestion
     * can distinguish an unknown token ({@code 404}) from a known token on an
     * inactive workflow ({@code 409 WORKFLOW_NOT_ACTIVE}). Soft-deleted workflows
     * are still excluded.
     */
    @Query("""
            select t
            from WorkflowTrigger t
            join fetch t.workflow w
            where t.webhookTokenHash = :tokenHash
              and w.deletedAt is null
            """)
    Optional<WorkflowTrigger> findByWebhookTokenHash(@Param("tokenHash") String tokenHash);

    /** Enabled schedule triggers whose {@code nextFireAt} has passed, oldest first. */
    @Query("""
            select t
            from WorkflowTrigger t
            join fetch t.workflow w
            left join fetch w.activeVersion
            where t.type = com.trigrid.workflow.WorkflowTriggerType.SCHEDULE
              and t.enabled = true
              and t.nextFireAt is not null
              and t.nextFireAt <= :now
              and w.status = com.trigrid.workflow.WorkflowStatus.ACTIVE
              and w.deletedAt is null
            order by t.nextFireAt asc
            """)
    List<WorkflowTrigger> findDueSchedules(@Param("now") Instant now, Pageable pageable);
}
