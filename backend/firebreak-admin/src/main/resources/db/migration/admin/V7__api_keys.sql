-- API keys (ADM-T11). Portable SQL (H2 PostgreSQL mode and PostgreSQL).
-- A key looks like fbk_<prefix>_<secret>. The raw secret is shown once at creation; only a hash of it is stored
-- (NFR-06). Keys are revoked softly (revoked_at) so the audit trail keeps pointing at them. A key never uses a seat.

CREATE TABLE api_key (
    id           UUID PRIMARY KEY,
    org_id       UUID                     NOT NULL,
    name         VARCHAR(100)             NOT NULL,
    prefix       VARCHAR(8)               NOT NULL,
    secret_hash  VARCHAR(64)              NOT NULL,
    role         VARCHAR(16)              NOT NULL,
    created_by   VARCHAR(80)              NOT NULL,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    last_used_at TIMESTAMP WITH TIME ZONE,
    expires_at   TIMESTAMP WITH TIME ZONE,
    revoked_at   TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uq_api_key_prefix UNIQUE (prefix)
);

CREATE INDEX ix_api_key_org ON api_key (org_id, created_at, id);
