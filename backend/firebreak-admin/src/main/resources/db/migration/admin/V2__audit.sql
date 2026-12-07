-- Audit store (NFR-07): append-only, hash-chained per organisation, personal data pseudonymised (B4).
-- Portable SQL (H2 in PostgreSQL mode for tests, PostgreSQL in production).
--
-- Append-only is enforced in code (there is no update or delete path) and, in production, by database
-- permissions: the application's database role is granted INSERT and SELECT on audit_entry only, and only the
-- retention purge (task ADM-T07) is allowed to delete. That grant is part of database provisioning rather than this
-- portable migration, because roles differ per environment and H2 cannot exercise them.

-- One row per organisation. The writer locks it (SELECT ... FOR UPDATE) so concurrent appends form one linear chain.
CREATE TABLE audit_chain_head (
    org_id    UUID PRIMARY KEY,
    last_hash VARCHAR(64) NOT NULL,
    next_seq  BIGINT      NOT NULL
);

CREATE TABLE audit_entry (
    id          UUID PRIMARY KEY,
    org_id      UUID                     NOT NULL,
    seq         BIGINT                   NOT NULL,
    event_id    UUID                     NOT NULL,
    actor_type  VARCHAR(16)              NOT NULL,
    actor_ref   VARCHAR(255)             NOT NULL,
    entity_type VARCHAR(100)             NOT NULL,
    entity_id   VARCHAR(255)             NOT NULL,
    action      VARCHAR(16)              NOT NULL,
    before_json TEXT,
    after_json  TEXT,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL,
    prev_hash   VARCHAR(64)              NOT NULL,
    hash        VARCHAR(64)              NOT NULL,
    CONSTRAINT uq_audit_event UNIQUE (org_id, event_id),
    CONSTRAINT uq_audit_seq UNIQUE (org_id, seq)
);

CREATE INDEX ix_audit_org_time ON audit_entry (org_id, occurred_at, id);
CREATE INDEX ix_audit_org_entity ON audit_entry (org_id, entity_type, entity_id);

-- Maps the pseudonym tokens in audit payloads back to real values. Deleting a user's rows (anonymisation) leaves the
-- audit entries and their hashes untouched while removing the personal data.
CREATE TABLE personal_data_vault (
    token           VARCHAR(64) PRIMARY KEY,
    org_id          UUID NOT NULL,
    user_id         UUID NOT NULL,
    value_encrypted TEXT NOT NULL
);

CREATE INDEX ix_vault_user ON personal_data_vault (org_id, user_id);
