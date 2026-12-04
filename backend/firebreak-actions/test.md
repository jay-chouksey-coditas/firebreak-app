# firebreak-actions — Test Plan

**Module:** `firebreak-actions` (`com.firebreak.actions`) **Source:** specs.md (module), requirement.md v0.3 **Status:** Draft **Date:** 2026-12-03

---

## 1. Scope and approach

### 1.1 Under test

- `Action` entity (LIVE and FOLLOW_UP), all §3.1 attributes and invariants 1–6.
- Action status machine (§3.2): TODO / IN_PROGRESS / DONE / ABANDONED, reopen, `completedAt`, `abandonReason`.
- Live action creation from web UI, REST API and Slack (`/incident action ...` via `integrations` calling `ActionService.createLive`), including `requestId` idempotency.
- IC action board (Actions tab, decision F6), unowned highlighting and ordering, `UserDeactivated` handling.
- Links to hypotheses (FR-ACT-03, v1) and the timeline-owned action links (Open question 1).
- Checklist templates (FR-ADM-01), checklist instances (severity, incident type, role), auto-completion rules, severity/type changes mid-incident, role reassign/handover.
- Follow-up actions: creation, conversion LIVE → FOLLOW_UP, `teamId` defaulting (decision H2), due dates in org time zone (decision G4).
- Tracker link and two-way sync boundary: `IssueTracker` SPI (outbound), `ExternalIssueSync` (inbound), link existing issue (decision I7), echo suppression, conflict handling, outbox/retry (NFR-02). Jira MVP (D5); Linear/GitHub v1.
- Follow-up reminders and escalation (v1, §3.5, decisions G4, L2), `ActionNotifier` SPI, `ReminderLog`.
- Completion stats (v1, §3.6, decisions H2, H6) and `allFollowUpsForRebuild` (v1, decision H4).
- Runbook steps as actions (v1, FR-ACT-07).
- REST API §7, access control (`IncidentAccess.canView/canEdit`, org RBAC, seatless paged users FR-ADM-06), restricted incident leakage (NFR-08), cross-org isolation.
- Events published (§5), events consumed (§6), `AuditEvent` for every change (NFR-07).
- Frontend feature `features/actions/` (§8) at E2E/UI level.

### 1.2 Out of scope

- Implementations of `IssueTracker` / `ActionNotifier` (owned by `integrations`); Jira/Linear/GitHub HTTP calls, tracker credentials, status mapping, user matching by email. Here these SPIs are faked.
- Slack slash-command parsing and Slack retries (owned by `integrations`); only the resulting `createLive` calls are tested.
- Timeline storage of action events and `TimelineEntry.relatedActionIds` (owned by `timeline`); only the drawer's read of `GET /timeline?actionId=` is tested at UI level.
- Reporting dashboards (owned by `reporting`); only `FollowUpStatsQuery` / stats REST / bulk read are tested.
- Running runbooks against infrastructure (non-goal).
- Holiday calendars, configurable automation, AI-suggested follow-ups (Later).

### 1.3 Test levels

| Level | Meaning in this plan | Tooling (indicative) |
|-------|----------------------|----------------------|
| Unit | Domain logic in isolation: status machine, invariants, business-day calculator, conflict resolver, auto-complete matcher, stats calculator | JUnit 5, fixed `Clock` |
| Integration | Module services with persistence, Spring Modulith event publication, outbox worker, listeners, fake SPIs | Spring Modulith `ApplicationModuleTest`, Testcontainers, `Scenario` API |
| API | REST endpoints §7 incl. auth, RBAC, `ApiError` bodies, HTTP codes | MockMvc / RestAssured |
| Contract | Shape and semantics of published/consumed events and SPI contracts | Event record assertions, consumer-driven contract tests with `timeline`, `reporting`, `integrations` |
| E2E/UI | `ActionBoard`, `ActionDetailDrawer`, `FollowUpForm`, `ChecklistPanel`, `OpenActionsPrompt`, `ActionsPage` | Playwright, axe-core |
| NFR | Latency, scale, security, audit, accessibility, degraded mode | Gatling/k6, axe, OWASP ZAP |

### 1.4 Test ID scheme

`TC-ACT-<AREA>-NNN`

| Area | Covers |
|------|--------|
| LIVE | Live action creation (FR-ACT-01, invariant 1, `requestId`) |
| STAT | Status machine (§3.2) |
| UPD | Editing fields, optimistic locking, `number` |
| BRD | Action board / list / unowned / `UserDeactivated` (FR-ACT-02) |
| LNK | Links to hypotheses and timeline (FR-ACT-03) [v1] |
| FUP | Follow-up creation, `teamId` default, due dates (FR-ACT-05, H2, G4) |
| CNV | LIVE → FOLLOW_UP conversion |
| LIFE | Incident lifecycle interaction (Resolved, re-opened, Closed, open-actions prompt) |
| CHK | Checklist instances, auto-completion, role/severity/type (FR-ACT-04, FR-PPL-01, FR-DEC-06) |
| TPL | Checklist templates admin (FR-ADM-01) |
| TRK | Tracker link create / link existing / unlink / resync / outbound sync (FR-ACT-05, D5, I7) |
| SYNC | Inbound sync, echo suppression, conflicts (`ExternalIssueSync`) |
| REM | Reminders and escalation (FR-ACT-06, G4, L2) [v1] |
| STS | Completion stats, follow-up list, bulk read (FR-ACT-06, FR-RPT-03, §10, H2, H4, H6) |
| RBK | Runbook steps as actions (FR-ACT-07) [v1] |
| ACC | Access control, restricted incidents, cross-org, seatless users (FR-DEC-07, FR-ADM-06, NFR-08) |
| AUD | Audit events (NFR-07) |
| UI | Frontend E2E (§8) |
| EVT | Event contract tests (§3 of this plan) |
| NFR | Non-functional tests (§4 of this plan) |

### 1.5 Test data / fixtures

| Fixture | Description |
|---------|-------------|
| Clock | Fixed `Clock` at `2026-12-03T06:00:00Z` (Thursday) unless stated; tests needing a day boundary override it. |
| Org O1 | Time zone `Asia/Kolkata`; default seeded templates; `FollowUpPolicy` defaults (`remindBeforeDays=2`, `escalateAfterDaysOverdue=7`, `enabled=true`); Jira connected (fake). |
| Org O2 | Time zone `America/New_York`; separate tenant for isolation tests; own incident `INC-O2`. |
| Org O3 | Time zone `UTC`; Jira **not** connected. |
| Teams | `T1` (lead `L1`, escalation contacts `[L1]`), `T2` (no escalation contacts set → default team leads `L2`). |
| Users (O1) | `A1` Admin; `R1` Responder (primaryTeamId `T1`); `R2` Responder (primaryTeamId `T2`); `R3` Responder with no `primaryTeamId`; `V1` Viewer (not paged); `P1` Viewer without seat, paged into `INC-1` (FR-ADM-06); `R4` Responder, not a member of restricted `INC-R`; `D1` Responder to be deactivated; `U2` user of O2. |
| Incidents (O1) | `INC-1` Investigating, SEV2, type `outage`, IC = declarer `R1`; `INC-DECL` Declared; `INC-ID` Identified; `INC-MIT` Mitigated; `INC-RES` Resolved; `INC-PIR` Post-Incident Review; `INC-CL` Closed; `INC-DET` Detected (triage); `INC-DEC` Declined / False alarm; `INC-REO` re-opened from Resolved; `INC-R` restricted (members `R1`, `R2`). |
| Severities / types | `SEV1`, `SEV2`, `SEV3`; types `outage`, `security`. |
| Templates (O1) | Seeded "Incident basics" (all/all: Assign IC `ROLE_ASSIGNED(IC)`, Post first update `STATUS_UPDATE_PUBLISHED(INTERNAL)`, Notify support `MANUAL`); seeded role templates IC, Comms Lead, Scribe, Technical Lead; `TPL-SEV1` (severityIds `[SEV1]`); `TPL-SEC` (incidentTypeIds `[security]`, v1); `TPL-PUB` (item `PUBLIC_UPDATE_PUBLISHED`); `TPL-DIS` disabled. |
| Hypotheses | `H1` in `INC-1`; `HX` in `INC-ID` (other incident); `HO2` in `INC-O2`. |
| Fake `IssueTracker` (JIRA, LINEAR, GITHUB) | Programmable: up / `TrackerUnavailableException` / `TrackerRejectedException`; records calls; issue store with `OPS-123` (exists, unlinked), `OPS-200` (linked to action `A-2` of `INC-1`), `OPS-404` (missing). |
| Fake `ActionNotifier` | Records `ActionReminder`s. |
| Fake `people.api`, `comms.api`, `statuspage.api`, `context.api`, `catalog.api`, `admin.api` | Programmable current facts (role holders, published updates by audience, public updates, hypotheses, runbook links/steps, users, teams, `primaryTeamId`, escalation contacts, org time zone, deactivated users). |
| Event capture | Spring Modulith `PublishedEvents` / `Scenario` to assert events published and NOT published; AuditEvent capture. |
| Actors | `UserActor(R1)`, `SystemActor("actions.checklist")`, `IntegrationActor("jira")`, `IntegrationActor("slack")`, system caller for `allFollowUpsForRebuild`. |

### 1.6 Conventions used in tables

- "201 + ActionView" means response 201 with an `ActionView` body; error results list HTTP status and `ApiError.code`/`details[]` expectation (exact `code` strings are not specified by the spec, see §7 Gaps; tests assert status, that `details[]` names the field, and `traceId` is present).
- "Events: X" lists events that MUST be published; "No event" / "NOT X" means MUST NOT be published.
- Every successful write is also expected to publish exactly one `AuditEvent` (AC22); this is asserted explicitly in the AUD area and implied elsewhere.

---

## 2. Test cases

### 2.1 Live action creation (LIVE)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-LIVE-001 | Create live action with title only | `INC-1` Investigating, 0 actions; R1 Responder + Edit | POST `/incidents/INC-1/actions` `{kind: LIVE, title: "Restart api-gw"}` | 201; `status=TODO`, `number=1`, `kind=LIVE`, `ownerId=null`, `unowned=true`, `overdue=false`, `source=WEB`(or API per caller), `createdBy=UserActor(R1)`, `version` set; Events: `ActionCreated` (pushed) + `AuditEvent` CREATED | API | §12 AC1, FR-ACT-01 |
| TC-ACT-LIVE-002 | Number is next in incident | `INC-1` has actions A-1..A-6 | Create live action | 201; `number=7` (displayed `A-7`) | Integration | §3.1 number, AC1 |
| TC-ACT-LIVE-003 | Create live action with all optional fields | `INC-1` | `{kind: LIVE, title, ownerId: R2, description: "md **text**", priority: HIGH, hypothesisId: H1}` | 201; fields stored; `unowned=false`; `hypothesisIds=[H1]`; `ActionCreated` carries ownerId=R2, priority=HIGH; `ActionNotifier` ASSIGNED behaviour per Gap G-14 | API | §4 createLive, FR-ACT-01 |
| TC-ACT-LIVE-004 | Live action created in each allowed incident state | `INC-DECL`, `INC-1`, `INC-ID`, `INC-MIT`, `INC-REO` | Create live action in each | 201 for each | Integration | §3.1 inv. 1 |
| TC-ACT-LIVE-005 | Slack creation via integrations | `integrations` calls `ActionService.createLive(INC-1, {title, source: SLACK, requestId: "slk-1"})` as `IntegrationActor("slack")` | Java API call | `ActionView` returned; `source=SLACK`; `ActionCreated` with `source=SLACK` | Integration | FR-ACT-01, §1 in scope, OQ 9 |
| TC-ACT-LIVE-006 | Idempotent create with same requestId | TC-ACT-LIVE-005 done | Call `createLive` again with `requestId: "slk-1"`, same payload | Same `ActionView` (same `id`, `number`); 1 row in DB; exactly one `ActionCreated` and one `AuditEvent` in total | Integration | §4 requestId, AC2 |
| TC-ACT-LIVE-007 | API creation with requestId via REST | R1 with API key | POST twice with same `requestId` | Both responses return same action id; second response does not create; one `ActionCreated` | API | §4 requestId, AC2 |
| TC-ACT-LIVE-008 | Different requestIds create distinct actions | `INC-1` | `createLive` with `requestId` r1 and r2, same title | Two actions, numbers n and n+1 | Integration | §4 requestId |
| TC-ACT-LIVE-009 | Owner assigned at create is a seatless paged user | P1 paged into `INC-1` | Create live action `ownerId=P1` | 201; `ownerId=P1`; `unowned=false` | API | FR-ADM-06 |
| TC-ACT-LIVE-010 | Unicode / emoji title and description | `INC-1` | `title: "Redémarrer 服务 🔥"` (200 code points incl. emoji) | 201; title round-trips byte-exact; length counted in characters (see Gap G-22) | API | §3.1 title |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-LIVE-101 | Live action on Resolved incident | `INC-RES` | POST `{kind: LIVE, title}` | 409 `ApiError` (ConflictException); no action; no `ActionCreated`; no `AuditEvent` | API | §3.1 inv. 1, AC3 |
| TC-ACT-LIVE-102 | Live action on PIR / Closed incident | `INC-PIR`, `INC-CL` | POST `{kind: LIVE, title}` | 409 for both; no events | API | §3.1 inv. 1 |
| TC-ACT-LIVE-103 | Live action on Detected / Declined incident | `INC-DET`, `INC-DEC` | POST `{kind: LIVE, title}` | 409 (state not in allowed list); no events | API | §3.1 inv. 1 (Assumption, Gap G-9) |
| TC-ACT-LIVE-104 | Missing title | `INC-1` | `{kind: LIVE}` | 400; `details[]` names `title`; no events | API | §3.1 title required |
| TC-ACT-LIVE-105 | Empty / whitespace title | `INC-1` | `title: ""`; `title: "   "` | 400 naming `title` (whitespace treatment: Gap G-22) | API | §3.1 title 1–200 |
| TC-ACT-LIVE-106 | Title 201 chars | `INC-1` | `title` length 201 | 400 naming `title` | API | §3.1, NFR-06 |
| TC-ACT-LIVE-107 | Description 10 001 chars | `INC-1` | `description` length 10 001 | 400 naming `description` | API | §3.1, NFR-06 |
| TC-ACT-LIVE-108 | Unknown kind / missing kind | `INC-1` | `kind: "TASK"`; no `kind` | 400 naming `kind` | API | §7 POST actions |
| TC-ACT-LIVE-109 | Invalid priority value | `INC-1` | `priority: "CRITICAL"` | 400 naming `priority` | API | §3.1 priority |
| TC-ACT-LIVE-110 | Unknown incident | none | POST to `/incidents/{random}/actions` | 404; no events | API | §7, common §2 |
| TC-ACT-LIVE-111 | Owner not in org | `U2` in O2 | `ownerId=U2` | 400 naming `ownerId` (Assumption, Gap G-12) | API | §3.1 ownerId |
| TC-ACT-LIVE-112 | Hypothesis from another incident at create | `HX` in `INC-ID` | Create in `INC-1` with `hypothesisId=HX` | 400; no action created | API | §3.1 hypothesisIds, AC21 [v1] |
| TC-ACT-LIVE-113 | Client tries to set server fields | `INC-1` | Body includes `number: 99`, `status: DONE`, `completedAt`, `source: TRACKER` | Server fields ignored or 400 (Gap G-23); never `number=99`/`DONE` on create | API | §3.1 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-LIVE-201 | Title exactly 1 and 200 chars | `INC-1` | `title` length 1; length 200 | 201 both | API | §3.1 boundary |
| TC-ACT-LIVE-202 | Description exactly 10 000 chars | `INC-1` | length 10 000 | 201 | API | §3.1 boundary |
| TC-ACT-LIVE-203 | Concurrent creates keep numbers unique | `INC-1` with N actions | 50 parallel `createLive` | 50 actions; numbers N+1..N+50, no duplicates (gaps: Gap G-24) | Integration | §3.1 number |
| TC-ACT-LIVE-204 | Concurrent retries with same requestId | `INC-1` | 2 concurrent `createLive` with same `requestId` | Exactly 1 action; both callers get same id; one `ActionCreated` | Integration | §4 requestId, AC2 |
| TC-ACT-LIVE-205 | Same requestId reused in another incident | `requestId` r1 used in `INC-1` | `createLive(INC-ID, requestId r1)` | Behaviour per Gap G-6 (scope of requestId); record result | Integration | §4 requestId (Assumption) |
| TC-ACT-LIVE-206 | Numbers are per incident | `INC-1` has 7 actions, `INC-ID` has 0 | Create in `INC-ID` | `number=1` | Integration | §3.1 number |
| TC-ACT-LIVE-207 | Incident moves to Resolved between load and submit | Board open on `INC-1` | `IncidentStateChanged` → Resolved, then user submits quick-add | 409; UI shows message suggesting a follow-up | Integration/UI | §3.1 inv. 1 |
| TC-ACT-LIVE-208 | Markdown/script in description sanitised on render | `INC-1` | `description: "<script>alert(1)</script>[x](javascript:alert(1))"` | 201; stored as given; rendered output in drawer contains no executable script/`javascript:` link | API/UI | NFR-06 |
| TC-ACT-LIVE-209 | Re-opened incident accepts live actions | `INC-REO` re-opened from Resolved | Create live action | 201 | Integration | §3.1 inv. 1 |
| TC-ACT-LIVE-210 | Owner deactivated before create | `D1` deactivated | Create with `ownerId=D1` | 400 naming `ownerId` (Assumption, Gap G-12) | API | §6 UserDeactivated |

