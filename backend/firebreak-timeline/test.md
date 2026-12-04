# firebreak-timeline — Test Plan

**Module:** `firebreak-timeline` (`com.firebreak.timeline`) **Source:** specs.md (module), requirement.md v0.3 **Status:** Draft **Date:** 2026-12-03

Supporting sources: `backend/firebreak-common/specs.md` (shared contracts, event catalog §3.8), `docs/open-questions.md` (decision IDs).

---

## 1. Scope and approach

### 1.1 Under test

- `TimelineEntry` aggregate: storage, invariants T1–T8, ordering, paging, filtering (spec §3.1).
- Automatic entries from every mapped `IncidentEvent` (spec §6.1), the `timelineVisible()` skip (G2, E5), the unknown-event rule (§6.2) and processing rules (§6.3).
- Pinned chat messages via `TimelineService.pinMessage` / `unpinMessage` (called by `integrations`).
- Manual entries incl. back-dated; edit, annotate, retract, history; evidence redaction (T2/T4 exception).
- `KeyTimestamps` and TTA / TTM / TTR (spec §3.2, decision C7, C3).
- Module API (`TimelineService`, `TimelineQueries`, `KeyTimestampQueries`), REST API (§7), published events (§5), `AuditEvent`s.
- Frontend `features/timeline/` components (§8).
- Action links (v1), `findResolvedBetween` / `page` (v1), `TimelineDigestSource` (Later) — marked [v1] / [Later].

### 1.2 Out of scope

- Writing incident state/severity/lifecycle timestamps (`incident`), Slack calls (`integrations`), WebSocket/SSE transport (`firebreak-app`), the audit store (`admin`), MTTx trends (`reporting`), PIR documents (`pir`). These are mocked / stubbed; only the contract at the boundary is tested.
- Retention purge (NFR-11, Later) is listed but not executed in MVP.

### 1.3 Test levels

| Level | Meaning in this plan | Tooling (indicative) |
|-------|----------------------|----------------------|
| Unit | Mappers, title generation, invariants, duration maths, validation | JUnit 5, fixed `Clock` |
| Integration | Listener + repository + PostgreSQL, Spring Modulith `Scenario` tests, event publication registry | Testcontainers PostgreSQL, `@ApplicationModuleTest` |
| API | REST endpoints end to end through `firebreak-app` security, `ApiError` mapping | MockMvc / RestAssured |
| Contract | Shape of consumed and published events, `PinMessage`, module dependency rules | ArchUnit, `ModuleStructureTest`, record shape tests |
| E2E/UI | Web app + push relay | Playwright, axe-core |
| NFR | Latency, load, payload size, audit immutability | k6 / Gatling, Playwright with N browser contexts |

### 1.4 Test ID scheme

`TC-TL-<AREA>-NNN`. Areas: `MOD` (model/ordering), `AUTO` (automatic entries), `VIS` (timelineVisible skip), `UNK` (unknown-event rule), `PIN` (pinned messages), `MAN` (manual entries), `EDIT` (edit + history), `ANN` (annotations), `RET` (retraction), `RED` (evidence redaction), `KTS` (key timestamps), `LINK` (action links, v1), `QRY` (reads/paging/filters), `ACC` (access control), `PUB` (published events + push), `UI` (frontend), `CON` (contract), `NFR` (non-functional).

### 1.5 Test data and fixtures

| Fixture | Value |
|---------|-------|
| Clock | Injected `java.time.Clock` (common §2). Tests use a mutable fixed clock `T0 = 2026-12-03T10:00:00Z`; "now" below means the fixture clock. No test calls `Instant.now()`. |
| Orgs | `O1` (main), `O2` (cross-org isolation). |
| Incidents | `INC-A` (O1, normal, SEV2), `INC-R` (O1, restricted, members: Ana, Raj), `INC-C` (O1, normal, second incident for isolation), `INC-B` (O2, normal). |
| Users (O1) | `Ada` Admin seat; `Ana`, `Raj` Responder seat; `Nia` Responder seat, not a member of `INC-R`; `Vic` Viewer seat, not paged; `Sam` no seat, paged into `INC-A` (active participant, FR-ADM-06); `Olu` O2 Responder. |
| Actors | `UserActor(Ana)`, `SystemActor("alert-promoter")`, `IntegrationActor("slack")`, `IntegrationActor("pagerduty")`. |
| Event builders | One builder per upstream event in spec §6.1 with random `eventId()`, settable `occurredAt()`, `actor()`, `orgId()`, `incidentId()`. A `TestUnmappedEvent implements IncidentEvent` and a `TestHiddenEvent` with `timelineVisible()=false`. |
| Stubs | `incident.api` (IncidentAccess + raw key timestamps, controllable per test), `admin.api` (RBAC, display names, audit history), `people.api` (`ParticipantService.isActiveParticipant`), `actions.api` (action exists in incident). |
| Spies | `ApplicationEvents` capture for published events and `AuditEvent`s; Micrometer `SimpleMeterRegistry` for `timeline.unmapped_events`; log appender for WARN. |
| Large data | Seeder creating 5,000 entries on one incident with tied `occurredAt` clusters, retracted and OTHER entries mixed in. |

Conventions used in "Expected result": `AE(action)` = one `AuditEvent` published with `entityType="TimelineEntry"` (or `"KeyTimestamps"`) and that `action`; "no events" = no timeline event and no `AuditEvent` captured. HTTP mapping of common exceptions (`NotFoundException`→404, `ForbiddenException`→403, `ConflictException`→409, `ValidationException`→422) is owned by `firebreak-app`; codes used here follow spec §7 and are otherwise labelled *Assumption*. All error bodies are `ApiError {code, message, details[], traceId}`.

---

## 2. Test cases

### 2.1 Entry model, invariants and ordering (MOD)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-MOD-001 | Display order is occurredAt ASC, sequence ASC | INC-A with entries at 10:05, 10:01, 10:03 inserted in that order | GET /timeline | Items ordered 10:01, 10:03, 10:05 regardless of insert order | Integration | T1 |
| TC-TL-MOD-002 | sequence assigned at insert, strictly increasing per incident | Empty INC-A | Insert 3 entries (any origin) | `sequence` values s1<s2<s3 in insert order; never reused | Integration | §3.1 sequence |
| TC-TL-MOD-003 | sequence is per incident | INC-A and INC-C | Interleave inserts on both incidents | Each incident's sequence is strictly increasing within itself; ordering of INC-A unaffected by INC-C | Integration | §3.1 sequence |
| TC-TL-MOD-004 | recordedAt set from Clock at insert | Clock = 10:30 | Consume event with occurredAt 10:02 | `occurredAt=10:02`, `recordedAt=10:30` | Unit | §3.1, design decision occurredAt/recordedAt |
| TC-TL-MOD-005 | recordedAt never changes after edit/annotate/retract | Manual entry recorded 10:30 | Clock 11:00; edit title, annotate, retract | `recordedAt` still 10:30 in GET | Integration | T2 |
| TC-TL-MOD-006 | orgId/incidentId copied from source | Event for INC-A in O1 | Consume | Entry `orgId=O1`, `incidentId=INC-A` | Unit | §3.1 |
| TC-TL-MOD-007 | Immutable fields survive any edit | Automatic entry | PATCH title + body | `recordedAt, sequence, origin, type, actor, sourceEvent, payload` byte-identical before/after | Integration | T2 |
| TC-TL-MOD-008 | version starts at initial value and increments per change | Manual entry | Edit twice | `version` increases by one per successful edit | Integration | §3.1 version |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-MOD-010 | PATCH of immutable field rejected | Manual entry v1 | PATCH `{type:"STATE_CHANGE"}` / `{origin:"AUTOMATIC"}` / `{payload:{}}` / `{actor:…}` / `{sequence:1}` / `{recordedAt:…}` with If-Match v1 | 422 ApiError; entry unchanged; no events | API | T2, T3, §7 PATCH |
| TC-TL-MOD-011 | DB uniqueness of (incidentId, dedupeKey) | Entry with dedupeKey K in INC-A | Repository insert of second row with same (INC-A, K) | Unique-constraint violation; one row remains | Integration | T7 |
| TC-TL-MOD-012 | Manual entry can never be a non-NOTE type | Ana Responder in INC-A | POST /timeline `{title:"x", type:"STATE_CHANGE"}` | No STATE_CHANGE entry exists. *Assumption:* field rejected with 422, or ignored and entry stored as `NOTE` | API | T8 |
| TC-TL-MOD-013 | payload size limit enforced | Mapper producing payload > 16 KB | Persist entry | Not stored with > 16 KB payload (*Assumption:* truncated `raw` with marker, see Gaps) | Unit | §3.1 payload ≤ 16 KB |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-MOD-020 | Identical occurredAt tie-break | 3 entries all at 10:00:00.000 inserted A, B, C | GET /timeline | Order A, B, C (sequence ASC); stable across repeated calls | Integration | T1 |
| TC-TL-MOD-021 | Out-of-order arrival | Event B (occurredAt 10:05) delivered before A (10:01) | Consume B then A | Display A then B; `sequence(B) < sequence(A)` | Integration | T1, §6.3 |
| TC-TL-MOD-022 | Back-dated entry inserted in place | Entries at 09:00, 10:00, 11:00 | Add manual at 09:30 | Appears between 09:00 and 10:00, not appended | Integration | T1, AC5 |
| TC-TL-MOD-023 | Sub-millisecond precision | Two events at 10:00:00.000100 and 10:00:00.000200 | Consume both, reload from DB | Order preserved after PostgreSQL round trip (µs); if truncated to equal values, sequence decides | Integration | T1 |
| TC-TL-MOD-024 | Concurrent inserts on one incident | 20 parallel listener threads, same incident | Each inserts one entry | 20 rows, all `sequence` distinct and strictly increasing by insert commit; no deadlock | Integration | §3.1 sequence |
| TC-TL-MOD-025 | No cross-incident leakage in ordering | INC-A and INC-C entries with same timestamps | GET INC-A timeline | Only INC-A entries | Integration | §3.1 |
| TC-TL-MOD-026 | Timezone normalisation | Event occurredAt created with +05:30 offset | Consume, GET | Stored/returned as UTC ISO-8601 (`Z`); ordering by instant, not local time | Unit | common §3.6 |

### 2.2 Automatic entries per consumed event (AUTO)

