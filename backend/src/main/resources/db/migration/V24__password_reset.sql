ALTER TABLE app_user ADD COLUMN credential_version BIGINT NOT NULL DEFAULT 0;

-- Separate purpose from signup and briefing verification. Raw tokens are never persisted.
CREATE TABLE password_reset_token (
    email VARCHAR(320) PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    token_hash CHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_password_reset_expiry ON password_reset_token(expires_at);
CREATE TABLE password_reset_request (
    email VARCHAR(320) PRIMARY KEY,
    requested_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE password_reset_rate (
    bucket VARCHAR(80) PRIMARY KEY,
    window_start TIMESTAMPTZ NOT NULL,
    last_request_at TIMESTAMPTZ NOT NULL,
    requests INTEGER NOT NULL CHECK (requests > 0)
);