### 2.2 Status machine (STAT)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-STAT-001 | TODO → IN_PROGRESS | Live action A TODO, version v | POST `/status` `{status: IN_PROGRESS, version: v}` | 200; status IN_PROGRESS; version v+1; `ActionStatusChanged{from: TODO, to: IN_PROGRESS, kind: LIVE}` | API | §3.2 |
| TC-ACT-STAT-002 | TODO → DONE sets completedAt | A TODO | `{status: DONE}` | 200; `completedAt` = clock now; `ActionStatusChanged` carries `completedAt` | API | §3.2, AC5 |
| TC-ACT-STAT-003 | TODO → ABANDONED (live, with reason) | A TODO | `{status: ABANDONED, reason: "not needed"}` | 200; `abandonReason="not needed"`; event `reason` set | API | §3.2 |
| TC-ACT-STAT-004 | IN_PROGRESS → TODO | A IN_PROGRESS | `{status: TODO}` | 200 | API | §3.2 |
| TC-ACT-STAT-005 | IN_PROGRESS → DONE | A IN_PROGRESS | `{status: DONE}` | 200; `completedAt` set | API | §3.2 |
| TC-ACT-STAT-006 | IN_PROGRESS → ABANDONED | A IN_PROGRESS | `{status: ABANDONED, reason}` | 200 | API | §3.2 |
| TC-ACT-STAT-007 | DONE → TODO (reopen) clears completedAt | A DONE | `{status: TODO}` | 200; `completedAt=null`; `ActionStatusChanged{from: DONE, to: TODO, completedAt: null}` | API | §3.2, AC5 |
| TC-ACT-STAT-008 | DONE → IN_PROGRESS (reopen) clears completedAt | A DONE | `{status: IN_PROGRESS}` | 200; `completedAt=null` | API | §3.2, AC5 |
| TC-ACT-STAT-009 | ABANDONED → TODO clears abandonReason | A ABANDONED with reason | `{status: TODO}` | 200; `abandonReason=null` | API | §3.2 |
| TC-ACT-STAT-010 | Follow-up abandoned with reason | Follow-up F TODO | `{status: ABANDONED, reason: "superseded"}` | 200; `abandonReason` stored; `ActionStatusChanged{kind: FOLLOW_UP}` | API | §3.1 abandonReason, AC5 |
| TC-ACT-STAT-011 | Status change by seatless paged user | P1 paged into `INC-1` | P1 moves A TODO → DONE | 200; actor `UserActor(P1)` | API | FR-ADM-06 |
| TC-ACT-STAT-012 | Status change on live action after Resolved | `INC-RES` has open live action | Move to DONE / ABANDONED | 200 (only creation is blocked after Resolved) | API | §3.1 inv. 1, §6 IncidentStateChanged |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-STAT-101 | ABANDONED → IN_PROGRESS rejected | A ABANDONED | `{status: IN_PROGRESS}` | 409; unchanged; no `ActionStatusChanged`; no AuditEvent | API | §3.2, AC5 |
| TC-ACT-STAT-102 | ABANDONED → DONE rejected | A ABANDONED | `{status: DONE}` | 409 | API | §3.2, AC5 |
| TC-ACT-STAT-103 | DONE → ABANDONED rejected | A DONE | `{status: ABANDONED, reason}` | 409 | API | §3.2, AC5 |
| TC-ACT-STAT-104 | Full matrix of disallowed transitions | Unit over all 16 pairs | Each (from,to) not in §3.2 table and not same-status | `ConflictException`; allowed pairs succeed | Unit | §3.2, AC5 |
| TC-ACT-STAT-105 | Abandon follow-up without reason | Follow-up F TODO | `{status: ABANDONED}`; `reason: ""`; `reason: "  "` | 400 naming `reason`; status unchanged | API | §3.1 abandonReason, AC5 |
| TC-ACT-STAT-106 | Stale version | A version v, another write made it v+1 | `{status: DONE, version: v}` | 409; no event | API | §3.1 version, AC6 |
| TC-ACT-STAT-107 | Unknown status value | A | `{status: "BLOCKED"}` | 400 naming `status` | API | §3.2 |
| TC-ACT-STAT-108 | Missing version | A | `{status: DONE}` without `version` | 400 naming `version` (Assumption: version mandatory, §7 "Writes take version") | API | §7 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-STAT-201 | Same-status move is a no-op | A TODO version v | `{status: TODO, version: v}` | 200; version unchanged; NO `ActionStatusChanged`; NO `AuditEvent` | API | §3.2 |
| TC-ACT-STAT-202 | Same-status DONE keeps completedAt | A DONE at t0 | `{status: DONE}` at t1 | `completedAt` stays t0; no event | Unit | §3.2 |
| TC-ACT-STAT-203 | Live action abandoned without reason | Live A TODO | `{status: ABANDONED}` | 200 (reason required only for FOLLOW_UP; Gap G-3) | API | §3.1 abandonReason |
| TC-ACT-STAT-204 | DONE → TODO → DONE sets fresh completedAt | A DONE at t0 | reopen at t1, DONE at t2 | `completedAt=t2` | Unit | §3.2 |
| TC-ACT-STAT-205 | Concurrent status changes | A version v | Two requests DONE and ABANDONED with version v | Exactly one 200, other 409; one `ActionStatusChanged` | Integration | AC6 |
| TC-ACT-STAT-206 | Reason supplied on non-abandon transition | A TODO | `{status: DONE, reason: "x"}` | 200; `abandonReason` remains null; event `reason` per Gap G-3 | API | §3.2 |
| TC-ACT-STAT-207 | "Open" definition | Actions in each status | `list(INC-1, status=open)` / board open column | Open = TODO + IN_PROGRESS only | Integration | §3.2 |
| TC-ACT-STAT-208 | Status change on Closed incident follow-up | Follow-up in `INC-CL` | TODO → DONE | 200 (follow-ups tracked after Closed) | API | §3.1 inv. 2, requirement §4 |

### 2.3 Editing and optimistic locking (UPD)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-UPD-001 | Partial update of title | A version v | PATCH `{title: "New", version: v}` | 200; only title changed; version v+1; `ActionUpdated{changes: {title: {before, after}}}` | API | §4 update, §5 |
| TC-ACT-UPD-002 | Assign owner to unowned live action | A unowned | PATCH `{ownerId: R2}` | 200; `unowned=false`; `ActionUpdated` changes.owner null→R2 | API | FR-ACT-02 |
| TC-ACT-UPD-003 | Clear owner of live action | A owned by R2 | PATCH `{ownerId: null}` | 200; `unowned=true` | API | §3.1 ownerId optional for LIVE |
| TC-ACT-UPD-004 | Multi-field change emits one event | A | PATCH `{title, description, priority}` | One `ActionUpdated` with 3 entries in `changes`; one AuditEvent | API | §5, AC22 |
| TC-ACT-UPD-005 | Change follow-up due date to future | Follow-up F due 2026-12-10, originalDueDate 2026-12-10 | PATCH `{dueDate: 2026-12-20}` | 200; `dueDate=2026-12-20`; `originalDueDate` unchanged 2026-12-10; ageing due-date change count +1 | API | §3.1 originalDueDate, §3.6 |
| TC-ACT-UPD-006 | Change follow-up teamId explicitly | Follow-up F team T1 | PATCH `{teamId: T2}` | 200; `teamId=T2`; `ActionUpdated` changes.team | API | §4 update |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-UPD-101 | Two users edit with same version | A version v | R1 PATCH title v → 200; R2 PATCH title v | Second 409; R1's value retained; one `ActionUpdated` | API | §3.1 version, AC6 |
| TC-ACT-UPD-102 | Clear owner of follow-up | Follow-up F | PATCH `{ownerId: null}` | 400 naming `ownerId` | API | §3.1 inv. 3 |
| TC-ACT-UPD-103 | Clear due date / priority / team of follow-up | Follow-up F | PATCH `{dueDate: null}`, `{priority: null}`, `{teamId: null}` | 400 naming the field | API | §3.1 inv. 3 |
| TC-ACT-UPD-104 | Follow-up due date before today (org tz) | Org O1 today 2026-12-03 | PATCH `{dueDate: 2026-12-02}` | 400 naming `dueDate` | API | §3.1 inv. 3, G4 |
| TC-ACT-UPD-105 | PATCH immutable fields | A | PATCH `{incidentId, orgId, number, kind, source}` | 400 or ignored; values unchanged (Gap G-23) | API | §3.1 "Never change" |
| TC-ACT-UPD-106 | PATCH action via wrong incident path | A in `INC-1` | PATCH `/incidents/INC-ID/actions/{A}` | 404 | API | §7 |
| TC-ACT-UPD-107 | Title too long on update | A | PATCH `{title: 201 chars}` | 400 | API | §3.1 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-UPD-201 | PATCH with identical values | A title "X" | PATCH `{title: "X"}` | 200; no `ActionUpdated` / no AuditEvent (Assumption; Gap G-25) | API | §5 |
| TC-ACT-UPD-202 | Changing owner does not change teamId | Follow-up F owner R1 team T1 | PATCH `{ownerId: R2}` (R2 primary T2) | `teamId` stays T1 | API | §3.1 teamId, H2, AC23 |
| TC-ACT-UPD-203 | Due date today in org tz accepted | O1 clock 2026-12-03T19:00Z (= 2026-12-04 00:30 IST) | PATCH `{dueDate: 2026-12-04}` accepted; `{dueDate: 2026-12-03}` rejected | 200 / 400 | API | G4, AC24 |
| TC-ACT-UPD-204 | Follow-up keeps past due date untouched by unrelated edit | F due date now in past (overdue) | PATCH `{title}` only | 200 (past-date rule applies only when dueDate is set) | API | §3.1 inv. 3 |
| TC-ACT-UPD-205 | Edit on Closed incident follow-up | F in `INC-CL` | PATCH `{priority: HIGH}` | 200 | API | §3.1 inv. 2 |
| TC-ACT-UPD-206 | Edit synced field of tracker-linked follow-up queues outbox | F linked to `OPS-123`, SYNCED | PATCH `{title}` | 200; outbox row created; `syncState=PENDING` until worker sends | Integration | §3.4 flow |
| TC-ACT-UPD-207 | Edit description of linked follow-up is not synced | F linked | PATCH `{description}` | No outbox row; `syncState` unchanged | Integration | §3.4 synced fields |
| TC-ACT-UPD-208 | Owner set to deactivated user | `D1` deactivated | PATCH `{ownerId: D1}` | 400 (Assumption, Gap G-12) | API | §6 UserDeactivated |

### 2.4 Action board and list (BRD)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-BRD-001 | Board lists actions of incident | `INC-1` with 5 live actions in mixed statuses | GET `/incidents/INC-1/actions` | 200; all actions with `ownerId`, `status`, `unowned`, `overdue` flags | API | FR-ACT-02 |
| TC-ACT-BRD-002 | Filter unowned | 2 unowned, 3 owned | `?unowned=true` | Only the 2 unowned | API | §7, §4 ActionFilter |
| TC-ACT-BRD-003 | Filter by kind / status / ownerId | Mixed | `?kind=FOLLOW_UP`, `?status=IN_PROGRESS`, `?ownerId=R2` | Only matching rows for each | API | §7 |
| TC-ACT-BRD-004 | Unowned open actions sort first | Owned A-1, unowned A-2, owned A-3, unowned A-4 | Open board | Within each column, A-2 and A-4 appear before A-1, A-3 | UI | §8 ActionBoard, AC7 |
| TC-ACT-BRD-005 | Unowned non-colour indicator | Unowned action | Render board | Card has badge text, icon and border; axe passes; indicator present in greyscale/forced-colours | UI | §8, NFR-10, AC7 |
| TC-ACT-BRD-006 | Board columns and collapse | Actions in all 4 statuses | Open Actions tab | Columns TODO, IN_PROGRESS, DONE, ABANDONED; DONE and ABANDONED collapsed by default | UI | §8 |
| TC-ACT-BRD-007 | Live updates via push | Two browsers on `INC-1` board | User 1 creates/changes action | User 2 sees the change < 2 s without reload | E2E | §5 Push, NFR-03 |
| TC-ACT-BRD-008 | Deactivated owner becomes unowned | Open live A owned by D1 | Consume `UserDeactivated(D1)` | A `ownerId=null`, `unowned=true`; `ActionUpdated` (owner D1→null) + AuditEvent; A sorts first | Integration | §6 UserDeactivated, AC7 |
| TC-ACT-BRD-009 | Deactivated owner on follow-up flagged | Open follow-up F owned by D1 | `UserDeactivated(D1)` | F keeps `ownerId=D1`; flagged "owner left" on team list | Integration | §6 UserDeactivated |
| TC-ACT-BRD-010 | Filters mine / unowned in UI | Signed in as R1 | Toggle "mine", "unowned" | Board shows only R1's / unowned cards | UI | §8 |
| TC-ACT-BRD-011 | findByNumber for chat | A-7 in `INC-1` | `ActionQuery.findByNumber(INC-1, 7)` | Returns A-7; `findByNumber(INC-1, 99)` → empty | Integration | §4 ActionQuery |
| TC-ACT-BRD-012 | Detail endpoint | A in `INC-1` | GET `/incidents/INC-1/actions/{A}` | 200 with all §3.1 attributes + `overdue`, `unowned` | API | §4 ActionView, §7 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-BRD-101 | Invalid filter value | `INC-1` | `?status=FOO`, `?kind=BAR`, `?ownerId=not-uuid` | 400 naming the parameter | API | §7 |
| TC-ACT-BRD-102 | Unknown action id | `INC-1` | GET `/actions/{random}` | 404 | API | §7 |
| TC-ACT-BRD-103 | Action of other incident via this path | A in `INC-ID` | GET `/incidents/INC-1/actions/{A}` | 404 | API | §7 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-BRD-201 | Empty board | `INC-DECL` no actions | GET list | 200 `[]`; UI empty state | API/UI | FR-ACT-02 |
| TC-ACT-BRD-202 | Done/abandoned unowned not highlighted first | Unowned DONE action | Render | Unowned-first ordering applies to open actions (AC7 "unowned open actions first") | UI | AC7 |
| TC-ACT-BRD-203 | UserDeactivated for user owning nothing | — | Consume event | No changes, no events | Integration | §6 |
| TC-ACT-BRD-204 | UserDeactivated redelivered | TC-ACT-BRD-008 done | Redeliver same event (same eventId) | No new events; state unchanged | Integration | §6, common eventId |
| TC-ACT-BRD-205 | UserDeactivated leaves closed live actions | D1 owns DONE live action | Consume event | DONE action keeps `ownerId=D1` (only open live actions change) | Integration | §6 |
| TC-ACT-BRD-206 | Board with 200 actions | `INC-1` with 200 actions | GET list | 200; all returned; p95 < 300 ms (see NFR) | API | NFR-03 |
| TC-ACT-BRD-207 | overdue flag on live action | Live action with no due date | GET | `overdue=false` | API | §4 ActionView |
| TC-ACT-BRD-208 | Owner anonymised (GDPR) | Owner record anonymised in admin | GET board | Action still renders; owner shown as anonymised display; no PII leaked (Assumption, Gap G-13) | API/UI | NFR-08 |
| TC-ACT-BRD-209 | Mobile quick-add | Phone viewport 375×812 | Type title, Enter | Action created; no horizontal scroll; target sizes ≥ 24px | UI | §8 ActionQuickAdd, NFR-09 |
| TC-ACT-BRD-210 | Keyboard move of card | Board focused | Move card TODO → IN_PROGRESS via keyboard only | Status changes; focus retained; announced to screen reader | UI | NFR-10 |

