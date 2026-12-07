-- People module (PPL-T01..T10): role definitions, assignments, participants, settings, pages, processed events.
-- Portable SQL for H2 (PostgreSQL mode) and PostgreSQL. Versions V300+ so they never collide with admin, catalog, incident.

CREATE TABLE people_role_definition (
    id          UUID PRIMARY KEY,
    org_id      UUID                     NOT NULL,
    role_key    VARCHAR(160)             NOT NULL,
    name        VARCHAR(400)             NOT NULL,
    description VARCHAR(8000)            NOT NULL,
    built_in    BOOLEAN                  NOT NULL,
    sort_order  INT                      NOT NULL,
    archived    BOOLEAN                  NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_people_role_key UNIQUE (org_id, role_key)
);

-- active_key is "<incident>:<role>" while the row is the current holder and NULL once ended: the unique index then
-- guarantees one active holder per role per incident even if two nodes race (NULLs never collide).
CREATE TABLE people_role_assignment (
    id                UUID PRIMARY KEY,
    org_id            UUID                     NOT NULL,
    incident_id       UUID                     NOT NULL,
    role_id           UUID                     NOT NULL,
    user_id           UUID                     NOT NULL,
    kind              VARCHAR(24)              NOT NULL,
    assigned_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    assigned_by       VARCHAR(200)             NOT NULL,
    ended_at          TIMESTAMP WITH TIME ZONE,
    ended_reason      VARCHAR(16),
    handover_note     VARCHAR(8000),
    shift_handover_id UUID,
    active_key        VARCHAR(80),
    seq               BIGINT                   NOT NULL,
    CONSTRAINT uq_people_role_active UNIQUE (active_key)
);

CREATE INDEX ix_people_role_assignment_incident ON people_role_assignment (incident_id, seq);

CREATE TABLE people_participant (
    incident_id UUID        NOT NULL,
    user_id     UUID        NOT NULL,
    org_id      UUID        NOT NULL,
    join_source VARCHAR(16) NOT NULL,
    seatless    BOOLEAN     NOT NULL,
    PRIMARY KEY (incident_id, user_id)
);

CREATE TABLE people_participant_session (
    id           UUID PRIMARY KEY,
    incident_id  UUID                     NOT NULL,
    user_id      UUID                     NOT NULL,
    joined_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    left_at      TIMESTAMP WITH TIME ZONE,
    join_source  VARCHAR(16)              NOT NULL,
    leave_reason VARCHAR(24)
);

CREATE INDEX ix_people_session_incident ON people_participant_session (incident_id, user_id, joined_at);

CREATE TABLE people_settings (
    org_id              UUID PRIMARY KEY,
    default_channels    VARCHAR(80) NOT NULL,
    ack_timeout_seconds BIGINT      NOT NULL,
    fatigue_seconds     BIGINT,
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE people_page (
    id                  UUID PRIMARY KEY,
    org_id              UUID                     NOT NULL,
    incident_id         UUID                     NOT NULL,
    target_type         VARCHAR(8)               NOT NULL,
    target_id           UUID                     NOT NULL,
    route               VARCHAR(20),
    reason              VARCHAR(12)              NOT NULL,
    incident_number     BIGINT,
    title               VARCHAR(1000),
    severity            VARCHAR(40),
    restricted          BOOLEAN                  NOT NULL,
    message             VARCHAR(16000),
    triggered_by        VARCHAR(200)             NOT NULL,
    triggered_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    dispatched_at       TIMESTAMP WITH TIME ZONE,
    tool                VARCHAR(20),
    provider_ref        VARCHAR(400),
    state               VARCHAR(16)              NOT NULL,
    fallback            BOOLEAN                  NOT NULL,
    acked_by            UUID,
    acked_at            TIMESTAMP WITH TIME ZONE,
    ack_source          VARCHAR(8),
    ended_at            TIMESTAMP WITH TIME ZONE,
    end_reason          VARCHAR(400),
    channel_order       VARCHAR(80)              NOT NULL,
    ack_timeout_seconds BIGINT                   NOT NULL,
    next_escalation_at  TIMESTAMP WITH TIME ZONE,
    declaration_key     VARCHAR(120),
    CONSTRAINT uq_people_page_declaration UNIQUE (declaration_key)
);

CREATE INDEX ix_people_page_incident ON people_page (incident_id, triggered_at);
CREATE INDEX ix_people_page_provider ON people_page (org_id, tool, provider_ref);
CREATE INDEX ix_people_page_due ON people_page (state, next_escalation_at);

CREATE TABLE people_page_recipient (
    page_id      UUID         NOT NULL,
    seq          INT          NOT NULL,
    user_id      UUID,
    display_name VARCHAR(400) NOT NULL,
    external_ref VARCHAR(400),
    PRIMARY KEY (page_id, seq)
);

CREATE TABLE people_page_delivery (
    id           UUID PRIMARY KEY,
    page_id      UUID                     NOT NULL,
    seq          BIGINT                   NOT NULL,
    channel      VARCHAR(8)               NOT NULL,
    recipient    VARCHAR(400)             NOT NULL,
    attempted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    result       VARCHAR(12)              NOT NULL,
    error        VARCHAR(2000)
);

CREATE INDEX ix_people_delivery_page ON people_page_delivery (page_id, seq);

-- Provider acknowledgements that arrived before the page stored its providerRef (retried once it is stored).
CREATE TABLE people_pending_ack (
    id           UUID PRIMARY KEY,
    org_id       UUID                     NOT NULL,
    tool         VARCHAR(20)              NOT NULL,
    provider_ref VARCHAR(400)             NOT NULL,
    who_name     VARCHAR(400),
    who_email    VARCHAR(400),
    who_external VARCHAR(400),
    ack_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX ix_people_pending_ack ON people_pending_ack (org_id, tool, provider_ref);

CREATE TABLE people_processed_event (
    event_id     UUID PRIMARY KEY,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL
);

-- Whether people already saw the incident end (so a Resolved that arrives before Declared still skips paging).
CREATE TABLE people_incident_state (
    incident_id UUID PRIMARY KEY,
    org_id      UUID                     NOT NULL,
    ended       BOOLEAN                  NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL
);
