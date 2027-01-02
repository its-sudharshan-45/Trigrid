package com.trigrid.execution;

import com.trigrid.config.ExecutionProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * PostgreSQL-backed durable tasks. Claiming uses FOR UPDATE SKIP LOCKED in a
 * short transaction; execution happens outside any DB transaction.
 */
@Slf4j
@Service
public class DurableTaskService {

    /** Max expired claims reclaimed per recovery sweep (next sweep continues). */
    static final int RECLAIM_BATCH_SIZE = 200;

    public static final String WORKER_ID = ExecutionLifecycleService.WORKER_ID;

    private final ExecutionTaskRepository repository;
    private final ExecutionProperties properties;
    private final Clock clock;

    public DurableTaskService(ExecutionTaskRepository repository, ExecutionProperties properties, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public void scheduleExecute(UUID executionId) {
        schedule(executionId, ExecutionTask.TaskType.EXECUTE, clock.instant(), 1);
    }

    @Transactional
    public void scheduleRetry(UUID executionId, Instant when, int attemptNo) {
        schedule(executionId, ExecutionTask.TaskType.RETRY, when, attemptNo);
    }

    private void schedule(UUID executionId, ExecutionTask.TaskType type, Instant when, int attemptNo) {
        var existing = repository.findByExecutionIdAndTaskTypeAndStatusIn(
                executionId, type.name(), List.of("PENDING", "CLAIMED"));
        if (existing.isPresent()) return;
        try {
            repository.saveAndFlush(new ExecutionTask(executionId, type, when, attemptNo));
        } catch (DataIntegrityViolationException ex) {
            log.debug("Duplicate task suppressed executionId={} type={}", executionId, type);
        }
    }

    /**
     * Claims up to batchSize due tasks under FOR UPDATE SKIP LOCKED in one
     * short transaction. Call enqueue after this returns (tx committed), so no
     * DB lock is held while executing actions.
     */
    @Transactional
    public List<ExecutionTask> claimDue() {
        Instant now = clock.instant();
        Instant lease = now.plusSeconds(properties.leaseSeconds());
        List<ExecutionTask> claimed = repository.claimDue(now, properties.taskPollBatchSize());
        for (ExecutionTask t : claimed) {
            t.markClaimed(WORKER_ID, lease, now);
            repository.save(t);
        }
        return claimed;
    }

    @Transactional
    public void complete(UUID taskId) {
        repository.findById(taskId).ifPresent(t -> {
            t.markDone(clock.instant());
            repository.save(t);
        });
    }

    @Transactional
    public void reschedule(UUID taskId, Instant when, String error) {
        repository.findById(taskId).ifPresent(t -> {
            t.reschedule(when);
            repository.save(t);
        });
    }

    @Transactional
    public void cancelForExecution(UUID executionId) {
        repository.cancelPendingForExecution(executionId);
    }

    @Transactional
    public int reclaimExpiredClaims() {
        Instant now = clock.instant();
        int n = 0;
        for (ExecutionTask t : repository.findExpiredClaims(
                now, org.springframework.data.domain.PageRequest.of(0, RECLAIM_BATCH_SIZE))) {
            t.reschedule(now);
            repository.save(t);
            n++;
        }
        return n;
    }
}