All positive cases assert: exactly one entry, `origin=AUTOMATIC`, `occurredAt` = event `occurredAt()`, `actor` = event `actor()`, `sourceEvent` = event FQCN, `dedupeKey` = `eventId()`, `backdated=false`, one `TimelineEntryAdded`, one `AE(CREATED)` with `before=null`, `after`=entry JSON.

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-AUTO-001 | IncidentDeclared → STATE_CHANGE | INC-A | `IncidentDeclared` SEV2, actor Ana, 10:04 | type STATE_CHANGE, title "Incident declared, SEV2"; KeyTimestamps refreshed (see KTS) | Integration | §6.1, FR-DOC-01, AC1 |
| TC-TL-AUTO-002 | IncidentStateChanged → STATE_CHANGE | INC-A Investigating | `IncidentStateChanged` Investigating→Mitigated, reason "rollback" | title "Investigating → Mitigated"; payload `fromState=INVESTIGATING, toState=MITIGATED, reason="rollback"` | Integration | §6.1, §3.3, AC1 |
| TC-TL-AUTO-003 | Resolution not false alarm | INC-A Mitigated | `IncidentStateChanged` →Resolved `falseAlarm=false` | payload `falseAlarm=false`; title has no "(false alarm)" | Integration | §3.3 STATE_CHANGE, C3 |
| TC-TL-AUTO-004 | False-alarm resolution | INC-A Mitigated | `IncidentStateChanged` →Resolved `falseAlarm=true` | title "Mitigated → Resolved (false alarm)"; payload `falseAlarm=true` | Integration | §6.1, C3, AC19 |
| TC-TL-AUTO-005 | IncidentSeverityChanged → SEVERITY_CHANGE | INC-A SEV3 | `IncidentSeverityChanged` SEV3→SEV1, reason | title "SEV3 → SEV1"; payload `fromSeverity, toSeverity, reason` | Integration | §6.1, AC1 |
| TC-TL-AUTO-006 | KeyTimestampsCorrected → STATE_CHANGE | INC-A mitigated 10:40 | `KeyTimestampsCorrected` mitigated 10:40→10:35 | title "Mitigated time corrected 10:40 → 10:35"; KTS recomputed | Integration | §6.1, Q4, AC1 |
| TC-TL-AUTO-007 | AlertsLinked → ALERT | INC-A | `AlertsLinked` alert HighErrorRate, source Grafana | title "Alert linked: HighErrorRate (Grafana)"; payload `alertId, source, alertTitle, state=FIRING, dashboardUrl` | Integration | §6.1, §3.3 ALERT, AC1 |
| TC-TL-AUTO-008 | AlertStateChanged → ALERT | Alert linked | `AlertStateChanged` →RESOLVED | title "Alert resolved: HighErrorRate"; payload `state=RESOLVED` | Integration | §6.1, AC1 |
| TC-TL-AUTO-009 | RoleAssigned → ROLE_CHANGE | INC-A | `RoleAssigned` IC→Ana | title "Ana is Incident Commander"; payload `role, toUserId=Ana`, `fromUserId` absent | Integration | §6.1, §3.3 ROLE_CHANGE, AC1 |
| TC-TL-AUTO-010 | RoleHandedOver → ROLE_CHANGE with note | Ana is IC | `RoleHandedOver` Ana→Raj, note "context in doc" | title "IC handed over Ana → Raj"; payload `fromUserId=Ana, toUserId=Raj, handoverNote` | Integration | §6.1, FR-PPL-02, AC1 |
| TC-TL-AUTO-011 | PageDispatched → PAGE | INC-A | `PageDispatched` target payments team, channel PagerDuty | title "Paged payments on-call via PagerDuty"; payload `pageId, target, channel, status=SENT` | Integration | §6.1, §3.3 PAGE, AC1 |
| TC-TL-AUTO-012 | PageAcknowledged → PAGE | Page dispatched | `PageAcknowledged` by Raj | title "Raj acknowledged page"; payload `status=ACKNOWLEDGED, acknowledgedBy=Raj`; KTS may update | Integration | §6.1, AC1 |
| TC-TL-AUTO-013 | StatusUpdatePublished → UPDATE INTERNAL | INC-A | `StatusUpdatePublished` author Ana, body 120 chars | title "Internal update posted"; payload `updateId, audience=INTERNAL, author=Ana, excerpt`=full body | Integration | §6.1, FR-COM-08, AC1 |
| TC-TL-AUTO-014 | PublicUpdatePublished → UPDATE EXTERNAL | INC-A | `PublicUpdatePublished` status Identified | title "Status page update: Identified"; payload `audience=EXTERNAL, author, excerpt` | Integration | §6.1, FR-COM-08, AC1 |
| TC-TL-AUTO-015 | UpdateOverdue → NOTE (auto) | INC-A | `UpdateOverdue` dueAt 10:30 | type NOTE, origin AUTOMATIC, title "Stakeholder update overdue (due 10:30)"; payload `subject=update-overdue, dueAt=10:30` | Integration | §6.1, E5, AC18 |
| TC-TL-AUTO-016 | ComponentStateChanged with incidentId → NOTE (auto) | INC-A | `ComponentStateChanged` Checkout → MAJOR_OUTAGE, incidentId=INC-A | title "Status page: Checkout → Major outage"; payload `subject=component-state`, ids, new value | Integration | §6.1, AC1 |
| TC-TL-AUTO-017 | ActionCreated → ACTION | INC-A | `ActionCreated` "Roll back v4.2", owner Raj, LIVE | title "Action: Roll back v4.2 (owner Raj)"; payload `actionId, kind=LIVE, actionTitle, toStatus, ownerId=Raj`, `fromStatus` absent | Integration | §6.1, §3.3 ACTION, AC1 |
| TC-TL-AUTO-018 | ActionStatusChanged → ACTION | Action exists | `ActionStatusChanged` IN_PROGRESS→DONE | title "Action done: Roll back v4.2"; payload `fromStatus, toStatus` | Integration | §6.1, AC1 |
| TC-TL-AUTO-019 | Follow-up action kind | INC-A | `ActionCreated` kind FOLLOW_UP | payload `kind=FOLLOW_UP` | Unit | §3.3 ACTION, FR-ACT-05 |
| TC-TL-AUTO-020 | EvidenceAttached → EVIDENCE | INC-A | `EvidenceAttached` kind graph, label "p99 latency graph" | title "Evidence: p99 latency graph"; payload `evidenceId, kind, label, url, redacted=false` | Integration | §6.1, FR-CTX-06, AC1 |
| TC-TL-AUTO-021 | Evidence kinds keep links only | INC-A | `EvidenceAttached` for each kind graph/log/screenshot/link | `url` present only for link kind; no file content or bytes in payload/body | Unit | §3.3 EVIDENCE, NFR-06 |
| TC-TL-AUTO-022 | CurrentStateUpdated → NOTE (auto) | INC-A | `CurrentStateUpdated` | title "Current state updated"; payload `subject=current-state` | Integration | §6.1, AC1 |
| TC-TL-AUTO-023 | [v1] HypothesisStatusChanged → NOTE (auto) | v1 mapper enabled | `HypothesisStatusChanged` →RULED_OUT "DB failover" | title "Hypothesis ruled out: DB failover"; payload `subject=hypothesis` | Integration | §6.1, §11 v1, FR-CTX-07 |
| TC-TL-AUTO-024 | Actor variants preserved | INC-A | Same mapped event with `UserActor`, `SystemActor`, `IntegrationActor` | Entry `actor` equals the given sealed subtype and value | Unit | FR-DOC-01, common §2 Actor |
| TC-TL-AUTO-025 | Parameterised: each §6.1 event → mapped type | Registry loaded | For each of the 19 mapped events publish one instance | Exactly one entry each, type per §6.1 table, occurredAt/actor from event | Integration | AC1 |
| TC-TL-AUTO-026 | Re-open recorded | INC-A Resolved | `IncidentStateChanged` Resolved→Investigating | STATE_CHANGE "Resolved → Investigating"; `falseAlarm` absent | Integration | §3.2, AC13 |
| TC-TL-AUTO-027 | Re-open from PIR | INC-A in Post-Incident Review | `IncidentStateChanged` PIR→Investigating | STATE_CHANGE entry; KTS `resolvedAt` cleared via incident.api | Integration | L1, A1 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-AUTO-030 | ComponentStateChanged without incident | — | `ComponentStateChanged` incidentId=null | No entry; `timeline.unmapped_events` unchanged; no events | Integration | §6.1 note |
| TC-TL-AUTO-031 | [MVP] HypothesisStatusChanged has no mapper in MVP | MVP build | `HypothesisStatusChanged` | Stored as OTHER via unknown-event rule (*Assumption* from §11 "except hypothesis") | Integration | §11 MVP, §6.2 |
| TC-TL-AUTO-032 | Mapper exception rolls back | Mapper stub throws | Deliver `RoleAssigned` | No entry, no `TimelineEntryAdded`, no AE; event publication stays incomplete and is redelivered; after fix exactly one entry | Integration | common §3.3 reliable delivery, T7 |
| TC-TL-AUTO-033 | incident.api read failure on lifecycle event | incident.api stub throws | Deliver `IncidentStateChanged` | *Assumption:* listener transaction fails as a whole (no entry without KTS refresh); redelivery creates one entry and correct KTS | Integration | §6.3, NFR-03 |
| TC-TL-AUTO-034 | No falseAlarm on non-resolve transitions | INC-A | `IncidentStateChanged` Investigating→Identified | payload has no `falseAlarm` (or false); title has no badge text | Unit | §3.3 "only on a change to Resolved" |
| TC-TL-AUTO-035 | Severity change does not touch KTS | INC-A | `IncidentSeverityChanged` | No `KeyTimestampsUpdated`; incident.api not called | Integration | §6.1 "—", NFR-03 |
| TC-TL-AUTO-036 | Non-lifecycle events make no remote calls | INC-A | Deliver `RoleAssigned`, `PageDispatched`, `EvidenceAttached` | Zero calls to incident.api / admin.api / actions.api from listener | Integration | §10 NFR-03 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-AUTO-040 | Redelivery of every mapped event | Registry loaded | Deliver each §6.1 event twice with same `eventId()` | One entry each; one `TimelineEntryAdded`; one AE(CREATED) | Integration | T7, §6.3, AC2 |
| TC-TL-AUTO-041 | Same content, different eventId | INC-A | Two `PageDispatched` with identical fields but distinct eventIds | Two entries (dedupe is on eventId, not content) | Integration | §6.3 |
| TC-TL-AUTO-042 | Out-of-order lifecycle events | incident.api returns final values | Deliver `IncidentStateChanged` (10:20) before `IncidentDeclared` (10:04) | Both entries, ordered 10:04, 10:20; KTS final values equal incident.api | Integration | §6.3, T1 |
| TC-TL-AUTO-043 | Late automatic entry is not "backdated" | Clock 10:40 | Event occurredAt 10:02 | `backdated=false` (MANUAL only); `recordedAt=10:40` | Unit | §3.1 backdated |
| TC-TL-AUTO-044 | Update excerpt truncated to 500 chars | INC-A | `StatusUpdatePublished` with 5,000-char body | payload `excerpt` length 500; full body not stored | Unit | §3.3 UPDATE |
| TC-TL-AUTO-045 | Generated title capped at 200 | INC-A | `AlertsLinked` with 400-char alert title | `title` ≤ 200 chars (*Assumption:* truncated with ellipsis, see Gaps) | Unit | §3.1 title ≤ 200 |
| TC-TL-AUTO-046 | Unicode in generated titles | INC-A | Role name "Ко-ординатор 🚒", alert title in Japanese | Titles preserve characters exactly (NFC unchanged) | Unit | §3.1 |
| TC-TL-AUTO-047 | Actor later anonymised | Entry by UserActor(Ana); `UserAnonymised(Ana)` (admin) | GET /timeline | `actor` still Ana's UserId; displayed name resolved via admin.api as "Former user #N" | API | B4, §9 admin |
| TC-TL-AUTO-048 | Declined from Detected | Triage item → Declined | `IncidentStateChanged` →Declined | STATE_CHANGE entry; KTS `excludedFromMetrics=true` | Integration | §3.2, C3 |
| TC-TL-AUTO-049 | Burst of 1,000 events on one incident | INC-A | Publish 1,000 mapped events concurrently | 1,000 entries, no duplicates, sequences unique | Integration | T7, NFR-05 |
| TC-TL-AUTO-050 | Event for a restricted incident | INC-R | Deliver `RoleAssigned` | Entry stored under INC-R; visible only per ACC tests | Integration | FR-DEC-07 |

### 2.3 `timelineVisible()` skip and self-events (VIS)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-VIS-001 | PirSectionEdited skipped | INC-A | Deliver `PirSectionEdited` (`timelineVisible()=false`) | No entry; counter unchanged; no WARN; no events | Integration | §6.1, G2, AC4 |
| TC-TL-VIS-002 | Other PIR editing events skipped | INC-A | `PirCommentAdded`, `PirStatusChanged`, `ContributingFactorsChanged` | No entries; counter unchanged | Integration | G2, AC4 |
| TC-TL-VIS-003 | UpdateReminderSent skipped | INC-A | Deliver `UpdateReminderSent` | No entry; counter unchanged | Integration | E5, AC4, AC18 |
| TC-TL-VIS-004 | PIR reminder/export events skipped | INC-A | `PirDueSoon`, `PirOverdue`, `PirExported` | No entries | Integration | A8, G2 |
| TC-TL-VIS-005 | Timeline's own events never recorded | INC-A | Feed `TimelineEntryAdded/Edited/Annotated/Retracted`, `KeyTimestampsUpdated` into the generic listener | No entries; counter unchanged; no loop (entry count stable after 10 s) | Integration | §5 rule, G2, AC4 |
| TC-TL-VIS-006 | Default visible event recorded | INC-A | `TestUnmappedEvent` not overriding `timelineVisible()` | Entry created (OTHER) | Integration | common §2 IncidentEvent default |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-VIS-010 | No module-name ignore list | INC-A | `PirPublished` (pir module, `timelineVisible()=true`, no mapper) | OTHER entry created — not skipped by module name | Integration | §5 "No module-name ignore list" |
| TC-TL-VIS-011 | SeatlessParticipationRecorded never reaches timeline | INC-A | Publish `SeatlessParticipationRecorded` (not an IncidentEvent) | No entry; counter unchanged | Integration | K3 |
| TC-TL-VIS-012 | Non-incident DomainEvent ignored | — | Publish `UserCreated`, `ServiceCreated` | Generic listener not invoked; no entry | Integration | common §3.3 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-VIS-020 | Hidden event redelivered | INC-A | Deliver `PirSectionEdited` twice | No entries; no dedupe row persisted | Integration | G2, T7 |
| TC-TL-VIS-021 | Hidden-event storm | INC-A | 1,000 `PirSectionEdited` in 10 s | Zero inserts (row count stable), no WARN logs, no metric series created | Integration | G2 |
| TC-TL-VIS-022 | Skip check precedes mapper lookup | Test event class with a mapper registered but `timelineVisible()=false` | Deliver | No entry (skip wins) | Unit | §6.1 "first skips" |

