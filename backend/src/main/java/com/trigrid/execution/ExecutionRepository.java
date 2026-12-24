package com.trigrid.execution;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persistence access for executions; owner checks traverse the workflow row. */
public interface ExecutionRepository extends JpaRepository<Execution, UUID>, JpaSpecificationExecutor<Execution> {

    Optional<Execution> findByWorkflowIdAndIdempotencyKey(UUID workflowId, String idempotencyKey);

    @Query("""
            select e
            from Execution e
            where e.id = :id
              and exists (
                  select 1
                  from Workflow w
                  where w.id = e.workflowId
                    and w.ownerId = :ownerId
                    and w.deletedAt is null
              )
            """)
    Optional<Execution> findOwnedById(@Param("id") UUID id, @Param("ownerId") UUID ownerId);

    @Query("""
            select count(e)
            from Execution e
            where e.workflowId = :workflowId
              and e.status in :statuses
            """)
    long countByWorkflowIdAndStatusIn(
            @Param("workflowId") UUID workflowId,
            @Param("statuses") java.util.Collection<ExecutionStatus> statuses);

    @Query("""
            select e
            from Execution e
            where e.status = com.trigrid.execution.ExecutionStatus.PENDING
              and e.createdAt < :cutoff
            order by e.createdAt asc
            """)
    java.util.List<Execution> findStalePending(@Param("cutoff") Instant cutoff);

    @Query("""
            select e
            from Execution e
            where e.status in (
                  com.trigrid.execution.ExecutionStatus.RUNNING,
                  com.trigrid.execution.ExecutionStatus.RETRYING
              )
              and e.startedAt < :cutoff
            """)
    java.util.List<Execution> findTimedOut(@Param("cutoff") Instant cutoff);
}