### 2.5 Links to hypotheses and timeline (LNK) [v1]

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-LNK-001 | Link hypothesis of same incident | A in `INC-1`, `H1` in `INC-1` | POST `/links` `{type: HYPOTHESIS, targetId: H1}` | 200; `hypothesisIds` contains H1; `ActionLinked{linkType: HYPOTHESIS, targetId: H1}` | API | FR-ACT-03 [v1] |
| TC-ACT-LNK-002 | Unlink hypothesis | A linked to H1 | DELETE `/links` `{type: HYPOTHESIS, targetId: H1}` | 200; H1 removed; `ActionUnlinked` | API | FR-ACT-03 [v1] |
| TC-ACT-LNK-003 | Link survives conversion | A linked to H1 | Convert to follow-up | `hypothesisIds` still [H1] | Integration | §3.1 inv. 4 |
| TC-ACT-LNK-004 | Drawer shows linked timeline entries | Timeline has entries with `relatedActionIds` containing A | Open drawer | Drawer calls timeline `GET /timeline?actionId=A` and lists entries | UI | §8, OQ 1 [v1] |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-LNK-101 | Hypothesis from another incident | `HX` in `INC-ID` | Link HX to A in `INC-1` | 400; no `ActionLinked` | API | §3.1, AC21 [v1] |
| TC-ACT-LNK-102 | Hypothesis from other org | `HO2` | Link HO2 | 400 (or 404); no leak of HO2 existence | API | cross-org |
| TC-ACT-LNK-103 | Unknown hypothesis | random id | Link | 400 (`HypothesisService.find` empty) | API | §6 context.api |
| TC-ACT-LNK-104 | Unsupported link type via REST | A | `{type: TIMELINE_EVENT, targetId}` | 400 (REST accepts HYPOTHESIS only; timeline owns those links, OQ 1; Gap G-5) | API | §7, OQ 1 |
| TC-ACT-LNK-105 | Viewer link | V1 | POST `/links` | 403 | API | AC8 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-LNK-201 | Duplicate link | A linked to H1 | Link H1 again | 200 idempotent; set unchanged; no second `ActionLinked` (Assumption, Gap G-25) | API | §3.1 set |
| TC-ACT-LNK-202 | Unlink not-linked hypothesis | A not linked to H1 | DELETE H1 | 200 no-op or 404 (Gap G-25); no event | API | §4 unlink |
| TC-ACT-LNK-203 | Actions storage holds no timeline ids | — | Inspect `ActionView` / persistence | No timeline id field stored in actions | Unit | OQ 1 |
| TC-ACT-LNK-204 | Link when hypothesis later deleted in context | A linked to H1, H1 removed | GET A | Behaviour per Gap G-5; no 500 | Integration | FR-ACT-03 |

### 2.6 Follow-up creation (FUP)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-FUP-001 | Create follow-up with all required fields | `INC-RES`; R1 Edit | POST `{kind: FOLLOW_UP, title, ownerId: R1, teamId: T1, priority: HIGH, dueDate: 2026-12-10}` | 201; `kind=FOLLOW_UP`, `status=TODO`, `originalDueDate=2026-12-10`, `number` next; `ActionCreated` with ownerId, teamId, priority, dueDate | API | FR-ACT-05, §3.1 inv. 3 |
| TC-ACT-FUP-002 | Follow-up on Closed incident | `INC-CL` | Create follow-up | 201 | API | §3.1 inv. 2, AC3 |
| TC-ACT-FUP-003 | Follow-up in every state Declared..Closed | `INC-DECL`, `INC-1`, `INC-ID`, `INC-MIT`, `INC-RES`, `INC-PIR`, `INC-CL` | Create follow-up in each | 201 for each | Integration | §3.1 inv. 2 |
| TC-ACT-FUP-004 | teamId defaults to owner's primaryTeamId | R2 primaryTeamId T2 | Create without `teamId`, `ownerId=R2` | 201; `teamId=T2` | API | §3.1 teamId, H2, AC23 |
| TC-ACT-FUP-005 | Due date today in org tz accepted | O1 (`Asia/Kolkata`), today 2026-12-03 IST | `dueDate: 2026-12-03` | 201 | API | G4, AC24 |
| TC-ACT-FUP-006 | Follow-up from PIR | PIR feature calls `createFollowUp(source: PIR)` | Java API | `source=PIR` stored and in `ActionCreated` | Integration | FR-DOC-05, §3.1 source |
| TC-ACT-FUP-007 | PIR reads follow-ups | `INC-RES` with 3 follow-ups, 2 live | `ActionQuery.list(INC-RES, kind=FOLLOW_UP)` | Returns the 3 follow-ups only | Integration | FR-DOC-05 |
| TC-ACT-FUP-008 | Follow-up due on Saturday allowed | O1 | `dueDate: 2026-12-05` (Saturday) | 201 (due date is a plain calendar date) | API | §3.5, G4 |
| TC-ACT-FUP-009 | Owner = seatless paged user | P1 has primaryTeamId T1 | Create follow-up owner P1 | 201; teamId T1 | API | FR-ADM-06 |
| TC-ACT-FUP-010 | Create follow-up with syncTo JIRA | O1 Jira connected | `createFollowUp(..., syncTo: JIRA)` | Tracker link created via `IssueTracker.create` (see TRK-001) | Integration | §4 createFollowUp, AC15 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-FUP-101 | Missing owner | `INC-RES` | Omit `ownerId` | 400; `details[]` names `ownerId`; no event | API | §3.1 inv. 3, AC4 |
| TC-ACT-FUP-102 | Missing due date | `INC-RES` | Omit `dueDate` | 400 naming `dueDate` | API | AC4 |
| TC-ACT-FUP-103 | Missing priority | `INC-RES` | Omit `priority` | Per AC4: 400 naming `priority`; per §3.1 "default MEDIUM": 201 with MEDIUM — conflict, see Gap G-1 | API | AC4, §3.1 |
| TC-ACT-FUP-104 | Missing team and owner has no primaryTeamId | R3 no primaryTeamId | Owner R3, no `teamId` | 400 naming `teamId` | API | §3.1 inv. 3, AC23 |
| TC-ACT-FUP-105 | Multiple missing fields named together | — | Only `{kind: FOLLOW_UP, title}` | 400; `details[]` names `ownerId`, `dueDate` (+ `priority`/`teamId` per G-1) — all at once, not one by one | API | AC4 |
| TC-ACT-FUP-106 | Due date yesterday in org tz | O1 today 2026-12-03 IST | `dueDate: 2026-12-02` | 400 naming `dueDate` | API | §3.1 inv. 3, AC24 |
| TC-ACT-FUP-107 | Malformed due date / with time part | — | `dueDate: "2026-12-10T10:00:00Z"`, `"10/12/2026"` | 400 naming `dueDate` (LocalDate only) | API | G4 |
| TC-ACT-FUP-108 | Unknown teamId / team of other org | — | `teamId: random` / O2 team | 400 naming `teamId` | API | §3.1 teamId |
| TC-ACT-FUP-109 | Follow-up on Detected / Declined incident | `INC-DET`, `INC-DEC` | Create follow-up | 409 (outside Declared..Closed; Gap G-9) | API | §3.1 inv. 2 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-FUP-201 | Today boundary differs from UTC date | O1; clock `2026-12-03T19:00Z` (IST 2026-12-04 00:30) | `dueDate: 2026-12-03` | 400 (yesterday in IST although today in UTC) | Unit/API | G4, AC24 |
| TC-ACT-FUP-202 | Today boundary west of UTC | O2 `America/New_York`; clock `2026-12-04T03:00Z` (NY 2026-12-03 22:00) | `dueDate: 2026-12-03` | 201 (today in NY) | Unit/API | G4 |
| TC-ACT-FUP-203 | Explicit teamId differs from owner's primary | R1 primary T1 | owner R1, teamId T2 | 201; `teamId=T2` | API | §3.1 teamId |
| TC-ACT-FUP-204 | Owner changes primary team after creation | F owner R1 team T1 | admin changes R1 primary to T2 | F `teamId` stays T1 | Integration | H2 |
| TC-ACT-FUP-205 | Far-future due date | — | `dueDate: 2099-12-31` | 201 (no upper bound specified; Gap G-22) | API | §3.1 |
| TC-ACT-FUP-206 | DST-observing org around transition | Org tz `Europe/London`, clock at 2027-03-28T00:30Z | Due today = 2027-03-28 | 201; correct local date used | Unit | G4 |
| TC-ACT-FUP-207 | Follow-up in restricted incident | `INC-R`, R1 member | Create follow-up | 201; visible only to members (see ACC) | API | FR-DEC-07 |
| TC-ACT-FUP-208 | Follow-up owner without View on restricted incident | R4 not member of `INC-R` | Create follow-up in `INC-R` with owner R4 | Behaviour per Gap G-12 (owner access not specified) | API | NFR-08 |

### 2.7 Conversion LIVE → FOLLOW_UP (CNV)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-CNV-001 | Convert open live action | Live A-3 in `INC-RES`, owner R1, linked H1 | POST `/convert-to-follow-up` `{ownerId: R1, priority: HIGH, dueDate: 2026-12-10, version}` | 200; `kind=FOLLOW_UP`; `number=3` kept; `hypothesisIds` kept; `teamId=T1` (default); `originalDueDate=2026-12-10`; `ActionConvertedToFollowUp{ownerId, teamId, priority, dueDate}` | API | §3.1 inv. 4 |
| TC-ACT-CNV-002 | Convert unowned live action supplying owner | A unowned | Convert with `ownerId: R2` | 200; `ownerId=R2`, `teamId=T2`, `unowned=false` | API | §3.1 inv. 4 |
| TC-ACT-CNV-003 | Convert during active incident | Live A in `INC-1` | Convert | 200 (no state restriction specified; Gap G-10) | API | §3.1 inv. 4 |
| TC-ACT-CNV-004 | Status preserved on conversion | A IN_PROGRESS | Convert | status stays IN_PROGRESS (Assumption, Gap G-10) | Integration | §3.1 inv. 4 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-CNV-101 | FOLLOW_UP → LIVE not allowed | Follow-up F | Any attempt (PATCH `kind: LIVE` / convert again) | 409 or 400; kind unchanged | API | §3.1 kind |
| TC-ACT-CNV-102 | Convert without owner (unowned action) | A unowned | Convert `{priority, dueDate}` | 400 naming `ownerId` | API | §3.1 inv. 4 |
| TC-ACT-CNV-103 | Convert without due date | A | Convert `{ownerId, priority}` | 400 naming `dueDate` | API | §3.1 inv. 4 |
| TC-ACT-CNV-104 | Convert without priority | A with no priority | Convert `{ownerId, dueDate}` | 400 naming `priority` (or default MEDIUM, Gap G-1) | API | §3.1 inv. 4 |
| TC-ACT-CNV-105 | Owner without primaryTeamId and no teamId | owner R3 | Convert | 400 naming `teamId` | API | §3.1 inv. 3/4 |
| TC-ACT-CNV-106 | Past due date | — | `dueDate` yesterday (org tz) | 400 naming `dueDate` | API | §3.1 inv. 3 |
| TC-ACT-CNV-107 | Stale version | A version v changed to v+1 | Convert with v | 409; no `ActionConvertedToFollowUp` | API | AC6 |
| TC-ACT-CNV-108 | Viewer converts | V1 | Convert | 403 | API | AC8 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-CNV-201 | Convert DONE / ABANDONED live action | A DONE | Convert | Behaviour per Gap G-10; if allowed `completedAt` kept | API | §3.1 inv. 4 |
| TC-ACT-CNV-202 | Convert uses existing owner/priority if present | A owner R1, priority HIGH | Convert `{dueDate}` only | 200 using existing owner/priority (Assumption, Gap G-10) | API | §3.1 inv. 4 |
| TC-ACT-CNV-203 | Converted action appears on follow-up list | — | After CNV-001 GET `/actions/follow-ups?ownerId=R1` | Contains A-3 | API | FR-ACT-05 |
| TC-ACT-CNV-204 | Concurrent convert and status change | A version v | Convert and status DONE concurrently with v | One succeeds, other 409 | Integration | AC6 |

### 2.8 Incident lifecycle interaction (LIFE)

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-LIFE-001 | Resolved with open live actions sets prompt flag | `INC-1` with 2 open live actions | Consume `IncidentStateChanged{to: Resolved}` | Incident marked "has open live actions"; no action changed; no `ActionStatusChanged` | Integration | §6 IncidentStateChanged, G4 |
| TC-ACT-LIFE-002 | OpenActionsPrompt offers finish/convert/abandon | After LIFE-001 | Open incident page | `OpenActionsPrompt` lists the 2 actions with Finish, Convert, Abandon; each works | E2E | §8 OpenActionsPrompt |
| TC-ACT-LIFE-003 | Resolved with no open live actions | All live actions DONE | `IncidentStateChanged{to: Resolved}` | No flag; prompt not shown | Integration/UI | §6 |
| TC-ACT-LIFE-004 | Re-opened incident allows live actions again | `INC-RES` re-opened | Create live action | 201 | API | §3.1 inv. 1 |
| TC-ACT-LIFE-005 | Follow-ups remain tracked after Closed | `INC-CL` with open follow-up | GET follow-up list, change status | Listed; status change 200 | API | requirement §4 Closed |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-LIFE-101 | Non-Resolved state changes ignored | `INC-1` | `IncidentStateChanged{Investigating→Identified}` | No flag, no events | Integration | §6 |
| TC-ACT-LIFE-102 | Live creation via Slack after Resolved | `INC-RES` | `createLive(source: SLACK)` | `ConflictException` (integrations relays 409) | Integration | §3.1 inv. 1, AC3 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-LIFE-201 | Resolved event redelivered | LIFE-001 done | Redeliver same event | No duplicate side effects | Integration | common eventId |
| TC-ACT-LIFE-202 | Last open action closed after Resolved | Flag set | Mark last open live action DONE | Prompt disappears (flag clears or derived; Gap G-11) | Integration/UI | §6 |
| TC-ACT-LIFE-203 | Open live actions at Closed | Incident moves to Closed with open live action | GET board | Live action still open, unchanged (nothing automatic) | Integration | §6 "Nothing is changed automatically" |

