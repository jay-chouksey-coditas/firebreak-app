# firebreak-comms — Test Plan

**Module:** `firebreak-comms` (`com.firebreak.comms`)
**Source:** `backend/firebreak-comms/specs.md` (module), `requirement.md` v0.3; contracts from `backend/firebreak-common/specs.md` §2–§3; decisions from `docs/open-questions.md`
**Status:** Draft
**Date:** 2026-12-03

---

## 1. Scope and approach

### 1.1 Under test

- `StatusUpdateService` (publishNow, saveDraft, editDraft, publish, discard, list, deliveries, retryFailedDeliveries, previewRouting) and the `StatusUpdate` / `UpdateDelivery` state machines (spec §3.1–§3.2).
- Audience routing incl. restricted incidents (§3.3), degraded-mode delivery and retry (§3.2, §10 NFR-02).
- `CadenceService`, `IncidentCadence` rules, due-soon / overdue / overdue-repeat / resolved-update timers and the 30 s `SKIP LOCKED` scheduler (§3.5).
- `TemplateService` (find, list, render, renderSuggested, create/update/delete), the 12 seeded defaults, placeholders (§3.4).
- `CadencePolicy` and `CommsSettings` configuration (FR-ADM-01, decision E2).
- `ApprovalService` and `ApprovalPolicy` [v1] (§3.6, decision E3).
- `SubscriptionService` [v1] (FR-COM-06).
- `/incident update` chat-origin updates through `publishNow(source = CHAT)` [v1] (decision E4).
- AI drafting via `UpdateDraftAssistant` [Later] (FR-COM-09).
- `CommsBulkQuery` [v1] (decision H4).
- Events published (§5) and consumed (§6), `AuditEvent`s (NFR-07), REST API (§7), frontend feature `features/comms` (§8).

### 1.2 Out of scope

- Real Slack / email / SMS / chat DM sending, channel creation, LLM calls (`integrations`; replaced by fakes of the comms SPIs).
- Public status page, public updates, status-page subscribers (`statuspage`) — only the comms side of the contract (templates, approvals, "public update does not touch cadence") is tested.
- Timeline storage and rendering (`timeline`), "Post first update" checklist ticking (`actions`), §10 dashboards (`reporting`). Only the event contract they consume is tested here.
- Role assignment (`people`), current-state/impact authoring (`context`), incident lifecycle (`incident`): stubbed via their `api`.

### 1.3 Test levels

| Level | What | Tooling (indicative) |
|-------|------|----------------------|
| Unit | Pure rules: state machines, cadence arithmetic, placeholder parsing/rendering, routing table, contentHash, backoff schedule | JUnit 5, AssertJ, `MutableClock` |
| Integration | Module slice with DB: transactions, `SKIP LOCKED` scheduler, event publication, listeners for consumed events | Spring Modulith `@ApplicationModuleTest`, `Scenario`, Testcontainers PostgreSQL |
| API | REST endpoints, RBAC, `IncidentAccess`, `ApiError` mapping, status codes | MockMvc / REST-assured against `firebreak-app` |
| Contract (events) | Field presence/types of published events, `IncidentEvent`/`timelineVisible()`, consumed-event handling, idempotency on `eventId` | Event capture + JSON schema snapshot; ArchUnit for `IncidentEvent` rule |
| E2E/UI | `UpdateComposer`, `CadenceBanner`, `CommsPage`, admin pages, `ApprovalPanel`, subscriptions, push | Playwright against full app with fake SPIs; axe-core |
| NFR | Latency, scale, degraded mode, audit, scheduler accuracy, accessibility | k6/Gatling, chaos toggles on fakes, axe-core |

### 1.4 Test ID scheme

`TC-COM-<AREA>-NNN`, areas:

| Area | Meaning |
|------|---------|
| PUB | Publish and one-action fan-out (FR-COM-01) |
| DRF | Draft lifecycle and `StatusUpdate` state machine |
| RTE | Audience routing, routing preview, restricted incidents (FR-COM-07, NFR-08) |
| DLV | `UpdateDelivery`, retries, degraded mode (NFR-02) |
| CAD | Cadence, reminders, overdue flags (FR-COM-02, §10) |
| TPL | Templates and rendering (FR-COM-03, FR-DEC-06) |
| CFG | Cadence policies and comms settings (FR-ADM-01, E2) |
| APR | Approval workflow [v1] (FR-COM-05, E3) |
| SUB | Stakeholder subscriptions [v1] (FR-COM-06) |
| CHT | Chat-origin updates `/incident update` [v1] (E4) |
| AI | AI-assisted drafting [Later] (FR-COM-09) |
| SEC | Cross-cutting access control and tenant isolation (NFR-08) |
| BLK | `CommsBulkQuery` [v1] (H4) |
| UI | Frontend E2E (§8) |
| EVT | Event contract tests (§3 of this plan) |
| NFR | Non-functional tests (§4 of this plan) |

### 1.5 Test data and fixtures

| Fixture | Definition |
|---------|-----------|
| Orgs | `O1` Paid plan (entitlement `EXTERNAL_MESSAGE_APPROVALS` granted); `O2` Free plan; `OX` foreign org with its own incident `INC-X`, template, settings, user `XU` |
| Users in `O1` | `ADM` Admin; `CL` Responder, Comms Lead on `INC-1`; `IC` Responder, Incident Commander on `INC-1`; `RSP` Responder with no role; `VWR` Viewer; `VWR2` Viewer member of `INC-R`; `PGD` Viewer paged into `INC-1` (member source `PAGED`, no seat, FR-ADM-06); `AP1`, `AP2` listed approvers; `AP3` member of approver team `TAPR`; `SMSU` Viewer with phone contact |
| Severities (`O1`) | `SEV1` rank 1, `SEV2` rank 2, `SEV3` rank 3, `SEV4` rank 4 |
| Seeded `CadencePolicy` | SEV1 first 15 / interval 30; SEV2 15 / 60; SEV3 60 / 120; SEV4 interval null; all `reminderLeadMinutes` 5, `overdueRepeatMinutes` 15 |
| Incidents | `INC-1` STANDARD, SEV1, declared 10:00Z, affected service `S1`, state `INVESTIGATING`; `INC-2` STANDARD SEV2 declared 10:00Z; `INC-3` STANDARD SEV3; `INC-R` RESTRICTED SEV1, members `CL`, `IC`, `VWR2`; `INC-4` STANDARD SEV4; services `S1`, `S2` |
| `CommsSettings` (`O1`) | `broadcastChannelRef = "#incidents"`; `stakeholderEmailLists`: SEV1 → `a@ex.test`, `b@ex.test`, `c@ex.test`; SEV2 → `d@ex.test`; SEV3 → empty |
| `ApprovalPolicy` (`O1`, v1 tests) | `enabled = true`, `approverUserIds = [AP1, AP2, CL]`, `approverTeamIds = [TAPR]` |
| SPI fakes | `FakePublisher` (`StakeholderChannelPublisher`) modes `OK`, `DOWN` (delivered=false, retryable=true), `REJECT` (delivered=false, retryable=false), `THROW`; `FakeSender` (`NotificationSender`) per channel with same modes; `FakeAssistant` (`UpdateDraftAssistant`) |
| Stubs | `people.api.RoleAssignmentService.holderOf` (mutable per test), `context.api.ImpactService.get`, `CurrentStateService.current`, `admin.api.Entitlements`, `Directory`, team members, `incident.api.IncidentAccess` |
| Clock | `MutableClock` (injected `java.time.Clock`, common §2) starting 2026-12-03T10:00:00Z; `advance(Duration)`; `SchedulerTick.run()` executes one 30 s scheduler poll synchronously; integration runs may also use the real poller with a short interval |
| Capture | `EventCapture` (all `DomainEvent`s incl. `AuditEvent`), `PushCapture` (app relay), delivery-row inspection |
| Text data | `BODY_1` = 1 char, `BODY_4000` = 4,000 chars, `BODY_4001`; `UNICODE` = emoji + CJK + RTL + combining marks; `XSS` = `<script>alert(1)</script><img src=x onerror=alert(1)>`; `MD` = markdown with links/headers; `SLACK_MENTION` = `<!channel> @here` |

Conventions in "Expected result": HTTP codes follow common §2 mapping (`ValidationException` → 400, `ForbiddenException` → 403, `NotFoundException` → 404, `ConflictException` → 409) with an `ApiError` body (`code`, `message`, `details[]`, `traceId`). A user who cannot view an incident gets **404**, not 403 (incident spec design decision). "No side effects" = no row written, no event, no delivery, no `AuditEvent`.

---

## 2. Test cases

### 2.1 Publish and one-action fan-out (PUB)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-PUB-001 | One-action stakeholder publish fans out to all targets | `INC-1` STANDARD SEV1; `FakePublisher` OK; caller `CL` | POST `/incidents/INC-1/updates` `{audience: INTERNAL_BUSINESS, body: "B", publish: true}` | 201; `state = PUBLISHED`, `publishedAt` = clock, `approvalState = NOT_REQUIRED`, `source = WEB`; in the same transaction exactly 5 `UpdateDelivery` rows `PENDING`: 1 `INCIDENT_CHANNEL`, 1 `BROADCAST_CHANNEL` (`#incidents`), 3 `EMAIL` (a, b, c @ex.test); one `StatusUpdatePublished`; one `AuditEvent(CREATED)` | API | AC1, FR-COM-01, §3.3, E2 |
| TC-COM-PUB-002 | Technical update reaches only the incident channel | as PUB-001 | POST `{audience: INTERNAL_TECHNICAL, body: "T", publish: true}` | 201; exactly 1 delivery `INCIDENT_CHANNEL`; no `BROADCAST_CHANNEL`, `EMAIL`, `CHAT_DM`, `SMS` rows; one `StatusUpdatePublished(audience = INTERNAL_TECHNICAL)` | API | AC2, FR-COM-07, §3.3 |
| TC-COM-PUB-003 | Published update is visible in the web app list | PUB-001 done | GET `/incidents/INC-1/updates` as `VWR` | 200; list contains the update with `body`, `author`, `audience`, `publishedAt`, `state = PUBLISHED` | API | AC4, §3.3 web app column |
| TC-COM-PUB-004 | Audience filter on list | 1 technical + 1 business update published | GET `/incidents/INC-1/updates?audience=INTERNAL_BUSINESS` | 200; only the business update; without `audience` both returned ordered by time | API | §4.1 `list`, §7 |
| TC-COM-PUB-005 | Publish through API key sets source API | API key of `O1` with Responder rights | POST `.../updates` with `publish: true` using API key | 201; `source = API` on the entity and on `StatusUpdatePublished.source` | API | §3.1, §5, common §3.6 |
| TC-COM-PUB-006 | Author-provided next update time is stored | `INC-1` SEV1 interval 30; clock 10:12 | POST business update with `nextUpdateAt = 10:30Z` | 201; `nextUpdateAt = 10:30Z` on entity and event; `IncidentCadence.nextDueAt = 10:30Z` | Integration | §3.1, §3.5 row 2 |
| TC-COM-PUB-007 | Template id recorded on the update | default template `T-INV-BIZ` | POST business update with `templateId = T-INV-BIZ` | 201; `templateId` stored; `StatusUpdatePublished.templateId = T-INV-BIZ` | API | §3.1, §5 |
| TC-COM-PUB-008 | Incident state captured at post | `INC-1` state `IDENTIFIED` | publishNow business update | `incidentStateAtPost = IDENTIFIED`; `StatusUpdatePublished.incidentState = IDENTIFIED` | Integration | §3.1, §5 |
| TC-COM-PUB-009 | Author is the requesting actor | caller `CL` via `RequestContext` | publishNow | `author = UserActor(CL)`; event `authorId = CL`, `actor = UserActor(CL)` | Unit | §3.1, FR-COM-08, common §2 |
| TC-COM-PUB-010 | Paged-in seatless user can publish | `PGD` member source `PAGED` (canEdit true) | POST business update as `PGD` | 201; update `PUBLISHED`, author `PGD` | API | §7 "edit includes people paged in", FR-ADM-06 |
| TC-COM-PUB-011 | Unicode body survives round trip | — | publishNow with `UNICODE` body | 201; stored body, event `body`, `OutboundMessage.body` passed to fakes are byte-identical (UTF-8) | Integration | §3.1 |
| TC-COM-PUB-012 | Outbound message carries incident URL | — | publishNow business update | Every SPI call receives `OutboundMessage` with non-empty `incidentUrl` of `INC-1` and `title`, `body` | Integration | §4.2 |
| TC-COM-PUB-013 | Restricted-incident publish still succeeds for members | `INC-R`, caller `CL` (member) | publishNow business update | 201; `PUBLISHED`; only `INCIDENT_CHANNEL` (+ v1 permitted subscribers) deliveries (see RTE) | API | AC3, FR-DEC-07 |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-PUB-020 | Viewer cannot publish | caller `VWR` (view, not edit) | POST `.../updates` `publish: true` | 403 `ApiError`; no side effects | API | AC19, §7 |
| TC-COM-PUB-021 | Viewer cannot create a draft | caller `VWR` | POST `.../updates` `publish: false` | 403; no row | API | AC19, §7 |
| TC-COM-PUB-022 | Non-member cannot publish on restricted incident | `INC-R`, caller `RSP` (non-member) | POST business update | 404 (cannot view → 404); no side effects; response does not reveal the incident | API | NFR-08, FR-DEC-07, §4 |
| TC-COM-PUB-023 | Empty body rejected | — | `body: ""` | 400 `ValidationException`, `details` names `body`; no side effects | API | §3.1 body 1–4,000 |
| TC-COM-PUB-024 | Null / missing body rejected | — | body omitted | 400; no side effects | API | §3.1 |
| TC-COM-PUB-025 | Body over 4,000 chars rejected | — | `BODY_4001` | 400; no side effects | API | §3.1 |
| TC-COM-PUB-026 | External audience not allowed on internal update | — | `audience: EXTERNAL_CUSTOMER` | 400; no side effects | API | §3.1 audience enum, FR-COM-07 |
| TC-COM-PUB-027 | Missing or unknown audience | — | audience omitted; `audience: "EVERYONE"` | 400 for both | API | §3.1 |
| TC-COM-PUB-028 | Unknown incident | — | POST `/incidents/{random}/updates` | 404 | API | §4 |
| TC-COM-PUB-029 | Foreign-org incident | caller `CL` (O1) | POST `/incidents/INC-X/updates` | 404; nothing written in `OX` | API | NFR-08, common §2 `RequestContext` |
| TC-COM-PUB-030 | `nextUpdateAt` beyond cadence interval rejected | `INC-1` SEV1 interval 30; clock 10:12 | `nextUpdateAt = 10:43Z` | 400 (invariant `nextUpdateAt ≤ publishedAt + interval`); no side effects | Unit / API | §3.1 invariant |
| TC-COM-PUB-031 | Template from another org rejected | `templateId` of `OX` | publishNow with that id | 404 (or 400); no side effects | API | NFR-08 |
| TC-COM-PUB-032 | Malformed JSON / wrong types | — | `publish: "yes"`, body as number | 400 `ApiError`; no stack trace in `message` | API | common §3.6 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-PUB-040 | Body of exactly 1 char | — | `BODY_1` | 201 PUBLISHED | API | §3.1 boundary |
| TC-COM-PUB-041 | Body of exactly 4,000 chars | — | `BODY_4000` | 201; full body in event and `OutboundMessage` (no truncation by comms) | API | §3.1 boundary |
| TC-COM-PUB-042 | 4,000 multi-byte characters | — | 4,000 emoji (surrogate pairs) | Assumption: length counted in Unicode code points → 201; 4,001 → 400 (see Gap G-01) | Unit | §3.1 |
| TC-COM-PUB-043 | Empty email list for severity | `INC-3` SEV3 (list empty) | publishNow business update | 201; deliveries: 1 `INCIDENT_CHANNEL`, 1 `BROADCAST_CHANNEL`; 0 `EMAIL` | Integration | §3.3, E2 |
| TC-COM-PUB-044 | Email list with exactly 1 address | `INC-2` SEV2 list `[d@ex.test]` | publishNow business update | exactly 1 `EMAIL` delivery to `d@ex.test` | Integration | AC1 |
| TC-COM-PUB-045 | No broadcast channel configured | `broadcastChannelRef = null` | publishNow business update | 201; no `BROADCAST_CHANNEL` row; other targets unaffected | Integration | §3.1 `broadcastChannelRef?` |
| TC-COM-PUB-046 | Duplicate address in list | SEV1 list `[a@ex.test, a@ex.test, A@EX.TEST]` | publishNow business update | One delivery per (update, target, recipient): no duplicate rows for identical address. Assumption: comparison case-insensitive → 1 row (Gap G-07) | Integration | §3.1 UpdateDelivery uniqueness |
| TC-COM-PUB-047 | Recipient snapshot at publish | PUB-001 done; Admin then changes SEV1 list | Inspect deliveries; trigger retry | Delivery rows unchanged (a, b, c); retry targets the snapshot, never the new list | Integration | §3.1 "snapshot at publish time" |
| TC-COM-PUB-048 | Double-submit of one-action publish | — | Two identical POST `publish: true` 50 ms apart | No idempotency key in spec → two distinct `PUBLISHED` updates, each with its own deliveries and event; exactly one has `firstStakeholderUpdate = true`. Assumption, see Gap G-02 | API | §3.2 |
| TC-COM-PUB-049 | Concurrent stakeholder publishes | no prior business update | 2 parallel publishNow business updates | Both 201; exactly one `StatusUpdatePublished.firstStakeholderUpdate = true`; `IncidentCadence.lastStakeholderUpdateAt` = later `publishedAt` | Integration | AC12, §3.5 |
| TC-COM-PUB-050 | HTML/script injection in body | — | publishNow `XSS` | Stored verbatim; API returns it as JSON string; web app renders escaped text, no script runs (see UI-013); email fake receives body unchanged for integrations to escape | API / E2E | NFR-06 (OWASP) |
| TC-COM-PUB-051 | Chat mention injection | — | publishNow `SLACK_MENTION` | Comms passes body unchanged to `FakePublisher`; neutralising mentions is not specified (Gap G-08) | Integration | §4.2 |
| TC-COM-PUB-052 | Stakeholder update on a resolved incident | `INC-1` `RESOLVED`, cadence `STOPPED` | publishNow business update | 201; normal fan-out; cadence stays `STOPPED` (`nextDueAt` null); no `RESOLVED_UPDATE` reminder fires afterwards | Integration | §3.5 resolved row |
| TC-COM-PUB-053 | Publish on CLOSED / DECLINED / DETECTED incident | incident in each state | publishNow | Not specified. Assumption: `CLOSED`/`DECLINED` → 409, `DETECTED` → 409 (Gap G-03) | API | §3.4 (no template in these states) |
| TC-COM-PUB-054 | Severity change racing publish | publish and `IncidentSeverityChanged` SEV1→SEV2 concurrently | publishNow business update | Email recipients = list of the severity read inside the publish transaction (either SEV1 or SEV2 list, never a mix) | Integration | §3.1 snapshot |

