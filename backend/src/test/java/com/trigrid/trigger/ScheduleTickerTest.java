package com.trigrid.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.workflow.ScheduleTriggerCalculator;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowTrigger;
import com.trigrid.workflow.WorkflowTriggerRepository;
import com.trigrid.workflow.WorkflowTriggerType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ScheduleTickerTest {

    private final WorkflowTriggerRepository triggerRepository = mock(WorkflowTriggerRepository.class);
    private final TriggerService triggerService = mock(TriggerService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ScheduleTicker ticker = new ScheduleTicker(
            triggerRepository,
            triggerService,
            new ScheduleTriggerCalculator(),
            Clock.fixed(Instant.parse("2026-12-07T09:30:00Z"), ZoneOffset.UTC));

    @Test
    void dueScheduleFiresOnceWithIdempotencyKeyAndAdvancesNextFire() throws Exception {
        Instant scheduledFor = Instant.parse("2026-12-07T09:00:00Z");
        Instant now = Instant.parse("2026-12-07T09:30:00Z");

        Workflow workflow = mock(Workflow.class);
        UUID owner = UUID.randomUUID();
        when(workflow.getOwnerId()).thenReturn(owner);
        when(workflow.getId()).thenReturn(UUID.randomUUID());

        var config = objectMapper.readTree("""
                { "cron": "0 0 9 * * *", "timezone": "UTC" }
                """);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "trig_1", WorkflowTriggerType.SCHEDULE, config);
        trigger.updateSchedule("0 0 9 * * *", "UTC", scheduledFor);
        trigger.enable();
        org.springframework.test.util.ReflectionTestUtils.setField(
                trigger, "id", UUID.randomUUID());

        when(triggerRepository.findDueSchedules(any(), any())).thenReturn(List.of(trigger));
        when(triggerService.fire(any())).thenReturn(
                new TriggerService.ExecutionCreationResult(UUID.randomUUID(), "PENDING", false));

        int fired = ticker.runDue(now);

        assertThat(fired).isEqualTo(1);
        ArgumentCaptor<TriggerService.TriggerRequest> captor =
                ArgumentCaptor.forClass(TriggerService.TriggerRequest.class);
        verify(triggerService).fire(captor.capture());
        assertThat(captor.getValue().triggerType()).isEqualTo("SCHEDULE");
        assertThat(captor.getValue().idempotencyKey())
                .isEqualTo("schedule:" + trigger.getId() + ":" + scheduledFor.getEpochSecond());
        assertThat(captor.getValue().payload().get("scheduledFor").asText())
                .isEqualTo(scheduledFor.toString());
        assertThat(captor.getValue().payload().get("firedAt").asText()).isEqualTo(now.toString());

        // Next daily 09:00 UTC after now.
        assertThat(trigger.getNextFireAt()).isEqualTo(Instant.parse("2026-12-08T09:00:00Z"));
        assertThat(trigger.getLastFiredAt()).isEqualTo(now);
        verify(triggerRepository).saveAndFlush(trigger);
    }

    @Test
    void noDueSchedulesFiresNothing() {
        when(triggerRepository.findDueSchedules(any(), any())).thenReturn(List.of());

        assertThat(ticker.runDue(Instant.parse("2026-12-07T09:30:00Z"))).isZero();
    }
}
