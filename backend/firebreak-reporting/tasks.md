# firebreak-reporting — Tasks

Purpose: event-fed `rpt_*` read models (captured from MVP) plus v1 queries, REST API, settings, rebuild job and dashboards for incident counts, MTTA/MTTM/MTTR, follow-up completion/ageing and the section 10 success metrics.

Sources: `requirement.md` (§5.7, §10, §11.1), `backend/firebreak-reporting/specs.md`, `backend/firebreak-reporting/plan.md` (Task 0-17 map 1:1 to RPT-T00..RPT-T17), `backend/firebreak-reporting/test.md` (IDs `TC-RPT-*`; assumptions G-01..G-32 in its §7).

Commands run from `backend/` (Testcontainers needs Docker). Module build: `./mvnw -pl firebreak-reporting verify`; full gate: `./mvnw verify`.

## Status snapshot

Exists:
- `pom.xml` (deps `firebreak-common`, `spring-modulith-api`), registered in `backend/pom.xml` and `firebreak-app`.
- Packages `com.firebreak.reporting` / `.api` (`@NamedInterface("api")`) / `.internal` with `package-info.java` only; `ModuleStructureTest` in `firebreak-app`; frontend placeholder `ReportingPage`.

Missing: all Java classes, `src/test`, the whole DB stack (no JDBC/Flyway/PostgreSQL/Testcontainers anywhere in repo), common shared types (only `DomainEvent` exists), and every owner module's published events/APIs (all feature modules are empty scaffolds).

## Prerequisites / cross-module dependencies

- `firebreak-common` (RPT-T00 gate): `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId`, `DomainEvent` with `eventId()`/`orgId()`, `AuditEvent`, `ApiError`, `ForbiddenException`, `ValidationException`, `RequestContext`, `Clock` bean. Reporting must not define substitutes.
- Owner events (specs §6) from incident, timeline, people, comms, statuspage, actions, pir, admin: listeners (RPT-T06) land per owner as events appear; Maven deps only on modules that already publish the needed `api` (never `app`, never `integrations`).
- Ports (internal) with stubs until owners exist: `ServiceOwnerLookup` (catalog), `OrgDirectory` (admin: createdAt, tz, plan, role, retention), `SeverityDirectory`, `IncidentVisibility`, `IncidentTitles` (incident), `BulkSource<T>` per owner for rebuild (specs §3.5).
- Owner-spec changes needed: G-04 (incident team snapshot), G-11 (owning team on `IncidentDeclared`), G-15 (`createdAt` on `ActionConvertedToFollowUp`), G-28 (event catalog mismatch), G-30 (user anonymisation).
- Provides: `ReportingQueries`, `ReportingSettingsService`, `ReportingRebuild` (api); REST `/api/v1/reports`; `AuditEvent` for settings change and rebuild start. Publishes no domain events.
- Datasets DS-MTTX, DS-RST, DS-SVC, DS-SUC, DS-CAD, DS-PIR, DS-FUP-M/D, DS-AGE, DS-BASE built once in RPT-T02 fixtures and reused.

## Tasks

- [ ] **RPT-T00 Gate: confirm `firebreak-common` prerequisites** [MVP]
  - Requirements: enabler (FR-DEC-07 tenancy, audit)
  - Depends on: common owner (not this module)
  - Deliverables: checklist of the common types above verified present; outcome recorded in PR description (no code)
  - Tests: TC-RPT-EVT-023 (contract fields)
  - Done when: every listed type exists in `com.firebreak.common`; otherwise work stops and common owner adds it.

- [ ] **RPT-T01 Persistence foundation and schema** [MVP]
  - Requirements: FR-DOC-04 (capture), NFR-05 (indexes)
  - Depends on: RPT-T00
  - Deliverables: pom deps (jdbc, flyway, postgresql, Testcontainers, archunit); `V1__rpt_schema.sql` (`rpt_incident_fact`, `_incident_service`, `_followup_fact`, `_page_fact`, `_participation`, `_contributing_factor`, `_org_settings`, `_processed_event`; 3 indexes); `PostgresTestBase`; app must still start with no datasource
  - Tests: TC-RPT-NFR-002, TC-RPT-PHS-001
  - Done when: `./mvnw -pl firebreak-reporting verify -Dit.test=SchemaIT` passes and `./mvnw verify` keeps `HealthEndpointTest` green.