### 2.2 Drafts and update state machine (DRF)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-DRF-001 | Save draft | caller `CL` | POST `.../updates` `{audience: INTERNAL_BUSINESS, body: "D", publish: false}` | 201; `state = DRAFT`, `publishedAt = null`; 0 deliveries; no `StatusUpdatePublished`; `AuditEvent(CREATED)` | API | §3.2, §7 |
| TC-COM-DRF-002 | Edit draft body | DRF-001 | PATCH `.../updates/{u}` `{body: "D2"}` | 200; body `D2`; `AuditEvent(UPDATED)` with before `D`, after `D2`; no deliveries | API | §4.1 `editDraft`, NFR-07 |
| TC-COM-DRF-003 | Change draft audience | DRF-001 | PATCH `{audience: INTERNAL_TECHNICAL}` | 200; audience changed; routing at publish follows the new audience | API | §4.1 |
| TC-COM-DRF-004 | Publish draft | DRF-001 | POST `.../updates/{u}/publish` | 200; `PUBLISHED`; `publishedAt` set; deliveries created in same tx per §3.3; one `StatusUpdatePublished` | API | §3.2, §7 |
| TC-COM-DRF-005 | Discard draft | DRF-001 | DELETE `.../updates/{u}` | 204 (Assumption on code); `state = DISCARDED`; no deliveries, no `StatusUpdatePublished`; `AuditEvent` | API | §3.2, §7 |
| TC-COM-DRF-006 | Draft does not affect cadence | business draft saved at 10:12 | Inspect `IncidentCadence` | `nextDueAt` still 10:15; no `UpdateCadenceChanged` | Integration | §3.5 (only published updates reset) |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-DRF-020 | Published update cannot be edited | published update `u` | PATCH `.../updates/{u}` | 409 `ConflictException`; body unchanged; no `AuditEvent` | API | AC6, §3.1 immutable |
| TC-COM-DRF-021 | Published update cannot be deleted | published `u` | DELETE `.../updates/{u}` | 409; still `PUBLISHED` | API | AC6, §7 |
| TC-COM-DRF-022 | Re-publishing is refused | published `u` | POST `.../{u}/publish` | 409; `publishedAt` unchanged (set exactly once); no new deliveries; no second event | API | §3.1 invariant |
| TC-COM-DRF-023 | Discarded draft cannot be published / edited | discarded `u` | POST publish; PATCH | 409 for both | API | §3.2 terminal |
| TC-COM-DRF-024 | Discard twice | discarded `u` | DELETE again | Assumption: 409 (terminal state) | API | §3.2 |
| TC-COM-DRF-025 | Invalid edit keeps draft intact | draft `u` | PATCH `BODY_4001` | 400; draft body unchanged | API | §3.1 |
| TC-COM-DRF-026 | Update id under wrong incident | `u` belongs to `INC-1` | PATCH `/incidents/INC-2/updates/{u}` | 404 | API | §7 |
| TC-COM-DRF-027 | Viewer cannot edit / publish / discard | draft `u`; caller `VWR` | PATCH, POST publish, DELETE | 403 each; no change | API | §7 |
| TC-COM-DRF-028 | Unknown or foreign update id | — | PATCH unknown id; PATCH id from `OX` | 404 both | API | NFR-08 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-DRF-040 | Concurrent publish of the same draft | draft `u` | Two parallel POST `.../{u}/publish` | Exactly one 200, the other 409; one event; one set of deliveries | Integration | §3.1 publishedAt once |
| TC-COM-DRF-041 | Edit racing publish | draft `u` | PATCH and publish in parallel | Either edit wins then publish, or publish wins and PATCH → 409; event body = stored body = delivered body | Integration | §3.1 immutable |
| TC-COM-DRF-042 | State captured at publish, not at draft | draft saved in `INVESTIGATING`; incident moves to `IDENTIFIED` | publish draft | Assumption: `incidentStateAtPost = IDENTIFIED` (Gap G-04) | Integration | §3.1 |
| TC-COM-DRF-043 | Draft `nextUpdateAt` revalidated at publish | draft with `nextUpdateAt` valid at 10:05; publish at 10:50 (now beyond) | publish | Assumption: 400 if `nextUpdateAt` < publishedAt or > publishedAt + interval (Gap G-05) | Integration | §3.1 invariant |
| TC-COM-DRF-044 | Discarded drafts hidden from list | discarded `u` | GET list | Assumption: `DISCARDED` not returned; drafts visible only to editors (Gap G-06) | API | §4.1 `list` |

### 2.3 Audience routing, routing preview and restricted incidents (RTE)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-RTE-001 | Routing preview for stakeholder audience | `INC-1` STANDARD SEV1; caller `CL` | GET `/incidents/INC-1/updates/routing-preview?audience=INTERNAL_BUSINESS` | 200; `RoutingPreview` lists incident channel, broadcast channel `#incidents`, 3 email addresses (SEV1 list), subscriber count (v1); restricted flag false; no update row, no deliveries, no events | API | §4.1 `previewRouting`, §8 composer |
| TC-COM-RTE-002 | Routing preview for technical audience | as RTE-001 | `?audience=INTERNAL_TECHNICAL` | 200; incident channel only | API | §3.3, FR-COM-07 |
| TC-COM-RTE-003 | Restricted incident skips broadcast and email lists | `INC-R` RESTRICTED SEV1; caller `CL` | publishNow `INTERNAL_BUSINESS` | 201; deliveries: `INCIDENT_CHANNEL` only (MVP); no `BROADCAST_CHANNEL`, no `EMAIL` rows although SEV1 list has 3 addresses | Integration | AC3, §3.3, FR-DEC-07, NFR-08 |
| TC-COM-RTE-004 | Restricted preview shows warning and exclusions | `INC-R` | routing-preview `INTERNAL_BUSINESS` | 200; restricted flag true; broadcast and email lists absent | API | §3.3 "composer shows this before publishing" |
| TC-COM-RTE-005 | [v1] Restricted incident: only subscribers with view access | `INC-R`; subscriptions SEVERITY=SEV1 for `VWR2` (member) and `VWR` (non-member) | publishNow `INTERNAL_BUSINESS` | Subscriber deliveries for `VWR2` only; none for `VWR` (`IncidentAccess.canView` false) | Integration | AC3, §3.3 |
| TC-COM-RTE-006 | Visibility change to restricted applies to future updates | `INC-1` STANDARD; `IncidentVisibilityChanged(STANDARD → RESTRICTED)` consumed | publishNow business update | Restricted routing: no broadcast/email deliveries | Integration | §6, §3.3 |
| TC-COM-RTE-007 | Restricted made standard again (B7) | `INC-R`; `IncidentVisibilityChanged(RESTRICTED → STANDARD)` consumed | publishNow business update | Broadcast and SEV1 email-list deliveries created again | Integration | §6, decision B7 |
| TC-COM-RTE-008 | Past deliveries not changed by visibility change | update published while STANDARD | Make incident RESTRICTED | Existing delivery rows unchanged; no recall; only future updates affected | Integration | §6 "future updates" |
| TC-COM-RTE-009 | Web app shows both audiences to viewers with access | 1 technical + 1 business update on `INC-1` | GET list as `VWR` | Both returned with audience badge field | API | §3.3 web app column |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-RTE-020 | Viewer cannot call routing preview | caller `VWR` | GET routing-preview | 403 | API | §7 Responder + edit |
| TC-COM-RTE-021 | Routing preview without / with invalid audience | — | no `audience`; `audience=EXTERNAL_CUSTOMER` | 400 both | API | §3.3 |
| TC-COM-RTE-022 | Technical update never reaches stakeholders | v1 subscribers matching `INC-1`; email lists set | publishNow `INTERNAL_TECHNICAL` | 0 `BROADCAST_CHANNEL`, `EMAIL`, `CHAT_DM`, `SMS` rows | Integration | FR-COM-07, AC2 |
| TC-COM-RTE-023 | Email-list address of a member is still skipped on restricted | `INC-R`; `a@ex.test` belongs to member `CL` | publishNow business | No `EMAIL` row to `a@ex.test` (lists skipped entirely) | Integration | §3.3 |
| TC-COM-RTE-024 | Non-member preview on restricted incident | `INC-R`; caller `RSP` | GET routing-preview | 404; nothing about recipients leaked | API | NFR-08 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-RTE-030 | Visibility change committed but event not yet consumed | incident set RESTRICTED; listener paused | publishNow business update | Assumption: routing reads current visibility from `incident.api` in the publish transaction → restricted routing even before the event is consumed (Gap G-09) | Integration | §3.3, §6, NFR-08 |
| TC-COM-RTE-031 | Out-of-order visibility events | Deliver `RESTRICTED → STANDARD` before `STANDARD → RESTRICTED` | publishNow | Routing follows the incident's actual current visibility, not the last event processed | Integration | §6 |
| TC-COM-RTE-032 | Preview differs from publish-time snapshot | preview shows 3 addresses; Admin adds 4th before publish | publishNow | 4 `EMAIL` rows (snapshot at publish, not preview) | Integration | §3.1 snapshot |
| TC-COM-RTE-033 | Restricted, no broadcast, no subscribers | `INC-R`; `broadcastChannelRef` null; no subscriptions | publishNow business | Exactly 1 delivery `INCIDENT_CHANNEL` | Integration | §3.3 |
| TC-COM-RTE-034 | Broadcast channel of another org never used | `OX` has `broadcastChannelRef = "#ox"` | publishNow on `INC-1` | `BROADCAST_CHANNEL` recipient is `#incidents` (O1); `FakePublisher` never called with `OX` org | Integration | NFR-08 |