### 2.9 Checklist instances and auto-completion (CHK)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-CHK-001 | Declare SEV1 creates "Incident basics" with Assign IC DONE | Seeded templates; declarer R1 is IC (people.current returns IC=R1) | Consume `IncidentDeclared{severityId: SEV1, typeId: outage}` | "Incident basics" instance; "Assign IC" `status=DONE`, `autoCompleted=true`, `completedBy=SystemActor("actions.checklist")`; "Post first update" OPEN; "Notify support" OPEN; `ChecklistCreated{itemCount: 3}`; `ChecklistItemCompleted{autoCompleted: true}` | Integration | AC9, FR-ACT-04, FR-PPL-02 |
| TC-ACT-CHK-002 | SEV1-only template created on SEV1 declare | `TPL-SEV1` enabled | `IncidentDeclared{SEV1}` | Instances: Incident basics + TPL-SEV1 | Integration | §3.3 triggers |
| TC-ACT-CHK-003 | First internal update completes item | Instance from CHK-001 | Consume `StatusUpdatePublished{audience: INTERNAL}` | "Post first update" DONE `autoCompleted=true`, `sourceEventId` = update event id; within 2 s; "Notify support" stays OPEN | Integration | AC10 |
| TC-ACT-CHK-004 | Manual tick | "Notify support" OPEN | POST `.../items/{id}/complete` by R1 | 200; DONE, `completedBy=UserActor(R1)`, `completedAt`, `autoCompleted=false`; `ChecklistItemCompleted` | API | AC10, §3.3 MANUAL |
| TC-ACT-CHK-005 | Reopen item | Item DONE | POST `/reopen` | 200; OPEN; `completedBy/At` cleared; `ChecklistItemReopened` | API | §4 ChecklistService |
| TC-ACT-CHK-006 | Person reopens auto-completed item | "Assign IC" auto DONE | POST `/reopen` | 200; OPEN | API | §3.3 "A person may reopen them" |
| TC-ACT-CHK-007 | Skip with reason | Item OPEN | POST `/skip` `{reason: "n/a"}` | 200; SKIPPED, `skipReason="n/a"`; `ChecklistItemSkipped{reason}` | API | §3.3 SKIPPED |
| TC-ACT-CHK-008 | Role checklist on first RoleAssigned | Role template for Comms Lead | `RoleAssigned{roleId: COMMS, userId: R2, previousUserId: null}` | Role checklist instance, `roleId=COMMS`, items `ownerId=R2`; `ChecklistCreated{roleId}` | Integration | FR-PPL-01, §3.3 |
| TC-ACT-CHK-009 | Reassign role moves open items | Role checklist COMMS owned by R2, 1 DONE by R2, 2 OPEN | `RoleAssigned{roleId: COMMS, userId: R1, previousUserId: R2}` | 2 OPEN items `ownerId=R1`; DONE item keeps `completedBy=R2`; no new instance | Integration | AC13 |
| TC-ACT-CHK-010 | Handover moves open items | As above | `RoleHandedOver{roleId: COMMS, fromUserId: R2, toUserId: R1}` | Open items owned by R1; done items unchanged | Integration | §6 RoleHandedOver, AC13 |
| TC-ACT-CHK-011 | Severity raised adds templates and keeps progress | SEV3 incident; Incident basics 1/3 done | `IncidentSeverityChanged{SEV3→SEV1}` | TPL-SEV1 instance added; Incident basics unchanged incl. progress | Integration | AC12 |
| TC-ACT-CHK-012 | Incident type change adds type template | `TPL-SEC` (security) | `IncidentDetailsUpdated{typeId: security}` (was outage) | TPL-SEC instance added | Integration | FR-DEC-06 [v1], §6 |
| TC-ACT-CHK-013 | Manual attach | TPL-PUB not attached to `INC-1` | POST `/checklists` `{templateId: TPL-PUB}` | 201; instance; `ChecklistCreated` | API | §3.3 manual |
| TC-ACT-CHK-014 | PUBLIC_UPDATE_PUBLISHED completion | TPL-PUB attached | `PublicUpdatePublished{incidentId, firstUpdate: true}` | Item DONE `autoCompleted=true` | Integration | §3.3, OQ 2 |
| TC-ACT-CHK-015 | Start-up check: update already published | Internal update already published before declare event processed (comms.list returns one) | Instance created | "Post first update" starts DONE | Integration | §3.3 start-up check, OQ 10 |
| TC-ACT-CHK-016 | Start-up check: public update already published | `PublicIncidentQuery.findByIncident` shows published | Attach TPL-PUB | Item starts DONE | Integration | §3.3, OQ 10 |
| TC-ACT-CHK-017 | GET checklists with progress | `INC-1` 2 instances | GET `/incidents/INC-1/checklists` | 200; each with items and progress (done/skipped/open counts) | API | §7 |
| TC-ACT-CHK-018 | STATUS_UPDATE_PUBLISHED without audience | Template item `STATUS_UPDATE_PUBLISHED()` | `StatusUpdatePublished{audience: EXTERNAL}` | Completed (any audience) | Integration | §3.3 audience optional |
| TC-ACT-CHK-019 | Checklist template copied at instance time | Template v1 items [a,b] | Instance created | Instance `templateVersion=1`, items [a,b] copied | Integration | §3.3 |
| TC-ACT-CHK-020 | Seatless paged user ticks item | P1 paged | Complete item | 200 | API | FR-ADM-06 |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-CHK-101 | Status update of other audience does not complete | Item `STATUS_UPDATE_PUBLISHED(INTERNAL)` | `StatusUpdatePublished{audience: EXTERNAL}` | Item stays OPEN; no event | Integration | §3.3 |
| TC-ACT-CHK-102 | Event for other incident | — | `StatusUpdatePublished{incidentId: INC-ID}` | `INC-1` items unchanged | Integration | §3.3 |
| TC-ACT-CHK-103 | RoleAssigned for other role | Item `ROLE_ASSIGNED(IC)` OPEN | `RoleAssigned{roleId: SCRIBE}` | Item stays OPEN | Integration | §3.3 |
| TC-ACT-CHK-104 | Skip without reason | Item OPEN | `/skip` `{}` or `{reason: ""}` | 400 naming `reason` | API | §3.3 SKIPPED with reason |
| TC-ACT-CHK-105 | Attach same template twice | TPL-PUB attached | POST `/checklists` TPL-PUB | 409; no second instance | API | §3.3 "once per incident" |
| TC-ACT-CHK-106 | Attach disabled template | TPL-DIS | POST `/checklists` TPL-DIS | 400/409 ("Any enabled template"); no instance | API | §3.3 |
| TC-ACT-CHK-107 | Attach template of other org | O2 template | POST | 404 | API | cross-org |
| TC-ACT-CHK-108 | Viewer ticks item | V1 | `/complete` | 403 | API | AC8 |
| TC-ACT-CHK-109 | Unknown checklist / item id / item of other checklist | — | `/complete` with wrong ids | 404 | API | §7 |
| TC-ACT-CHK-110 | Disabled template not added on declare | TPL-DIS matches | `IncidentDeclared` | No TPL-DIS instance | Integration | §3.3 enabled |
| TC-ACT-CHK-111 | Non-matching severity template not added | TPL-SEV1 | `IncidentDeclared{SEV2}` | No TPL-SEV1 instance | Integration | §3.3 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-CHK-201 | Replay IncidentDeclared | CHK-001 done | Redeliver `IncidentDeclared` | No new instance (unique `incidentId+templateId+roleId`); no second `ChecklistCreated` | Integration | AC11 |
| TC-ACT-CHK-202 | Replay RoleAssigned (first-time) | CHK-008 done | Redeliver | No duplicate role checklist; ownership unchanged | Integration | AC11 |
| TC-ACT-CHK-203 | Events out of order: update before declare | `StatusUpdatePublished` consumed before `IncidentDeclared` | Process both | "Post first update" DONE after instance created (start-up check) | Integration | §3.3 "Event order does not matter" |
| TC-ACT-CHK-204 | Severity lowered then raised | SEV1 → SEV3 → SEV1 | Consume both changes | TPL-SEV1 instance kept on lowering (nothing removed); not duplicated on re-raise | Integration | §3.3, AC12 |
| TC-ACT-CHK-205 | Never auto-reopen | "Assign IC" auto DONE | IC role removed / unassigned | Item stays DONE | Integration | §3.3 |
| TC-ACT-CHK-206 | Template edited after instance | Instance from template v1 | Admin updates template to v2 (new item) | Existing instance unchanged; new incidents get v2 | Integration | AC14 |
| TC-ACT-CHK-207 | Template disabled after instance | Instance exists | Disable template | Instance remains usable | Integration | §4 disable |
| TC-ACT-CHK-208 | Second StatusUpdatePublished | Item already DONE | Another update | No new event; `completedAt` unchanged | Integration | §3.3 |
| TC-ACT-CHK-209 | Auto-complete event for item a person reopened | Item auto DONE, then reopened by R1 | New matching `StatusUpdatePublished` | Item auto-completed again (Assumption, Gap G-15) | Integration | §3.3 |
| TC-ACT-CHK-210 | Complete already-DONE item | Item DONE | `/complete` | 200 no-op, no event (Assumption, Gap G-25) | API | §4 |
| TC-ACT-CHK-211 | Skip DONE item / complete SKIPPED item | — | `/skip` on DONE; `/complete` on SKIPPED | Behaviour per Gap G-15 | API | §3.3 |
| TC-ACT-CHK-212 | Template matching both severity and type | Template severityIds [SEV1], incidentTypeIds [security] | Declare SEV1 outage; then type → security | Not created on declare; created after type change | Integration | §3.3 appliesTo |
| TC-ACT-CHK-213 | Empty filters = all | Template with empty severityIds & incidentTypeIds | Declare any | Instance created | Unit | §3.3 |
| TC-ACT-CHK-214 | IncidentDetailsUpdated without type change | Title-only update | Consume | No checklist changes | Integration | §6 |
| TC-ACT-CHK-215 | Role checklist after handover then reassign | Handover R2→R1, then reassign R1→R3 | Consume both | Open items with R3; done items keep completedBy | Integration | §3.3 |
| TC-ACT-CHK-216 | Handover for role with no checklist | No role template | `RoleHandedOver` | No-op | Integration | §6 |
| TC-ACT-CHK-217 | Concurrent tick of same item | Item OPEN | R1 and R2 complete simultaneously | Item DONE once; single `ChecklistItemCompleted` (Assumption; no version on checklist writes, Gap G-16) | Integration | §4 |
| TC-ACT-CHK-218 | Checklist actions on Closed incident | `INC-CL` | Tick item | Behaviour per Gap G-17 | API | §3.3 |
| TC-ACT-CHK-219 | Unicode item text | Template item text 200 chars incl. CJK/emoji | Create instance | Copied exactly | Integration | §3.3 text 1–200 |
| TC-ACT-CHK-220 | Manual attach of role template | Role template IC | POST `/checklists` role template | Created with `roleId` and owned by current holder (Assumption, Gap G-15) | API | §3.3 |

### 2.10 Checklist templates (TPL)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-TPL-001 | Default templates seeded for new org | New org created | `ChecklistTemplateService.list(org)` | "Incident basics" (Assign IC `ROLE_ASSIGNED(IC)`, Post first update `STATUS_UPDATE_PUBLISHED(INTERNAL)`, Notify support `MANUAL`), role templates for IC, Comms Lead, Scribe, Technical Lead with `MANUAL` items; all enabled | Integration | §3.3 default templates, FR-ACT-04 |
| TC-ACT-TPL-002 | Admin creates incident template | A1 | POST `/checklist-templates` `{name, appliesTo: {severityIds: [SEV1]}, items: [...]}` | 201; `version=1`; AuditEvent only (no IncidentEvent) | API | FR-ADM-01, §5 |
| TC-ACT-TPL-003 | Admin creates role template | A1 | `appliesTo.roleId: SCRIBE` | 201; treated as role checklist | API | FR-PPL-01 |
| TC-ACT-TPL-004 | Admin updates template | Template version 1 | PUT `{..., version: 1}` | 200; version 2; AuditEvent before/after | API | §4 update |
| TC-ACT-TPL-005 | Admin disables template | Enabled template | POST `/{id}/disable` | 200; `enabled=false`; still listed; not hard-deleted | API | §4 disable |
| TC-ACT-TPL-006 | Responder lists templates | R1 | GET `/checklist-templates` | 200 | API | §7 |
| TC-ACT-TPL-007 | Item with each AutoCompleteRule | A1 | Items with `MANUAL`, `ROLE_ASSIGNED(IC)`, `STATUS_UPDATE_PUBLISHED(INTERNAL)`, `STATUS_UPDATE_PUBLISHED()`, `PUBLIC_UPDATE_PUBLISHED` | 201; rules stored | API | §3.3 |
| TC-ACT-TPL-008 | Incident-type template [v1] | A1 | `appliesTo.incidentTypeIds: [security]` | 201 | API | FR-DEC-06 [v1] |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-TPL-101 | Responder creates/updates/disables | R1 | POST / PUT / disable | 403 each | API | §7 Admin |
| TC-ACT-TPL-102 | Viewer lists templates | V1 | GET `/checklist-templates` | 403 | API | §7 Responder |
| TC-ACT-TPL-103 | Stale template version | Template v2 | PUT with version 1 | 409 | API | §4 update |
| TC-ACT-TPL-104 | Item text empty / 201 chars | A1 | Item `text: ""` / 201 chars | 400 naming `items[i].text` | API | §3.3 text 1–200 |
| TC-ACT-TPL-105 | Unknown role / severity / type ids | A1 | `roleId: random` | 400 naming field | API | §3.3 |
| TC-ACT-TPL-106 | Unknown AutoCompleteRule | A1 | `autoComplete: "ON_RESOLVED"` | 400 (fixed set; workflows Later) | API | §3.3, §11 Later |
| TC-ACT-TPL-107 | Hard delete not offered | A1 | DELETE `/checklist-templates/{id}` | 405/404; template remains | API | §4 "no hard delete" |
| TC-ACT-TPL-108 | Update template of other org | A1 of O1 | PUT O2 template | 404 | API | cross-org |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-TPL-201 | Duplicate item keys | A1 | Two items same `key` | 400 (Assumption, Gap G-18) | API | §3.3 |
| TC-ACT-TPL-202 | Template with zero items | A1 | `items: []` | Behaviour per Gap G-18 | API | §3.3 |
| TC-ACT-TPL-203 | Item order honoured | Items with order 3,1,2 | Instance created | Items displayed in order 1,2,3 | Integration | §3.3 order |
| TC-ACT-TPL-204 | Re-enable disabled template | Disabled | Behaviour per Gap G-18 (no enable endpoint) | — | API | §7 |
| TC-ACT-TPL-205 | Seeded template edited by admin | "Incident basics" | Remove "Notify support" | New incidents get 2 items; existing unchanged | Integration | §3.3 editable, AC14 |
| TC-ACT-TPL-206 | Template editor UI | A1 in admin area | Use `ChecklistTemplateEditor` to add item and rule | Saved; validation messages inline | UI | §8 |

