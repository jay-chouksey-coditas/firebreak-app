# firebreak-reporting — Module Spec

**Module:** `firebreak-reporting` (`com.firebreak.reporting`)
**Source:** `requirement.md` v0.3 (§5.7, §10, §11.1), `backend/firebreak-common/specs.md` (cross-module contracts)
**Status:** Draft

---

## 1. Purpose and scope

Reporting gives the Reliability Lead and leadership a view of incident trends: how many incidents, how fast they are handled, and whether follow-up work gets done (G6, G4). It owns **only read models** built from other modules' events and never writes another module's data (common §3.1).

**In scope**

- Incident counts by severity, service and team over time (FR-RPT-01).
- MTTA / MTTM / MTTR trends with filters (FR-RPT-02).
- Follow-up completion rate and ageing, per team (FR-RPT-03, FR-ACT-06 reporting part).
- The §10 success metrics Firebreak can measure from its own data (see §3.4).
- Later: recurring contributing factors (FR-RPT-04) and responder load (FR-RPT-05).
- Plan gating: dashboards are a Paid-plan feature (§11.1).

**Out of scope**

- Per-incident TTA/TTM/TTR and key timestamps: owned by `timeline` (FR-DOC-04, common §3.1). Reporting only aggregates them.
- Overdue follow-up reminders and escalations (FR-ACT-06 first half): `actions`.
- Responder fatigue prompts during a live incident (FR-PPL-08): `people`.
- Responder satisfaction survey (§10): no requirement defines a survey, so it is not measured.
- Collecting metrics, logs or traces (non-goal §2.2).

---

## 2. Requirements covered

| ID | Summary | Pri | Phase |
|----|---------|-----|-------|
| FR-RPT-01 | Incident counts by severity, service, team over time | S | v1 |
| FR-RPT-02 | MTTA, MTTM, MTTR trends, filterable by severity/service/team | S | v1 |
| FR-RPT-03 | Follow-up completion rate and ageing | S | v1 |
| FR-ACT-06 | Follow-up completion rate **per team** (reporting half only) | S | v1 |
| FR-RPT-04 | Recurring contributing factors / tags | C | Later |
| FR-RPT-05 | Responder load: pages and hours per person/team | C | Later |
| FR-DOC-04 | Uses detected/declared/acknowledged/mitigated/resolved timestamps | M | MVP (capture) |
| FR-DEC-07, NFR-08 | Restricted incidents: access enforced at API level | M | v1 |
| §10 | In-product success metrics (§3.4) | — | v1 |
| §11.1 | Reporting dashboards on Paid plan only | — | v1 |
| G6 | Leadership visibility into trends | — | v1 |

---

## 3. Domain model

All tables are read models, prefixed `rpt_`, keyed by `org_id` (tenant isolation). Rows hold ids, timestamps and flags only — no titles or free text — so restricted content is never copied (FR-DEC-07). Names and titles are fetched from the owning module at query time.

### 3.1 Read-model tables

**`rpt_incident_fact`** — one row per incident.

| Field | Type | Source event |
|-------|------|--------------|
| `org_id`, `incident_id` | uuid | `IncidentDeclared` |
| `severity_id` | uuid | current severity; `IncidentDeclared`, `IncidentSeverityChanged` |
| `state` | enum | `IncidentStateChanged` |
| `restricted` | bool | `IncidentDeclared`, `IncidentVisibilityChanged` |
| `detection_source` | `ALERT` / `MANUAL` | `IncidentDeclared` |
| `declined` | bool | `IncidentStateChanged` to Declined |
| `false_alarm` | bool | `falseAlarm` on the latest `IncidentStateChanged` to Resolved; cleared on re-open (decision C3) |
| `detected_at`, `declared_at`, `acknowledged_at`, `mitigated_at`, `resolved_at`, `closed_at` | timestamp, nullable | `KeyTimestampsUpdated` (timeline); `closed_at` from `IncidentStateChanged` |
| `reopen_count` | int | `IncidentStateChanged` Resolved → reopened |
| `first_ic_assigned_at` | timestamp | first `RoleAssigned` with the IC role |
| `first_internal_update_at` | timestamp | first `StatusUpdatePublished` (internal audience). This is the "first stakeholder update" (decision E10). |
| `first_public_update_at` | timestamp | first `PublicUpdatePublished` (statuspage); reported as its own metric, never as the first stakeholder update (E10) |
| `cadence_applies` | bool | `UpdateCadenceChanged` (`intervalMinutes != null`) |
| `overdue_update_count` | int | `UpdateOverdue` |
| `pir_due_at`, `pir_published_at` | timestamp | `PirCreated`, `PirPublished` |
| `last_event_at` | timestamp | idempotency guard |