### 2.4 Delivery, retry and degraded mode (DLV)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-DLV-001 | Successful delivery | `FakePublisher` and `FakeSender` OK | publishNow business; run async delivery worker | All rows `PENDING → SENT`; `sentAt` set; `attempts = 1`; no `StatusUpdateDeliveryFailed` | Integration | §3.2 |
| TC-COM-DLV-002 | Delivery status endpoint | DLV-001 | GET `.../updates/{u}/deliveries` as `RSP` | 200; one entry per (target, recipient) with `state`, `attempts`, `lastError`, `sentAt` | API | §4.1 `deliveries`, §7 |
| TC-COM-DLV-003 | Slack down, update still published | `FakePublisher` DOWN; `FakeSender` OK | POST `.../updates` business `publish: true` | 201; `PUBLISHED`; visible in GET list; `INCIDENT_CHANNEL` and `BROADCAST_CHANNEL` → `FAILED` with `lastError`; one `StatusUpdateDeliveryFailed(willRetry = true)` per failed row; `EMAIL` rows `SENT` | Integration | AC4, NFR-02, §10 |
| TC-COM-DLV-004 | Recovery after outage | DLV-003; switch `FakePublisher` to OK | advance clock 30 s; worker runs | Failed rows → `SENT`, `attempts = 2`; update state unchanged | Integration | AC4, §3.2 |
| TC-COM-DLV-005 | Backoff schedule | `FakePublisher` DOWN throughout | Publish at T; advance clock step-wise | Attempts at T, T+30 s, +1 m, +2 m, +4 m, +8 m … (exponential) until 1 h total; then `GAVE_UP`; last `StatusUpdateDeliveryFailed.willRetry = false` (Assumption on last event) | Integration | §3.2 |
| TC-COM-DLV-006 | Delivery failure never changes the update | DLV-005 ended `GAVE_UP` | GET update | `state = PUBLISHED`; `publishedAt` unchanged | Unit | §3.2 |
| TC-COM-DLV-007 | Manual retry of failed deliveries | 2 rows `FAILED`, 3 `SENT`; `FakePublisher` OK | POST `.../{u}/deliveries/retry` as `CL` | 2xx (code not specified, Gap G-10); only the 2 failed rows re-attempted → `SENT`; `SENT` rows not re-sent | API | §4.1 `retryFailedDeliveries`, §8 Retry |
| TC-COM-DLV-008 | Manual retry of `GAVE_UP` | row `GAVE_UP` | POST retry | Assumption: row re-attempted (`GAVE_UP` counts as failed) → `SENT` on success | API | §7 |
| TC-COM-DLV-009 | Email down, chat up | `FakeSender` EMAIL DOWN | publishNow business | Channel rows `SENT`; `EMAIL` rows `FAILED` with retries; update `PUBLISHED` | Integration | NFR-02 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-DLV-020 | Non-retryable failure | `FakePublisher` REJECT (`retryable = false`) | publishNow business | Assumption: row goes straight to `GAVE_UP`, `StatusUpdateDeliveryFailed.willRetry = false`, no scheduled retry (Gap G-11) | Integration | §4.2 `DeliveryReceipt.retryable` |
| TC-COM-DLV-021 | SPI throws | `FakePublisher` THROW | publishNow | 201 still; row `FAILED` with `lastError`; treated as retryable; no exception reaches the caller | Integration | NFR-02 |
| TC-COM-DLV-022 | Viewer cannot see deliveries or retry | caller `VWR` | GET deliveries; POST retry | 403 both | API | §7 Responder + view / edit |
| TC-COM-DLV-023 | Retry on a draft | draft `u` | POST `.../{u}/deliveries/retry` | Assumption: 409 (no deliveries on drafts) | API | §3.2 |
| TC-COM-DLV-024 | Retry under the wrong incident / foreign org | — | POST retry with mismatched incident; with `OX` update id | 404 both | API | NFR-08 |
| TC-COM-DLV-025 | Non-member deliveries on restricted incident | `INC-R`; caller `RSP` | GET deliveries | 404 | API | NFR-08 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-DLV-030 | No SPI call before commit | Force rollback after delivery rows inserted (e.g. failing audit write) | publishNow | Request fails; no update/delivery rows; `FakePublisher` and `FakeSender` never called; no events | Integration | §10 NFR-02 "SPI calls run async after commit" |
| TC-COM-DLV-031 | Crash between commit and send | Commit publish; kill worker before send; restart | Restart app; worker polls | `PENDING` rows picked up and sent; none lost | Integration | §3.1, NFR-02 |
| TC-COM-DLV-032 | Worker redelivery does not double-send | Same delivery claimed twice (simulated redelivery) | Run worker twice | Only one SPI call per attempt; `attempts` increments once; Assumption: at-least-once may still double-send if crash after SPI success (Gap G-12) | Integration | §3.2 |
| TC-COM-DLV-033 | 1 h retry boundary | `FakePublisher` DOWN | advance to exactly 1 h after first attempt | Assumption: no attempt scheduled beyond 1 h; row `GAVE_UP` once 1 h elapsed | Unit | §3.2 "up to 1 h total" |
| TC-COM-DLV-034 | Manual retry racing auto-retry | auto-retry due now; user clicks Retry | parallel | One SPI call; no duplicate `SENT` | Integration | §3.2 |
| TC-COM-DLV-035 | Partial email failure | `FakeSender` fails for `b@ex.test` only | publishNow business | a, c `SENT`; b `FAILED`; only b retried; one `StatusUpdateDeliveryFailed(recipient = b@ex.test)` | Integration | §5 |
| TC-COM-DLV-036 | Both chat and email down | all fakes DOWN | POST business update | 201; update `PUBLISHED` and in web list; all rows `FAILED` | Integration / E2E | NFR-02 |
| TC-COM-DLV-037 | Two app instances deliver | 2 workers, 500 `PENDING` rows | run both | Each row attempted exactly once per attempt cycle (`SKIP LOCKED`) | Integration | §3.5 scheduling, NFR-05 |

### 2.5 Cadence, reminders and overdue flags (CAD)

