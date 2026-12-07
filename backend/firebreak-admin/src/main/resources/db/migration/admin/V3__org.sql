-- Organisation, its settings and retention policy (ADM-T07). Portable SQL (H2 PostgreSQL mode and PostgreSQL).
-- Working days are not stored: they are fixed Mon-Fri with no holidays (decision G4).
-- No region column: data residency is a Later item (NFR-08).

CREATE TABLE organisation (
    id                       UUID PRIMARY KEY,
    name                     VARCHAR(100)             NOT NULL,
    timezone                 VARCHAR(64)              NOT NULL,
    plan                     VARCHAR(16)              NOT NULL,
    purchased_seats          INTEGER,
    incident_retention_days  INTEGER,
    audit_retention_days     INTEGER                  NOT NULL,
    created_at               TIMESTAMP WITH TIME ZONE NOT NULL
);

-- Written by the audit purge: the hash of the last purged entry, so the remaining chain can still be verified (G-48).
CREATE TABLE audit_purge_checkpoint (
    org_id    UUID PRIMARY KEY,
    last_seq  BIGINT      NOT NULL,
    last_hash VARCHAR(64) NOT NULL
);
