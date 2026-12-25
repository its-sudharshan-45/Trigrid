package com.trigrid.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Runtime limits for workflow execution, webhook ingestion, and HTTP actions.
 *
 * <p>Defaults mirror {@code docs/06_WORKFLOW_ENGINE.md} §18. Values are bounded
 * so misconfiguration cannot disable payload limits or the execution deadline.</p>
 */
@ConfigurationProperties(prefix = "trigrid.execution")
public record ExecutionProperties(
        Integer defaultTimeoutSeconds,
        Integer maxTimeoutSeconds,
        Integer webhookMaxPayloadBytes,
        Integer maxStepPayloadBytes,
        Integer maxHttpResponseBytes,
        List<Integer> httpAllowedPorts,
        Boolean strictExpressions,
        Integer workerThreads,
        Integer defaultMaxRetries,
        Long retryInitialDelayMs,
        Double retryMultiplier,
        Long retryMaxDelayMs,
        Double retryJitter,
        Integer leaseSeconds,
        Integer actionTimeoutSeconds,
        Integer idempotencyRetentionDays,
        Integer taskPollBatchSize) {

    public static final int DEFAULT_TIMEOUT_SECONDS = 300;
    public static final int MAX_TIMEOUT_SECONDS = 900;
    public static final int DEFAULT_WEBHOOK_PAYLOAD_BYTES = 256 * 1024;
    public static final int DEFAULT_STEP_PAYLOAD_BYTES = 64 * 1024;
    public static final int DEFAULT_HTTP_RESPONSE_BYTES = 1024 * 1024;
    public static final List<Integer> DEFAULT_HTTP_ALLOWED_PORTS = List.of(80, 443);
    public static final int DEFAULT_WORKER_THREADS = 4;
    public static final int DEFAULT_MAX_RETRIES = 3;
    public static final long DEFAULT_RETRY_INITIAL_DELAY_MS = 2000L;
    public static final double DEFAULT_RETRY_MULTIPLIER = 2.0;
    public static final long DEFAULT_RETRY_MAX_DELAY_MS = 60000L;
    public static final double DEFAULT_RETRY_JITTER = 0.2;
    public static final int DEFAULT_LEASE_SECONDS = 120;
    public static final int DEFAULT_ACTION_TIMEOUT_SECONDS = 60;
    public static final int DEFAULT_IDEMPOTENCY_RETENTION_DAYS = 30;
    public static final int DEFAULT_TASK_POLL_BATCH_SIZE = 20;

    public ExecutionProperties {
        defaultTimeoutSeconds = bounded(
                defaultTimeoutSeconds, DEFAULT_TIMEOUT_SECONDS, 1, MAX_TIMEOUT_SECONDS);
        maxTimeoutSeconds = bounded(maxTimeoutSeconds, MAX_TIMEOUT_SECONDS, 1, MAX_TIMEOUT_SECONDS);
        if (defaultTimeoutSeconds > maxTimeoutSeconds) {
            defaultTimeoutSeconds = maxTimeoutSeconds;
        }
        webhookMaxPayloadBytes = bounded(
                webhookMaxPayloadBytes, DEFAULT_WEBHOOK_PAYLOAD_BYTES, 1024, 4 * 1024 * 1024);
        maxStepPayloadBytes = bounded(
                maxStepPayloadBytes, DEFAULT_STEP_PAYLOAD_BYTES, 1024, 1024 * 1024);
        maxHttpResponseBytes = bounded(
                maxHttpResponseBytes, DEFAULT_HTTP_RESPONSE_BYTES, 1024, 10 * 1024 * 1024);
        httpAllowedPorts = normalizePorts(httpAllowedPorts);
        strictExpressions = strictExpressions != null && strictExpressions;
        workerThreads = bounded(workerThreads, DEFAULT_WORKER_THREADS, 1, 32);
        defaultMaxRetries = bounded(defaultMaxRetries, DEFAULT_MAX_RETRIES, 0, 10);
        retryInitialDelayMs = boundedLong(retryInitialDelayMs, DEFAULT_RETRY_INITIAL_DELAY_MS, 0L, 300_000L);
        retryMultiplier = retryMultiplier == null || retryMultiplier.isNaN() ? DEFAULT_RETRY_MULTIPLIER
                : Math.max(1.0, Math.min(retryMultiplier, 10.0));
        retryMaxDelayMs = boundedLong(retryMaxDelayMs, DEFAULT_RETRY_MAX_DELAY_MS, 0L, 3_600_000L);
        if (retryMaxDelayMs < retryInitialDelayMs) retryMaxDelayMs = retryInitialDelayMs;
        retryJitter = retryJitter == null || retryJitter.isNaN() ? DEFAULT_RETRY_JITTER
                : Math.max(0.0, Math.min(retryJitter, 1.0));
        leaseSeconds = bounded(leaseSeconds, DEFAULT_LEASE_SECONDS, 10, 3600);
        actionTimeoutSeconds = bounded(actionTimeoutSeconds, DEFAULT_ACTION_TIMEOUT_SECONDS, 1, 900);
        idempotencyRetentionDays = bounded(idempotencyRetentionDays, DEFAULT_IDEMPOTENCY_RETENTION_DAYS, 1, 3650);
        taskPollBatchSize = bounded(taskPollBatchSize, DEFAULT_TASK_POLL_BATCH_SIZE, 1, 200);
    }

    private static long boundedLong(Long value, long fallback, long min, long max) {
        long resolved = value == null ? fallback : value;
        return Math.max(min, Math.min(max, resolved));
    }

    private static List<Integer> normalizePorts(List<Integer> ports) {
        if (ports == null || ports.isEmpty()) {
            return DEFAULT_HTTP_ALLOWED_PORTS;
        }
        List<Integer> normalized = ports.stream()
                .filter(port -> port != null && port >= 1 && port <= 65535)
                .distinct()
                .toList();
        return normalized.isEmpty() ? DEFAULT_HTTP_ALLOWED_PORTS : normalized;
    }

    private static int bounded(Integer value, int fallback, int min, int max) {
        int resolved = value == null ? fallback : value;
        return Math.max(min, Math.min(max, resolved));
    }
}
