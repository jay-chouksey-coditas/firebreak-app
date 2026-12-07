-- Local login: credentials, DB-backed sessions and single-use tokens (ADM-T10). Portable SQL (H2 PostgreSQL mode and
-- PostgreSQL). Login email uniqueness across organisations is already enforced by uq_user_email (G-03, V4).
-- Passwords are Argon2id hashes; session and link tokens are stored only as SHA-256 hashes; TOTP secrets are stored
-- as KMS ciphertext (NFR-06).

CREATE TABLE local_credential (
    user_id          UUID PRIMARY KEY,
    password_hash    VARCHAR(255)             NOT NULL,
    totp_secret      VARCHAR(1000),
    totp_pending     VARCHAR(1000),
    totp_enrolled_at TIMESTAMP WITH TIME ZONE,
    totp_last_step   BIGINT,
    failed_attempts  INTEGER                  NOT NULL,
    locked_until     TIMESTAMP WITH TIME ZONE,
    updated_at       TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE auth_session (
    token_hash     VARCHAR(64) PRIMARY KEY,
    org_id         UUID                     NOT NULL,
    user_id        UUID                     NOT NULL,
    enrolment_only BOOLEAN                  NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at     TIMESTAMP WITH TIME ZONE
);

CREATE INDEX ix_session_user ON auth_session (user_id);

-- Invite and password-reset links. One row per issued link; used_at is set when it is consumed.
CREATE TABLE auth_token (
    token_hash VARCHAR(64) PRIMARY KEY,
    org_id     UUID                     NOT NULL,
    user_id    UUID                     NOT NULL,
    purpose    VARCHAR(16)              NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at    TIMESTAMP WITH TIME ZONE
);

CREATE INDEX ix_auth_token_user ON auth_token (user_id, purpose);