All times UTC on 2026-12-03 unless stated; `INC-1` SEV1 seeded policy (first 15, interval 30, lead 5, repeat 15); `CL` is Comms Lead, `IC` is IC.

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-CAD-001 | Cadence created on declaration | — | Consume `IncidentDeclared(INC-1, SEV1, declaredAt 10:00)` | One `IncidentCadence`: `ACTIVE`, `anchorAt = 10:00`, `nextDueAt = 10:15`; `UpdateCadenceChanged(severityId SEV1, intervalMinutes 30, nextDueAt 10:15, status ACTIVE)` | Integration | §3.5 row 1, §6 |
| TC-COM-CAD-002 | Due-soon reminder to Comms Lead | CAD-001 | advance to 10:10; `SchedulerTick` | Reminder to `CL` only via chat DM + in-app; `UpdateReminderSent(kind DUE_SOON, dueAt 10:15, recipientUserIds [CL])`; `reminderSentAt = 10:10`; event `timelineVisible() = false` | Integration | AC7, §3.5 timers, E5 |
| TC-COM-CAD-003 | Overdue flag to Comms Lead and IC | CAD-002, no business update | advance to 10:15; tick | `overdueSince = 10:15`; notices to `CL` and `IC`; `UpdateOverdue(dueAt 10:15, severityId SEV1, notifiedUserIds [CL, IC])`; `GET /incidents/INC-1/cadence` → `overdue = true`; pushed to clients | Integration | AC7, §3.5, §5 |
| TC-COM-CAD-004 | Overdue repeat | CAD-003 still overdue | advance to 10:30; tick | Repeat notice to `CL` and `IC`; `lastOverdueNoticeAt = 10:30`; next repeat at 10:45 (event behaviour per Gap G-13) | Integration | AC7, §3.5 |
| TC-COM-CAD-005 | No Comms Lead: due-soon goes to IC | `holderOf(COMMS_LEAD)` empty | advance to 10:10; tick | Reminder to `IC`; `recipientUserIds = [IC]` | Integration | AC8, §3.5 |
| TC-COM-CAD-006 | Stakeholder update resets cadence | reminder sent 10:10 | publish business update at 10:12 | `lastStakeholderUpdateAt = 10:12`, `nextDueAt = 10:42`, `reminderSentAt = null`, `overdueSince = null`; `UpdateCadenceChanged(nextDueAt 10:42)` | Integration | AC9, §3.5 row 2 |
| TC-COM-CAD-007 | Stakeholder update clears overdue | overdue since 10:15 | publish business update at 10:20 | `overdueSince = null`; `nextDueAt = 10:50`; no repeat at 10:30; red flag gone (`overdue = false`) | Integration | AC9, §3.5 |
| TC-COM-CAD-008 | Technical update does not reset cadence | CAD-001 | publish technical update at 10:12 | `nextDueAt` stays 10:15; no `UpdateCadenceChanged`; overdue still fires 10:15 | Integration | AC9, §3.5 "only INTERNAL_BUSINESS" |
| TC-COM-CAD-009 | Author `nextUpdateAt` drives next due | clock 10:12 | publish business with `nextUpdateAt = 10:25` | `nextDueAt = 10:25`; due-soon at 10:20 | Integration | §3.5 row 2 |
| TC-COM-CAD-010 | Severity raise recalculates from last update | `INC-2` SEV2 declared 10:00; business update 10:05 → `nextDueAt` 11:05 | at 10:20 consume `IncidentSeverityChanged(SEV2 → SEV1)` | `nextDueAt = 10:35` (10:05 + 30); `UpdateCadenceChanged(SEV1, 30, 10:35)` | Integration | AC10, §3.5 row 3 |
| TC-COM-CAD-011 | Severity raise into the past → overdue within 1 min | `INC-2` last business update 10:00 | at 10:40 SEV2 → SEV1 | `nextDueAt = 10:30` (past); `UpdateOverdue` published by 10:41 at the latest; notices to `CL` and `IC` | Integration | AC10, §3.5 |
| TC-COM-CAD-012 | Severity change with no prior update uses anchor | `INC-2` declared 10:00, no update | at 10:05 SEV2 → SEV1 | `nextDueAt = 10:30` (anchor + new interval) | Unit | §3.5 row 3 |
| TC-COM-CAD-013 | Severity lowered to one without cadence | `INC-1` overdue | `IncidentSeverityChanged(SEV1 → SEV4)` | `nextDueAt = null`, `overdueSince = null`, no further reminders/repeats; `UpdateCadenceChanged(intervalMinutes null, nextDueAt null)` | Integration | §3.5 "no cadence", §3.1 overdue invariant |
| TC-COM-CAD-014 | Severity without cadence at declaration | — | `IncidentDeclared(INC-4, SEV4)`; advance 6 h | `nextDueAt = null`; no `UpdateReminderSent` or `UpdateOverdue` ever; status `overdue = false` | Integration | §3.5, CFG defaults |
| TC-COM-CAD-015 | Resolve stops cadence | `INC-1` ACTIVE | `IncidentStateChanged(to RESOLVED)` at 10:20; advance 2 h | `status = STOPPED`; `UpdateCadenceChanged(status STOPPED)`; no `DUE_SOON`/`UpdateOverdue` after 10:20 | Integration | AC11, §3.5 |
| TC-COM-CAD-016 | Resolved-update reminder when none posted | CAD-015, no business update after 10:20 | tick | Exactly one `UpdateReminderSent(kind RESOLVED_UPDATE)` to Comms Lead (IC if none) with "post the resolved update"; never repeated | Integration | AC11, §3.5 |
| TC-COM-CAD-017 | Resolved reminder suppressed when update posted | `RESOLVED` at 10:20; business update at 10:21 before reminder fires | tick | No `RESOLVED_UPDATE` reminder (timing of that reminder: Gap G-14) | Integration | AC11 |
| TC-COM-CAD-018 | Close / decline stops cadence | `INC-1` → `CLOSED`; triage item `DETECTED → DECLINED` | consume `IncidentStateChanged` | `STOPPED`; no `RESOLVED_UPDATE` reminder on close; no cadence created for a never-declared triage item | Integration | §3.5 row 6 |
| TC-COM-CAD-019 | Re-open restarts cadence | `INC-1` RESOLVED, STOPPED | `IncidentStateChanged(RESOLVED → INVESTIGATING, reopened = true)` at 12:00 | `ACTIVE`, `anchorAt = 12:00`, `nextDueAt = 12:30` (interval, not first-update); `UpdateCadenceChanged(status ACTIVE)` | Integration | §3.5 row 7 |
| TC-COM-CAD-020 | Re-open from PIR | `INC-1` in `POST_INCIDENT_REVIEW` | re-open to `INVESTIGATING` at 13:00 | `ACTIVE`, `nextDueAt = 13:30` | Integration | §3.5, decision L1 |
| TC-COM-CAD-021 | Triage promotion anchors on declaredAt | triage detected 09:40, promoted 10:00 | `IncidentDeclared(source ALERT_TRIAGE, declaredAt 10:00)` | `anchorAt = 10:00` (not 09:40); `nextDueAt = 10:15` | Integration | §3.5 row 1 |
| TC-COM-CAD-022 | Cadence status endpoint | `INC-1` overdue | GET `/incidents/INC-1/cadence` as `VWR` | 200; `intervalMinutes 30`, `lastUpdateAt`, `nextDueAt`, `overdue true`, `overdueSince` | API | §4.1 `status`, §7 |
| TC-COM-CAD-023 | Comms console list | `INC-1` ACTIVE, `INC-2` ACTIVE, `INC-4` ACTIVE no cadence, one STOPPED | GET `/comms/cadence/active` as `RSP` | 200; ACTIVE incidents of `O1` only, with next due and overdue; STOPPED excluded | API | §4.1 `activeForOrg`, §8 `CommsPage` |
| TC-COM-CAD-024 | Handover respected at fire time | at 10:08 Comms Lead handed over `CL → RSP` | advance to 10:10; tick | Reminder to `RSP` (looked up from `people.api` at fire time), not `CL` | Integration | §3.5 "no local copy" |
| TC-COM-CAD-025 | Reminder falls back when chat fails | `FakeSender` CHAT_DM DOWN | due-soon fires | Fallback reminder via email (SMS if configured); `UpdateReminderSent` still published once | Integration | §3.5 timers, NFR-02 |
| TC-COM-CAD-026 | First update falls back to interval | SEV3 policy `firstUpdateMinutes = null`, interval 120 | declare SEV3 at 10:00 | `nextDueAt = 12:00` | Unit | §3.5 row 1 |
| TC-COM-CAD-027 | `firstStakeholderUpdate` exactly once | `INC-1` | technical 10:01, business 10:05, business 10:30 | `firstStakeholderUpdate`: technical false, first business true, second business false | Integration | AC12, §5, §10 |
| TC-COM-CAD-028 | Public status-page update ignored by cadence | `INC-1` overdue since 10:15 | `statuspage` publishes `PublicUpdatePublished` at 10:20 | `nextDueAt`, `overdueSince` unchanged; no `UpdateCadenceChanged`; next internal business update still has `firstStakeholderUpdate = true` | Integration | AC21, E1, E10 |
| TC-COM-CAD-029 | Overdue is on the timeline, reminder is not | CAD-002, CAD-003 | Inspect events | `UpdateOverdue.timelineVisible() = true`; `UpdateReminderSent.timelineVisible() = false` | Contract | AC24, E5 |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-CAD-040 | Viewer cannot open Comms console | caller `VWR` | GET `/comms/cadence/active` | 403 | API | §7 Responder |
| TC-COM-CAD-041 | Non-member cadence of restricted incident | `INC-R`; caller `RSP` | GET `/incidents/INC-R/cadence` | 404 | API | NFR-08 |
| TC-COM-CAD-042 | Restricted incidents hidden from console for non-members | `INC-R` ACTIVE; caller `RSP` | GET `/comms/cadence/active` | `INC-R` absent | API | NFR-08 |
| TC-COM-CAD-043 | Deactivated Comms Lead skipped | `UserDeactivated(CL)` consumed; `CL` still holder in `people` | due-soon fires | `CL` not a recipient. Assumption: falls back to IC (Gap G-15) | Integration | §6 |
| TC-COM-CAD-044 | No reminders after stop even if timer was claimed | Timer row claimed at 10:10; `RESOLVED` committed before send | complete tick | No `DUE_SOON` sent; no `UpdateOverdue` | Integration | §3.5 |
| TC-COM-CAD-045 | Technical update while overdue keeps flag | overdue | publish technical update | `overdueSince` unchanged; repeat still at 10:30 | Integration | §3.5 |
| TC-COM-CAD-046 | No role holders at all | neither Comms Lead nor IC assigned | advance to 10:15 | `overdueSince` set; `UpdateOverdue(notifiedUserIds = [])`. Assumption: no notification, no failure (Gap G-16) | Integration | §3.5 |
| TC-COM-CAD-047 | Cadence endpoint on unknown / foreign incident | — | GET `/incidents/INC-X/cadence` as `O1` user | 404 | API | NFR-08 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-CAD-050 | Due-soon exactly at fire time | CAD-001 | clock 10:09:59 tick; 10:10:00 tick; 10:10:30 tick | No reminder at 10:09:59; reminder sent in the 10:10:00–10:11:00 window; exactly once | Integration | §3.5 "accurate to within 1 minute" |
| TC-COM-CAD-051 | Overdue boundary (strict `>`) | CAD-001 | tick at 10:15:00.000 and 10:15:30 | Not overdue before 10:15:00; `UpdateOverdue` within 10:15:00–10:16:00; `overdueSince = 10:15` (strict vs ≥ Gap G-17) | Unit / Integration | §3.1 invariant, §3.5 |
| TC-COM-CAD-052 | Stakeholder update exactly at due time | business update committed 10:15:00 while overdue timer due | tick | Final: `overdueSince = null`, `nextDueAt = 10:45`; if `UpdateOverdue` fired first it is immediately cleared; no repeat at 10:30 | Integration | §3.5 |
| TC-COM-CAD-053 | Author `nextUpdateAt` exactly at interval | publish 10:12 | `nextUpdateAt = 10:42` | Accepted (≤ boundary); `nextDueAt = 10:42` | Unit | §3.1 invariant |
| TC-COM-CAD-054 | Lead time longer than first-update window | SEV1 policy first 3, lead 5 | declare at 10:00 | Due-soon time (09:58) is before anchor. Assumption: reminder sent at once on declaration or skipped — not specified (Gap G-18) | Unit | §3.5 |
| TC-COM-CAD-055 | Scheduler restart / downtime | app down 10:09–10:20 | restart at 10:20; tick | `UpdateOverdue` fires once at restart; repeat at 10:30 anchored on schedule; missed due-soon not sent late (Assumption, Gap G-19); no duplicates | Integration | §3.5 scheduling |
| TC-COM-CAD-056 | Multi-instance exactly-once | 3 app instances polling | due-soon at 10:10 | Exactly one reminder and one `UpdateReminderSent` (`FOR UPDATE SKIP LOCKED`) | Integration | §3.5 scheduling |
| TC-COM-CAD-057 | Redelivered `IncidentDeclared` | same `eventId` delivered twice | consume both | One `IncidentCadence` row; one `UpdateCadenceChanged` | Contract | common §2 `eventId`, §6 |
| TC-COM-CAD-058 | Severity event before declaration event | `IncidentSeverityChanged` arrives before `IncidentDeclared` | consume in that order | Assumption: final cadence uses the latest severity (read from `incident.api` or reordered by `occurredAt`); no orphan row (Gap G-20) | Integration | §6 |
| TC-COM-CAD-059 | Stale state event after re-open | re-opened at 12:00 | redeliver older `IncidentStateChanged(to RESOLVED, occurredAt 11:00)` | Cadence stays `ACTIVE` (dedup by `eventId` / ignore stale `occurredAt`) | Integration | §6, common §2 |
| TC-COM-CAD-060 | DST and time zones | org time zone `America/New_York`; incident declared 2027-03-14T06:50Z (01:50 local, before DST jump) | advance across the DST change | `nextDueAt = 07:05Z` exactly (Instant arithmetic); API returns ISO-8601 UTC; banner shows correct local time | Unit / E2E | common §3.6 |
| TC-COM-CAD-061 | Two severity changes within a minute | SEV2 → SEV1 → SEV3 at 10:20, 10:20:30 | consume both | `nextDueAt` from the last (SEV3 interval); final `UpdateCadenceChanged` matches stored state | Integration | §3.5 |
| TC-COM-CAD-062 | Long overdue run | overdue from 10:15 | advance to 11:30 | Repeats at 10:30, 10:45, 11:00, 11:15, 11:30 (each to `CL` and `IC`); stop after next business update | Integration | §3.5 |
| TC-COM-CAD-063 | Re-open cancels pending resolved reminder | `RESOLVED` then re-opened before `RESOLVED_UPDATE` reminder fires | tick | Assumption: no `RESOLVED_UPDATE` reminder after re-open | Integration | §3.5 |
| TC-COM-CAD-064 | Severity change on resolved incident | `STOPPED` | `IncidentSeverityChanged` | Stays `STOPPED`; `nextDueAt` null; no reminders | Integration | §3.5 |
| TC-COM-CAD-065 | Policy change during active incident | `INC-1` ACTIVE; Admin sets SEV1 interval 20 | next business update at 10:30 | Assumption: new interval used from the next recalculation (`nextDueAt = 10:50`); existing `nextDueAt` not recomputed immediately (Gap G-21) | Integration | §3.5, FR-ADM-01 |
| TC-COM-CAD-066 | 50 active incidents due at once | 50 SEV1 incidents declared 10:00 | advance to 10:15; ticks | 50 `UpdateOverdue` events by 10:16 | Integration | §3.5, NFR-05 |
| TC-COM-CAD-067 | Promoted triage item redelivered | `IncidentDeclared` for promotion redelivered after first update | consume | Cadence not reset; `anchorAt` unchanged | Contract | §6 |

### 2.6 Templates and rendering (TPL)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-TPL-001 | 12 defaults seeded for a new org | new org via `OrganisationCreated` | `TemplateService.list(org, all)` | Exactly 12 templates: 4 states (`INVESTIGATING`, `IDENTIFIED`, `MITIGATED`, `RESOLVED`) × 3 audiences (`INTERNAL_TECHNICAL`, `INTERNAL_BUSINESS`, `EXTERNAL_CUSTOMER`), `incidentTypeId = null`, `isDefault = true` | Integration | AC13, §3.1, FR-COM-03 |
| TC-COM-TPL-002 | External customer template available to statuspage | new org | `find(org, empty, INVESTIGATING, EXTERNAL_CUSTOMER)` | Non-empty `Optional<TemplateView>` | Integration | AC13, §4.1, §1 |
| TC-COM-TPL-003 | Render with every placeholder | template body uses all 10 placeholders; `INC-1` has title, SEV1, `INVESTIGATING`, `S1`, `CL`, `IC`, cadence 10:15; context stubs return impact and current state | POST `/incidents/INC-1/updates/render` `{templateId}` | 200; `RenderedMessage` with every placeholder replaced: title, severity, state, incident URL, affected service names, Comms Lead name, IC name, next update time, `ImpactService` text, `CurrentStateService` text; `missingPlaceholders = []`; no update row, no events | API | §3.4, FR-COM-03 |
| TC-COM-TPL-004 | Suggested template by state | `INC-1` state `IDENTIFIED` | `renderSuggested(INC-1, INTERNAL_BUSINESS, {})` / POST render `{audience: INTERNAL_BUSINESS}` | Uses org default (`IDENTIFIED`, `INTERNAL_BUSINESS`) | Integration | §3.4 mapping |
| TC-COM-TPL-005 | `DECLARED` maps to `INVESTIGATING` | incident in `DECLARED` | renderSuggested business | `INVESTIGATING` template used | Unit | §3.4 mapping |
| TC-COM-TPL-006 | `MITIGATED` and `RESOLVED` map 1:1 | incident in each state | renderSuggested | `MITIGATED` / `RESOLVED` templates | Unit | §3.4 |
| TC-COM-TPL-007 | [v1] Incident-type template preferred | type `SECURITY` has (`INVESTIGATING`, `INTERNAL_BUSINESS`) template | renderSuggested on a `SECURITY` incident | Type template used; for a pair without type template, org default used | Integration | §3.4 lookup, FR-DEC-06 |
| TC-COM-TPL-008 | `extraVars` override built-in values | — | render with `extraVars = {"incident.title": "Override"}` | Body shows `Override` instead of incident title | Unit | §3.4 |
| TC-COM-TPL-009 | Admin edits a default | caller `ADM` | PUT `/comms/templates/{default}` new body | 200; `updatedAt` changed; `isDefault` still true; `AuditEvent(UPDATED)` with before/after | API | §3.1, FR-ADM-01, NFR-07 |
| TC-COM-TPL-010 | [v1] Admin creates incident-type template | caller `ADM` | POST `/comms/templates` `{incidentTypeId, state, audience, name, body}` | 201; `isDefault = false`; `AuditEvent(CREATED)` | API | FR-DEC-06 |
| TC-COM-TPL-011 | Admin deletes non-default template | TPL-010 | DELETE `/comms/templates/{id}` | 204; lookup falls back to default; `AuditEvent(DELETED)` | API | §7 |
| TC-COM-TPL-012 | List with filters | Responder `RSP` | GET `/comms/templates?state=RESOLVED&audience=EXTERNAL_CUSTOMER` | 200; only matching templates (1 default + any type templates) | API | §4.1 `list`, §7 |
| TC-COM-TPL-013 | Template title rendered | template with `title` containing `{{incident.title}}` | render | `RenderedMessage.title` rendered; when template `title` null → title empty/null | Unit | §3.1 `title?`, §4.1 |
| TC-COM-TPL-014 | Rendering is side-effect free | — | render 10 times | No `StatusUpdate`, no delivery, no event, no audit | Integration | §4.1 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-TPL-020 | Unknown placeholder on create | caller `ADM` | POST body `"{{incident.foo}}"` | 400 `ValidationException`; `details` names `incident.foo`; nothing saved | API | AC14, §3.4 |
| TC-COM-TPL-021 | Unknown placeholder on update | default template | PUT body with `{{eta}}` | 400; template unchanged | API | AC14 |
| TC-COM-TPL-022 | Unknown placeholder in title | — | POST `title: "{{customer}}"` | 400 | API | §3.1 "Only known placeholders allowed" |
| TC-COM-TPL-023 | Default template cannot be deleted | 12 defaults | DELETE each default | Refused (Assumption: 409, Gap G-22); still 12 defaults | API | AC13, §3.1, §7 |
| TC-COM-TPL-024 | Duplicate (org, type, state, audience) | TPL-010 exists | POST same key | 409 | API | §3.1 unique |
| TC-COM-TPL-025 | Second org-level default for a pair | — | POST `incidentTypeId: null`, `INVESTIGATING`, `INTERNAL_BUSINESS` | 409 | API | §3.1 unique |
| TC-COM-TPL-026 | Responder cannot manage templates | caller `RSP` | POST, PUT, DELETE | 403 each | API | §7 Admin |
| TC-COM-TPL-027 | Viewer cannot list templates | caller `VWR` | GET `/comms/templates` | 403 | API | §7 Responder |
| TC-COM-TPL-028 | Invalid enum values | — | `state: "PIR"`, `audience: "PUBLIC"` | 400 | API | §3.1 |
| TC-COM-TPL-029 | Render foreign template | `OX` template id | POST render | 404 | API | NFR-08 |
| TC-COM-TPL-030 | Viewer cannot render | caller `VWR` | POST render | 403 | API | §7 Responder + edit |
| TC-COM-TPL-031 | No suggestion in `DETECTED`, `PIR`, `CLOSED` | incident in each | renderSuggested / POST render `{audience}` | No template suggested. Assumption: 404 or empty result (Gap G-23) | API | §3.4 |
| TC-COM-TPL-032 | Unknown incident type id | — | POST template with random `incidentTypeId` | 404 or 400; nothing saved | API | §3.1 |
| TC-COM-TPL-033 | Render on restricted incident by non-member | `INC-R`; caller `RSP` | POST render | 404; no impact text returned | API | NFR-08 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-TPL-040 | Missing Comms Lead | no Comms Lead | render template with `{{commsLead}}` | Renders empty string; `missingPlaceholders` contains `commsLead` | Unit | §3.4 |
| TC-COM-TPL-041 | Context unavailable / empty | `ImpactService` returns empty; `CurrentStateService` throws | render | Empty values; both listed in `missingPlaceholders`; render still 200 | Integration | §3.4, §9 context |
| TC-COM-TPL-042 | No cadence for severity | `INC-4` SEV4 | render `{{nextUpdateAt}}` | Empty; listed missing | Unit | §3.4 |
| TC-COM-TPL-043 | `extraVars` fills a missing value | no Comms Lead | `extraVars = {"commsLead": "Sam"}` | `Sam` rendered; not in `missingPlaceholders` | Unit | §3.4 |
| TC-COM-TPL-044 | Unknown `extraVars` key | — | `extraVars = {"foo": "x"}` | Assumption: ignored, render 200 (Gap G-24) | Unit | §3.4 |
| TC-COM-TPL-045 | No recursive expansion | incident title = `"{{commsLead}}"` | render `{{incident.title}}` | Output is literal `{{commsLead}}`; single pass | Unit | §3.4, NFR-06 |
| TC-COM-TPL-046 | Markdown/HTML in values | incident title = `XSS` | render | Value inserted as raw text; API returns JSON string; UI preview shows escaped text | Unit / E2E | NFR-06 |
| TC-COM-TPL-047 | Repeated placeholder | body `{{incident.title}} {{incident.title}}` | render | Both occurrences replaced | Unit | §3.4 |
| TC-COM-TPL-048 | Placeholder spacing / malformed | body `{{ incident.title }}`, `{{incident.title`, `{{}}` | save template | Not specified whether whitespace is allowed or unclosed braces are literal. Assumption: unclosed → literal, `{{}}` → 400 (Gap G-25) | Unit | §3.4 |
| TC-COM-TPL-049 | Unicode in templates and values | body and incident title in `UNICODE` | save; render | Saved and rendered unchanged | Unit | §3.1 |
| TC-COM-TPL-050 | Rendered body longer than 4,000 | template + long impact summary → 4,500 chars | render; then publish rendered body | Render 200 untruncated (Assumption); publishNow → 400 (`body` > 4,000) | Integration | §3.1 |
| TC-COM-TPL-051 | Zero affected services | incident with no services | render `{{affectedServices}}` | Empty; listed missing (Assumption) | Unit | §3.4 |
| TC-COM-TPL-052 | Seeding idempotent | `OrganisationCreated` redelivered | consume twice | Still 12 defaults; Admin-edited default not overwritten | Contract | §3.1, common §2 `eventId` |
| TC-COM-TPL-053 | [v1] Incident type removed | `IncidentTypesChanged` removes `SECURITY` | renderSuggested on old `SECURITY` incident | Falls back to org default (Assumption; Gap G-26 on cleanup of orphan templates) | Integration | §3.4, common §3.8 |
| TC-COM-TPL-054 | Concurrent edits of a default | two Admins PUT same template | parallel | Both succeed last-write-wins or one 409 (no versioning in spec, Gap G-27); `AuditEvent` per successful write | Integration | NFR-07 |
| TC-COM-TPL-055 | Render with explicit template of a different state | `INC-1` `INVESTIGATING` | render `RESOLVED` template by id | 200; rendered (explicit choice overrides suggestion) | API | §4.1 `render` |

