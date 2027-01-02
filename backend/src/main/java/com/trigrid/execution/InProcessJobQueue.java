package com.trigrid.execution;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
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
 * <p>Jobs are submitted to bounded daemon worker threads backed by a bounded
 * queue: when the queue is full the job is rejected and its durable task (if
 * any) is rescheduled instead of memory growing without bound. The consumer
 * and task service are resolved lazily through an {@link ObjectProvider} to
 * avoid a bean cycle with the engine. Durable state stays in PostgreSQL;
 * this queue is only a wake-up mechanism.</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "trigrid.queue", havingValue = "inprocess", matchIfMissing = true)
public class InProcessJobQueue implements ExecutionJobQueue {

    /** Max queued wake-ups before producers are told to reschedule their durable task. */
    static final int MAX_QUEUED_JOBS = 1024;

    private final ObjectProvider<ExecutionJobConsumer> consumerProvider;
    private final ObjectProvider<DurableTaskService> taskServiceProvider;
    private final ExecutorService workers;
    private final ScheduledExecutorService scheduler;

    @Autowired
    public InProcessJobQueue(
            ObjectProvider<ExecutionJobConsumer> consumerProvider,
            ObjectProvider<DurableTaskService> taskServiceProvider,
            com.trigrid.config.ExecutionProperties properties) {
        this.consumerProvider = consumerProvider;
        this.taskServiceProvider = taskServiceProvider;
        int threads = properties.workerThreads();
        AtomicInteger counter = new AtomicInteger();
        this.workers = new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(MAX_QUEUED_JOBS),
                runnable -> {
                    Thread thread = new Thread(runnable, "trigrid-execution-" + counter.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
        this.scheduler = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(runnable -> {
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
        try {
            workers.execute(() -> {
                completeTask(job);
                try {
                    ExecutionJobConsumer consumer = consumerProvider.getObject();
                    consumer.consume(job);
                } catch (RuntimeException ex) {
                    log.error("Execution job failed unexpectedly executionId={}", job.executionId(), ex);
                }
            });
        } catch (RejectedExecutionException ex) {
            log.warn("Execution job queue full; rescheduling task executionId={} taskId={}",
                    job.executionId(), job.taskId());
            rescheduleTask(job.taskId(), ex);
        }
    }

    /**
     * A worker has picked the job up, so the durable task that woke it can be
     * completed. The engine's execution lease claim remains the guard against
     * double execution if a duplicate wake-up arrives later.
     */
    private void completeTask(ExecutionJob job) {
        if (job.taskId() == null || taskServiceProvider == null) {
            return;
        }
        try {
            taskServiceProvider.getObject().complete(job.taskId());
        } catch (RuntimeException ex) {
            log.warn("Failed to complete durable task on pickup taskId={} executionId={} errorType={}",
                    job.taskId(), job.executionId(), ex.getClass().getSimpleName());
        }
    }

    private void rescheduleTask(UUID taskId, RuntimeException cause) {
        if (taskId == null || taskServiceProvider == null) {
            return;
        }
        try {
            taskServiceProvider.getObject().reschedule(
                    taskId, Instant.now().plusSeconds(5), cause.getClass().getSimpleName());
        } catch (RuntimeException ex) {
            log.warn("Failed to reschedule rejected task taskId={} errorType={}",
                    taskId, ex.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
        workers.shutdownNow();
    }
}