### 2.4 Unknown-event rule (UNK)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-UNK-001 | Unmapped IncidentEvent → OTHER | No mapper for `ParticipantJoined` | Deliver `ParticipantJoined` | type OTHER, title "Participant joined", payload `eventType`, `raw`=event JSON; actor and occurredAt from contract | Integration | §6.2 steps 1–2, AC3 |
| TC-TL-UNK-002 | Counter increments | Same | Deliver | `timeline.unmapped_events{eventType="ParticipantJoined"}` = 1 | Integration | §6.2 step 3, AC3 |
| TC-TL-UNK-003 | WARN once per class per start | Same | Deliver 3 `ParticipantJoined` | Exactly one WARN log naming the class; counter = 3 | Integration | §6.2 step 3 |
| TC-TL-UNK-004 | OTHER hidden by default in API | OTHER entry exists | GET /timeline; GET /timeline?includeOther=true | First: OTHER absent; second: present in correct T1 position | API | §6.2 step 4, AC3 |
| TC-TL-UNK-005 | listAll for PIR includes OTHER when asked | OTHER entry exists | `listAll(id, filter(includeOther=true))` and default filter | Included with flag; excluded by default | Integration | §6.2 step 4, FR-DOC-05 |
| TC-TL-UNK-006 | OTHER entry is pushed like any entry | OTHER entry created | Observe published events | `TimelineEntryAdded` with `type=OTHER` | Integration | §5 |
| TC-TL-UNK-007 | Catalog events without a mapper all become OTHER | — | Parameterised: `TriageItemCreated`, `TriageItemDeclined`, `IncidentDetailsUpdated`, `AffectedServicesChanged`, `IncidentVisibilityChanged`, `IncidentMemberAdded`, `IncidentMemberRemoved`, `RoleUnassigned`, `ParticipantLeft`, `PageTriggered`, `PageUnacknowledged`, `PageFailed`, `PageCancelled`, `ShiftHandoverCompleted`, `ImpactSummaryUpdated`, `HypothesisRecorded`, `EvidenceRedacted`*, `ApprovalRequested`, `ApprovalDecided`, `PublicUpdateSubmittedForApproval`, `ActionUpdated`, `ActionConvertedToFollowUp`, `ActionLinked`, `ChecklistItemCompleted`, `PirCreated`, `PirPublished`, `IncidentResourceStatusChanged` | One OTHER entry each with humanised title; counter per eventType (*`EvidenceRedacted`: see RED and Gaps) | Integration | §6.2, A2, common §3.8 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-UNK-010 | Unknown events are never dropped | No mapper | Deliver `TestUnmappedEvent` | Entry exists (record rather than drop) | Integration | §6.2 design decision |
| TC-TL-UNK-011 | `types=OTHER` without includeOther | OTHER entries exist | GET /timeline?types=OTHER | *Assumption:* empty result unless `includeOther=true` (see Gaps) | API | §4 TimelineFilter |
| TC-TL-UNK-012 | Mapped event never increments counter | — | Deliver `RoleAssigned` | Counter has no `RoleAssigned` series | Integration | §6.2 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-UNK-020 | Unmapped event redelivered | — | Deliver `ParticipantJoined` twice, same eventId | One OTHER entry. *Assumption:* counter increments once | Integration | T7 |
| TC-TL-UNK-021 | raw JSON over 16 KB | Event with 50 KB field | Deliver | Entry stored, payload ≤ 16 KB (*Assumption:* `raw` truncated with marker); no failure loop | Integration | §3.1 payload, Gaps |
| TC-TL-UNK-022 | Class-name humanisation | — | `PageFailed`, `IncidentResourceStatusChanged`, `ABTestEvent` | "Page failed", "Incident resource status changed", sensible split of acronyms | Unit | §6.2 step 1 |
| TC-TL-UNK-023 | WARN again after restart | Module restarted | Deliver unmapped class seen before restart | One new WARN | Integration | §6.2 step 3 |
| TC-TL-UNK-024 | OTHER raw payload protected | OTHER entry on INC-R | Non-member GET ?includeOther=true | 404 (raw never exposed) | API | NFR-08 |
| TC-TL-UNK-025 | Event serialisation failure | Event with non-serialisable field | Deliver | *Assumption:* OTHER entry with `raw` replaced by error marker; entry still created with actor/occurredAt | Unit | §6.2 step 2 |

### 2.5 Pinned chat messages (PIN)

`PinMessage(orgId, incidentId, source, channelId, messageId, permalink, text, postedAt, author: UserId|displayName, pinnedBy: Actor)` is called by `integrations` for the pin emoji reaction and the "Pin to timeline" message action (A5).

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-PIN-001 | Pin creates PINNED_MESSAGE at post time | Clock 10:30; INC-A | `pinMessage` source=slack, channel C1, message M1, postedAt 10:02, author Raj, pinnedBy UserActor(Ana) | type PINNED_MESSAGE, origin PINNED, `occurredAt=10:02`, `recordedAt=10:30`, `body`=text, payload `source=slack, channelId=C1, messageId=M1, permalink, authorUserId=Raj, authorDisplayName`; `dedupeKey="slack:C1:M1"`; `backdated=false` | Integration | §3.1, §4, FR-DOC-02, AC10 |
| TC-TL-PIN-002 | Pin publishes events | Same | Pin | One `TimelineEntryAdded{origin=PINNED, entryOccurredAt=10:02}`; one AE(CREATED) | Integration | §5, T4 |
| TC-TL-PIN-003 | Emoji reaction and message action both reach pinMessage | integrations contract stub | Simulate both Slack triggers on different messages | Two PINNED_MESSAGE entries, identical shape | Contract | FR-DOC-02, A5 |
| TC-TL-PIN-004 | Unmapped Slack author | Slack user has no Firebreak account | `pinMessage` author=displayName "ext-bob" only | payload `authorUserId` absent/null, `authorDisplayName="ext-bob"` | Integration | §3.3 PINNED_MESSAGE |
| TC-TL-PIN-005 | Unpin retracts | Pinned entry E | `unpinMessage` same source/channel/message | E `retracted=true`, `retractedAt=now`, `retractedBy` set; `TimelineEntryRetracted{entryId}`; AE; hidden from default GET | Integration | §4 unpinMessage, AC10 |
| TC-TL-PIN-006 | Pinned title/body editable | Pinned entry | PATCH `{title, body}` with If-Match | 200; version+1; `TimelineEntryEdited{changedFields=[title,body]}`; AE(UPDATED) | API | T3 |
| TC-TL-PIN-007 | Pinned entry retractable via REST | Pinned entry | DELETE /timeline/{id} `{reason}` by Raj | 2xx; retracted; `TimelineEntryRetracted{reason}` | API | §3.1 retracted "manual and pinned" |
| TC-TL-PIN-008 | Pinned text survives Slack outage | Pinned entry; Slack connector down | GET /timeline | `body` = text copied at pin time; no call to Slack | Integration | A5, NFR-02 |
| TC-TL-PIN-009 | Actor of pinned entry | pinnedBy UserActor(Ana), author Raj | Pin | *Assumption:* `actor = pinnedBy` (Ana); author kept in payload (Gaps) | Unit | §3.1 actor, §4 |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-PIN-010 | Pinning twice creates no duplicate | Entry for slack:C1:M1 | Call `pinMessage` again (same message, pinned by Raj) | Still one entry; no second `TimelineEntryAdded`; no second AE; returns existing view (*Assumption*) | Integration | T7, AC10 |
| TC-TL-PIN-011 | occurredAt of pinned entry not editable | Pinned entry | PATCH `{occurredAt}` | 422; unchanged; no events | API | T3 |
| TC-TL-PIN-012 | Pin for unknown incident | — | `pinMessage` incidentId random | `NotFoundException`; no entry | Integration | §4 |
| TC-TL-PIN-013 | Pin with orgId not matching incident | INC-A in O1 | `pinMessage` orgId=O2, incidentId=INC-A | *Assumption:* `NotFoundException`; no entry | Integration | NFR-08, Gaps |
| TC-TL-PIN-014 | No public REST pin endpoint in MVP | — | POST /timeline/pins; POST /timeline with `origin:"PINNED"` | 404/405 for pin path; POST /timeline creates only a MANUAL NOTE (or 422) | API | §7 "Pinning has no public REST endpoint" |
| TC-TL-PIN-015 | Unpin of never-pinned message | — | `unpinMessage` for slack:C9:M9 | *Assumption:* no-op, no events, no error | Integration | Gaps |
| TC-TL-PIN-016 | Unpinned entry still has fixed occurredAt | Unpinned entry | PATCH `{occurredAt}` | 422 | API | T3 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-PIN-020 | Message posted before detectedAt | detectedAt 10:00 | Pin message posted 09:40 | Accepted; ordered before the declaration entry | Integration | T1 |
| TC-TL-PIN-021 | Tie with automatic entry | Auto entry at 10:02:00 | Pin message postedAt 10:02:00 | Pinned entry after auto entry (higher sequence) | Integration | T1 |
| TC-TL-PIN-022 | Re-pin after unpin | Entry retracted via unpin | `pinMessage` same message | *Assumption:* existing entry un-retracted or no-op — never a second row (unique dedupeKey) | Integration | T7, Gaps |
| TC-TL-PIN-023 | Concurrent duplicate pins | — | Emoji reaction and message action for same message within 10 ms | Exactly one entry; the losing call returns the existing view without error | Integration | T7 |
| TC-TL-PIN-024 | Same messageId, different channels | — | Pin slack:C1:M1 and slack:C2:M1 | Two entries | Unit | §3.1 dedupeKey |
| TC-TL-PIN-025 | [v1] Teams pin via same API | v1 | `pinMessage` source=teams, same channel/message ids as an existing Slack pin | Separate entry, dedupeKey `teams:…` | Integration | §11 v1, D1 |
| TC-TL-PIN-026 | Very long chat message | Text 40,000 chars | `pinMessage` | *Assumption:* body truncated to 10,000 with marker; permalink keeps full message | Unit | §3.1 body, Gaps |
| TC-TL-PIN-027 | Markup / XSS in message text | Text `<script>alert(1)</script> *bold* :fire: 🚒` | Pin, then GET and render | Stored verbatim; JSON-escaped; UI renders as text, no script execution | API, E2E/UI | NFR-06 OWASP |
| TC-TL-PIN-028 | Slack message deleted after pinning | Pinned entry | Message deleted in Slack (no unpin) | Entry unchanged (timeline holds its own copy) | Integration | A5 |
| TC-TL-PIN-029 | Pin attempt on a message already deleted in Slack | Message gone | Reaction arrives at integrations | *Assumption:* integrations cannot copy text so `pinMessage` is not called; no entry (integrations-side contract test) | Contract | A5, Gaps |
| TC-TL-PIN-030 | Pin in restricted incident | INC-R | `pinMessage` | Entry stored; non-members get 404 (ACC) | Integration | FR-DEC-07 |
| TC-TL-PIN-031 | postedAt in the future (clock skew) | Clock 10:00 | postedAt 10:03 | *Assumption:* accepted as given (T6 applies to MANUAL only) — Gaps | Unit | T6, Gaps |
| TC-TL-PIN-032 | Unpin after edits | Pinned entry edited twice | `unpinMessage` | Retracted; edit history still in `/history` | Integration | T4 |
| TC-TL-PIN-033 | Author later anonymised | Pinned entry with `authorDisplayName="Raj Kumar"` | `UserAnonymised(Raj)` | `authorUserId` resolves to "Former user #N"; stored `authorDisplayName` handling per Gaps (PII) | Integration | B4, Gaps |

