ALTER TABLE policy ADD COLUMN source_link_checked_policy_hash TEXT;

CREATE TABLE policy_link_discovery_run (
    id UUID PRIMARY KEY,
    policy_id BIGINT NOT NULL REFERENCES policy(id) ON DELETE CASCADE,
    policy_hash TEXT NOT NULL,
    policy_snapshot JSONB NOT NULL,
    seeds JSONB NOT NULL,
    requested_by TEXT NOT NULL,
    status TEXT NOT NULL CHECK(status IN ('RUNNING','COMPLETED','NO_MATCH','FAILED')),
    started_at TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    request_count INTEGER NOT NULL DEFAULT 0,
    limited BOOLEAN NOT NULL DEFAULT FALSE,
    failure_count INTEGER NOT NULL DEFAULT 0,
    message TEXT
);
CREATE INDEX idx_link_discovery_policy ON policy_link_discovery_run(policy_id,started_at DESC);

CREATE TABLE policy_link_discovery_candidate (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES policy_link_discovery_run(id) ON DELETE CASCADE,
    policy_id BIGINT NOT NULL REFERENCES policy(id) ON DELETE CASCADE,
    url TEXT NOT NULL,
    discovered_from TEXT NOT NULL,
    anchor_text TEXT NOT NULL,
    score INTEGER NOT NULL,
    check_status TEXT NOT NULL,
    checked_at TIMESTAMPTZ NOT NULL,
    final_url TEXT,
    http_status INTEGER,
    reason TEXT NOT NULL,
    title TEXT NOT NULL,
    excerpt TEXT NOT NULL,
    body_hash TEXT NOT NULL,
    review_status TEXT NOT NULL DEFAULT 'PENDING' CHECK(review_status IN ('PENDING','APPROVED','REJECTED')),
    reviewed_at TIMESTAMPTZ,
    reviewed_by TEXT,
    review_evidence TEXT,
    UNIQUE(run_id,url)
);
CREATE INDEX idx_link_candidate_policy ON policy_link_discovery_candidate(policy_id,checked_at DESC);

-- Append-only observations, including redirects, failures, rechecks and approval.
CREATE TABLE policy_link_discovery_event (
    id BIGSERIAL PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES policy_link_discovery_run(id) ON DELETE CASCADE,
    candidate_id UUID REFERENCES policy_link_discovery_candidate(id) ON DELETE CASCADE,
    kind TEXT NOT NULL,
    url TEXT NOT NULL,
    status TEXT NOT NULL,
    http_status INTEGER,
    reason TEXT NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
