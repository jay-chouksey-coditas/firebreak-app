# firebreak-reporting Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the Reporting module: event-fed `rpt_` read models (MVP capture) plus the v1 queries, REST API, settings, rebuild job and dashboards for incident counts, MTTA/MTTM/MTTR, follow-up completion/ageing and the section 10 success metrics.

**Architecture:** Reporting is a sink. Listeners translate other modules' events into idempotent upserts on `rpt_*` tables (ids, timestamps and flags only). Query services compute durations and rates at query time from those rows, applying the inclusion rules of specs.md section 3.3. The public `api` package holds `ReportingQueries`, `ReportingSettingsService`, `ReportingRebuild` and their records; everything else lives in `internal`. Anything reporting needs from another module (plan, severities, team owner, canView, titles) is reached through small ports in `internal.port`, so the core compiles and is testable against `firebreak-common` alone; adapters to the owners' `api` are added when those modules exist (see Current status).

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0 (`@ApplicationModuleListener`, `Scenario`), PostgreSQL + Flyway + Spring `JdbcClient`, Testcontainers, JUnit 5 + AssertJ, ArchUnit; React/Vite/TS in `frontend/apps/web/src/features/reporting/`.

**Spec:** `backend/firebreak-reporting/specs.md` (module spec), tests in `backend/firebreak-reporting/test.md`; requirements `requirement.md` section 5.7, 10, 11.1; decisions in `docs/open-questions.md` (C3, C7, E10, H1-H6); scaffold rules in `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`.

## Global Constraints

- Maven artifact `firebreak-reporting`, package root `com.firebreak.reporting`; `api` package public (`@NamedInterface("api")` already set), `internal` private.
- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0. Build with `backend/mvnw` (wrapper, Maven 3.9.16).
- Feature modules depend only on `firebreak-common` for now (scaffold spec). common specs.md section 3.2 would allow reporting to depend on every module except `integrations` and `app`; add such a dependency only for a module that already publishes the needed `api` (never on `app`, never on `integrations`).
- Read models only: reporting writes no other module's data; no titles or free text stored in `rpt_*` (FR-DEC-07). Every table keyed by `org_id`.
- Listeners use `@ApplicationModuleListener`. Reporting publishes no domain events; only `AuditEvent` for settings change and rebuild start.
- Durations: wall-clock, computed at query time; negative durations excluded and counted in `excludedInvalid`. Mean and median, plus `n`.
- Free plan: every `ReportingQueries` method and every `/api/v1/reports` endpoint returns 403 `PLAN_REQUIRED`; data keeps being captured.
- Assumptions taken from test.md section 7 (used unless the spec is amended): ISO weeks starting Monday; `from` inclusive, `to` exclusive; filters OR within a dimension, AND across; even-n median = mean of middle two; percents to one decimal; empty denominator gives `percent = null`; bad params give 400 `ApiError` (`ValidationException`); plan check before role check.
- Default "now" in tests is `2026-04-15T12:00:00Z` through an injected `Clock`.
- Datasets DS-MTTX, DS-RST, DS-SVC, DS-SUC, DS-CAD, DS-PIR, DS-FUP-M, DS-FUP-D, DS-AGE, DS-BASE are those in test.md section 1.5; build them once as test fixtures in Task 2 and reuse.

## Current status

Done (scaffold plan, implemented):
- [x] `backend/firebreak-reporting/pom.xml` (deps: `firebreak-common`, `spring-modulith-api`), registered in `backend/pom.xml` and in `firebreak-app`.
- [x] Packages `com.firebreak.reporting` (`@ApplicationModule(displayName = "Reporting")`), `.api` (`@NamedInterface("api")`), `.internal`: `package-info.java` only.
- [x] `ModuleStructureTest` in `firebreak-app` verifies module boundaries and cycles.
- [x] Frontend placeholder `ReportingPage` (per specs.md section 8; to be replaced in Task 17).

Missing (all of it, planned below):
- [ ] No Java classes beyond `package-info.java`; no `src/test`; no tests.
- [ ] No database stack anywhere in the repo (no JDBC/JPA/Flyway/PostgreSQL/Testcontainers in any pom); scaffold deliberately deferred it to the first real feature.
- [ ] `firebreak-common` contains only `DomainEvent { Instant occurredAt(); }`. The specs.md common types reporting needs are absent: `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId`, `AuditEvent`, `RequestContext`, `ApiError`, `FirebreakException` hierarchy (`ForbiddenException`, `ValidationException`), `IncidentEvent`, `eventId()`/`orgId()` on events, `Clock` bean.
- [ ] All other feature modules (admin, catalog, incident, people, comms, statuspage, actions, timeline, pir) are still empty scaffolds: none publishes the events in specs.md section 6, none exposes `IncidentAccess`, `Entitlements`, `OrgSettingsQuery` or the bulk-read APIs of section 3.5.
- [ ] Git log shows only "first commit" and "added test files and specs": nothing of this module is implemented.

Consequence: Task 0 is a gate (common prerequisites). Tasks 1-5 and 7-16 are written against reporting-owned input records and ports and can be built and tested now; Task 6 (event adapters) and the adapter halves of ports are completed per owner as the owner modules publish their events.

## Review Focus

1. Replayed or out-of-order events must not corrupt counters or drop unrelated fields (G-01, G-02): `overdue_update_count` and `reopen_count` double-increment under redelivery; a single row-level `last_event_at` drops a late event of a different kind. Pinned in Task 2 (IDM-002, IDM-003, IDM-008, IDM-012).
2. Event arrives before its creating event (follow-up before `IncidentDeclared`, `PageAcknowledged` before `PageTriggered`) must not fail or lose data (G-05, G-06). Pinned in Tasks 2, 4, 5.
3. Empty or degenerate result sets (no incidents, zero denominator, no baseline, org with fewer than two severities, incident with no service or no owning team) must return empty series or `percent = null`, never 500 or NaN (G-09, G-19). Pinned in Tasks 8-11.
4. Restricted content leakage: a masked drill-down row must carry no id or title, and no `rpt_*` column may hold restricted text; `exclude_restricted` must also hide follow-ups (H5). Pinned in Tasks 9, 13.
5. Cross-tenant reads and time-zone bucketing across DST / non-UTC orgs (ORG-X, ORG-K, ORG-NY): every query must filter by `org_id`; buckets by `declared_at` in the request tz. Pinned in Tasks 7, 14.

---

### Task 0: Gate - confirm prerequisites in `firebreak-common` (not part of this module)

**Files:**
- Read only: `backend/firebreak-common/specs.md` sections 2, 3.3; `backend/firebreak-common/src/main/java/com/firebreak/common/`