### 2.11 Tracker link and outbound sync (TRK)

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-TRK-001 | Create follow-up with "Create in Jira" | O1 Jira up | POST follow-up then POST `/tracker-link` `{tracker: JIRA, mode: CREATE, version}` (or `syncTo: JIRA`) | `IssueTracker.create` called once with `IssueDraft{title, description, priority, dueDate, assignee=ownerId, teamId, actionId, incidentUrl}`; `trackerLink{tracker: JIRA, externalKey: OPS-500, url, syncState: SYNCED, lastSyncedAt, lastRemoteVersion, lastSynced}`; `ActionTrackerLinked{tracker, externalKey, url}` | Integration | AC15, FR-ACT-05, D5 |
| TC-ACT-TRK-002 | Jira down at creation | Fake tracker throws `TrackerUnavailableException` | Create follow-up with Create in Jira | Action saved (201); `syncState=PENDING`; outbox retries with backoff; after tracker recovers: issue created, `externalKey`, `url` stored, `SYNCED`, `ActionTrackerLinked` | Integration | AC15, NFR-02 |
| TC-ACT-TRK-003 | Outbound change of synced field | F linked SYNCED | PATCH `{dueDate}` | Outbox row; worker calls `IssueTracker.update(OPS-500, changes={dueDate})` only; `SYNCED`; `lastSynced.dueDate` updated | Integration | §3.4 flow |
| TC-ACT-TRK-004 | Each synced field pushed | F linked | Change title, status, owner, dueDate, priority in turn | Each produces `update` with mapped field (title→summary, owner→assignee) | Integration | §3.4 synced fields |
| TC-ACT-TRK-005 | Preview existing issue | `OPS-123` exists with different title and due date | GET `/tracker-link/preview?tracker=JIRA&externalKey=OPS-123` | 200; lists only differing synced fields (title, dueDate) with Firebreak vs issue values; no writes | API | §3.4 step 3, AC25 |
| TC-ACT-TRK-006 | Link existing Jira issue | F not linked; `OPS-123` unlinked | POST `/tracker-link` `{tracker: JIRA, mode: LINK_EXISTING, externalKey: OPS-123, version}` | 200; `IssueTracker.fetch` called; `IssueTracker.create` NOT called; link stored `PENDING` with `lastSynced` = fetched values; outbox pushes Firebreak values via `update`; description/comments not sent; then `SYNCED`; `ActionTrackerLinked` | Integration | §3.4 I7, AC25 |
| TC-ACT-TRK-007 | Unlink | F linked to OPS-123 | DELETE `/tracker-link` | 200; `trackerLink=null`; no delete call to tracker; `ActionTrackerUnlinked{tracker, externalKey, url}` | API | §3.4 step 5, §7 |
| TC-ACT-TRK-008 | Resync from ERROR | F `syncState=ERROR` | POST `/tracker-link/resync` | Retry attempted; on success `SYNCED` with fresh remote values | API | §7 resync |
| TC-ACT-TRK-009 | Relink after unlink | TRK-007 done | Link OPS-123 again | 200 (no longer linked to any action) | API | §3.1 inv. 5 |
| TC-ACT-TRK-010 | Linear and GitHub [v1] | Linear / GitHub fakes connected | CREATE and LINK_EXISTING with `tracker: LINEAR` / `GITHUB` | Same behaviour as Jira | Integration | FR-ACT-05 [v1] |
| TC-ACT-TRK-011 | Tracker down never blocks the action | Tracker unavailable | PATCH, status change, convert on linked F | All return 200 immediately; outbox `PENDING` | Integration | NFR-02 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-TRK-101 | Link unknown issue key | `OPS-404` missing (`fetch` throws `TrackerRejectedException`) | LINK_EXISTING `OPS-404` | 400 "issue not found"; no link; no events | API | §3.4 step 1, AC25 |
| TC-ACT-TRK-102 | Tracker unreachable during lookup | `fetch` throws `TrackerUnavailableException` | LINK_EXISTING | 400 "issue not found" (not reachable) | API | §3.4 step 1 |
| TC-ACT-TRK-103 | Key already linked to another action | `OPS-200` linked to A-2 | Link OPS-200 to F | 409; `ApiError` names A-2; no change | API | §3.4 step 2, inv. 5, AC25 |
| TC-ACT-TRK-104 | Action already linked | F linked to OPS-123 | Link OPS-124 / CREATE | 409 | API | §3.4 step 2, inv. 5 |
| TC-ACT-TRK-105 | Tracker link on LIVE action | Live A | POST `/tracker-link` | 400/409, no link (only FOLLOW_UP; Gap G-20 for code) | API | §3.1 inv. 5 |
| TC-ACT-TRK-106 | LINK_EXISTING without externalKey | F | `{tracker: JIRA, mode: LINK_EXISTING}` | 400 naming `externalKey` | API | §7 |
| TC-ACT-TRK-107 | Invalid tracker / mode | F | `tracker: ASANA`; `mode: SYNC` | 400 | API | §3.4 |
| TC-ACT-TRK-108 | Tracker not connected | O3 (`isConnected=false`) | CREATE | Rejected (400, Assumption, Gap G-20); action unchanged | API | §4.1 isConnected |
| TC-ACT-TRK-109 | Viewer link / preview / unlink / resync | V1 | Each endpoint | 403 | API | AC8 |
| TC-ACT-TRK-110 | Stale version on link | F version changed | Link with old version | 409 | API | §4 linkExistingIssue |
| TC-ACT-TRK-111 | Unlink when no link | F not linked | DELETE `/tracker-link` | 404/409 (Gap G-25) | API | §7 |
| TC-ACT-TRK-112 | Linear/GitHub in MVP | MVP build | `tracker: LINEAR` | Rejected (feature not available) | API | §11 phasing [v1] |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-TRK-201 | 24 h of failures → ERROR | Tracker unavailable | Advance clock 23h59m: still `PENDING`; advance to 24h | `syncState=ERROR`; exactly one `ActionSyncFailed{actionId, tracker, externalKey, error}` | Integration | §3.4 conflict table |
| TC-ACT-TRK-202 | Rejected update → ERROR without retry | `update` throws `TrackerRejectedException` | Outbox send | No retry; `ERROR`; `ActionSyncFailed` (Assumption) | Integration | §4.1 |
| TC-ACT-TRK-203 | Outbox preserves change order | Tracker down; 3 sequential title edits | Tracker recovers | Final remote title = last local title | Integration | §3.4 flow |
| TC-ACT-TRK-204 | Concurrent link of same key to two actions | F1, F2 unlinked | Link OPS-123 to both concurrently | One 200, other 409 | Integration | inv. 5 |
| TC-ACT-TRK-205 | Preview with no differences | Issue matches action | GET preview | 200 empty diff | API | §3.4 step 3 |
| TC-ACT-TRK-206 | Link existing whose assignee not a Firebreak user | OPS-123 assignee unknown | Link | Firebreak owner pushed (Firebreak wins at link time) | Integration | §3.4 design decision |
| TC-ACT-TRK-207 | Key case / whitespace | — | `externalKey: " ops-123 "` | Behaviour per Gap G-20 | API | §3.4 |
| TC-ACT-TRK-208 | Converted live action then linked | Live A converted | Link | 200 | Integration | inv. 4, 5 |
| TC-ACT-TRK-209 | Unlink while outbox pending | F `PENDING` | DELETE link | Pending sends cancelled/not applied to unlinked key (Assumption, Gap G-20) | Integration | §3.4 |
| TC-ACT-TRK-210 | Follow-up on restricted incident synced | `INC-R` follow-up | Create in Jira | `IssueDraft.incidentUrl` only (no extra restricted data beyond draft fields) | Contract | NFR-08 |

### 2.12 Inbound sync and conflicts (SYNC)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-SYNC-001 | Jira moves issue to Done | F TODO linked OPS-500 SYNCED | `applyRemoteChange{JIRA, OPS-500, remoteVersion r2, changedAt, fields{status: DONE}}` | F DONE; `completedAt` set; `ActionStatusChanged` actor `IntegrationActor("jira")`; AuditEvent actor `IntegrationActor("jira")`; `lastSynced.status=DONE`; no outbound echo | Integration | AC16, NFR-07 |
| TC-ACT-SYNC-002 | Echo of our own change ignored | Local title change pushed; `lastSynced.title="New"` | Webhook `fields{title: "New"}` | Ignored: no `ActionUpdated`, no AuditEvent, no outbound write | Integration | §3.4 echo suppression, AC16 |
| TC-ACT-SYNC-003 | Different fields changed on each side | Local dueDate change pending; remote changes priority | Apply remote change | Both kept: local dueDate, remote priority; no `ActionSyncConflictResolved` | Integration | AC17 |
| TC-ACT-SYNC-004 | Same field, remote later wins | Local title "L" at t1; remote title "R" changedAt t2 > t1 | Apply | title "R"; `ActionSyncConflictResolved{field: title, localValue: "L", remoteValue: "R", winner: remote}`; "L" in AuditEvent | Integration | AC17 |
| TC-ACT-SYNC-005 | Same field, local later wins | Local "L" at t2; remote "R" at t1 < t2 | Apply | title "L" kept and pushed; event `winner: local`; "R" in audit log | Integration | AC17 |
| TC-ACT-SYNC-006 | Remote owner change to Firebreak user | Assignee mapped to R2 | Apply `{assignee: R2}` | `ownerId=R2`; `teamId` unchanged | Integration | §3.4, H2 |
| TC-ACT-SYNC-007 | Remote due date in the past accepted | Remote `dueDate` = last week | Apply | `dueDate` updated as is; no 400 | Integration | §3.1 inv. 3 |
| TC-ACT-SYNC-008 | Remote issue deleted | F linked | `remoteIssueDeleted(O1, JIRA, OPS-500)` | `syncState=REMOTE_DELETED`; action kept; drawer offers unlink | Integration | §3.4 |
| TC-ACT-SYNC-009 | Remote reopen Done → To Do | F DONE | Apply `{status: TODO}` | F TODO; `completedAt` cleared | Integration | §3.2 |
| TC-ACT-SYNC-010 | Conflict note shown in drawer | SYNC-004 done | Open drawer | Shows "Jira changed title, your change was overwritten" | UI | §3.4, §8 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-SYNC-101 | Remote status unmapped | — | `fields{status: null}` (unmapped) | Status unchanged; `warnings[]` contains "remote status not mapped" | Integration | AC18 |
| TC-ACT-SYNC-102 | Remote assignee not a Firebreak user | — | `assignee` unknown | Owner kept; warning "assignee not a Firebreak user" | Integration | AC18 |
| TC-ACT-SYNC-103 | Remote assignee cleared | — | `assignee: null` | Owner kept; warning | Integration | §3.4 |
| TC-ACT-SYNC-104 | Remote due date cleared | — | `dueDate: null` | Local due date kept; warning | Integration | §3.4 |
| TC-ACT-SYNC-105 | Unknown externalKey | No action linked to OPS-999 | `applyRemoteChange(OPS-999)` | No action changed; no exception surfaced to integrations (Assumption, Gap G-21) | Integration | §4 ExternalIssueSync |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-SYNC-201 | Same-field tie: remote wins | Local and remote change at identical timestamp | Apply | Remote value wins; `ActionSyncConflictResolved{winner: remote}` | Unit | §3.4 tie |
| TC-ACT-SYNC-202 | Webhook redelivered | SYNC-001 applied | Redeliver same `remoteVersion` | No change (values equal `lastSynced`); no events | Integration | §3.4 echo suppression |
| TC-ACT-SYNC-203 | Webhooks out of order | r3 applied, then r2 arrives | Apply r2 | r2 not applied over r3 (Assumption via `lastRemoteVersion`, Gap G-21) | Integration | §3.4 |
| TC-ACT-SYNC-204 | No ping-pong loop | Local change → push → webhook echo | Run sync both ways 10 cycles | Exactly 1 outbound update and 0 inbound changes applied | Integration | §3.4 echo |
| TC-ACT-SYNC-205 | Remote abandons follow-up without reason | Status mapping yields ABANDONED | Apply | Behaviour per Gap G-21 (abandonReason required for FOLLOW_UP) | Integration | §3.1 abandonReason |
| TC-ACT-SYNC-206 | Remote transition not allowed by §3.2 | F ABANDONED; remote → DONE | Apply | Behaviour per Gap G-21 (no 409 path for webhooks) | Integration | §3.2 |
| TC-ACT-SYNC-207 | Remote title longer than 200 chars | Remote summary 255 chars | Apply | Behaviour per Gap G-21 | Integration | §3.1 title |
| TC-ACT-SYNC-208 | Change after REMOTE_DELETED | F REMOTE_DELETED | Remote change arrives | Ignored (Assumption) | Integration | §3.4 |
| TC-ACT-SYNC-209 | Remote change bumps version | Local client holds version v | Remote change applied (v+1), client PATCH with v | 409 for client | Integration | §3.1 version |
| TC-ACT-SYNC-210 | Same externalKey in two orgs | O1 and O2 both link `OPS-1` | Webhook for O2's OPS-1 | Only O2's action changes (RemoteIssueChange routing per Gap G-21) | Integration | cross-org |
| TC-ACT-SYNC-211 | Remote description change ignored | — | Webhook with description change only | No change (description sent once at creation only) | Integration | §3.4 |
| TC-ACT-SYNC-212 | Remote change on Closed incident follow-up | F in `INC-CL` | Remote status DONE | Applied | Integration | §3.1 inv. 2 |

### 2.13 Reminders and escalation (REM) [v1]

