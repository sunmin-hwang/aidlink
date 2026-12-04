package io.aidlink.briefing.application;

import java.time.*;
import java.time.temporal.TemporalAdjusters;

/** One weekday and one minute-of-day, always interpreted in Korea. */
public final class WeeklyBriefingTime {
    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private WeeklyBriefingTime() { }

    public static Instant next(int weekday, LocalTime time, Instant after) {
        var candidate = after.atZone(ZONE).with(TemporalAdjusters.nextOrSame(DayOfWeek.of(weekday)))
                .with(time).withSecond(0).withNano(0);
        if (!candidate.toInstant().isAfter(after)) candidate = candidate.plusWeeks(1);
        return candidate.toInstant();
    }

    public static Instant latestDue(int weekday, LocalTime time, Instant notBefore, Instant now) {
        var candidate = now.atZone(ZONE).with(TemporalAdjusters.previousOrSame(DayOfWeek.of(weekday)))
                .with(time).withSecond(0).withNano(0);
        if (candidate.toInstant().isAfter(now)) candidate = candidate.minusWeeks(1);
        return candidate.toInstant().isBefore(notBefore) ? null : candidate.toInstant();
    }
}
