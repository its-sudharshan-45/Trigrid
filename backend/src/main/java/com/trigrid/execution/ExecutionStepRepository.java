package com.trigrid.execution;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Persistence access for per-node execution steps. */
public interface ExecutionStepRepository extends JpaRepository<ExecutionStep, UUID> {

    List<ExecutionStep> findByExecutionIdOrderBySequenceNoAscIdAsc(UUID executionId);

    Optional<ExecutionStep> findByExecutionIdAndNodeId(UUID executionId, String nodeId);

    Optional<ExecutionStep> findByExecutionIdAndNodeIdAndInvocationKey(
            UUID executionId, String nodeId, String invocationKey);

    List<ExecutionStep> findByExecutionIdAndStatus(UUID executionId, StepStatus status);

    List<ExecutionStep> findByExecutionIdAndStatusIn(UUID executionId, Collection<StepStatus> statuses);

    long countByExecutionId(UUID executionId);
}