Clock: Thursday 2026-12-03, org O1 (`Asia/Kolkata`), policy defaults unless stated.

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-REM-001 | Due tomorrow → DUE_SOON once | Open F due Fri 2026-12-04, owner R1 | Run daily job | One `ActionNotifier.send{kind: DUE_SOON, recipients: [R1]}`; `FollowUpReminderSent{kind: DUE_SOON}` (not pushed); `ReminderLog` row | Integration | AC19, §3.5 |
| TC-ACT-REM-002 | Due Monday → DUE_SOON on Thursday before | F due Mon 2026-12-07 | Run on Wed 2026-12-02: nothing; run Thu 2026-12-03: DUE_SOON | Saturday and Sunday not counted | Unit/Integration | AC26, G4 |
| TC-ACT-REM-003 | Overdue → OVERDUE | F due Wed 2026-12-02 | Run Thu 2026-12-03 | One OVERDUE to owner | Integration | §3.5 |
| TC-ACT-REM-004 | OVERDUE repeated every 5 business days | REM-003 done | Run Thu 12-10 (5 business days later) | Second OVERDUE (subject to Gap G-7 "once per level") | Integration | §3.5 |
| TC-ACT-REM-005 | 7 business days overdue → ESCALATED | F due Tue 2026-11-24 owner R1 team T1 (escalation contacts [L1]) | Run Thu 2026-12-03 | One ESCALATED; recipients owner R1 then L1 (`Directory.escalationContacts`) | Integration | AC19, L2 |
| TC-ACT-REM-006 | Escalation default to team leads | F team T2 has no escalation contacts set | ESCALATED | Recipients include R2 and T2 leads (`L2`) | Integration | L2, D1 |
| TC-ACT-REM-007 | Re-running job sends nothing new | REM-001/005 done | Run job again same day | No new `send`, no new events | Integration | AC19 |
| TC-ACT-REM-008 | Saturday due date late from Sunday | F due Sat 2026-11-28 | Run Mon 2026-11-30 | OVERDUE | Integration | §3.5 |
| TC-ACT-REM-009 | Policy GET/PUT | A1 | PUT `/actions/settings` `{remindBeforeDays: 3, escalateAfterDaysOverdue: 5, enabled: true}`; R1 GET | 200; AuditEvent only; R1 sees values | API | §7 settings |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-REM-101 | No job on weekend | Clock Sat 2026-12-05 / Sun 12-06 (org tz) | Scheduler tick | Job does not run; no notices | Integration | AC26, §3.5 |
| TC-ACT-REM-102 | Policy disabled | `enabled=false` | Run job | No notices | Integration | §3.5 |
| TC-ACT-REM-103 | DONE / ABANDONED follow-ups ignored | F DONE, overdue | Run | No notices | Integration | §3.5 "open follow-up" |
| TC-ACT-REM-104 | Live actions ignored | Live action (no due date) | Run | No notices | Integration | §3.5 |
| TC-ACT-REM-105 | 6 business days overdue no escalation | F due Wed 2026-11-25 | Run Thu 12-03 | OVERDUE only (no ESCALATED) | Unit | §3.5 boundary |
| TC-ACT-REM-106 | Due in 3 business days no DUE_SOON | F due Tue 2026-12-08 | Run Thu 12-03 | No DUE_SOON | Unit | §3.5 boundary |
| TC-ACT-REM-107 | Responder PUTs policy | R1 | PUT `/actions/settings` | 403 | API | §7 |
| TC-ACT-REM-108 | Viewer GETs policy | V1 | GET `/actions/settings` | 403 | API | §7 GET Responder |
| TC-ACT-REM-109 | Invalid policy values | A1 | `remindBeforeDays: -1`, `escalateAfterDaysOverdue: 0` | 400 (Assumption, Gap G-8) | API | §3.5 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-REM-201 | Job runs in org time zone | O1 IST; clock Fri 2026-12-04T20:00Z (= Sat 01:30 IST) | Scheduler tick | Treated as Saturday: no run | Unit | §3.5, G4 |
| TC-ACT-REM-202 | Due date moved after DUE_SOON | DUE_SOON sent; due date extended 2 weeks then approaches again | Run | Behaviour per Gap G-7 (ReminderLog once per level) | Integration | §3.5 |
| TC-ACT-REM-203 | Follow-up reopened after DONE | F overdue, DONE, reopened | Run | Behaviour per Gap G-7 | Integration | §3.5 |
| TC-ACT-REM-204 | Owner deactivated | Owner D1 deactivated, F overdue 7 days | Run | Escalation still reaches team contacts (Assumption, Gap G-13) | Integration | §6 UserDeactivated |
| TC-ACT-REM-205 | Follow-up on restricted incident | F in `INC-R` | Run | Notice sent to owner; escalation contacts not members get no title (Assumption, Gap G-13) | Integration | NFR-08 |
| TC-ACT-REM-206 | Due today | F due Thu 2026-12-03 | Run Thu | DUE_SOON (0 business days ≤ 2), not OVERDUE | Unit | §3.5 |
| TC-ACT-REM-207 | Notifier failure | `ActionNotifier.send` throws | Run | Not logged as sent; retried next run; other actions still processed (Assumption) | Integration | §3.5 |
| TC-ACT-REM-208 | Multiple orgs different zones | O1 IST and O2 NY | Run at 2026-12-04T02:00Z | Each org evaluated on its own local date | Integration | G4 |
| TC-ACT-REM-209 | Policy change takes effect next run | `remindBeforeDays` 2 → 5 | Run | New window applied | Integration | §3.5 |
| TC-ACT-REM-210 | Settings UI | A1 | `FollowUpPolicySettings` save | Values persisted | UI | §8 |

### 2.14 Follow-up list, stats and bulk read (STS)

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-STS-001 | Org follow-up list with filters | 30 follow-ups across teams | GET `/actions/follow-ups?teamId=T1&status=TODO&overdue=true&dueFrom=2026-11-01&dueTo=2026-11-30&page=0` | 200 page of matching follow-ups only; paging metadata | API | §7, FR-ACT-05 |
| TC-ACT-STS-002 | My follow-ups | R1 | `?ownerId=R1` / ActionsPage "My follow-ups" tab | Only R1's | API/UI | §8 ActionsPage |
| TC-ACT-STS-003 | Stats AC example | T1: 4 due in period (3 done on time, 1 done late), 1 abandoned | GET `/actions/follow-ups/stats?teamId=T1&from&to` | `due=4`, `doneOnTime=3`, `doneLate=1`, `abandoned=1`, `onTimeRate=0.75` | API | AC20, §10, H6 [v1] |
| TC-ACT-STS-004 | doneOnTime at 23:30 local on due date | O1 IST; F due 2027-03-10 | DONE at 2027-03-10T18:00Z (23:30 IST) | Counted `doneOnTime` | Unit | AC24, G4 |
| TC-ACT-STS-005 | done next day local is late | F due 2027-03-10 | DONE at 2027-03-10T18:31Z (00:01 IST 11 Mar) | `doneLate` | Unit | §3.6 |
| TC-ACT-STS-006 | Credit only follow-up's own team | Owner R1 in T1 and T2, F.teamId=T1 | Stats for T2 | F not counted for T2 | Integration | H2 |
| TC-ACT-STS-007 | openOverdue and ageing | Open F past due, due date changed twice | Stats | `openOverdue` counts it; ageing days open, days past `originalDueDate`, change count = 2 | Unit | §3.6, FR-RPT-03 |
| TC-ACT-STS-008 | FollowUpStatsQuery.byTeam | reporting caller | `byTeam(O1, from, to)` | One `TeamFollowUpStats` per team, same numbers as REST | Integration | §4 |
| TC-ACT-STS-009 | Bulk read for rebuild | 250 follow-ups incl. 10 on `INC-R` | System caller pages `allFollowUpsForRebuild(O1, size 100)` | Pages return all 250 incl. restricted; stable ascending id order; no duplicates/missing | Integration | AC27, H4 [v1] |
| TC-ACT-STS-010 | Stats tab | R1 | ActionsPage Stats tab | Shows `onTimeRate` with `abandoned` count next to it | UI | §8, H6 [v1] |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-STS-101 | Bulk read by non-system caller | `UserActor(A1)` | `allFollowUpsForRebuild` | `ForbiddenException` → 403 | Integration | AC27 |
| TC-ACT-STS-102 | Invalid filters | — | `dueFrom > dueTo`; `overdue=maybe`; `page=-1` | 400 naming parameter (Assumption for range order) | API | §7 |
| TC-ACT-STS-103 | Stats from > to | — | `from=2026-12-31&to=2026-12-01` | 400 (Assumption) | API | §7 |
| TC-ACT-STS-104 | Unauthenticated | none | GET follow-ups | 401 | API | common §3.6 |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-STS-201 | Restricted follow-ups hidden in list | R4 not member of `INC-R` | GET `/actions/follow-ups` | `INC-R` follow-ups absent; total count excludes them | API | AC8, NFR-08 |
| TC-ACT-STS-202 | Restricted follow-ups as counts in stats | R4 | GET stats | Counts include `INC-R` follow-ups; response contains no titles/ids from `INC-R` | API | §7 restricted, NFR-08 |
| TC-ACT-STS-203 | Zero due in period | T2 nothing due | Stats | `due=0`; `onTimeRate` null/absent, no divide-by-zero (Gap G-19) | Unit | §3.6 |
| TC-ACT-STS-204 | Abandoning shown next to rate | 4 due: 2 on time, 2 abandoned | Stats | `due=2`, `onTimeRate=1.0`, `abandoned=2` visible together | Unit | H6 |
| TC-ACT-STS-205 | Period by due date | F due 2026-11-30, done 2026-12-02 | Stats Nov | Counted in Nov as `doneLate` | Unit | §3.6 |
| TC-ACT-STS-206 | Live actions excluded | Live DONE actions | Stats | Not counted | Unit | §3.6 |
| TC-ACT-STS-207 | Pagination boundaries | 21 follow-ups, page size 20 | page 0, 1, 2 | 20, 1, 0 items; consistent sort (Gap G-22) | API | NFR-05 |
| TC-ACT-STS-208 | Cross-org isolation of list/stats | O2 data exists | R1 queries | No O2 rows or counts | API | common §3.5 |
| TC-ACT-STS-209 | Data captured from MVP | Follow-ups created in MVP | v1 stats | `completedAt`, `originalDueDate` present for historical rows | Integration | §11 MVP |
| TC-ACT-STS-210 | "owner left" flag on team list | F owned by deactivated D1 | Team follow-ups tab | F flagged "owner left" | UI | §6 UserDeactivated |
| TC-ACT-STS-211 | Bulk read stable with concurrent inserts | Rebuild paging while new follow-ups created | Page through | Order by id stable; no row returned twice | Integration | H4 |

### 2.15 Runbook steps as actions (RBK) [v1]

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-RBK-001 | 5 steps → 5 TODO actions in order | `INC-1`; catalog runbook link RL1 on service S1 | POST `/actions/from-runbook` `{serviceId: S1, runbookLinkId: RL1, steps: [s0..s4]}` | 201; 5 actions TODO, consecutive numbers in step order, `source=RUNBOOK`, `runbookStep{serviceId: S1, runbookLinkId: RL1, stepIndex: 0..4}`; 5 `ActionCreated` with `runbookStep` | API | AC21, FR-ACT-07 |
| TC-ACT-RBK-002 | Edited steps used as titles | Picker pre-filled from `ServiceCatalog.runbooks`, user edits step 2 | Submit | Action titles match edited text | UI | OQ 4 |
| TC-ACT-RBK-003 | Runbook actions behave as normal live actions | RBK-001 done | Change status, assign owner | Standard rules | Integration | FR-ACT-07 |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-RBK-101 | Unknown service / runbook link | — | `runbookLinkId: random` | 400; no actions | API | §6 catalog.api |
| TC-ACT-RBK-102 | Empty steps | — | `steps: []` | 400 naming `steps` (Assumption) | API | §4 |
| TC-ACT-RBK-103 | Step text > 200 chars | — | One step 201 chars | 400; no actions created (all-or-nothing, Assumption) | API | §3.1 title |
| TC-ACT-RBK-104 | Resolved incident | `INC-RES` | from-runbook | 409 (live actions only while active, Assumption) | API | §3.1 inv. 1 |
| TC-ACT-RBK-105 | Viewer | V1 | from-runbook | 403 | API | AC8 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-RBK-201 | Same runbook submitted twice | RBK-001 done | Submit again | Behaviour per Gap G-2 (no requestId on runbook command) | API | §4 |
| TC-ACT-RBK-202 | Concurrent manual creation during runbook batch | — | Live create while 5-step batch runs | Runbook actions numbers still contiguous? Gap G-24; no duplicate numbers | Integration | §3.1 number |
| TC-ACT-RBK-203 | Runbook service not linked to incident | S2 not affected | from-runbook S2 | Behaviour per Gap G-2 | API | FR-ACT-07 |

### 2.16 Access control, restricted incidents and tenancy (ACC)

#### 2.16.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-ACC-001 | Viewer reads board / detail / checklists | V1, non-restricted `INC-1` | GET list, detail, checklists | 200 each | API | §7 Viewer + View |
| TC-ACT-ACC-002 | Seatless paged user acts | P1 (Viewer, no seat) paged into `INC-1`; `canEdit=true` | Create action, change status, tick checklist item, convert | 2xx each; actor `UserActor(P1)` | API | FR-ADM-06, §7 |
| TC-ACT-ACC-003 | Restricted member reads and writes | R1 member of `INC-R` | GET and POST actions | 200/201 | API | FR-DEC-07 |
| TC-ACT-ACC-004 | API-key access same as session | API key of R1 | POST action | 201; `source=API` | API | common §3.6 |

#### 2.16.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-ACC-101 | Viewer gets 403 on every write | V1 not paged | POST actions, PATCH, `/status`, `/convert-to-follow-up`, POST/DELETE `/links`, POST/DELETE `/tracker-link`, `/resync`, `/from-runbook`, POST `/checklists`, item `/complete` `/reopen` `/skip` | 403 for each; no events, no AuditEvent | API | AC8 |
| TC-ACT-ACC-102 | Non-member gets 404 on restricted actions | R4 not member of `INC-R` | GET list, GET detail, GET checklists, preview | 404 each (not 403; no existence leak) | API | AC8, NFR-08 |
| TC-ACT-ACC-103 | Non-member write on restricted | R4 | POST / PATCH on `INC-R` actions | 404 | API | NFR-08 |
| TC-ACT-ACC-104 | Restricted Viewer member cannot write | V1 member of `INC-R` (View only) | POST action | 403 | API | §7 |
| TC-ACT-ACC-105 | Cross-org access | U2 (O2) | GET/PATCH `INC-1` actions; `ActionQuery.find` of O1 action | 404; no data | API | common §3.5 |
| TC-ACT-ACC-106 | Unauthenticated | none | Any endpoint | 401 | API | common §3.6 |
| TC-ACT-ACC-107 | findByNumber on restricted for non-member (chat) | R4 via Slack | `findByNumber(INC-R, 1)` with R4 context | Empty / not found | Integration | NFR-08 |

#### 2.16.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-ACC-201 | Member removed from restricted mid-session | R2 board open on `INC-R`; R2 removed | Next GET / push | 404; pushed events no longer delivered to R2 | API/E2E | NFR-08 |
| TC-ACT-ACC-202 | Push events respect access | R4 subscribed to org-wide stream | Action on `INC-R` changes | R4 receives no event / title | E2E | NFR-08, §5 Push |
| TC-ACT-ACC-203 | Paged user unpaged | P1 removed from incident | P1 POST action | 403/404 (per `IncidentAccess`) | API | FR-ADM-06 |
| TC-ACT-ACC-204 | Owner of follow-up loses access | R2 owner of F in `INC-R`, removed | R2 GET `/actions/follow-ups?ownerId=R2` | F not listed (Assumption, Gap G-12) | API | NFR-08 |
| TC-ACT-ACC-205 | Seatless paged Viewer vs AC8 | P1 role Viewer | P1 write | Allowed (FR-ADM-06 overrides AC8 "Viewer 403"; Gap G-4) | API | FR-ADM-06, AC8 |
| TC-ACT-ACC-206 | Error body shape | Any 4xx above | Inspect body | `ApiError{code, message, details[], traceId}`; no stack trace | API | common §2 |

### 2.17 Audit (AUD)

#### 2.17.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-AUD-001 | One AuditEvent per action write | — | createLive, createFollowUp, update, changeStatus, convertToFollowUp, link, unlink, linkExistingIssue, unlink tracker, createFromRunbook (per action) | Exactly one `AuditEvent` per change with `entityType`, `entityId`, `action`, `before`, `after`, actor | Integration | AC22, NFR-07 |
| TC-ACT-AUD-002 | Checklist writes audited | — | Create instance, complete, reopen, skip, auto-complete | AuditEvent each; auto-complete actor `SystemActor("actions.checklist")` | Integration | NFR-07 |
| TC-ACT-AUD-003 | Template and policy changes audited | A1 | Create/update/disable template; PUT policy | AuditEvent only (no IncidentEvent) | Integration | §5, NFR-07 |
| TC-ACT-AUD-004 | Sync-applied change audited | Inbound Jira change | Apply | AuditEvent actor `IntegrationActor("jira")` with before/after | Integration | NFR-07, AC16 |
| TC-ACT-AUD-005 | Conflict losing value in audit | SYNC-004 | Inspect audit | Losing value present | Integration | AC17 |
| TC-ACT-AUD-006 | UserDeactivated change audited | BRD-008 | Inspect | AuditEvent owner D1→null, system actor | Integration | NFR-07 |

#### 2.17.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-AUD-101 | Failed writes not audited | — | 400/403/404/409 cases | No AuditEvent | Integration | NFR-07 |
| TC-ACT-AUD-102 | No-op not audited | Same-status change, idempotent retry | — | No AuditEvent | Integration | §3.2, AC2 |

#### 2.17.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-AUD-201 | Rollback leaves no audit | Persistence fails after event publish attempt | Write | Neither domain event nor AuditEvent observed (transactional publish) | Integration | common §3.3 |
| TC-ACT-AUD-202 | Description change before/after for 10 000 chars | — | Update description | AuditEvent stores full before/after (Assumption) | Integration | NFR-07 |

### 2.18 Frontend (UI)