**`rpt_incident_service`** — current affected services of each incident.

| Field | Notes |
|-------|-------|
| `org_id`, `incident_id`, `service_id` | from `IncidentDeclared`, `AffectedServicesChanged` |
| `team_id` | owning team of the service **at incident time**: read from `catalog.api` when the service is added and never updated afterwards (snapshot, decision H3) |
| `team_from_current` | bool, default false; true only when a rebuild had to use the current owner (§3.5) |

**`rpt_followup_fact`** — one row per follow-up action (`kind = FOLLOW_UP`; live actions ignored).

| Field | Notes |
|-------|-------|
| `org_id`, `action_id`, `incident_id` | `ActionCreated` (kind FOLLOW_UP) or `ActionConvertedToFollowUp` |
| `owner_user_id` | nullable; `ActionCreated`, `ActionUpdated` |
| `team_id` | uuid, nullable; the follow-up's own `teamId` from `ActionCreated` / `ActionConvertedToFollowUp` / `ActionUpdated` (set at creation, defaulting to the owner's main team; decision H2). Null = "Unassigned". |
| `priority`, `due_at` | `ActionCreated`, `ActionUpdated` |
| `status` | todo / in progress / done / abandoned (FR-ACT-01); `ActionStatusChanged` |
| `created_at`, `done_at`, `abandoned_at` | timestamps |
| `restricted` | copied from the incident fact; updated on `IncidentVisibilityChanged` |

**`rpt_page_fact`** (captured from MVP, shown Later) — `org_id, page_id, incident_id, target_kind (USER/TEAM/SERVICE), target_user_id, target_team_id, sent_at, acknowledged_at, acknowledged_by`. From `PageTriggered` (target), `PageDispatched` (`sent_at`), `PageAcknowledged`.

**`rpt_participation`** (captured from MVP, shown Later) — `org_id, incident_id, user_id, joined_at, left_at`. From `ParticipantJoined`, `ParticipantLeft` (FR-PPL-06).

**`rpt_contributing_factor`** (Later) — `org_id, incident_id, factor, published_at`. From `PirPublished`.

**`rpt_org_settings`** — one row per org; reporting's own org config (common §3.1), edited by Admins (v1).

| Field | Notes |
|-------|-------|
| `org_id` | |
| `exclude_restricted` | bool, default `false`. When true, restricted incidents (and their follow-ups) are left out of every aggregate number (decision H5). |
| `mttr_baseline_source` | `AUTO` (default) / `MANUAL` (decision H1) |
| `mttr_baseline_manual` | duration, nullable; entered by an Admin, used when source is `MANUAL` |
| `mttr_baseline_auto` | duration, nullable; median TTR of top-2-severity incidents declared in the org's first 30 days in Firebreak (from the org's `createdAt` in `admin.api`). Computed once when day 30 has passed; null if no such incident resolved. |
| `updated_at`, `updated_by` | |

### 3.2 Invariants

- Projections are idempotent: each row keeps `last_event_at`; an event older than it does not overwrite newer values. Inserts are upserts on the natural key. *Design decision:* no separate processed-event table — rationale: upsert + timestamp is enough; `DomainEvent.eventId()` (common §2) is available if stricter de-duplication is needed.
- Durations are wall-clock, computed at query time from stored timestamps. A negative duration (bad back-dated entry) is excluded and counted in `excludedInvalid`.
- Retention (NFR-11): reporting applies the org's incident-data retention (`admin.api.OrgSettingsQuery.retention()`, re-read on `RetentionPolicyChanged`) to its own rows with the same cut-off as the owning modules. Incident publishes no delete event.

### 3.3 Which incidents count

