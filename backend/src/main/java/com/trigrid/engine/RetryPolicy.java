package com.trigrid.engine;

public record RetryPolicy(
        int maxRetries,
        long initialDelayMs,
        double multiplier,
        long maxDelayMs,
        double jitter) {

    public static RetryPolicy defaults() {
        return new RetryPolicy(3, 5000L, 2.0, 60000L, 0.1);
    }
}

