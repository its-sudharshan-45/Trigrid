package com.trigrid.execution;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Persistence access for append-only execution logs. */
public interface ExecutionLogRepository extends JpaRepository<ExecutionLog, Long> {

    Page<ExecutionLog> findByExecutionId(UUID executionId, Pageable pageable);

    Page<ExecutionLog> findByExecutionIdAndLevel(
            UUID executionId, ExecutionLogLevel level, Pageable pageable);
}
