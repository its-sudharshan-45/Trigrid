package com.trigrid.execution;

import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * MVP in-process job queue adapter behind {@link ExecutionJobQueue}.
 * Execution dispatch will be wired in Phase 4.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "trigrid.queue", havingValue = "inprocess", matchIfMissing = true)
public class InProcessJobQueue implements ExecutionJobQueue {

    @Override
    public void enqueue(ExecutionJob job) {
        log.debug("InProcessJobQueue.enqueue stub called for execution {}", job.executionId());
    }

    @Override
    public void enqueueDelayed(ExecutionJob job, Instant notBefore) {
        log.debug("InProcessJobQueue.enqueueDelayed stub called for execution {} at {}", job.executionId(), notBefore);
    }
}

