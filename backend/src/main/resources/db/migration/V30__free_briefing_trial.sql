-- Old subscription reports and schedules keep their original access boundary.
ALTER TABLE personal_briefing ADD COLUMN trial BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE briefing_schedule ADD COLUMN trial BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE briefing_trial (
    user_id BIGINT PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    consumed_at TIMESTAMPTZ NOT NULL,
    report_id UUID UNIQUE REFERENCES personal_briefing(id) ON DELETE SET NULL
);
