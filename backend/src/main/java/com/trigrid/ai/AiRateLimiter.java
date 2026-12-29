package com.trigrid.ai;

import com.trigrid.config.TrigridProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Phase 9: per-user fixed-window limiter for AI endpoints (in-process, mirrors WebhookRateLimiter). */
@Component
public class AiRateLimiter {

    private static final long WINDOW_SECONDS = 60;

    private record Bucket(long windowStartEpochSecond, int count) {}

    private final Map<UUID, Bucket> buckets = new ConcurrentHashMap<>();
    private final int perMinute;
    private final Clock clock;

    @Autowired
    public AiRateLimiter(TrigridProperties properties, Clock clock) {
        TrigridProperties.AiProperties ai = properties == null ? null : properties.ai();
        this.perMinute = ai == null ? 10 : ai.requestsPerMinute();
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    AiRateLimiter(int perMinute, Clock clock) {
        this.perMinute = Math.max(1, perMinute);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Returns true when allowed (and consumes one unit). */
    public boolean tryAcquire(UUID ownerId) {
        if (ownerId == null) {
            return false;
        }
        long now = clock.instant().getEpochSecond();
        long windowStart = now - (now % WINDOW_SECONDS);
        boolean[] allowed = {false};
        buckets.compute(ownerId, (key, existing) -> {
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
            buckets.entrySet().removeIf(e -> Instant.ofEpochSecond(e.getValue().windowStartEpochSecond()).isBefore(cutoff));
        }
        return allowed[0];
    }
}
