-- No account or password is stored until email possession is confirmed.
CREATE TABLE signup_email_challenge (
    email VARCHAR(320) PRIMARY KEY,
    code_hash VARCHAR(64),
    proof_hash VARCHAR(64),
    expires_at TIMESTAMPTZ NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    updated_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE signup_email_rate (
    bucket VARCHAR(80) PRIMARY KEY,
    window_start TIMESTAMPTZ NOT NULL,
    last_sent_at TIMESTAMPTZ NOT NULL,
    requests INTEGER NOT NULL CHECK (requests > 0)
);
CREATE INDEX idx_signup_email_challenge_expiry ON signup_email_challenge(expires_at);
CREATE INDEX idx_signup_email_rate_window ON signup_email_rate(window_start);