### 2.6 Manual entries incl. back-dated (MAN)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-MAN-001 | Create manual entry, default time | Clock 10:30; Raj Responder in INC-A | POST /timeline `{title:"Restarted pods", body:"…"}` | 201; type NOTE, origin MANUAL, `occurredAt=recordedAt=10:30`, `backdated=false`, `actor=UserActor(Raj)`, payload empty; `TimelineEntryAdded`; AE(CREATED) | API | FR-DOC-02, T8, §7 POST |
| TC-TL-MAN-002 | Back-dated 2 h | Clock 12:00; entries at 09:50 and 10:10 | POST `{title, occurredAt:"…T10:00:00Z"}` | 201; placed between 09:50 and 10:10; `backdated=true`; `recordedAt=12:00`; `TimelineEntryAdded{backdated=true, entryOccurredAt=10:00}` | API | AC5, T1 |
| TC-TL-MAN-003 | Before detectedAt allowed | detectedAt 10:00 | POST occurredAt 08:15 ("deploy v4.2") | 201; first entry in timeline | API | T6 "no lower bound" |
| TC-TL-MAN-004 | 59 s in the future accepted | Clock 10:00:00 | occurredAt 10:00:59 | 201; `backdated=false` | API | T6 |
| TC-TL-MAN-005 | Exactly now + 1 min accepted | Clock 10:00:00 | occurredAt 10:01:00 | 201 (≤ boundary) | Unit | T6 |
| TC-TL-MAN-006 | Seatless paged participant | Sam, no seat, active participant in INC-A | POST manual entry | 201; actor Sam | API | AC17, FR-ADM-06 |
| TC-TL-MAN-007 | Admin seat member | Ada | POST manual entry | 201 | API | §7 Responder* |
| TC-TL-MAN-008 | Title only | — | POST `{title:"x"}` | 201; `body=null` | API | §7 `body?` |
| TC-TL-MAN-009 | Max lengths accepted | — | title 200 chars, body 10,000 chars | 201; values stored intact | API | §3.1 |
| TC-TL-MAN-010 | Works while Slack is down | Slack connector failing | POST manual entry | 201; no dependency on integrations | Integration | NFR-02 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-MAN-020 | 5 min in the future rejected | Clock 10:00 | occurredAt 10:05 | 422 ApiError (details names `occurredAt`); no entry; no events | API | AC6, T6 |
| TC-TL-MAN-021 | 61 s in the future rejected | Clock 10:00:00 | occurredAt 10:01:01 | 422 | Unit | T6 |
| TC-TL-MAN-022 | Missing / blank title | — | `{body:"x"}`, `{title:""}`, `{title:"   "}` | *Assumption:* 422 (title required by `{title, body?, occurredAt?}`) | API | §7 |
| TC-TL-MAN-023 | Title 201 chars | — | POST | 422; no entry | API | §3.1 title ≤ 200 |
| TC-TL-MAN-024 | Body 10,001 chars | — | POST | 422; no entry | API | §3.1 body ≤ 10,000 |
| TC-TL-MAN-025 | Viewer cannot create | Vic Viewer, not paged | POST | 403 ApiError; no entry | API | §7 Responder* |
| TC-TL-MAN-026 | Non-member of restricted | Nia, INC-R | POST | 404 (no existence leak) | API | AC14, §7 |
| TC-TL-MAN-027 | Member with canView but not canEdit | IncidentAccess.canEdit=false | POST | 403 (*Assumption* on code) | API | §7 "+ canEdit" |
| TC-TL-MAN-028 | Malformed occurredAt | — | `occurredAt:"yesterday"`, `"2026-13-40T00:00Z"` | 400/422 ApiError (*Assumption*); no entry | API | common §3.6 |
| TC-TL-MAN-029 | Unauthenticated | No session / API key | POST | 401 | API | common §3.6 |
| TC-TL-MAN-030 | Hand-creating a typed entry | — | `{title, type:"SEVERITY_CHANGE", origin:"AUTOMATIC"}` | No non-NOTE/non-MANUAL entry results (see MOD-012) | API | T8 |
| TC-TL-MAN-031 | Cross-org incident | Olu (O2) | POST to INC-A | 404 | API | NFR-08 |
| TC-TL-MAN-032 | Unknown incident | — | POST /incidents/{random}/timeline | 404 | API | §7 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-MAN-040 | backdated boundary | Clock 10:00:00 | occurredAt 09:59:00 (exactly −60 s) vs 09:58:59 | First `backdated=false`; second `backdated=true` (strict `<`) | Unit | §3.1 backdated |
| TC-TL-MAN-041 | Offset timestamp normalised | — | occurredAt `2026-12-03T15:30:00+05:30` | Stored and returned as `2026-12-03T10:00:00Z` | API | common §3.6 |
| TC-TL-MAN-042 | DST transition | Browser TZ Europe/London on DST change day | Back-date to local 01:30 (ambiguous hour) via AddEntryForm | UTC instant sent explicitly; timezone shown in form; stored instant matches choice | E2E/UI | §8 AddEntryForm |
| TC-TL-MAN-043 | Very old date | — | occurredAt 1 year ago | 201 (no lower bound), `backdated=true` | API | T6 |
| TC-TL-MAN-044 | Unicode lengths | — | title of 200 emoji / combining characters | Accepted or rejected consistently per a documented length unit (Gaps); stored byte-exact | API | §3.1 |
| TC-TL-MAN-045 | XSS / HTML in title and body | — | `<img src=x onerror=alert(1)>` | Stored verbatim; returned JSON-escaped; rendered as text in TimelineEntryCard | API, E2E/UI | NFR-06 |
| TC-TL-MAN-046 | Same occurredAt as automatic entry | Auto entry at 10:00:00 | Manual occurredAt 10:00:00 | Manual after auto (sequence) | Integration | T1 |
| TC-TL-MAN-047 | Entry on Resolved/Closed incident | INC-A Closed | POST manual entry | *Assumption:* allowed (PIR preparation) — Gaps | API | Gaps |
| TC-TL-MAN-048 | Seatless participant who has left | Sam left (`isActiveParticipant=false`) | POST | *Assumption:* 403 | API | A2, FR-ADM-06 |
| TC-TL-MAN-049 | Double submit | — | Same POST twice within 100 ms | Two entries (no idempotency key in spec) — Gaps | API | Gaps |
| TC-TL-MAN-050 | SQL injection strings | — | title `'); DROP TABLE timeline_entry;--` | Stored verbatim; no DB effect | API | NFR-06 |
| TC-TL-MAN-051 | Null bytes / control chars | — | body containing `\u0000` | 422 or stripped consistently; never 500 (*Assumption*) | API | NFR-06 |

### 2.7 Editing and history (EDIT)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-EDIT-001 | Edit title of manual entry | Entry v1 title "Old" | PATCH `{title:"New"}`, If-Match 1 | 200; title "New"; version 2; `editedAt`, `editedBy` set; `TimelineEntryEdited{entryId, version=2, changedFields=[title]}`; AE(UPDATED) `before.title="Old"`, `after.title="New"` | API | AC7, T4, FR-DOC-03 |
| TC-TL-EDIT-002 | History returns originals | After EDIT-001 | GET /timeline/{id}/history | Contains original "Old" and current value, read via admin.api audit store | API | AC7, §7 history |
| TC-TL-EDIT-003 | Edit body of automatic entry | Auto ROLE_CHANGE entry | PATCH `{body:"clarification"}` | 200; payload unchanged; `editedAt` set (*edited* badge) | API | T3 |
| TC-TL-EDIT-004 | Edit title of automatic entry | Auto entry with generated title | PATCH `{title:"Rolled back (v4.2)"}` | 200; `sourceEvent`, `payload` unchanged | API | T3 |
| TC-TL-EDIT-005 | Edit manual occurredAt moves entry | Manual entry at 10:30 | PATCH `{occurredAt:"10:05"}` | 200; entry re-ordered to 10:05 position; changedFields [occurredAt] | API | T1, T3 |
| TC-TL-EDIT-006 | Multiple edits keep full history | Entry edited 3 times | GET /history | Original + 3 versions in chronological order with editor and time | API | NFR-07 |
| TC-TL-EDIT-007 | Seatless participant edits | Sam | PATCH manual entry | 200 | API | FR-ADM-06 |
| TC-TL-EDIT-008 | Edit body and title together | — | PATCH both | changedFields=[title, body]; one AE with both before/after | API | §5 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-EDIT-010 | occurredAt of automatic entry | Auto entry | PATCH `{occurredAt}` | 422; unchanged; no events | API | AC8, T3 |
| TC-TL-EDIT-011 | Concurrent edits, same version | Entry v3 | Two parallel PATCH with If-Match 3 | Exactly one 200 (v4); other 409 ApiError; one `TimelineEntryEdited`; one AE | API | AC9 |
| TC-TL-EDIT-012 | Stale If-Match | Entry v5 | PATCH If-Match 4 | 409; unchanged | API | §7 PATCH |
| TC-TL-EDIT-013 | Manual occurredAt edited into future | Clock 10:00 | PATCH `{occurredAt:"10:05"}` | 422 | API | T6 |
| TC-TL-EDIT-014 | Over-length title/body | — | title 201 / body 10,001 | 422 | API | §3.1 |
| TC-TL-EDIT-015 | Viewer edit | Vic | PATCH | 403 | API | §7 |
| TC-TL-EDIT-016 | Non-member restricted | Nia, INC-R entry | PATCH | 404 | API | AC14 |
| TC-TL-EDIT-017 | Entry of another incident | Entry of INC-C | PATCH /incidents/INC-A/timeline/{entryOfC} | 404 | API | NFR-08 |
| TC-TL-EDIT-018 | Unknown entry | — | PATCH random id | 404 | API | §7 |
| TC-TL-EDIT-019 | Missing If-Match | — | PATCH without header | *Assumption:* 428 or 400 ApiError; no change — Gaps | API | §7 |
| TC-TL-EDIT-020 | Non-editable field | — | PATCH `{type}` / `{payload}` / `{actor}` | 422 | API | T3, §7 |
| TC-TL-EDIT-021 | Title edit on pinned keeps payload | Pinned entry | PATCH title | payload `messageId/permalink` unchanged | Integration | T2 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-EDIT-030 | No-op edit | title "A" | PATCH `{title:"A"}` | *Assumption:* 200 without version bump or events — must be documented (Gaps) | API | Gaps |
| TC-TL-EDIT-031 | backdated recomputed on occurredAt edit | Manual entry `backdated=false` | PATCH occurredAt to 3 h earlier | *Assumption:* `backdated=true` afterwards (same formula vs recordedAt) | API | §3.1, Gaps |
| TC-TL-EDIT-032 | Edit a retracted entry | Retracted manual entry | PATCH title | *Assumption:* 409 — Gaps | API | Gaps |
| TC-TL-EDIT-033 | Clear body | body "x" | PATCH `{body:null}` | *Assumption:* body set to null, changedFields [body] | API | §3.1 nullable |
| TC-TL-EDIT-034 | Editor later anonymised | Ana edited, then anonymised | GET entry and /history | `editedBy` is UserId; name shows "Former user #N"; audit keeps id only | API | B4 |
| TC-TL-EDIT-035 | Audit store unavailable | admin.api history throws | GET /history | *Assumption:* 503 ApiError; GET /timeline still works | API | Gaps |
| TC-TL-EDIT-036 | History of an unedited entry | Fresh entry | GET /history | Only the CREATED record | API | §7 |
| TC-TL-EDIT-037 | If-Match formats | Entry v2 | `If-Match: 2`, `"2"`, `W/"2"` | Consistent handling per a documented format | API | §7 |
| TC-TL-EDIT-038 | Edit racing an automatic redaction | EVIDENCE entry v1 | `EvidenceRedacted` REMOVED applied, then PATCH If-Match 1 | 409 (*Assumption:* redaction bumps version) | Integration | T2, RED |
| TC-TL-EDIT-039 | Unicode / XSS in edited text | — | PATCH body with RTL override `‮` and script tag | Stored verbatim; rendered safely | E2E/UI | NFR-06 |

