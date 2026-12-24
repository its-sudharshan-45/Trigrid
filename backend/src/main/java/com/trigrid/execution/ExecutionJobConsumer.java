package com.trigrid.execution;

/** Consumer port for execution jobs, implemented by the engine module. */
public interface ExecutionJobConsumer {

    void consume(ExecutionJob job);
}