- [ ] **RPT-T02 Incident fact projection and idempotency** [MVP]
  - Requirements: FR-DOC-04, FR-RPT-01/02 inputs, E10
  - Depends on: RPT-T01
  - Deliverables: `IncidentFactProjection`, `IncidentFactRepository`, `*In` input records; `V2__rpt_event_guards.sql` (per-group `*_event_at`); counters guarded by `rpt_processed_event`; partial rows allowed; `Fixtures` (DS-MTTX, DS-RST)
  - Tests: TC-RPT-PRJ-001..030, IDM-001..012 (AC6, AC8, AC14, AC17)
  - Done when: `-Dit.test=IncidentFactProjectionIT` passes (replay and out-of-order cases identical).

- [ ] **RPT-T03 Affected services and team snapshot** [MVP]
  - Requirements: FR-RPT-01 (by service/team), H3
  - Depends on: RPT-T02; catalog via `ServiceOwnerLookup`
  - Deliverables: `ServiceRowProjection`, `ServiceOwnerLookup`, `ServicesChangedIn`; snapshot team on add, never updated on conflict; re-add takes new snapshot; catalog failure rethrows for redelivery
  - Tests: TC-RPT-SVC-001..010, EVT-004 (AC7, AC22)
  - Done when: `-Dit.test=ServiceRowProjectionIT` passes.

- [ ] **RPT-T04 Follow-up fact projection** [MVP]
  - Requirements: FR-RPT-03, FR-ACT-06, H2
  - Depends on: RPT-T02
  - Deliverables: `FollowUpProjection` and `Action*In` records (LIVE ignored, `due_at` end-of-day in org tz, status reversal clears done/abandoned, converted action uses event `createdAt`); restricted joined at query time
  - Tests: TC-RPT-FUF-001..013, EVT-017..020 (AC12, AC21)
  - Done when: `-Dit.test=FollowUpProjectionIT` passes.

- [ ] **RPT-T05 Page, participation, contributing-factor capture** [MVP]
  - Requirements: FR-DOC-04 (capture); FR-RPT-04/05 data only (shown Later)
  - Depends on: RPT-T02
  - Deliverables: `PageParticipationProjection`, `FactorProjection` (factors replaced per PIR publish); upserts on natural keys; ack-before-trigger tolerated
  - Tests: TC-RPT-CAP-001..010, PHS-001, EVT-009..012
  - Done when: `-Dit.test=CaptureProjectionIT` passes.

- [ ] **RPT-T06 Event listeners and contract tests** [MVP]
  - Requirements: FR-DOC-04 (capture), NFR-02, NFR-05
  - Depends on: RPT-T02..T05; each owner's `api.events` (done per owner)
  - Deliverables: one `@ApplicationModuleListener` class per owner (incident, timeline, people incl. `RoleAssigned`, comms, statuspage, actions, pir, admin `RetentionPolicyChanged`); mapping rules (ALERT_TRIAGE -> ALERT, internal-only updates, cadence); unknown enums logged not thrown
  - Tests: TC-RPT-EVT-001..025, PRJ-024, NFR-005 (`EventContractTest`, `ListenerStyleArchTest`)
  - Done when: per owner, `./mvnw -pl firebreak-reporting verify` passes with that owner's dep added; owners without events are listed in PR as pending (owner checklist in plan.md).

- [ ] **RPT-T07 Settings, baseline source and audit** [v1]
  - Requirements: §10 baseline (H1), H5, G6
  - Depends on: RPT-T01; `OrgDirectory` (admin)
  - Deliverables: `api/ReportingSettings`, `BaselineSource`, `ReportingSettingsService`; impl on `rpt_org_settings`; Admin-only; manual baseline > 0; no-op update emits no audit; `AuditEvent` on change
  - Tests: TC-RPT-SET-001..009, BASE-001..003, EVT-026, 029 (AC20)
  - Done when: `-Dit.test=ReportingSettingsServiceIT` passes.

- [ ] **RPT-T08 Calculation core: inclusion, buckets, statistics** [v1]
  - Requirements: FR-RPT-01/02
  - Depends on: RPT-T01 (types only)
  - Deliverables: `api` records/enums (`ReportFilter`, `Granularity`, `CountGroupBy`, `DurationMetric`, `CountSeries`, `DurationSeries`, `RateSeries`, `FollowUpAgeing`, `IncidentRef`, `MttrBaseline`); `Buckets` (ISO week Monday, org tz), `Stats` (mean/median/n, null percent on 0 denominator), `Inclusion`, `IncidentFilterSql`
  - Tests: TC-RPT-BKT-001..014, INC-001..013, DUR-003, 022, 023
  - Done when: `./mvnw -pl firebreak-reporting test` (BucketsTest, StatsTest, InclusionTest) passes.