### 2.8 Annotations (ANN)

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-ANN-001 | Add annotation | Manual entry; Raj | POST /timeline/{id}/annotations `{text:"confirmed by logs"}` | 2xx; AnnotationView `id, author=Raj, text, createdAt`; `TimelineEntryAnnotated{entryId, annotationId}`; AE with after JSON | API | FR-DOC-03, §5, T4 |
| TC-TL-ANN-002 | Annotate automatic entry | Auto PAGE entry | POST annotation | 2xx (annotations allowed on all origins) | API | FR-DOC-03 |
| TC-TL-ANN-003 | Annotate pinned entry | Pinned entry | POST annotation | 2xx | API | FR-DOC-03 |
| TC-TL-ANN-004 | Entry GET includes annotations | 3 annotations | GET /timeline/{id} | Annotations in `createdAt` order | API | §7 GET entry |
| TC-TL-ANN-005 | Author edits own annotation | Raj's annotation | PATCH /annotations/{aid} `{text}` | 2xx; `editedAt` set; AE with before/after | API | §7 "author only (audited)" |
| TC-TL-ANN-006 | Seatless participant annotates | Sam | POST | 2xx | API | FR-ADM-06 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-ANN-010 | Text over 2,000 chars | — | 2,001 chars | 422 | API | §3.1 annotations |
| TC-TL-ANN-011 | Empty text | — | `{text:""}` | *Assumption:* 422 | API | Gaps |
| TC-TL-ANN-012 | Non-author edits annotation | Raj's annotation | Ana (and Admin Ada) PATCH | 403; unchanged | API | §7 author only |
| TC-TL-ANN-013 | Viewer annotates | Vic | POST | 403 | API | §7 |
| TC-TL-ANN-014 | Non-member restricted | Nia, INC-R | POST / PATCH | 404 | API | AC14 |
| TC-TL-ANN-015 | Annotation id of another entry | aid belongs to entry E2 | PATCH /timeline/E1/annotations/aid | 404 | API | §7 |
| TC-TL-ANN-016 | No annotation delete | — | DELETE /annotations/{aid} | 404/405; annotation kept | API | §7 (no endpoint) |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-ANN-020 | Exactly 2,000 chars | — | POST | 2xx | API | §3.1 |
| TC-TL-ANN-021 | Author lost Responder seat | Raj downgraded to Viewer | PATCH own annotation | *Assumption:* 403 unless still paged participant ("author only" vs Responder*) — Gaps | API | Gaps |
| TC-TL-ANN-022 | Annotate retracted entry | Retracted entry | POST annotation | *Assumption:* 409 — Gaps | API | Gaps |
| TC-TL-ANN-023 | Concurrent annotations | — | 10 parallel POSTs | 10 annotations, distinct ids; no 409 for annotations | Integration | §3.1 |
| TC-TL-ANN-024 | Event for annotation edit | Annotation edited | Observe events | *Assumption:* `TimelineEntryAnnotated` (or `Edited`) with annotationId — spec silent (Gaps); AE always present | Integration | §5, Gaps |
| TC-TL-ANN-025 | XSS / unicode | — | `<svg onload=…>` 🔥 | Stored verbatim, rendered as text | E2E/UI | NFR-06 |

### 2.9 Retraction (RET)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-RET-001 | Retract manual entry | Manual entry; Raj | DELETE /timeline/{id} `{reason:"duplicate"}` | 2xx; `retracted=true, retractedBy=Raj, retractedAt=now, reason`; `TimelineEntryRetracted{entryId, reason}`; AE with before/after | API | §3.1, §7 DELETE, T4 |
| TC-TL-RET-002 | Soft removal only | After RET-001 | Query DB; GET ?includeRetracted=true | Row exists; returned with retracted flag and reason | Integration | §3.1 "Soft removal" |
| TC-TL-RET-003 | Hidden by default | After RET-001 | GET /timeline | Entry absent | API | §4 includeRetracted default false |
| TC-TL-RET-004 | Retract pinned entry | Pinned | DELETE | 2xx | API | §3.1 |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-RET-010 | Retract automatic entry | Auto entry | DELETE | 409; not retracted; no events | API | AC8, T5 |
| TC-TL-RET-011 | Retract OTHER entry | OTHER entry (automatic) | DELETE | 409 | API | T5 |
| TC-TL-RET-012 | Retract auto NOTE (UpdateOverdue) | Auto NOTE | DELETE | 409 (NOTE type but AUTOMATIC origin) | API | T5 |
| TC-TL-RET-013 | Viewer | Vic | DELETE | 403 | API | §7 |
| TC-TL-RET-014 | Non-member restricted | Nia | DELETE | 404 | API | AC14 |
| TC-TL-RET-015 | Missing reason | — | DELETE without body | *Assumption:* 422 (body `{reason}`) — Gaps | API | §7 |
| TC-TL-RET-016 | Already retracted | Retracted entry | DELETE again | *Assumption:* 409 or idempotent 2xx without new events — Gaps | API | Gaps |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-RET-020 | PIR listAll excludes retracted | Retracted entry | `listAll(id, default filter)` | Excluded; included with `includeRetracted=true` | Integration | §4 |
| TC-TL-RET-021 | Catch-up returns retraction | Client last seen 10:00; retraction 10:05 | GET ?changedSince=10:00&includeRetracted=true | Retracted entry returned so client can remove it (*Assumption* on changedSince semantics) | API | §7 real-time push |
| TC-TL-RET-022 | Long / unicode reason | reason 5,000 chars, emoji | DELETE | Accepted or 422 per a defined limit (none in spec — Gaps) | API | Gaps |
| TC-TL-RET-023 | Retracted entry keeps annotations | Entry with annotations | Retract; GET ?includeRetracted=true | Annotations preserved | API | §3.1 |

### 2.10 Evidence redaction (RED)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-RED-001 | REMOVED scrubs label, url, title | EVIDENCE entry label "cust-email.png", url | `EvidenceRedacted{evidenceId, mode=REMOVED, reason}` | payload `label`, `url` and `title` = "Redacted evidence"; payload `redacted=true`; `evidenceId`, `kind` unchanged | Integration | T2 exception, NFR-08, Q7 |
| TC-TL-RED-002 | Redaction audit holds no removed values | Same | Inspect AE | AE has who, when, `evidenceId`, reason only; no old label/url/title in `before`/`after` | Integration | T4, Q7 |
| TC-TL-RED-003 | PARTIAL is a no-op | EVIDENCE entry | `EvidenceRedacted{mode=PARTIAL}` | Entry unchanged; no TimelineEntry AE; no `TimelineEntryEdited` | Integration | T2 |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-RED-010 | Unknown evidenceId | No matching entry | `EvidenceRedacted` REMOVED | No change, no error loop | Integration | T2 |
| TC-TL-RED-011 | Only redaction may change payload | EVIDENCE entry | PATCH `{payload:{label:"x"}}` | 422 | API | T2 |
| TC-TL-RED-012 | Redaction touches only EVIDENCE entries | Annotations / notes mention the evidence label | REMOVED | Other entries/annotations untouched (*Assumption*; Gaps on PII in free text) | Integration | T2, Gaps |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-RED-020 | Redaction redelivered | Already redacted | Same event again | No further change; one AE total | Integration | T7 |
| TC-TL-RED-021 | Redaction before attach (out of order) | — | `EvidenceRedacted` then `EvidenceAttached` | *Assumption:* final entry is redacted — Gaps | Integration | §6.3, Gaps |
| TC-TL-RED-022 | History after redaction | Entry created then redacted | GET /history | Must not return removed label/url — conflicts with CREATED audit `after` JSON (Gaps) | API | T4, Gaps |
| TC-TL-RED-023 | Redaction after user title edit | Title edited by user | REMOVED | Title replaced with "Redacted evidence" (*Assumption*) | Integration | T2 |
| TC-TL-RED-024 | Redaction push | REMOVED applied | Observe events | *Assumption:* `TimelineEntryEdited{changedFields=[title,payload]}` pushed so viewers refresh — Gaps | Integration | §5, Gaps |
| TC-TL-RED-025 | No OTHER entry leaks removed values | — | Deliver `EvidenceRedacted` | No OTHER entry whose `raw` JSON holds removed values — Gaps | Integration | Gaps, NFR-08 |

### 2.11 Key timestamps and TTA / TTM / TTR (KTS)

