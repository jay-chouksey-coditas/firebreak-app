# firebreak-reporting — Test Plan

**Module:** `firebreak-reporting` (`com.firebreak.reporting`) **Source:** `backend/firebreak-reporting/specs.md` (module), `requirement.md` v0.3 **Status:** Draft **Date:** 2026-12-03

Supporting sources: `backend/firebreak-common/specs.md` (DomainEvent, AuditEvent, `FirebreakException` hierarchy, `ApiError`, `RequestContext`, event catalog §3.8), `docs/open-questions.md` (decisions C3, C7, E10, H1–H6).

---

## 1. Scope and approach

### 1.1 Under test

- Event listeners and the `rpt_` read models: `rpt_incident_fact`, `rpt_incident_service`, `rpt_followup_fact`, `rpt_page_fact`, `rpt_participation`, `rpt_contributing_factor` (Later), `rpt_org_settings` (spec §3.1, §6).
- Projection invariants: upsert on natural key, `last_event_at` guard, query-time wall-clock durations, `excludedInvalid`, retention (spec §3.2).
- Inclusion rules (spec §3.3) and every metric in spec §3.4, including mean, median, `n`, `excludedOpen`, `excludedInvalid`.
- Module API `ReportingQueries`, `ReportingSettingsService`, `ReportingRebuild` (spec §4).
- REST API under `/api/v1/reports` (spec §7), plan gating (§11.1) and role checks.
- Rebuild job with shadow tables and swap (spec §3.5, H4).
- `AuditEvent` publication for settings changes and rebuild start (spec §5).
- Frontend `features/reporting/` (spec §8).
- Later: contributing factors (FR-RPT-04), responder load (FR-RPT-05).

### 1.2 Out of scope

- Computation of per-incident TTA/TTM/TTR and key timestamps (owned by `timeline`; reporting only consumes `KeyTimestampsUpdated`).
- Overdue follow-up reminders/escalations (`actions`), responder fatigue prompts (`people`, FR-PPL-08).
- Responder satisfaction survey (§10) — not measured by design (spec §1).
- Correctness of upstream publishers (only the consumed contract is tested here, §3).
- Plan/entitlement storage (`admin`), severity configuration (`incident`), service ownership (`catalog`) — stubbed.

### 1.3 Test levels

| Level | What | Tooling (indicative) |
|-------|------|----------------------|
| Unit | Metric calculators (mean/median/percent, bucketing, age bands), inclusion predicates, idempotency guard | JUnit 5, AssertJ, fixed `Clock` |
| Integration | Listeners → `rpt_` tables → `ReportingQueries`, with a real DB (Testcontainers) and Spring Modulith `Scenario` for async events | Spring Boot test, Spring Modulith test, Testcontainers |
| API | REST endpoints, status codes, `ApiError` bodies, role/plan checks, query-param validation | MockMvc / RestAssured |
| Contract | Shape of every consumed event (fields reporting reads) and published `AuditEvent` | Contract tests against owner `api.events` records; ArchUnit |
| E2E/UI | `features/reporting/` pages, filter bar in URL, masking, upgrade prompt, accessibility, phone width | Playwright, axe-core |
| NFR | Performance (NFR-05), freshness, isolation from incident handling (NFR-02), retention (NFR-11), security (NFR-08) | k6/Gatling, chaos (listener failure) |

### 1.4 Test ID scheme

`TC-RPT-<AREA>-NNN`. Areas:

| Area | Meaning | Area | Meaning |
|------|---------|------|---------|
| PRJ | `rpt_incident_fact` projection | DRL | Drill-down and restricted masking |
| SVC | `rpt_incident_service` and team snapshot | SET | Reporting settings (H1, H5) |
| FUF | `rpt_followup_fact` projection | RBD | Rebuild job (H4) |
| CAP | Page / participation / factor capture | RET | Retention (NFR-11) |
| IDM | Idempotency, ordering, replay | AUTH | Plan gating and roles |
| INC | Which incidents count (§3.3) | ISO | Cross-org isolation |
| CNT | Incident counts and false alarms | FAC | Contributing factors [Later] |
| BKT | Time buckets and timezones | LOAD | Responder load [Later] |
| DUR | TTA / TTM / TTR (MTTx) | UI | Frontend |
| SUC | §10 success metrics | EVT | Event contracts (§3) |
| BASE | MTTR vs baseline (H1) | NFR | Non-functional (§4) |
| FUP | Follow-up completion / on-time / abandoned | AGE | Follow-up ageing |
| FLT | Filters and request validation | PHS | Phasing (MVP capture-only) |

Markers in Ref: `[MVP]` capture-only, `[v1]` dashboards/REST, `[Later]` FR-RPT-04/05. Unmarked = v1.

### 1.5 Test data and fixtures

**Clock control.** All tests inject a fixed `Clock` (common). Default "now" = `2026-04-15T12:00:00Z` unless the row says otherwise. Durations in expected results are minutes unless stated; mean is shown to 2 decimals.

**Orgs.**

| Fixture | Plan | Org timezone | `createdAt` | Notes |
|---------|------|--------------|-------------|-------|
| ORG-P | Paid | UTC | 2026-03-01T00:00Z | main org; severities SEV1 (rank 1), SEV2 (2), SEV3 (3), SEV4 (4) |
| ORG-F | Free | UTC | 2026-03-01T00:00Z | same events as ORG-P subset; plan gating |
| ORG-X | Paid | UTC | 2026-01-01T00:00Z | other tenant for isolation |
| ORG-K | Paid | Asia/Kolkata (+05:30) | 2026-01-01T00:00Z | timezone bucketing |
| ORG-NY | Paid | America/New_York | 2026-01-01T00:00Z | DST bucketing |

**Catalog (ORG-P).** Teams A, B, C. Services S1 (owner A), S2 (B), S3 (A), S4 (C).

**Users (ORG-P).** U-ADM (Admin), U-RSP (Responder), U-VWR (Viewer, not member of restricted incidents), U-MEM (Viewer, member of restricted incident R1 → `IncidentAccess.canView = true`).

**DS-MTTX** (ORG-P, all declared 2026-04-02, UTC; values are what `KeyTimestampsUpdated` carries):

| Inc | Sev | Svc | Source | detected | declared | ack | mitigated | resolved | State | Per-incident TTA / TTM / TTR |
|-----|-----|-----|--------|----------|----------|-----|-----------|----------|-------|------------------------------|
| I1 | SEV1 | S1 | ALERT | 10:00 | 10:04 | 10:06 | 10:30 | 11:00 | Resolved | 6 / 30 / 60 |
| I2 | SEV2 | S2 | MANUAL | — | 09:00 | 09:10 | — | 10:30 | Resolved | 10 / 90 / 90 |
| I3 | SEV1 | S3 | ALERT | 08:00 | 08:02 | 08:05 | 08:20 | — | Mitigated (open) | 5 / 20 / open |
| I4 | SEV3 | S1 | ALERT | 07:00 | 07:01 | 07:02 | — | 07:10 | Resolved, `falseAlarm=true` | excluded |
| I5 | SEV2 | S2 | MANUAL | — | 06:00 | — | — | — | Declined | excluded |

Expected aggregates for DS-MTTX (day bucket 2026-04-02): count = 3 (SEV1 2, SEV2 1); false alarms = 1; MTTA mean 7.00 / median 6 / n 3; MTTM mean 46.67 / median 30 / n 3; MTTR mean 75.00 / median 75 / n 2 / excludedOpen 1.

**DS-RST** = DS-MTTX + R1 (SEV2, S2, restricted, MANUAL, declared 13:00, ack 13:03, mitigated 13:15, resolved 13:45 → 3 / 15 / 45) with follow-up FR1 on R1. With R1 included: count 4; MTTR mean 65.00 / median 60 / n 3. With `exclude_restricted = true`: back to DS-MTTX values.

**DS-SVC** (ORG-P): J1 affects S1 (A) + S2 (B); J2 affects S1 (A) + S3 (A); J3 affects S4 (C); J4 affects no service.

**DS-SUC** (ORG-P, top-2 = SEV1, SEV2; now 2026-04-15T12:00Z):

| Inc | Sev | declared | first internal update | first public update | Expected "first update ≤ 15 min" |
|-----|-----|----------|-----------------------|---------------------|----------------------------------|
| F1 | SEV1 | 04-14 10:00 | +14:00 | — | met |
| F2 | SEV2 | 04-14 10:00 | +16:00 | — | miss |
| F3 | SEV1 | 04-14 10:00 | none | — | miss |
| F4 | SEV1 | now − 5 min | none | — | excluded |
| F5 | SEV3 | 04-14 10:00 | +30:00 | — | excluded (not top-2) |
| F6 | SEV1 | 04-14 10:00 | +15:00 exactly | — | met |
| F7 | SEV2 | 04-14 10:00 | +20:00 | +5:00 | miss (E10) |

Expected: 2 / 5 = 40.0 %. Declared → first public update median = 5 min (n 1).

**DS-CAD:** C1 resolved overdue 0, C2 resolved 0, C3 closed 0, C4 resolved 2, C5 open 0, C6 resolved `cadence_applies=false` → 3 / 4 = 75.0 %.

**DS-PIR** (now 2026-04-15): P1 due 04-10, published 04-09 (met); P2 due 04-10, published 04-12 (miss); P3 due 04-10, unpublished (miss); P4 due 04-20, unpublished (excluded); P5 due 04-10T00:00Z, published 04-10T00:00Z (met) → 2 / 4 = 50.0 %.

**DS-FUP-M** (AC12): 10 follow-ups created in April 2026 (6 done, 1 abandoned, 3 open) + 2 LIVE actions → completion 6 / 9 = 66.7 %, abandoned 1.

**DS-FUP-D** (AC25; now 2026-05-02): 10 follow-ups due in April: 6 done on/before due, 1 done after due, 1 open past due, 2 abandoned → on-time 6 / 8 = 75.0 %, abandoned 2.

**DS-AGE** (now 2026-04-15T12:00Z): open follow-ups aged 0, 7, 8, 30, 31, 40, 90, 91, 200 days; 2 done and 1 abandoned of age 50 → bands 0–7: 2, 8–30: 2, 31–90: 3, > 90: 2; oldest 200 days.

**DS-BASE** (AC20): ORG-P created 2026-03-01; top-2 incidents declared in March with TTR 60, 90, 120 → auto baseline 90 min. April top-2 TTRs 60, 72, 80 → April median 72 → −20.0 %.

**DS-LARGE:** generated org with 1,000 services, 50 teams, ~40,000 incidents over 2 years, ~120,000 follow-ups (NFR-05).

**Fixture mechanics.** Projection tests publish real event records (owner `api.events`) through `ApplicationEventPublisher` and wait with Spring Modulith `Scenario`. Query tests may seed `rpt_` tables directly. `admin.api` (plan, roles, org timezone, `createdAt`, retention), `catalog.api` (owner team), `incident.api` (severity names/ranks, `IncidentAccess.canView`, titles) are stubbed per test.

---

## 2. Test cases