- [ ] **RPT-T09 Incident counts, false alarms, drill-down** [v1]
  - Requirements: FR-RPT-01, FR-DEC-07, C3, H3, H5
  - Depends on: RPT-T02, T03, T07, T08; `SeverityDirectory`, `IncidentVisibility`, `IncidentTitles`
  - Deliverables: `IncidentCountQuery` (counts by severity/service/team, false alarms), `DrillDownQuery` (masked rows carry no id/title); `NONE` bucket for no service/team
  - Tests: TC-RPT-CNT-001..016, INC-001..013, DRL-001..013, ISO-001..007 (AC1, 2, 7, 8, 9, 17, 22)
  - Done when: `-Dit.test='IncidentCountQueryIT,DrillDownQueryIT'` passes.

- [ ] **RPT-T10 Response times (TTA, TTM, TTR, derived)** [v1]
  - Requirements: FR-RPT-02, C7, E10
  - Depends on: RPT-T08, T09
  - Deliverables: `ResponseTimeQuery` (`DurationPoint` with `excludedOpen`, `excludedInvalid`); TTA/TTM (fallback resolved)/TTR, alert-to-declared, declared-to-IC, declared-to-first-public-update; seconds computed in Java
  - Tests: TC-RPT-DUR-001..030, SUC (alert/IC/public durations) (AC3-6, 18, 19)
  - Done when: `-Dit.test=ResponseTimeQueryIT` passes.

- [ ] **RPT-T11 Success metrics and MTTR baseline** [v1]
  - Requirements: §10 success metrics, H1, E10, G6
  - Depends on: RPT-T07..T10, RPT-T12 (follow-up series)
  - Deliverables: `SuccessMetricsQuery` (`FIRST_UPDATE_15MIN`, `CADENCE_ADHERENCE`, `PIR_WITHIN_SLA`, `FOLLOWUP_ON_TIME`), `MttrBaselineService` (auto baseline after day 30 via daily job + lazy; manual wins; empty -> 204)
  - Tests: TC-RPT-SUC-001..028, BASE-001..017 (AC11, 19, 20)
  - Done when: `-Dit.test='SuccessMetricsQueryIT,MttrBaselineServiceIT'` passes.

- [ ] **RPT-T12 Follow-up completion, on-time, abandoned, ageing** [v1]
  - Requirements: FR-RPT-03, FR-ACT-06, H2, H6
  - Depends on: RPT-T04, T07, T08
  - Deliverables: `FollowUpQuery` (`followUpCompletion`, `abandonedFollowUps`, `followUpAgeing` bands 0-7/8-30/31-90/>90, per-team, `UNASSIGNED`); DAY coerced to WEEK
  - Tests: TC-RPT-FUP-001..022, AGE-001..012 (AC12, 13, 21, 25)
  - Done when: `-Dit.test=FollowUpQueryIT` passes.

- [ ] **RPT-T13 `ReportingQueries` facade, plan gating, roles** [v1]
  - Requirements: §11.1 (Paid only), G6
  - Depends on: RPT-T09..T12; `OrgDirectory`
  - Deliverables: `api/ReportingQueries` (9 methods), `ReportingQueriesImpl`, `AccessGuard.requirePaidViewer` (plan check before role; Free -> 403 `PLAN_REQUIRED`); org from `RequestContext`
  - Tests: TC-RPT-AUTH-001..014, ISO-006 (AC10, 16)
  - Done when: `-Dtest=ReportingQueriesImplTest` passes (all nine methods gated).

- [ ] **RPT-T14 REST API and request validation** [v1]
  - Requirements: FR-RPT-01/02/03, §10, §11.1
  - Depends on: RPT-T07, T13, T15
  - Deliverables: `/api/v1/reports/*` controllers (counts, response-times, success-metrics, follow-ups completion/ageing/abandoned, incidents drill-down, false-alarms, mttr-baseline, settings, rebuild); `ReportFilterBinder` (400 `VALIDATION_FAILED`); `/contributing-factors`, `/responder-load` unmapped; add `spring-boot-starter-web`
  - Tests: TC-RPT-FLT-001..014, AUTH-005..012, DUR-002, PHS-002, DRL-* (AC9, 10, 16)
  - Done when: `-Dtest='ReportsControllerTest,ValidationTest'` passes.