Raw `detectedAt`, `declaredAt`, `mitigatedAt`, `resolvedAt` come from the `incident.api` stub; `acknowledgedAt` and durations are timeline's (§3.2).

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-KTS-001 | Worked example | incident.api: detected 10:00, declared 10:04 by UserActor | Deliver `IncidentDeclared`, `PageAcknowledged` (10:03), `IncidentStateChanged` →Mitigated (10:40), →Resolved (11:10) | `acknowledgedAt=10:03`; `tta=PT3M`, `ttm=PT40M`, `ttr=PT1H10M`; `KeyTimestampsUpdated` per change | Integration | AC11, FR-DOC-04 |
| TC-TL-KTS-002 | Manual declaration counts as ack | Manual declaration by UserActor at 10:00 (`detectedAt=declaredAt`), no page | Deliver `IncidentDeclared` | `acknowledgedAt=declaredAt`; `tta=PT0S` (not null) | Integration | AC12, C7 |
| TC-TL-KTS-003 | System promotion, no ack | Declared by SystemActor, no page ack | Deliver `IncidentDeclared` | `acknowledgedAt=null`, `tta=null` | Integration | AC12, C7 |
| TC-TL-KTS-004 | User promotion earlier than page ack | Alert detected 10:00; promoted by user 10:04; ack 10:06 | Deliver `IncidentDeclared`, `PageAcknowledged` | `acknowledgedAt=10:04`; `tta=PT4M`; ack at 10:06 does not change it | Integration | AC12, C7 |
| TC-TL-KTS-005 | System promotion, page ack sets it | Detected 10:00; promoted by SystemActor 10:01; ack 10:06 | Deliver both | `acknowledgedAt=10:06`; `tta=PT6M` | Integration | §3.2, C7 |
| TC-TL-KTS-006 | Earliest ack wins | Ack at 10:03 recorded | Deliver `PageAcknowledged` 10:08 | `acknowledgedAt` stays 10:03; no `KeyTimestampsUpdated`; no AE | Integration | §6.3 |
| TC-TL-KTS-007 | Re-open clears resolve, re-resolve sets it | Resolved 11:10 | Re-open (incident.api `resolvedAt=null`), then resolve 12:00 | After re-open `resolvedAt=null, ttr=null`; after re-resolve `resolvedAt=12:00`, `ttr` from 12:00; two `KeyTimestampsUpdated` | Integration | AC13 |
| TC-TL-KTS-008 | False-alarm flag | Mitigated incident | Resolve `falseAlarm=true`; re-open; resolve `falseAlarm=false` | `excludedFromMetrics` true → false → false; each change publishes `KeyTimestampsUpdated`; timestamps kept | Integration | AC19, C3 |
| TC-TL-KTS-009 | Declined incident excluded | Triage item declined | Deliver `IncidentStateChanged` →Declined | `excludedFromMetrics=true`; timestamps kept | Integration | §3.2 |
| TC-TL-KTS-010 | Correction recomputes | mitigated 10:40 | `KeyTimestampsCorrected` (incident.api now 10:35) | `mitigatedAt=10:35`, `ttm=PT35M`; `KeyTimestampsUpdated`; AE(UPDATED, "KeyTimestamps") | Integration | Q4, §6.1 |
| TC-TL-KTS-011 | detectedAt correction recomputes all | detected 10:00 → 09:50 | `KeyTimestampsCorrected` | `tta`, `ttm`, `ttr` all +10 min | Integration | §3.2 |
| TC-TL-KTS-012 | REST read | KTS from KTS-001 | GET /key-timestamps | 200; timestamps ISO-8601 UTC; durations `PT3M`, `PT40M`, `PT1H10M`; `excludedFromMetrics=false` | API | §7 |
| TC-TL-KTS-013 | Audit on KTS change | Any change | Inspect AE | `entityType="KeyTimestamps"`, before/after JSON | Integration | §5, NFR-07 |
| TC-TL-KTS-014 | Mitigated skipped | incident.api sets `mitigatedAt` on direct →Resolved | Resolve from Investigating | `mitigatedAt=resolvedAt`; `ttm=ttr` | Integration | A1 |
| TC-TL-KTS-015 | Durations null while open | Declared only | GET /key-timestamps | `ttm=null`, `ttr=null` | API | §3.2 |
| TC-TL-KTS-016 | incident.api is source of truth | Event carries 10:40; incident.api returns 10:41 | Deliver `IncidentStateChanged` →Mitigated | `mitigatedAt=10:41` (re-read, not taken from event) | Integration | §3.2 design decision |
| TC-TL-KTS-017 | updatedAt advances | — | Any change | `updatedAt` = clock at change | Unit | §3.2 |
| TC-TL-KTS-018 | KeyTimestampQueries.get for pir | KTS exists | `get(INC-A)` | Same values as REST | Integration | §4, FR-DOC-05 |
| TC-TL-KTS-019 | [v1] findResolvedBetween | 3 incidents resolved 1, 5, 9 Dec in O1; 1 in O2 | `findResolvedBetween(O1, 2 Dec, 8 Dec)` | Only the 5 Dec incident; includes `excludedFromMetrics` | Integration | §4, FR-RPT-02 |
| TC-TL-KTS-020 | [v1] Bulk page for rebuild | 250 incidents in O1 | `page(O1, empty, 100)` repeatedly | 100/100/50; stable cursor; no dup/gap; O1 only | Integration | §4, H4 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-KTS-030 | No publish when nothing changed | — | `IncidentStateChanged` Investigating→Identified | STATE_CHANGE entry created; no `KeyTimestampsUpdated`; no KTS AE | Integration | §6.3 "on change" |
| TC-TL-KTS-031 | KTS not writable over REST | — | PUT/PATCH/POST /key-timestamps | 405; nothing changed | API | §7, ownership §3.2 |
| TC-TL-KTS-032 | Restricted / cross-org | Nia on INC-R; Olu on INC-A | GET /key-timestamps | 404 | API | AC14 |
| TC-TL-KTS-033 | Timeline never writes incident timestamps | — | Any KTS flow | No call to an incident write API (verified by mock) | Integration | §1 out of scope |
| TC-TL-KTS-034 | Non-human page ack | `PageAcknowledged` with IntegrationActor | Deliver | *Assumption:* counts (ack made by a person in the on-call tool) — Gaps | Integration | C7, Gaps |
| TC-TL-KTS-035 | [v1] findResolvedBetween excludes open | Open incident in range | Query | Not returned | Integration | §4 |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-KTS-040 | Ack before declaration arrives | — | `PageAcknowledged` delivered before `IncidentDeclared` | *Assumption:* ack kept; final `acknowledgedAt` correct after declaration — Gaps | Integration | §6.3, Gaps |
| TC-TL-KTS-041 | Ack before detectedAt | ack 09:58, detected 10:00 | Deliver | Negative TTA handling undefined — Gaps (*Assumption:* clamp to PT0S) | Unit | Gaps |
| TC-TL-KTS-042 | Ack redelivered | — | Same eventId twice | One PAGE entry; KTS unchanged after first | Integration | T7 |
| TC-TL-KTS-043 | Ack after re-open | acknowledged 10:03; re-opened | New `PageAcknowledged` 13:00 | `acknowledgedAt` stays 10:03 | Integration | §3.2 "first" |
| TC-TL-KTS-044 | Several re-open cycles | — | Resolve/re-open ×3 | `resolvedAt` = latest; `excludedFromMetrics` from latest resolution | Integration | §3.2, A1 |
| TC-TL-KTS-045 | Re-open from PIR | INC in PIR | `IncidentStateChanged` →Investigating | `resolvedAt=null`, `ttr=null`; event published | Integration | L1 |
| TC-TL-KTS-046 | Duration > 24 h | Resolved 30 h after detection | GET | `ttr=PT30H` (ISO-8601; format choice documented) | API | §7 |
| TC-TL-KTS-047 | Concurrent lifecycle + ack | — | `IncidentStateChanged` and `PageAcknowledged` processed in parallel | Final KTS has both changes; no lost update | Integration | §6.3 |
| TC-TL-KTS-048 | Correction of detectedAt after declaration-ack | Manual declaration, ack=declaredAt | Correct detectedAt earlier | `acknowledgedAt` unchanged; `tta` grows — *Assumption* — Gaps | Integration | Gaps |
| TC-TL-KTS-049 | [v1] findResolvedBetween boundaries | Resolved exactly at `from` and `to` | Query | Inclusive/exclusive per a documented rule — Gaps | Integration | Gaps |
| TC-TL-KTS-050 | Incident with no KTS yet | Triage item only | GET /key-timestamps | *Assumption:* 200 with nulls — Gaps | API | Gaps |

### 2.12 Action links [v1] (LINK)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-LINK-001 | Link action | Action A1 in INC-A | POST /timeline/{e}/actions/A1 | 2xx; `relatedActionIds` has A1; `TimelineEntryEdited`; AE | API | §7, FR-ACT-03 |
| TC-TL-LINK-002 | Unlink action | A1 linked | DELETE /timeline/{e}/actions/A1 | 2xx; removed; `TimelineEntryEdited`; AE | API | §7 |
| TC-TL-LINK-003 | Filter by action | A1 linked to 2 entries | GET /timeline?actionId=A1; `linkedTo(INC-A, A1)` | Exactly those 2, T1 order | API | §7, §4, Q2 |
| TC-TL-LINK-004 | Link to automatic entry | Auto entry | POST link | 2xx (`relatedActionIds` not an immutable field) | API | T2 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-LINK-010 | Action in other incident | A9 in INC-C | POST link | 404; no events | API | §7 |
| TC-TL-LINK-011 | Unknown action | — | POST random id | 404 | API | §3.1 |
| TC-TL-LINK-012 | Viewer / non-member | Vic; Nia on INC-R | POST link | 403; 404 | API | §7 |
| TC-TL-LINK-013 | actions.api unavailable | Stub throws | POST link | *Assumption:* 503; no link — Gaps | API | Gaps |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-LINK-020 | Link twice | A1 linked | POST again | *Assumption:* idempotent, no new event — Gaps | API | Gaps |
| TC-TL-LINK-021 | Unlink not-linked | — | DELETE | *Assumption:* 404 or no-op — Gaps | API | Gaps |
| TC-TL-LINK-022 | Link on retracted entry | Retracted | POST | *Assumption:* 409 — Gaps | API | Gaps |
| TC-TL-LINK-023 | ACTION entry auto-link | `ActionCreated` entry | GET ?actionId= | Spec silent whether ACTION entries count as linked — Gaps | API | Gaps |

### 2.13 Reads, filtering and paging (QRY)

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-QRY-001 | Default list | 120 entries incl. OTHER and retracted | GET /timeline | 50 items, asc, no OTHER, no retracted; `nextCursor` set | API | §7 |
| TC-TL-QRY-002 | Max limit | — | `limit=200` | ≤ 200 items | API | §7 |
| TC-TL-QRY-003 | Descending | — | `order=desc` | Reverse of T1 order; cursor works backwards | API | §7 |
| TC-TL-QRY-004 | Type filter | — | `types=PAGE,UPDATE` | Only those types | API | §4 |
| TC-TL-QRY-005 | Origin filter | — | `origin=MANUAL` | Only manual | API | §7 |
| TC-TL-QRY-006 | Time window | — | `from=10:00&to=11:00` | Only `occurredAt` in window | API | §7 |
| TC-TL-QRY-007 | changedSince | Entries added/edited/annotated/retracted around 10:05 | `changedSince=10:05` | Entries changed after 10:05 incl. back-dated ones (*Assumption:* by recordedAt/editedAt) | API | §7 push catch-up |
| TC-TL-QRY-008 | Single entry | — | GET /timeline/{id} | Full entry incl. annotations, `recordedAt`, `backdated`, `editedAt`, `version` | API | §7 |
| TC-TL-QRY-009 | listAll for PIR | 6,000 entries | `listAll(id, filter)` | Full ordered list, no paging | Integration | §4, FR-DOC-05 |
| TC-TL-QRY-010 | get across incidents | Entry of INC-C | `get(INC-A, e)` | `Optional.empty()` | Integration | §4 |
| TC-TL-QRY-011 | Combined filters with cursor | — | types + origin + from/to + cursor | Filters applied on every page; no leak | API | §7 |
| TC-TL-QRY-012 | Actor names resolved | — | GET | Display names via admin.api | API | §9 |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-QRY-020 | limit above max | — | `limit=201` | *Assumption:* 422 (or clamp to 200) — Gaps | API | §7 |
| TC-TL-QRY-021 | limit 0 / negative / non-numeric | — | GET | 400/422 ApiError | API | §7 |
| TC-TL-QRY-022 | Tampered cursor | — | `cursor=garbage` | 400/422, not 500 | API | §7 |
| TC-TL-QRY-023 | Unknown type / origin / order | — | `types=FOO`, `order=sideways` | 400/422 | API | §4 |
| TC-TL-QRY-024 | from after to | — | `from=11:00&to=10:00` | *Assumption:* 422 or empty — Gaps | API | Gaps |
| TC-TL-QRY-025 | Unknown entry | — | GET /timeline/{random} | 404 | API | §7 |
| TC-TL-QRY-026 | Cursor from another incident | Cursor from INC-C | GET INC-A with it | Only INC-A data; no leak | API | NFR-08 |
| TC-TL-QRY-027 | Injection in filters | — | `types=PAGE';--`, `actionId=1 OR 1=1` | 400/422; no DB effect | API | NFR-06 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-QRY-030 | Stable paging while inserting | 5,000 entries; writer adds 1 entry/100 ms | Page through with `limit=200` | No duplicates, no gaps among entries that existed at start | API | AC16 |
| TC-TL-QRY-031 | Back-dated insert behind cursor | Paging in progress | Add back-dated entry before cursor | Not returned by later pages; returned by `changedSince` catch-up | API | §7, AC16 |
| TC-TL-QRY-032 | Empty timeline | — | GET | `items=[]`, `nextCursor=null` | API | §7 |
| TC-TL-QRY-033 | Last page | — | Page to the end | `nextCursor=null` | API | §7 |
| TC-TL-QRY-034 | Page boundary inside tie | 10 entries same occurredAt, `limit=4` | Page | 4/4/2, no dup/skip (cursor includes sequence) | API | §7 cursor |
| TC-TL-QRY-035 | includeOther with types | — | `includeOther=true&types=OTHER,NOTE` | OTHER and NOTE only | API | §4 |
| TC-TL-QRY-036 | Timestamps in UTC | — | GET | All instants ISO-8601 with `Z` | API | common §3.6 |
| TC-TL-QRY-037 | Anonymised actor display | Actor anonymised | GET | "Former user #N"; id unchanged | API | B4 |

### 2.14 Access control and isolation (ACC)

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-ACC-001 | Member of restricted sees everything | Ana in INC-R | Call every §7 endpoint | Normal responses | API | AC14 |
| TC-TL-ACC-002 | Viewer reads normal incident | Vic | GET /timeline, /{id}, /history, /key-timestamps | 200 | API | §7 Viewer + canView |
| TC-TL-ACC-003 | Admin break-glass | Ada adds self to INC-R with reason (incident) | GET /timeline | 200 after membership; 404 before | API | B6 |
| TC-TL-ACC-004 | Seatless paged participant writes | Sam | POST, PATCH, annotate, DELETE | Allowed (`isActiveParticipant=true`) | API | FR-ADM-06, AC17 |
| TC-TL-ACC-005 | API-key caller | Valid API key with Responder rights | POST manual entry | 201; actor per RequestContext | API | common §3.6 |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-ACC-010 | Non-member gets 404 everywhere | Nia, INC-R | GET list, GET entry, history, POST, PATCH, annotations POST/PATCH, DELETE, action link, key-timestamps | 404 on all; body identical to a non-existent incident | API | AC14, §7 |
| TC-TL-ACC-011 | Viewer cannot write | Vic | POST, PATCH, annotate, DELETE, link | 403 | API | §7 |
| TC-TL-ACC-012 | Cross-org | Olu (O2) | Any INC-A endpoint | 404 | API | NFR-08 |
| TC-TL-ACC-013 | Unauthenticated / revoked key | — | Any endpoint | 401 | API | common §3.6 |
| TC-TL-ACC-014 | Membership removed | Raj removed from INC-R | GET /timeline | 404 from next call | API | FR-DEC-07 |
| TC-TL-ACC-015 | Incident made restricted | INC-A becomes restricted | Vic GET | 404 for existing and new entries | API | FR-DEC-07 |
| TC-TL-ACC-016 | Admin not member | Ada, no break-glass | GET INC-R | 404 | API | B6 |
| TC-TL-ACC-017 | Seatless user not paged | No seat, not participant | POST | 403 | API | FR-ADM-06 |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-ACC-020 | Restricted made normal | INC-R made normal (B7) | Vic GET | 200 | API | B7 |
| TC-TL-ACC-021 | Entry id guessing | Entry of INC-R | GET /incidents/INC-A/timeline/{entryOfR} | 404 | API | NFR-08 |
| TC-TL-ACC-022 | No restricted data in push to non-members | Nia subscribes to `incident.INC-R.timeline` | Add entry to INC-R | Subscription refused; Nia receives nothing | E2E/UI | NFR-08, A6 |
| TC-TL-ACC-023 | Removed member's live subscription | Raj subscribed; then removed | Add entry | Raj receives nothing after removal | E2E/UI | A6 |
| TC-TL-ACC-024 | Timing oracle | — | Compare latency of 404 for restricted vs non-existent | No significant difference | NFR | NFR-08 |