### 2.1 Incident fact projection (`rpt_incident_fact`)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-PRJ-001 | `IncidentDeclared` creates the fact row | ORG-P, no row for I1 | Publish `IncidentDeclared{incidentId=I1, severityId=SEV1, visibility=PUBLIC, affectedServiceIds=[S1], source=ALERT_TRIAGE, declaredAt=10:04}` | One row (ORG-P, I1): `severity_id=SEV1`, `restricted=false`, `detection_source=ALERT`, `declined=false`, `false_alarm=false`, `reopen_count=0`, `declared_at=10:04` | Integration | §3.1, §6 |
| TC-RPT-PRJ-002 | Manual source maps to MANUAL | ORG-P | `IncidentDeclared` with `source=MANUAL` (any value other than `ALERT_TRIAGE`) | `detection_source=MANUAL` | Integration | §6 |
| TC-RPT-PRJ-003 | Restricted visibility at declaration | ORG-P | `IncidentDeclared{visibility=RESTRICTED}` | `restricted=true` | Integration | §3.1, FR-DEC-07 |
| TC-RPT-PRJ-004 | Severity change updates current severity | I1 at SEV3 | `IncidentSeverityChanged{toSeverityId=SEV1}` | `severity_id=SEV1`; no history kept | Integration | §3.1, §3.3 Severity |
| TC-RPT-PRJ-005 | State change recorded | I1 declared | `IncidentStateChanged{from=Declared, to=Mitigated}` | `state=Mitigated` | Integration | §3.1 |
| TC-RPT-PRJ-006 | Declined flag | I5 declared | `IncidentStateChanged{to=Declined}` | `declined=true`, `state=Declined` | Integration | §3.1, §3.3 |
| TC-RPT-PRJ-007 | False alarm flag on resolve | I4 open | `IncidentStateChanged{to=Resolved, falseAlarm=true}` | `false_alarm=true` | Integration | §3.1, C3 |
| TC-RPT-PRJ-008 | Re-open clears false alarm and counts re-open | I4 resolved `false_alarm=true` | `IncidentStateChanged{from=Resolved, reopened=true}` | `false_alarm=false`, `reopen_count=1` | Integration | §3.1, C3 |
| TC-RPT-PRJ-009 | Close sets `closed_at` | I1 resolved | `IncidentStateChanged{to=Closed, occurredAt=2026-04-03T09:00Z}` | `closed_at=2026-04-03T09:00Z`, `state=Closed` | Integration | §3.1 |
| TC-RPT-PRJ-010 | Key timestamps stored from timeline | I1 row exists | `KeyTimestampsUpdated{detectedAt=10:00, declaredAt=10:04, acknowledgedAt=10:06, mitigatedAt=10:30, resolvedAt=11:00}` | All five columns equal the event values | Integration | §3.1, FR-DOC-04 |
| TC-RPT-PRJ-011 | Visibility change toggles restricted | I1 public | `IncidentVisibilityChanged{from=PUBLIC, to=RESTRICTED}` then `{from=RESTRICTED, to=PUBLIC}` | `restricted=true` then `false` | Integration | §3.1, §6 |
| TC-RPT-PRJ-012 | First IC assignment captured (default declarer) | I1 | `RoleAssigned{roleKey=IC, kind=DEFAULT_DECLARER, occurredAt=10:04}` | `first_ic_assigned_at=10:04` | Integration | §3.1, §6, FR-PPL-02 |
| TC-RPT-PRJ-013 | Only first IC assignment kept | `first_ic_assigned_at=10:04` | `RoleAssigned{roleKey=IC, occurredAt=10:20}` (handover) | Value stays 10:04 | Integration | §3.1 |
| TC-RPT-PRJ-014 | First internal update captured | I1 | `StatusUpdatePublished{audience=INTERNAL, publishedAt=10:14, firstStakeholderUpdate=true}` | `first_internal_update_at=10:14` | Integration | §3.1, E10 |
| TC-RPT-PRJ-015 | First public update captured separately | I1 | `PublicUpdatePublished{incidentId=I1, publishedAt=10:09}` | `first_public_update_at=10:09`; `first_internal_update_at` unchanged | Integration | §3.1, E10 |
| TC-RPT-PRJ-016 | Cadence applies | I1 | `UpdateCadenceChanged{intervalMinutes=30}` | `cadence_applies=true` | Integration | §3.1 |
| TC-RPT-PRJ-017 | Overdue count increments | I1 `overdue_update_count=0` | Two distinct `UpdateOverdue{incidentId=I1, dueAt=…}` events | `overdue_update_count=2` | Integration | §3.1, FR-COM-02 |
| TC-RPT-PRJ-018 | PIR due and published | I1 | `PirCreated{dueAt=04-10}` then `PirPublished{publishedAt=04-09}` | `pir_due_at=04-10`, `pir_published_at=04-09` | Integration | §3.1 |
| TC-RPT-PRJ-019 | No free text stored | Any projected row | Inspect `rpt_` schema and row values after all events | No title, summary, message body or other free-text column exists in any `rpt_` table | Integration | §3, NFR-08 |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-PRJ-020 | Non-IC role ignored for IC timestamp | I1, no IC yet | `RoleAssigned{roleKey=COMMS_LEAD}` | `first_ic_assigned_at` stays null | Integration | §3.1 |
| TC-RPT-PRJ-021 | Non-internal status update ignored | I1 | `StatusUpdatePublished` with an audience other than internal | `first_internal_update_at` stays null | Integration | §3.1, E10 |
| TC-RPT-PRJ-022 | `falseAlarm` on a non-Resolved transition ignored | I1 | `IncidentStateChanged{to=Mitigated, falseAlarm=true}` (malformed) | `false_alarm` stays false (flag only read on Resolved) | Integration | §3.1, C3 |
| TC-RPT-PRJ-023 | Event for unknown incident before declaration | No row for I9 | `IncidentSeverityChanged{incidentId=I9}` arrives before `IncidentDeclared` | No exception escapes the listener; after `IncidentDeclared` the final severity is the newer one (Gap G-05) | Integration | §3.2, NFR-02 |
| TC-RPT-PRJ-024 | Listener failure does not affect publisher | Reporting listener stubbed to throw | Declare incident via `incident` module | Incident is declared and its transaction commits; failure logged; event stays in publication registry for retry | Integration | NFR-02, common §3.3 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-PRJ-025 | Timestamp correction overwrites | I1 `mitigated_at=10:30` | `KeyTimestampsUpdated{mitigatedAt=10:20}` (later occurredAt) | `mitigated_at=10:20` | Integration | §6, FR-DOC-02, AC6 |
| TC-RPT-PRJ-026 | Correction to null clears timestamp | I1 `mitigated_at=10:30` | `KeyTimestampsUpdated{mitigatedAt=null, …}` | `mitigated_at=null` (event carries all current values) | Integration | §6 |
| TC-RPT-PRJ-027 | Multiple re-opens | I1 resolved | reopen, resolve, reopen, resolve | `reopen_count=2`, `state=Resolved` | Integration | §3.1 |
| TC-RPT-PRJ-028 | Cadence turned off | `cadence_applies=true` | `UpdateCadenceChanged{intervalMinutes=null}` | Assumption: `cadence_applies=false` (latest value wins); Gap G-12 | Integration | §3.1 |
| TC-RPT-PRJ-029 | Earlier first internal update arriving late | `first_internal_update_at=10:20` | Late `StatusUpdatePublished{audience=INTERNAL, publishedAt=10:14}` | `first_internal_update_at=10:14` (minimum kept) | Integration | §3.1, §3.2 |
| TC-RPT-PRJ-030 | Closed after false-alarm resolve | I4 `false_alarm=true` | `IncidentStateChanged{to=Closed}` | `false_alarm` stays true; `closed_at` set | Integration | §3.1, C3 |

### 2.2 Affected services and team snapshot (`rpt_incident_service`)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-SVC-001 | Services from declaration | catalog: S1→A, S2→B | `IncidentDeclared{affectedServiceIds=[S1,S2]}` | Rows (J1,S1,team A), (J1,S2,team B); `team_from_current=false` | Integration | §3.1, H3 |
| TC-RPT-SVC-002 | Service added later snapshots owner at add time | J1 has S1 | `AffectedServicesChanged{added=[S3]}`, catalog S3→A | Row (J1,S3,A) | Integration | §3.1, H3 |
| TC-RPT-SVC-003 | Service removed deletes row | J1 has S1,S2 | `AffectedServicesChanged{removed=[S2]}` | Only (J1,S1) remains | Integration | §3.1 "current affected services" |
| TC-RPT-SVC-004 | Reorg does not rewrite history | J1 with (S1, A) | catalog moves S1 to team B; further events on J1 | `team_id` stays A; team report shows J1 under A | Integration | H3, AC22 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-SVC-005 | Catalog lookup failure | `catalog.api` throws for S1 | `IncidentDeclared{affectedServiceIds=[S1]}` | No row committed with a wrong team; event retried; incident handling unaffected (Gap G-08) | Integration | §3.1, NFR-02 |
| TC-RPT-SVC-006 | Service with no owner | catalog S5 has no owning team | Add S5 | Assumption: row with `team_id=null`; excluded from team breakdown, included in service breakdown (Gap G-09) | Integration | §3.3 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-SVC-007 | Removed then re-added after reorg | J1 (S1, A); S1 moved to B | `removed=[S1]` then `added=[S1]` | Assumption: new row snapshots current owner B (spec: read "when the service is added"); Gap G-10 | Integration | §3.1, H3 |
| TC-RPT-SVC-008 | Same service added twice | J1 has S1 | `AffectedServicesChanged{added=[S1]}` | Still one (J1,S1) row; team unchanged (upsert) | Integration | §3.2 |
| TC-RPT-SVC-009 | Listener lag across reorg | `IncidentDeclared{S1}` queued; S1 moved A→B before the listener runs | Process event | Records owner at processing time (B); Gap G-11 (event carries no owner) | Integration | H3 |
| TC-RPT-SVC-010 | Service renamed | J1 (S1) | catalog renames S1 | Row unchanged (ids only); reports show new name, fetched at query time | Integration | §3 |

### 2.3 Follow-up fact projection (`rpt_followup_fact`)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FUF-001 | Follow-up created | I1 projected | `ActionCreated{actionId=FA1, kind=FOLLOW_UP, ownerId=U-RSP, teamId=B, priority=HIGH, dueDate=04-20, occurredAt=04-03}` | Row: `team_id=B`, `owner_user_id=U-RSP`, `priority=HIGH`, `due_at=04-20`, `status=todo`, `created_at=04-03`, `restricted` copied from I1 | Integration | §3.1, H2 |
| TC-RPT-FUF-002 | Live action converted | Live action LA1 (no row) | `ActionConvertedToFollowUp{actionId=LA1, teamId=A, dueDate=04-25}` | Row created for LA1 with `team_id=A` | Integration | §3.1, §6 |
| TC-RPT-FUF-003 | Update changes team, owner, due, priority | FA1 team B | `ActionUpdated{teamId=C, ownerId=U-ADM, dueDate=04-30, priority=LOW}` | Row updated to C / U-ADM / 04-30 / LOW | Integration | §3.1, H2 |
| TC-RPT-FUF-004 | Status done | FA1 todo | `ActionStatusChanged{to=DONE, completedAt=04-10T08:00Z}` | `status=done`, `done_at=04-10T08:00Z` | Integration | §3.1 |
| TC-RPT-FUF-005 | Status abandoned | FA1 todo | `ActionStatusChanged{to=ABANDONED, occurredAt=04-11}` | `status=abandoned`, `abandoned_at=04-11` | Integration | §3.1, H6 |
| TC-RPT-FUF-006 | In progress | FA1 todo | `ActionStatusChanged{to=IN_PROGRESS}` | `status=in progress`; still open for ageing | Integration | §3.1 |
| TC-RPT-FUF-007 | Restricted follows incident visibility | FA1 on I1 (public) | `IncidentVisibilityChanged{I1, to=RESTRICTED}` | FA1 `restricted=true` | Integration | §3.1 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FUF-008 | Live action ignored | — | `ActionCreated{kind=LIVE}` | No `rpt_followup_fact` row | Integration | §3.1, AC12 |
| TC-RPT-FUF-009 | Status change of live action ignored | LA2 live, no row | `ActionStatusChanged{actionId=LA2, to=DONE}` | No row created | Integration | §3.1 |
| TC-RPT-FUF-010 | Null team | — | `ActionCreated{kind=FOLLOW_UP, teamId=null}` | `team_id=null` → reported as "Unassigned" | Integration | §3.1, H2, AC21 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FUF-011 | Follow-up event before incident fact | No I7 row yet | `ActionCreated{incidentId=I7, kind=FOLLOW_UP}` then `IncidentDeclared{I7, RESTRICTED}` | FA row ends with `restricted=true` (Gap G-06: back-fill not specified) | Integration | §3.1 |
| TC-RPT-FUF-012 | Done re-opened | FA1 done | `ActionStatusChanged{to=IN_PROGRESS}` | Assumption: `status=in progress`, `done_at` cleared; counts as open (Gap G-14) | Integration | FR-ACT-01 |
| TC-RPT-FUF-013 | Converted action creation time | LA1 created 03-28, converted 04-02 | Process conversion | Assumption: `created_at` = conversion time 04-02 (event has no createdAt); Gap G-15 | Integration | §3.1 |
| TC-RPT-FUF-014 | Owner without team and no teamId | Owner has no main team | `ActionCreated{teamId=null}` | Counted under "Unassigned" | Integration | H2 |

### 2.4 Page, participation and factor capture

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-CAP-001 | Page user target captured | I1 | `PageTriggered{pageId=PG1, targetType=USER, targetId=U-RSP}` | `rpt_page_fact` PG1: `target_kind=USER`, `target_user_id=U-RSP` | Integration | §3.1 [MVP] |
| TC-RPT-CAP-002 | Page team target captured | I1 | `PageTriggered{targetType=TEAM, targetId=A}` | `target_kind=TEAM`, `target_team_id=A` | Integration | §3.1 [MVP] |
| TC-RPT-CAP-003 | Page sent and acked | PG1 row | `PageDispatched{PG1, occurredAt=10:01}`, `PageAcknowledged{PG1, acknowledgedBy=U-RSP, ackAt=10:03}` | `sent_at=10:01`, `acknowledged_at=10:03`, `acknowledged_by=U-RSP` | Integration | §3.1 [MVP] |
| TC-RPT-CAP-004 | Participation captured | I1 | `ParticipantJoined{U-RSP, 10:05}`, `ParticipantLeft{U-RSP, 10:50}` | `rpt_participation` row joined 10:05, left 10:50 | Integration | §3.1, FR-PPL-06 [MVP] |
| TC-RPT-CAP-005 | Contributing factors captured | I1 | `PirPublished{factorTags=[config-change, capacity]}` | Two `rpt_contributing_factor` rows with `published_at` | Integration | §3.1 [Later] |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-CAP-006 | Ack for unknown page | No PG9 row | `PageAcknowledged{PG9}` before `PageTriggered{PG9}` | No exception; final row has target and ack (Gap G-05) | Integration | §3.2 |
| TC-RPT-CAP-007 | Page dispatched, never acked | PG2 dispatched only | Read row | `acknowledged_at=null`, `acknowledged_by=null` | Integration | §3.1 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-CAP-008 | Rejoin creates a second session | U-RSP left 10:50 | `ParticipantJoined{U-RSP, 11:00}` | Two sessions kept (first not overwritten); Later hours sum both (Gap G-27) | Integration | §3.1 [Later] |
| TC-RPT-CAP-009 | Service-targeted page | I1 | `PageTriggered{targetType=SERVICE, targetId=S1}` | `target_kind=SERVICE`; user/team ids null | Integration | §3.1 |
| TC-RPT-CAP-010 | PIR republished with changed tags | I1 factors [a,b] | `PirPublished{factorTags=[b,c]}` | Assumption: factors replaced by [b,c] (Gap G-26) | Integration | §3.1 [Later] |

