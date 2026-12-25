package com.trigrid.execution;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class Phase5EntityTest {

    @Test
    void execution_retryingLifecycleKeepsFailureInfo() {
        Execution e = new Execution(UUID.randomUUID(), UUID.randomUUID(),
                ExecutionTriggerType.MANUAL, Execution.emptyPayload(), "k1");
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        e.markRunning("w1", now, now.plusSeconds(120), 1);
        e.markRetrying(now.plusSeconds(2), FailureKind.RETRYABLE, "HTTP_503", "down");
        assertThat(e.getStatus()).isEqualTo(ExecutionStatus.RETRYING);
        assertThat(e.getNextRetryAt()).isEqualTo(now.plusSeconds(2));
        assertThat(e.getErrorCode()).isEqualTo("HTTP_503");
        assertThat(e.getLeaseExpiresAt()).isNull();
        e.markRunning("w2", now.plusSeconds(2), now.plusSeconds(122), 2);
        assertThat(e.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(e.getCurrentAttempt()).isEqualTo(2);
    }

    @Test
    void step_retryingThenRunningIncrementsAttempt() {
        ExecutionStep s = new ExecutionStep(UUID.randomUUID(), "n1", "ACTION_HTTP_REQUEST", "HTTP", 1);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        s.setMaxAttempts(4);
        s.markRunning(null, now);
        assertThat(s.getAttempt()).isEqualTo(1);
        s.markRetrying("HTTP_503", "down", FailureKind.RETRYABLE, now.plusSeconds(2), now);
        assertThat(s.getStatus()).isEqualTo(StepStatus.RETRYING);
        assertThat(s.getResumeAt()).isEqualTo(now.plusSeconds(2));
        s.markRunning(null, now.plusSeconds(2));
        assertThat(s.getAttempt()).isEqualTo(2);
        assertThat(s.isOutcomeUncertain()).isFalse();
    }

    @Test
    void recoveryEligibility_expiredLeaseAndSafeTypes() {
        Execution e = new Execution(UUID.randomUUID(), UUID.randomUUID(),
                ExecutionTriggerType.MANUAL, Execution.emptyPayload(), null);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        e.markRunning("w1", now);
        assertThat(ExecutionRecoveryService.isRecoverable(e, now.plusSeconds(121), null)).isTrue();
        assertThat(ExecutionRecoveryService.isRecoverable(e, now.plusSeconds(10), null)).isFalse();
        ExecutionStep email = new ExecutionStep(UUID.randomUUID(), "n1", "ACTION_SEND_EMAIL", "Email", 1);
        assertThat(ExecutionRecoveryService.isRecoverable(e, now.plusSeconds(121), email)).isFalse();
        assertThat(ExecutionRecoveryService.isSafeToReplay(stepOf("ACTION_HTTP_REQUEST"))).isTrue();
        assertThat(ExecutionRecoveryService.isSafeToReplay(stepOf("ACTION_LOG"))).isTrue();
        assertThat(ExecutionRecoveryService.isSafeToReplay(stepOf("ACTION_SEND_EMAIL"))).isFalse();
    }

    private static ExecutionStep stepOf(String type) {
        return new ExecutionStep(UUID.randomUUID(), "n1", type, type, 1);
    }
}
