CREATE TABLE briefing_schedule (
    user_id BIGINT PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    enabled BOOLEAN NOT NULL,
    day_of_week SMALLINT NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    local_time TIME(0) NOT NULL,
    email_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    consent_email VARCHAR(320),
    consented_at TIMESTAMPTZ,
    next_run_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK (enabled = (next_run_at IS NOT NULL)),
    CHECK (NOT email_enabled OR (consent_email IS NOT NULL AND consented_at IS NOT NULL))
);
CREATE INDEX idx_briefing_schedule_due ON briefing_schedule(next_run_at) WHERE enabled;

CREATE TABLE briefing_schedule_run (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    scheduled_for TIMESTAMPTZ NOT NULL,
    report_id UUID REFERENCES personal_briefing(id) ON DELETE SET NULL,
    delivery_id UUID REFERENCES personal_briefing_email_delivery(id) ON DELETE SET NULL,
    status VARCHAR(30) NOT NULL CHECK (status IN ('CREATED','FAILED','SKIPPED_PROFILE','SKIPPED_ACCESS')),
    message TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE(user_id, scheduled_for)
);