**Interfaces:**
- Consumes (must exist in `com.firebreak.common` before Task 1 compiles beyond placeholders): `OrgId(UUID)`, `UserId(UUID)`, `TeamId(UUID)`, `ServiceId(UUID)`, `IncidentId(UUID)` records; `DomainEvent` extended with `UUID eventId()` and `OrgId orgId()`; `AuditEvent(orgId, actor, entityType, entityId, action, before, after, occurredAt)`; `ApiError`; `ForbiddenException(code)`, `ValidationException(code)`; `RequestContext`.
- Produces: nothing.

- [ ] **Step 1:** Check each type above exists in `firebreak-common`. Trace: specs.md section 6, test.md TC-RPT-EVT-023.
- [ ] **Step 2:** If any is missing, stop and have the common owner add it (reporting must not define substitutes for shared kernel types). Record the outcome in the PR description. Expected: all present.

---

### Task 1: Persistence foundation and schema

Traces: specs.md 3.1, 10 (NFR-05 indexes); test.md TC-RPT-NFR-002, TC-RPT-PHS-001 (tables exist).

**Files:**
- Modify: `backend/firebreak-reporting/pom.xml` (add `spring-boot-starter-jdbc`, `flyway-core`, `flyway-database-postgresql`, `postgresql`; test: `spring-boot-starter-test`, `spring-modulith-starter-test`, `testcontainers-postgresql`, `archunit-junit5`)
- Create: `src/main/resources/db/migration/reporting/V1__rpt_schema.sql`
- Create: `src/test/java/com/firebreak/reporting/internal/SchemaIT.java`, `src/test/java/com/firebreak/reporting/support/PostgresTestBase.java`

**Interfaces:**
- Produces: tables `rpt_incident_fact`, `rpt_incident_service`, `rpt_followup_fact`, `rpt_page_fact`, `rpt_participation`, `rpt_contributing_factor`, `rpt_org_settings`, `rpt_processed_event(org_id, event_id, PRIMARY KEY(org_id, event_id))` and column names exactly as specs.md 3.1 (snake_case). Natural keys: `(org_id, incident_id)`, `(org_id, incident_id, service_id)`, `(org_id, action_id)`, `(org_id, page_id)`, `(org_id, incident_id, user_id, joined_at)`. Indexes `(org_id, declared_at)`, `(org_id, service_id)`, `(org_id, team_id)`. `PostgresTestBase`: Testcontainers Postgres with Flyway location `classpath:db/migration/reporting`.

- [ ] **Step 1: Write the failing test** `SchemaIT.tablesAndIndexesExist` asserts every table above exists and that `pg_indexes` lists the three NFR-05 indexes (TC-RPT-NFR-002).
- [ ] **Step 2:** Run `backend/mvnw -pl firebreak-reporting verify -Dit.test=SchemaIT`. Expected: FAIL (no migration).
- [ ] **Step 3:** Add dependencies and `V1__rpt_schema.sql`. Timestamps `timestamptz`, ids `uuid`, durations `bigint` seconds. `rpt_processed_event` is added on top of specs.md 3.2 to resolve gap G-02 (counters only; see Task 2).
- [ ] **Step 4:** Re-run: PASS. Then run `backend/mvnw verify` from `backend/` to confirm `firebreak-app` still starts: `HealthEndpointTest` runs with no database, so the app must not require a datasource. If it fails, make the datasource optional in `firebreak-app/application.yml` (spring.flyway.enabled/auto-config exclusion) rather than weakening that test.
- [ ] **Step 5: Commit** `feat(reporting): rpt_ schema and persistence foundation`

---

### Task 2: Incident fact projection and idempotency

Traces: specs.md 3.1 `rpt_incident_fact`, 3.2, 6, AC14, AC8, AC6, AC17; test.md TC-RPT-PRJ-001..030, TC-RPT-IDM-001..012.

**Files:**
- Create: `internal/projection/IncidentFactProjection.java`, `internal/projection/IncidentFactRepository.java`, `internal/projection/ProjectionInputs.java` (records below)
- Test: `src/test/java/com/firebreak/reporting/internal/projection/IncidentFactProjectionIT.java`, `.../support/Fixtures.java` (DS-MTTX, DS-RST builders)

**Interfaces:**
- Produces (reporting-owned inputs, mapped from owner events in Task 6; names mirror specs.md 6 fields):
  `record IncidentDeclaredIn(UUID eventId, OrgId org, IncidentId incident, UUID severityId, boolean restricted, DetectionSource source, Instant declaredAt)`; `IncidentStateChangedIn(eventId, org, incident, String to, boolean reopened, Boolean falseAlarm, Instant occurredAt)`; `SeverityChangedIn(eventId, org, incident, UUID toSeverityId, Instant occurredAt)`; `VisibilityChangedIn(eventId, org, incident, boolean restricted, Instant occurredAt)`; `KeyTimestampsIn(eventId, org, incident, Instant detectedAt, declaredAt, acknowledgedAt, mitigatedAt, resolvedAt, Instant occurredAt)`; `IcAssignedIn`, `InternalUpdateIn`, `PublicUpdateIn`, `CadenceChangedIn(Integer intervalMinutes, ...)`, `UpdateOverdueIn`, `PirCreatedIn(Instant dueAt)`, `PirPublishedIn(Instant publishedAt, List<String> factorTags)`, each with `eventId, org, incident, occurredAt`.
  `class IncidentFactProjection { void on(IncidentDeclaredIn e); void on(IncidentStateChangedIn e); ... }` one overload per record.
- Idempotency rule (decides G-01/G-02): scalar fields are guarded per field group (key timestamps, severity, state, visibility, each first-X timestamp) with their own `*_event_at`, not one row-level value; counters (`reopen_count`, `overdue_update_count`) increment only when `(org_id, eventId)` is newly inserted in `rpt_processed_event`. `last_event_at` is still maintained as max of all. Rows are created by upsert from any event (partial rows allowed), so a late `IncidentDeclared` fills the rest (G-05).

- [ ] **Step 1: Write failing tests** in `IncidentFactProjectionIT` (names = test IDs):
  - `prj001_declaredCreatesRow`: `IncidentDeclaredIn(I1, SEV1, restricted=false, ALERT, 10:04)` gives `severity_id=SEV1`, `detection_source=ALERT`, `declined=false`, `false_alarm=false`, `reopen_count=0`, `declared_at=10:04`.
  - `prj006_declined`: state to `Declined` sets `declined=true`.
  - `prj007_falseAlarmOnResolved`: `to=Resolved, falseAlarm=true` sets `false_alarm=true`; `prj008_reopenClears`: reopen sets `false_alarm=false`, `reopen_count=1`.
  - `prj025_keyTimestampsBackdated`: later `KeyTimestampsIn` with `mitigatedAt=10:15` overwrites 10:30 (AC6).
  - `prj_firstIc/firstInternal/firstPublic`: only first value kept; `StatusUpdate` with audience PUBLIC never sets `first_internal_update_at` (E10).
  - `idm002_sameOverdueTwice`: same `eventId` twice gives `overdue_update_count=1`; `idm012_distinctOverdue`: two eventIds give 2.
  - `idm003_sameReopenTwice` gives `reopen_count=1`.
  - `idm006_olderTimestampsIgnored`, `idm007_olderSeverityIgnored` (SEV1 stays), `idm008_olderDifferentKindApplied` (late severity change at t4 applied after timestamps at t5), `idm009_equalOccurredAtEitherOrder`, `idm010_outOfOrderResolveReopen` (final state reopened, `reopen_count=1`), `idm005_declaredUpsert` (one row, no duplicate-key error), `idm004_fullReplayDsMttx` (all table contents identical after replay).
  - `unknownStateEnumDoesNotThrow` (EVT-025): `to="SomeNewState"` stores state as given, no exception.
