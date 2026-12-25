package com.trigrid.execution;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Execution e where e.id = :id")
    Optional<Execution> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            select e from Execution e
            where e.status = com.trigrid.execution.ExecutionStatus.RETRYING
              and e.nextRetryAt is not null and e.nextRetryAt <= :now
            order by e.nextRetryAt asc
            """)
    java.util.List<Execution> findDueRetries(@Param("now") Instant now);

    @Query("""
            select e from Execution e
            where e.status = com.trigrid.execution.ExecutionStatus.RUNNING
              and (e.leaseExpiresAt is null or e.leaseExpiresAt < :now)
            order by e.updatedAt asc
            """)
    java.util.List<Execution> findExpiredLeaseRunning(@Param("now") Instant now);

    String OWNER_EXISTS = """
            exists (select 1 from Workflow w where w.id = e.workflowId
                    and w.ownerId = :ownerId and w.deletedAt is null)
            """;

    @Query("select count(e) from Execution e where " + OWNER_EXISTS + " and e.status = :status")
    long countByOwnerAndStatus(@Param("ownerId") UUID ownerId, @Param("status") ExecutionStatus status);

    @Query("select count(e) from Execution e where " + OWNER_EXISTS)
    long countByOwner(@Param("ownerId") UUID ownerId);

    @Query("select avg(e.durationMs) from Execution e where " + OWNER_EXISTS + " and e.status = "
            + "com.trigrid.execution.ExecutionStatus.SUCCESS and e.durationMs is not null")
    Double avgDurationByOwner(@Param("ownerId") UUID ownerId);

    @Query("select e from Execution e where " + OWNER_EXISTS + " and e.status = "
            + "com.trigrid.execution.ExecutionStatus.FAILED order by e.createdAt desc")
    Page<Execution> findFailedByOwner(@Param("ownerId") UUID ownerId, Pageable pageable);

    @Query("select count(e) from Execution e where " + OWNER_EXISTS + " and e.failureKind = :kind")
    long countByOwnerAndFailureKind(@Param("ownerId") UUID ownerId, @Param("kind") FailureKind kind);

    @Query("select count(e) from Execution e where " + OWNER_EXISTS + " and e.recoveryCount > 0")
    long countRecoveredByOwner(@Param("ownerId") UUID ownerId);

    @Query("select count(e) from Execution e where " + OWNER_EXISTS
            + " and (e.retryOfExecutionId is not null or e.currentAttempt > 1)")
    long countRetriedByOwner(@Param("ownerId") UUID ownerId);
}
