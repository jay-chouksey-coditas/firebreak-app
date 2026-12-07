-- Timeline (FR-DOC-01..04). Portable SQL: H2 in PostgreSQL mode for tests, PostgreSQL in production.
-- payload is stored as TEXT (JSON) so both databases accept the same script.
-- Versions: admin V1..V9x, catalog V100+, incident V200+, people V300+, timeline V400+.

-- One counter row per incident. Taking its row lock serialises every insert of one incident, so sequences are strictly
-- increasing and the (incident, dedupe key) check cannot race.
CREATE TABLE timeline_incident_sequence (
    incident_id UUID   PRIMARY KEY,
    last_seq    BIGINT NOT NULL
);

CREATE TABLE timeline_entry (
    id             UUID                     PRIMARY KEY,
    org_id         UUID                     NOT NULL,
    incident_id    UUID                     NOT NULL,
    sequence       BIGINT                   NOT NULL,
    type           VARCHAR(20)              NOT NULL,
    origin         VARCHAR(12)              NOT NULL,
    occurred_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    recorded_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    actor          VARCHAR(300)             NOT NULL,
    title          VARCHAR(800)             NOT NULL,
    body           TEXT,
    payload        TEXT                     NOT NULL,
    source_event   VARCHAR(300),
    dedupe_key     VARCHAR(800),
    backdated      BOOLEAN                  NOT NULL,
    retracted      BOOLEAN                  NOT NULL,
    retracted_by   VARCHAR(300),
    retracted_at   TIMESTAMP WITH TIME ZONE,
    retract_reason TEXT,
    edited_at      TIMESTAMP WITH TIME ZONE,
    edited_by      VARCHAR(300),
    version        BIGINT                   NOT NULL,
    evidence_id    VARCHAR(200),
    -- latest of recorded, edited, annotated, retracted: the catch-up cursor of GET /timeline?changedSince
    changed_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_timeline_dedupe UNIQUE (incident_id, dedupe_key),
    CONSTRAINT uq_timeline_sequence UNIQUE (incident_id, sequence)
);

-- Display order (T1) and keyset paging: occurred_at ASC, sequence ASC.
CREATE INDEX ix_timeline_page ON timeline_entry (incident_id, occurred_at, sequence);
CREATE INDEX ix_timeline_changed ON timeline_entry (incident_id, changed_at);
CREATE INDEX ix_timeline_evidence ON timeline_entry (org_id, evidence_id);

CREATE TABLE timeline_annotation (
    id         UUID                     PRIMARY KEY,
    entry_id   UUID                     NOT NULL,
    author     UUID                     NOT NULL,
    text       TEXT                     NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    edited_at  TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_annotation_entry FOREIGN KEY (entry_id) REFERENCES timeline_entry (id)
);

CREATE INDEX ix_annotation_entry ON timeline_annotation (entry_id, created_at);

-- One row per incident. acknowledged_at and the exclusion flag are owned by timeline (specs 3.2); the other four
-- timestamps are copies of what incident reports.
CREATE TABLE timeline_key_timestamps (
    incident_id     UUID                     PRIMARY KEY,
    org_id          UUID                     NOT NULL,
    detected_at     TIMESTAMP WITH TIME ZONE,
    declared_at     TIMESTAMP WITH TIME ZONE,
    acknowledged_at TIMESTAMP WITH TIME ZONE,
    mitigated_at    TIMESTAMP WITH TIME ZONE,
    resolved_at     TIMESTAMP WITH TIME ZONE,
    excluded        BOOLEAN                  NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE
);

-- A redaction that arrived before its evidence entry (RED-021). Holds no evidence content, only the id and why.
CREATE TABLE timeline_redaction_tombstone (
    org_id      UUID                     NOT NULL,
    evidence_id VARCHAR(200)             NOT NULL,
    reason      TEXT,
    redacted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (org_id, evidence_id)
);
