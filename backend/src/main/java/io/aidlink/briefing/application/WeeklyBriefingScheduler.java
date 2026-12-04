package io.aidlink.briefing.application;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("postgres")
@ConditionalOnProperty(name="aidlink.briefing.schedule.enabled",havingValue="true")
public class WeeklyBriefingScheduler {
    private final WeeklyBriefingService schedules;
    public WeeklyBriefingScheduler(WeeklyBriefingService schedules) { this.schedules=schedules; }
    @Scheduled(fixedDelayString="${aidlink.briefing.schedule.poll-ms:10000}")
    public void run() { schedules.processDue(); }
}