### 2.5 Idempotency, ordering and replay

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-IDM-001 | Same event twice — fact unchanged | I1 fully projected | Re-deliver the same `IncidentSeverityChanged` (same `eventId`) | Row identical to before; report numbers unchanged | Integration | §3.2, AC14 |
| TC-RPT-IDM-002 | Same `UpdateOverdue` twice does not double count | `overdue_update_count=1` | Re-deliver same `UpdateOverdue` (same `eventId`) | `overdue_update_count=1`; cadence adherence unchanged | Integration | §3.2, AC14, Gap G-02 |
| TC-RPT-IDM-003 | Same re-open event twice | `reopen_count=1` | Re-deliver the reopen `IncidentStateChanged` | `reopen_count=1` | Integration | §3.2, AC14, Gap G-02 |
| TC-RPT-IDM-004 | Full replay of DS-MTTX stream | DS-MTTX projected | Replay every event once more | All `rpt_` tables and all query results identical | Integration | §3.2, AC14 |
| TC-RPT-IDM-005 | Insert is upsert | I1 row exists | Re-deliver `IncidentDeclared{I1}` | Still one row; no duplicate-key error | Integration | §3.2 |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-IDM-006 | Older event does not overwrite newer | `KeyTimestampsUpdated` t2 (mitigatedAt 10:20) applied | Deliver older `KeyTimestampsUpdated` t1 (mitigatedAt 10:30) | `mitigated_at` stays 10:20 | Integration | §3.2 |
| TC-RPT-IDM-007 | Older severity change after newer | SEV1 applied from event at t3 | Late `IncidentSeverityChanged{toSeverityId=SEV3}` at t2 | Severity stays SEV1 | Integration | §3.2, AC8 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-IDM-008 | Older event of a different kind is not lost | `KeyTimestampsUpdated` at t5 applied (`last_event_at=t5`) | Late first `IncidentSeverityChanged` with occurredAt t4 | Expected: severity updated; a single row-level `last_event_at` would drop it — Gap G-01 | Integration | §3.2 |
| TC-RPT-IDM-009 | Two events with equal `occurredAt` | Same-ms `IncidentStateChanged` and `IncidentSeverityChanged` | Deliver in both orders | Both changes applied in either order | Integration | §3.2, Gap G-01 |
| TC-RPT-IDM-010 | Out-of-order resolve then reopen | Resolved (t1), reopened (t2) delivered t2 first | Process both | Final state = reopened, `reopen_count=1`, excluded from TTR | Integration | §3.2, §3.3 |
| TC-RPT-IDM-011 | Redelivery after listener crash | Listener fails mid-way, registry re-delivers | Restart app | Final state identical to one successful delivery | Integration | §6, common §3.3 |
| TC-RPT-IDM-012 | Distinct events with same content | Two `UpdateOverdue` with different `eventId` and `dueAt` | Deliver both | `overdue_update_count=2` (not de-duplicated by content) | Integration | §3.1 |

### 2.6 Which incidents count (spec §3.3)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-INC-001 | Declined incident in no count or metric | I5 declared then Declined (DS-MTTX) | Call `incidentCounts`, `responseTimes{TTA,TTM,TTR}`, `successMetrics`, `falseAlarms`, `drillDown` for 2026-04-02 | I5 absent from every number and every drill-down list; count = 3 | Integration | §3.3, AC1 |
| TC-RPT-INC-002 | Dismissed triage item never reported | Alert creates triage item, then dismissed (no `IncidentDeclared`) | Call every v1 endpoint | No `rpt_incident_fact` row; item absent everywhere | Integration | §3.3, FR-DEC-02, AC2 |
| TC-RPT-INC-003 | Restricted incident included by default | DS-RST, `exclude_restricted=false` | `incidentCounts(groupBy=SEVERITY)` | Total 4 (SEV1 2, SEV2 2); MTTR median 60, n 3 | Integration | §3.3, H5, AC9 |
| TC-RPT-INC-004 | Exclude restricted removes incident and follow-ups everywhere | DS-RST, set `exclude_restricted=true` | Counts, response times, success metrics, follow-up completion, ageing, abandoned | R1 and FR1 absent from every value; count 3; MTTR mean 75 / median 75 / n 2 | Integration | H5, AC24 |
| TC-RPT-INC-005 | Turning exclude off restores | After INC-004 | Set `exclude_restricted=false`, re-query | Values equal INC-003 | Integration | H5, AC24 |
| TC-RPT-INC-006 | Re-opened incident counted once | I1 resolved, reopened, resolved | `incidentCounts` | I1 contributes 1 | Integration | §3.3 Re-opened |
| TC-RPT-INC-007 | Current severity used | Incident declared SEV3, changed to SEV1 | `incidentCounts(groupBy=SEVERITY)`; `responseTimes` filtered `severityId=SEV3` | Counted under SEV1 only; SEV3 bucket 0; SEV3 filter returns n=0 | Integration | §3.3, AC8 |
| TC-RPT-INC-008 | Top-2 = two highest-ranked severities | ORG-P ranks SEV1=1, SEV2=2, SEV3=3 | First update metric over DS-SUC | Only SEV1 and SEV2 incidents in denominator | Unit | §3.3 "SEV1/2" |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-INC-009 | False alarm excluded from MTTx and count | I4 in DS-MTTX | `incidentCounts`, `responseTimes` | Count 3; I4 not in any `n`; not in `excludedOpen` | Integration | §3.3, C3, AC17 |
| TC-RPT-INC-010 | Declined follow-ups? | Follow-up exists on declined incident I5 | `followUpCompletion` | Assumption: excluded ("Declined: excluded from all metrics"); Gap G-16 | Integration | §3.3 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-INC-011 | Severity ranks reordered after the fact | SEV3 promoted to rank 1 in `incident` config | Query top-2 metrics | Ranks read at query time from `incident.api`; top-2 now SEV3 and SEV1 | Integration | §3.3 |
| TC-RPT-INC-012 | Org with only one severity | ORG with single severity | First update ≤ 15 min | Top-2 = that one severity; no error (Gap G-19) | Unit | §3.3 |
| TC-RPT-INC-013 | Severity deleted/renamed in config | SEV2 renamed "Major" | `incidentCounts(groupBy=SEVERITY)` | Key = SEV2 id, label "Major"; deleted severity: Gap G-20 | Integration | §3.3 |
| TC-RPT-INC-014 | Restricted → public during period | R1 restricted, made public | `drillDown` by U-VWR | R1 shown with title (current visibility applies) | Integration | §3.1, FR-DEC-07 |

### 2.7 Incident counts and false alarms (FR-RPT-01, C3)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-CNT-001 | Counts by severity per day | DS-MTTX | `GET /api/v1/reports/incidents/counts?groupBy=severity&from=2026-04-01T00:00Z&to=2026-04-03T00:00Z&granularity=DAY` | 200 `CountSeries{groupBy=SEVERITY}`; 2026-04-02: SEV1=2, SEV2=1; no point > 0 for SEV3 | API | FR-RPT-01, §7 |
| TC-RPT-CNT-002 | Multi-service incident: once per service, once per distinct team | DS-SVC | `groupBy=service` and `groupBy=team` | Service: S1=2 (J1,J2), S2=1, S3=1, S4=1; Team: A=2 (J1,J2 each once), B=1, C=1; overall total=4 | Integration | §3.3, AC7 |
| TC-RPT-CNT-003 | Breakdown totals can exceed overall | DS-SVC | Sum team counts vs total | Team sum 4 = total 4 here; services sum 5 > total 4 — allowed | Integration | §3.3 |
| TC-RPT-CNT-004 | Team at incident time | J1 (S1, A); later S1 moved to B | `groupBy=team` | J1 under A, not B | Integration | H3, AC22 |
| TC-RPT-CNT-005 | False alarms series | DS-MTTX | `GET /incidents/false-alarms?granularity=DAY` | 2026-04-02: count 1 (I4) | API | C3, §7 |
| TC-RPT-CNT-006 | False alarm then re-open then normal resolve | I4 false alarm, reopened, resolved `falseAlarm=false` | counts, false-alarms, responseTimes | Count 4, false alarms 0, I4 included in MTTx (TTR = latest resolve − start) | Integration | C3, AC17 |
| TC-RPT-CNT-007 | Week and month granularity | Incidents on 2026-04-06 (Mon), 04-12 (Sun), 04-13 (Mon), 05-01 | `granularity=WEEK`, then `MONTH` | WEEK: week of 04-06 = 2, week of 04-13 = 1, week of 04-27 = 1 (Assumption ISO Monday weeks, Gap G-21); MONTH: Apr = 3, May = 1 | Integration | §3.4 |
| TC-RPT-CNT-008 | Data captured on Free shows after upgrade | ORG-F declared 3 incidents while Free | Switch to Paid; call counts | 3 incidents shown, history intact | Integration | AC10, §11 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-CNT-009 | Invalid `groupBy` | ORG-P | `groupBy=owner` | 400 `ApiError` (ValidationException); Assumption on code (Gap G-22) | API | §7 |
| TC-RPT-CNT-010 | Missing `groupBy` | ORG-P | No `groupBy` | Assumption: 400 `ApiError` or default SEVERITY (Gap G-22) | API | §7 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-CNT-011 | Zero incidents | Empty ORG-P | All count endpoints | 200; empty points or zero counts; no error | API | §3.4 |
| TC-RPT-CNT-012 | Single incident | Only I1 | counts | 2026-04-02 SEV1=1 | Integration | §3.4 |
| TC-RPT-CNT-013 | Incident with no affected service | J4 | `groupBy=service`, `groupBy=team`, overall | In overall total; not in service or team breakdown (Assumption, Gap G-09) | Integration | §3.3 |
| TC-RPT-CNT-014 | Two services same team | J2 (S1 A, S3 A) | `groupBy=team` | Team A +1 (distinct), not +2 | Integration | §3.3 |
| TC-RPT-CNT-015 | Team deleted in admin | Team C deleted after J3 | `groupBy=team` | J3 still counted under C id; label behaviour Gap G-20 | Integration | §3.3 |
| TC-RPT-CNT-016 | Service removed from incident | J1 S2 removed | `groupBy=service` | J1 no longer under S2 (current affected services); team B count drops if no other B service | Integration | §3.1 |

### 2.8 Time buckets and timezones

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-BKT-001 | Bucket by `declared_at`, not detected/resolved | Incident detected 03-31T23:50Z, declared 04-01T00:05Z, resolved 04-02 | `granularity=DAY, tz=UTC` | Counted and its TTR placed in 2026-04-01 bucket | Integration | §3.3 Time bucket |
| TC-RPT-BKT-002 | Request timezone shifts bucket | ORG-P; declared 2026-03-31T19:00Z | `granularity=MONTH`, `tz=UTC` vs `tz=Asia/Kolkata` | UTC → March; Asia/Kolkata (04-01 00:30 local) → April | Integration | §3.3 |
| TC-RPT-BKT-003 | No `tz` uses org timezone | ORG-K (Asia/Kolkata); declared 2026-03-31T19:00Z | `granularity=MONTH`, no `tz` | April bucket (org timezone, §13) | Integration | §13 |
| TC-RPT-BKT-004 | No `tz` and no org timezone | Org with no timezone setting | Same as BKT-003 | UTC fallback → March | Integration | §3.3, §13 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-BKT-005 | Invalid timezone | ORG-P | `tz=Mars/Olympus` | 400 `ApiError` (ValidationException) — Assumption (Gap G-22) | API | §7 |
| TC-RPT-BKT-006 | Invalid granularity | ORG-P | `granularity=HOUR` | 400 `ApiError` — Assumption | API | §4 `Granularity` |
| TC-RPT-BKT-007 | DAY granularity on follow-up endpoints | ORG-P | `GET /follow-ups/completion?granularity=DAY` | Assumption: 400 `ApiError` (only week/month defined); Gap G-23 | API | §3.4 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-BKT-008 | Midnight boundary | Declared 2026-04-01T23:59:59.999Z and 2026-04-02T00:00:00.000Z | DAY, UTC | One in 04-01, one in 04-02 | Integration | §3.3 |
| TC-RPT-BKT-009 | Month end incl. leap day | Declared 2028-02-29T23:30Z and 2028-03-01T00:00Z | MONTH, UTC | Feb 2028 = 1, Mar 2028 = 1 | Integration | §3.3 |
| TC-RPT-BKT-010 | DST spring forward | ORG-NY; declared 2026-03-08T06:30Z (01:30 EST) and 2026-03-08T07:30Z (03:30 EDT) | DAY, `tz=America/New_York` | Both in 2026-03-08 bucket (23-hour day); next bucket starts 2026-03-09T04:00Z | Integration | §3.3 |
| TC-RPT-BKT-011 | DST fall back | ORG-NY; declared 2026-11-01T05:30Z and 06:30Z (both 01:30 local) | DAY, `tz=America/New_York` | Both in 2026-11-01 (25-hour day); no duplicate bucket | Integration | §3.3 |
| TC-RPT-BKT-012 | Week spanning year end | Declared 2026-12-31 and 2027-01-02 | WEEK, UTC | Same week bucket starting 2026-12-28 (Assumption ISO week, Gap G-21) | Integration | §3.4 |
| TC-RPT-BKT-013 | Range filter boundaries | Declared exactly at `from` and exactly at `to` | `from=04-01T00:00Z`, `to=04-02T00:00Z` | Assumption: `from` inclusive, `to` exclusive (Gap G-22) | API | §7 |
| TC-RPT-BKT-014 | `bucketStart` format | DAY, `tz=Asia/Kolkata` | Inspect points | `bucketStart` is the local bucket start, serialized ISO-8601 UTC (2026-03-31T18:30:00Z) per common §3.6 (Gap G-21) | API | common §3.6 |

