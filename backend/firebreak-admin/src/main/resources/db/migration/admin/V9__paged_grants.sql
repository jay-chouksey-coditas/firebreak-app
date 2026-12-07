-- Paged participation and one-time login links (ADM-T13). Portable SQL (H2 PostgreSQL mode and PostgreSQL).

-- One row per (user, incident). A grant lets a Viewer act in that one incident (FR-ADM-06). Nothing about seats or
-- plans ever touches this table, so no seat rule can close an open grant (S7).
CREATE TABLE paged_grant (
    id             UUID PRIMARY KEY,
    org_id         UUID                     NOT NULL,
    user_id        UUID                     NOT NULL,
    incident_id    UUID                     NOT NULL,
    status         VARCHAR(8)               NOT NULL,
    notice_status  VARCHAR(8)               NOT NULL,
    admin_notified BOOLEAN                  NOT NULL,
    granted_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    ended_at       TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uq_paged_grant UNIQUE (org_id, user_id, incident_id)
);

CREATE INDEX ix_paged_grant_org ON paged_grant (org_id, granted_at, id);

-- The first grant for a person in an organisation-time-zone calendar month notifies admins; later ones that month do
-- not (S6, A6). The month is "YYYY-MM".
CREATE TABLE paged_notice_month (
    org_id  UUID        NOT NULL,
    user_id UUID        NOT NULL,
    month_key VARCHAR(7) NOT NULL,
    PRIMARY KEY (org_id, user_id, month_key)
);

-- Single-use sign-in links for PAGED_PROVISIONAL users (A7). Only the SHA-256 of the token is stored.
CREATE TABLE one_time_login_link (
    token_hash  VARCHAR(64) PRIMARY KEY,
    org_id      UUID                     NOT NULL,
    user_id     UUID                     NOT NULL,
    incident_id UUID,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at     TIMESTAMP WITH TIME ZONE
);

CREATE INDEX ix_login_link_user ON one_time_login_link (user_id);