- [ ] **RPT-T15 Rebuild job** [v1]
  - Requirements: H3, H4, AC23
  - Depends on: RPT-T02..T05, T07; owners' bulk-read APIs (specs §3.5)
  - Deliverables: `ReportingRebuild`, `RebuildRunId`, `RebuildStatus`, `RebuildService`, `BulkSource<T>`; shadow tables + one-transaction swap; one run per org (advisory lock, 409); failed run leaves live tables; one `AuditEvent` on start
  - Tests: TC-RPT-RBD-001..018, EVT-027, NFR-010 (AC23)
  - Done when: `-Dit.test=RebuildServiceIT` passes.

- [ ] **RPT-T16 Retention purge and architecture/NFR checks** [v1]
  - Requirements: NFR-02, 05, 08, 11 (retention); FR-DEC-07 (no text in `rpt_*`)
  - Depends on: RPT-T06 (admin listener), T01..T05
  - Deliverables: `RetentionPurge` (daily + on `RetentionPolicyChanged`, by incident `declared_at`, batch deletes); `ArchitectureTest`; `LargeOrgPerfIT` (`-Pperf`, p95 < 2 s)
  - Tests: TC-RPT-RET-001..008, NFR-001, 002, 005..009, 013, EVT-024, 028 (AC15)
  - Done when: `./mvnw verify` from `backend/` is BUILD SUCCESS including `ModuleStructureTest`.

- [ ] **RPT-T17 Frontend `features/reporting`** [v1]
  - Requirements: FR-RPT-01/02/03, §10, NFR-09, NFR-10, E10, H1, H5, H6
  - Depends on: RPT-T14
  - Deliverables: replace `ReportingPage` placeholder; `FilterBar`, Overview/Incidents/ResponseTimes/FollowUps/Settings tabs, `ChartWithTable`, `UpgradePrompt`, `api.ts`, `types.ts`; Vitest + Playwright (`e2e/reporting.spec.ts`); factors/responder-load tabs not built
  - Tests: TC-RPT-UI-001..013, NFR-011, 012
  - Done when: `npm run test`, `npm run build`, `npm run lint` pass in `frontend/`; axe-core has no serious violations.

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-RPT-01 | RPT-T02, T03, T08, T09, T14, T17 |
| FR-RPT-02 | RPT-T02, T08, T10, T14, T17 |
| FR-RPT-03 | RPT-T04, T12, T14, T17 |
| FR-ACT-06 (reporting half) | RPT-T04, T12 |
| FR-DOC-04 (capture) | RPT-T01, T02, T05, T06 |
| FR-DEC-07 / NFR-08 | RPT-T04, T09, T12, T16 |
| §10 success metrics | RPT-T07, T10, T11, T14, T17 |
| §11.1 (Paid only) | RPT-T13, T14, T17 |
| G6 | RPT-T11, T13, T17 |
| FR-RPT-04 / FR-RPT-05 | RPT-T05 (capture only); display deferred |
| NFR-01/02/05/09/10/11 | RPT-T01, T06, T16, T17 |

Gaps:
- FR-RPT-04 (contributing factors) and FR-RPT-05 (responder load): no query/REST/UI task (priority C, Later); only data capture (RPT-T05). Test families TC-RPT-FAC-*, LOAD-*, AUTH-008 intentionally unplanned.
- specs §2 marks FR-DEC-07/NFR-08 as v1 for this module, but plan has `exclude_restricted` and masking in v1 tasks only, while capture of `restricted` is in MVP tasks: consistent but note phasing split.
- No task for NFR-03/04 style availability or load tests beyond `LargeOrgPerfIT`.

## Out of scope / deferred

- Later: contributing-factors and responder-load endpoints/tabs (FR-RPT-04/05).
- Out of scope per specs §1: per-incident TTx computation, overdue reminders, fatigue prompts, satisfaction survey.
- Owner-module adapters (events, `BulkSource`, directory ports) are completed per owner as those modules publish their `api`.

## Open items

- Owner-spec changes: G-04, G-11, G-15, G-28, G-30 (see Prerequisites).
- Reporting-side decisions taken from test.md §7 to confirm with spec owner: G-01/G-02 (per-field guards + processed-event ids), G-03, G-05, G-06, G-08, G-09, G-10, G-12..G-14, G-17, G-19, G-21..G-25, G-29, G-31, G-32.
- Datasource must stay optional in `firebreak-app` so `HealthEndpointTest` runs without a database (RPT-T01).
