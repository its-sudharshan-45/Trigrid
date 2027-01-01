package com.trigrid.auth;

import com.trigrid.config.TrigridProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Phase 12: per-client fixed-window limiter for unauthenticated auth endpoints
 * (register/login/Google sign-in), mirroring {@code WebhookRateLimiter} /
 * {@code AiRateLimiter}. In-process per instance (no Redis in this deployment);
 * enforced in production via {@code application-prod.yml}
 * ({@code trigrid.rate-limits.enabled=true}). Keys are caller-remote addresses
 * supplied by the controller — forwarding headers are deliberately not trusted.
 */
@Component
public class AuthRateLimiter {

    private static final long WINDOW_SECONDS = 60;

    private record Bucket(long windowStartEpochSecond, int count) {}

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final boolean enabled;
    private final int perMinute;
    private final Clock clock;

    @Autowired
    public AuthRateLimiter(TrigridProperties properties, Clock clock) {
        TrigridProperties.RateLimitProperties rl = properties == null ? null : properties.rateLimits();
        this.enabled = rl != null && rl.enabled();
        this.perMinute = rl == null ? 10 : Math.max(1, rl.authPerMinute());
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    AuthRateLimiter(boolean enabled, int perMinute, Clock clock) {
        this.enabled = enabled;
        this.perMinute = Math.max(1, perMinute);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Returns true when allowed (and consumes one unit). Disabled limiter always allows. */
    public boolean tryAcquire(String clientKey) {
        if (!enabled || clientKey == null || clientKey.isBlank()) {
            return true;
        }
        long now = clock.instant().getEpochSecond();
        long windowStart = now - (now % WINDOW_SECONDS);
        boolean[] allowed = {false};
        buckets.compute(clientKey, (key, existing) -> {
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
            buckets.entrySet().removeIf(
                    e -> Instant.ofEpochSecond(e.getValue().windowStartEpochSecond()).isBefore(cutoff));
        }
        return allowed[0];
    }
}