- [ ] **Step 2:** Run `backend/mvnw -pl firebreak-reporting verify -Dit.test=IncidentFactProjectionIT`. Expected: FAIL (classes missing).
- [ ] **Step 3:** Implement `IncidentFactProjection` as `@Transactional` JdbcClient upserts (`INSERT ... ON CONFLICT (org_id, incident_id) DO UPDATE` with `CASE WHEN excluded.<group>_event_at > current THEN ...`). Add per-group `*_event_at` columns via `V2__rpt_event_guards.sql`.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): incident fact projection with idempotent upserts`

---

### Task 3: Affected services and team snapshot

Traces: specs.md 3.1 `rpt_incident_service`, H3, AC7, AC22; test.md TC-RPT-SVC-001..010, TC-RPT-EVT-004.

**Files:**
- Create: `internal/projection/ServiceRowProjection.java`, `internal/port/ServiceOwnerLookup.java`
- Test: `.../projection/ServiceRowProjectionIT.java`

**Interfaces:**
- Produces: `interface ServiceOwnerLookup { Optional<TeamId> owningTeam(OrgId org, ServiceId service); }` (adapter over `catalog.api` added when catalog exists; until then tests use a stub).
  `record ServicesChangedIn(UUID eventId, OrgId org, IncidentId incident, Set<ServiceId> added, Set<ServiceId> removed, Instant occurredAt)`; `ServiceRowProjection.on(ServicesChangedIn)`; `IncidentDeclaredIn` also seeds services (add `Set<ServiceId> affectedServiceIds` to it in Task 2's record, or call this projection from the declared handler).

- [ ] **Step 1: Write failing tests:** `svc001_declaredWithS1S2` (DS-SVC J1: rows (S1, team A) and (S2, team B), `team_from_current=false`); `svc004_serviceMovedAfterwards` (stub now maps S1 to B; existing row stays A, AC22); `svc_removeDeletesRow`; `svc007_removedThenReadded` (decision: a re-add takes a **new** snapshot; record in a code comment, G-10); `svc005_catalogUnavailable` (stub throws: handler throws so the registry re-delivers, no row with null team, G-08); `svc006_serviceWithoutOwner` (stores `team_id` null, counted under "No team" bucket in Task 8, G-09); `svc_noServicesIncident` (no rows).
- [ ] **Step 2:** Run tests; Expected: FAIL.
- [ ] **Step 3:** Implement snapshot-on-add: insert only when the `(org, incident, service)` row is absent; never update `team_id` on conflict.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): affected service rows with team snapshot`

---

### Task 4: Follow-up fact projection

Traces: specs.md 3.1 `rpt_followup_fact`, H2, 6; AC12, AC21; test.md TC-RPT-FUF-001..013, TC-RPT-EVT-017..020.

**Files:**
- Create: `internal/projection/FollowUpProjection.java`
- Test: `.../projection/FollowUpProjectionIT.java`

**Interfaces:**
- Produces: `record ActionCreatedIn(UUID eventId, OrgId org, UUID actionId, IncidentId incident, ActionKind kind, UserId owner, TeamId team, String priority, LocalDate dueDate, Instant occurredAt)`; `ActionConvertedIn(..., Instant createdAt)`; `ActionUpdatedIn(eventId, org, actionId, Optional<UserId> owner, Optional<TeamId> team, Optional<LocalDate> dueDate, Optional<String> priority, Instant occurredAt)`; `ActionStatusChangedIn(eventId, org, actionId, String to, Instant completedAt, Instant occurredAt)`; `enum ActionKind { LIVE, FOLLOW_UP }`; `FollowUpProjection.on(...)` per record.
- Decisions on gaps: `due_at` = end of the due date (23:59:59.999) in the org timezone (G-24); a status reversal away from done/abandoned clears `done_at`/`abandoned_at` (G-14); `restricted` is joined from `rpt_incident_fact` at query time rather than copied, which removes the G-06 ordering problem (column kept and back-filled on `IncidentDeclaredIn`/`VisibilityChangedIn` for rebuild parity).

- [ ] **Step 1: Write failing tests:** `fuf001_createdFollowUp` (kind FOLLOW_UP creates row with `team_id=B`, status todo, `created_at` = occurredAt); `fuf_liveIgnored` (kind LIVE creates no row, AC12); `fuf003_updatedTeam` (ActionUpdated team to C changes `team_id`); `fuf010_noTeamIsUnassigned` (`team_id` null; ownership teams of the owner ignored, AC21); `fuf008_statusDone` sets `done_at`; abandoned sets `abandoned_at`; `fuf012_reversal` clears timestamps; `fuf013_convertedLiveAction` creates row using event `createdAt` (G-15: requires owner to add `createdAt` to `ActionConvertedToFollowUp`); `fuf011_followUpBeforeIncident` (row stored; joins correctly once the incident fact arrives); replay twice leaves row unchanged.
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement upserts guarded by `last_event_at`; status never moves backward by an older event.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): follow-up fact projection`

---

### Task 5: Page, participation and contributing-factor capture (MVP, shown Later)

Traces: specs.md 3.1 `rpt_page_fact`, `rpt_participation`, `rpt_contributing_factor`, 11 (MVP capture); test.md TC-RPT-CAP-001..010, TC-RPT-PHS-001, TC-RPT-EVT-009..012.

**Files:**
- Create: `internal/projection/PageParticipationProjection.java`, `internal/projection/FactorProjection.java`
- Test: `.../projection/CaptureProjectionIT.java`

**Interfaces:**
- Produces: `PageTriggeredIn(eventId, org, pageId, incident, TargetKind kind, UUID targetId, Instant occurredAt)`, `PageDispatchedIn(.., Instant sentAt)`, `PageAcknowledgedIn(.., UserId by, Instant ackAt)`, `ParticipantJoinedIn`, `ParticipantLeftIn`; `FactorProjection.on(PirPublishedIn)` replaces the incident's factor rows (G-26 decision).

- [ ] **Step 1: Write failing tests:** `cap001_pageLifecycle` (triggered, dispatched, acknowledged fill `target_*`, `sent_at`, `acknowledged_at`, `acknowledged_by`); `cap006_ackBeforeTriggered` (partial row then completed, G-05); `cap_participantJoinLeave` (row with `joined_at`/`left_at`); `cap010_factorsReplaced` (republish with different tags replaces rows); replay twice leaves rows unchanged.
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement as upserts on the natural keys from Task 1.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): capture pages, participation and factors`