### 2.9 Response times — TTA / TTM / TTR (FR-RPT-02, FR-DOC-04)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-DUR-001 | AC3 worked example | I1 only | `responseTimes{TTA,TTM,TTR,ALERT_TO_DECLARED}` | TTA 6 min, TTM 30 min, TTR 60 min, alert→declared 4 min (each n=1, mean=median) | Integration | §3.4, AC3 |
| TC-RPT-DUR-002 | DS-MTTX aggregates | DS-MTTX | `GET /incidents/response-times?metric=TTA,TTM,TTR&granularity=DAY` | 200; TTA mean 7.00 median 6 n 3; TTM mean 46.67 median 30 n 3; TTR mean 75.00 median 75 n 2 excludedOpen 1 excludedInvalid 0 | API | FR-RPT-02, §3.4 |
| TC-RPT-DUR-003 | `start` falls back to `declared_at` | I2 (no detected) | TTA | 09:10 − 09:00 = 10 min | Unit | §3.4 |
| TC-RPT-DUR-004 | Never mitigated, resolved → TTM = TTR | I2 | TTM, TTR | Both 90 min | Integration | §3.4, AC5 |
| TC-RPT-DUR-005 | Mitigated but not resolved | I3 | TTM, TTR | TTM 20 (in n); TTR excluded, `excludedOpen=1` | Integration | §3.4 |
| TC-RPT-DUR-006 | Manual declaration, no page (C7) | Manual incident, detected=declared=10:00, timeline `acknowledgedAt=10:00` | TTA | 0 min, included (n=1) | Integration | C7, AC18 |
| TC-RPT-DUR-007 | Manual declaration with earlier detection | detected 10:00, declared/acknowledged 10:03 | TTA | 3 min (= `declared_at − start`) | Integration | C7, AC18 |
| TC-RPT-DUR-008 | Back-dated mitigation changes TTM on next query | I1 TTM 30 | `KeyTimestampsUpdated{mitigatedAt=10:15}`; wait for projection; query | TTM 15 min | Integration | AC6, FR-DOC-02 |
| TC-RPT-DUR-009 | Re-open: TTR uses latest resolution | I1 resolved 11:00, reopened, resolved 12:00 | TTR | 12:00 − 10:00 = 120 min | Integration | §3.3, AC4 |
| TC-RPT-DUR-010 | While re-opened: excluded and counted open | I1 resolved 11:00 then reopened (no re-resolve) | TTR | I1 not in n; `excludedOpen` +1 | Integration | §3.3, AC4 |
| TC-RPT-DUR-011 | Closed incident counts for TTR | I1 Closed | TTR | Included (resolved/closed) | Integration | §3.4 |
| TC-RPT-DUR-012 | Filter by severity, service, team | DS-MTTX | `severityId=SEV1` → TTA; `serviceId=S2`; `teamId=A` | SEV1: I1, I3 → mean 5.50 median 5.5 n 2; S2: I2 only → TTA 10; team A (S1,S3): I1, I3 | API | FR-RPT-02 |
| TC-RPT-DUR-013 | Restricted included in durations by default | DS-RST | TTR | mean 65.00, median 60, n 3 | Integration | H5 |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-DUR-014 | Negative duration excluded | Incident start 10:00, `acknowledged_at=09:58` (bad back-date) | TTA | Excluded from mean/median/n; `excludedInvalid=1` | Integration | §3.2 |
| TC-RPT-DUR-015 | False alarm in no MTTx | DS-MTTX I4 | TTA/TTM/TTR | I4 not in any n, not in excludedOpen/excludedInvalid | Integration | C3, AC17 |
| TC-RPT-DUR-016 | Declined excluded | I5 declined after acknowledgement | TTA | Not in n | Integration | AC1 |
| TC-RPT-DUR-017 | Unknown metric | ORG-P | `metric=TTX` | 400 `ApiError` — Assumption (Gap G-22) | API | §4 `DurationMetric` |
| TC-RPT-DUR-018 | Incident with no acknowledgement | Alert incident, no `acknowledged_at` | TTA | Not in TTA n (Assumption: counted in `excludedOpen` if still open; Gap G-17) | Integration | §3.4 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-DUR-019 | Zero incidents — no div by zero | Empty range | TTA/TTM/TTR | 200; n=0, mean=null, median=null (no NaN, no 500) | API | §3.4 |
| TC-RPT-DUR-020 | Mitigated == resolved | mitigated=resolved=11:00, start 10:00 | TTM, TTR | Both 60 | Unit | §3.4 |
| TC-RPT-DUR-021 | Zero-length duration valid | ack = start | TTA | 0 included (not invalid) | Unit | §3.2 |
| TC-RPT-DUR-022 | Even-n median | TTR values 60, 90 | median | 75 (Assumption: average of middle two; Gap G-18) | Unit | §3.4 |
| TC-RPT-DUR-023 | Mean precision | TTM 30, 90, 20 | mean | 46.666… min; API value precision/unit (Gap G-18) | Unit | §3.4 |
| TC-RPT-DUR-024 | Incident resolved in a later bucket | Declared 04-30T23:00Z, resolved 05-01T01:00Z | MONTH | TTR (120) in April bucket | Integration | §3.3 |
| TC-RPT-DUR-025 | Severity change mid-incident | Declared SEV3 at 10:00, SEV1 at 10:20, resolved 11:00 | TTR filtered SEV1 / SEV3 | SEV1: n 1 TTR 60; SEV3: n 0 | Integration | AC8 |
| TC-RPT-DUR-026 | Correction makes duration negative | I1 corrected `acknowledgedAt=09:55`, detected 10:00 | TTA | Excluded, `excludedInvalid=1` | Integration | §3.2 |
| TC-RPT-DUR-027 | Detected later than declared | detected 10:10, declared 10:04, alert | alert→declared | −6 min → excluded, `excludedInvalid=1` | Integration | §3.2 |
| TC-RPT-DUR-028 | Wall-clock across DST | ORG-NY start 2026-03-08T06:30Z, resolved 07:30Z | TTR | 60 min (wall-clock instant difference, not local clock 2 h) | Unit | §3.2 |
| TC-RPT-DUR-029 | Re-open after false alarm then normal resolve | I4 false alarm (07:10), reopened, resolved 08:00 | TTR | 08:00 − 07:00 = 60 min; included | Integration | C3, AC17 |
| TC-RPT-DUR-030 | Mean/median both reported with n | Any | Inspect `DurationPoint` | Each point has `bucketStart, mean, median, n, excludedOpen, excludedInvalid` | Contract | §4 |

### 2.10 Success metrics (§10, E10)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-SUC-001 | First update ≤ 15 min over DS-SUC | DS-SUC, now 2026-04-15T12:00Z | `GET /success-metrics?from=2026-04-14T00:00Z&to=2026-04-16T00:00Z&granularity=MONTH` | First-update `RateSeries`: numerator 2 (F1, F6), denominator 5 (F1, F2, F3, F6, F7), percent 40.0 | API | §3.4, §10, AC11 |
| TC-RPT-SUC-002 | +14 min met | F1 alone | first update | 1/1 = 100 % | Integration | AC11 |
| TC-RPT-SUC-003 | +16 min missed | F2 alone | first update | 0/1 = 0 % | Integration | AC11 |
| TC-RPT-SUC-004 | No update after 15 min = miss | F3 alone | first update | 0/1 | Integration | AC11 |
| TC-RPT-SUC-005 | Declared 5 min ago excluded | F4 alone | first update | denominator 0 (excluded, not a miss) | Integration | AC11 |
| TC-RPT-SUC-006 | Public update does not count (E10) | F7 alone | first update; `DECLARED_TO_FIRST_PUBLIC_UPDATE` | first update 0/1 (miss); declared → first public update median 5 min, n 1 | Integration | E10, AC19 |
| TC-RPT-SUC-007 | Cadence adherence | DS-CAD | success metrics | numerator 3, denominator 4, 75.0 % (C5 open and C6 no cadence excluded) | Integration | §3.4, §10 |
| TC-RPT-SUC-008 | PIR within SLA | DS-PIR, now 04-15 | success metrics | numerator 2 (P1, P5), denominator 4 (P1, P2, P3, P5), 50.0 %; P4 excluded | Integration | §3.4, §10 |
| TC-RPT-SUC-009 | Alert → declared median | A1 4, A2 2, A3 9 min (ALERT); M1 MANUAL with detected_at | success metrics `DurationSeries ALERT_TO_DECLARED` | median 4, n 3; M1 excluded | Integration | §3.4, §10 |
| TC-RPT-SUC-010 | Declared → IC median incl. default declarer | IC at +0 (DEFAULT_DECLARER), +1, +3 min; one incident with no IC | `DECLARED_TO_IC` | median 1 min, n 3 | Integration | §3.4, §13, FR-PPL-02 |
| TC-RPT-SUC-011 | Follow-ups by due date in success metrics | DS-FUP-D | success metrics | on-time 6/8 = 75.0 % | Integration | §3.4, §10, AC25 |
| TC-RPT-SUC-012 | Response shape | DS-SUC | `GET /success-metrics` | `RateSeries[]` for first update, cadence, PIR SLA, follow-ups on time + `DurationSeries` for alert→declared and declared→IC | API | §7 |
| TC-RPT-SUC-013 | False alarms still in process metrics | F8 (SEV1, internal +10, resolved `falseAlarm=true`) + DS-SUC | first update | 3/6 = 50.0 % (F8 counted) | Integration | §3.3 C3 |
| TC-RPT-SUC-014 | Exactly 15:00 is met | F6 alone | first update | 1/1 (≤ inclusive) | Unit | §3.4 |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-SUC-015 | Non-top-2 excluded by default | F5 (SEV3) | first update | not in denominator | Integration | §3.4 |
| TC-RPT-SUC-016 | 15:00.001 is a miss | Internal update at +15 min 1 ms | first update | miss | Unit | §3.4 |
| TC-RPT-SUC-017 | Declined incident excluded | Declined SEV1 incident with no update | first update, cadence, PIR | not in any denominator | Integration | §3.3, AC1 |
| TC-RPT-SUC-018 | Cadence: open incident excluded | C5 | cadence | not in denominator | Integration | §3.4 |
| TC-RPT-SUC-019 | PIR due in future, unpublished | P4 | PIR SLA | not in denominator | Integration | §3.4 |
| TC-RPT-SUC-020 | Manual incident not in alert → declared | M1 | alert → declared | n excludes M1 | Integration | §3.4 |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-SUC-021 | Declared exactly 15 min ago, no update | Declared now − 15:00 | first update | included and missed (only "< 15 min ago" excluded) | Unit | §3.4 |
| TC-RPT-SUC-022 | Empty denominator | No top-2 incidents | success metrics | percent null (no div by zero, no 500); numerator 0, denominator 0 | Unit | §3.4 |
| TC-RPT-SUC-023 | Severity filter vs "top-2 by default" | DS-SUC | `severityId=SEV3` | Assumption: explicit filter replaces default → F5 1/1 met? Gap G-19 | API | §3.4 |
| TC-RPT-SUC-024 | PIR published exactly at due | P5 | PIR SLA | met (≤) | Unit | §3.4 |
| TC-RPT-SUC-025 | `withinDue` on event disagrees with timestamps | `PirPublished{withinDue=true}` but `publishedAt > dueAt` (after a due change) | PIR SLA | Reporting uses `pir_published_at ≤ pir_due_at` → miss; Gap G-25 | Integration | §3.4, §6 |
| TC-RPT-SUC-026 | Cadence: overdue then cadence removed | `overdue_update_count=1`, later `intervalMinutes=null`, resolved | cadence | Assumption: excluded (latest `cadence_applies=false`); Gap G-12 | Integration | §3.1 |
| TC-RPT-SUC-027 | Restricted excluded from rates | DS-SUC + restricted SEV1 met; `exclude_restricted=true` | first update | restricted incident not in numerator/denominator | Integration | H5, AC24 |
| TC-RPT-SUC-028 | First internal update before declaration | Internal update at declared − 1 min | first update | Assumption: met (difference ≤ 15 min); not counted as invalid; Gap G-17 | Unit | §3.4 |

### 2.11 MTTR vs baseline (H1)

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-BASE-001 | Automatic baseline (AC20) | DS-BASE; clock passes 2026-03-31 | Run baseline computation; `GET /settings` | `autoBaseline = PT1H30M` (90 min), `baselineSource=AUTO` | Integration | H1, AC20 |
| TC-RPT-BASE-002 | Percent change vs auto | DS-BASE, April top-2 TTR 60, 72, 80 | `GET /mttr-baseline?from=2026-04-01T00:00Z&to=2026-05-01T00:00Z` | 200 `MttrBaseline{baseline=90m, source=AUTO, currentMedian=72m, percentChange=-20.0}` | API | §3.4, §10 |
| TC-RPT-BASE-003 | Manual baseline wins and is audited | DS-BASE, U-ADM | `PUT /settings {baselineSource:MANUAL, manualBaseline:"PT1H40M"}` then `GET /mttr-baseline` (April) | 200 settings; `AuditEvent{entityType=reporting settings, action=UPDATED, before.baselineSource=AUTO, after.baselineSource=MANUAL, after.manualBaseline=100m}`; baseline 100 m, source MANUAL, percentChange −28.0 | API | H1, AC20, §5 |
| TC-RPT-BASE-004 | Back to AUTO | After BASE-003 | `PUT /settings {baselineSource:AUTO}` | baseline 90 m, source AUTO | API | H1 |
| TC-RPT-BASE-005 | Only top-2, resolved, not false alarm | First 30 days also contain SEV3 TTR 10, false-alarm SEV1 TTR 5, open SEV1 | Compute auto baseline | 90 min (others ignored) | Integration | §3.1, §3.4 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-BASE-006 | No baseline yet → 204 | Org on day 10; source AUTO | `GET /mttr-baseline` | 204, no body; UI shows "No baseline yet" plus plain MTTR trend | API | H1, §7 |
| TC-RPT-BASE-007 | No resolved top-2 incident in first 30 days | Window has none resolved | Day 31 computation | `autoBaseline=null`; `GET /mttr-baseline` 204 | Integration | §3.1 |
| TC-RPT-BASE-008 | Non-Admin cannot set manual baseline | U-RSP / U-VWR | `PUT /settings` | 403 `ApiError`; no change, no `AuditEvent` | API | §7 |
| TC-RPT-BASE-009 | MANUAL with no value | U-ADM | `PUT /settings {baselineSource:MANUAL, manualBaseline:null}` | Assumption: 400 `ApiError` (ValidationException); Gap G-13 | API | §3.1 |
| TC-RPT-BASE-010 | Zero or negative manual baseline | U-ADM | `manualBaseline:"PT0S"` / `"-PT10M"` | Assumption: 400 (prevents division by zero); Gap G-13 | API | §3.4 |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-BASE-011 | Computed once | Auto baseline 90 | Later correction of a March TTR to 200 min; late March incident resolved after day 30 | `autoBaseline` stays 90 | Integration | §3.1 "computed once" |
| TC-RPT-BASE-012 | Window boundary | Top-2 incident declared exactly at `createdAt + 30 days` (2026-03-31T00:00Z) | Compute | Assumption: excluded (window `[createdAt, createdAt+30d)`); Gap G-13 | Unit | §3.1 |
| TC-RPT-BASE-013 | Even number of baseline incidents | TTRs 60, 90, 120, 150 | Compute | Assumption: 105 min (Gap G-18) | Unit | §3.1 |
| TC-RPT-BASE-014 | Current period has no top-2 resolved | May with none | `GET /mttr-baseline` for May | Assumption: 200 with `currentMedian=null`, `percentChange` null/NaN-free; Gap G-13 | API | §4 |
| TC-RPT-BASE-015 | Filters other than period ignored | DS-BASE | `GET /mttr-baseline?severityId=SEV3&teamId=A` | Same result as without filters (period only) | API | §3.4 |
| TC-RPT-BASE-016 | Restricted in baseline | Restricted top-2 incident in April; `exclude_restricted=true` | `GET /mttr-baseline` | currentMedian excludes it (H5 "every aggregate") | Integration | H5 |
| TC-RPT-BASE-017 | Client-supplied `autoBaseline` ignored | U-ADM | `PUT /settings {autoBaseline:"PT1M"}` | Assumption: read-only; stays 90 m (Gap G-13) | API | §3.1 |

