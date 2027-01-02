package com.trigrid.execution;

import java.util.UUID;

/**
 * Wake-up dispatch for one execution attempt. {@code taskId} identifies the
 * durable {@link ExecutionTask} this job came from (null for ad-hoc enqueues
 * from the trigger/retry services, which also schedule a durable task); the
 * queue completes that task only when a worker actually picks the job up, so
 * a crash while queued leaves the task CLAIMED for lease reclaim instead of
 * silently DONE.
 */
public record ExecutionJob(UUID executionId, int attempt, UUID taskId) {

    public ExecutionJob(UUID executionId, int attempt) {
        this(executionId, attempt, null);
    }
}