---

### Task 6: Event listeners (adapters from owner events) and contract tests

Traces: specs.md 6, 10 (NFR-02); test.md TC-RPT-EVT-001..025, TC-RPT-PRJ-024, TC-RPT-NFR-005.

**Files:**
- Create: `internal/listener/IncidentEventListeners.java`, `PeopleEventListeners.java`, `CommsEventListeners.java`, `ActionEventListeners.java`, `PirEventListeners.java`, `TimelineEventListeners.java`, `AdminEventListeners.java` (one class per owner, so each can land when its owner's events exist)
- Test: `src/test/java/com/firebreak/reporting/internal/listener/EventContractTest.java`, `ListenerStyleArchTest.java`

**Interfaces:**
- Consumes: Task 2-5 inputs; owner event records in `com.firebreak.<owner>.api.events` (names/fields in specs.md 6).
- Produces: one `@ApplicationModuleListener` method per consumed event that maps fields to the matching `*In` record and delegates. `StatusUpdatePublished` maps to `InternalUpdateIn` only when `audience` is internal; `IncidentDeclared.source == ALERT_TRIAGE` maps to `ALERT`, anything else `MANUAL`; `UpdateCadenceChanged.intervalMinutes != null` sets `cadence_applies` (latest value wins, G-12).

Per owner, executed only once that owner publishes the event (repeat Steps 1-5 per owner; tick each owner independently):
- [ ] **Step 1 (per owner): Write failing tests:** publish the owner's real event record with `ApplicationEventPublisher` inside a Modulith `Scenario` and assert the `rpt_*` row (e.g. EVT-001 `IncidentDeclared{source=ALERT_TRIAGE}` gives `detection_source=ALERT`); contract test asserts each field in specs.md 6 exists with the expected type and that `eventId()`, `orgId()` are present (EVT-023). Skip an owner whose events do not exist yet and note it in the PR.
- [ ] **Step 2:** Add the Maven dependency on that owner (allowed by common specs.md 3.2) and run; Expected: FAIL.
- [ ] **Step 3:** Implement the listener class; unknown enum values are logged and the other fields still applied (EVT-025).
- [ ] **Step 4:** Run; Expected: PASS. Also `ListenerStyleArchTest` (ArchUnit, EVT-024): every listener method in `com.firebreak.reporting.internal.listener` is annotated `@ApplicationModuleListener`.
- [ ] **Step 5:** Failure isolation (PRJ-024, NFR-005): a test whose projection throws leaves the publishing transaction (a fake publisher) committed; the event stays in the publication registry for retry. Commit `feat(reporting): event listeners for <owner>`.

Owners tracked: [ ] incident, [ ] timeline, [ ] people, [ ] comms, [ ] statuspage, [ ] actions, [ ] pir, [ ] admin (`RetentionPolicyChanged`). Also add `RoleAssigned` (default IC: `kind = DEFAULT_DECLARER` counts, FR-PPL-02) under people.

---

### Task 7: Settings, baseline source and audit

Traces: specs.md 3.1 `rpt_org_settings`, 4 `ReportingSettingsService`, 5, H1, H5, AC20; test.md TC-RPT-SET-001..009, TC-RPT-BASE-001..003, TC-RPT-EVT-026, 029.

**Files:**
- Create: `api/ReportingSettings.java`, `api/BaselineSource.java`, `api/ReportingSettingsService.java`, `internal/settings/ReportingSettingsServiceImpl.java`, `internal/port/OrgDirectory.java`
- Test: `.../internal/settings/ReportingSettingsServiceIT.java`

**Interfaces:**
- Produces: signatures exactly as specs.md 4: `record ReportingSettings(boolean excludeRestricted, BaselineSource baselineSource, Duration manualBaseline, Duration autoBaseline)`; `enum BaselineSource { AUTO, MANUAL }`; `ReportingSettings get(OrgId)`; `ReportingSettings update(OrgId, ReportingSettings)`.
  `interface OrgDirectory { Instant createdAt(OrgId); ZoneId timezone(OrgId); boolean isPaid(OrgId); OrgRole role(OrgId, UserId); }` (adapter over `admin.api`).
- Decisions on G-13: `MANUAL` requires `manualBaseline > 0` else `ValidationException` code `VALIDATION_FAILED`; `autoBaseline` is read-only (ignored from input); a no-op update writes nothing and publishes no `AuditEvent`; non-Admin gets `ForbiddenException`.

- [ ] **Step 1: Write failing tests:** `set_defaults` (`get` on a new org returns `excludeRestricted=false`, `AUTO`, nulls); `base002_manualSwitchesSource` (Admin sets MANUAL 100 min: source MANUAL, audit event `{entityType="reporting settings", action=UPDATED, before, after, actor}`, AC20); `set_manualWithoutValue_400`; `set_nonAdmin_403_noAudit` (EVT-029); `set_noOpNoAudit`; `set_isolatedPerOrg`.
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement with JdbcClient upsert on `rpt_org_settings`; publish `AuditEvent` through `ApplicationEventPublisher` in the same transaction.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): reporting settings with audit`

---

### Task 8: Calculation core - inclusion rules, buckets, statistics (unit)

Traces: specs.md 3.2, 3.3, 3.4 header, `ReportFilter`; test.md TC-RPT-BKT-001..014, TC-RPT-INC-001..013, TC-RPT-DUR-003, TC-RPT-DUR-022/023.

**Files:**
- Create: `api/ReportFilter.java`, `api/Granularity.java`, `api/CountGroupBy.java`, `api/DurationMetric.java`, `api/CountSeries.java`, `api/DurationSeries.java`, `api/RateSeries.java`, `api/FollowUpAgeing.java`, `api/IncidentRef.java`, `api/MttrBaseline.java` (records/enums exactly as specs.md 4); `internal/query/Buckets.java`, `internal/query/Stats.java`, `internal/query/Inclusion.java`, `internal/query/IncidentFilterSql.java`
- Test: `src/test/java/com/firebreak/reporting/internal/query/BucketsTest.java`, `StatsTest.java`, `InclusionTest.java`

**Interfaces:**
- Produces: `static Instant Buckets.start(Instant declaredAt, Granularity g, ZoneId zone)` (ISO week Monday; day/month in `zone`); `static List<Instant> Buckets.range(from, to, g, zone)`; `record Summary(double mean, double median, long n)`; `static Optional<Summary> Stats.of(List<Long> seconds)`; `static Double Stats.percent(long num, long den)` (null when `den == 0`, one decimal); `Inclusion.countsAsIncident(IncidentRow)` = declared, not declined, not false alarm; `Inclusion.start(IncidentRow)` = `detectedAt` else `declaredAt`; `IncidentFilterSql` builds the WHERE for severity/service/team (OR within, AND across), org id always first predicate, and the `exclude_restricted` predicate.
- Decisions: org tz is the default when the request has none, UTC fallback (G-29, specs.md 13 wins over 3.3); a team filter matches on `rpt_incident_service.team_id`.

- [ ] **Step 1: Write failing tests:** `StatsTest.evenMedian` (`[60, 90]` min gives median 75, mean 75); `StatsTest.dsMttx` (TTA `[6, 10, 5]` min: mean 7.00, median 6, n 3); `StatsTest.percentZeroDenominatorIsNull`; `BucketsTest.isoWeekMonday`, `dayInKolkataBoundary` (2026-04-01T20:00Z is 2026-04-02 in +05:30), `monthInNewYorkAcrossDst`; `InclusionTest.declinedAndFalseAlarmExcluded`, `startFallsBackToDeclared` (DUR-003).
- [ ] **Step 2:** Run `backend/mvnw -pl firebreak-reporting test`. Expected: FAIL.
- [ ] **Step 3:** Implement as pure functions. A negative duration is detected by callers via `seconds < 0` and counted, never passed to `Stats.of`.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): report calculation core and api records`