#### 2.18.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-UI-001 | Actions tab on incident page | `INC-1` | Open incident page | Actions tab shows `ActionBoard`; no separate incident-scoped nav item | E2E | F6, OQ 14 |
| TC-ACT-UI-002 | `/actions` page tabs | R1 | Navigate `/actions` | Tabs My follow-ups, Team follow-ups (filters team, overdue, status), Stats (v1); placeholder replaced | E2E | §8 ActionsPage |
| TC-ACT-UI-003 | FollowUpForm team prefill | R1 opens form | Choose owner R2 | Team pre-filled T2; change owner to R1 → T1 | E2E | §8, H2 |
| TC-ACT-UI-004 | Team stops following owner after manual pick | — | Pick team T2 manually, then change owner to R1 | Team stays T2 | E2E | §8 |
| TC-ACT-UI-005 | Due date picker in org tz | Browser tz UTC, org IST, local time 19:00Z | Open picker | "Today" = org date (2026-12-04); earlier dates disabled | E2E | §8, G4 |
| TC-ACT-UI-006 | Link existing Jira issue flow | F unlinked | Drawer → "Link existing issue" → enter OPS-123 → preview → confirm | Differing fields shown before confirm; after confirm `TrackerSyncBadge` PENDING→SYNCED | E2E | AC25, §8 |
| TC-ACT-UI-007 | TrackerSyncBadge and warnings | F with warnings, ERROR, REMOTE_DELETED | Open drawer | Badge reflects state; warnings listed; unlink offered for REMOTE_DELETED | E2E | §8, §3.4 |
| TC-ACT-UI-008 | ChecklistPanel | Instance with auto-completed and skipped items | Open incident | Progress bar; "auto-completed" tag; skip dialog requires reason | E2E | §8 |
| TC-ACT-UI-009 | Quick-add Enter to save | Board | Type title + Enter | Card appears; field cleared and focused | E2E | §8 |

#### 2.18.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-UI-101 | 409 conflict shown | Two tabs edit same action | Save in second | Message to reload; no silent overwrite | E2E | AC6 |
| TC-ACT-UI-102 | Viewer sees no write controls | V1 | Open board | Quick-add, status controls hidden/disabled | E2E | AC8 |
| TC-ACT-UI-103 | Validation messages | FollowUpForm | Submit empty | Inline errors per field from `ApiError.details[]` | E2E | AC4 |

#### 2.18.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-UI-201 | Push reconnect | Network drop 30 s | Reconnect | Board refetches and shows missed changes | E2E | NFR-03 |
| TC-ACT-UI-202 | Out-of-order push events | Older `ActionUpdated` arrives after newer | Render | Board shows latest version (compare `version`) | Unit (FE) | §5 |
| TC-ACT-UI-203 | Long unicode titles wrap | 200-char CJK title | Render on phone | No overflow; readable | E2E | NFR-09 |

---

## 3. Event contract tests (published + consumed)

### 3.1 Published events (`com.firebreak.actions.api.events`)

