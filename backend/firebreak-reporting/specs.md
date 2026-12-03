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
| `detected_at`, `declared_at`, `acknowledged_at`, `mitigated_at`, `resolved_at`, `closed_at` | timestamp, nullable | `KeyTimestampsUpdated` (timeline); `closed_at` from `IncidentStateChanged` |
| `reopen_count` | int | `IncidentStateChanged` Resolved → reopened |
| `first_ic_assigned_at` | timestamp | first `RoleAssigned` with the IC role |
| `first_internal_update_at` | timestamp | first `StatusUpdatePublished` (internal audience) |
| `cadence_applies` | bool | `UpdateCadenceChanged` (`intervalMinutes != null`) |
| `overdue_update_count` | int | `UpdateOverdue` |
| `pir_due_at`, `pir_published_at` | timestamp | `PirCreated`, `PirPublished` |
| `last_event_at` | timestamp | idempotency guard |

**`rpt_incident_service`** — current affected services of each incident.

| Field | Notes |
|-------|-------|
| `org_id`, `incident_id`, `service_id` | from `IncidentDeclared`, `AffectedServicesChanged` |
| `team_id` | owning team of the service, read from `catalog.api` when the service is added |

**`rpt_followup_fact`** — one row per follow-up action (`kind = FOLLOW_UP`; live actions ignored).

| Field | Notes |
|-------|-------|
| `org_id`, `action_id`, `incident_id` | `ActionCreated` (kind FOLLOW_UP) or `ActionConvertedToFollowUp` |
| `owner_user_id` | nullable; `ActionCreated`, `ActionUpdated` |
| `owner_team_ids` | uuid[]; owner's teams from `admin.api` when owner is set; empty = "Unassigned" |
| `priority`, `due_at` | `ActionCreated`, `ActionUpdated` |
| `status` | todo / in progress / done / abandoned (FR-ACT-01); `ActionStatusChanged` |
| `created_at`, `done_at`, `abandoned_at` | timestamps |
| `restricted` | copied from the incident fact; updated on `IncidentVisibilityChanged` |

**`rpt_page_fact`** (captured from MVP, shown Later) — `org_id, page_id, incident_id, target_kind (USER/TEAM/SERVICE), target_user_id, target_team_id, sent_at, acknowledged_at, acknowledged_by`. From `PageTriggered` (target), `PageDispatched` (`sent_at`), `PageAcknowledged`.

**`rpt_participation`** (captured from MVP, shown Later) — `org_id, incident_id, user_id, joined_at, left_at`. From `ParticipantJoined`, `ParticipantLeft` (FR-PPL-06).

**`rpt_contributing_factor`** (Later) — `org_id, incident_id, factor, published_at`. From `PirPublished`.

### 3.2 Invariants

- Projections are idempotent: each row keeps `last_event_at`; an event older than it does not overwrite newer values. Inserts are upserts on the natural key. *Design decision:* no separate processed-event table — rationale: upsert + timestamp is enough; `DomainEvent.eventId()` (common §2) is available if stricter de-duplication is needed.
- Durations are wall-clock, computed at query time from stored timestamps. A negative duration (bad back-dated entry) is excluded and counted in `excludedInvalid`.
- Retention (NFR-11): reporting applies the org's incident-data retention (`admin.api.OrgSettingsQuery.retention()`, re-read on `RetentionPolicyChanged`) to its own rows with the same cut-off as the owning modules. Incident publishes no delete event.

### 3.3 Which incidents count

| Rule | Decision |
|------|----------|
| Triage items never promoted (FR-DEC-02) | Not counted — they are not incidents. |
| Declined / false alarm (§4) | Excluded from all metrics. |
| Restricted incidents (FR-DEC-07) | Included in all aggregate numbers. Drill-down lists show them only to users with `IncidentAccess.canView`; others see "Restricted incident" with no id or title. *Design decision* — rationale: leadership numbers stay complete (G6) while content stays private (NFR-08). |
| Re-opened incidents (§4) | Counted once. TTR uses the **latest** resolution; while re-opened the incident is excluded from TTR until resolved again. *Design decision* — rationale: the incident was not over for customers until the final resolution. |
| Severity | Current (latest) severity. Configured severities (FR-DEC-03) are shown by name and rank from `incident.api` at query time. |
| "SEV1/2" in §10 | The org's two highest-ranked severities. *Design decision* — rationale: severities are configurable, so fixed names cannot be assumed. |
| Service / team breakdown | An incident with several affected services counts once per service and once per distinct owning team; breakdown totals can exceed the overall total (UI says so). |
| Team attribution | Owning team at the time the service was added to the incident. *Design decision* — rationale: a later reorg does not rewrite history. |
| Time bucket | By `declared_at`, in the timezone given by the request (default UTC). |

### 3.4 Metric definitions

`start = detected_at if present, else declared_at`. All duration metrics show **mean** (FR-RPT-02 "MTTx") and **median** (§10 targets are medians), plus sample size `n`. *Design decision:* both mean and median — rationale: the requirement names means, §10 targets medians.

