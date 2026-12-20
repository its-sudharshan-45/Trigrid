package com.trigrid.workflow;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
}
