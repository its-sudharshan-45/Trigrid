package com.trigrid.execution;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

public interface ExecutionTaskRepository extends JpaRepository<ExecutionTask, UUID> {

    Optional<ExecutionTask> findByExecutionIdAndTaskTypeAndStatusIn(
            UUID executionId, String taskType, List<String> statuses);

    List<ExecutionTask> findByExecutionIdOrderByCreatedAtDesc(UUID executionId);

    @Query(value = """
            SELECT * FROM trigrid.execution_tasks
            WHERE status = 'PENDING' AND scheduled_for <= :now
            ORDER BY scheduled_for ASC
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<ExecutionTask> claimDue(@Param("now") Instant now, @Param("limit") int limit);

    @Query("select t from ExecutionTask t where t.status = 'CLAIMED' and t.leaseExpiresAt < :cutoff")
    List<ExecutionTask> findExpiredClaims(@Param("cutoff") Instant cutoff, Pageable pageable);

    @Modifying
    @Query("update ExecutionTask t set t.status='CANCELLED' where t.executionId=:id and t.status in ('PENDING','CLAIMED')")
    int cancelPendingForExecution(@Param("id") UUID executionId);
}