### 2.12 Follow-up completion, on-time and abandoned (FR-RPT-03, FR-ACT-06, H2, H6)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FUP-001 | Completion rate (AC12) | DS-FUP-M | `GET /follow-ups/completion?granularity=MONTH&from=2026-04-01T00:00Z&to=2026-05-01T00:00Z` | April: numerator 6, denominator 9, percent 66.7; 2 live actions not counted | API | §3.4, AC12 |
| TC-RPT-FUP-002 | On-time rate (AC25) | DS-FUP-D, now 2026-05-02 | follow-ups by due date (April) | numerator 6, denominator 8, 75.0 % | Integration | §3.4, AC25 |
| TC-RPT-FUP-003 | Abandoned shown separately | DS-FUP-D | `GET /follow-ups/abandoned?granularity=MONTH` | April = 2 (bucketed by `created_at`); not in either rate | API | H6, AC25 |
| TC-RPT-FUP-004 | Team credit = follow-up's `teamId` (AC21) | Owner in teams A and C; follow-up `teamId=B`, done | `GET /follow-ups/completion?byTeam=true` | Counted only under B; A and C unaffected | API | H2, AC21 |
| TC-RPT-FUP-005 | No `teamId` → Unassigned | Follow-up with `teamId=null` | `byTeam=true` | Appears under "Unassigned" | API | H2, AC21 |
| TC-RPT-FUP-006 | Not the incident's service teams | Incident on S1 (team A); follow-up `teamId=C` | `byTeam=true`, `teamId=A` filter | Not counted for A; counted for C | Integration | §3.3, H2 |
| TC-RPT-FUP-007 | Team change via `ActionUpdated` | FA1 B → C | `byTeam=true` | Counted under C only | Integration | §3.1 |
| TC-RPT-FUP-008 | Severity / service filters use the incident | DS-FUP-M split across SEV1 and SEV3 incidents | `severityId=SEV1` | Only follow-ups of SEV1 incidents | Integration | §3.4 |
| TC-RPT-FUP-009 | Done late counts for completion, not on time | Follow-up due 04-10, done 04-12 | completion and on-time | completion numerator +1; on-time miss | Integration | §3.4 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FUP-010 | Live actions never counted | Only live actions (done) | completion, abandoned, ageing | All zero / empty | Integration | AC12 |
| TC-RPT-FUP-011 | No due date excluded from on-time | Follow-up `due_at=null` done | on-time | Not in denominator | Integration | §3.4 |
| TC-RPT-FUP-012 | Due in future excluded from on-time | Due 2026-05-20, now 05-02, open | on-time | Not in denominator | Integration | §3.4 |
| TC-RPT-FUP-013 | Abandoned excluded from on-time even if past due | Due 04-10, abandoned 04-12 | on-time | Not in denominator; in abandoned count | Integration | H6 |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FUP-014 | All abandoned → denominator 0 | 3 follow-ups, all abandoned | completion | percent null; numerator 0, denominator 0; abandoned 3 | Unit | §3.4 |
| TC-RPT-FUP-015 | Zero follow-ups | Empty | completion, abandoned | 200; empty/zero series | API | §3.4 |
| TC-RPT-FUP-016 | Completion buckets by `created_at` | Created 03-31, done 04-02 | MONTH | Counted in March completion | Integration | §3.4 |
| TC-RPT-FUP-017 | On-time buckets by `due_at` | Created 03-20, due 04-05 | MONTH | In April on-time bucket | Integration | §3.4 |
| TC-RPT-FUP-018 | Done on the due day (date vs instant) | `dueDate=04-10`, done 2026-04-10T18:00Z | on-time | Assumption: on time (due = end of that day in org tz); Gap G-24 | Unit | §3.4 |
| TC-RPT-FUP-019 | Restricted follow-ups excluded on demand | FR1 on R1; `exclude_restricted=true` | completion, on-time, abandoned, ageing | FR1 absent everywhere | Integration | H5, AC24 |
| TC-RPT-FUP-020 | Follow-up of a false-alarm incident | Follow-up on I4 | completion | Assumption: counted (C3 only excludes MTTx and count); Gap G-16 | Integration | §3.3 |
| TC-RPT-FUP-021 | Converted live action | LA1 converted, then done | completion | Counted once as follow-up | Integration | §3.1 |
| TC-RPT-FUP-022 | Rate rounding | 2/3 | percent | 66.7 (one decimal as AC12) — Assumption on rounding mode (Gap G-18) | Unit | AC12 |

### 2.13 Follow-up ageing (FR-RPT-03)

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-AGE-001 | Age bands over DS-AGE | DS-AGE, now 04-15T12:00Z | `GET /follow-ups/ageing` | bands: 0–7 = 2, 8–30 = 2, 31–90 = 3, > 90 = 2; `oldest = P200D`; done/abandoned excluded | API | §3.4 |
| TC-RPT-AGE-002 | 40-day follow-up in 31–90 (AC13) | One open follow-up created 40 days ago | ageing | 31–90 = 1 | Integration | AC13 |
| TC-RPT-AGE-003 | Past due adds to overdue (AC13) | Open follow-up due yesterday | ageing | `overdue = 1` | Integration | AC13 |
| TC-RPT-AGE-004 | Per-team ageing | Open follow-ups for A (2), B (1), Unassigned (1) | ageing | `byTeam` has A, B, Unassigned with own bands, overdue, oldest | Integration | §4, H2 |
| TC-RPT-AGE-005 | In-progress counts as open | One `in progress` follow-up aged 3 days | ageing | 0–7 = 1 | Integration | §3.4 |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-AGE-006 | Done and abandoned not in ageing | 2 done, 1 abandoned, aged 50 days | ageing | Not in any band, overdue or oldest | Integration | §3.4 |
| TC-RPT-AGE-007 | Due today not overdue | Due date = today, open | ageing | `overdue = 0` (Assumption, Gap G-24) | Unit | §3.4 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-AGE-008 | Band boundaries | Open aged exactly 7, 8, 30, 31, 90, 91 days | ageing | 7 → 0–7; 8 → 8–30; 30 → 8–30; 31 → 31–90; 90 → 31–90; 91 → > 90 | Unit | §3.4 |
| TC-RPT-AGE-009 | Fractional days | Aged 7 days 23 h | ageing | Assumption: whole days floor → 0–7 (Gap G-24) | Unit | §3.4 |
| TC-RPT-AGE-010 | No open follow-ups | All done | ageing | All bands 0, overdue 0, `oldest` null | API | §3.4 |
| TC-RPT-AGE-011 | Snapshot ignores time range | DS-AGE | `from/to` set to January | Assumption: same as AGE-001 (snapshot "open now"); Gap G-23 | API | §3.4 |
| TC-RPT-AGE-012 | Clock advance moves bands | DS-AGE; advance clock by 1 day | ageing | 7-day item moves to 8–30; 30-day to 31–90; 90-day to > 90 | Unit | §3.4 |

### 2.14 Filters and request validation

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FLT-001 | All query params accepted | DS-MTTX | `from, to, granularity=DAY, tz=UTC, severityId[]=SEV1, serviceId[]=S1, teamId[]=A` on each query endpoint | 200 on each; results honour every filter | API | §7 |
| TC-RPT-FLT-002 | Multi-value filter is OR within a dimension | DS-MTTX | `severityId[]=SEV1&severityId[]=SEV2` counts | 3 (I1, I2, I3) | API | §4 `ReportFilter` |
| TC-RPT-FLT-003 | Filters across dimensions combine with AND | DS-MTTX | `severityId[]=SEV1&serviceId[]=S1` | Only I1 (Assumption AND; Gap G-22) | API | §4 |
| TC-RPT-FLT-004 | Filter state in URL | UI | Set range, granularity, severity, service, team; copy URL; open in new session | Same filters restored and same numbers shown | E2E/UI | §8 |
| TC-RPT-FLT-005 | Service names fetched at query time | S1 renamed "Payments API" | Filter options / table labels | New name shown; id unchanged | Integration | §3, §9 |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FLT-006 | Inverted range | ORG-P | `from=2026-05-01T00:00Z&to=2026-04-01T00:00Z` | Assumption: 400 `ApiError` (ValidationException), `details[]` names `from`/`to`; Gap G-22 | API | §7 |
| TC-RPT-FLT-007 | Malformed timestamp | ORG-P | `from=yesterday` | 400 `ApiError` — Assumption | API | common §3.6 |
| TC-RPT-FLT-008 | Malformed id | ORG-P | `severityId[]=not-a-uuid` | 400 `ApiError` — Assumption | API | §7 |
| TC-RPT-FLT-009 | Range too large | ORG-P | `from` 10 years before `to`, `granularity=DAY` | Spec silent; Assumption: 400 or capped; never > NFR-05 time (Gap G-22) | API | NFR-05 |
| TC-RPT-FLT-010 | Unknown service id | ORG-P | `serviceId[]=<random uuid>` | 200, empty/zero results (no leak, no 500) | API | §7 |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FLT-011 | `from == to` | ORG-P | Zero-length range | 200, empty series | API | §7 |
| TC-RPT-FLT-012 | Missing `from`/`to` | ORG-P | No range params | Spec silent; Assumption: default range or 400 (Gap G-22) | API | §7 |
| TC-RPT-FLT-013 | Team filter "Unassigned" for follow-ups | Unassigned follow-ups | Filter by Unassigned | Spec gives no id for Unassigned; Gap G-23 | API | H2 |
| TC-RPT-FLT-014 | Team filter on incidents uses snapshot | J1 (S1, A), S1 moved to B | `teamId[]=B` counts | J1 not included | API | H3 |

### 2.15 Drill-down and restricted masking (FR-DEC-07, NFR-08)

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-DRL-001 | Drill-down by severity bucket | DS-MTTX, U-VWR | `GET /incidents?bucket=2026-04-02T00:00Z&key=SEV1&granularity=DAY` | 200; `[I1, I3]` with `visible=true` and titles from `incident.api` | API | §7 |
| TC-RPT-DRL-002 | Restricted masked for non-member (AC9) | DS-RST, U-VWR (`canView=false`) | Drill-down SEV2 2026-04-02 | I2 with title; one row `visible=false` labelled "Restricted incident" with no `id` and no `title` in JSON | API | AC9, NFR-08 |
| TC-RPT-DRL-003 | Member sees title (AC9) | DS-RST, U-MEM (`canView=true`) | Same call | R1 with id and title, `visible=true` | API | AC9 |
| TC-RPT-DRL-004 | Restricted still in counts for non-member | DS-RST, U-VWR | counts | SEV2 = 2 (R1 included) | API | AC9, H5 |
| TC-RPT-DRL-005 | Drill-down by service/team key | DS-SVC | `key=A` (team) | J1, J2 | API | §7 |
| TC-RPT-DRL-006 | Click-through in UI | UI, U-MEM | Click SEV2 bar → list → R1 | Navigates to incident page | E2E/UI | §8 |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-DRL-007 | Declined/false alarm not in incident drill-down | DS-MTTX | Drill-down SEV2 and SEV3 | I5 and I4 absent | API | AC1, C3 |
| TC-RPT-DRL-008 | Masked row leaks nothing | DS-RST, U-VWR | Inspect body, headers, links | No incident id, title, service name, number or URL of R1 | API | NFR-08 |
| TC-RPT-DRL-009 | `canView` checked per viewer, not cached | U-MEM removed from R1 | Repeat DRL-003 | R1 now masked | API | FR-DEC-07 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-DRL-010 | Exclude restricted also removes from drill-down | DS-RST, `exclude_restricted=true` | Drill-down SEV2 | Only I2; no masked row (Assumption consistent with H5) | API | H5 |
| TC-RPT-DRL-011 | Admin not member | U-ADM, `canView=false` | Drill-down | Masked (only `IncidentAccess.canView` decides) | API | §3.3 |
| TC-RPT-DRL-012 | Unknown key / empty bucket | DS-MTTX | `key=<random uuid>` | 200 `[]` | API | §7 |
| TC-RPT-DRL-013 | False-alarm drill-down | DS-MTTX | Drill-down from false-alarm series | Spec silent on key for false alarms; Gap G-20 | API | C3 |

### 2.16 Reporting settings (H1, H5)

#### 2.16.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-SET-001 | Defaults | New Paid org | `GET /settings` as Viewer | 200 `{excludeRestricted:false, baselineSource:AUTO, manualBaseline:null, autoBaseline:null}` | API | §3.1, §7 |
| TC-RPT-SET-002 | Admin turns on exclude-restricted | U-ADM | `PUT /settings {excludeRestricted:true, …}` | 200; `rpt_org_settings.updated_by=U-ADM`, `updated_at`=now; one `AuditEvent` (UPDATED, before/after) | API | H5, §5 |
| TC-RPT-SET-003 | UI note when on | `excludeRestricted=true` | Open Overview | "Restricted incidents excluded" note visible | E2E/UI | §8 |