### 2.15 Published events and real-time push (PUB)

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-PUB-001 | TimelineEntryAdded fields | — | Create any entry | `orgId, incidentId, actor, occurredAt, entryId, sequence, type, origin, entryOccurredAt, title, backdated` | Contract | §5 |
| TC-TL-PUB-002 | TimelineEntryEdited fields | — | Edit | `entryId, version, changedFields` | Contract | §5 |
| TC-TL-PUB-003 | TimelineEntryAnnotated fields | — | Annotate | `entryId, annotationId` | Contract | §5 |
| TC-TL-PUB-004 | TimelineEntryRetracted fields | — | Retract | `entryId, reason` | Contract | §5 |
| TC-TL-PUB-005 | KeyTimestampsUpdated fields | — | KTS change | `detectedAt, declaredAt, acknowledgedAt, mitigatedAt, resolvedAt, tta, ttm, ttr, excludedFromMetrics` | Contract | §5 |
| TC-TL-PUB-006 | Relay topic | App relay running | Add entry | Delivered on `incident.{incidentId}.timeline` | E2E/UI | §7 |
| TC-TL-PUB-007 | Reconnect catch-up | Client offline 30 s, 5 changes made | Reconnect; GET ?changedSince=last seen | All 5 changes recovered | E2E/UI | §7 |
| TC-TL-PUB-008 | One AuditEvent per change | — | Create, edit, annotate, retract, KTS change | Exactly one AE each, correct `entityType` | Integration | §5, T4 |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-PUB-010 | No events on failed command | — | Rejected POST/PATCH/DELETE (422/409/403/404) | No timeline event, no AE | Integration | §5 |
| TC-TL-PUB-011 | No events on duplicate | — | Redelivered event / repeat pin | No event | Integration | T7 |
| TC-TL-PUB-012 | Nothing posted to Slack | Slack stub records calls | Create entries of every origin, edit, retract | Zero Slack calls from timeline; timeline has no dependency on `integrations` | Contract | AC20, G1 |
| TC-TL-PUB-013 | Events not published on rollback | Insert fails after mapping | Deliver event | No `TimelineEntryAdded` (publication is transactional) | Integration | common §3.3 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-PUB-020 | Push payload size | 200-char 4-byte unicode title, 10,000-char body | Create | `TimelineEntryAdded` serialised ≤ 4 KB; body not included | Contract | NFR-05 |
| TC-TL-PUB-021 | Push for back-dated entry | Back-dated entry | Observe client | Inserted at correct position by `entryOccurredAt`/`sequence` | E2E/UI | T1, §8 |
| TC-TL-PUB-022 | Push events out of order | Edited arrives before Added at client | Client handling | Client reconciles via GET (no crash) | E2E/UI | §8 useTimeline |
| TC-TL-PUB-023 | Events never recorded by timeline itself | — | Count entries after 100 timeline events | No extra entries | Integration | §5 rule, AC4 |

### 2.16 Frontend (UI)

#### 2.16.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-UI-001 | Live insert in position | Panel open | Another user adds back-dated entry | Appears in T1 position without reload | E2E/UI | §8 TimelinePanel, NFR-03 |
| TC-TL-UI-002 | "N new entries" pill | Scrolled away | 3 entries arrive | Pill "3 new entries"; click scrolls | E2E/UI | §8 |
| TC-TL-UI-003 | Badges | Entries edited, back-dated, pinned, retracted (with toggle), false-alarm resolution, overdue note | View | Badges *edited*, *back-dated (added HH:MM)*, *pinned*, *retracted*, *false alarm*, *overdue* | E2E/UI | §8 TimelineEntryCard, C3, E5 |
| TC-TL-UI-004 | Time display | Browser TZ Asia/Kolkata | Hover time | Local time shown; UTC on hover | E2E/UI | §8 |
| TC-TL-UI-005 | Filters | — | Type chips, origin, "show system events" | Requests `types`, `origin`, `includeOther=true` | E2E/UI | §8 TimelineFilters |
| TC-TL-UI-006 | AddEntryForm back-dating | — | Pick date/time | Timezone shown; future > 1 min blocked with message from 422 | E2E/UI | §8, AC6 |
| TC-TL-UI-007 | EditEntryDialog fields | Auto, pinned, manual entries | Open dialog | occurredAt editable only for manual | E2E/UI | T3 |
| TC-TL-UI-008 | Edit conflict | Two tabs editing | Save second | Conflict message, reload offered (409) | E2E/UI | AC9 |
| TC-TL-UI-009 | EntryHistoryDrawer | Edited entry | Open | Original and past values | E2E/UI | §8, AC7 |
| TC-TL-UI-010 | AnnotationThread | — | Add; edit own; others' read-only | Edit control only on own annotations | E2E/UI | §8 |
| TC-TL-UI-011 | KeyTimestampsStrip | AC11 data | View | Detected → Declared → Acknowledged → Mitigated → Resolved; TTA/TTM/TTR; tooltip says what set Acknowledged | E2E/UI | §8, C7 |
| TC-TL-UI-012 | Excluded notice | False-alarm resolution | View strip | "Excluded from metrics (false alarm)" | E2E/UI | §8, C3 |
| TC-TL-UI-013 | TimelinePage | — | Route `timeline/:incidentId`; print preview | Full-screen panel; print-friendly | E2E/UI | §8 |
| TC-TL-UI-014 | Reconnect catch-up | Network drop 20 s | Restore | `useTimeline` calls `changedSince`; list matches server | E2E/UI | §7, §8 |

#### 2.16.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-UI-020 | Viewer sees no write controls | Vic | Open panel | No add/edit/retract/annotate controls | E2E/UI | §7 |
| TC-TL-UI-021 | No retract on automatic entries | Responder | Entry menu | Retract hidden/disabled for AUTOMATIC | E2E/UI | T5 |
| TC-TL-UI-022 | Restricted incident non-member | Nia | Open INC-R timeline URL | No timeline shown; not-found view | E2E/UI | §8 |
| TC-TL-UI-023 | Script content rendered inert | XSS entries | View | No script runs; text shown literally | E2E/UI | NFR-06 |

#### 2.16.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-UI-030 | Virtualised 5,000 entries | Seeded | Scroll top to bottom | Smooth scrolling; DOM bounded | E2E/UI | §8, NFR-03 |
| TC-TL-UI-031 | Accessibility | — | axe-core, keyboard-only, screen reader | WCAG 2.1 AA; new entries announced `aria-live="polite"`; all actions by keyboard | E2E/UI | NFR-10 |
| TC-TL-UI-032 | Mobile | 375×812 | Add entry, filter, read KTS | Usable, no horizontal scroll | E2E/UI | NFR-09 |
| TC-TL-UI-033 | RTL / emoji / long words | — | View | Layout intact, text wraps | E2E/UI | §8 |

---

## 3. Event contract tests (consumed + published)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-CON-001 | Consumed events implement IncidentEvent | Classpath of all modules | ArchUnit over the 18 `IncidentEvent`s in §6.1 | Each has `eventId()`, `orgId()`, `incidentId()`, `actor()`, `occurredAt()` | Contract | common §2, A1–A4 |
| TC-TL-CON-002 | ComponentStateChanged is a DomainEvent with nullable incidentId | — | Reflection | Not an `IncidentEvent`; has `incidentId` (nullable); own listener exists | Contract | §6.1 |
| TC-TL-CON-003 | Required mapper fields present | — | Per event: `IncidentStateChanged.falseAlarm`, `RoleHandedOver` note, `PageAcknowledged` ackAt/acknowledgedBy, `StatusUpdatePublished`/`PublicUpdatePublished` `updateId, audience, author, excerpt`, `UpdateOverdue.dueAt`, `ActionCreated` kind/owner, `EvidenceAttached` kind/label/url | Fields exist with expected types (fails build when owner renames) | Contract | §3.3, A1–A4 |
| TC-TL-CON-004 | Hidden events return false | — | Instantiate `PirSectionEdited`, `PirCommentAdded`, `PirStatusChanged`, `ContributingFactorsChanged`, `UpdateReminderSent`, `PirDueSoon`, `PirOverdue`, `PirExported` | `timelineVisible()==false` | Contract | G2, E5, A8 |
| TC-TL-CON-005 | Event names match owner specs | — | Compare mapper registry with common §3.8 catalog | Every mapped class exists in its owner's `api.events` | Contract | A7 |
| TC-TL-CON-006 | Published events are records in api.events | — | ArchUnit | 5 records in `com.firebreak.timeline.api.events`, past-tense names, implement `IncidentEvent`, `timelineVisible()==false` | Contract | §5, common §3.3 |
| TC-TL-CON-007 | Published events marked pushed | — | Inspect relay marker | All 5 marked for app relay | Contract | §5, NFR-03 |
| TC-TL-CON-008 | AuditEvent shape | — | Capture AE for each change kind | `orgId, actor, entityType, entityId, action, before, after, occurredAt`; entityType "TimelineEntry"/"KeyTimestamps" | Contract | common §2, §5 |
| TC-TL-CON-009 | PinMessage contract with integrations | — | Consumer-driven contract | Fields `orgId, incidentId, source, channelId, messageId, permalink, text, postedAt, author, pinnedBy` | Contract | §4, A5 |
| TC-TL-CON-010 | KeyTimestampsUpdated consumed by pir/reporting | — | Contract with consumers | Fields and ISO-8601 durations / `Duration` types agreed | Contract | §5 |
| TC-TL-CON-011 | Module dependencies | — | `ModuleStructureTest` | timeline depends only on common, admin, incident, people, context, comms, statuspage, actions; not catalog, not integrations | Contract | §9, common §3.2, AC20 |
| TC-TL-CON-012 | No SPIs declared | — | ArchUnit | No `timeline.api.spi` package | Contract | §4 |
| TC-TL-CON-013 | [Later] TimelineDigestSource | Later phase | `digest(INC-A, upTo)` | Digest built only from entries `occurredAt ≤ upTo`, no retracted, restricted handled by caller | Contract | §4, FR-CTX-09 |
| TC-TL-CON-014 | Uses Clock, never Instant.now() | — | ArchUnit / grep rule | No `Instant.now()` in module | Contract | common §2 |
| TC-TL-CON-015 | Shared DTO types | — | Frontend build | Timeline DTOs exported from `@firebreak/shared` and match REST JSON | Contract | §8 |

---