### 2.7 Cadence policies and comms settings (CFG)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-CFG-001 | Default policies seeded | new org | GET `/comms/cadence-policies` as `RSP` | SEV1 15/30, SEV2 15/60, SEV3 60/120, SEV4 null interval; lead 5, repeat 15 | Integration | §3.5 defaults, FR-COM-02 |
| TC-COM-CFG-002 | Admin changes a policy | caller `ADM` | PUT `/comms/cadence-policies/SEV2` `{firstUpdateMinutes 10, intervalMinutes 45, reminderLeadMinutes 3, overdueRepeatMinutes 10}` | 200; values stored; `AuditEvent(UPDATED)` before/after | API | FR-ADM-01, NFR-07 |
| TC-COM-CFG-003 | Admin disables cadence for a severity | — | PUT SEV3 `intervalMinutes: null` | 200; new SEV3 incidents have `nextDueAt = null` | API | §3.1 "Null intervalMinutes = no cadence" |
| TC-COM-CFG-004 | Admin sets comms settings | `isChannelRefValid(O1, "#incidents")` true | PUT `/comms/settings` `{broadcastChannelRef, stakeholderEmailLists}` | 200; stored; `AuditEvent(UPDATED)` | API | §3.1, E2 |
| TC-COM-CFG-005 | Admin reads settings | — | GET `/comms/settings` as `ADM` | 200; broadcast ref and lists per severity | API | §7 |
| TC-COM-CFG-006 | Responder reads policies | caller `RSP` | GET `/comms/cadence-policies` | 200 | API | §7 Responder |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-CFG-020 | Responder cannot change policy | caller `RSP` | PUT `/comms/cadence-policies/SEV1` | 403; unchanged | API | §7 Admin |
| TC-COM-CFG-021 | Out-of-range values | — | each field 0, -1, 1441 | 400 each; `details` names field | API | §3.1 values 1–1,440 |
| TC-COM-CFG-022 | Responder cannot change email lists | caller `RSP` | PUT `/comms/settings` | 403; lists unchanged; no audit | API | AC26, E2 |
| TC-COM-CFG-023 | Viewer / Responder cannot read settings | `VWR`, `RSP` | GET `/comms/settings` | 403 | API | §7 Admin |
| TC-COM-CFG-024 | Invalid email address | — | list contains `not-an-email`, `a@`, `@b.c` | 400; `details` identify entries; nothing saved | API | §3.1 "validated as email" |
| TC-COM-CFG-025 | Invalid broadcast channel | `isChannelRefValid` false | PUT `broadcastChannelRef: "#nope"` | Assumption: 400 (SPI declared, usage unspecified, Gap G-28) | API | §4.2 |
| TC-COM-CFG-026 | Unknown or foreign severity | — | PUT `/comms/cadence-policies/{OX SEV1}`; random id | 404 | API | NFR-08 |
| TC-COM-CFG-027 | Email list keyed by unknown severity | — | `stakeholderEmailLists: {random-id: [...]}` | 400 | API | §3.1 |
| TC-COM-CFG-028 | Viewer cannot read policies | `VWR` | GET `/comms/cadence-policies` | 403 | API | §7 Responder |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-CFG-030 | Boundary values | — | all fields 1; all fields 1,440 | 200 both | API | §3.1 |
| TC-COM-CFG-031 | Lead time ≥ interval | — | interval 5, lead 10 | Not forbidden by spec; Assumption: accepted (Gap G-18) | API | §3.1 |
| TC-COM-CFG-032 | Empty list for a severity | — | SEV1 list `[]` | 200; SEV1 business updates create no `EMAIL` rows | API | §3.3 |
| TC-COM-CFG-033 | Duplicate addresses in list | — | `[a@ex.test, a@ex.test]` | Assumption: deduplicated on save or at publish (one delivery, see PUB-046) | API | §3.1 |
| TC-COM-CFG-034 | Internationalised addresses | — | `ü@exämple.test` | Behaviour unspecified (Gap G-07) | API | §3.1 |
| TC-COM-CFG-035 | Clearing broadcast channel | — | PUT `broadcastChannelRef: null` | 200; next business update has no `BROADCAST_CHANNEL` row | API | §3.1 |
| TC-COM-CFG-036 | Validation SPI unavailable | `isChannelRefValid` throws (Slack down) | PUT settings | Assumption: 503/400 with clear message, settings unchanged; email lists change should still be possible (Gap G-28) | Integration | NFR-02 |
| TC-COM-CFG-037 | New severity added later | `SeverityDefinitionsChanged` adds `SEV5` | GET policies | Policy for `SEV5` not specified. Assumption: created with null interval (no cadence) (Gap G-29) | Integration | common §3.8 |
| TC-COM-CFG-038 | Settings of other org untouched | `ADM` (O1) PUT | — | `OX` settings unchanged | Integration | NFR-08 |

### 2.8 Approval workflow [v1] (APR)

Preconditions for all: `O1` Paid; `ApprovalPolicy` per §1.5; subject `ApprovalSubject("statuspage.public-update", "PU-1")`; incident `INC-1` SEV1 (rank 1) unless stated; caller of `requestApproval` is `CL` (also a listed approver) unless stated.

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-APR-001 | Approval required on paid plan | policy enabled | `isApprovalRequired(O1, INC-1)` | true | Integration | §3.6, FR-COM-05 |
| TC-COM-APR-002 | Request approval | — | `requestApproval(INC-1, subject, "Text A")` as `CL` | `PENDING`; `contentHash = hash("Text A")`; `requestedBy = CL`; `ApprovalRequested(requestId, subjectType, subjectId, requestedBy CL, approverUserIds [AP1, AP2, CL, AP3])`; approvers notified via `NotificationSender` chat DM; `AuditEvent(CREATED)` | Integration | §3.6, §5 |
| TC-COM-APR-003 | Not approved while pending | APR-002 | `isApproved(subject, "Text A")` | false | Unit | AC15 |
| TC-COM-APR-004 | Single approval approves | APR-002 | POST `/comms/approvals/{id}/decision` `{decision: APPROVED}` as `AP1` | 200; `APPROVED`, `decidedBy AP1`, `decidedAt`; `ApprovalDecided(APPROVED, decidedBy AP1)`; `AuditEvent`; `isApproved(subject, "Text A")` true | API | AC15, AC22, E3 |
| TC-COM-APR-005 | One-character change invalidates approval | APR-004 | `isApproved(subject, "Text A.")` | false | Unit | AC15, §3.6 contentHash |
| TC-COM-APR-006 | Approval via team membership | `AP3` in `TAPR` | `AP3` approves | 200; `APPROVED` | API | §3.6 "directly or via team" |
| TC-COM-APR-007 | Reject with comment | APR-002 | `{decision: REJECTED, comment: "Legal wording"}` as `AP2` | 200; `REJECTED`; `comment` stored; `ApprovalDecided(REJECTED, comment)`; `isApproved` false | API | §3.6 |
| TC-COM-APR-008 | Self-approval refused, other approver accepted | APR-002 (requester `CL` is listed) | `CL` approves; then `AP1` approves | `CL` → 403, state still `PENDING`; `AP1` → 200 `APPROVED`; `isApproved` true | API | AC22, E3 |
| TC-COM-APR-009 | Requester cancels | APR-002 | `cancel(id)` as `CL` | `CANCELLED`; `ApprovalCancelled(requestId, subjectType, subjectId)`; `isApproved` false; `AuditEvent` | Integration | §3.6, §5 |
| TC-COM-APR-010 | New content supersedes pending request | APR-002 | `requestApproval(INC-1, subject, "Text B")` | Old request `CANCELLED` + `ApprovalCancelled`; new `PENDING` for "Text B"; at most one `PENDING` per subject | Integration | §3.1, §3.6 |
| TC-COM-APR-011 | SEV1 IC bypass | APR-002; `IC` is current IC | `bypass(id, "Customers need info now")` as `IC` | `BYPASSED`; `decidedBy IC`; `comment` = reason; `isApproved(subject, "Text A")` true; `ApprovalDecided(decision BYPASSED, comment reason)`; `AuditEvent` with reason; `NotificationSender` called for every listed approver (`AP1`, `AP2`, `CL`, `AP3`) | Integration | AC23, E3, §3.6 |
| TC-COM-APR-012 | Approval inbox | 2 pending requests listing `AP1` | GET `/comms/approvals?state=PENDING&mine=true` as `AP1` | 200; both requests; none decided | API | §4.1 `pendingFor`, §7 |
| TC-COM-APR-013 | Request detail | APR-002 | GET `/comms/approvals/{id}` as `RSP` | 200; state, subject, `contentSnapshot`, `requestedBy` | API | §7 Responder + view |
| TC-COM-APR-014 | Admin enables policy on paid plan | `O1` Paid, policy disabled | PUT `/comms/approval-policy` `{enabled: true, approverUserIds: [AP1]}` | 200; `AuditEvent`; `isApprovalRequired` true | API | §3.1, §11.1 |
| TC-COM-APR-015 | Disabled policy needs no approval | policy disabled | `isApprovalRequired(O1, INC-1)` | false | Unit | §3.6 |
| TC-COM-APR-016 | Approver notification falls back to email | `FakeSender` CHAT_DM DOWN | requestApproval | Each approver notified by email | Integration | §3.6 "chat DM, then email" |
| TC-COM-APR-017 | Bypass by IC who is also the requester | `IC` requested; SEV1 | `bypass` as `IC` with reason | `BYPASSED` (no-self-approval applies to `APPROVED`; spec: "or the IC uses the bypass") | Integration | §3.6, E3 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-APR-020 | Non-approver decides | APR-002 | `RSP` POST decision APPROVED | 403; still `PENDING`; no event | API | AC16 |
| TC-COM-APR-021 | Reject without comment | APR-002 | `{decision: REJECTED}`; comment `""`; comment `"   "` | 400 each (blank Assumption); still `PENDING` | API | AC16, §3.6 |
| TC-COM-APR-022 | Free plan cannot enable approvals | `O2` Free | PUT `/comms/approval-policy` `{enabled: true, approverUserIds: [..]}` | Refused (Assumption: 403, Gap G-30); `isApprovalRequired(O2, …)` false | API | AC17, §11.1 |
| TC-COM-APR-023 | Downgraded org with enabled policy | `O1` policy enabled; `PlanChanged` to Free | `isApprovalRequired` | false; config kept (A2) | Integration | AC17, A2 |
| TC-COM-APR-024 | Enabled policy with no approvers | — | PUT `{enabled: true, approverUserIds: [], approverTeamIds: []}` | 400 | API | §3.1 |
| TC-COM-APR-025 | Bypass without reason | SEV1, `IC` | `bypass(id, "")` and blank | 400; still `PENDING` | Integration | AC23 |
| TC-COM-APR-026 | Bypass by non-IC | SEV1 | `bypass` as `AP1` | 403; no event, no audit | Integration | AC23 |
| TC-COM-APR-027 | Bypass on SEV2 | `INC-2` SEV2 rank 2; requester `CL`; `IC` is its IC | `bypass` as `IC` | 403 | Integration | AC23 |
| TC-COM-APR-028 | Bypass of a decided request | request `APPROVED` / `REJECTED` / `CANCELLED` | `bypass` as `IC` | 409 (only `PENDING`) | Integration | §3.6 |
| TC-COM-APR-029 | Decide on a decided request | `APPROVED` | `AP2` POST decision REJECTED | 409; state unchanged; one `ApprovalDecided` total | API | §3.6 one approval |
| TC-COM-APR-030 | Responder cannot change approval policy | `RSP` | PUT `/comms/approval-policy` | 403 | API | §7 Admin |
| TC-COM-APR-031 | Restricted request detail for non-member | request on `INC-R` | GET `/comms/approvals/{id}` as `RSP` | 404 | API | NFR-08 |
| TC-COM-APR-032 | `BYPASSED` not accepted as a decision value | APR-002 | POST decision `{decision: BYPASSED}` | 400 (bypass only via `ApprovalService.bypass`) | API | §4.1, §7 |
| TC-COM-APR-033 | Cancel by someone else | APR-002 | `cancel(id)` as `AP1` | Assumption: 403 (spec: requester) | Integration | §3.6 |
| TC-COM-APR-034 | `isApproved` for unknown subject | — | `isApproved(("statuspage.public-update","PU-404"), "x")` | false | Unit | §4.1 |
| TC-COM-APR-035 | Foreign-org request | `OX` request id | GET / decide as `AP1` | 404 | API | NFR-08 |
| TC-COM-APR-036 | Viewer cannot see inbox | `VWR` | GET `/comms/approvals` | 403 | API | §7 Responder |
| TC-COM-APR-037 | No public create endpoint | — | POST `/comms/approvals` | 404/405; no request created | API | §7 |
| TC-COM-APR-038 | Rejected content stays unapproved | APR-007 | `isApproved(subject, "Text A")` | false | Unit | §4.1 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-APR-040 | IC handover before bypass | `IC` handed over to `RSP` | `bypass` as `IC`; then as `RSP` | `IC` → 403; `RSP` → `BYPASSED` (IC read from `people.api` at call time) | Integration | §3.6 |
| TC-COM-APR-041 | Severity changes before bypass | `INC-1` SEV1 → SEV2 | `bypass` as `IC` | 403; after SEV2 → SEV1 again → allowed | Integration | §3.6 rank 1 |
| TC-COM-APR-042 | Rank-based, not name-based | org renames rank-1 severity to `P0` | bypass on `P0` incident | Allowed | Integration | §3.6 "severity rank is 1" |
| TC-COM-APR-043 | Concurrent approve and reject | APR-002 | `AP1` APPROVED and `AP2` REJECTED in parallel | Exactly one succeeds, other 409; one `ApprovalDecided` | Integration | §3.6 |
| TC-COM-APR-044 | Approve racing cancel | APR-002 | `AP1` approves while `CL` cancels | One wins; final state matches the single event published | Integration | §3.6 |
| TC-COM-APR-045 | Whitespace-only content change | APR-004 approved "Text A" | `isApproved(subject, "Text A ")` | false (exact content hash) | Unit | §3.6 |
| TC-COM-APR-046 | Unicode normalisation | approved NFC "Café" | `isApproved` with NFD "Café" | Assumption: false (byte hash) — Gap G-31 | Unit | §3.6 |
| TC-COM-APR-047 | Approver removed after request | `AP2` removed from policy | `AP2` approves pending request | Assumption: 403 (current policy checked) — Gap G-32 | Integration | §3.6 |
| TC-COM-APR-048 | Deactivated approver | `UserDeactivated(AP2)` | requestApproval | `AP2` not notified; not in `approverUserIds` (Assumption) | Integration | §6 |
| TC-COM-APR-049 | Approver team member is the requester | `AP3` requests | `AP3` approves own request | 403 | API | E3 |
| TC-COM-APR-050 | Policy disabled while request pending | APR-002; Admin disables | `isApprovalRequired`; pending request | `isApprovalRequired` false; fate of pending request unspecified (Gap G-32) | Integration | §3.6 |
| TC-COM-APR-051 | Re-request after rejection | APR-007 | `requestApproval` same content | New `PENDING` request; old stays `REJECTED` | Integration | §3.6 |
| TC-COM-APR-052 | Old approval after a newer request | "Text A" `APPROVED`; new request "Text B" `PENDING` | `isApproved(subject, "Text A")` | Assumption: true only if "Text A" approval is still the latest for the subject; spec silent (Gap G-33) | Unit | §3.6 |
| TC-COM-APR-053 | Approver notification failure | `FakeSender` all DOWN | requestApproval | Request still `PENDING`; `ApprovalRequested` published; notification failure logged | Integration | NFR-02 |
| TC-COM-APR-054 | Bypass notifications to every approver incl. team | APR-011 | inspect `FakeSender` | One notification per distinct approver (team member `AP3` included, no duplicates) | Integration | AC23 |
| TC-COM-APR-055 | Reject comment length | very long comment (100 KB) | reject | Limit not specified (Gap G-34); no 500 | API | §3.1 |

