package com.trigrid.engine;

import java.time.Duration;

/**
 * Calculates exponential backoff with jitter and decides whether a failed step retries.
 */
public interface RetryManager {

    Duration delayFor(int retryNumber, RetryPolicy policy);
}

