package com.trigrid.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

/**
 * Interprets schedule trigger configuration and computes the next fire time.
 *
 * <p>Cron expressions are evaluated in the trigger's IANA time zone. Fixed
 * intervals must be at least 60 seconds, matching validation and the scheduler
 * contract. Malformed draft configuration degrades to no fire time instead of
 * failing save-time persistence.</p>
 */
@Component
public class ScheduleTriggerCalculator {

    public static final String DEFAULT_TIMEZONE = "UTC";
    private static final int MAX_CRON_LENGTH = 100;
    private static final int MAX_TIMEZONE_LENGTH = 50;
    private static final long MIN_INTERVAL_SECONDS = 60;

    public Schedule parse(JsonNode config) {
        JsonNode safeConfig = config != null && config.isObject()
                ? config
                : JsonNodeFactory.instance.objectNode();
        String cronExpression = textual(safeConfig.get("cron"));
        if (cronExpression != null && cronExpression.length() > MAX_CRON_LENGTH) {
            cronExpression = null;
        }
        String timezone = parseTimezone(textual(safeConfig.get("timezone")));
        Long intervalSeconds = parseInterval(safeConfig.get("intervalSeconds"));
        return new Schedule(cronExpression, timezone, intervalSeconds);
    }

    public Instant firstFireAt(Schedule schedule, Instant after) {
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(after, "after");
        if (schedule.cronExpression() != null) {
            try {
                CronExpression expression = CronExpression.parse(schedule.cronExpression());
                ZonedDateTime next = expression.next(
                        ZonedDateTime.ofInstant(after, ZoneId.of(schedule.timezone())));
                return next == null ? null : next.toInstant();
            } catch (IllegalArgumentException | DateTimeException ex) {
                return null;
            }
        }
        if (schedule.intervalSeconds() != null && schedule.intervalSeconds() >= MIN_INTERVAL_SECONDS) {
            return after.plusSeconds(schedule.intervalSeconds());
        }
        return null;
    }

    private static String parseTimezone(String rawTimezone) {
        if (rawTimezone == null || rawTimezone.length() > MAX_TIMEZONE_LENGTH) {
            return DEFAULT_TIMEZONE;
        }
        try {
            ZoneId.of(rawTimezone);
            return rawTimezone;
        } catch (DateTimeException ex) {
            return DEFAULT_TIMEZONE;
        }
    }

    private static Long parseInterval(JsonNode intervalNode) {
        Long interval = NodeConfigValidator.integralValue(intervalNode);
        return interval != null && interval > 0 ? interval : null;
    }

    private static String textual(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String text = node.asText();
        return text.isBlank() ? null : text;
    }

    public record Schedule(String cronExpression, String timezone, Long intervalSeconds) {
        public Schedule {
            timezone = timezone == null || timezone.isBlank() ? DEFAULT_TIMEZONE : timezone;
        }
    }
}