---

### Task 9: Incident counts, false alarms and drill-down

Traces: specs.md 3.3, 4 `incidentCounts`, `falseAlarms`, `drillDown`, FR-RPT-01, FR-DEC-07, C3, H3, H5; AC1, 2, 7, 8, 9, 17, 22; test.md TC-RPT-CNT-001..016, TC-RPT-INC-001..013, TC-RPT-DRL-001..013, TC-RPT-ISO-001..007.

**Files:**
- Create: `internal/query/IncidentCountQuery.java`, `internal/query/DrillDownQuery.java`, `internal/port/SeverityDirectory.java`, `internal/port/IncidentVisibility.java`, `internal/port/IncidentTitles.java`
- Test: `.../query/IncidentCountQueryIT.java`, `DrillDownQueryIT.java`

**Interfaces:**
- Consumes: Task 2/3 tables, Task 7 settings, Task 8 `Inclusion`, `Buckets`.
- Produces: `CountSeries IncidentCountQuery.counts(ReportFilter f, CountGroupBy g)`; `CountSeries falseAlarms(ReportFilter f)`; `List<IncidentRef> DrillDownQuery.list(ReportFilter f, Instant bucketStart, String key, UserId viewer)`.
  `interface SeverityDirectory { List<SeverityInfo> severities(OrgId org); }` with `record SeverityInfo(UUID id, String name, int rank)`; top-2 = two lowest ranks (G-19: fewer than two severities means those that exist).
  `interface IncidentVisibility { boolean canView(OrgId, IncidentId, UserId); }`; `interface IncidentTitles { Map<IncidentId,String> titles(OrgId, Collection<IncidentId>); }`.
- A service or team breakdown counts an incident once per service and once per distinct owning team; incidents with no service or no team go under key `NONE`, so breakdown can exceed the total (G-09).

- [ ] **Step 1: Write failing tests:** `cnt_dsMttx` (day 2026-04-02: total 3, by severity SEV1=2, SEV2=1; false alarms 1); `cnt002_teamsAB` (DS-SVC J1: total 1, team A 1, team B 1, AC7); `cnt_sameTeamTwiceCountsOnce` (J2 services S1+S3 both team A: team A = 1); `cnt_severityChangedSev3ToSev1` (only under SEV1, AC8); `cnt_triageNeverPromoted` (no row, AC2); `cnt_reopenedCountedOnce`; `cnt_falseAlarmThenReopenCountsAgain` (AC17); `cnt_restrictedIncludedByDefault` (DS-RST: 4); `cnt_excludeRestricted` (3, and follow-ups gone in Task 11); `cnt_emptyRange` (empty points, no error); `iso_orgXInvisible` (ORG-X data never in ORG-P results).
  Drill-down: `drl002_nonMemberMasked` (`IncidentRef(id=null-equivalent, visible=false)`: assert the serialised row has no id and no title), `drl003_memberSeesTitle`, `drl004_titlesOnlyForVisible`, `drl_declinedAbsent`, `drl_keyForFalseAlarmSeries` (G-20: key is the bucket start, groupBy ignored).
  Note: `IncidentRef(IncidentId id, boolean visible)` per specs.md 4; a masked row is constructed with `id = null`; REST layer adds titles for visible ones (Task 14).
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement with grouped SQL on `rpt_incident_fact` joined to `rpt_incident_service`; severity name/rank resolved after aggregation via `SeverityDirectory`.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): incident counts, false alarms and masked drill-down`

---

### Task 10: Response times (TTA, TTM, TTR and derived durations)

Traces: specs.md 3.4 duration rows, `DurationSeries`, FR-RPT-02, C7, E10; AC3-6, 18, 19; test.md TC-RPT-DUR-001..030, TC-RPT-SUC (alert/IC/public durations).

**Files:**
- Create: `internal/query/ResponseTimeQuery.java`
- Test: `.../query/ResponseTimeQueryIT.java`

**Interfaces:**
- Consumes: Tasks 8, 9.
- Produces: `List<DurationSeries> ResponseTimeQuery.responseTimes(ReportFilter f, Set<DurationMetric> metrics)`; `DurationPoint(Instant bucketStart, double meanSeconds, double medianSeconds, long n, long excludedOpen, long excludedInvalid)`. Definitions per specs.md 3.4: TTA = `acknowledged_at - start`; TTM = `mitigated_at - start`, else `resolved_at - start`; TTR = `resolved_at - start` for resolved/closed only (reopened or never resolved counts in `excludedOpen`); `ALERT_TO_DECLARED` only `detection_source = ALERT`; `DECLARED_TO_IC`; `DECLARED_TO_FIRST_PUBLIC_UPDATE`. Excluded: false alarms, declined. `excludedOpen` is defined for TTA, TTM and TTR as "would be included but timestamp absent and incident not terminal" (G-17).

- [ ] **Step 1: Write failing tests:** `dur001_ac3` (I1: TTA 6, TTM 30, TTR 60, alert-to-declared 4 min, mean=median); `dur002_dsMttx` (TTA mean 7.00 median 6 n 3; TTM mean 46.67 median 30 n 3; TTR mean 75.00 median 75 n 2, `excludedOpen` 1, `excludedInvalid` 0); `dur004_noMitigatedUsesResolved` (I2 TTM 90 = TTR 90); `dur005_mitigatedNotResolved` (I3: TTM 20 in n, TTR `excludedOpen` 1); `dur006_manualNoPage` (TTA 0); `dur007_manualEarlierDetection` (3 min); `dur008_backdatedMitigation` (TTM 15 after `KeyTimestampsIn`); `dur009_reopenLatest` (12:00 resolution gives 120 min); `dur010_reopenedExcludedOpen`; `dur011_closedIncluded`; `dur012_filters` (SEV1: TTA mean 5.50 median 5.5 n 2; S2: 10; team A: I1, I3); `dur013_restricted` (DS-RST TTR mean 65.00 median 60 n 3; `exclude_restricted` back to 75.00); `dur_negativeExcluded` (mitigated before detected: counted in `excludedInvalid`, not in n); `dur_falseAlarmExcluded` (I4); `dur_declinedExcluded` (I5); `dur_emptyBucket` (no point or n=0 without NaN).
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Fetch candidate rows per metric via `IncidentFilterSql`, compute seconds in Java with `Buckets` and `Stats` (sorting for median); no per-row SQL durations so tz/bucketing stay in one place.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): MTTA/MTTM/MTTR response-time query`

