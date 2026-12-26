package com.trigrid.trigger;

import com.trigrid.config.TrigridProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Phase 7: per-token fixed-window rate limiter for inbound webhooks
 * (default 60/min/token, docs/07 §9). In-process per instance (no Redis in
 * this deployment); the database unique constraint remains the correctness
 * authority for execution creation. Buckets are evicted lazily so memory
 * stays bounded by active windows.
 */
@Component
public class WebhookRateLimiter {

    private static final long WINDOW_SECONDS = 60;

    private record Bucket(long windowStartEpochSecond, int count) {}

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final boolean enabled;
    private final int perMinute;
    private final Clock clock;

    @Autowired
    public WebhookRateLimiter(TrigridProperties properties, Clock clock) {
        TrigridProperties.RateLimitProperties rl = properties == null ? null : properties.rateLimits();
        this.enabled = rl == null || rl.enabled();
        this.perMinute = rl == null ? 60 : Math.max(1, rl.webhookPerMinute());
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public WebhookRateLimiter(boolean enabled, int perMinute, Clock clock) {
        this.enabled = enabled;
        this.perMinute = Math.max(1, perMinute);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Returns true when allowed (and consumes one unit). */
    public boolean tryAcquire(String tokenHash) {
        if (!enabled || tokenHash == null || tokenHash.isBlank()) {
            return true;
        }
        long now = clock.instant().getEpochSecond();
        long windowStart = now - (now % WINDOW_SECONDS);
        boolean[] allowed = {false};
        buckets.compute(tokenHash, (key, existing) -> {
            if (existing == null || existing.windowStartEpochSecond() != windowStart) {
                allowed[0] = true;
                return new Bucket(windowStart, 1);
            }
            if (existing.count() < perMinute) {
                allowed[0] = true;
                return new Bucket(windowStart, existing.count() + 1);
            }
            allowed[0] = false;
            return existing;
        });
        if (buckets.size() > 10_000) {
            Instant cutoff = Instant.ofEpochSecond(windowStart);
            buckets.entrySet().removeIf(e -> Instant.ofEpochSecond(e.getValue().windowStartEpochSecond())
                    .isBefore(cutoff));
        }
        return allowed[0];
    }
}
