-- Admin baseline. Each later admin task adds its own migration (audit, org, users, teams, ...).
-- Keep every migration portable SQL: tests run it on H2 in PostgreSQL mode, production on PostgreSQL.
CREATE TABLE admin_schema_marker (
    id INTEGER PRIMARY KEY
);
