package com.trigrid.execution;

import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import java.util.Map;
import java.util.Set;

/**
 * Enforces legal execution status transitions per 06_WORKFLOW_ENGINE.md §9.
 */
public final class ExecutionStateMachine {

    private static final Map<ExecutionStatus, Set<ExecutionStatus>> ALLOWED = Map.of(
            ExecutionStatus.PENDING, Set.of(ExecutionStatus.RUNNING, ExecutionStatus.CANCELLED),
            ExecutionStatus.RUNNING, Set.of(
                    ExecutionStatus.RETRYING,
                    ExecutionStatus.SUCCESS,
                    ExecutionStatus.FAILED,
                    ExecutionStatus.CANCELLED),
            ExecutionStatus.RETRYING, Set.of(
                    ExecutionStatus.RUNNING,
                    ExecutionStatus.FAILED,
                    ExecutionStatus.CANCELLED),
            ExecutionStatus.SUCCESS, Set.of(),
            ExecutionStatus.FAILED, Set.of(),
            ExecutionStatus.CANCELLED, Set.of());

    private ExecutionStateMachine() {}

    public static boolean canTransition(ExecutionStatus from, ExecutionStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static void assertTransition(ExecutionStatus from, ExecutionStatus to) {
        if (!canTransition(from, to)) {
            throw new TrigridException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Illegal execution transition from " + from + " to " + to);
        }
    }
}

