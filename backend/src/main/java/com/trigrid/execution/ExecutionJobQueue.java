package com.trigrid.execution;

import java.time.Instant;

/**
 * Port for asynchronous execution job dispatch.
 * MVP uses {@link InProcessJobQueue}; Advanced versions plug in Kafka/Redis without changing the engine.
 */
public interface ExecutionJobQueue {

    void enqueue(ExecutionJob job);

    void enqueueDelayed(ExecutionJob job, Instant notBefore);
}

