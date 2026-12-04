-- One occurrence per Korean calendar week, including after a weekday change.
CREATE UNIQUE INDEX uq_briefing_schedule_run_week
    ON briefing_schedule_run(user_id, date_trunc('week', scheduled_for AT TIME ZONE 'Asia/Seoul'));