---

### Task 11: Section 10 success metrics and MTTR baseline

Traces: specs.md 3.4 (success rows), 3.1 baseline, H1, E10, 4 `successMetrics`, `mttrVsBaseline`; AC11, 19, 20; test.md TC-RPT-SUC-001..028, TC-RPT-BASE-001..017.

**Files:**
- Create: `internal/query/SuccessMetricsQuery.java`, `internal/query/MttrBaselineService.java`
- Test: `.../query/SuccessMetricsQueryIT.java`, `MttrBaselineServiceIT.java`

**Interfaces:**
- Consumes: Tasks 7-10.
- Produces: `List<RateSeries> SuccessMetricsQuery.successMetrics(ReportFilter f)` returning series named `FIRST_UPDATE_15MIN`, `CADENCE_ADHERENCE`, `PIR_WITHIN_SLA`, `FOLLOWUP_ON_TIME` (follow-up series delegates to Task 12); `RatePoint(Instant bucketStart, long numerator, long denominator, Double percent)`. `Optional<MttrBaseline> MttrBaselineService.mttrVsBaseline(ReportFilter f)`; `Optional<Duration> MttrBaselineService.computeAutoBaseline(OrgId)` run once when day 30 has passed: median TTR of top-2-severity incidents declared in `[createdAt, createdAt+30d)`, stored in `rpt_org_settings.mttr_baseline_auto`.
- Rules (specs.md 3.4): first update <= 15 min uses internal updates only, exactly 15:00 is met, incidents younger than 15 min excluded, top-2 severities by default (G-19: an explicit severity filter overrides); cadence adherence over resolved/closed with `cadence_applies`; PIR on timestamps (`pir_published_at <= pir_due_at`), not `withinDue` (G-25); baseline % = `(median - baseline) / baseline`, manual wins over auto, empty Optional when no baseline.

- [ ] **Step 1: Write failing tests:** `suc_dsSuc` (2 / 5 = 40.0 %: F1 met, F2 miss, F3 miss, F4 excluded, F5 excluded, F6 met at exactly 15:00, F7 miss); `suc006_publicDoesNotCount` (F7: declared to first public update median 5 min n 1, AC19); `suc_dsCad` (3 / 4 = 75.0 %); `suc_dsPir` (2 / 4 = 50.0 %, P4 excluded, P5 met at equal timestamps); `suc004_pirNoCreatedEvents` (series empty, no error, PHS-004); `suc_zeroDenominator` (percent null); `suc_freshMetrics` for alert-to-declared and declared-to-IC medians; `base001_auto` (DS-BASE: TTRs 60/90/120 gives 90 min, April median 72 gives -20.0 %); `base002_manualWins` (100 min, source MANUAL); `base_noBaselineEmpty` (Optional empty, REST maps to 204); `base_autoNotComputedBefore30Days`; `base_windowBoundary` (incident declared at `createdAt+30d` exactly excluded, G-13); `base_excludeRestricted` (BASE-016).
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement; the auto baseline is computed by a `@Scheduled` daily job plus lazily on first `mttrVsBaseline` call after day 30 (idempotent).
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): success metrics and MTTR baseline`

---

### Task 12: Follow-up completion, on-time, abandoned and ageing

Traces: specs.md 3.4 follow-up rows, 4 `followUpCompletion`, `followUpAgeing`, `abandonedFollowUps`, FR-RPT-03, FR-ACT-06, H2, H6; AC12, 13, 21, 25; test.md TC-RPT-FUP-001..022, TC-RPT-AGE-001..012.

**Files:**
- Create: `internal/query/FollowUpQuery.java`
- Test: `.../query/FollowUpQueryIT.java`

**Interfaces:**
- Consumes: Tasks 4, 7, 8.
- Produces: `List<RateSeries> followUpCompletion(ReportFilter f, boolean byTeam)` (series `COMPLETION`, `ON_TIME`; bucket weeks/months, `DAY` coerced to WEEK, G-23); `CountSeries abandonedFollowUps(ReportFilter f)`; `FollowUpAgeing followUpAgeing(ReportFilter f)` with `AgeBand(String label, long count)` labels `0-7`, `8-30`, `31-90`, `>90`, `TeamAgeing(TeamId teamIdOrNull, long open, long overdue, Duration oldest)`. Ageing ignores `from`/`to`; age in whole days floor of `now - created_at`; `team_id` null reported as "Unassigned" (filterable via sentinel `teamId=UNASSIGNED`).

- [ ] **Step 1: Write failing tests:** `fup001_ac12` (DS-FUP-M: 6 / 9 = 66.7 %, abandoned 1, live ignored); `fup002_ac25` (DS-FUP-D: 6 / 8 = 75.0 %, abandoned 2 separate, G-24 on-time for a follow-up done on the due date but after midnight UTC in an org tz still counts); `fup004_teamB_only` (owner in A and C, `teamId=B` counts for B only, AC21); `fup005_unassigned`; `fup_excludeRestricted` (FR1 vanishes, FUP-019); `fup_declinedIncidentFollowUps` (decision G-16: included, as follow-ups are real work; document in a comment); `fup_zeroDenominator` (all abandoned: percent null); `age002_ac13` (DS-AGE: bands 0-7: 2, 8-30: 2, 31-90: 3, >90: 2; oldest 200 days; age 7 days in 0-7, 8 in 8-30, 90 in 31-90, 91 in >90); `age003_overdue` (open and past due adds to `overdue`); `age_doneAbandonedExcluded`; `age_byTeam`.
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement with SQL aggregation on `rpt_followup_fact` joined to `rpt_incident_fact` (restricted, severity) and `rpt_incident_service` for severity/service filters.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): follow-up completion, abandoned and ageing`

---

### Task 13: `ReportingQueries` facade, plan gating and roles

