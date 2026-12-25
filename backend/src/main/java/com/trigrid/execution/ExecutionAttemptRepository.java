package com.trigrid.execution;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExecutionAttemptRepository extends JpaRepository<ExecutionAttempt, UUID> {
    List<ExecutionAttempt> findByExecutionIdOrderByAttemptNoAsc(UUID executionId);
    Optional<ExecutionAttempt> findByExecutionIdAndAttemptNo(UUID executionId, int attemptNo);
}