#### 2.16.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-SET-004 | Responder cannot update | U-RSP | `PUT /settings` | 403 `ApiError` (ForbiddenException); no `AuditEvent` | API | §7 |
| TC-RPT-SET-005 | Viewer cannot update | U-VWR | `PUT /settings` | 403 `ApiError` | API | §7 |
| TC-RPT-SET-006 | Malformed body | U-ADM | `baselineSource:"WEEKLY"` | 400 `ApiError` | API | §4 |
| TC-RPT-SET-007 | Settings tab hidden for non-Admin | U-VWR | Open reporting UI | No Settings tab / write controls | E2E/UI | §8 |

#### 2.16.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-SET-008 | No-op PUT | U-ADM | PUT identical values | 200; Assumption: no `AuditEvent` or one with equal before/after (Gap G-13) | API | §5 |
| TC-RPT-SET-009 | Concurrent updates | Two Admins PUT at once | Different values | Last write wins; two `AuditEvent`s; no partial row | Integration | §3.1 |

### 2.17 Rebuild job (H4, §3.5)

#### 2.17.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-RBD-001 | Rebuild reproduces numbers (AC23) | DS-MTTX + DS-SVC + DS-FUP-M projected; snapshot all report responses; truncate `rpt_` tables for ORG-P | `POST /rebuild` as U-ADM; poll `GET /rebuild/{runId}` until done | All report responses equal the snapshot | Integration | H4, AC23 |
| TC-RPT-RBD-002 | Start returns run id and audits | U-ADM | `POST /rebuild` | 2xx with `runId`; one `AuditEvent` for rebuild start | API | §5, §7 |
| TC-RPT-RBD-003 | Old data shown until swap (AC23) | Bulk APIs stubbed slow | Query dashboards during rebuild | Pre-rebuild numbers returned; never partial | Integration | §3.5, AC23 |
| TC-RPT-RBD-004 | Paged bulk reads | 1,203 incidents | Rebuild | `IncidentBulkQuery.page` called with cursor, size ~500 (3 pages); same for each owner API in §3.5 | Integration | §3.5 |
| TC-RPT-RBD-005 | Events during rebuild re-applied | Rebuild running; `IncidentSeverityChanged` I1 → SEV2 published | After swap | I1 under SEV2 | Integration | §3.5 |
| TC-RPT-RBD-006 | Existing team snapshots kept | J1 (S1, A) exists; S1 now owned by B | Rebuild (no truncation) | `team_id` stays A | Integration | §3.5, H3 |
| TC-RPT-RBD-007 | Missing team from incident snapshot | Rows truncated; `IncidentBulkQuery` returns owning-team snapshot A | Rebuild | `team_id=A`, `team_from_current=false` | Integration | §3.5 |
| TC-RPT-RBD-008 | Missing team with no incident snapshot | Rows truncated; no snapshot; catalog owner B | Rebuild | `team_id=B`, `team_from_current=true` | Integration | §3.5 |

#### 2.17.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-RBD-009 | Second rebuild while running (AC23) | Run in progress | `POST /rebuild` | 409 `ApiError` (ConflictException) | API | AC23, §7 |
| TC-RPT-RBD-010 | Non-Admin | U-RSP, U-VWR | `POST /rebuild`, `GET /rebuild/{runId}` | 403 | API | §7 |
| TC-RPT-RBD-011 | Owner API fails mid-rebuild | `PirQuery.page` throws on page 2 | Rebuild | Status FAILED (Assumption); live tables untouched; shadow discarded (Gap G-07) | Integration | §3.5 |
| TC-RPT-RBD-012 | Unknown or other-org run id | U-ADM ORG-P | `GET /rebuild/{ORG-X run}` | Assumption: 404 `ApiError` (NotFoundException) | API | §7, ISO |

#### 2.17.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-RBD-013 | Rebuild one org only | ORG-P and ORG-X data | Rebuild ORG-P | ORG-X rows and queries unaffected; ORG-X may rebuild concurrently (no 409) | Integration | §3.5 |
| TC-RPT-RBD-014 | Truncate + reorg + no snapshot | AC23 with S1 moved A→B and incident keeps no snapshot | Rebuild | Numbers differ (J1 under B, flagged) — conflicts with AC23; Gap G-04 | Integration | AC23, H3 |
| TC-RPT-RBD-015 | Empty org | No data | Rebuild | Completes; all queries empty | Integration | §3.5 |
| TC-RPT-RBD-016 | Rebuild applies retention | Data older than retention exists upstream | Rebuild | Purged rows not resurrected | Integration | NFR-11 |
| TC-RPT-RBD-017 | Operator-triggered | Operator call to `ReportingRebuild.start(org)` | Run | Same result as Admin trigger | Integration | §3.5 |
| TC-RPT-RBD-018 | Progress in UI | U-ADM | Click "Rebuild reporting data" | Progress shown; button disabled while running | E2E/UI | §8 |

### 2.18 Retention (NFR-11)

#### 2.18.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-RET-001 | Purge on policy change (AC15) | Incident older than new retention | `RetentionPolicyChanged{incidentDataRetention=P365D}` | Its rows removed from every `rpt_` table (incl. follow-ups, pages, participation); absent from every report | Integration | NFR-11, AC15 |
| TC-RPT-RET-002 | Scheduled purge (AC15) | Clock advances past cut-off | Scheduled purge runs | Incident disappears from every report | Integration | AC15 |
| TC-RPT-RET-003 | Same cut-off as owners | Cut-off reads `admin.api.OrgSettingsQuery.retention()` | Compare with owner purge | Same incidents purged | Integration | §3.2 |

#### 2.18.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-RET-004 | Within retention kept | Incident newer than cut-off | Purge | Rows kept | Integration | NFR-11 |
| TC-RPT-RET-005 | Other org unaffected | ORG-X long retention | ORG-P policy change | ORG-X rows intact | Integration | ISO |

#### 2.18.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-RET-006 | Exactly at cut-off | Incident timestamp = cut-off | Purge | Spec silent on which timestamp and inclusivity; Gap G-03 | Unit | §3.2 |
| TC-RPT-RET-007 | Late event for purged incident | Incident purged; late `KeyTimestampsUpdated` arrives | Process | Assumption: no partial row resurrected; Gap G-03 | Integration | §3.2 |
| TC-RPT-RET-008 | Baseline after purge | Baseline incidents purged | `GET /mttr-baseline` | Stored `autoBaseline` kept (computed once) — Assumption | Integration | H1 |

### 2.19 Plan gating and roles (§11.1, §7)

#### 2.19.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-AUTH-001 | Viewer reads dashboards | ORG-P, U-VWR | GET counts, response-times, success-metrics, follow-ups/completion, ageing, incidents, false-alarms, abandoned, mttr-baseline, settings | 200 (or 204 for baseline) for each | API | §7 |
| TC-RPT-AUTH-002 | Paid entitlement check | `Entitlements.has(org, REPORTING_DASHBOARDS)=true` | Any query | Allowed | Integration | §13, §11.1 |
| TC-RPT-AUTH-003 | Upgrade restores access (AC10) | ORG-F upgraded (`PlanChanged`) | Any query | 200 with history captured while Free | API | AC10 |
| TC-RPT-AUTH-004 | Per-person load for Admin/Responder | U-ADM, U-RSP | `GET /responder-load?by=person` | 200 [Later] | API | §7 [Later] |

#### 2.19.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-AUTH-005 | Free plan blocked on every endpoint (AC10) | ORG-F, U-ADM | Call every `/api/v1/reports` endpoint (all GETs, PUT /settings, POST /rebuild, GET /rebuild/{id}, Later endpoints) | Each 403 `ApiError{code:"PLAN_REQUIRED"}` | API | AC10, §4, §7 |
| TC-RPT-AUTH-006 | Free plan via Java API | ORG-F | Each `ReportingQueries` method | `ForbiddenException` code `PLAN_REQUIRED` | Unit | §4 |
| TC-RPT-AUTH-007 | Free plan still captures | ORG-F | Publish DS-MTTX events | `rpt_` rows filled | Integration | AC10 |
| TC-RPT-AUTH-008 | Viewer per-person load (AC16) | U-VWR | `GET /responder-load?by=person` | 403 `ApiError` [Later] | API | AC16 [Later] |
| TC-RPT-AUTH-009 | Unauthenticated | No session/API key | Any endpoint | 401 (app-level, Assumption) | API | common §3.6 |
| TC-RPT-AUTH-010 | Downgrade blocks again | ORG-P downgraded to Free | Any query | 403 `PLAN_REQUIRED`; capture continues | API | §11.1 |
| TC-RPT-AUTH-011 | Free plan UI | ORG-F user | Open Reporting | Upgrade prompt instead of charts | E2E/UI | §8 |

#### 2.19.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-AUTH-012 | Check order plan vs role | ORG-F, U-VWR | `PUT /settings` | Spec silent; Assumption: `PLAN_REQUIRED` first (Gap G-22) | API | §4 |
| TC-RPT-AUTH-013 | API key access | Paid org API key with Viewer role | GET counts | Same result as session (public API) | API | common §3.6 |
| TC-RPT-AUTH-014 | Role changed mid-session | U-ADM demoted to Viewer | `PUT /settings` | 403 (role read per request) | API | §4 |

### 2.20 Cross-org isolation

#### 2.20.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-ISO-001 | Queries scoped to caller org | ORG-P and ORG-X with distinct data | U-VWR (ORG-P) calls counts | Only ORG-P incidents; org taken from `RequestContext`, never from params | API | §3, NFR-08 |
| TC-RPT-ISO-002 | Events projected per `orgId` | Same incident uuid pattern in two orgs | Publish events with `orgId` ORG-X | Only ORG-X rows changed (natural key includes `org_id`) | Integration | §3 |

#### 2.20.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-ISO-003 | Other org's ids as filters | ORG-P caller | `serviceId[]=<ORG-X service>` | 200 empty; no ORG-X data | API | §3 |
| TC-RPT-ISO-004 | Other org's drill-down key | ORG-P caller | drill-down with ORG-X severity id | 200 `[]` | API | §3 |
| TC-RPT-ISO-005 | Other org's settings | ORG-P Admin | PUT settings | Only ORG-P row changes | API | §3.1 |

#### 2.20.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-ISO-006 | Different plans per org | ORG-P Paid, ORG-F Free | Same moment | ORG-P 200, ORG-F 403 | API | §11.1 |
| TC-RPT-ISO-007 | Different timezones per org | ORG-K vs ORG-P | No `tz` | Each bucketed in its own org timezone | API | §13 |

### 2.21 Contributing factors [Later] (FR-RPT-04)

#### 2.21.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FAC-001 | Incidents per factor | PIRs published: I1 [config-change], I2 [config-change, capacity], I3 [capacity] | `GET /contributing-factors?granularity=MONTH` | config-change = 2, capacity = 2 | API | FR-RPT-04 [Later] |
| TC-RPT-FAC-002 | Trend per factor per month | config-change in Mar (1), Apr (2) | same | Mar 1, Apr 2 | API | FR-RPT-04 [Later] |
| TC-RPT-FAC-003 | Filters | Factors on SEV1 and SEV3 incidents | `severityId[]=SEV1` | Only SEV1 incidents' factors | API | §3.4 [Later] |

#### 2.21.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FAC-004 | PIR not published | PIR draft with tags | Query | Not counted | Integration | §3.4 [Later] |
| TC-RPT-FAC-005 | Endpoint before Later phase | v1 deployment | `GET /contributing-factors` | 404 (not exposed) — Assumption | API | §11 |

#### 2.21.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-FAC-006 | Duplicate tag on one PIR | `factorTags=[a,a]` | Query | Incident counted once for `a` | Unit | [Later] |
| TC-RPT-FAC-007 | Restricted incident factors | `exclude_restricted=true` | Query | Restricted incident's factors excluded (H5) | Integration | H5 [Later] |

### 2.22 Responder load [Later] (FR-RPT-05)

#### 2.22.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-LOAD-001 | Pages per team | 3 `PageDispatched` to team A, 1 to B | `GET /responder-load?by=team&granularity=WEEK` | A pages 3, B 1 | API | FR-RPT-05 [Later] |
| TC-RPT-LOAD-002 | Hours with `left_at` | U-RSP joined 10:00, left 10:45 | `by=person` as U-ADM | 0.75 h | Integration | §3.4 [Later] |
| TC-RPT-LOAD-003 | Hours until `resolved_at` | Joined 10:00, never left, resolved 11:30 | same | 1.5 h | Integration | §3.4 [Later] |
| TC-RPT-LOAD-004 | Hours until now | Joined 10:00, open, now 12:00 | same | 2 h | Integration | §3.4 [Later] |
| TC-RPT-LOAD-005 | Data captured since MVP | Pages from MVP period | Enable Later | Historical load shown | Integration | §11 |

#### 2.22.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-LOAD-006 | Triggered but not dispatched | `PageTriggered` only | Pages count | Not counted (only `PageDispatched`) | Integration | §3.4 [Later] |
| TC-RPT-LOAD-007 | Viewer per person (AC16) | U-VWR | `by=person` | 403 | API | AC16 [Later] |

#### 2.22.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-LOAD-008 | Rejoin sessions summed | 10:00–10:30 and 11:00–11:30 | Hours | 1 h | Unit | [Later], Gap G-27 |
| TC-RPT-LOAD-009 | Team attribution of user-targeted page | Page to U-RSP (teams A, C) | `by=team` | Spec silent; Gap G-27 | API | [Later] |
| TC-RPT-LOAD-010 | Re-opened incident, no left_at | Resolved 11:00, reopened, now 12:00 | Hours | Assumption: until now (incident not resolved); Gap G-27 | Unit | [Later] |