## 4. Non-functional tests

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-TL-NFR-001 | End-to-end propagation | 500 subscribed browsers/WebSocket clients on one incident | Commit source transaction (e.g. `RoleAssigned`) 200 times | Entry received by every viewer < 2 s p95 after commit | NFR | AC15, NFR-03, NFR-05 |
| TC-TL-NFR-002 | First page latency | Incident with 5,000 entries | 1,000 GET /timeline (first page) | < 300 ms p95 | NFR | §10 NFR-03 |
| TC-TL-NFR-003 | 50 concurrent incidents | 50 incidents in one org, steady event load | Run 30 min | NFR-001/002 targets hold; no listener backlog growth | NFR | NFR-05 |
| TC-TL-NFR-004 | Listener cost | — | Trace a non-lifecycle and a lifecycle event | One insert + one publish; only lifecycle events make one `incident.api` read | NFR | §10 NFR-03 |
| TC-TL-NFR-005 | Index present | — | `EXPLAIN` the list query | Uses index on `(incident_id, occurred_at, sequence)` | NFR | NFR-05 |
| TC-TL-NFR-006 | Push payload ≤ 4 KB | Max-length data | Measure all 5 events | ≤ 4 KB each | NFR | NFR-05 |
| TC-TL-NFR-007 | Audit completeness | Scripted session of 200 mixed changes | Compare changes vs captured AEs | 1:1; every edit has before/after; originals recoverable via /history | NFR | NFR-07, T4 |
| TC-TL-NFR-008 | Audit immutability | — | Inspect module | Timeline has no code path to update/delete audit records; /history read-only | NFR | NFR-07 |
| TC-TL-NFR-009 | Degraded mode | Slack and all integrations down | Manual entries, edits, retracts, automatic entries | All work; only pins stop | NFR | NFR-02 |
| TC-TL-NFR-010 | Stateless multi-node | 2 app nodes | Write on node A, subscriber on node B | Push arrives < 2 s; no node-local state | NFR | NFR-01, K1 |
| TC-TL-NFR-011 | Redelivery storm | Event registry replays 10,000 events | Replay | No duplicates; throughput stable | NFR | T7 |
| TC-TL-NFR-012 | Evidence links only | — | Scan DB columns after evidence events | No file content/binary stored | NFR | NFR-06 |
| TC-TL-NFR-013 | OWASP checks | — | DAST on all endpoints | No injection, XSS, IDOR findings | NFR | NFR-06 |
| TC-TL-NFR-014 | Retention [Later] | Org retention policy | Purge job | Entries purged per incident only | NFR | NFR-11 |
| TC-TL-NFR-015 | Incident page load | 5,000-entry incident | Load page | < 2 s p95 | NFR | NFR-03 |

---

## 5. Acceptance criteria traceability

| AC | Summary | Test IDs |
|----|---------|----------|
| 1 | Each §6.1 event → one entry of mapped type, occurredAt and actor | AUTO-001…022, AUTO-025, AUTO-024, AUTO-023 [v1] |
| 2 | Same event twice → one entry | AUTO-040, MOD-011, KTS-042, RED-020, NFR-011 |
| 3 | Unmapped event → OTHER, counter, hidden unless includeOther | UNK-001, UNK-002, UNK-004, UNK-007 |
| 4 | Own events and `timelineVisible()=false` → no entry, no counter | VIS-001…005, VIS-020, PUB-023, CON-004 |
| 5 | Back-dated 2 h appears in place, backdated, real recordedAt | MAN-002, MOD-022, MAN-040 |
| 6 | 5 min future → 422 | MAN-020, MAN-021, UI-006 |
| 7 | Title edit → AuditEvent with before; /history returns it | EDIT-001, EDIT-002, EDIT-006 |
| 8 | Edit automatic occurredAt → 422; retract automatic → 409 | EDIT-010, RET-010, RET-011, RET-012 |
| 9 | Concurrent If-Match → one 200, one 409 | EDIT-011, EDIT-012, UI-008 |
| 10 | Pin at post time; no duplicate; unpin retracts | PIN-001, PIN-010, PIN-005, PIN-023 |
| 11 | TTA 3 / TTM 40 / TTR 70 min | KTS-001, KTS-012 |
| 12 | C7 three scenarios | KTS-002, KTS-003, KTS-004 |
| 13 | Re-open clears resolvedAt/ttr; re-resolve sets; events | KTS-007, KTS-045, AUTO-026 |
| 14 | Non-member 404 on every endpoint; member gets data | ACC-010, ACC-001, MAN-026, EDIT-016, ANN-014, RET-014, KTS-032 |
| 15 | 500 viewers < 2 s p95 | NFR-001 |
| 16 | Stable paging over 5,000 while adding | QRY-030, QRY-034, QRY-031 |
| 17 | Seatless paged participant adds manual entry | MAN-006, ACC-004 |
| 18 | UpdateOverdue → one NOTE; UpdateReminderSent → none | AUTO-015, VIS-003 |
| 19 | False-alarm resolution entry + excludedFromMetrics, reset on re-open | AUTO-004, KTS-008, UI-003, UI-012 |
| 20 | Nothing posted to Slack | PUB-012, CON-011 |

All 20 acceptance criteria are covered.

---

## 6. Requirement traceability

| Requirement / decision | Test IDs |
|------------------------|----------|
| FR-DOC-01 automatic timeline with timestamp and actor | AUTO-*, UNK-001, AUTO-024 |
| FR-DOC-02 pins and manual / back-dated entries | PIN-*, MAN-* |
| FR-DOC-03 edit / annotate, originals in audit | EDIT-*, ANN-*, NFR-007 |
| FR-DOC-04 key timestamps, TTA / TTM / TTR | KTS-* |
| FR-DOC-05 PIR input (`listAll`, KTS) | QRY-009, UNK-005, RET-020, KTS-018 |
| FR-COM-08 updates with author and audience | AUTO-013, AUTO-014, AUTO-044 |
| FR-CTX-06 evidence on timeline | AUTO-020, AUTO-021, RED-* |
| FR-CTX-07 hypothesis [v1] | AUTO-023, AUTO-031 |
| FR-DEC-07, NFR-08 restricted incidents | ACC-*, UNK-024, PIN-030, RED-* |
| FR-ADM-06 seatless participants | MAN-006, MAN-048, EDIT-007, ANN-006, ACC-004, ACC-017 |
| FR-ACT-03 action links [v1] | LINK-* |
| FR-RPT-02 per-incident metrics for reporting [v1] | KTS-019, KTS-020, KTS-049 |
| FR-CTX-09 / FR-DOC-09 / FR-COM-09 [Later] | CON-013 |
| NFR-02 degraded mode | MAN-010, PIN-008, NFR-009 |
| NFR-03 latency | NFR-001, NFR-002, NFR-015, UI-001 |
| NFR-05 scale | NFR-001, NFR-003, NFR-005, NFR-006, PUB-020 |
| NFR-06 security | MAN-045, MAN-050, PIN-027, NFR-012, NFR-013 |
| NFR-07 audit | EDIT-001, PUB-008, NFR-007, NFR-008 |
| NFR-09 / NFR-10 mobile, accessibility | UI-031, UI-032 |
| NFR-11 retention [Later] | NFR-014 |
| C3 false alarm | AUTO-003, AUTO-004, KTS-008 |
| C7 acknowledgement | KTS-001…005 |
| D1 Teams pins [v1] | PIN-025 |
| E5 overdue yes, reminders no | AUTO-015, VIS-003 |
| G1 no Slack mirroring | PUB-012 |
| G2 `timelineVisible()` | VIS-*, CON-004 |
| H4 bulk read [v1] | KTS-020 |
| K3 SeatlessParticipationRecorded | VIS-011 |
| L1 re-open from PIR | AUTO-027, KTS-045 |
| B4 anonymisation | AUTO-047, EDIT-034, PIN-033, QRY-037 |
| B6 / B7 restricted access changes | ACC-003, ACC-016, ACC-020 |
| Spec Q2 action links owned by timeline | LINK-003 |
| Spec Q3 eventId dedupe | AUTO-040, AUTO-041 |
| Spec Q4 KeyTimestampsCorrected | AUTO-006, KTS-010, KTS-011 |
| Spec Q7 redaction | RED-001…003 |
| Invariants T1–T8 | T1 MOD-001/020–023; T2 MOD-007/010, RED-001; T3 EDIT-003/010, PIN-011; T4 EDIT-001, RED-002; T5 RET-010; T6 MAN-020/003; T7 AUTO-040, PIN-010; T8 MOD-012 |

---

## 7. Gaps, ambiguities and assumptions

| # | Topic | Gap / ambiguity | Assumption used in tests |
|---|-------|-----------------|--------------------------|
| GAP-01 | Redaction vs audit history | T4 says the redaction AE holds no removed values, but the CREATED AE (T4) for the EVIDENCE entry already stores `label`/`url` in `after`, so `/history` would expose them. | /history must hide removed values (RED-022); needs a spec decision (pseudonymise in audit, as B4 does). |
| GAP-02 | `EvidenceRedacted` mapping | Not in §6.1 mappers, so the generic listener would make an OTHER entry whose `raw` holds the event; unclear whether the handler replaces that or both run. | No OTHER entry with removed values (RED-025). |
| GAP-03 | "App push only" IncidentEvents | Catalog marks `ResponderFatigueThresholdReached`, `RecentChangesRefreshed`, `CatchUpSummaryGenerated`, `StatusUpdateDeliveryFailed`, `UpdateCadenceChanged` as not on the timeline, but only PIR events and `UpdateReminderSent` are said to return `timelineVisible()=false`. Otherwise they become OTHER entries. | Flag to owners; UNK-007 covers current behaviour. |
| GAP-04 | Promotion vs manual declaration | KTS needs to know whether `IncidentDeclared` was a promotion of a triage item or a manual declaration, and whether the ack time is `PageAcknowledged.ackAt` or `occurredAt`. | Field on `IncidentDeclared` / `ackAt` used (KTS-002/004). |
| GAP-05 | Negative / out-of-order KTS | Ack before detectedAt, ack before declaration arrives, detectedAt corrected later. | KTS-040/041/048 labelled assumptions. |
| GAP-06 | Who is the human for C7 | Page ack via an on-call tool arrives with `IntegrationActor`; C7 says "human". | Counts (KTS-034). |
| GAP-07 | HTTP codes not given | Missing `If-Match` (428?), missing/blank title, empty annotation, missing retract reason, `limit>200`, bad cursor, `from>to`; ApiError `code` values not enumerated. | 422/400/428 as labelled. |
| GAP-08 | Retracted entries | Can they be edited, annotated, linked, retracted again? Can an unpinned message be re-pinned? | 409 / no new row (EDIT-032, ANN-022, LINK-022, RET-016, PIN-022). |
| GAP-09 | `backdated` after occurredAt edit | Formula given only at create. | Recomputed (EDIT-031). |
| GAP-10 | Length limits on generated / incoming text | Truncation rules for generated titles > 200, pinned text > 10,000, OTHER `raw` > 16 KB; length unit (UTF-16 vs code points); retract reason has no limit. | Truncate with marker (AUTO-045, PIN-026, UNK-021). |
| GAP-11 | Pinned entry actor and PII | Is `actor` the pinner or the message author? `authorDisplayName` is stored PII and is not cleared on `UserAnonymised` (timeline does not consume it). | actor = pinnedBy (PIN-009); PII handling open (PIN-033). |
| GAP-12 | Future postedAt / pin authorisation | T6 applies to MANUAL only; no check on pinned `postedAt` or on whether `pinnedBy` may edit the incident; orgId/incident mismatch in `PinMessage`. | Accepted / NotFound (PIN-013, PIN-031). |
| GAP-13 | `changedSince` semantics | By `recordedAt`, `editedAt`, annotation or retraction time? Does it include retracted entries by default? | Any change after the time (QRY-007, RET-021). |
| GAP-14 | Annotation events and permissions | Which event an annotation edit publishes; whether an author who lost write rights can still edit; no annotation delete. | AE always; event TBD (ANN-024, ANN-021). |
| GAP-15 | Entries on Closed incidents, double submit | No rule for writing after Closed; no idempotency key for manual POST. | Allowed; duplicates possible (MAN-047, MAN-049). |
| GAP-16 | Counter on redelivered unmapped events | Whether `timeline.unmapped_events` counts duplicates. | Counts once (UNK-020). |
| GAP-17 | Hypothesis in MVP | §11 excludes the hypothesis mapper from MVP, so MVP records it as OTHER (hidden). | AUTO-031. |
| GAP-18 | Action links details | Linking twice, unlinking non-linked, `actions.api` down; whether ACTION entries count as linked to their own action. | LINK-020…023. |
| GAP-19 | KTS for triage items / declined | Whether a KTS row exists before declaration, and how Declined is signalled (`IncidentStateChanged` vs `TriageItemDeclined`, which has no mapper). | 200 with nulls (KTS-050); Declined via state change (KTS-009). |
| GAP-20 | Audit store outage | `/history` behaviour when `admin.api` is down. | 503 (EDIT-035). |
| GAP-21 | `findResolvedBetween` range | Inclusive/exclusive bounds; whether excluded incidents are returned. | Returned with flag (KTS-019, KTS-049). |
| GAP-22 | Event org mismatch | No rule when an event's `orgId` differs from the incident's org. | Not tested; flag for spec. |
