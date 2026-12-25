package com.trigrid.engine;

public record RetryPolicy(
        int maxRetries,
        long initialDelayMs,
        double multiplier,
        long maxDelayMs,
        double jitter) {

    public static RetryPolicy defaults() {
        return new RetryPolicy(3, 2000L, 2.0, 60000L, 0.2);
    }

    public int maxAttempts() {
        return Math.max(1, maxRetries + 1);
    }

    /** Merge a workflow-defined policy over this base; null fields inherit. */
    public RetryPolicy overlay(Integer maxRetriesIn, Long initialDelayMsIn, Double multiplierIn, Long maxDelayMsIn, Double jitterIn) {
        int mr = maxRetriesIn == null ? this.maxRetries : Math.max(0, Math.min(maxRetriesIn, 10));
        long init = initialDelayMsIn == null ? this.initialDelayMs : Math.max(0L, initialDelayMsIn);
        double mult = multiplierIn == null || multiplierIn.isNaN() ? this.multiplier : Math.max(1.0, multiplierIn);
        long max = maxDelayMsIn == null ? this.maxDelayMs : Math.max(0L, maxDelayMsIn);
        if (max < init) max = init;
        double jit = jitterIn == null || jitterIn.isNaN() ? this.jitter : Math.max(0.0, Math.min(jitterIn, 1.0));
        return new RetryPolicy(mr, init, mult, max, jit);
    }
}