### 2.23 Phasing — MVP capture only

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-PHS-001 | MVP listeners fill all tables | MVP build | Publish DS-MTTX, DS-FUP-M, pages, participation | `rpt_incident_fact`, `rpt_incident_service`, `rpt_followup_fact`, `rpt_page_fact`, `rpt_participation` filled | Integration | §11 [MVP] |
| TC-RPT-PHS-002 | No REST or UI in MVP | MVP build | `GET /api/v1/reports/incidents/counts` | 404; placeholder `ReportingPage` | API | §11 [MVP] |
| TC-RPT-PHS-003 | v1 shows MVP history | Data captured in MVP; upgrade to v1 build | Query counts | MVP-period incidents shown without backfill | Integration | §11 |
| TC-RPT-PHS-004 | PIR SLA only once FR-DOC-07 ships | No `PirCreated` events | success metrics | PIR SLA series empty/absent, no error | Integration | §11 |

### 2.24 Frontend (E2E/UI)

#### 2.24.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-UI-001 | Overview KPI tiles with targets | DS-SUC + DS-BASE | Open Overview | Tiles: median alert→declared (target ≤ 5 min), median declared→IC (≤ 2 min), first internal update ≤ 15 min % (≥ 90 %), cadence % (≥ 85 %), PIR within SLA % (≥ 90 %), follow-ups by due date % (≥ 75 %); MTTR top-2 trend with "−20.0 % vs baseline" and source "first 30 days" | E2E/UI | §8, §10 |
| TC-RPT-UI-002 | Separate first public update tile | DS-SUC | Overview | "Median declared → first public update" = 5 min, no target shown | E2E/UI | §8, E10 |
| TC-RPT-UI-003 | Incidents tab | DS-MTTX + DS-SVC | Open Incidents | Stacked severity bar; service and team tables; note that breakdown totals can exceed total; separate "False alarms" count | E2E/UI | §8 |
| TC-RPT-UI-004 | Response times tab | DS-MTTX | Toggle mean/median | Lines switch values (TTR 75 ↔ 75, TTM 46.67 ↔ 30); `n` per point; note on excluded open incidents and false alarms | E2E/UI | §8 |
| TC-RPT-UI-005 | Follow-ups tab | DS-FUP-D + DS-AGE | Open Follow-ups | Completion and on-time lines; "Abandoned: 2" beside, not in rates; ageing bars; per-team table (completion %, abandoned, overdue, oldest) by follow-up's own team | E2E/UI | §8, H2, H6 |
| TC-RPT-UI-006 | Baseline source label manual | Source MANUAL | Overview | Source shows "entered by admin" | E2E/UI | §8, H1 |
| TC-RPT-UI-007 | No baseline | 204 from API | Overview | "No baseline yet" and plain MTTR trend | E2E/UI | H1 |

#### 2.24.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-UI-008 | API error shown | API returns 500 | Open page | Error state, no broken chart | E2E/UI | §8 |
| TC-RPT-UI-009 | Per-person load hidden for Viewer | U-VWR [Later] | Responder load tab | Team view only | E2E/UI | §7 [Later] |

#### 2.24.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-RPT-UI-010 | Empty data | New Paid org | Open each tab | Empty states, no NaN / "Infinity %" | E2E/UI | §3.4 |
| TC-RPT-UI-011 | Data-table alternative | Any chart | Toggle table view; screen reader | Every chart has a table with the same numbers; axe-core no serious violations | E2E/UI | NFR-10 |
| TC-RPT-UI-012 | Phone width | 375 × 812 viewport | Open every tab | No horizontal page scroll; filters usable | E2E/UI | NFR-09 |
| TC-RPT-UI-013 | Masked row in UI | DS-RST, U-VWR | Drill-down | "Restricted incident" row, not clickable | E2E/UI | AC9 |

---

## 3. Event contract tests

Contract tests compile against each owner's `api.events` record and assert that every field reporting reads (spec §6) exists with the expected type, and that the listener maps it as described. Every event must also expose `eventId()` and `orgId()` (common §2).

### 3.1 Consumed events

| ID | Event (owner) | Fields asserted | Expected projection effect | Level | Ref |
|----|---------------|-----------------|----------------------------|-------|-----|
| TC-RPT-EVT-001 | `IncidentDeclared` (incident) | incidentId, severityId, visibility, affectedServiceIds, source, declaredAt | fact row + service rows; `ALERT_TRIAGE` → ALERT else MANUAL | Contract | §6 |
| TC-RPT-EVT-002 | `IncidentStateChanged` (incident) | from, to, reopened, falseAlarm (on Resolved), occurredAt | state, declined, false_alarm (C3), closed_at, reopen_count | Contract | §6, C3 |
| TC-RPT-EVT-003 | `IncidentSeverityChanged` (incident) | toSeverityId | `severity_id` | Contract | §6 |
| TC-RPT-EVT-004 | `AffectedServicesChanged` (incident) | added, removed serviceIds | service rows + team snapshot | Contract | §6, H3 |
| TC-RPT-EVT-005 | `IncidentVisibilityChanged` (incident) | from, to | `restricted` on fact and follow-ups | Contract | §6 |
| TC-RPT-EVT-006 | `RetentionPolicyChanged` (admin) | incidentDataRetention | purge own rows | Contract | §6, NFR-11 |
| TC-RPT-EVT-007 | `KeyTimestampsUpdated` (timeline) | detectedAt, declaredAt, acknowledgedAt, mitigatedAt, resolvedAt (nullable, current values) | five timestamp columns | Contract | §6, FR-DOC-04 |
| TC-RPT-EVT-008 | `RoleAssigned` (people) | roleKey (IC identifiable), userId, kind incl. `DEFAULT_DECLARER`, occurredAt | `first_ic_assigned_at` | Contract | §6, §13 |
| TC-RPT-EVT-009 | `PageTriggered` (people) | pageId, targetType (USER/TEAM/SERVICE), targetId | page target | Contract | §6 [MVP] |
| TC-RPT-EVT-010 | `PageDispatched` (people) | pageId, occurredAt | `sent_at` | Contract | §6 [MVP] |
| TC-RPT-EVT-011 | `PageAcknowledged` (people) | pageId, acknowledgedBy, ackAt | ack columns | Contract | §6 [MVP] |
| TC-RPT-EVT-012 | `ParticipantJoined` / `ParticipantLeft` (people) | userId, occurredAt | participation | Contract | §6 [MVP] |
| TC-RPT-EVT-013 | `StatusUpdatePublished` (comms) | audience, publishedAt, firstStakeholderUpdate | `first_internal_update_at` (internal only) | Contract | §6, E10 |
| TC-RPT-EVT-014 | `PublicUpdatePublished` (statuspage) | incidentId, publishedAt | `first_public_update_at` | Contract | §6, E10 |
| TC-RPT-EVT-015 | `UpdateCadenceChanged` (comms) | intervalMinutes (nullable), status | `cadence_applies` | Contract | §6 |
| TC-RPT-EVT-016 | `UpdateOverdue` (comms) | incidentId, dueAt | `overdue_update_count` | Contract | §6, FR-COM-02 |
| TC-RPT-EVT-017 | `ActionCreated` (actions) | actionId, kind, ownerId, teamId, priority, dueDate, occurredAt | follow-up row (FOLLOW_UP only) | Contract | §6, H2 |
| TC-RPT-EVT-018 | `ActionConvertedToFollowUp` (actions) | actionId, ownerId, teamId, priority, dueDate | follow-up row | Contract | §6 |
| TC-RPT-EVT-019 | `ActionUpdated` (actions) | changed ownerId / teamId / dueDate / priority | follow-up row | Contract | §6 |
| TC-RPT-EVT-020 | `ActionStatusChanged` (actions) | to, completedAt, occurredAt | status, done_at, abandoned_at | Contract | §6 |
| TC-RPT-EVT-021 | `PirCreated` (pir) | incidentId, dueAt | `pir_due_at` | Contract | §6, FR-DOC-07 |
| TC-RPT-EVT-022 | `PirPublished` (pir) | publishedAt, factorTags, withinDue | `pir_published_at`, factor rows | Contract | §6 |
| TC-RPT-EVT-023 | Envelope | `eventId()`, `orgId()`, `occurredAt()` on every event above | used for tenant key and idempotency | Contract | common §2, §3.2 |
| TC-RPT-EVT-024 | Listener style | All reporting listeners | ArchUnit: annotated `@ApplicationModuleListener` (async, after commit) | Contract | §6 |
| TC-RPT-EVT-025 | Unknown enum value forward-compat | `IncidentStateChanged{to=<new state>}` | No crash; event logged; other fields applied | Contract | §13 |

### 3.2 Published events

| ID | Event | Trigger | Expected | Level | Ref |
|----|-------|---------|----------|-------|-----|
| TC-RPT-EVT-026 | `AuditEvent` on settings change | Admin `PUT /settings` changing a value | One `AuditEvent{orgId, actor=U-ADM, entityType=reporting settings, entityId=org, action=UPDATED, before, after, occurredAt}` | Contract | §5, NFR-07, AC20 |
| TC-RPT-EVT-027 | `AuditEvent` on rebuild start | `POST /rebuild` | One `AuditEvent` with actor and run id | Contract | §5, H4 |
| TC-RPT-EVT-028 | No events from projections | Replay DS-MTTX | Zero `AuditEvent`s and zero domain events published by reporting | Contract | §5 |
| TC-RPT-EVT-029 | No `AuditEvent` on failed write | 403/400 on `PUT /settings` | No event | Contract | §5 |

---

## 4. Non-functional tests

| ID | Title | Setup | Measure | Pass criterion | Ref |
|----|-------|-------|---------|----------------|-----|
| TC-RPT-NFR-001 | Query latency, 2 years / 1,000 services | DS-LARGE, warm DB | p95 of each v1 GET endpoint, range 2 years, `granularity=DAY` and MONTH, with and without filters, 20 concurrent users | p95 < 2 s for every endpoint | NFR-05 |
| TC-RPT-NFR-002 | Indexes present | Schema | Inspect DB | Indexes on `(org_id, declared_at)`, `(org_id, service_id)`, `(org_id, team_id)`; query plans use them | NFR-05 |
| TC-RPT-NFR-003 | Freshness | Paid org | Publish `IncidentDeclared`; poll counts | Visible within 60 s (p99) | §10 Freshness |
| TC-RPT-NFR-004 | Freshness under burst | 5,000 events in 1 min | Lag from event commit to row | ≤ 60 s for 95 % of events; no events lost | §10 Freshness |
| TC-RPT-NFR-005 | Reporting down does not affect incidents | Reporting listeners disabled / DB for `rpt_` unavailable | Declare, ack, resolve incidents | Incident flows succeed with unchanged latency; events retried later and rows catch up | NFR-02 |
| TC-RPT-NFR-006 | Slow reporting queries do not affect incidents | Run NFR-001 load in parallel with incident declaration load | Incident API p95 | Within incident module's own target (NFR-03) | NFR-02 |
| TC-RPT-NFR-007 | No restricted content in read models | DS-RST | Scan all `rpt_` columns for R1 title/summary strings | Zero matches | NFR-08, FR-DEC-07 |
| TC-RPT-NFR-008 | API-level masking | DS-RST | Call drill-down directly (no UI) as U-VWR | Masked as in DRL-002 | NFR-08 |
| TC-RPT-NFR-009 | Retention purge completes | DS-LARGE, retention shortened to 1 year | Purge duration and result | All rows older than cut-off gone; queries keep working during purge | NFR-11 |
| TC-RPT-NFR-010 | Rebuild at scale | DS-LARGE | Rebuild time; dashboard availability | Completes (target recorded); dashboards serve old data throughout; swap atomic | H4, §3.5 |
| TC-RPT-NFR-011 | Accessibility | All tabs | axe-core + keyboard + screen reader | No serious/critical violations; every chart has a table view | NFR-10 |
| TC-RPT-NFR-012 | Mobile layout | 375 px width | Visual check all tabs | Usable, no horizontal scroll | NFR-09 |
| TC-RPT-NFR-013 | Tenant isolation under load | DS-LARGE in two orgs | Random cross-org requests | Zero cross-tenant rows returned | NFR-08 |

---

## 5. Acceptance criteria traceability

