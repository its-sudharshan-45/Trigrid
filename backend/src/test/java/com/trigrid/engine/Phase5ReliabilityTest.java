package com.trigrid.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.config.ExecutionProperties;
import com.trigrid.execution.Execution;
import com.trigrid.execution.ExecutionStatus;
import com.trigrid.execution.ExecutionStep;
import com.trigrid.execution.ExecutionStepService;
import com.trigrid.execution.ExecutionTriggerType;
import com.trigrid.execution.FailureKind;
import com.trigrid.execution.StepStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class Phase5ReliabilityTest {

    private final FailureClassifier classifier = new FailureClassifier();

    @Test
    void classification_retryableVsPermanent() {
        assertThat(classifier.classify(new RetryableActionException("HTTP_503", "down"))).isEqualTo(FailureKind.RETRYABLE);
        assertThat(classifier.classify(new NonRetryableActionException("HTTP_400", "bad"))).isEqualTo(FailureKind.NON_RETRYABLE);
        assertThat(classifier.classify(new RuntimeException(new TimeoutException()))).isEqualTo(FailureKind.TIMEOUT);
        assertThat(classifier.classifyCode("EXECUTION_TIMEOUT")).isEqualTo(FailureKind.TIMEOUT);
        assertThat(classifier.classifyCode("INVALID_NODE_CONFIG")).isEqualTo(FailureKind.NON_RETRYABLE);
        assertThat(classifier.classifyCode(null)).isEqualTo(FailureKind.UNKNOWN);
    }

    @Test
    void retryEligibility_respectsMaxAttemptsAndKind() {
        assertThat(classifier.isRetryable(FailureKind.RETRYABLE, 1, 4)).isTrue();
        assertThat(classifier.isRetryable(FailureKind.RETRYABLE, 4, 4)).isFalse();
        assertThat(classifier.isRetryable(FailureKind.NON_RETRYABLE, 1, 4)).isFalse();
        assertThat(classifier.isRetryable(FailureKind.TIMEOUT, 2, 4)).isTrue();
        assertThat(classifier.isRetryable(FailureKind.UNKNOWN, 1, 4)).isFalse();
    }

    @Test
    void backoff_exponentialWithJitterBoundsAndCap() {
        // jitter 0 -> exact: 2s, 4s, 8s, 16s (spec example)
        var noJitter = new ExponentialBackoffRetryManager(() -> 0.5);
        RetryPolicy p = new RetryPolicy(4, 2000, 2.0, 60000, 0.0);
        assertThat(noJitter.delayFor(1, p)).isEqualTo(Duration.ofMillis(2000));
        assertThat(noJitter.delayFor(2, p)).isEqualTo(Duration.ofMillis(4000));
        assertThat(noJitter.delayFor(3, p)).isEqualTo(Duration.ofMillis(8000));
        assertThat(noJitter.delayFor(4, p)).isEqualTo(Duration.ofMillis(16000));

        // cap
        RetryPolicy capped = new RetryPolicy(10, 2000, 2.0, 5000, 0.0);
        assertThat(noJitter.delayFor(10, capped)).isEqualTo(Duration.ofMillis(5000));

        // jitter stays within +/-20% and below cap
        var jittery = new ExponentialBackoffRetryManager(() -> 1.0);
        RetryPolicy jp = new RetryPolicy(4, 2000, 2.0, 60000, 0.2);
        Duration d = jittery.delayFor(2, jp);
        assertThat(d.toMillis()).isBetween(3200L, 4800L);
        var low = new ExponentialBackoffRetryManager(() -> 0.0).delayFor(2, jp);
        assertThat(low.toMillis()).isBetween(3200L, 4800L);
        assertThat(low).isLessThan(d);
    }

    @Test
    void retryPolicy_overlayInheritsAndClamps() {
        RetryPolicy merged = RetryPolicy.defaults().overlay(1, null, null, null, null);
        assertThat(merged.maxRetries()).isEqualTo(1);
        assertThat(merged.initialDelayMs()).isEqualTo(2000L);
        assertThat(merged.maxAttempts()).isEqualTo(2);
        RetryPolicy clamped = RetryPolicy.defaults().overlay(99, -5L, 0.5, null, 5.0);
        assertThat(clamped.maxRetries()).isEqualTo(10);
        assertThat(clamped.initialDelayMs()).isZero();
        assertThat(clamped.jitter()).isEqualTo(1.0);
    }

    @Test
    void executionProperties_phase5DefaultsAndBounds() {
        ExecutionProperties p = new ExecutionProperties(null, null, null, null, null, null, false, null, null, null, null, null, null, null, null, null, null);
        assertThat(p.defaultMaxRetries()).isEqualTo(3);
        assertThat(p.retryInitialDelayMs()).isEqualTo(2000L);
        assertThat(p.leaseSeconds()).isEqualTo(120);
        assertThat(p.actionTimeoutSeconds()).isEqualTo(60);
        ExecutionProperties bad = new ExecutionProperties(
                null, null, null, null, null, null, false, null,
                99, -1L, 0.0, null, 9.0, 1, 0, 0, 0);
        assertThat(bad.defaultMaxRetries()).isEqualTo(10);
        assertThat(bad.leaseSeconds()).isEqualTo(10);
    }

    @Test
    void executionStateMachine_retryCycleAndCancellation() {
        assertThat(ExecutionStateMachineHack.can(com.trigrid.execution.ExecutionStatus.RUNNING,
                com.trigrid.execution.ExecutionStatus.RETRYING)).isTrue();
        assertThat(ExecutionStateMachineHack.can(com.trigrid.execution.ExecutionStatus.RETRYING,
                com.trigrid.execution.ExecutionStatus.RUNNING)).isTrue();
        assertThat(ExecutionStateMachineHack.can(com.trigrid.execution.ExecutionStatus.FAILED,
                com.trigrid.execution.ExecutionStatus.RUNNING)).isFalse();
        assertThat(ExecutionStateMachineHack.can(com.trigrid.execution.ExecutionStatus.RUNNING,
                com.trigrid.execution.ExecutionStatus.CANCELLED)).isTrue();
    }

    private static ExecutionStep stepOf(String type) {
        return new ExecutionStep(UUID.randomUUID(), "n1", type, type, 1);
    }

    // tiny local alias to avoid import noise above
    static final class ExecutionStateMachineHack {
        static boolean can(com.trigrid.execution.ExecutionStatus from, com.trigrid.execution.ExecutionStatus to) {
            return com.trigrid.execution.ExecutionStateMachine.canTransition(from, to);
        }
    }
}
