package com.trigrid.execution;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StepAttemptRepository extends JpaRepository<StepAttempt, UUID> {
    List<StepAttempt> findByExecutionIdOrderByCreatedAtAsc(UUID executionId);
    List<StepAttempt> findByExecutionIdAndNodeIdOrderByAttemptNoAsc(UUID executionId, String nodeId);
}