### 2.9 Stakeholder subscriptions [v1] (SUB)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-SUB-001 | Viewer subscribes to a service by email | caller `VWR` | POST `/me/subscriptions` `{scopeType: SERVICE, scopeRef: S1, channels: [EMAIL]}` | 201; `Subscription` owned by `VWR`; `AuditEvent(CREATED)` | API | AC18, FR-COM-06, §11.1 |
| TC-COM-SUB-002 | Service subscriber receives stakeholder update | SUB-001; `INC-1` affects `S1` | publishNow `INTERNAL_BUSINESS` | Exactly one `EMAIL` delivery with recipient `VWR` (UserId) via `NotificationSender` | Integration | AC18, §3.3 |
| TC-COM-SUB-003 | Dedup across scopes | SUB-001 + `VWR` follows `INCIDENT INC-1` with `[EMAIL]` | publishNow business | Still exactly one `EMAIL` delivery for `VWR` | Integration | AC18, §3.3 dedup |
| TC-COM-SUB-004 | Channels unioned across scopes | `VWR`: SERVICE `S1` `[EMAIL]`, SEVERITY `SEV1` `[CHAT]` | publishNow business on `INC-1` | One `EMAIL` + one `CHAT_DM` for `VWR` | Integration | §3.3 "channels unioned" |
| TC-COM-SUB-005 | Severity subscription | `VWR` SEVERITY `SEV2` `[EMAIL]` | business updates on `INC-1` (SEV1) and `INC-2` (SEV2) | Delivery only for `INC-2` | Integration | §3.3 |
| TC-COM-SUB-006 | Incident subscription (Follow) | `VWR` INCIDENT `INC-1` `[CHAT]` | publishNow business | One `CHAT_DM` | Integration | §3.3, §8 `FollowButton` |
| TC-COM-SUB-007 | SMS subscription with phone | `SMSU` has phone contact | subscribe `[SMS]`; publish business | 201; one `SMS` delivery | API / Integration | §3.1 SMS rule |
| TC-COM-SUB-008 | Change channels | SUB-001 | PATCH `/me/subscriptions/{id}` `{channels: [CHAT]}` | 200; next update delivers `CHAT_DM` only; `AuditEvent(UPDATED)` | API | §4.1 `changeChannels` |
| TC-COM-SUB-009 | Unsubscribe | SUB-001 | DELETE `/me/subscriptions/{id}` | 204; next business update creates no delivery for `VWR`; `AuditEvent(DELETED)` | API | §4.1 `unsubscribe` |
| TC-COM-SUB-010 | List own subscriptions only | `VWR` and `VWR2` have subscriptions | GET `/me/subscriptions` as `VWR` | 200; only `VWR`'s | API | §4.1 `forUser` |
| TC-COM-SUB-011 | Technical update ignores subscribers | SUB-001 | publishNow `INTERNAL_TECHNICAL` | No subscriber deliveries | Integration | FR-COM-07 |
| TC-COM-SUB-012 | Email lists and subscriptions coexist in v1 | SEV1 list + SUB-001 | publishNow business on `INC-1` | List `EMAIL` rows (addresses) and subscriber row (UserId) both created | Integration | E2 "lists stay in v1" |
| TC-COM-SUB-013 | Routing preview counts subscribers | 42 matching subscribers | routing-preview business | `subscribers = 42` | API | §8 composer |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-SUB-020 | No channels | — | `channels: []` (create and PATCH) | 400 each | API | §3.1 "at least one channel" |
| TC-COM-SUB-021 | SMS without phone contact | `VWR` has no phone | `channels: [SMS]` | 400; `details` names `channels` | API | §3.1 |
| TC-COM-SUB-022 | Duplicate subscription | SUB-001 exists | POST same (user, SERVICE, S1) | 409 | API | §3.1 unique |
| TC-COM-SUB-023 | Change / delete another user's subscription | `VWR2`'s subscription | PATCH / DELETE as `VWR` | 404 (or 403); unchanged | API | §7 owner |
| TC-COM-SUB-024 | Unknown / foreign scope | — | `scopeRef` random; service of `OX`; incident `INC-X` | 404 or 400; nothing saved | API | NFR-08 |
| TC-COM-SUB-025 | Follow restricted incident without access | `INC-R`; caller `VWR` | POST INCIDENT `INC-R` | 404 (does not reveal the incident) | API | NFR-08 |
| TC-COM-SUB-026 | Invalid enum values | — | `scopeType: TEAM`; `channels: [PUSH]` | 400 | API | §3.1 |
| TC-COM-SUB-027 | Unauthenticated access | no session | GET `/me/subscriptions` | 401 (Assumption; not in common) | API | common §3.6 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-SUB-030 | Zero subscribers | none | publishNow business | No subscriber rows; publish OK | Integration | §3.3 |
| TC-COM-SUB-031 | One subscriber | one match | publishNow business | Exactly one subscriber delivery | Integration | §3.3 |
| TC-COM-SUB-032 | Incident affects two followed services | `INC-1` affects `S1`, `S2`; `VWR` follows both | publishNow business | One delivery per channel for `VWR` | Integration | §3.3 dedup |
| TC-COM-SUB-033 | Snapshot at publish | publish; then `VWR` unsubscribes before worker runs | run worker | Delivery still sent (recipients snapshot) | Integration | §3.1 |
| TC-COM-SUB-034 | Access granted after publish | `INC-R`; `VWR` added as member after publish | inspect | No retroactive delivery | Integration | §3.1 snapshot |
| TC-COM-SUB-035 | User deactivated | `UserDeactivated(VWR)` | consume; publish business | All `VWR` subscriptions deleted; no deliveries; `AuditEvent(DELETED)`; redelivered event is a no-op | Contract | §6 |
| TC-COM-SUB-036 | Service archived | `ServiceArchived(S1)` | consume | Subscriptions with scope SERVICE `S1` deleted; SEVERITY/INCIDENT ones kept; `ServiceRestored` does not recreate them | Contract | §6 |
| TC-COM-SUB-037 | Resubscribe after unsubscribe | SUB-009 | POST same scope again | 201 new id | API | §3.1 |
| TC-COM-SUB-038 | Severity changed before publish | `VWR` follows `SEV2`; `INC-1` lowered SEV1 → SEV2 | publishNow business | `VWR` receives it (match on severity at publish time) | Integration | §3.3 |
| TC-COM-SUB-039 | Phone removed after SMS subscription | `SMSU` removes phone | publishNow business | Behaviour unspecified (Gap G-35). Assumption: `SMS` delivery `FAILED`/`GAVE_UP`, other channels unaffected | Integration | §3.1 |
| TC-COM-SUB-040 | Subscriber is the author | `CL` follows `INC-1` | `CL` publishes business | Assumption: `CL` still receives (no author exclusion in spec) | Integration | §3.3 |
| TC-COM-SUB-041 | Unsubscribe link | subscriber delivery | inspect `OutboundMessage.manageSubscriptionUrl` | Assumption: present for subscriber deliveries, absent for channel/list deliveries (Gap G-36) | Integration | §4.2 |
| TC-COM-SUB-042 | Same person via list address and subscription | `a@ex.test` is `VWR`'s email and in SEV1 list; `VWR` follows `INC-1` `[EMAIL]` | publishNow business | Spec dedups per user only → 2 emails (Gap G-37) | Integration | §3.3 |
| TC-COM-SUB-043 | Large subscriber base | 5,000 subscribers matching | publishNow business | Publish returns < 1 s; 5,000 delivery rows created; sent in batches by async worker (see NFR-004) | Integration | NFR-05 |

### 2.10 Chat-origin updates `/incident update` [v1] (CHT)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-CHT-001 | Chat stakeholder update fans out and resets cadence | `INC-1`; Slack user mapped to `CL` by `integrations` | `publishNow(INC-1, ComposeUpdate(INTERNAL_BUSINESS, body, …, source CHAT, false))` at 10:12 | `source = CHAT` on entity and `StatusUpdatePublished`; same 5 deliveries as PUB-001; `nextDueAt = 10:42` | Integration | AC25, E4 |
| TC-COM-CHT-002 | Chat technical update | as CHT-001 | audience `INTERNAL_TECHNICAL` | Only `INCIDENT_CHANNEL` delivery; cadence unchanged | Integration | AC25, FR-COM-07 |
| TC-COM-CHT-003 | Author is the mapped user | as CHT-001 | inspect | `author = UserActor(CL)`; `authorId = CL` | Integration | §4.1 "maps the Slack user", FR-COM-08 |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-CHT-020 | Mapped Viewer refused | Slack user mapped to `VWR` | publishNow source CHAT | `ForbiddenException`; no side effects | Integration | §4.1 "same access checks", AC19 |
| TC-COM-CHT-021 | Non-member on restricted incident | mapped to `RSP`; `INC-R` | publishNow source CHAT | `NotFoundException`; no side effects | Integration | NFR-08 |
| TC-COM-CHT-022 | Invalid body from dialog | empty / 4,001 chars | publishNow source CHAT | `ValidationException` | Integration | §3.1 |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-CHT-030 | Slack outage after chat-originated publish | `FakePublisher` DOWN after the command was received | publishNow source CHAT | Update `PUBLISHED`; channel deliveries `FAILED` with retry, like web | Integration | NFR-02 |
| TC-COM-CHT-031 | Comms has no Slack code | — | ArchUnit: no class in `com.firebreak.comms` depends on Slack SDK or `integrations` | Rule passes | Unit (ArchUnit) | §4.1, common §3.2 |
| TC-COM-CHT-032 | Restricted routing applies to chat updates | `INC-R`; mapped to member `CL` | business update source CHAT | No broadcast / email-list deliveries | Integration | AC3, AC25 |

