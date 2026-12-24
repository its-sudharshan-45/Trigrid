package com.trigrid.trigger;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.workflow.ScheduleTriggerCalculator;
import com.trigrid.workflow.WorkflowTrigger;
import com.trigrid.workflow.WorkflowTriggerRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Basic in-process schedule ticker: polls due enabled SCHEDULE triggers on
 * active workflows, fires each once (idempotency key
 * {@code schedule:{triggerId}:{scheduledForEpochSeconds}}), then advances
 * {@code nextFireAt} from {@code max(now, scheduledFor)}.
 */
@Slf4j
@Component
public class ScheduleTicker {

    private static final int MAX_DUE_PER_TICK = 50;

    private final WorkflowTriggerRepository triggerRepository;
    private final TriggerService triggerService;
    private final ScheduleTriggerCalculator calculator;
    private final Clock clock;

    public ScheduleTicker(
            WorkflowTriggerRepository triggerRepository,
            TriggerService triggerService,
            ScheduleTriggerCalculator calculator,
            Clock clock) {
        this.triggerRepository = Objects.requireNonNull(triggerRepository, "triggerRepository");
        this.triggerService = Objects.requireNonNull(triggerService, "triggerService");
        this.calculator = Objects.requireNonNull(calculator, "calculator");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Scheduled(
            fixedDelayString = "${trigrid.schedule.tick-interval-ms:30000}",
            initialDelayString = "${trigrid.schedule.initial-delay-ms:30000}")
    public void tick() {
        runDue(clock.instant());
    }

    /** Fires all due schedules as of {@code now}; returns how many were fired. */
    @Transactional
    public int runDue(Instant now) {
        Objects.requireNonNull(now, "now");
        List<WorkflowTrigger> due = triggerRepository.findDueSchedules(
                now, PageRequest.of(0, MAX_DUE_PER_TICK));
        int fired = 0;
        for (WorkflowTrigger trigger : due) {
            Instant scheduledFor = trigger.getNextFireAt();
            if (scheduledFor == null) {
                continue;
            }
            try {
                ObjectNode payload = JsonNodeFactory.instance.objectNode();
                payload.put("scheduledFor", scheduledFor.toString());
                payload.put("firedAt", now.toString());
                String idempotencyKey =
                        "schedule:" + trigger.getId() + ":" + scheduledFor.getEpochSecond();
                triggerService.fire(new TriggerService.TriggerRequest(
                        trigger.getWorkflow().getId(),
                        "SCHEDULE",
                        payload,
                        idempotencyKey,
                        trigger.getWorkflow().getOwnerId(),
                        null));

                Instant base = now.isAfter(scheduledFor) ? now : scheduledFor;
                ScheduleTriggerCalculator.Schedule schedule = calculator.parse(trigger.getConfig());
                Instant next =
                        (schedule.cronExpression() == null && schedule.intervalSeconds() == null)
                                ? calculator.firstFireAt(
                                        new ScheduleTriggerCalculator.Schedule(
                                                trigger.getCronExpression(),
                                                trigger.getTimezone(),
                                                null),
                                        base)
                                : calculator.firstFireAt(schedule, base);
                trigger.recordFiring(now, next);
                triggerRepository.saveAndFlush(trigger);
                fired++;
            } catch (RuntimeException ex) {
                // Leave nextFireAt untouched so the next tick retries this firing;
                // the idempotency key prevents a duplicate execution if the fire
                // actually succeeded before the failure.
                log.warn(
                        "Scheduled trigger firing failed triggerId={} scheduledFor={} errorType={}",
                        trigger.getId(),
                        scheduledFor,
                        ex.getClass().getSimpleName());
            }
        }
        return fired;
    }
}