| AC | Summary | Test IDs |
|----|---------|----------|
| 1 | Declined in no count or metric | TC-RPT-INC-001, TC-RPT-DUR-016, TC-RPT-SUC-017, TC-RPT-DRL-007, TC-RPT-PRJ-006 |
| 2 | Dismissed triage item never reported | TC-RPT-INC-002 |
| 3 | TTA 6 / TTM 30 / TTR 60 / alert→declared 4 | TC-RPT-DUR-001, TC-RPT-DUR-002 |
| 4 | Re-open: TTR uses latest; excluded while open (`excludedOpen`) | TC-RPT-DUR-009, TC-RPT-DUR-010, TC-RPT-IDM-010 |
| 5 | No mitigated → TTM = TTR | TC-RPT-DUR-004 |
| 6 | Back-dated `mitigated_at` changes TTM | TC-RPT-DUR-008, TC-RPT-PRJ-025 |
| 7 | Teams A and B: once in total, once each | TC-RPT-CNT-002, TC-RPT-SVC-001 |
| 8 | SEV3 → SEV1 shows under SEV1 only | TC-RPT-INC-007, TC-RPT-DUR-025, TC-RPT-IDM-007 |
| 9 | Restricted in counts; masked for non-member; member sees title | TC-RPT-DRL-002, TC-RPT-DRL-003, TC-RPT-DRL-004, TC-RPT-INC-003, TC-RPT-UI-013 |
| 10 | Free plan 403 `PLAN_REQUIRED` everywhere; data captured; shows after upgrade | TC-RPT-AUTH-005, TC-RPT-AUTH-006, TC-RPT-AUTH-007, TC-RPT-AUTH-003, TC-RPT-CNT-008 |
| 11 | First update +14 met, +16/none missed, 5 min ago excluded | TC-RPT-SUC-001..005 |
| 12 | 10 created, 1 abandoned, 6 done → 66.7 %; live never counted | TC-RPT-FUP-001, TC-RPT-FUP-010, TC-RPT-FUF-008 |
| 13 | 40 days → 31–90; past due → overdue | TC-RPT-AGE-002, TC-RPT-AGE-003 |
| 14 | Replay twice leaves read models unchanged | TC-RPT-IDM-001..005 |
| 15 | Past retention disappears everywhere | TC-RPT-RET-001, TC-RPT-RET-002 |
| 16 | Viewer `/responder-load?by=person` → 403 [Later] | TC-RPT-AUTH-008, TC-RPT-LOAD-007 |
| 17 | False alarm out of MTTx and count, +1 false alarms; normal again after re-open | TC-RPT-INC-009, TC-RPT-CNT-005, TC-RPT-CNT-006, TC-RPT-DUR-015, TC-RPT-DUR-029, TC-RPT-PRJ-008 |
| 18 | Manual, no page: TTA = declared − start | TC-RPT-DUR-006, TC-RPT-DUR-007 |
| 19 | Public +5, internal +20 → miss; public metric 5 min | TC-RPT-SUC-006 |
| 20 | Auto baseline 90; manual 100 → MANUAL; audited | TC-RPT-BASE-001, TC-RPT-BASE-002, TC-RPT-BASE-003, TC-RPT-EVT-026 |
| 21 | `teamId=B` counts only for B; none → Unassigned | TC-RPT-FUP-004, TC-RPT-FUP-005, TC-RPT-FUF-010 |
| 22 | Service moved A→B leaves incident under A | TC-RPT-SVC-004, TC-RPT-CNT-004 |
| 23 | Rebuild gives same numbers; old data until swap; 409 on second | TC-RPT-RBD-001, TC-RPT-RBD-003, TC-RPT-RBD-009 (see Gap G-04, TC-RPT-RBD-014) |
| 24 | `exclude_restricted` removes incident and follow-ups everywhere; off restores | TC-RPT-INC-004, TC-RPT-INC-005, TC-RPT-FUP-019, TC-RPT-SUC-027 |
| 25 | 10 due, 2 abandoned, 6 on time → 75 %; "Abandoned: 2" | TC-RPT-FUP-002, TC-RPT-FUP-003, TC-RPT-SUC-011 |

All 25 ACs are covered by at least one test.

---

## 6. Requirement traceability

| Requirement / decision | Test IDs |
|------------------------|----------|
| FR-RPT-01 counts by severity/service/team over time | TC-RPT-CNT-001..016, TC-RPT-BKT-001..014, TC-RPT-UI-003 |
| FR-RPT-02 MTTA/MTTM/MTTR trends with filters | TC-RPT-DUR-001..030, TC-RPT-FLT-001..003, TC-RPT-UI-004 |
| FR-RPT-03 follow-up completion and ageing | TC-RPT-FUP-001..022, TC-RPT-AGE-001..012, TC-RPT-UI-005 |
| FR-ACT-06 (reporting half) per team | TC-RPT-FUP-004..007, TC-RPT-AGE-004 |
| FR-RPT-04 [Later] | TC-RPT-FAC-001..007, TC-RPT-CAP-005, TC-RPT-CAP-010 |
| FR-RPT-05 [Later] | TC-RPT-LOAD-001..010, TC-RPT-CAP-001..004, TC-RPT-AUTH-004, TC-RPT-AUTH-008 |
| FR-DOC-04 key timestamps | TC-RPT-PRJ-010, TC-RPT-PRJ-025, TC-RPT-PRJ-026, TC-RPT-EVT-007 |
| FR-DOC-02 back-dated edits | TC-RPT-DUR-008, TC-RPT-DUR-026 |
| FR-DEC-02 triage not counted | TC-RPT-INC-002 |
| FR-DEC-07 / NFR-08 restricted | TC-RPT-DRL-001..013, TC-RPT-PRJ-019, TC-RPT-NFR-007, TC-RPT-NFR-008 |
| FR-PPL-02 default IC | TC-RPT-PRJ-012, TC-RPT-SUC-010 |
| FR-COM-02 overdue | TC-RPT-PRJ-017, TC-RPT-SUC-007 |
| FR-DOC-07 PIR due | TC-RPT-SUC-008, TC-RPT-PHS-004 |
| §10 success metrics | TC-RPT-SUC-001..028, TC-RPT-BASE-001..017, TC-RPT-UI-001 |
| §11.1 Paid-only dashboards | TC-RPT-AUTH-001..014, TC-RPT-ISO-006 |
| G4 / G6 leadership visibility | TC-RPT-AUTH-001 (Viewer access), TC-RPT-UI-001..007 |
| NFR-02 | TC-RPT-PRJ-024, TC-RPT-NFR-005, TC-RPT-NFR-006 |
| NFR-05 | TC-RPT-NFR-001, TC-RPT-NFR-002 |
| NFR-07 audit | TC-RPT-EVT-026..029 |
| NFR-09 / NFR-10 | TC-RPT-UI-011, TC-RPT-UI-012, TC-RPT-NFR-011, TC-RPT-NFR-012 |
| NFR-11 retention | TC-RPT-RET-001..008, TC-RPT-NFR-009 |
| C3 false alarm | TC-RPT-PRJ-007, -008, -022, -030, TC-RPT-INC-009, TC-RPT-CNT-005, -006, TC-RPT-SUC-013 |
| C7 acknowledged | TC-RPT-DUR-006, TC-RPT-DUR-007 |
| E10 first update | TC-RPT-PRJ-014, -015, -021, TC-RPT-SUC-006, TC-RPT-UI-002 |
| H1 baseline | TC-RPT-BASE-001..017, TC-RPT-UI-006, TC-RPT-UI-007 |
| H2 follow-up team | TC-RPT-FUF-001, -003, -010, TC-RPT-FUP-004..007 |
| H3 team snapshot | TC-RPT-SVC-001..010, TC-RPT-CNT-004, TC-RPT-FLT-014, TC-RPT-RBD-006..008 |
| H4 rebuild | TC-RPT-RBD-001..018, TC-RPT-NFR-010 |
| H5 exclude restricted | TC-RPT-INC-003..005, TC-RPT-FUP-019, TC-RPT-SUC-027, TC-RPT-BASE-016, TC-RPT-DRL-010, TC-RPT-SET-002, -003 |
| H6 abandoned | TC-RPT-FUP-003, -013, -014, TC-RPT-UI-005 |
| §11 phasing | TC-RPT-PHS-001..004 |
| §3.2 idempotency | TC-RPT-IDM-001..012 |
| Tenant isolation | TC-RPT-ISO-001..007, TC-RPT-NFR-013 |

---

## 7. Gaps, ambiguities and assumptions

| ID | Gap / ambiguity | Spec ref | Tests affected | Suggested resolution |
|----|-----------------|----------|----------------|----------------------|
| G-01 | One row-level `last_event_at` guards all fields: a late event of a different kind (e.g. first severity change) older than the latest timeline event is dropped; equal timestamps are undefined. | §3.2 | IDM-008, IDM-009 | Guard per field group, or de-duplicate by `eventId` |
| G-02 | Counters (`overdue_update_count`, `reopen_count`) are not idempotent with a timestamp guard: replaying the same event (equal `occurredAt`) would increment again, contradicting AC14. | §3.1, §3.2, AC14 | IDM-002, IDM-003 | Store processed `eventId`s for counter events |
| G-03 | Retention: which timestamp is compared (declared, resolved, closed?), inclusivity at cut-off, and handling of late events for purged incidents are unspecified. | §3.2 | RET-006, RET-007 | Define cut-off field and late-event drop rule |
| G-04 | AC23 (truncate + rebuild gives same numbers) conflicts with §3.5 fallback to current owner when incident keeps no team snapshot and a reorg happened. | §3.5, AC23, H3 | RBD-014 | Require `incident` to keep the snapshot, or relax AC23 |
| G-05 | Events that arrive before their creating event (`IncidentDeclared`, `PageTriggered`) — create placeholder row or retry? | §3.2 | PRJ-023, CAP-006 | Specify upsert of partial rows |
| G-06 | `rpt_followup_fact.restricted` back-fill when the follow-up is projected before the incident fact. | §3.1 | FUF-011 | Join at query time or back-fill on `IncidentDeclared` |
| G-07 | `RebuildStatus` values, failure handling, cancellation, and run-id 404 not defined. | §3.5, §4 | RBD-011, RBD-012 | Define status enum and failure semantics |
| G-08 | Behaviour when `catalog.api` is unavailable during snapshot. | §3.1 | SVC-005 | Retry; never write null team silently |
| G-09 | Incident with no affected service, and service with no owning team: presence in service/team breakdowns ("No service"/"No team" buckets?). | §3.3 | SVC-006, CNT-013 | Add explicit buckets |
| G-10 | Service removed then re-added: new snapshot or old one? | §3.1, H3 | SVC-007 | State rule |
| G-11 | Snapshot is read at listener processing time, not event time; event carries no owner. | §3.1, H3 | SVC-009 | Add owning team to `IncidentDeclared` / `AffectedServicesChanged` |
| G-12 | `cadence_applies` when cadence is later turned off (latest value vs ever applied). | §3.1 | PRJ-028, SUC-026 | Define |
| G-13 | Settings validation: MANUAL without value, zero/negative baseline, read-only `autoBaseline`, baseline window boundary, empty current period result, audit on no-op PUT. | §3.1, §4 | BASE-009/010/012/014/017, SET-008 | Specify validation and responses |
| G-14 | Follow-up status reversals (done → in progress, abandoned → todo): clear `done_at`/`abandoned_at`? | §3.1 | FUF-012 | Define |
| G-15 | `created_at` of a converted live action (conversion vs original creation); event has no createdAt. | §3.1, §6 | FUF-013 | Add field to event |
| G-16 | Follow-ups of declined or false-alarm incidents: included in follow-up rates? | §3.3 | INC-010, FUP-020 | Define |
| G-17 | `excludedOpen` semantics for TTA/TTM (only defined for TTR); first internal update before declaration. | §3.4, §4 | DUR-018, SUC-028 | Define per metric |
| G-18 | Median for even n, rounding, and JSON unit/format for durations (ISO-8601 duration vs seconds) and percents. | §3.4, §4 | DUR-022/023, BASE-013, FUP-022 | Fix in API contract |
| G-19 | "Top-2 severities by default": what overrides the default (severity filter?); org with < 2 severities. | §3.4, §3.3 | SUC-023, INC-012 | Define |
| G-20 | Labels for deleted severities/teams; drill-down key for false-alarm series. | §3.3, §7 | INC-013, CNT-015, DRL-013 | Define |
| G-21 | Week start (ISO Monday?) and `bucketStart` serialization in non-UTC tz. | §3.3, §4 | CNT-007, BKT-012, BKT-014 | Define |
| G-22 | No validation rules or `ApiError` codes for bad params (inverted/huge/missing range, bad tz/granularity/groupBy/metric); `from`/`to` inclusivity; AND/OR filter semantics; plan-vs-role check order; 401 handling. | §7, common | CNT-009/010, BKT-005/006/013, FLT-003/006..012, AUTH-009/012 | Add validation table with codes (e.g. `VALIDATION_FAILED`) |
| G-23 | Follow-up endpoints with `granularity=DAY`; ageing ignoring `from`/`to`; how to filter "Unassigned". | §3.4, §7 | BKT-007, AGE-011, FLT-013 | Define |
| G-24 | `dueDate` is a date but compared with instants (`done_at ≤ due_at`, overdue); age-in-days rounding. | §3.4 | FUP-018, AGE-007, AGE-009 | Due = end of day in org tz; floor days |
| G-25 | `PirPublished.withinDue` is consumed but the metric uses timestamps; which wins if they disagree? | §3.4, §6 | SUC-025 | Use one source |
| G-26 | PIR republished with changed factor tags: replace or add? | §3.1 [Later] | CAP-010 | Replace |
| G-27 | Responder load: multiple sessions per user, team attribution of user-targeted pages, re-opened incidents. | §3.1, §3.4 [Later] | CAP-008, LOAD-008..010 | Define before Later |
| G-28 | Event list mismatch with common §3.8: catalog lists reporting as consumer of `PlanChanged`, `UserCreated`, `UserAnonymised`, `OrgRoleChanged`, `SeatlessParticipationRecorded`, `ServiceCreated`/`ServiceUpdated` (none in spec §6); `PublicUpdatePublished` catalog row does not list reporting. | §6, common §3.8 | EVT-001..022 | Reconcile both specs |
| G-29 | Default timezone: §3.3 says UTC; §13 says org timezone with UTC fallback. Tests follow §13. | §3.3, §13 | BKT-003, BKT-004 | Fix §3.3 |
| G-30 | `UserAnonymised` (B4): `rpt_` rows hold user ids (`owner_user_id`, `acknowledged_by`, `user_id`); no rule for anonymisation. | §3.1 | — | Decide whether ids are kept |
| G-31 | REST path for `DECLARED_TO_FIRST_PUBLIC_UPDATE` not listed (response-times or success-metrics?). | §4, §7 | SUC-006, UI-002 | Name the endpoint |
| G-32 | MVP/Later endpoints not exposed: 404 vs 403 not specified. | §11 | PHS-002, FAC-005 | Define |
| G-33 | TTM after a re-open (new mitigation) — whether latest or first mitigation is used is not stated (timeline decides). | §3.4 | DUR-009 | Confirm with timeline spec |
| G-34 | Freshness target (1 min) has no percentile; rebuild duration target missing. | §10 | NFR-003, NFR-010 | Set targets |

**Assumptions used in tests** (labelled "Assumption:" in rows): ISO weeks starting Monday; `from` inclusive / `to` exclusive; filters OR within a dimension and AND across; even-n median = mean of middle two; percents to one decimal; validation failures → 400 `ApiError` from `ValidationException`; role failures → 403 `ApiError` from `ForbiddenException`; empty denominators → `percent = null`; `excludedInvalid` for any negative duration; Free-plan check before role check.
