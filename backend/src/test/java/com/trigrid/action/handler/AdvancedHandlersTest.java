package com.trigrid.action.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.ActionContext;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.config.AdvancedWorkflowProperties;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdvancedHandlersTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final SetVariableHandler setVariable = new SetVariableHandler(mapper);
    private final TransformHandler transform = new TransformHandler(mapper);

    private ActionContext ctx(String json) throws Exception {
        return new ActionContext(mapper.readTree(json), UUID.randomUUID(), "n1", "op", UUID.randomUUID(), Map.of());
    }

    @Test
    void setVariable_returnsAssignmentsAsVariablesOutput() throws Exception {
        var result = setVariable.execute(ctx("{\"assignments\":{\"greeting\":\"PRO\",\"count\":3}}"));
        assertThat(result.output()).containsEntry("variables", Map.of("greeting", "PRO", "count", 3));
    }

    @Test
    void setVariable_validateRejectsEmptyAssignments() throws Exception {
        assertThatThrownBy(() -> setVariable.validate(mapper.readTree("{\"assignments\":{}}")))
                .isInstanceOf(InvalidNodeConfigException.class);
    }

    @Test
    void transform_validOpsProduceExpectedOutput() throws Exception {
        var result = transform.execute(ctx(
                "{\"assignments\":{\"copy\":\"x\"},\"operations\":["
                        + "{\"op\":\"UPPERCASE\",\"source\":\"ab\",\"target\":\"up\"},"
                        + "{\"op\":\"LOWERCASE\",\"source\":\"AB\",\"target\":\"down\"},"
                        + "{\"op\":\"TRIM\",\"source\":\"  hi  \",\"target\":\"trimmed\"}]}"));
        assertThat(result.output())
                .containsEntry("up", "AB")
                .containsEntry("down", "ab")
                .containsEntry("trimmed", "hi")
                .containsEntry("copy", "x");
    }

    @Test
    void transform_unknownOpRejected() throws Exception {
        assertThatThrownBy(() -> transform.execute(ctx(
                "{\"operations\":[{\"op\":\"EVAL\",\"source\":\"x\",\"target\":\"y\"}]}")))
                .isInstanceOf(com.trigrid.action.NonRetryableActionException.class);
    }

    @Test
    void advancedProperties_defaultsAndBounds() {
        var defaults = AdvancedWorkflowProperties.defaults();
        assertThat(defaults.maxLoopIterations()).isEqualTo(100);
        assertThat(defaults.maxSubWorkflowDepth()).isEqualTo(3);
        assertThat(defaults.maxParallelBranches()).isEqualTo(8);
        var clamped = new AdvancedWorkflowProperties(99999, -1, 0, 999);
        assertThat(clamped.maxLoopIterations()).isEqualTo(1000);
        assertThat(clamped.maxSubWorkflowDepth()).isEqualTo(0);
        assertThat(clamped.maxParallelBranches()).isEqualTo(1);
        assertThat(clamped.parallelWorkerThreads()).isEqualTo(32);
    }
}