| Rule | Decision |
|------|----------|
| Triage items never promoted (FR-DEC-02) | Not counted — they are not incidents. |
| Declined (§4) | Excluded from all metrics. |
| Resolved as false alarm (decision C3) | Excluded from MTTA / MTTM / MTTR and from the incident count; counted separately as "False alarms" (own count series and KPI). Other §10 process metrics still include them. If re-opened, the flag is cleared until the next resolution. |
| Restricted incidents (FR-DEC-07) | Included in all aggregate numbers by default; an Admin can set `exclude_restricted` to leave them (and their follow-ups) out of every aggregate (decision H5), because small counts can reveal that a security incident happened. Drill-down lists show them only to users with `IncidentAccess.canView`; others see "Restricted incident" with no id or title. Rationale: leadership numbers stay complete (G6) while content stays private (NFR-08). |
| Re-opened incidents (§4) | Counted once. TTR uses the **latest** resolution; while re-opened the incident is excluded from TTR until resolved again. *Design decision* — rationale: the incident was not over for customers until the final resolution. |
| Severity | Current (latest) severity. Configured severities (FR-DEC-03) are shown by name and rank from `incident.api` at query time. |
| "SEV1/2" in §10 | The org's two highest-ranked severities. *Design decision* — rationale: severities are configurable, so fixed names cannot be assumed. |
| Service / team breakdown | An incident with several affected services counts once per service and once per distinct owning team; breakdown totals can exceed the overall total (UI says so). |
| Team attribution (incidents) | Owning team of each service at incident time, snapshotted when the service was added to the incident (decision H3). A later reorg does not rewrite history. |
| Team attribution (follow-ups) | The follow-up's own `teamId` (decision H2), not the owner's current teams and not the incident's service teams. Each follow-up counts for exactly one team (or "Unassigned"). |
| Time bucket | By `declared_at`, in the timezone given by the request (default UTC). |

### 3.4 Metric definitions

`start = detected_at if present, else declared_at`. All duration metrics show **mean** (FR-RPT-02 "MTTx") and **median** (§10 targets are medians), plus sample size `n`. *Design decision:* both mean and median — rationale: the requirement names means, §10 targets medians.

