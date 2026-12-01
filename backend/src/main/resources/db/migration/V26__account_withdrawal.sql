ALTER TABLE app_user ADD COLUMN account_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE';
ALTER TABLE app_user ADD COLUMN withdrawal_requested_at TIMESTAMPTZ;
ALTER TABLE app_user ADD COLUMN deletion_due_at TIMESTAMPTZ;
ALTER TABLE app_user ADD CONSTRAINT ck_account_withdrawal CHECK (
    (account_status='ACTIVE' AND withdrawal_requested_at IS NULL AND deletion_due_at IS NULL)
    OR (account_status='WITHDRAWN' AND withdrawal_requested_at IS NOT NULL
        AND deletion_due_at=withdrawal_requested_at+INTERVAL '168 hours')
);
CREATE INDEX idx_account_deletion_due ON app_user(deletion_due_at) WHERE account_status='WITHDRAWN';
CREATE TABLE account_recovery_challenge (
    user_id BIGINT PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    credential_version BIGINT NOT NULL,
    proof_hash CHAR(64) NOT NULL UNIQUE,
    session_hash CHAR(64) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE account_lifecycle_rate (
    bucket VARCHAR(100) PRIMARY KEY,
    window_start TIMESTAMPTZ NOT NULL,
    requests INTEGER NOT NULL CHECK(requests>0)
);