Common assertions for every row unless stated: record implements `IncidentEvent` (`orgId`, `incidentId`, `actor`, `occurredAt`, unique `eventId`); `timelineVisible()` = true; published after commit only; accompanied by one `AuditEvent`; push flag as in §5.

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-EVT-001 | `ActionCreated` shape | — | createLive, createFollowUp, createFromRunbook | Fields `actionId, number, kind, title, ownerId, teamId, status, priority, dueDate, source, runbookStep` populated (nulls for absent optional); pushed | Contract | §5 |
| TC-ACT-EVT-002 | `ActionUpdated` shape | — | PATCH title+owner+team | `changes` map field → {before, after} for only changed fields among title, description, owner, priority, dueDate, team; pushed | Contract | §5 |
| TC-ACT-EVT-003 | `ActionStatusChanged` shape | — | DONE, reopen, ABANDONED | `actionId, kind, from, to, reason, completedAt`; `completedAt` null on reopen; pushed | Contract | §5 |
| TC-ACT-EVT-004 | `ActionConvertedToFollowUp` shape | — | Convert | `actionId, ownerId, teamId, priority, dueDate`; pushed | Contract | §5 |
| TC-ACT-EVT-005 | `ActionLinked` / `ActionUnlinked` shape | — | Link/unlink H1 | `actionId, linkType=HYPOTHESIS, targetId`; pushed | Contract | §5 [v1] |
| TC-ACT-EVT-006 | `ActionTrackerLinked` / `ActionTrackerUnlinked` | — | Create/link/unlink | `actionId, tracker, externalKey, url`; pushed | Contract | §5 |
| TC-ACT-EVT-007 | `ActionSyncConflictResolved` | — | SYNC-004 | `actionId, field, localValue, remoteValue, winner`; pushed | Contract | §5, AC17 |
| TC-ACT-EVT-008 | `ActionSyncFailed` | — | TRK-201 | `actionId, tracker, externalKey, error` (no credentials/tokens in `error`); pushed | Contract | §5, NFR-06 |
| TC-ACT-EVT-009 | `FollowUpReminderSent` not pushed | — | REM-001 | `actionId, kind, dueDate, ownerId, teamId`; NOT relayed to web clients; `timelineVisible` per Gap G-26 | Contract | §5 [v1] |
| TC-ACT-EVT-010 | `ChecklistCreated` | — | CHK-001 | `checklistId, templateId, name, roleId, itemCount`; pushed | Contract | §5 |
| TC-ACT-EVT-011 | `ChecklistItemCompleted` | — | Manual and auto | `checklistId, itemId, text, autoCompleted, sourceEventId` (null for manual; consumed event's `eventId` for auto); pushed | Contract | §5, §3.3 |
| TC-ACT-EVT-012 | `ChecklistItemReopened` / `ChecklistItemSkipped` | — | Reopen / skip | `checklistId, itemId, reason`; pushed | Contract | §5 |
| TC-ACT-EVT-013 | Org-level changes publish AuditEvent only | — | Template create/update/disable; policy PUT | No `IncidentEvent` published | Contract | §5 |
| TC-ACT-EVT-014 | eventId unique and stable per event | — | 1 000 writes | All `eventId`s distinct; redelivery reuses the same id | Contract | common §2 |
| TC-ACT-EVT-015 | Actor correctness | — | User write, Slack create, Jira sync, auto-complete, UserDeactivated | `UserActor`, `IntegrationActor("slack")`, `IntegrationActor("jira")`, `SystemActor("actions.checklist")`, `SystemActor` respectively | Contract | FR-DOC-01 |
| TC-ACT-EVT-016 | No event on no-op / failure | — | Same-status, idempotent retry, echo, 4xx | Nothing published | Contract | §3.2, AC2 |
| TC-ACT-EVT-017 | Timeline consumer contract | `timeline` consumer test | Feed all published events | `timeline` records each `IncidentEvent` with timestamp and actor | Contract | FR-DOC-01 |
| TC-ACT-EVT-018 | Reporting consumer contract | `reporting` consumer test | Feed `ActionCreated`, `ActionStatusChanged`, `ActionUpdated(dueDate, team)`, `ActionConvertedToFollowUp` | Enough fields to rebuild per-team stats (teamId, dueDate, completedAt) | Contract | FR-RPT-03, H2 |
| TC-ACT-EVT-019 | Events carry ids not aggregates | — | Inspect records | No full `Action` / description body beyond specified fields | Contract | common §3.3 |

### 3.2 Consumed events

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-EVT-101 | `IncidentDeclared` | Fields `incidentId, severityId, typeId` | Publish | Matching incident checklists created; auto-complete facts checked | Contract | §6, AC9 |
| TC-ACT-EVT-102 | `IncidentSeverityChanged` | `incidentId, fromSeverityId, toSeverityId` | Publish | Newly matching templates added only | Contract | §6, AC12 |
| TC-ACT-EVT-103 | `IncidentDetailsUpdated` with/without type change | `incidentId, title, typeId` | Publish type change; title-only | Type change adds templates (v1); title-only no-op | Contract | §6, FR-DEC-06 |
| TC-ACT-EVT-104 | `IncidentStateChanged` | `incidentId, from, to` | to=Resolved / other | Flag set on Resolved only; no action changes | Contract | §6 |
| TC-ACT-EVT-105 | `RoleAssigned` | `incidentId, roleId, roleKey, userId, previousUserId?, kind` | First / reassign | Create role checklist / move open items; complete `ROLE_ASSIGNED` items | Contract | §6, AC13 |
| TC-ACT-EVT-106 | `RoleHandedOver` | `incidentId, roleId, fromUserId, toUserId` | Publish | Open items move to `toUserId` | Contract | §6 |
| TC-ACT-EVT-107 | `StatusUpdatePublished` | `incidentId, audience, updateId` | Publish | Matching items completed | Contract | §6, AC10 |
| TC-ACT-EVT-108 | `PublicUpdatePublished` | `incidentId, updateId, firstUpdate` | Publish | `PUBLIC_UPDATE_PUBLISHED` items completed | Contract | §6 |
| TC-ACT-EVT-109 | `UserDeactivated` | `userId` | Publish | Open live → unowned; follow-ups flagged | Contract | §6, AC7 |
| TC-ACT-EVT-110 | Redelivery of every consumed event | Each consumed event processed once | Redeliver same `eventId` | No duplicate checklists/items/events | Contract | AC11, common §2 |
| TC-ACT-EVT-111 | Consumed event for unknown incident / other org | — | Publish with unknown `incidentId` | No error loop; nothing created; logged | Contract | §6 |
| TC-ACT-EVT-112 | Listener failure retried | Listener throws transiently | Spring Modulith registry | Event re-delivered and processed once successful | Integration | common §3.3 |
| TC-ACT-EVT-113 | Owner-spec field names match | Consumer-driven contracts with incident, people, comms, statuspage, admin | Run provider verification | All assumed fields exist with expected types | Contract | OQ 7 |

### 3.3 SPI contracts

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-EVT-201 | `IssueTracker` exception semantics | Fake throws each type | Outbox send | `TrackerUnavailableException` → retry/PENDING; `TrackerRejectedException` → no retry, ERROR | Contract | §4.1 |
| TC-ACT-EVT-202 | `IssueTracker.fetch` not found | — | fetch missing key | `TrackerRejectedException` → 400 "issue not found" | Contract | §4.1, §3.4 |
| TC-ACT-EVT-203 | `ActionNotifier.send` payload | — | Each reminder kind | `ActionReminder{kind, actionId, incidentId, title, dueDate, recipients(UserIds, TeamId?), link}` | Contract | §4.1 |
| TC-ACT-EVT-204 | No tracker credentials in module | Static scan | Search config/persistence | No credential fields/secrets in `firebreak-actions` | Contract | NFR-06 |
| TC-ACT-EVT-205 | Module dependency rules | ArchUnit / Modulith verify | Verify | Depends only on common, admin, catalog, incident, people, context, comms, statuspage `api`; not on timeline or integrations | Unit | common §3.2, §9 |

---

## 4. Non-functional tests (measurable)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ACT-NFR-001 | Push latency | 500 WebSocket/SSE clients on one board | 100 action/checklist writes | p95 commit→client receive < 2 s | NFR | NFR-03 |
| TC-ACT-NFR-002 | Board list latency | Incident with 200 actions | 1 000 GET list requests | p95 < 300 ms | NFR | NFR-03 |
| TC-ACT-NFR-003 | Scale: concurrent incidents | 50 active incidents, 500 viewers on one | Mixed load 30 min | Error rate < 0.1%; NFR-001/002 targets hold | NFR | NFR-05 |
| TC-ACT-NFR-004 | Daily reminder job volume | 100 000 open follow-ups in one org | Run job | Completes within one run window before next business day (budget not specified, Gap G-27); each eligible action notified exactly once | NFR | NFR-05, §3.5 |
| TC-ACT-NFR-005 | Follow-up list paged | 100 000 follow-ups | GET `/actions/follow-ups` | Response always paged; p95 < 300 ms (Assumption) | NFR | NFR-05 |
| TC-ACT-NFR-006 | Degraded mode: Slack down | Slack integration unavailable | Create/update actions and tick checklists via web UI | All succeed | NFR | NFR-02 |
| TC-ACT-NFR-007 | Degraded mode: Jira down 2 h | Tracker unavailable | 500 follow-up edits | All API writes succeed with no added latency > 50 ms p95; queued; all synced after recovery; no `ERROR` before 24 h | NFR | NFR-02, AC15 |
| TC-ACT-NFR-008 | Input limits and injection | OWASP ZAP / fuzz | Fuzz all body/query fields | No 5xx; over-limit inputs 400; no SQL/JSON injection | NFR | NFR-06 |
| TC-ACT-NFR-009 | Markdown XSS | Payload list (OWASP XSS cheat sheet) | Render descriptions | No script execution | NFR | NFR-06 |
| TC-ACT-NFR-010 | Audit completeness | Random workload 10 000 writes | Compare writes vs AuditEvents | 1:1; before/after present; immutable (no update/delete path) | NFR | NFR-07, AC22 |
| TC-ACT-NFR-011 | Access check coverage | Endpoint inventory | Automated test hitting every endpoint as non-member of restricted incident | Every endpoint returns 404 / filters; no titles leak | NFR | NFR-08 |
| TC-ACT-NFR-012 | Accessibility | axe-core + manual screen-reader pass | ActionBoard, QuickAdd, Drawer, FollowUpForm, ChecklistPanel, OpenActionsPrompt | 0 WCAG 2.1 AA violations; keyboard-movable cards; non-colour unowned indicator | NFR | NFR-10, AC7 |
| TC-ACT-NFR-013 | Mobile usability | 375×812 viewport | Create action, change status, tick item | Completable without horizontal scroll; tap targets ≥ 24×24 px | NFR | NFR-09 |
| TC-ACT-NFR-014 | Auto-complete latency | Load as NFR-001 | Publish `StatusUpdatePublished` | Item DONE visible to viewers < 2 s | NFR | AC10, NFR-03 |
| TC-ACT-NFR-015 | Outbox retry backoff | Tracker down | Observe retry intervals | Increasing backoff; no hot loop (> 1 call/s per action prohibited, Assumption) | NFR | §3.4 |

---

## 5. Acceptance criteria traceability

| AC | Summary | Test IDs |
|----|---------|----------|
| 1 | Live action with only title → 201, TODO, next number, unowned, `ActionCreated` | TC-ACT-LIVE-001, TC-ACT-LIVE-002, TC-ACT-EVT-001 |
| 2 | Same `requestId` twice → one action | TC-ACT-LIVE-006, TC-ACT-LIVE-007, TC-ACT-LIVE-204, TC-ACT-AUD-102 |
| 3 | LIVE on Resolved 409; FOLLOW_UP on Closed OK | TC-ACT-LIVE-101, TC-ACT-FUP-002, TC-ACT-LIFE-102 |
| 4 | FOLLOW_UP missing owner/team/priority/due date → 400 naming fields | TC-ACT-FUP-101, TC-ACT-FUP-102, TC-ACT-FUP-103, TC-ACT-FUP-104, TC-ACT-FUP-105, TC-ACT-UI-103 |
| 5 | Disallowed transitions 409; DONE sets / reopen clears `completedAt`; abandon follow-up without reason 400 | TC-ACT-STAT-002, TC-ACT-STAT-007, TC-ACT-STAT-008, TC-ACT-STAT-101, TC-ACT-STAT-102, TC-ACT-STAT-103, TC-ACT-STAT-104, TC-ACT-STAT-105 |
| 6 | Same version edit → second 409 | TC-ACT-UPD-101, TC-ACT-STAT-106, TC-ACT-STAT-205, TC-ACT-CNV-107, TC-ACT-UI-101 |
| 7 | Unowned first, non-colour indicator; deactivated owner → unowned | TC-ACT-BRD-004, TC-ACT-BRD-005, TC-ACT-BRD-008, TC-ACT-NFR-012 |
| 8 | Viewer 403 on writes; non-member 404 on restricted; not in follow-ups list | TC-ACT-ACC-101, TC-ACT-ACC-102, TC-ACT-ACC-103, TC-ACT-STS-201, TC-ACT-TPL-101 |
| 9 | SEV1 declare → "Incident basics" with Assign IC DONE, autoCompleted | TC-ACT-CHK-001, TC-ACT-TPL-001 |
| 10 | First internal update completes "Post first update" < 2 s; "Notify support" stays OPEN | TC-ACT-CHK-003, TC-ACT-CHK-004, TC-ACT-NFR-014 |
| 11 | Replay `IncidentDeclared` / `RoleAssigned` → no duplicates | TC-ACT-CHK-201, TC-ACT-CHK-202, TC-ACT-EVT-110 |
| 12 | SEV3 → SEV1 adds SEV1-only templates, keeps progress | TC-ACT-CHK-011, TC-ACT-CHK-204 |
| 13 | Reassign role moves open items | TC-ACT-CHK-009, TC-ACT-CHK-010 |
| 14 | Editing template doesn't change existing checklists | TC-ACT-CHK-206, TC-ACT-TPL-205 |
| 15 | Create in Jira stores key/url/SYNCED; Jira down → PENDING then synced | TC-ACT-TRK-001, TC-ACT-TRK-002, TC-ACT-NFR-007 |
| 16 | Jira Done → action DONE with `IntegrationActor("jira")`; echo ignored | TC-ACT-SYNC-001, TC-ACT-SYNC-002, TC-ACT-AUD-004 |
| 17 | Same-field conflict: later wins, event, audit; different fields both kept | TC-ACT-SYNC-003, TC-ACT-SYNC-004, TC-ACT-SYNC-005, TC-ACT-AUD-005 |
| 18 | Unmapped status / unknown assignee → unchanged + warning | TC-ACT-SYNC-101, TC-ACT-SYNC-102 |
| 19 | (v1) DUE_SOON once; ESCALATED once at 7 days; rerun sends nothing | TC-ACT-REM-001, TC-ACT-REM-005, TC-ACT-REM-007 |
| 20 | (v1) Stats onTimeRate 0.75, abandoned 1 | TC-ACT-STS-003 |
| 21 | (v1) Hypothesis from other incident 400; 5 runbook steps → 5 TODO in order, RUNBOOK | TC-ACT-LNK-101, TC-ACT-LIVE-112, TC-ACT-RBK-001 |
| 22 | Every write → one AuditEvent with before/after | TC-ACT-AUD-001, TC-ACT-AUD-002, TC-ACT-AUD-003, TC-ACT-NFR-010 |
| 23 | No `teamId` → owner's primary; none → 400 naming `teamId`; owner change keeps team | TC-ACT-FUP-004, TC-ACT-FUP-104, TC-ACT-UPD-202 |
| 24 | Asia/Kolkata: today accepted, yesterday 400; done 23:30 local on due date = on time | TC-ACT-FUP-005, TC-ACT-FUP-106, TC-ACT-FUP-201, TC-ACT-UPD-203, TC-ACT-STS-004 |
| 25 | Link existing Jira issue: preview, push Firebreak values, unknown 400, already linked 409, no new issue | TC-ACT-TRK-005, TC-ACT-TRK-006, TC-ACT-TRK-101, TC-ACT-TRK-103, TC-ACT-UI-006 |
| 26 | (v1) Due Monday → DUE_SOON on Thursday; no weekend run | TC-ACT-REM-002, TC-ACT-REM-101, TC-ACT-REM-201 |
| 27 | (v1) `allFollowUpsForRebuild` returns all incl. restricted; non-system 403 | TC-ACT-STS-009, TC-ACT-STS-101 |

**Coverage: 27 / 27 acceptance criteria mapped to at least one test.**

---

## 6. Requirement traceability

| Requirement / decision | Test IDs (representative; see Ref columns for full set) |
|------------------------|----------------------------------------------------------|
| FR-ACT-01 Live actions, statuses, web/chat | LIVE-001..010, LIVE-101..113, STAT-*, LIVE-005/006 (Slack) |
| FR-ACT-02 Action board, unowned highlighted | BRD-001..012, BRD-201..210, UI-001 |
| FR-ACT-03 Links to hypotheses / timeline [v1] | LNK-001..004, LNK-101..105, LNK-201..204, EVT-005 |
| FR-ACT-04 Role/severity checklists, completion tracking | CHK-001..020, CHK-101..111, CHK-201..220, TPL-001 |
| FR-ACT-05 Follow-ups, owner/priority/due; two-way sync | FUP-*, CNV-*, TRK-*, SYNC-* |
| FR-ACT-06 Reminders/escalation; completion per team [v1] | REM-*, STS-003..008, STS-202..206 |
| FR-ACT-07 Runbook steps as actions [v1] | RBK-* |
| FR-PPL-01 Role checklists | CHK-008..010, CHK-215, TPL-003 |
| FR-PPL-02 Declarer is IC by default (auto-complete) | CHK-001, CHK-015 |
| FR-DEC-06 Incident-type checklists [v1] | CHK-012, CHK-212, TPL-008, EVT-103 |
| FR-DEC-07 Restricted incidents | ACC-102..104, ACC-201..204, STS-201..202, FUP-207 |
| FR-ADM-01 Configure checklists | TPL-* |
| FR-ADM-06 Seatless paged users act | LIVE-009, STAT-011, CHK-020, FUP-009, ACC-002, ACC-203, ACC-205 |
| FR-DOC-01 Every change is an event | EVT-001..019, EVT-017 |
| FR-DOC-05 PIR pre-fills follow-ups via `ActionQuery` | FUP-006, FUP-007 |
| FR-RPT-03 Completion rate and ageing [v1] | STS-003..008, EVT-018 |
| §10 ≥ 75% follow-ups by due date | STS-003, STS-004, STS-204 |
| G4 (goal) No action lost | LIFE-001..203, BRD-008, TRK-002 |
| NFR-02 Degraded mode | TRK-002, TRK-011, NFR-006, NFR-007 |
| NFR-03 Latency | BRD-007, NFR-001, NFR-002, NFR-014 |
| NFR-05 Scale | NFR-003, NFR-004, NFR-005, STS-207 |
| NFR-06 Security | LIVE-106..107, LIVE-208, NFR-008, NFR-009, EVT-204 |
| NFR-07 Audit | AUD-*, NFR-010 |
| NFR-08 Privacy | ACC-*, STS-201..202, NFR-011, REM-205 |
| NFR-09 Mobile | BRD-209, UI-203, NFR-013 |
| NFR-10 Accessibility | BRD-005, BRD-210, NFR-012 |
| D5 Jira first tracker | TRK-001..009, TRK-112 |
| G4 (decision) Calendar dates in org tz; business days | FUP-005, FUP-201..202, FUP-206, UPD-203, REM-002, REM-101, REM-201, STS-004 |
| H2 Team credit = follow-up's `teamId` | FUP-004, FUP-204, UPD-202, STS-006, UI-003 |
| H4 Bulk read for rebuild [v1] | STS-009, STS-101, STS-211 |
| H6 Abandoned excluded and shown separately [v1] | STS-003, STS-204, STS-010 |
| I7 Link existing issue by key | TRK-005, TRK-006, TRK-101..103, UI-006 |
| L2 / D1 Escalation to owner then team contacts (default leads) | REM-005, REM-006 |
| F6 Actions tab, `/actions` org list | UI-001, UI-002 |
| K2 `RequestContext` | ACC-004, ACC-105 (actor/org resolved from context) |
| Open questions 1–15 | OQ1: LNK-004, LNK-104, LNK-203; OQ2: CHK-014; OQ3: (frontend composition, out of scope); OQ4: RBK-002; OQ5: REM-005; OQ6: STS-204; OQ7: EVT-113; OQ8: TPL-003, TPL-008; OQ9: LIVE-005, SYNC-001; OQ10: CHK-015, CHK-016; OQ11: REM-002; OQ12: FUP-004; OQ13: TRK-006; OQ14: UI-001; OQ15: STS-009 |

---

## 7. Gaps, ambiguities and assumptions

| # | Gap / ambiguity | Affected tests | Assumption used |
|---|-----------------|----------------|-----------------|
| G-1 | Follow-up `priority`: §3.1 says "Required for FOLLOW_UP (default MEDIUM)" but AC4 says a missing priority returns 400. Contradictory. | FUP-103, FUP-105, CNV-104 | Test both outcomes until resolved; AC4 is treated as authoritative for REST. |
| G-2 | `RunbookStepsCommand` has no `requestId`; duplicate submission, partial failure (all-or-nothing) and runbooks of services not affected by the incident are unspecified. | RBK-102..104, RBK-201, RBK-203 | All-or-nothing; LIVE-creation state rules apply. |
| G-3 | Whether `reason` is required/allowed when abandoning a LIVE action, and what `reason` in `ActionStatusChanged` holds for non-abandon transitions. | STAT-203, STAT-206 | Optional for LIVE; ignored for other transitions. |
| G-4 | §7 role column says "Responder + Edit" and AC8 says "A Viewer gets 403 on any write", yet FR-ADM-06 / §7 note say seatless paged users (who may be Viewers) can act. Precedence not stated. | ACC-002, ACC-101, ACC-205 | `IncidentAccess.canEdit` for paged users overrides the org-role check. |
| G-5 | `ActionService.link` accepts `TimelineEvent(UUID)` but Open question 1 says timeline owns those links and actions stores no timeline ids; REST accepts only `HYPOTHESIS`. Behaviour when a linked hypothesis is deleted is not specified. | LNK-104, LNK-203, LNK-204 | REST rejects non-HYPOTHESIS types; `TimelineEvent` variant to be removed from the API. |
| G-6 | `requestId` scope (org / incident / caller), retention window and behaviour when the same `requestId` arrives with a different payload are unspecified. | LIVE-205, LIVE-007 | Scoped per org; same id returns original action regardless of payload. |
| G-7 | §3.5 "OVERDUE (once, then every 5 business days)" conflicts with "Each notice is sent once per action per level (`ReminderLog`)". Also unspecified: whether reminders reset after a due-date change or reopen. When `ESCALATED` recipients are notified "owner, then ... contacts" (sequenced or same send). | REM-004, REM-202, REM-203, REM-005 | Repeat OVERDUE every 5 business days; `ReminderLog` keyed by level + due date. |
| G-8 | `FollowUpPolicy` validation ranges (negative/zero/huge days, `remindBeforeDays` > `escalateAfterDaysOverdue`) not specified. | REM-109 | ≥ 0 / ≥ 1 integers. |
| G-9 | Invariant 1/2 list allowed states but not Detected (triage) or Declined; "Declared to Closed" ordering of PIR state for follow-ups is implicit. | LIVE-103, FUP-109 | Detected/Declined → 409. |
| G-10 | Conversion LIVE → FOLLOW_UP: allowed incident states, allowed action statuses (DONE/ABANDONED), whether status is preserved, and whether existing owner/priority on the action satisfy the requirement are not specified. | CNV-003, CNV-004, CNV-201, CNV-202 | Allowed in any state/status; status preserved; existing values reused. |
| G-11 | The "has open live actions" mark on Resolved: where stored, how exposed via REST, and when cleared. | LIFE-001, LIFE-202 | Derived on read; prompt hidden when no open live actions remain. |
| G-12 | Owner validation: must the owner be an active org member, and must they have View on a restricted incident? Visibility of a follow-up to an owner who loses access. | LIVE-111, LIVE-210, UPD-208, FUP-208, ACC-204 | Owner must be an active org user; access not checked at assignment. |
| G-13 | Deactivated/anonymised owners: display, reminders, escalation; what "flagged 'owner left'" is (field on `ActionView`?). Notices for restricted incidents to escalation contacts without View. | BRD-009, BRD-208, REM-204, REM-205, STS-210 | Flag exposed as a boolean on `ActionView`; escalation contacts receive title only if they have View. |
| G-14 | `ActionNotifier` kind `ASSIGNED` exists but no rule says when it is sent. | LIVE-003 | Not asserted. |
| G-15 | Checklist item transitions beyond complete/reopen/skip: skip a DONE item, complete a SKIPPED item, auto-complete after a person reopened an auto-completed item, who may tick role-checklist items (holder only?), manual attach of a role template. | CHK-209..211, CHK-220 | Any Edit user may tick; auto-complete re-applies on a new matching event. |
| G-16 | Checklist write endpoints take no `version`; concurrency behaviour undefined. | CHK-217 | Last write wins, single event. |
| G-17 | Whether checklists can be changed after Resolved/Closed. | CHK-218 | Allowed. |
| G-18 | Template validation: duplicate `key`, zero items, conflicting `roleId` plus severity/type filters, no re-enable endpoint. | TPL-201, TPL-202, TPL-204 | Unique keys, ≥ 1 item. |
| G-19 | `onTimeRate` when `due = 0`; whether `doneLate` counts items completed after the stats period; `ageing` units. | STS-203 | `onTimeRate = null`. |
| G-20 | Tracker link error mapping: link on LIVE action (400 vs 409), tracker not connected, external key normalisation, unlink while outbox is pending, whether `TrackerRejectedException` publishes `ActionSyncFailed`. | TRK-105, TRK-108, TRK-111, TRK-202, TRK-207, TRK-209 | 400 for LIVE and not connected; keys trimmed/upper-cased; pending sends dropped on unlink. |
| G-21 | Inbound sync: `RemoteIssueChange` has no `orgId` (same key in two orgs/sites); unknown keys; out-of-order `remoteVersion`; remote status leading to a transition not allowed by §3.2 or ABANDONED without reason; remote title > 200 chars; unmapped remote priority. | SYNC-105, SYNC-203, SYNC-205..207, SYNC-210 | Routing via integrations-provided org context; stale versions ignored; disallowed transitions → warning, no change. |
| G-22 | Length semantics (UTF-16 units vs code points), whitespace trimming, due-date upper bound, follow-up list page size/default sort. | LIVE-010, LIVE-105, FUP-205, STS-207 | Code points; trimmed; no upper bound; default sort `dueDate asc`. |
| G-23 | Whether server-managed/immutable fields in POST/PATCH bodies are rejected (400) or ignored. | LIVE-113, UPD-105, CNV-101 | Ignored on create; 400 on PATCH for immutables. |
| G-24 | Whether `number` may have gaps (failed or concurrent creates) and whether a runbook batch gets contiguous numbers. | LIVE-203, RBK-202 | Unique and increasing; gaps allowed. |
| G-25 | No-op semantics and status codes: PATCH with identical values, duplicate link, unlink of non-linked target, completing a DONE item, unlinking when no tracker link. | UPD-201, LNK-201, LNK-202, CHK-210, TRK-111 | 200 no-op without events. |
| G-26 | `FollowUpReminderSent` is an `IncidentEvent`; spec does not say whether it overrides `timelineVisible()` to false (comms' `UpdateReminderSent` does, decision E5). | EVT-009 | Should be `false`; confirm with timeline. |
| G-27 | NFR-05 "handles 100 k open follow-ups per run" has no time budget. | NFR-004 | Completes within 1 h. |
| G-28 | `ApiError.code` values for each failure (e.g. invalid transition, issue not found) are not defined; tests assert HTTP status and `details[]` only. | All negative API tests | — |
| G-29 | No delete endpoint for actions; whether actions can ever be removed (e.g. created by mistake) is unstated. | — | Not deletable; ABANDONED is the only way out. |
| G-30 | `overdue` flag definition for follow-ups due today or on a weekend, and whether DONE follow-ups can be `overdue`. | BRD-207, STS-001 | `overdue` = open and `dueDate < today` (org tz). |