### 2.11 AI-assisted drafting [Later] (AI)

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-AI-001 | AI draft creates a draft only | `FakeAssistant` returns text | POST `/incidents/INC-1/updates/ai-draft` `{audience: INTERNAL_BUSINESS}` as `CL` | 2xx; `StatusUpdate` `state = DRAFT`, `aiAssisted = true`; 0 deliveries; no `StatusUpdatePublished`; cadence unchanged | API | AC20, §4.2, §11.2 |
| TC-COM-AI-002 | Draft context from context.api | context stubs set | AI-001 | `FakeAssistant.draft` receives `DraftContext` with current state and impact from `context.api`; comms makes no call to `timeline` | Integration | §4.2 design decision |
| TC-COM-AI-003 | Human publish of AI draft | AI-001 | POST `.../{u}/publish` | 200; `StatusUpdatePublished.aiAssisted = true` | API | AC20, §5 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-AI-020 | Viewer cannot request AI draft | `VWR` | POST ai-draft | 403; SPI not called | API | §7 |
| TC-COM-AI-021 | Non-member on restricted | `INC-R`; `RSP` | POST ai-draft | 404; SPI not called (no incident data leaves comms) | API | NFR-08 |
| TC-COM-AI-022 | Assistant failure | `FakeAssistant` throws / times out | POST ai-draft | Error `ApiError` (status not specified, Gap G-38); no draft row | API | §4.2 |
| TC-COM-AI-023 | Missing audience | — | POST ai-draft `{}` | 400 | API | §4.2 signature |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-AI-030 | Never auto-published | `FakeAssistant` returns suggestion marked "final" | POST ai-draft; wait | Remains `DRAFT`; no deliveries ever until human publish | Integration | AC20, §11.2 |
| TC-COM-AI-031 | Suggestion over 4,000 chars | `FakeAssistant` returns 5,000 chars | POST ai-draft | Assumption: 400/422 or truncated draft — not specified (Gap G-38); never an invalid stored row | API | §3.1 |
| TC-COM-AI-032 | Edited AI draft keeps flag | AI-001; PATCH body | publish | Assumption: `aiAssisted` stays true | API | §3.1 |

### 2.12 Access control and tenant isolation (SEC)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-SEC-001 | Viewer reads updates and cadence | `VWR`, `INC-1` | GET updates; GET cadence | 200 both | API | §7 |
| TC-COM-SEC-002 | Restricted member Viewer reads updates | `VWR2` member of `INC-R` | GET `/incidents/INC-R/updates` | 200 | API | FR-DEC-07 |
| TC-COM-SEC-003 | Responder reads deliveries and templates | `RSP` | GET deliveries; GET templates; GET policies | 200 each | API | §7 |
| TC-COM-SEC-004 | Admin manages all config | `ADM` | PUT templates, policies, settings, approval policy | 200 each | API | §7 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-SEC-020 | Non-member on restricted incident, every incident endpoint | `INC-R`; `RSP` and `VWR` | each `/incidents/INC-R/...` endpoint of §7 | 404 each; `ApiError.message` does not contain title or body | API | NFR-08, FR-DEC-07 |
| TC-COM-SEC-021 | Cross-org on every endpoint | `XU` (OX) | each §7 endpoint with `O1` ids | 404 each; no `O1` data in response | API | NFR-08 |
| TC-COM-SEC-022 | Non-member Admin on restricted incident | `ADM` not a member of `INC-R` | GET updates | 404 until break-glass join (B6); 200 after | API | decision B6 |
| TC-COM-SEC-023 | `ApiError` shape | any 400/403/404/409 above | inspect body | `code`, `message`, `details[]`, `traceId` present; no stack trace | API | common §2 |
| TC-COM-SEC-024 | Injection in query params | — | `?audience=' OR 1=1--`, `?state=<script>` | 400; parameterised queries, no 500 | API | NFR-06 |
| TC-COM-SEC-025 | Comms console never lists foreign or hidden incidents | `XU` | GET `/comms/cadence/active` | Only `OX` incidents | API | NFR-08 |

### 2.13 `CommsBulkQuery` [v1] (BLK)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-BLK-001 | Page through org summaries (positive) | 25 incidents in `O1` | `page(O1, start, 10)` × 3 | 10, 10, 5 rows; each has first internal update time, `cadenceApplies`, overdue count; no duplicates or gaps | Integration | §4.1, H4 |
| TC-COM-BLK-002 | Overdue count (positive) | `INC-1` overdue twice (two episodes) | page | overdue count = 2 (Assumption: counts episodes, not repeat notices; Gap G-13) | Integration | §4.1, §10 |
| TC-COM-BLK-003 | System callers only (negative) | user `RequestContext` | call `page` | `ForbiddenException` | Integration | §4.1 "system callers only" |
| TC-COM-BLK-004 | Org isolation (negative) | — | `page(O1, …)` | No `OX` incidents | Integration | NFR-08 |
| TC-COM-BLK-005 | Empty org (edge) | new org | page | Empty page, end cursor | Integration | §4.1 |
| TC-COM-BLK-006 | Cursor stable under writes (edge) | new incident declared between pages | page through | No row skipped or repeated | Integration | §4.1 |
| TC-COM-BLK-007 | "First internal update" definition (edge) | technical update 10:01, business 10:05 | page | Assumption: business update (10:05) per §10 / E10 (Gap G-39) | Integration | §4.1, E10 |
| TC-COM-BLK-008 | `cadenceApplies` false for SEV4 (edge) | `INC-4` | page | `cadenceApplies = false` | Integration | §5 `UpdateCadenceChanged` |

### 2.14 Frontend E2E (UI)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-UI-001 | Composer happy path (positive) | `CL` on `INC-1` page | Open `UpdateComposer`; template pre-selected for state; preview; Publish | Audience toggle (technical / stakeholder); routing preview text like "goes to #inc-1, #incidents, 3 lists, N subscribers"; one Publish button; update appears in `UpdateFeed` | E2E | §8, FR-COM-01 |
| TC-COM-UI-002 | ≤ 3 clicks from template (positive) | first-time responder | count clicks from opening composer to publish | ≤ 3 clicks | E2E | NFR-09, §10 |
| TC-COM-UI-003 | Restricted warning (positive) | `INC-R` | open composer, stakeholder audience | Warning shown; routing preview excludes `#incidents` and lists | E2E | §3.3, §8 |
| TC-COM-UI-004 | Delivery chips and Retry (positive) | `FakePublisher` DOWN | publish; then recover; click Retry | Chips show failed / retrying, then sent; Retry hidden for responders without edit | E2E | §8, AC4 |
| TC-COM-UI-005 | Cadence banner live (positive) | `INC-1` | watch banner at 10:03 and 10:21 (MutableClock in test backend) | "Next update due in 12 min"; then red "Overdue by 6 min" without page reload (push) | E2E | §8, NFR-03 |
| TC-COM-UI-006 | Comms console (positive) | 3 active incidents | open `CommsPage` | Countdown per incident, overdue flags, [v1] my pending approvals | E2E | §8 |
| TC-COM-UI-007 | `ApprovalPanel` [v1] (positive/negative) | request by `CL` | open as `CL`; as `AP1` | Approve hidden for `CL`; `AP1` sees Approve / Reject; Reject disabled until comment entered; bypassed request shows "Bypassed by IC" + reason | E2E | §8, E3 |
| TC-COM-UI-008 | `TemplatesAdminPage` (positive/negative) | `ADM` | open grid; edit; type `{{bad}}`; try delete default | 4 × 3 grid; placeholder list; live preview; inline validation error for `{{bad}}`; no delete control on defaults | E2E | §8, AC13, AC14 |
| TC-COM-UI-009 | `ApprovalPolicyPage` on Free (negative) | `O2` | open page | Shows "paid plan"; enable control disabled | E2E | §8, AC17 |
| TC-COM-UI-010 | Subscriptions UI [v1] (positive/edge) | `VWR` without phone | `FollowButton` on incident and service; open `MySubscriptionsPage` | Follow works; SMS option disabled / explained without phone; unsubscribe removes row | E2E | §8, FR-COM-06 |
| TC-COM-UI-011 | `AiDraftButton` [Later] (positive) | `FakeAssistant` | click | Composer filled; label "AI draft – review before posting"; nothing published | E2E | §8, AC20 |
| TC-COM-UI-012 | XSS rendered safely (edge) | update with `XSS` body; incident title `XSS` | view `UpdateCard`, template preview | Text shown escaped; no script execution; no `onerror` firing | E2E | NFR-06 |
| TC-COM-UI-013 | Publish while Slack is down (edge) | `FakePublisher` DOWN | publish from web | Success toast; update in feed; failed chips | E2E | NFR-02, AC4 |
| TC-COM-UI-014 | Mobile and keyboard (edge) | 375 px viewport | publish an update using keyboard only | All controls reachable; no horizontal scroll | E2E | NFR-09, NFR-10 |
| TC-COM-UI-015 | Viewer sees no composer (negative) | `VWR` | open `INC-1` | No composer / publish control; feed and banner visible | E2E | AC19 |

---

## 3. Event contract tests (published + consumed)

### 3.1 Published events

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-EVT-001 | `StatusUpdatePublished` fields | PUB-001 | capture event | Implements `IncidentEvent`; has `eventId` (UUID), `orgId`, `incidentId`, `actor`, `occurredAt`, `updateId`, `audience`, `body`, `authorId`, `incidentState`, `templateId?`, `publishedAt`, `nextUpdateAt?`, `firstStakeholderUpdate`, `aiAssisted`, `source`; `timelineVisible() = true`; pushed to clients | Contract | AC5, §5, common §2 |
| TC-COM-EVT-002 | Exactly one `StatusUpdatePublished` per publish | publishNow, publish draft, retry deliveries | count events | One per published update; zero for drafts, discards, retries, renders | Contract | AC5 |
| TC-COM-EVT-003 | Timeline records update with author and audience | timeline module running (integration with `timeline` listener) | publish business update | Timeline entry with author `CL`, audience `INTERNAL_BUSINESS`, timestamp = `publishedAt` | Integration (cross-module) | AC5, FR-COM-08 |
| TC-COM-EVT-004 | `StatusUpdateDeliveryFailed` fields | DLV-003 | capture | `updateId`, `target`, `recipient`, `error`, `willRetry`; `IncidentEvent`; pushed | Contract | §5, AC4 |
| TC-COM-EVT-005 | `UpdateReminderSent` fields and visibility | CAD-002 / CAD-016 | capture | `dueAt`, `recipientUserIds`, `kind` (`DUE_SOON` or `RESOLVED_UPDATE`); `timelineVisible() = false`; not pushed; timeline creates no entry | Contract | AC24, E5, §5 |
| TC-COM-EVT-006 | `UpdateOverdue` fields and visibility | CAD-003 | capture | `dueAt`, `severityId`, `notifiedUserIds`; `timelineVisible() = true`; pushed; timeline shows entry | Contract | AC24, E5 |
| TC-COM-EVT-007 | `UpdateCadenceChanged` on every change | CAD-001, CAD-006, CAD-010, CAD-013, CAD-015, CAD-019 | capture | One event each time `nextDueAt`, interval or status changes, with `severityId`, `intervalMinutes?`, `nextDueAt?`, `status`; none when nothing changed (e.g. technical update) | Contract | §5 |
| TC-COM-EVT-008 | `ApprovalRequested` fields [v1] | APR-002 | capture | `requestId`, `subjectType`, `subjectId`, `requestedBy`, `approverUserIds`; pushed | Contract | §5 |
| TC-COM-EVT-009 | `ApprovalDecided` fields [v1] | APR-004, APR-007, APR-011 | capture | `decision` ∈ `APPROVED`/`REJECTED`/`BYPASSED`, `decidedBy`, `comment?` (rejection comment or bypass reason); pushed; statuspage treats `BYPASSED` as approved | Contract | AC23, §5 |
| TC-COM-EVT-010 | `ApprovalCancelled` fields [v1] | APR-009, APR-010 | capture | `requestId`, `subjectType`, `subjectId`; not pushed | Contract | §5 |
| TC-COM-EVT-011 | `AuditEvent` for every change | update, template, policy, settings, approval policy, approval decision, subscription changes | capture | One `AuditEvent` per change with `entityType`, `entityId`, `action`, `before`, `after`, `actor`; bypass audit includes the reason | Contract | NFR-07, §5 |
| TC-COM-EVT-012 | All incident-scoped events implement `IncidentEvent` | — | ArchUnit rule over `com.firebreak.comms.api.events` | Every event with `incidentId` implements `IncidentEvent`; only `UpdateReminderSent` overrides `timelineVisible()` | Unit (ArchUnit) | common §8, §5 |
| TC-COM-EVT-013 | Events published after commit only | force rollback during publish | capture | No events published for rolled-back transaction | Integration | common §3.7 |
| TC-COM-EVT-014 | No event from status-page updates | `PublicUpdatePublished` occurs | capture comms events | No comms event caused | Contract | AC21, E1 |
| TC-COM-EVT-015 | JSON schema snapshot | — | serialise each event | Matches committed schema; ids as plain UUID strings; times ISO-8601 UTC | Contract | common §3.6 |