Traces: specs.md 4 (`ReportingQueries`), 11.1, 7 roles; AC10, 16; test.md TC-RPT-AUTH-001..014, TC-RPT-ISO-006.

**Files:**
- Create: `api/ReportingQueries.java` (interface exactly as specs.md 4), `internal/ReportingQueriesImpl.java`, `internal/AccessGuard.java`
- Test: `.../internal/ReportingQueriesImplTest.java`

**Interfaces:**
- Consumes: Tasks 9-12, `OrgDirectory`, `RequestContext`.
- Produces: `ReportingQueries` with nine methods per specs.md (`incidentCounts`, `responseTimes`, `successMetrics`, `followUpCompletion`, `followUpAgeing`, `drillDown`, `falseAlarms`, `abandonedFollowUps`, `mttrVsBaseline`). `AccessGuard.requirePaidViewer(OrgId, UserId)`: Free plan throws `ForbiddenException("PLAN_REQUIRED")` first, then role check (Viewer+).

- [ ] **Step 1: Write failing tests:** `auth_freePlanEveryMethod_PLAN_REQUIRED` (parameterised over all nine methods, ORG-F); `auth003_dataStillCapturedAndShownAfterUpgrade` (switch stub to Paid: same data returned); `auth_planCheckBeforeRole` (assumption order); `auth_viewerAllowed` (G6); `auth_noRoleDenied`; `iso_filterAlwaysOrgScoped` (ORG-P request never returns ORG-X rows).
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement delegating facade; each method calls the guard first. Every request reads `ReportFilter.org` from `RequestContext`, never from the caller.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): ReportingQueries facade with plan gating`

---

### Task 14: REST API and request validation

Traces: specs.md 7, common 3.6; AC10, 16, 9; test.md TC-RPT-FLT-001..014, TC-RPT-AUTH-005..012, TC-RPT-DUR-002, TC-RPT-PHS-002, TC-RPT-DRL-*.

**Files:**
- Create: `internal/rest/ReportsController.java`, `internal/rest/ReportFilterBinder.java`, `internal/rest/SettingsController.java`, `internal/rest/RebuildController.java`, `internal/rest/ApiMapper.java`
- Test: `.../rest/ReportsControllerTest.java` (MockMvc), `ValidationTest.java`
- Modify: `backend/firebreak-reporting/pom.xml` (add `spring-boot-starter-web`)

**Interfaces:**
- Consumes: Tasks 7, 13, 15.
- Produces: routes under `/api/v1/reports` exactly as specs.md 7: `GET /incidents/counts?groupBy=`, `/incidents/response-times?metric=`, `/success-metrics` (also returns alert-to-declared and declared-to-IC `DurationSeries`; declared-to-first-public-update is returned here too, G-31), `/follow-ups/completion?byTeam=`, `/follow-ups/ageing`, `/incidents?bucket=&key=` (visible rows enriched with titles), `/incidents/false-alarms`, `/follow-ups/abandoned`, `/mttr-baseline` (204 when empty), `GET|PUT /settings`, `POST /rebuild`, `GET /rebuild/{runId}`. Not mapped in v1: `/contributing-factors`, `/responder-load` (404; G-32).
- Validation (G-22): missing/inverted `from`/`to` or range over 5 years, unknown `granularity`/`groupBy`/`metric`/`tz`, malformed UUID give 400 `ApiError{code:"VALIDATION_FAILED"}` with `details[]`; query params `severityId[]`, `serviceId[]`, `teamId[]`.

- [ ] **Step 1: Write failing tests:** `get_counts_dsMttx_200`; `dur002_api` (response-times TTR mean 75.00 median 75 n 2 excludedOpen 1); `freePlan_every_endpoint_403_PLAN_REQUIRED` (AC10); `viewer_put_settings_403`; `mttrBaseline_204_whenNone`; `validation_invertedRange_400`, `validation_badTz_400`, `validation_unknownGranularity_400`, `validation_badUuid_400`; `drilldown_masked_row_has_no_id_or_title_in_json`; `unmapped_responderLoad_404`; `error_body_is_ApiError_with_traceId`.
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement controllers as thin delegates to `ReportingQueries`; `ReportFilterBinder` applies defaults (org tz, UTC fallback) and validation.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): REST API under /api/v1/reports`

---

### Task 15: Rebuild job

Traces: specs.md 3.5, 4 `ReportingRebuild`, 5, H4, H3; AC23; test.md TC-RPT-RBD-001..018, TC-RPT-EVT-027, TC-RPT-NFR-010.

**Files:**
- Create: `api/ReportingRebuild.java`, `api/RebuildRunId.java`, `api/RebuildStatus.java`, `internal/rebuild/RebuildService.java`, `internal/port/BulkSource.java`
- Test: `.../rebuild/RebuildServiceIT.java`

**Interfaces:**
- Produces: `RebuildRunId start(OrgId org)`; `RebuildStatus status(RebuildRunId run)` where `enum State { RUNNING, SUCCEEDED, FAILED }` and `record RebuildStatus(State state, Instant startedAt, Instant finishedAt, String error)` (G-07: a failed run leaves live tables untouched; unknown run id gives 404). `interface BulkSource<T> { Page<T> page(OrgId org, Optional<String> cursor, int size); }` one per owner (incident, timeline, people, comms, statuspage, actions, pir; specs.md 3.5), implemented by adapters once owners add their bulk APIs.
- Behaviour: one run per org (second `start` while running throws `ConflictException`, REST 409); reads pages of about 500 into shadow tables `rpt_*_shadow`, swaps in one transaction; events newer than the run start are re-applied after the swap; existing `rpt_incident_service.team_id` values kept, missing ones filled from the owner's snapshot, else from current `ServiceOwnerLookup` with `team_from_current = true`; publishes one `AuditEvent` (actor, run id) on start (EVT-027).

- [ ] **Step 1: Write failing tests (stub `BulkSource`s):** `rbd001_truncateRebuildSameNumbers` (counts, TTR, completion identical to before, AC23); `rbd003_oldDataUntilSwap` (a query mid-run still sees old rows); `rbd009_secondStart_409`; `rbd_failureLeavesLiveTables`; `rbd_unknownRun_404`; `rbd006_missingSnapshotFilledFromCurrentOwner` (flagged `team_from_current=true`); `rbd007_existingSnapshotKept`; `rbd_eventsDuringRunReapplied`; `rbd_audited_once`; `rbd_adminOnly_403` (Viewer).
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement with a per-org advisory lock (`pg_try_advisory_lock`) for the 409 rule; swap by `ALTER TABLE ... RENAME` inside one transaction.
- [ ] **Step 4:** Re-run: PASS.
- [ ] **Step 5: Commit** `feat(reporting): admin-triggered rebuild with shadow tables`

---

### Task 16: Retention and architecture/NFR checks

