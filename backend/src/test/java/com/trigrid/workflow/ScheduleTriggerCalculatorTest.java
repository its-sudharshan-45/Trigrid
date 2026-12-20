package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ScheduleTriggerCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-12-19T10:15:30Z");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ScheduleTriggerCalculator calculator = new ScheduleTriggerCalculator();

    @Test
    void cron_evaluatedInConfiguredTimezone() throws Exception {
        JsonNode config = objectMapper.readTree("""
                { "cron": "0 0 9 * * *", "timezone": "Asia/Kolkata" }
                """);

        ScheduleTriggerCalculator.Schedule schedule = calculator.parse(config);

        assertThat(schedule.cronExpression()).isEqualTo("0 0 9 * * *");
        assertThat(schedule.timezone()).isEqualTo("Asia/Kolkata");
        assertThat(schedule.intervalSeconds()).isNull();
        assertThat(calculator.firstFireAt(schedule, NOW)).isEqualTo(Instant.parse("2026-12-20T03:30:00Z"));
    }

    @Test
    void cron_observedBySixFieldCronAndDaylightSavingTransition() throws Exception {
        JsonNode config = objectMapper.readTree("""
                { "cron": "0 0 9 * * *", "timezone": "America/New_York" }
                """);

        ScheduleTriggerCalculator.Schedule schedule = calculator.parse(config);

        // 2026-03-08 is the US DST spring-forward date: 09:00 EDT is 13:00 UTC.
        assertThat(calculator.firstFireAt(schedule, Instant.parse("2026-03-08T06:30:00Z")))
                .isEqualTo(Instant.parse("2026-03-08T13:00:00Z"));
    }

    @Test
    void cron_defaultsTimezoneToUtcWhenMissingBlankOrInvalid() throws Exception {
        Instant expected = Instant.parse("2026-12-20T09:00:00Z");
        for (String configJson : new String[] {
                "{ \"cron\": \"0 0 9 * * *\" }",
                "{ \"cron\": \"0 0 9 * * *\", \"timezone\": \"  \" }",
                "{ \"cron\": \"0 0 9 * * *\", \"timezone\": \"Not/AZone\" }",
                "{ \"cron\": \"0 0 9 * * *\", \"timezone\": \"" + "z".repeat(51) + "\" }"
        }) {
            ScheduleTriggerCalculator.Schedule schedule = calculator.parse(objectMapper.readTree(configJson));

            assertThat(schedule.timezone()).as(configJson).isEqualTo("UTC");
            assertThat(calculator.firstFireAt(schedule, NOW)).as(configJson).isEqualTo(expected);
        }
    }

    @Test
    void interval_computesFirstFireFromNow_withMinimum60Seconds() throws Exception {
        ScheduleTriggerCalculator.Schedule schedule =
                calculator.parse(objectMapper.readTree("""
                        { "intervalSeconds": 900 }
                        """));

        assertThat(schedule.cronExpression()).isNull();
        assertThat(schedule.timezone()).isEqualTo("UTC");
        assertThat(schedule.intervalSeconds()).isEqualTo(900L);
        assertThat(calculator.firstFireAt(schedule, NOW)).isEqualTo(Instant.parse("2026-12-19T10:30:30Z"));

        assertThat(calculator.firstFireAt(calculator.parse(objectMapper.readTree("{\"intervalSeconds\":60}")), NOW))
                .isEqualTo(Instant.parse("2026-12-19T10:16:30Z"));
        assertThat(calculator.firstFireAt(calculator.parse(objectMapper.readTree("{\"intervalSeconds\":59}")), NOW))
                .isNull();
    }

    @Test
    void interval_acceptsIntegralFloatingNumberAndRejectsInvalidValues() throws Exception {
        assertThat(calculator.parse(objectMapper.readTree("{\"intervalSeconds\":120.0}")).intervalSeconds())
                .isEqualTo(120L);

        for (String configJson : new String[] {
                "{\"intervalSeconds\":0}",
                "{\"intervalSeconds\":-30}",
                "{\"intervalSeconds\":90.5}",
                "{\"intervalSeconds\":\"900\"}",
                "{\"intervalSeconds\":null}",
                "{\"intervalSeconds\":true}"
        }) {
            ScheduleTriggerCalculator.Schedule schedule = calculator.parse(objectMapper.readTree(configJson));
            assertThat(schedule.intervalSeconds()).as(configJson).isNull();
            assertThat(calculator.firstFireAt(schedule, NOW)).as(configJson).isNull();
        }
    }

    @Test
    void cronTakesPrecedenceOverIntervalWhenBothPresent() throws Exception {
        ScheduleTriggerCalculator.Schedule schedule = calculator.parse(objectMapper.readTree("""
                { "cron": "0 0 9 * * *", "timezone": "UTC", "intervalSeconds": 900 }
                """));

        assertThat(schedule.cronExpression()).isEqualTo("0 0 9 * * *");
        assertThat(schedule.intervalSeconds()).isEqualTo(900L);
        assertThat(calculator.firstFireAt(schedule, NOW)).isEqualTo(Instant.parse("2026-12-20T09:00:00Z"));
    }

    @Test
    void invalidCron_returnsNoFireTime_insteadOfFailing() throws Exception {
        ScheduleTriggerCalculator.Schedule schedule =
                calculator.parse(objectMapper.readTree("{\"cron\":\"not a cron\"}"));

        assertThat(schedule.cronExpression()).isEqualTo("not a cron");
        assertThat(calculator.firstFireAt(schedule, NOW)).isNull();
    }

    @Test
    void blankOrTooLongCron_isDiscarded() throws Exception {
        assertThat(calculator.parse(objectMapper.readTree("{\"cron\":\"   \"}")).cronExpression()).isNull();
        assertThat(calculator.parse(objectMapper.readTree("{\"cron\":\"" + "a".repeat(101) + "\"}"))
                        .cronExpression())
                .isNull();

        // Too-long cron is discarded so interval can still act as the schedule.
        ScheduleTriggerCalculator.Schedule fallback = calculator.parse(objectMapper.readTree(
                "{\"cron\":\"" + " ".repeat(101) + "\", \"intervalSeconds\": 300}"));
        assertThat(fallback.cronExpression()).isNull();
        assertThat(calculator.firstFireAt(fallback, NOW)).isEqualTo(Instant.parse("2026-12-19T10:20:30Z"));
    }

    @Test
    void nullOrNonObjectConfig_yieldsDefaultEmptyScheduleWithNoFireTime() {
        for (JsonNode config : new JsonNode[] {
                null, objectMapper.createArrayNode(), objectMapper.getNodeFactory().nullNode(),
                objectMapper.getNodeFactory().numberNode(5)
        }) {
            ScheduleTriggerCalculator.Schedule schedule = calculator.parse(config);

            assertThat(schedule.cronExpression()).isNull();
            assertThat(schedule.timezone()).isEqualTo("UTC");
            assertThat(schedule.intervalSeconds()).isNull();
            assertThat(calculator.firstFireAt(schedule, NOW)).isNull();
        }
    }
}
