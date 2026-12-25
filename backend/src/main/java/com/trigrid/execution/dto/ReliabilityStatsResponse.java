package com.trigrid.execution.dto;

public record ReliabilityStatsResponse(
        long totalExecutions,
        long pending,
        long running,
        long retrying,
        long succeeded,
        long failed,
        long cancelled,
        double successRate,
        Double avgDurationMs,
        long retryableFailures,
        long nonRetryableFailures,
        long timeoutFailures,
        long recoveredExecutions,
        long retriedExecutions) {}