| Metric | Formula | Incidents included | Filters | Granularity |
|--------|---------|--------------------|---------|-------------|
| Incident count (FR-RPT-01) | count of incidents | declared, not declined, not false alarm | severity, service, team; group by severity/service/team | day / week / month |
| False alarms (C3) | count of incidents with `false_alarm = true` | declared, resolved as false alarm | same | same |
| TTA → MTTA (FR-RPT-02) | `acknowledged_at − start`. `acknowledged_at` is timeline's first human acknowledgement: a manual declaration counts; for an alert, the earlier of first page ack or promotion (decision C7) | has `acknowledged_at`; not false alarm | severity, service, team | day / week / month |
| TTM → MTTM | `mitigated_at − start`; if never mitigated but resolved, use `resolved_at` | has `mitigated_at` or `resolved_at`; not false alarm | same | same |
| TTR → MTTR | `resolved_at (latest) − start` | currently resolved or closed; not false alarm | same | same |
| MTTR vs. baseline (§10 "20% reduction", H1) | `(median TTR in period − baseline) / baseline`, as a % change; target −20% | top-2 severities, resolved/closed, not false alarm | period only | month |
| Alert → declared (§10) | `declared_at − detected_at`, median | `detection_source = ALERT` | same | same |
| Declared → IC assigned (§10) | `first_ic_assigned_at − declared_at`, median | has IC assignment | same | same |
| First update ≤ 15 min (§10) | % with `first_internal_update_at − declared_at ≤ 15 min`. Internal updates only; a public update never counts (decision E10) | top-2 severities by default; incidents declared < 15 min ago excluded; no update after 15 min = miss | same | same |
| Declared → first public update (E10) | `first_public_update_at − declared_at`, median; shown on its own, no §10 target | has `first_public_update_at` | same | same |
| Cadence adherence (§10) | % with `overdue_update_count = 0` | resolved/closed and `cadence_applies` | same | same |
| PIR within SLA (§10) | % with `pir_published_at ≤ pir_due_at` | has `pir_due_at` and (published or due date passed); top-2 severities by default | same | same |
| Follow-up completion rate (FR-RPT-03) | `done / (all − abandoned)` | follow-ups created in bucket (bucket by `created_at`) | severity, service, team (follow-up's own `teamId`, H2) | week / month |
| Follow-ups by due date (§10, FR-RPT-03) | % with `done_at ≤ due_at` | has `due_at`, due date in bucket and passed, not abandoned (bucket by `due_at`) | same | week / month |
| Abandoned follow-ups (H6) | count of follow-ups abandoned; left out of both rates above and shown next to them | follow-ups created in bucket | same | week / month |
| Follow-up ageing (FR-RPT-03) | open follow-ups (todo / in progress) by age band 0–7, 8–30, 31–90, > 90 days since `created_at`; plus overdue count and oldest age | open now (snapshot, no time series) | same | none |
| Recurring factors (FR-RPT-04, Later) | incidents per contributing factor; trend per factor | PIR published | severity, service, team | month |
| Pages per person/team (FR-RPT-05, Later) | count of dispatched pages (`PageDispatched`) by target | all pages | team, person | week / month |
| Responder hours (FR-RPT-05, Later) | sum of `(left_at or resolved_at or now) − joined_at` per person/team | all participation | team, person | week / month |

**MTTR baseline (decision H1):** the org's first 30 days in Firebreak (`mttr_baseline_auto`), or a baseline an Admin enters by hand (`mttr_baseline_manual`), which then wins. With no baseline yet, the KPI shows "No baseline yet" and the plain MTTR trend.

### 3.5 Rebuild job (v1, decision H4)

An Admin-triggered (or operator-triggered) job rebuilds one org's `rpt_` tables from scratch, for repair after a bug or lost events. It reads each owner's bulk-read API page by page (cursor, ~500 rows), writes into shadow tables, then swaps them in one transaction so dashboards never show a half-built state. Live listeners keep running; events newer than the rebuild start are re-applied after the swap (the `last_event_at` guard keeps this idempotent).

Bulk-read APIs reporting needs (each in the owner's `api`, signature `page(OrgId org, Optional<String> cursor, int size)`, to be added by the owner specs):

| Owner | API | Gives |
|-------|-----|-------|
| `incident` | `IncidentBulkQuery.page` | incident id, current severity, state, `restricted`, detection source, declined, `falseAlarm`, reopen count, `closedAt`, affected services with the owning-team snapshot if incident keeps one |
| `timeline` | `KeyTimestampQueries.page` | key timestamps per incident |
| `people` | `PeopleBulkQuery.page` | first IC assignment, pages (target, sent, acked), participation |
| `comms` | `CommsBulkQuery.page` | first internal update, `cadenceApplies`, overdue count |
| `statuspage` | `PublicUpdateBulkQuery.page` | first public update per incident |
| `actions` | `ActionQuery.allFollowUpsForRebuild` | follow-ups with `teamId`, owner, priority, due, status, created/done/abandoned times |
| `pir` | `PirQuery.page` | `dueAt`, `publishedAt`, factor tags |

Team snapshots (H3): the rebuild keeps existing `rpt_incident_service.team_id` values; only rows that are missing are filled, from incident's snapshot or, if none, from the current `catalog.api` owner (flagged `team_from_current = true`).

---

## 4. Module API

`com.firebreak.reporting.api` — used by reporting's own REST layer and the public API (§6). No SPIs (reporting needs no external system).

```java
public record ReportFilter(OrgId org, Instant from, Instant to, Granularity granularity, ZoneId zone,
                           Set<UUID> severityIds, Set<ServiceId> serviceIds, Set<TeamId> teamIds) {}
public enum Granularity { DAY, WEEK, MONTH }
public enum CountGroupBy { SEVERITY, SERVICE, TEAM }
public enum DurationMetric { TTA, TTM, TTR, ALERT_TO_DECLARED, DECLARED_TO_IC, DECLARED_TO_FIRST_PUBLIC_UPDATE }
public record ReportingSettings(boolean excludeRestricted, BaselineSource baselineSource,
                                Duration manualBaseline, Duration autoBaseline) {}  // H1, H5
public enum BaselineSource { AUTO, MANUAL }
public record MttrBaseline(Duration baseline, BaselineSource source, Duration currentMedian, double percentChange) {}

public record CountSeries(CountGroupBy groupBy, List<CountPoint> points) {}       // bucketStart, key, count
public record DurationSeries(DurationMetric metric, List<DurationPoint> points) {} // bucketStart, mean, median, n, excludedOpen, excludedInvalid
public record RateSeries(String metric, List<RatePoint> points) {}                // bucketStart, numerator, denominator, percent
public record FollowUpAgeing(List<AgeBand> bands, long overdue, Duration oldest, List<TeamAgeing> byTeam) {}
public record IncidentRef(IncidentId id, boolean visible) {}                      // visible=false → masked row

public interface ReportingQueries {
    CountSeries incidentCounts(ReportFilter f, CountGroupBy groupBy);
    List<DurationSeries> responseTimes(ReportFilter f, Set<DurationMetric> metrics);
    List<RateSeries> successMetrics(ReportFilter f);           // first update, cadence, PIR SLA, follow-ups on time
    List<RateSeries> followUpCompletion(ReportFilter f, boolean byTeam);
    FollowUpAgeing followUpAgeing(ReportFilter f);
    List<IncidentRef> drillDown(ReportFilter f, Instant bucketStart, String key, UserId viewer);
    CountSeries falseAlarms(ReportFilter f);                    // C3
    CountSeries abandonedFollowUps(ReportFilter f);            // H6
    Optional<MttrBaseline> mttrVsBaseline(ReportFilter f);     // H1
    // Later: contributingFactors(ReportFilter), responderLoad(ReportFilter, boolean perPerson)
}

public interface ReportingSettingsService {                     // v1; Admin only for writes
    ReportingSettings get(OrgId org);
    ReportingSettings update(OrgId org, ReportingSettings settings);
}

public interface ReportingRebuild {                             // v1, §3.5
    RebuildRunId start(OrgId org);
    RebuildStatus status(RebuildRunId run);
}
```

Every `ReportingQueries` method first checks the plan (`admin.api`, §11.1) and the caller's org role, and throws `ForbiddenException` with code `PLAN_REQUIRED` on the Free plan.

---

## 5. Events published

None. Reporting is a sink; it changes no product state. Read-model rows publish no `AuditEvent` because they are not user changes. The only exceptions are Admin actions: a change to `rpt_org_settings` (H1, H5) and starting a rebuild (H4) each publish an `AuditEvent` (common, NFR-07).

---

## 6. Events consumed

Event names and fields below match the owning modules' specs (common §3.8).

| Event | Owner | Fields reporting needs | Used for |
|-------|-------|------------------------|----------|
| `IncidentDeclared` | incident | incidentId, severityId, visibility, affectedServiceIds, source (`ALERT_TRIAGE` → alert, else manual), declaredAt | incident fact, services |
| `IncidentStateChanged` | incident | from, to, reopened, `falseAlarm` (on Resolved), occurredAt | state, declined, false alarm (C3), closed, reopen count |
| `IncidentSeverityChanged` | incident | toSeverityId | current severity |
| `AffectedServicesChanged` | incident | added / removed serviceIds | service + team rows |
| `IncidentVisibilityChanged` | incident | from, to | masking |
| `RetentionPolicyChanged` | admin | incidentDataRetention | retention purge of own rows (NFR-11) |
| `KeyTimestampsUpdated` | timeline | detectedAt, declaredAt, acknowledgedAt, mitigatedAt, resolvedAt (all current values, incl. corrections) | TTA/TTM/TTR (FR-DOC-04) |
| `RoleAssigned` | people | roleKey (IC identifiable), userId, kind, occurredAt — **also for the default IC at declaration** (`kind = DEFAULT_DECLARER`, FR-PPL-02) | declared → IC |
| `PageTriggered` | people | pageId, targetType, targetId | responder load target (Later) |
| `PageDispatched` | people | pageId, occurredAt | responder load (Later) |
| `PageAcknowledged` | people | pageId, acknowledgedBy, ackAt | responder load (Later) |
| `ParticipantJoined`, `ParticipantLeft` | people | userId, occurredAt | responder hours (Later) |
| `StatusUpdatePublished` | comms | audience, publishedAt, firstStakeholderUpdate | first update (internal only, E10) |
| `PublicUpdatePublished` | statuspage | incidentId, publishedAt | first public update (E10) |
| `UpdateCadenceChanged` | comms | intervalMinutes?, status | `cadence_applies` |
| `UpdateOverdue` | comms | incidentId, dueAt | cadence adherence (FR-COM-02) |
| `ActionCreated` | actions | actionId, kind (live/follow-up), ownerId, teamId, priority, dueDate, occurredAt | follow-up fact |
| `ActionConvertedToFollowUp` | actions | actionId, ownerId, teamId, priority, dueDate | follow-up fact (live → follow-up) |
| `ActionUpdated` | actions | changed ownerId / teamId / dueDate / priority | follow-up fact (team per H2) |
| `ActionStatusChanged` | actions | to, completedAt, occurredAt | completion, ageing |
| `PirCreated` | pir | incidentId, dueAt (FR-DOC-07) | PIR within SLA |
| `PirPublished` | pir | publishedAt, factorTags, withinDue | PIR SLA, recurring factors |

All listeners use `@ApplicationModuleListener` (async, after commit, common §3.3).

---

## 7. REST API

Base `/api/v1/reports`. Query params on every query endpoint: `from`, `to`, `granularity`, `tz`, `severityId[]`, `serviceId[]`, `teamId[]`. All are `GET` except the Admin settings and rebuild calls. Paid plan required; Free plan returns 403 `ApiError{code:"PLAN_REQUIRED"}`.

| Method | Path | Returns | Role |
|--------|------|---------|------|
| GET | `/incidents/counts?groupBy=severity\|service\|team` | `CountSeries` | Viewer+ |
| GET | `/incidents/response-times?metric=TTA,TTM,TTR` | `DurationSeries[]` | Viewer+ |
| GET | `/success-metrics` | `RateSeries[]` + alert→declared and declared→IC `DurationSeries` | Viewer+ |
| GET | `/follow-ups/completion?byTeam=true` | `RateSeries[]` | Viewer+ |
| GET | `/follow-ups/ageing` | `FollowUpAgeing` | Viewer+ |
| GET | `/incidents?bucket=…&key=…` | `IncidentRef[]` with titles for visible ones (drill-down) | Viewer+ (restricted masked) |
| GET | `/incidents/false-alarms` | `CountSeries` (C3) | Viewer+ |
| GET | `/follow-ups/abandoned` | `CountSeries` (H6) | Viewer+ |
| GET | `/mttr-baseline` | `MttrBaseline` or `204` when none (H1) | Viewer+ |
| GET / PUT | `/settings` | `ReportingSettings` (`excludeRestricted`, baseline source and manual value; H1, H5) | GET Viewer+, PUT Admin |
| POST | `/rebuild` · GET `/rebuild/{runId}` | start / check a rebuild (H4, §3.5); `409` if one is already running | Admin |
| GET | `/contributing-factors` (Later) | factor counts and trend | Viewer+ |
| GET | `/responder-load?by=team` (Later) | pages and hours per team | Viewer+ |
| GET | `/responder-load?by=person` (Later) | pages and hours per person | Admin, Responder |

*Design decision:* Viewers can read dashboards — rationale: leadership are usually free Viewers (§11.1) and G6 targets them. *Design decision:* per-person load is not shown to Viewers — rationale: it is a burnout signal (FR-RPT-05), not a leadership ranking of individuals.

---

## 8. Frontend

`frontend/apps/web/src/features/reporting/` replaces the placeholder `ReportingPage`.

| Page / tab | Content |
|------------|---------|
| Shared filter bar | Date range, granularity, severity, service, team. Kept in the URL so views can be shared. |
| Overview | KPI tiles for the §10 metrics (median alert→declared, median declared→IC, first internal update ≤ 15 min %, cadence adherence %, PIR within SLA %, follow-ups by due date %) with the §10 target shown next to each; MTTR (top-2 severities) trend with "vs. baseline" % and the baseline's source (first 30 days / entered by admin) (H1); a separate tile "Median declared → first public update" (E10). A note says "Restricted incidents excluded" when the org setting is on (H5). |
| Incidents | Stacked bar of counts over time by severity; tables of counts by service and by team (owning team at incident time, H3); separate "False alarms" count (C3). Click → drill-down list linking to incident pages. |
| Response times | Line chart of MTTA / MTTM / MTTR (mean and median toggle) with `n` per point; note on excluded open incidents and false alarms. |
| Follow-ups | Completion rate and on-time rate over time; abandoned count shown next to them, not in the rates (H6); ageing bar by band; per-team table by the follow-up's own team (completion %, abandoned, overdue, oldest; H2). |
| Settings (Admin, v1) | `ReportingSettings`: "Exclude restricted incidents from reports" toggle; MTTR baseline (automatic first 30 days, or enter by hand); "Rebuild reporting data" button with progress. |
| Contributing factors (Later) | Top factors table and trend. |
| Responder load (Later) | Pages and hours per team; per person for Admin/Responder. |
| Free plan | Upgrade prompt instead of charts (`PLAN_REQUIRED`). |

Every chart has a data-table alternative (NFR-10). Layout works on phone width (NFR-09). Types for responses live in the feature folder; shared ids come from `@firebreak/shared`.

---

## 9. Dependencies

| Module | Why |
|--------|-----|
| common | ids, `DomainEvent`, `RequestContext`, errors, `Clock` |
| admin | plan check (Paid), org role of caller, team names, org `createdAt` (baseline window, H1) |
| catalog | service → owning team at event time, service names for filters |
| incident | events; severity definitions and rank; `IncidentAccess.canView`; incident titles for drill-down; `IncidentBulkQuery` (rebuild) |
| people | events; IC role key; `PeopleBulkQuery` (rebuild) |
| comms | events; `CommsBulkQuery` (rebuild) |
| statuspage | `PublicUpdatePublished` (first public update, E10); `PublicUpdateBulkQuery` (rebuild) |
| actions | events; `ActionQuery.allFollowUpsForRebuild` (rebuild) |
| timeline | `KeyTimestampsUpdated`; `KeyTimestampQueries.page` (rebuild) |
| pir | events; `PirQuery.page` (rebuild) |

Not used: `context` (no metric needs it), `integrations`, `app` (not allowed, common §3.2).

---

## 10. Non-functional requirements

| ID | How it applies |
|----|----------------|
| NFR-05 | Queries over two years of data for an org with 1,000 services return in < 2 s (p95). *Design decision* target — rationale: matches the NFR-03 page-load target. Indexes on `(org_id, declared_at)`, `(org_id, service_id)`, `(org_id, team_id)`. |
| NFR-08, FR-DEC-07 | Restricted incidents masked in drill-down at the API level; no titles stored in read models. |
| NFR-11 | Rows purged by the org retention policy, same cut-off as the owning modules (§3.2). |
| NFR-10 / NFR-09 | Accessible charts with table views; mobile layout. |
| Freshness | Eventually consistent; data visible within 1 minute of the source event. No real-time push (NFR-03 covers incident pages, not reports). |
| NFR-02 | Reporting being slow or down never affects incident handling: it only listens. |

---

## 11. Phasing

| Phase | Scope |
|-------|-------|
| **MVP (capture only)** | Listeners and all `rpt_` tables from §3.1 (incident, service, follow-up, page, participation) filled from day one. No REST endpoints, no UI. Upstream MVP modules must publish every event in §6 that maps to an MVP feature (declare, state incl. the false-alarm flag, severity, key timestamps, roles, pages, participants, internal and public updates, overdue flags, actions with `teamId`). *Design decision* — rationale: v1 dashboards then show history from first use, without depending on a backfill from every module. |
| **v1** | REST + UI for FR-RPT-01, 02, 03, FR-ACT-06 per team, §10 success metrics; false-alarm count (C3); first public update metric (E10); MTTR baseline (H1); exclude-restricted setting (H5); abandoned follow-ups shown separately (H6); rebuild job using owners' bulk-read APIs (H4); Paid-plan gating; PIR SLA metric once FR-DOC-07 ships. |
| **Later** | FR-RPT-04 contributing factors (needs FR-DOC-06 tagging), FR-RPT-05 responder load (data already captured). |

---

## 12. Acceptance criteria

1. An incident declared then moved to Declined appears in no count or metric.
2. A triage item that is dismissed never appears in any report.
3. An incident with `detected_at` 10:00, `declared_at` 10:04, `acknowledged_at` 10:06, `mitigated_at` 10:30, `resolved_at` 11:00 gives TTA 6 min, TTM 30 min, TTR 60 min, alert→declared 4 min.
4. Resolved at 11:00, re-opened, resolved again at 12:00 → TTR uses 12:00; while re-opened it is excluded from TTR and counted in `excludedOpen`.
5. Resolved with no mitigated timestamp → TTM equals TTR.
6. A back-dated edit to `mitigated_at` (FR-DOC-02) changes the TTM in the next query after `KeyTimestampsUpdated`.
7. An incident affecting services owned by teams A and B counts once in the total, once for A and once for B.
8. Severity changed SEV3 → SEV1 → report shows it under SEV1 only.
9. A restricted incident is in all counts; a Viewer who is not a member sees "Restricted incident" with no id or title in drill-down; a member sees the title.
10. A Free-plan org gets 403 `PLAN_REQUIRED` from every `/api/v1/reports` endpoint; its data is still captured and shows after upgrade.
11. A top-2-severity incident with first internal update at +14 min counts as met; at +16 min or none after 15 min counts as missed; declared 5 min ago is excluded.
12. Follow-ups: 10 created in a month, 1 abandoned, 6 done → completion 66.7% (6/9). Live actions are never counted.
13. A follow-up open for 40 days falls in the 31–90 band; one past its due date adds to the overdue count.
14. Replaying the same event twice leaves read models unchanged (idempotency).
15. An incident past the org's retention period (after `RetentionPolicyChanged` or the scheduled purge) disappears from every report.
16. A Viewer calling `/responder-load?by=person` gets 403 (Later).
17. (C3) An incident resolved with `falseAlarm = true` is in no MTTA/MTTM/MTTR value and not in the incident count, and adds 1 to "False alarms"; after re-open and a normal resolve it counts as a normal incident again.
18. (C7) A manually declared incident with no page has TTA = `declared_at − start` (0 when `detected_at = declared_at`).
19. (E10) An incident with a public update at +5 min and the first internal update at +20 min counts as a miss for "first update ≤ 15 min"; "declared → first public update" is 5 min.
20. (H1) An org created on 1 March with top-2-severity TTRs of 60, 90 and 120 min in its first 30 days gets an automatic baseline of 90 min; an Admin entering 100 min switches the source to `MANUAL` and the KPI uses 100 min; the change is audited.
21. (H2) A follow-up created with `teamId = B` whose owner belongs to teams A and C counts only for team B; with no `teamId` it counts under "Unassigned".
22. (H3) Moving a service from team A to team B after an incident leaves that incident under team A.
23. (H4, v1) Truncating the `rpt_` tables and running the rebuild gives the same report numbers as before; dashboards show the old data until the swap; a second rebuild while one runs returns 409.
24. (H5) With `exclude_restricted = true`, a restricted incident and its follow-ups leave every count, duration and rate; turning it off brings them back.
25. (H6) 10 follow-ups due in a month, 2 abandoned, 6 done on time → on-time rate 75% (6/8) and "Abandoned: 2" shown separately.

---

## 13. Open questions and assumptions

- **Assumption:** all event names and fields in §6 match the owning modules' specs; any rename there must be mirrored here.
- **Assumption:** `people` publishes `RoleAssigned` for the default IC at declaration (FR-PPL-02), so declared → IC is measurable.
- **Assumption:** `comms` publishes `UpdateOverdue` each time an update becomes overdue (FR-COM-02) and `UpdateCadenceChanged` whenever the cadence (interval) changes.
- **Assumption:** `admin.api.Entitlements.has(org, REPORTING_DASHBOARDS)` gates reporting (§11.1).
- Resolved: key timestamps and TTA/TTM/TTR are read from `timeline` (`KeyTimestampsUpdated`), which owns the consolidated view (common §3.1).
- Resolved (decision C7): "acknowledged" = timeline's first human acknowledgement; a manual declaration counts; for an alert, the earlier of first page ack or promotion. Reporting uses timeline's `acknowledgedAt`.
- Resolved (decision E10): only internal updates count as the "first stakeholder update"; the first public update is its own metric (§3.4).
- Resolved (decision H1): MTTR baseline = the org's first 30 days in Firebreak, or a value an Admin enters (§3.1 `rpt_org_settings`, §3.4).
- Resolved (decision C3): false-alarm resolutions are left out of MTTx and the incident count and counted separately (§3.3).
- Resolved (decision H2): follow-ups are credited to their own `teamId` (§3.3).
- Resolved (decision H3): incidents are reported by the service's owning team at incident time (snapshot, §3.1).
- Resolved: `admin` stores an org timezone (`OrgSettingsQuery.settings()`); buckets default to it when the request gives no `tz` (UTC fallback).
- Resolved (decision H4): v1 rebuild job using owners' bulk-read APIs (§3.5).
- Resolved (decision H5): restricted incidents are counted by default; an Admin can exclude them (`exclude_restricted`).
- Resolved (decision H6): abandoned follow-ups are left out of the completion and on-time rates and shown separately (§3.4).
- **Assumption:** `incident` adds `falseAlarm` to `IncidentStateChanged` (C3); `actions` carries `teamId` on `ActionCreated` / `ActionConvertedToFollowUp` / `ActionUpdated` (H2); each owner in §3.5 adds the listed bulk-read API (H4).
