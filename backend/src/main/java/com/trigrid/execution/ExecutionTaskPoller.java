package com.trigrid.execution;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls durable tasks (short claim tx), then dispatches outside the tx.
 * The engine's lease claim is the final guard against double execution.
 */
@Slf4j
@Component
public class ExecutionTaskPoller {

    private final DurableTaskService taskService;
    private final ExecutionJobQueue jobQueue;

    public ExecutionTaskPoller(DurableTaskService taskService, ExecutionJobQueue jobQueue) {
        this.taskService = Objects.requireNonNull(taskService);
        this.jobQueue = Objects.requireNonNull(jobQueue);
    }

    @Scheduled(fixedDelayString = "${trigrid.execution.task-poll-interval-ms:1000}",
            initialDelayString = "${trigrid.execution.task-poll-initial-delay-ms:1000}")
    public void poll() {
        List<ExecutionTask> claimed;
        try {
            claimed = taskService.claimDue();
        } catch (RuntimeException ex) {
            log.warn("task poll claim failed errorType={}", ex.getClass().getSimpleName());
            return;
        }
        for (ExecutionTask task : claimed) {
            dispatch(task);
        }
    }

    void dispatch(ExecutionTask task) {
        try {
            jobQueue.enqueue(new ExecutionJob(task.getExecutionId(), Math.max(1, task.getAttemptNo())));
            taskService.complete(task.getId());
        } catch (RuntimeException ex) {
            log.warn("task dispatch failed taskId={} executionId={} errorType={}",
                    task.getId(), task.getExecutionId(), ex.getClass().getSimpleName());
        }
    }
}
