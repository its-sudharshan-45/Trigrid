package com.trigrid.engine;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import org.springframework.stereotype.Component;

/**
 * Exponential backoff with jitter. Delay for retry n (1-based):
 * min(maxDelay, initial * multiplier^(n-1)) adjusted by ±jitter fraction.
 * Never blocks; callers persist the resulting instant.
 */
@Component
public class ExponentialBackoffRetryManager implements RetryManager {

    private final DoubleSupplier random;

    public ExponentialBackoffRetryManager() {
        this(() -> ThreadLocalRandom.current().nextDouble());
    }

    public ExponentialBackoffRetryManager(DoubleSupplier random) {
        this.random = random;
    }

    @Override
    public Duration delayFor(int retryNumber, RetryPolicy policy) {
        if (policy == null) policy = RetryPolicy.defaults();
        int n = Math.max(1, retryNumber);
        double base = policy.initialDelayMs() * Math.pow(policy.multiplier(), n - 1);
        double capped = Math.min((double) policy.maxDelayMs(), base);
        double jitter = policy.jitter();
        if (jitter > 0) {
            double r = random.getAsDouble();
            if (Double.isNaN(r)) r = 0.5;
            r = Math.max(0.0, Math.min(1.0, r));
            capped = capped * (1.0 - jitter + 2.0 * jitter * r);
            capped = Math.min((double) policy.maxDelayMs(), Math.max(0.0, capped));
        }
        return Duration.ofMillis(Math.round(capped));
    }
}
