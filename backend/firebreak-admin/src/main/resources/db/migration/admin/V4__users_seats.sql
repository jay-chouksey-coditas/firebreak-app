-- Users, contact methods, external ids and seat history (ADM-T08). Portable SQL (H2 PostgreSQL mode and PostgreSQL).
-- Users are never hard-deleted. Email is unique across all organisations, case-insensitively (one org per user, B3;
-- assumption for gap G-03): email_key holds the trimmed, lower-cased address and is cleared on anonymisation.

CREATE TABLE app_user (
    id              UUID PRIMARY KEY,
    org_id          UUID                     NOT NULL,
    name            VARCHAR(100)             NOT NULL,
    email           VARCHAR(320),
    email_key       VARCHAR(320),
    org_role        VARCHAR(16)              NOT NULL,
    status          VARCHAR(16)              NOT NULL,
    source          VARCHAR(24)              NOT NULL,
    primary_team_id UUID,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_user_email UNIQUE (email_key)
);

CREATE INDEX ix_user_org_created ON app_user (org_id, created_at, id);
CREATE INDEX ix_user_org_status_role ON app_user (org_id, status, org_role);

CREATE TABLE user_contact_method (
    user_id  UUID         NOT NULL,
    sort_order INTEGER    NOT NULL,
    type     VARCHAR(16)  NOT NULL,
    contact_value VARCHAR(320) NOT NULL,
    is_primary BOOLEAN    NOT NULL,
    PRIMARY KEY (user_id, sort_order)
);

CREATE TABLE user_external_id (
    user_id UUID         NOT NULL,
    type    VARCHAR(16)  NOT NULL,
    external_value VARCHAR(255) NOT NULL,
    PRIMARY KEY (user_id, type)
);

-- One row per period a user held a role. At most one open row (released_at null) per live user; closing and
-- opening happens in the same transaction as the role or status change.
CREATE TABLE seat (
    id          UUID PRIMARY KEY,
    org_id      UUID                     NOT NULL,
    user_id     UUID                     NOT NULL,
    type        VARCHAR(16)              NOT NULL,
    taken_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    released_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX ix_seat_user ON seat (user_id, taken_at);
CREATE INDEX ix_seat_org_open ON seat (org_id, released_at);
