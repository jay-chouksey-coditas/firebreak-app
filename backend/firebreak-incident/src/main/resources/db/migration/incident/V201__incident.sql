-- Incident aggregate, members, links and the per-org number sequence (INC-T08). A triage item is an incident in
-- state DETECTED (specs 3.1): inc_number stays NULL until it is declared. NULLs never collide in the unique constraint.

CREATE TABLE incident (
    id                  UUID PRIMARY KEY,
    org_id              UUID                     NOT NULL,
    inc_number          BIGINT,
    title               VARCHAR(1000)            NOT NULL,
    type_id             UUID,
    severity_id         UUID,
    state               VARCHAR(32)              NOT NULL,
    visibility          VARCHAR(16)              NOT NULL,
    declared_by         UUID,
    declaration_source  VARCHAR(24),
    triage_origin       VARCHAR(8),
    reported_by         UUID,
    report_text         VARCHAR(20000),
    decline_reason      VARCHAR(24),
    false_alarm         BOOLEAN                  NOT NULL,
    closed_without_pir  BOOLEAN                  NOT NULL,
    merged_into_id      UUID,
    detected_at         TIMESTAMP WITH TIME ZONE,
    declared_at         TIMESTAMP WITH TIME ZONE,
    mitigated_at        TIMESTAMP WITH TIME ZONE,
    resolved_at         TIMESTAMP WITH TIME ZONE,
    closed_at           TIMESTAMP WITH TIME ZONE,
    reopen_count        INT                      NOT NULL,
    version             BIGINT                   NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_incident_number UNIQUE (org_id, inc_number)
);

CREATE INDEX ix_incident_org_state ON incident (org_id, state);
CREATE INDEX ix_incident_org_number ON incident (org_id, inc_number);
CREATE INDEX ix_incident_org_declared ON incident (org_id, declared_at);

CREATE TABLE incident_service (
    incident_id UUID NOT NULL,
    org_id      UUID NOT NULL,
    service_id  UUID NOT NULL,
    PRIMARY KEY (incident_id, service_id)
);

CREATE INDEX ix_incident_service_service ON incident_service (org_id, service_id);

CREATE TABLE incident_member (
    incident_id UUID                     NOT NULL,
    org_id      UUID                     NOT NULL,
    user_id     UUID                     NOT NULL,
    source      VARCHAR(16)              NOT NULL,
    reason      VARCHAR(2000),
    added_by    VARCHAR(200)             NOT NULL,
    added_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (incident_id, user_id)
);

CREATE INDEX ix_incident_member_user ON incident_member (org_id, user_id);

CREATE TABLE incident_link (
    incident_id UUID          NOT NULL,
    org_id      UUID          NOT NULL,
    kind        VARCHAR(16)   NOT NULL,
    url         VARCHAR(2048) NOT NULL,
    label       VARCHAR(200),
    PRIMARY KEY (incident_id, kind)
);

CREATE TABLE incident_number_seq (
    org_id      UUID   PRIMARY KEY,
    last_number BIGINT NOT NULL
);
