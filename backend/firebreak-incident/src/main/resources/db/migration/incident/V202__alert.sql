-- Alerts (INC-T17). open_key is "<source>|<fingerprint>" while the alert's incident is open and NULL once that
-- incident is CLOSED or DECLINED, so the unique constraint lets exactly one of two parallel deliveries of the same
-- alert win without a database-specific advisory lock (H2 has none).

CREATE TABLE incident_alert (
    id            UUID PRIMARY KEY,
    org_id        UUID                     NOT NULL,
    source        VARCHAR(24)              NOT NULL,
    fingerprint   VARCHAR(500)             NOT NULL,
    title         VARCHAR(1000)            NOT NULL,
    description   TEXT,
    state         VARCHAR(8)               NOT NULL,
    source_url    VARCHAR(2048),
    labels_json   TEXT                     NOT NULL,
    payload_json  TEXT,
    service_ids   TEXT                     NOT NULL,
    incident_id   UUID                     NOT NULL,
    first_seen_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_seen_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    resolved_at   TIMESTAMP WITH TIME ZONE,
    open_key      VARCHAR(600),
    CONSTRAINT uq_incident_alert_open UNIQUE (org_id, open_key)
);

CREATE INDEX ix_incident_alert_fp ON incident_alert (org_id, source, fingerprint);
CREATE INDEX ix_incident_alert_incident ON incident_alert (incident_id);
