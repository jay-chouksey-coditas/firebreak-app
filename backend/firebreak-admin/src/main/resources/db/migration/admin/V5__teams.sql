-- Teams and their members (ADM-T09). Portable SQL (H2 PostgreSQL mode and PostgreSQL).
--
-- "Name unique among non-archived teams" is enforced without a partial index (H2 has none): active_name_key holds the
-- lower-cased name while the team is active and is NULL once archived. NULLs never collide in a unique constraint, so
-- an archived team's name can be reused.
--
-- Leads and escalation contacts are flags on membership rows, so "leads and contacts must be members" cannot be broken.

CREATE TABLE team (
    id                   UUID PRIMARY KEY,
    org_id               UUID                     NOT NULL,
    name                 VARCHAR(100)             NOT NULL,
    active_name_key      VARCHAR(100),
    archived             BOOLEAN                  NOT NULL,
    on_call_provider     VARCHAR(24),
    on_call_schedule_id  VARCHAR(255),
    created_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_team_active_name UNIQUE (org_id, active_name_key)
);

CREATE INDEX ix_team_org ON team (org_id, created_at, id);

CREATE TABLE team_member (
    team_id       UUID    NOT NULL,
    user_id       UUID    NOT NULL,
    is_lead       BOOLEAN NOT NULL,
    is_escalation BOOLEAN NOT NULL,
    PRIMARY KEY (team_id, user_id)
);

CREATE INDEX ix_team_member_user ON team_member (user_id);
