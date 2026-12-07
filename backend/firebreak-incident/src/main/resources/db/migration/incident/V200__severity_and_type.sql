-- Incident module (INC-T04, INC-T05). Portable SQL (H2 PostgreSQL mode and PostgreSQL).
-- Version numbering: one Flyway run for every module, so versions must not collide. Admin V1..V9x, catalog V100+,
-- incident V200+.

CREATE TABLE incident_severity (
    id            UUID PRIMARY KEY,
    org_id        UUID                     NOT NULL,
    sev_key       VARCHAR(32)              NOT NULL,
    name          VARCHAR(100)             NOT NULL,
    rank_no       INT                      NOT NULL,
    definition    VARCHAR(2000)            NOT NULL,
    examples_json VARCHAR(8000)            NOT NULL,
    pir_required  BOOLEAN                  NOT NULL,
    active        BOOLEAN                  NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_incident_severity_key UNIQUE (org_id, sev_key),
    CONSTRAINT uq_incident_severity_rank UNIQUE (org_id, rank_no)
);

CREATE TABLE incident_type (
    id                  UUID PRIMARY KEY,
    org_id              UUID                     NOT NULL,
    name                VARCHAR(100)             NOT NULL,
    name_fold           VARCHAR(400)             NOT NULL,
    description         VARCHAR(2000),
    default_severity_id UUID,
    default_visibility  VARCHAR(16)              NOT NULL,
    active              BOOLEAN                  NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_incident_type_name UNIQUE (org_id, name_fold)
);
