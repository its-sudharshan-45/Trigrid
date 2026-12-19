package com.trigrid.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trigrid.common.exception.TrigridException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ExecutionStateMachineTest {

    @ParameterizedTest
    @CsvSource({
        "PENDING, RUNNING, true",
        "PENDING, CANCELLED, true",
        "PENDING, SUCCESS, false",
        "PENDING, FAILED, false",
        "PENDING, RETRYING, false",
        "RUNNING, SUCCESS, true",
        "RUNNING, RETRYING, true",
        "RUNNING, FAILED, true",
        "RUNNING, CANCELLED, true",
        "RETRYING, RUNNING, true",
        "RETRYING, FAILED, true",
        "RETRYING, CANCELLED, true",
        "RETRYING, SUCCESS, false",
        "SUCCESS, RUNNING, false",
        "FAILED, RUNNING, false",
        "CANCELLED, RUNNING, false"
    })
    void assertTransition_enforcesStateMachine(
            ExecutionStatus from, ExecutionStatus to, boolean allowed) {
        assertThat(ExecutionStateMachine.canTransition(from, to)).isEqualTo(allowed);
        if (!allowed) {
            assertThatThrownBy(() -> ExecutionStateMachine.assertTransition(from, to))
                    .isInstanceOf(TrigridException.class);
        }
    }
}

