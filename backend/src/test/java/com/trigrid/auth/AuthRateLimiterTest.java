package com.trigrid.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class AuthRateLimiterTest {

    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-31T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void allowsUpToLimitPerClientThenBlocks() {
        AuthRateLimiter limiter = new AuthRateLimiter(true, 3, FIXED);
        assertThat(limiter.tryAcquire("203.0.113.7")).isTrue();
        assertThat(limiter.tryAcquire("203.0.113.7")).isTrue();
        assertThat(limiter.tryAcquire("203.0.113.7")).isTrue();
        assertThat(limiter.tryAcquire("203.0.113.7")).isFalse();
        // A different client is unaffected.
        assertThat(limiter.tryAcquire("203.0.113.8")).isTrue();
    }

    @Test
    void disabledLimiterAlwaysAllows() {
        AuthRateLimiter limiter = new AuthRateLimiter(false, 1, FIXED);
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.tryAcquire("203.0.113.7")).isTrue();
        }
    }

    @Test
    void blankKeyIsAllowedWhenDisabledOrMissing() {
        AuthRateLimiter limiter = new AuthRateLimiter(true, 1, FIXED);
        assertThat(limiter.tryAcquire(null)).isTrue();
        assertThat(limiter.tryAcquire(" ")).isTrue();
    }
}
