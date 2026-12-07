-- Service catalog (CAT-T03). Portable SQL (H2 PostgreSQL mode and PostgreSQL).
--
-- Version numbering: every module's migrations are applied by one Flyway run, so versions must not collide across
-- modules. Admin uses V1..V9x; catalog starts at V100.
--
-- "Name unique among ACTIVE services (case-insensitive)" is enforced without a partial index (H2 has none):
-- active_name_fold holds the folded name while the service is ACTIVE and is NULL once archived. NULLs never collide in
-- a unique constraint, so an archived service's name can be reused. The key is unique across all statuses.

CREATE TABLE catalog_service (
    id                  UUID PRIMARY KEY,
    org_id              UUID                     NOT NULL,
    service_key         VARCHAR(63)              NOT NULL,
    name                VARCHAR(100)             NOT NULL,
    active_name_fold    VARCHAR(400),
    owning_team_id      UUID                     NOT NULL,
    tier                VARCHAR(8),
    oncall_tool         VARCHAR(24),
    oncall_external_id  VARCHAR(200),
    oncall_policy_id    VARCHAR(200),
    status              VARCHAR(8)               NOT NULL,
    owner_missing       BOOLEAN                  NOT NULL,
    version             BIGINT                   NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_catalog_service_key UNIQUE (org_id, service_key),
    CONSTRAINT uq_catalog_service_active_name UNIQUE (org_id, active_name_fold)
);

CREATE INDEX ix_catalog_service_team ON catalog_service (org_id, owning_team_id);
CREATE INDEX ix_catalog_service_list ON catalog_service (org_id, status, name);

CREATE TABLE catalog_dependency (
    org_id        UUID NOT NULL,
    service_id    UUID NOT NULL,
    depends_on_id UUID NOT NULL,
    PRIMARY KEY (service_id, depends_on_id)
);

CREATE INDEX ix_catalog_dependency_org ON catalog_dependency (org_id);
CREATE INDEX ix_catalog_dependency_target ON catalog_dependency (depends_on_id);

CREATE TABLE catalog_runbook (
    id         UUID PRIMARY KEY,
    org_id     UUID          NOT NULL,
    service_id UUID          NOT NULL,
    sort_order INT           NOT NULL,
    title      VARCHAR(200)  NOT NULL,
    url        VARCHAR(2048) NOT NULL
);

CREATE INDEX ix_catalog_runbook_service ON catalog_runbook (service_id, sort_order);

CREATE TABLE catalog_alert_rule (
    org_id      UUID         NOT NULL,
    service_id  UUID         NOT NULL,
    sort_order  INT          NOT NULL,
    label_key   VARCHAR(100) NOT NULL,
    label_value VARCHAR(200) NOT NULL,
    PRIMARY KEY (service_id, label_key, label_value)
);

CREATE INDEX ix_catalog_alert_rule_org ON catalog_alert_rule (org_id);
