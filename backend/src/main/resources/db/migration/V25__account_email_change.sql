-- Keep withdrawn accounts' addresses reserved while their app_user row remains.
CREATE UNIQUE INDEX uq_app_user_normalized_email ON app_user(lower(email));

CREATE TABLE email_change_challenge (
    user_id BIGINT PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    old_email VARCHAR(320) NOT NULL,
    credential_version BIGINT NOT NULL,
    proof_hash CHAR(64) NOT NULL,
    session_hash CHAR(64) NOT NULL,
    reauth_expires_at TIMESTAMPTZ NOT NULL,
    new_email VARCHAR(320),
    code_hash VARCHAR(64),
    code_expires_at TIMESTAMPTZ,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK(attempts BETWEEN 0 AND 5)
);
CREATE TABLE email_change_rate (
    bucket VARCHAR(100) PRIMARY KEY,
    window_start TIMESTAMPTZ NOT NULL,
    last_request_at TIMESTAMPTZ NOT NULL,
    requests INTEGER NOT NULL CHECK(requests > 0)
);
CREATE TABLE account_email_change_notice (
    id UUID PRIMARY KEY,
    user_id BIGINT REFERENCES app_user(id) ON DELETE SET NULL,
    recipient_email VARCHAR(320) NOT NULL,
    new_email VARCHAR(320) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK(status IN ('QUEUED','SENDING','SENT','UNKNOWN')),
    created_at TIMESTAMPTZ NOT NULL,
    started_at TIMESTAMPTZ,
    sent_at TIMESTAMPTZ
);
CREATE INDEX idx_email_change_notice_queued ON account_email_change_notice(created_at) WHERE status='QUEUED';
