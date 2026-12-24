package com.trigrid.execution;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * MVP in-process job queue adapter behind {@link ExecutionJobQueue}.
 *
 * <p>Jobs are submitted to bounded daemon worker threads. The consumer is
 * resolved lazily through an {@link ObjectProvider} to avoid a bean cycle with
 * the engine. Durable state stays in PostgreSQL; this queue is only a wake-up
 * mechanism.</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "trigrid.queue", havingValue = "inprocess", matchIfMissing = true)
public class InProcessJobQueue implements ExecutionJobQueue {

    private final ObjectProvider<ExecutionJobConsumer> consumerProvider;
    private final ExecutorService workers;
    private final ScheduledExecutorService scheduler;

    @Autowired
    public InProcessJobQueue(
            ObjectProvider<ExecutionJobConsumer> consumerProvider,
            com.trigrid.config.ExecutionProperties properties) {
        this.consumerProvider = consumerProvider;
        int threads = properties.workerThreads();
        AtomicInteger counter = new AtomicInteger();
        this.workers = Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "trigrid-execution-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "trigrid-execution-scheduler");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override
    public void enqueue(ExecutionJob job) {
        submit(job);
    }

    @Override
    public void enqueueDelayed(ExecutionJob job, Instant notBefore) {
        long delayMs = Math.max(0L, notBefore.toEpochMilli() - System.currentTimeMillis());
        scheduler.schedule(() -> submit(job), delayMs, TimeUnit.MILLISECONDS);
    }

    private void submit(ExecutionJob job) {
        workers.execute(() -> {
            try {
                ExecutionJobConsumer consumer = consumerProvider.getObject();
                consumer.consume(job);
            } catch (RuntimeException ex) {
                log.error("Execution job failed unexpectedly executionId={}", job.executionId(), ex);
            }
        });
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
        workers.shutdownNow();
    }
}