Traces: specs.md 3.2 retention, 10 (NFR-02, 05, 08, 11); AC15; test.md TC-RPT-RET-001..008, TC-RPT-NFR-001, 002, 005..009, 013, TC-RPT-EVT-024, 028.

**Files:**
- Create: `internal/retention/RetentionPurge.java`
- Test: `.../retention/RetentionPurgeIT.java`, `src/test/java/com/firebreak/reporting/ArchitectureTest.java`, `.../perf/LargeOrgPerfIT.java` (tagged, not in default build)

**Interfaces:**
- Consumes: `OrgDirectory.retention(OrgId): Period` (add to the port, adapter over `admin.api.OrgSettingsQuery.retention()`), `RetentionPolicyChanged` (via Task 6 admin listener).
- Produces: `int RetentionPurge.purge(OrgId org)`; scheduled daily and on `RetentionPolicyChanged`. Decisions on G-03: cut-off compared against `declared_at` of the incident (follow-ups follow their incident), exclusive (`declared_at < now - retention` is purged), events arriving for an already-purged incident are dropped by the guard.

- [ ] **Step 1: Write failing tests:** `ret001_purgeAcrossAllTables` (incident past retention vanishes from fact, service, follow-up, page, participation, factor tables and from every report, AC15); `ret_onPolicyShortened`; `ret_atCutoffBoundary`; `ret_lateEventForPurgedIncidentDropped`; `ret_isolatedPerOrg`.
  `ArchitectureTest`: no `rpt_*` column named title/summary/name (NFR-007); no class outside `reporting` uses `com.firebreak.reporting.internal`; reporting publishes no `DomainEvent` other than `AuditEvent` (EVT-028); listener-style rule from Task 6; Modulith `ApplicationModules.verify()` for the reporting module.
  `LargeOrgPerfIT` (DS-LARGE, 1,000 services, 50 teams, ~40,000 incidents, ~120,000 follow-ups): p95 < 2 s per v1 GET over a 2-year range (NFR-001); run on demand with `-Pperf`.
- [ ] **Step 2:** Run; Expected: FAIL.
- [ ] **Step 3:** Implement purge as bounded batch deletes ordered by incident id; keep queries working during purge (no table locks).
- [ ] **Step 4:** Re-run: PASS; run `backend/mvnw verify` from `backend/` (full build including `ModuleStructureTest`).
- [ ] **Step 5: Commit** `feat(reporting): retention purge and architecture checks`

---

### Task 17: Frontend `features/reporting`

Traces: specs.md 8, NFR-09, NFR-10, E10, H1, H5, H6; test.md TC-RPT-UI-001..013, TC-RPT-NFR-011, 012.

**Files:**
- Modify/replace: `frontend/apps/web/src/features/reporting/ReportingPage.tsx` (placeholder)
- Create under `frontend/apps/web/src/features/reporting/`: `types.ts`, `api.ts`, `FilterBar.tsx`, `OverviewTab.tsx`, `IncidentsTab.tsx`, `ResponseTimesTab.tsx`, `FollowUpsTab.tsx`, `SettingsTab.tsx`, `ChartWithTable.tsx`, `UpgradePrompt.tsx`, plus `*.test.tsx`; Playwright specs in `frontend/apps/web/e2e/reporting.spec.ts`
- Read first: `frontend/apps/web/src/features/reporting/` (current placeholder), `frontend/packages/shared` (shared ids and API client)

**Interfaces:**
- Consumes: REST endpoints from Task 14. Response types mirror `api` records (`CountSeries`, `DurationSeries`, `RateSeries`, `FollowUpAgeing`, `ReportingSettings`, `MttrBaseline`); shared ids from `@firebreak/shared`.
- Produces: tabs Overview, Incidents, Response times, Follow-ups, Settings (Admin only); filter bar state in the URL query string; Contributing factors and Responder load tabs are not built (Later).

- [ ] **Step 1: Write failing tests (Vitest + Testing Library; Playwright for E2E):** `filterBar_roundTripsUrl` (UI-008: reload keeps range, granularity, severity, service, team); `overview_showsKpisWithTargets` (six section 10 tiles each with its target, separate "Median declared to first public update" tile, "No baseline yet" when 204, source label first 30 days / entered by admin, "Restricted incidents excluded" note when the setting is on); `incidents_falseAlarmsSeparate` and stacked bar by severity; `responseTimes_meanMedianToggleShowsN`; `followUps_abandonedNextToRatesNotInside`; `maskedRow_notClickable` (UI-013, text "Restricted incident"); `freePlan_showsUpgradePrompt_noCharts` (403 `PLAN_REQUIRED`); `settings_adminOnlyAndRebuildProgress`; `everyChart_hasTableView` (axe-core: no serious violations, UI-011); `phoneWidth_noHorizontalScroll` (375 x 812, UI-012).
- [ ] **Step 2:** Run `npm run test` in `frontend/` and `npm run build`. Expected: FAIL (components missing).
- [ ] **Step 3:** Implement tabs; every chart renders through `ChartWithTable`, which also provides the data-table alternative. Charting library is the implementer's choice (reuse the one already in `apps/web` if present).
- [ ] **Step 4:** Re-run tests, `npm run build` and `npm run lint` in `frontend/`: PASS, build clean.
- [ ] **Step 5: Commit** `feat(web): reporting dashboards`

---

## Self-review notes

- Spec coverage: FR-RPT-01 (Tasks 8-9, 14, 17), FR-RPT-02 (10), FR-RPT-03 and FR-ACT-06 (12), section 10 metrics and H1 (11), C3 (2, 9, 10), C7 (10), E10 (2, 10, 11), H2 (4, 12), H3 (3, 15), H4 (15), H5 (7, 9, 12), H6 (12), plan gating (13, 14), retention (16), MVP capture including pages and participation (2-6), idempotency (2). All AC1-AC25 land in Tasks 2-16 per test.md section 5 (AC16 and the responder-load and contributing-factor endpoints are Later and intentionally absent: FR-RPT-04/05, test.md TC-RPT-FAC-*, TC-RPT-LOAD-*, TC-RPT-AUTH-008 deferred; their data capture is Task 5).
- Out of scope per specs.md 1: per-incident TTx computation, overdue reminders, fatigue prompts, satisfaction survey.
- Spec gaps this plan had to decide (all from test.md section 7): G-01/G-02 (per-field guards plus processed-event ids), G-03, G-05, G-06, G-08, G-09, G-10, G-12 to G-14, G-17, G-19, G-21 to G-25, G-29, G-31, G-32. Gaps needing an owner-spec change rather than a reporting decision: G-04 (incident must keep a team snapshot or AC23 is relaxed), G-11 (owning team on `IncidentDeclared`/`AffectedServicesChanged`), G-15 (`createdAt` on `ActionConvertedToFollowUp`), G-28 (event catalog mismatch in common section 3.8), G-30 (user anonymisation of stored user ids).