### 3.2 Consumed events

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-EVT-030 | `IncidentDeclared` (incl. triage promotion) | — | deliver | Cadence created (CAD-001, CAD-021) | Contract | §6 |
| TC-COM-EVT-031 | `IncidentSeverityChanged` | — | deliver | `nextDueAt` recalculated (CAD-010..013) | Contract | §6 |
| TC-COM-EVT-032 | `IncidentStateChanged` | — | deliver `RESOLVED`, `CLOSED`, re-open | Stop / restart / resolved reminder (CAD-015..020) | Contract | §6 |
| TC-COM-EVT-033 | `IncidentVisibilityChanged` | — | deliver | Future updates use restricted routing (RTE-006/007) | Contract | §6 |
| TC-COM-EVT-034 | `UserDeactivated` | — | deliver | Subscriptions deleted; user skipped as reminder recipient (SUB-035, CAD-043) | Contract | §6 |
| TC-COM-EVT-035 | `ServiceArchived` | — | deliver | Service-scope subscriptions deleted (SUB-036) | Contract | §6 |
| TC-COM-EVT-036 | Idempotent consumption | each consumed event | deliver same `eventId` twice | Same final state; no duplicate rows, events or notifications | Contract | common §2 `eventId` |
| TC-COM-EVT-037 | Unknown fields tolerated | consumed event with extra field | deliver | Processed normally | Contract | common §3.3 |
| TC-COM-EVT-038 | Foreign-org event | event with `orgId = OX` for `INC-X` | deliver | Affects only `OX` data | Contract | NFR-08 |
| TC-COM-EVT-039 | Listener failure retried | listener throws once | deliver | Event publication registry redelivers; final state correct | Integration | common §3.3 |
| TC-COM-EVT-040 | No `people`/`context` events consumed | — | publish `RoleHandedOver`, `ImpactSummaryUpdated` | No comms listener invoked; data read on demand instead | Contract | §6 |

---

## 4. Non-functional tests (measurable)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-COM-NFR-001 | Degraded mode end-to-end | Slack fake DOWN for 20 min | declare SEV1, publish updates from web | 100% of publish calls 201; updates visible; reminders fall back to email; after recovery all deliveries `SENT` | NFR | NFR-02, AC4 |
| TC-COM-NFR-002 | Push latency | 500 viewers subscribed via WebSocket/SSE | publish update; trigger overdue; decide approval | `StatusUpdatePublished`, `UpdateOverdue`, delivery and approval events reach viewers < 2 s p95 | NFR | NFR-03 |
| TC-COM-NFR-003 | Publish latency independent of fan-out | 0, 100, 5,000 subscribers | POST publish ×100 each | p95 < 1 s for every size; difference between sizes < 200 ms | NFR | NFR-05, §10 |
| TC-COM-NFR-004 | Delivery throughput | 5,000 recipients | measure worker | Batched sending; all `SENT` within agreed window (Gap G-40: target not specified); no DB lock contention on publish | NFR | NFR-05 |
| TC-COM-NFR-005 | Scheduler accuracy | 50 concurrent incidents, 3 instances | run 4 h with real poller | Every reminder/overdue fired within 60 s of due; zero duplicates; zero misses | NFR | §3.5, NFR-05 |
| TC-COM-NFR-006 | Audit completeness | run full API test suite | compare writes vs `AuditEvent`s | 100% of changes audited with before/after | NFR | NFR-07 |
| TC-COM-NFR-007 | Restricted leakage sweep | `INC-R` with updates | crawl all comms endpoints, broadcast channel, email-list fakes, subscriber fakes as non-members | Zero occurrences of `INC-R` title/body outside members | NFR | NFR-08, FR-DEC-07 |
| TC-COM-NFR-008 | Usability | 5 first-time responders | publish from template without training | ≥ 4/5 succeed; median ≤ 3 clicks | NFR | NFR-09 |
| TC-COM-NFR-009 | Accessibility | all §8 screens | axe-core + manual screen reader | 0 serious/critical WCAG 2.1 AA violations; banner overdue state not colour-only | NFR | NFR-10 |
| TC-COM-NFR-010 | §10 metrics data | 20 SEV1/2 incidents, scripted first updates | compute from events | First stakeholder update time and cadence adherence derivable from `StatusUpdatePublished.firstStakeholderUpdate` and `UpdateOverdue` exactly | NFR | §10, AC12 |
| TC-COM-NFR-011 | Retry window | Slack DOWN 70 min | measure | Retries stop at ~1 h; `GAVE_UP`; no retries afterwards | NFR | §3.2 |
| TC-COM-NFR-012 | Security headers / OWASP | ZAP baseline on comms endpoints | scan | No high findings; XSS payloads escaped | NFR | NFR-06 |

---

## 5. Acceptance criteria traceability

IDs below omit the `TC-COM-` prefix.

| AC | Summary | Test IDs |
|----|---------|----------|
| 1 | Business update → incident channel + broadcast + each list address | PUB-001, PUB-043, PUB-044, PUB-046 |
| 2 | Technical update → incident channel only | PUB-002, RTE-002, RTE-022 |
| 3 | Restricted: no broadcast/list; no subscriber without view | RTE-003, RTE-005, RTE-023, CHT-032, NFR-007 |
| 4 | Publisher failing: 201, PUBLISHED, visible, FAILED willRetry, recovers | DLV-003, DLV-004, UI-013, NFR-001 |
| 5 | One `StatusUpdatePublished` with author/audience/publishedAt; on timeline | EVT-001, EVT-002, EVT-003 |
| 6 | Published update not editable/deletable (409) | DRF-020, DRF-021, DRF-022 |
| 7 | SEV1 10:00: reminder 10:10, overdue 10:15, repeat 10:30 | CAD-002, CAD-003, CAD-004, CAD-050, CAD-051 |
| 8 | No Comms Lead → reminder to IC | CAD-005 |
| 9 | Business 10:12 → 10:42, clears overdue; technical no change | CAD-006, CAD-007, CAD-008 |
| 10 | SEV2→SEV1 recalculation; overdue within 1 min | CAD-010, CAD-011 |
| 11 | Resolve stops cadence; one resolved reminder | CAD-015, CAD-016, CAD-017 |
| 12 | `firstStakeholderUpdate` exactly once | CAD-027, PUB-049, NFR-010 |
| 13 | External INVESTIGATING template exists; defaults not deletable | TPL-001, TPL-002, TPL-023, UI-008 |
| 14 | Unknown placeholder → ValidationException | TPL-020, TPL-021, TPL-022 |
| 15 | isApproved false pending, true approved, false on 1-char change | APR-003, APR-004, APR-005 |
| 16 | Non-approver 403; reject without comment 400 | APR-020, APR-021 |
| 17 | Free plan: enabling refused, isApprovalRequired false | APR-022, APR-023, UI-009 |
| 18 | Viewer service email subscription; one email with dedup | SUB-001, SUB-002, SUB-003 |
| 19 | Viewer cannot create or publish (403) | PUB-020, PUB-021, CHT-020, UI-015 |
| 20 | AI draft is DRAFT aiAssisted; never auto-published | AI-001, AI-003, AI-030 |
| 21 | Public update doesn't touch cadence / first update | CAD-028, EVT-014 |
| 22 | Self-approval 403; other approver approves | APR-008, APR-049 |
| 23 | SEV1 IC bypass rules | APR-011, APR-025, APR-026, APR-027, APR-054 |
| 24 | `UpdateOverdue` on timeline; `UpdateReminderSent` not | CAD-029, EVT-005, EVT-006 |
| 25 | [v1] Chat update source CHAT, fans out, resets cadence | CHT-001, CHT-002 |
| 26 | Only Admin changes email lists; Responder 403 | CFG-022, CFG-004 |

Coverage: 26 / 26 acceptance criteria mapped; none uncovered.

---

## 6. Requirement traceability

IDs below omit the `TC-COM-` prefix; ranges are inclusive.

| Requirement / decision | Test IDs |
|------------------------|----------|
| FR-COM-01 | PUB-001..054, DRF-004, RTE-001, UI-001 |
| FR-COM-02 | CAD-001..067, CFG-001..003 |
| FR-COM-03 | TPL-001..055 |
| FR-COM-05 [v1] | APR-001..055, EVT-008..010 |
| FR-COM-06 [v1] | SUB-001..043, UI-010 |
| FR-COM-07 | PUB-002, RTE-002, RTE-022, SUB-011, CHT-002 |
| FR-COM-08 | PUB-009, EVT-001, EVT-003, CHT-003 |
| FR-COM-09 [Later] | AI-001..032, UI-011 |
| FR-DEC-06 [v1] | TPL-007, TPL-010, TPL-053 |
| FR-DEC-07 / NFR-08 | RTE-003..034, SEC-020..025, NFR-007 |
| FR-ADM-01 | TPL-009..011, CFG-001..038 |
| FR-ADM-06 | PUB-010 |
| FR-ACT-04 (consumer) | EVT-001, EVT-002 |
| NFR-02 | DLV-003..037, CAD-025, NFR-001 |
| NFR-03 | UI-005, NFR-002 |
| NFR-05 | DLV-037, SUB-043, NFR-003..005 |
| NFR-06 | PUB-050, TPL-045, SEC-024, UI-012, NFR-012 |
| NFR-07 | EVT-011, NFR-006 |
| NFR-09 / NFR-10 | UI-002, UI-014, NFR-008, NFR-009 |
| §10 metrics | CAD-027, NFR-010, BLK-001..008 |
| §11.1 plan | APR-014, APR-022, APR-023, SUB-001 |
| E1 / E10 | CAD-028, EVT-014 |
| E2 | PUB-001, CFG-004, CFG-022 |
| E3 | APR-004, APR-008, APR-011, APR-017, APR-025..027 |
| E4 | CHT-001..032 |
| E5 | CAD-029, EVT-005, EVT-006 |
| A2 | APR-023 |
| B6 / B7 | SEC-022 / RTE-007 |
| H4 | BLK-001..008 |
| L1 | CAD-020 |

---

## 7. Gaps, ambiguities and assumptions

| # | Gap / ambiguity | Assumption used in tests | Tests |
|---|-----------------|--------------------------|-------|
| G-01 | Body length unit (chars, code points, UTF-16) not defined | Code points | PUB-042 |
| G-02 | No idempotency key for publish; double-submit creates two updates | Two updates | PUB-048 |
| G-03 | Publishing on `DETECTED`, `CLOSED`, `DECLINED` incidents not specified | 409 | PUB-053 |
| G-04 | `incidentStateAtPost` for drafts: state at draft or at publish | At publish | DRF-042 |
| G-05 | `nextUpdateAt` in the past / revalidation at draft publish | 400 | DRF-043 |
| G-06 | Visibility of drafts and discarded updates in `list` | Drafts editors only; discarded hidden | DRF-044 |
| G-07 | Email address normalisation (case, IDN, duplicates) | Case-insensitive dedup | PUB-046, CFG-033, CFG-034 |
| G-08 | Who neutralises chat mentions / markup in bodies | integrations | PUB-051 |
| G-09 | Routing source of visibility: event-cached vs live `incident.api` read | Live read | RTE-030 |
| G-10 | HTTP status for retry, discard, AI draft not specified | 202/204/201 | DLV-007, DRF-005 |
| G-11 | Handling of `retryable = false` | Straight to `GAVE_UP` | DLV-020 |
| G-12 | Delivery exactly-once vs at-least-once to SPI | At-least-once | DLV-032 |
| G-13 | Whether overdue repeats republish `UpdateOverdue`; how "overdue count" is counted | Episodes counted | CAD-004, BLK-002 |
| G-14 | When the `RESOLVED_UPDATE` reminder fires (immediately, after delay) | After a short delay | CAD-016, CAD-017 |
| G-15 | Recipient fallback when Comms Lead deactivated | IC | CAD-043 |
| G-16 | Overdue with no role holders | Flag only | CAD-046 |
| G-17 | Overdue boundary strict `>` vs `≥` | Strict | CAD-051 |
| G-18 | Lead time ≥ first-update/interval | Accepted; send at once | CAD-054, CFG-031 |
| G-19 | Missed timers after downtime | Overdue fires, missed due-soon skipped | CAD-055 |
| G-20 | Out-of-order lifecycle events | Live read / occurredAt | CAD-058 |
| G-21 | Policy change effect on active incidents | Next recalculation | CAD-065 |
| G-22 | Status code for deleting a default template | 409 | TPL-023 |
| G-23 | Response when no template suggested | 404 / empty | TPL-031 |
| G-24 | Unknown `extraVars` keys | Ignored | TPL-044 |
| G-25 | Placeholder syntax (whitespace, malformed) | Unclosed literal | TPL-048 |
| G-26 | Templates for removed incident types | Fallback to default | TPL-053 |
| G-27 | No optimistic locking on templates/settings | Last write wins | TPL-054 |
| G-28 | When `isChannelRefValid` is used and failure behaviour | Validate on save, 400 | CFG-025, CFG-036 |
| G-29 | Cadence policy for newly added severity | Null interval | CFG-037 |
| G-30 | Status code for enabling approvals on Free | 403 | APR-022 |
| G-31 | Content hash normalisation (Unicode) | Byte hash | APR-046 |
| G-32 | Approver list / policy changes while request pending | Current policy checked | APR-047, APR-050 |
| G-33 | Validity of an older approval after a new request | Latest only | APR-052 |
| G-34 | Max lengths for comments, reasons, template bodies, lists | None tested beyond no-500 | APR-055 |
| G-35 | SMS subscriber whose phone was removed | Delivery fails | SUB-039 |
| G-36 | `manageSubscriptionUrl` population rules | Subscribers only | SUB-041 |
| G-37 | Dedup across email-list addresses and subscriber users | No cross dedup | SUB-042 |
| G-38 | AI assistant failure / oversize output | Error, no draft | AI-022, AI-031 |
| G-39 | "First internal update" in `CommsBulkQuery` (any vs business) | Business | BLK-007 |
| G-40 | No throughput target for delivery worker; no 401 contract in common | Agreed later | NFR-004, SUB-027 |
| G-41 | `IncidentCadence` for a SEV4 incident: `ACTIVE` with null `nextDueAt` or not created | ACTIVE, null | CAD-014 |