| Metric | Formula | Incidents included | Filters | Granularity |
|--------|---------|--------------------|---------|-------------|
| Incident count (FR-RPT-01) | count of incidents | declared, not declined | severity, service, team; group by severity/service/team | day / week / month |
| TTA → MTTA (FR-RPT-02) | `acknowledged_at − start` | has `acknowledged_at` | severity, service, team | day / week / month |
| TTM → MTTM | `mitigated_at − start`; if never mitigated but resolved, use `resolved_at` | has `mitigated_at` or `resolved_at` | same | same |
| TTR → MTTR | `resolved_at (latest) − start` | currently resolved or closed | same | same |
| Alert → declared (§10) | `declared_at − detected_at`, median | `detection_source = ALERT` | same | same |
| Declared → IC assigned (§10) | `first_ic_assigned_at − declared_at`, median | has IC assignment | same | same |
| First update ≤ 15 min (§10) | % with `first_internal_update_at − declared_at ≤ 15 min` | top-2 severities by default; incidents declared < 15 min ago excluded; no update after 15 min = miss | same | same |
| Cadence adherence (§10) | % with `overdue_update_count = 0` | resolved/closed and `cadence_applies` | same | same |
| PIR within SLA (§10) | % with `pir_published_at ≤ pir_due_at` | has `pir_due_at` and (published or due date passed); top-2 severities by default | same | same |
| Follow-up completion rate (FR-RPT-03) | `done / (all − abandoned)` | follow-ups created in bucket (bucket by `created_at`) | severity, service, team (owner's team) | week / month |
| Follow-ups by due date (§10, FR-RPT-03) | % with `done_at ≤ due_at` | has `due_at`, due date in bucket and passed, not abandoned (bucket by `due_at`) | same | week / month |
| Follow-up ageing (FR-RPT-03) | open follow-ups (todo / in progress) by age band 0–7, 8–30, 31–90, > 90 days since `created_at`; plus overdue count and oldest age | open now (snapshot, no time series) | same | none |
| Recurring factors (FR-RPT-04, Later) | incidents per contributing factor; trend per factor | PIR published | severity, service, team | month |
| Pages per person/team (FR-RPT-05, Later) | count of dispatched pages (`PageDispatched`) by target | all pages | team, person | week / month |
| Responder hours (FR-RPT-05, Later) | sum of `(left_at or resolved_at or now) − joined_at` per person/team | all participation | team, person | week / month |

MTTR vs. baseline (§10 "20% reduction") is shown only as the MTTR trend; a stored baseline is an open question (§13).

---

## 4. Module API

`com.firebreak.reporting.api` — used by reporting's own REST layer and the public API (§6). No SPIs (reporting needs no external system).

```java
public record ReportFilter(OrgId org, Instant from, Instant to, Granularity granularity, ZoneId zone,
                           Set<UUID> severityIds, Set<ServiceId> serviceIds, Set<TeamId> teamIds) {}
public enum Granularity { DAY, WEEK, MONTH }
public enum CountGroupBy { SEVERITY, SERVICE, TEAM }
public enum DurationMetric { TTA, TTM, TTR, ALERT_TO_DECLARED, DECLARED_TO_IC }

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
    // Later: contributingFactors(ReportFilter), responderLoad(ReportFilter, boolean perPerson)
}
```

Every `ReportingQueries` method first checks the plan (`admin.api`, §11.1) and the caller's org role, and throws `ForbiddenException` with code `PLAN_REQUIRED` on the Free plan.

---

## 5. Events published

None. Reporting is a sink; it changes no product state. (It publishes no `AuditEvent` because read-model rows are not user changes.)

---

## 6. Events consumed

Event names and fields below match the owning modules' specs (common §3.8).

| Event | Owner | Fields reporting needs | Used for |
|-------|-------|------------------------|----------|
| `IncidentDeclared` | incident | incidentId, severityId, visibility, affectedServiceIds, source (`ALERT_TRIAGE` → alert, else manual), declaredAt | incident fact, services |
| `IncidentStateChanged` | incident | from, to, reopened, occurredAt | state, declined, closed, reopen count |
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
| `StatusUpdatePublished` | comms | audience, publishedAt, firstStakeholderUpdate | first update |
| `UpdateCadenceChanged` | comms | intervalMinutes?, status | `cadence_applies` |
| `UpdateOverdue` | comms | incidentId, dueAt | cadence adherence (FR-COM-02) |
| `ActionCreated` | actions | actionId, kind (live/follow-up), ownerId, teamId, priority, dueDate, occurredAt | follow-up fact |
| `ActionConvertedToFollowUp` | actions | actionId, ownerId, teamId, priority, dueDate | follow-up fact (live → follow-up) |
| `ActionUpdated` | actions | changed ownerId / dueDate / priority | follow-up fact |
| `ActionStatusChanged` | actions | to, completedAt, occurredAt | completion, ageing |
| `PirCreated` | pir | incidentId, dueAt (FR-DOC-07) | PIR within SLA |
| `PirPublished` | pir | publishedAt, factorTags, withinDue | PIR SLA, recurring factors |

All listeners use `@ApplicationModuleListener` (async, after commit, common §3.3).

---

## 7. REST API

Base `/api/v1/reports`. Query params on every endpoint: `from`, `to`, `granularity`, `tz`, `severityId[]`, `serviceId[]`, `teamId[]`. All are `GET`. Paid plan required; Free plan returns 403 `ApiError{code:"PLAN_REQUIRED"}`.

| Method | Path | Returns | Role |
|--------|------|---------|------|
| GET | `/incidents/counts?groupBy=severity\|service\|team` | `CountSeries` | Viewer+ |
| GET | `/incidents/response-times?metric=TTA,TTM,TTR` | `DurationSeries[]` | Viewer+ |
| GET | `/success-metrics` | `RateSeries[]` + alert→declared and declared→IC `DurationSeries` | Viewer+ |
| GET | `/follow-ups/completion?byTeam=true` | `RateSeries[]` | Viewer+ |
| GET | `/follow-ups/ageing` | `FollowUpAgeing` | Viewer+ |
| GET | `/incidents?bucket=…&key=…` | `IncidentRef[]` with titles for visible ones (drill-down) | Viewer+ (restricted masked) |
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
| Overview | KPI tiles for the §10 metrics (median alert→declared, median declared→IC, first update ≤ 15 min %, cadence adherence %, PIR within SLA %, follow-ups by due date %) with the §10 target shown next to each, plus MTTR (top-2 severities) trend. |
| Incidents | Stacked bar of counts over time by severity; tables of counts by service and by team. Click → drill-down list linking to incident pages. |
| Response times | Line chart of MTTA / MTTM / MTTR (mean and median toggle) with `n` per point; note on excluded open incidents. |
| Follow-ups | Completion rate and on-time rate over time; ageing bar by band; per-team table (completion %, overdue, oldest). |
| Contributing factors (Later) | Top factors table and trend. |
| Responder load (Later) | Pages and hours per team; per person for Admin/Responder. |
| Free plan | Upgrade prompt instead of charts (`PLAN_REQUIRED`). |

Every chart has a data-table alternative (NFR-10). Layout works on phone width (NFR-09). Types for responses live in the feature folder; shared ids come from `@firebreak/shared`.

---

## 9. Dependencies

| Module | Why |
|--------|-----|
| common | ids, `DomainEvent`, `RequestContext`, errors, `Clock` |
| admin | plan check (Paid), org role of caller, user → teams for follow-up owners, team names |
| catalog | service → owning team at event time, service names for filters |
| incident | events; severity definitions and rank; `IncidentAccess.canView`; incident titles for drill-down |
| people | events; IC role key |
| comms | events |
| actions | events |
| timeline | `KeyTimestampsUpdated` |
| pir | events |

Not used: `context`, `statuspage` (no metric needs them), `integrations`, `app` (not allowed, common §3.2).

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
| **MVP (capture only)** | Listeners and all `rpt_` tables from §3.1 (incident, service, follow-up, page, participation) filled from day one. No REST endpoints, no UI. Upstream MVP modules must publish every event in §6 that maps to an MVP feature (declare, state, severity, key timestamps, roles, pages, participants, updates, overdue flags, actions). *Design decision* — rationale: v1 dashboards then show history from first use, without depending on a backfill from every module. |
| **v1** | REST + UI for FR-RPT-01, 02, 03, FR-ACT-06 per team, §10 success metrics; Paid-plan gating; PIR SLA metric once FR-DOC-07 ships. |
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

---

## 13. Open questions and assumptions

- **Assumption:** all event names and fields in §6 match the owning modules' specs; any rename there must be mirrored here.
- **Assumption:** `people` publishes `RoleAssigned` for the default IC at declaration (FR-PPL-02), so declared → IC is measurable.
- **Assumption:** `comms` publishes `UpdateOverdue` each time an update becomes overdue (FR-COM-02) and `UpdateCadenceChanged` whenever the cadence (interval) changes.
- **Assumption:** `admin.api.Entitlements.has(org, REPORTING_DASHBOARDS)` gates reporting (§11.1).
- Resolved: key timestamps and TTA/TTM/TTR are read from `timeline` (`KeyTimestampsUpdated`), which owns the consolidated view (common §3.1).
- **Open:** what "acknowledged" means for a manually declared incident (declaration itself, or first page acknowledgement). Owned by `timeline`; reporting uses whatever `acknowledgedAt` it sends.
- **Open:** do public status-page updates count as the "first stakeholder update" (§10)? This spec counts internal `StatusUpdatePublished` only.
- **Open:** MTTR baseline for the §10 "20% reduction" target (e.g. first 30 days after adoption) — not defined in requirements.
- **Open:** should a declared incident later judged a false alarm be excludable? §4 allows Declined only from Detected.
- **Open:** follow-up team attribution: owner's teams (chosen) vs. owning team of the incident's services. Owners in several teams count for each.
- Resolved: `admin` stores an org timezone (`OrgSettingsQuery.settings()`); buckets default to it when the request gives no `tz` (UTC fallback).
- **Open:** a rebuild/backfill job (replay from owners' `api`) to repair read models; needs bulk read APIs in each owning module.
- **Open:** whether orgs may hide restricted incidents from aggregates entirely (small counts can reveal that a security incident happened).
