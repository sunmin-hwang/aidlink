package io.aidlink.briefing;

import io.aidlink.briefing.application.WeeklyBriefingTime;
import org.junit.jupiter.api.Test;
import java.time.*;
import static org.assertj.core.api.Assertions.*;

class WeeklyBriefingTimeTest {
    private final LocalTime time = LocalTime.of(9, 0);

    @Test void koreaTimeBeforeExactAndAfterTheSelectedMinute() {
        assertThat(WeeklyBriefingTime.next(4,time,Instant.parse("2026-12-03T23:00:00Z")))
                .isEqualTo(Instant.parse("2026-12-10T00:00:00Z"));
        assertThat(WeeklyBriefingTime.next(4,time,Instant.parse("2026-12-03T00:00:00Z")))
                .isEqualTo(Instant.parse("2026-12-10T00:00:00Z"));
        assertThat(WeeklyBriefingTime.next(4,time,Instant.parse("2026-12-02T23:59:59Z")))
                .isEqualTo(Instant.parse("2026-12-03T00:00:00Z"));
    }

    @Test void restartUsesOnlyLatestDueWeekAndNeverAWeekBeforeTheSavedSchedule() {
        var now=Instant.parse("2027-01-01T08:00:00Z");
        assertThat(WeeklyBriefingTime.latestDue(4,time,Instant.parse("2026-12-03T00:00:00Z"),now))
                .isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));
        assertThat(WeeklyBriefingTime.latestDue(4,time,Instant.parse("2027-01-07T00:00:00Z"),now)).isNull();
    }

    @Test void everyWeekdayAndMidnightCrossesUtcDateCorrectly() {
        var after=Instant.parse("2026-12-31T14:59:59Z");
        for(int weekday=1;weekday<=7;weekday++) {
            var next=WeeklyBriefingTime.next(weekday,LocalTime.MIDNIGHT,after);
            assertThat(next).isAfter(after);
            assertThat(next.atZone(WeeklyBriefingTime.ZONE).getDayOfWeek().getValue()).isEqualTo(weekday);
            assertThat(next.atZone(WeeklyBriefingTime.ZONE).toLocalTime()).isEqualTo(LocalTime.MIDNIGHT);
        }
    }
}
