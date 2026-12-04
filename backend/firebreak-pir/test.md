# firebreak-pir — Test Plan

**Module:** `firebreak-pir` (`com.firebreak.pir`) **Source:** `specs.md` (module), `requirement.md` v0.3, `firebreak-common/specs.md`, `docs/open-questions.md` **Status:** Draft **Date:** 2026-12-03

---

## 1. Scope and approach

### 1.1 Under test

- `PostIncidentReview` aggregate: generation, pre-fill, sections, tags, owner, metrics snapshot, status machine (§3.1–3.4).
- `PirTemplate`, `PirPolicy`, `PirTag` org configuration (FR-ADM-01, FR-DOC-07).
- Editing with per-section optimistic locking (MVP) and section soft locks / pushed updates (v1, G3).
- Review / approval workflow, publish → incident Closed, amendments, revisions (FR-DOC-06, §4).
- Contributing factors and tag vocabulary (FR-DOC-06, FR-RPT-04 data).
- Blameless nudges (FR-DOC-11, D6, G5).
- Due dates in business days, `PendingPir`, reminders (FR-DOC-07, G4).
- Comments (v1).
- Exports: Markdown, PDF, Confluence, Google Docs, Notion, restricted-export rule (FR-DOC-08, B8).
- Archive read model and full-text search (FR-DOC-10).
- AI-drafted narrative and `acceptAiDraft` (FR-DOC-09, [Later]).
- `PirQuery`, `PastIncidentSource` implementation (FR-CTX-08), `PirQuery.page` (H4).
- Events published (§5) and consumed (§6); REST API (§7); frontend `features/pir` (§8); NFRs (§10).

### 1.2 Out of scope (boundary contract only)

| Module | What is tested here |
|--------|---------------------|
| `incident` | Only calls pir makes (`startReview`, `close`, `canView/canEdit`, `SeverityService.list`, `isPirRequired`) and events pir consumes. Incident state machine and "Close without PIR" itself are tested in `incident`. |
| `timeline` | Only `timelineVisible()` values on pir events and `TimelineQueries`/`KeyTimestampQueries` contract used for pre-fill. TTA/TTM/TTR computation is not tested here. |
| `actions` | `ActionQuery.list` / `ActionService.createFollowUp` contract; Jira sync and overdue reminders out of scope. |
| `context`, `people`, `catalog`, `admin` | Stubbed api calls; `PastIncidentSource` contract only. |
| `integrations` | `PirDocExporter`, `PirReminderSender`, `PirNarrativeDrafter` SPIs are faked; real Confluence/Google/Notion/email/Slack calls are not tested. |
| `reporting` | Only that `PirPublished`/`PirCreated` carry the fields it needs. |
| `app` | Push relay is faked for module tests; end-to-end push latency tested in §4 NFR with the real app. |

### 1.3 Test levels

| Level | Meaning | Tooling (expected) |
|-------|---------|--------------------|
| Unit | Pure domain logic: status machine, invariants, business-day calculator, name matcher, tag normaliser, Markdown renderer | JUnit 5, AssertJ |
| Integration | Module with PostgreSQL (Testcontainers), Spring Modulith `Scenario`/event publication registry, stubbed other-module apis | Spring Boot test, Testcontainers |
| API | REST via MockMvc/RestAssured: status codes, `ApiError {code, message, details[], traceId}`, headers (`If-Match`) | Spring MockMvc |
| Contract | Event record shape, `IncidentEvent` fields, `timelineVisible()`, consumed-event handling incl. redelivery and ordering | Modulith `PublishedEvents`, ArchUnit |
| E2E/UI | Web app flows in `frontend/apps/web/src/features/pir/` | Playwright + Testing Library, axe-core |
| NFR | Latency, scale, degraded mode, audit, privacy, accessibility, retention | k6/Gatling, Playwright, axe |

Exception → HTTP mapping (common §2, mapped by `app`): `NotFoundException` → 404, `ForbiddenException` → 403, `ConflictException` → 409, `ValidationException` → 400 (Assumption: 400 for validation; common names the exception but not the code). Every error body is an `ApiError`.

### 1.4 Test ID scheme

`TC-PIR-<AREA>-NNN`. Areas: `GEN` generation/pre-fill, `TPL` templates, `POL` policies, `EDIT` section editing/refresh/revisions/tags/owner, `LOCK` co-editing, `WF` review workflow, `PUB` publish/amend, `CF` contributing factors & tag vocabulary, `BL` blameless nudges, `DUE` due dates/reminders, `CMT` comments, `EXP` exports, `ARC` archive search, `ACL` access control & tenancy, `QRY` queries/SPI, `AI` AI draft, `UI` frontend, `EVT` event contracts, `NFR` non-functional.

Phase markers in **Ref**: none = MVP, `[v1]`, `[Later]`.

### 1.5 Test data / fixtures

| Fixture | Description |
|---------|-------------|
| `ORG_A` | Time zone `America/New_York` (DST-bearing). Severities SEV1–SEV4; `pirRequired` true for SEV1, SEV2 (seed). Default template `T_DEFAULT` v1 (9 sections, §3.4). |
| `ORG_B` | Second tenant, time zone `Asia/Kolkata`, for cross-org isolation. |
| Users (ORG_A) | `ADA` Admin; `RAVI` Responder (IC of INC-1); `RHEA` Responder; `RON` Responder (reviewer); `VIC` Viewer; `NORA` Responder, not a member of restricted incidents; `PAT` paged-in, no seat (FR-ADM-06). |
| Directory names | "Ana López" (display "Ana López", first "Ana", last "López"); "Will Smith"; "Mark Chen"; "Jo O'Neil"; deactivated "Dee Gone"; ORG_B user "Bob Stone". |
| Policies (v1) | SEV1/SEV2: `autoCreate=true`, `dueBusinessDays=5`, `reviewRequired=true`, `reminderBusinessDaysBefore=1`. SEV3/SEV4: `autoCreate=false`, `dueBusinessDays=null`, `reviewRequired=false`. MVP fixture: `reviewRequired=false` everywhere. |
| Incidents | `INC-1` SEV1 Resolved, IC=RAVI. `INC-2` SEV3 Resolved. `INC-3` SEV1 Investigating. `INC-4` SEV2 Resolved, restricted, members RAVI, RHEA. `INC-5` SEV3 Closed with `closedWithoutPir=true`. `INC-6` Declined. `INC-7` SEV1 Resolved, false alarm. `INC-8` SEV1 in Post-Incident Review with draft PIR. |
| Stubs | `incident.api` (`IncidentQueryService`, `IncidentAccess`, `SeverityService`, `IncidentLifecycleService` with switchable failure), `context.api`, `timeline.api` (entries incl. pinned + back-dated + manual), `people.api`, `actions.api`, `catalog.api`, `admin.api` (`Directory`, `OrgSettingsQuery`, `AccessPolicy`). |
| SPI fakes | `FakePirDocExporter` per `DocTarget` (records calls, can fail), `FakePirReminderSender` (records sends), `FakePirNarrativeDrafter`. |
| Clock | Injectable `Clock` fixed per test; scheduler triggered manually. |
| Large data | PIR with 50 sections × 200 KB Markdown; timeline with 5,000 entries; archive with 100,000 entries per org (NFR-05). |

---

## 2. Test cases

### 2.1 Generation and pre-fill (GEN)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-GEN-001 | Generate PIR for Resolved incident with default template | INC-1 Resolved, no PIR; RAVI Responder | `POST /incidents/INC-1/pir` `{}` | 201/200 with `PirView`; `status=DRAFT`; `templateId=T_DEFAULT`, `templateVersion=1`; 9 sections in template order; `PirCreated` published; `AuditEvent(CREATED)` | API | AC1, §3.3, FR-DOC-05 |
| TC-PIR-GEN-002 | Generate with explicit template | Template `T_SEC` v3 exists, not archived | `POST …/pir` `{templateId: T_SEC}` | Sections match `T_SEC` v3; `templateVersion=3` | API | §4.1 generate, AC1 |
| TC-PIR-GEN-003 | Generation moves incident to Post-Incident Review | INC-1 Resolved | Generate | `IncidentLifecycleService.startReview(INC-1)` called exactly once in the same unit of work | Integration | AC4, OQ-1, §4 |
| TC-PIR-GEN-004 | SUMMARY pre-fill | INC-1 with title, type, SEV1, declared/resolved, current-state summary | Generate | SUMMARY Markdown contains title, type, severity, declared and resolved times, last current-state summary | Integration | §3.4, AC3 |
| TC-PIR-GEN-005 | IMPACT pre-fill | Impact summary set; services S1, S2; customers/regions set | Generate | IMPACT contains impact summary, affected customers/regions, service names "Checkout", "Payments" from `catalog.api` (not ids) | Integration | AC3, §3.4 |
| TC-PIR-GEN-006 | TIMELINE pre-fill includes pinned, manual, back-dated in time order | Timeline: auto entries, pinned Slack msg, manual entry, back-dated entry earlier than first auto entry | Generate | Every entry present once; ordered by entry timestamp ascending (back-dated first) | Integration | AC3, FR-DOC-02 |
| TC-PIR-GEN-007 | PARTICIPANTS pre-fill | 4 participants, IC handover RAVI→RHEA, one left | Generate | Every participant listed with all roles held and joined/left times | Integration | AC3, §3.4 |
| TC-PIR-GEN-008 | METRICS pre-fill equals timeline values | `KeyTimestampQueries.get` returns TTA=4m, TTM=30m, TTR=2h | Generate | METRICS shows detected/declared/acknowledged/mitigated/resolved and TTA/TTM/TTR equal to stub values; `PirView.metrics` equal | Integration | AC3, FR-DOC-04 |
| TC-PIR-GEN-009 | FOLLOW_UP_ACTIONS pre-fill | 3 follow-ups (one Jira-linked) | Generate | Each action with title, owner, priority, due, status, tracker link | Integration | AC3, §3.4 |
| TC-PIR-GEN-010 | FREE_TEXT uses defaultBody | Template FREE_TEXT "What went well" with `defaultBody` | Generate | Section `markdown` = `defaultBody`; `prefilledAt` set; `editedSincePrefill=false` | Unit | §3.4 |
| TC-PIR-GEN-011 | CONTRIBUTING_FACTORS section renders factor list | [v1] PIR with 2 factors | GET PIR | Section renders both factors with tags | Integration | §3.4 [v1] |
| TC-PIR-GEN-012 | Default owner = IC | INC-1 IC is RAVI | Generate | `ownerId=RAVI` (from `RoleAssignmentService.holderOf(INC-1,"IC")`) | Integration | §3.1 ownerId |
| TC-PIR-GEN-013 | Auto-create on Resolved | [v1] SEV1 policy `autoCreate=true` | Consume `IncidentStateChanged(to=RESOLVED)` for INC-9 | PIR created in DRAFT with actor `SystemActor("pir")`; `startReview` called; `PirCreated.actor` is SystemActor | Integration | §6, [v1] |
| TC-PIR-GEN-014 | Auto-create uses policy template | [v1] SEV1 policy `templateId=T_SEC` | Resolve SEV1 incident | PIR uses `T_SEC` latest version | Integration | §3.1 PirPolicy |
| TC-PIR-GEN-015 | Optional PIR for non-required severity | INC-2 SEV3 Resolved (`pirRequired=false`) | RHEA generates | 200; DRAFT; incident moves to Post-Incident Review | API | §3.8, C5 |
| TC-PIR-GEN-016 | Generate when already in Post-Incident Review without PIR | Incident in PIR state, no PIR row (e.g. after rebuild) | Generate | 200; DRAFT created; `startReview` not called again or is idempotent | Integration | Inv. 1 |
| TC-PIR-GEN-017 | Seeded default template | New org created | `GET /pir/templates` | One template `isDefault=true` with sections Summary, Impact, Timeline, Metrics, Participants, Contributing factors, What went well, What went wrong, Follow-up actions; cause sections have blameless `guidance` | Integration | §3.4, FR-DOC-11 |
| TC-PIR-GEN-018 | Seatless paged participant can generate | PAT paged into INC-1, no seat | PAT generates | 200 (acts as R) | API | §7, FR-ADM-06 |
| TC-PIR-GEN-019 | Create follow-up from PIR editor | PIR DRAFT | "Add follow-up action" | `ActionService.createFollowUp` called; action not stored by pir; list shows it via `actions.api` | Integration | §3.4 |
| TC-PIR-GEN-020 | FOLLOW_UP_ACTIONS shows live status in app | Action status changes after generation | GET PIR in app | Live status from `actions.api` shown; stored snapshot unchanged | Integration | §3.4 exception |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-GEN-101 | Second generate returns 409 | PIR exists for INC-1 | `POST …/pir` | 409 `ApiError`; no second PIR; no `PirCreated` | API | AC1, Inv. 1 |
| TC-PIR-GEN-102 | Generate on Investigating incident | INC-3 Investigating | Generate | 409; `startReview` not called; no events | API | AC2, Inv. 1 |
| TC-PIR-GEN-103 | Generate on Declared / Mitigated / Detected | Each state | Generate | 409 for each | API | AC2 |
| TC-PIR-GEN-104 | Generate on Declined incident | INC-6 | Generate | 409 | API | Inv. 1 |
| TC-PIR-GEN-105 | Generate after Close without PIR | INC-5 | Generate | 409; no PIR row | API | AC25, Inv. 10, C5 |
| TC-PIR-GEN-106 | Viewer cannot generate | VIC | Generate on INC-1 | 403 | API | §7 roles |
| TC-PIR-GEN-107 | Non-member generate on restricted incident | NORA, INC-4 | Generate | 404 (no existence leak) | API | Inv. 5, AC12 |
| TC-PIR-GEN-108 | Unknown templateId | — | `{templateId: random}` | 404 (or 400); no PIR | API | §4.1 |
| TC-PIR-GEN-109 | Archived template | `T_OLD.archived=true` | `{templateId: T_OLD}` | Rejected (409/400); Assumption: archived templates cannot be used for new PIRs | API | §3.1 PirTemplate, Gap G-07 |
| TC-PIR-GEN-110 | Template of another org | ORG_B template id | Generate in ORG_A | 404 | API | Tenancy |
| TC-PIR-GEN-111 | Unknown incident | Random incident id | Generate | 404 | API | §7 |
| TC-PIR-GEN-112 | Auto-create disabled | SEV3 policy `autoCreate=false` | Resolve SEV3 incident | No PIR; no `PirCreated`; `startReview` not called | Integration | §3.1 defaults, §6 |
| TC-PIR-GEN-113 | `startReview` refuses | Stub throws `ConflictException` | Generate | 409; PIR not persisted; no `PirCreated` (transactional) | Integration | AC4 |
| TC-PIR-GEN-114 | Pre-fill source unavailable | `context.api` throws | Generate | Assumption: generation fails atomically (5xx/409) or section left empty with marker; must not persist partial PIR silently | Integration | Gap G-12 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-GEN-201 | Concurrent generate | Two requests for INC-1 at the same time | Parallel POST | Exactly one 200, one 409; unique constraint on `incidentId`; one `PirCreated` | Integration | Inv. 1 |
| TC-PIR-GEN-202 | Auto-create races manual generate | Resolve event and user POST concurrently | Both | One PIR; loser gets 409 / consumer no-ops | Integration | Inv. 1, §6 |
| TC-PIR-GEN-203 | Redelivered Resolved event | Same `eventId` delivered twice | Consume twice | One PIR, one `PirCreated`, one `PendingPir` | Contract | common DomainEvent.eventId |
| TC-PIR-GEN-204 | Empty timeline / no participants / no actions | Stubs return empty lists | Generate | Sections present with empty-state text; no failure | Integration | AC3 |
| TC-PIR-GEN-205 | Template section with empty `defaultBody` | FREE_TEXT, `defaultBody=""` | Generate | Section `markdown=""`; section still present | Unit | Inv. 2 |
| TC-PIR-GEN-206 | Large timeline | 5,000 timeline entries | Generate | All entries rendered in order; completes within NFR budget | Integration | AC3, NFR-05 |
| TC-PIR-GEN-207 | Markdown injection in pre-fill | Incident title `# x <script>` and pipe chars | Generate | Stored as escaped CommonMark; rendered preview sanitized (no script) | Unit | NFR-06 |
| TC-PIR-GEN-208 | No IC holder | `holderOf` returns empty | Generate | Assumption: `ownerId` falls back to generating user (or `createdBy`); never null | Integration | Gap G-09 |
| TC-PIR-GEN-209 | False-alarm SEV1 resolved | [v1] INC-7 `falseAlarm=true`, `pirRequired` event flag false | Consume Resolved | Assumption: no auto-create and no `PendingPir` (L4 via `IncidentStateChanged.pirRequired=false`) | Integration | L4, Gap G-05 |
| TC-PIR-GEN-210 | Service deleted in catalog | One affected service id unknown to catalog | Generate | Name falls back to id/"unknown service"; no failure | Integration | §3.4 |
| TC-PIR-GEN-211 | Timeline entries with identical timestamp | 2 entries same instant | Generate | Stable order (e.g. by entry id); both present | Unit | AC3 |
| TC-PIR-GEN-212 | Generate from Post-Incident Review after re-open + re-resolve | INC-8 re-opened then resolved again, PIR exists | Generate | 409 (one PIR per incident) | API | Inv. 1, L1 |

### 2.2 Templates (TPL)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-TPL-001 | Admin creates template | ADA | `POST /pir/templates` with name and sections (`key`, `title`, `kind`, `guidance`, `causeField`, `defaultBody`) | 201; `version=1`; `archived=false`; `AuditEvent(CREATED)` | API | FR-ADM-01, §3.1 |
| TC-PIR-TPL-002 | Update creates new version | `T_SEC` v1 | `PUT /pir/templates/T_SEC` | `version=2`; v1 retained for PIRs using it | API | §4.1 PirTemplateService |
| TC-PIR-TPL-003 | Template edit does not change existing PIRs | PIR generated from `T_SEC` v1 | Update template (rename section, change defaultBody, add section) | Existing PIR sections, keys, titles and `templateVersion=1` unchanged | Integration | AC6, §3.1 |
| TC-PIR-TPL-004 | Set default | `T_SEC` non-default | setDefault(T_SEC) | `T_SEC.isDefault=true`; previous default false; next generate without templateId uses `T_SEC` | Integration | §4.1 |
| TC-PIR-TPL-005 | Archive via DELETE | ADA | `DELETE /pir/templates/T_SEC` | `archived=true`; not offered in picker; existing PIRs unaffected | API | §7 "DELETE archives" |
| TC-PIR-TPL-006 | Responder can list/get | RHEA | `GET /pir/templates`, `GET /pir/templates/{tid}` | 200 | API | §7 |
| TC-PIR-TPL-007 | All SectionKinds accepted | — | Template with one section of each `SectionKind` | 201; each pre-fills from its source on generate | Integration | §3.4 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-TPL-101 | Responder cannot create/update/delete | RHEA | POST, PUT, DELETE | 403 each | API | §7 |
| TC-PIR-TPL-102 | Viewer cannot read templates | VIC | GET | 403 (GET is R) | API | §7 |
| TC-PIR-TPL-103 | Duplicate section keys | — | Two sections `key=summary` | 400 `ValidationException`; `details[]` names key | API | Inv. 2 |
| TC-PIR-TPL-104 | Unknown `kind` | — | `kind=FOO` | 400 | API | §3.4 |
| TC-PIR-TPL-105 | Missing name / empty section list | — | `name=""` or `sections=[]` | Assumption: 400 | API | Gap G-07 |
| TC-PIR-TPL-106 | Cross-org template access | ORG_B template id | GET/PUT in ORG_A | 404 | API | Tenancy |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-TPL-201 | Archive the default template | `T_DEFAULT` default | DELETE `T_DEFAULT` | Assumption: rejected (409) unless another default set; org must always have a default | API | Gap G-07 |
| TC-PIR-TPL-202 | Concurrent template updates | Two admins PUT v1 | Parallel | Versions are sequential (v2, v3) or second gets 409; no lost update | Integration | §4.1 |
| TC-PIR-TPL-203 | Policy refers to archived template | SEV1 policy `templateId=T_SEC`, T_SEC archived | Auto-create | Assumption: falls back to org default template | Integration | Gap G-07 |
| TC-PIR-TPL-204 | Unicode and long titles | Section title 200 chars, emoji | Create | Stored and rendered unchanged | API | §3.1 |

### 2.3 PIR policy (POL) [v1]

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-POL-001 | Default policies | New org | `GET /pir/policies` | SEV1/SEV2 (`pirRequired`): `autoCreate=true`, `dueBusinessDays=5`; SEV3/SEV4: `autoCreate=false`, `dueBusinessDays=null`; `reminderBusinessDaysBefore=1` | Integration | §3.1 PirPolicy [v1] |
| TC-PIR-POL-002 | Admin upserts policy | ADA | `PUT /pir/policies` SEV2 `dueBusinessDays=3`, `reviewRequired=true` | 200; persisted; `AuditEvent` with before/after | API | FR-DOC-07, NFR-07 |
| TC-PIR-POL-003 | Policy does not store pirRequired | — | GET policies | No `pirRequired` field; value read from `SeverityService.list` | Contract | §3.1, C5 |
| TC-PIR-POL-004 | Responder can read policies | RHEA | GET | 200 | API | §7 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-POL-101 | Responder cannot write | RHEA | PUT | 403 | API | §7 |
| TC-PIR-POL-102 | Unknown severityKey | — | PUT `severityKey=SEV9` | 400/404 | API | §3.1 |
| TC-PIR-POL-103 | Negative due days / reminder days | — | `dueBusinessDays=-1` or `reminderBusinessDaysBefore=-1` | Assumption: 400 | API | Gap G-08 |
| TC-PIR-POL-104 | Viewer reads policies | VIC | GET | 403 | API | §7 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-POL-201 | `dueBusinessDays=0` | — | Resolve | Assumption: due at `resolvedAt`; DUE_SOON not sent (already due) | Unit | Gap G-08 |
| TC-PIR-POL-202 | `reminderBusinessDaysBefore ≥ dueBusinessDays` | due 1, reminder 2 | Resolve | Assumption: DUE_SOON sent once at first scheduler run, never twice | Unit | Gap G-08 |
| TC-PIR-POL-203 | Policy change after PIR creation | PIR exists with dueAt | Change `dueBusinessDays` | Assumption: existing `dueAt` unchanged (only severity change recomputes, §3.6) | Integration | Gap G-08 |
| TC-PIR-POL-204 | New severity added in incident | `SeverityDefinitionsChanged(CREATED)` | GET policies | Policy defaults applied per its `pirRequired` | Integration | incident §5, Gap G-08 |
| TC-PIR-POL-205 | `reviewRequired` toggled while PIR in DRAFT | SEV1 PIR DRAFT; set `reviewRequired=false` | Publish from DRAFT | Current policy evaluated at publish time: 200 (Assumption) | Integration | §3.3, Gap G-08 |

### 2.4 Section editing, refresh, revisions, tags, owner (EDIT)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-EDIT-001 | Save a section | DRAFT, section `summary` v1 | `PUT …/sections/summary` `{markdown}` `If-Match: 1` | 200; section `version=2`; `editedSincePrefill=true`; `PirSectionEdited(sectionVersion=2, editorId)`; `PirRevision(EDIT)`; `AuditEvent` before/after; response includes `blamelessWarnings` | API | §7, §3.1, NFR-07 |
| TC-PIR-EDIT-002 | Different sections never conflict | Users A and B | A saves `summary` If-Match 1; B saves `impact` If-Match 1 | Both 200 | API | AC7 |
| TC-PIR-EDIT-003 | Refresh un-edited section | `timeline` not edited; timeline gains entry | `POST …/sections/timeline/refresh` `{force:false}` | 200; section re-rendered incl. new entry; `prefilledAt` updated | API | §3.4 |
| TC-PIR-EDIT-004 | Refresh edited section with force | `impact` edited | `{force:true}` | 200; text overwritten by pre-fill; `editedSincePrefill=false`; revision saved | API | AC5 |
| TC-PIR-EDIT-005 | Set tags | DRAFT, version 4 | `PUT …/pir/tags` `{tags:["DNS","  Network "]}` with version | 200; tags stored `["dns","network"]`; archive entry tags updated | API | Inv. 6, FR-DOC-10 |
| TC-PIR-EDIT-006 | Change owner | owner RAVI | `PUT …/pir/owner` `{userId: RHEA}` | 200; `ownerId=RHEA`; `PirOwnerChanged(fromOwner=RAVI,toOwner=RHEA)`; timeline entry; audit | API | §5 |
| TC-PIR-EDIT-007 | List revisions | 3 edits made | `GET …/pir/revisions` | Revisions with `revision`, `editedBy`, `editedAt`, `reason=EDIT`, section snapshots | API | §3.1 PirRevision, NFR-07 |
| TC-PIR-EDIT-008 | Re-open prompt "Refresh from timeline" | INC-8 re-opened (L1), new timeline entries | Trigger "Refresh from timeline" | TIMELINE, METRICS, PARTICIPANTS, FOLLOW_UP_ACTIONS re-pulled where not edited; edited sections untouched; status unchanged | Integration | §6, L1, OQ-3 |
| TC-PIR-EDIT-009 | Metrics stale flag | PIR DRAFT | Consume `KeyTimestampsUpdated` | METRICS marked stale; "Refresh" offered; text unchanged until refresh | Integration | §6 |
| TC-PIR-EDIT-010 | Seatless paged participant edits | PAT paged into INC-1 | PUT section | 200 | API | FR-ADM-06 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-EDIT-101 | Stale If-Match | Section v2 | Save with `If-Match: 1` | 409 `ApiError`; no change; no event | API | AC7 |
| TC-PIR-EDIT-102 | Same-version race | A and B both If-Match 1 on `summary` | A then B | A 200; B 409 | API | AC7 |
| TC-PIR-EDIT-103 | Missing If-Match | — | PUT without header | Assumption: 428 or 400; never blind overwrite | API | Gap G-11 |
| TC-PIR-EDIT-104 | Unknown section key | — | `PUT …/sections/nope` | 404 | API | Inv. 2 |
| TC-PIR-EDIT-105 | Refresh edited without force | `impact` edited | `{force:false}` | 409; text unchanged | API | AC5 |
| TC-PIR-EDIT-106 | Viewer cannot edit | VIC | PUT section | 404 on draft; 403 on published | API | §7, AC12 |
| TC-PIR-EDIT-107 | Edit published PIR via section PUT | PUBLISHED | PUT section | 409; must use amendments | API | §3.3, AC11 |
| TC-PIR-EDIT-108 | Invalid tag | — | tags `[""]`, 41-char tag, whitespace-only | 400 `ValidationException` naming tag | API | Inv. 6 |
| TC-PIR-EDIT-109 | Stale PIR version for tags/owner | version 4 current | PUT tags/owner with version 3 | 409 | API | §3.1 version |
| TC-PIR-EDIT-110 | Owner from another org | — | `userId` of ORG_B user | 400/404 | API | Tenancy |
| TC-PIR-EDIT-111 | Refresh FREE_TEXT | — | refresh `what-went-well` | Assumption: re-applies `defaultBody`, needs force if edited | API | Gap G-12 |
| TC-PIR-EDIT-112 | Non-member edits restricted PIR | NORA, INC-4 | PUT section | 404 | API | Inv. 5 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-EDIT-201 | Empty markdown | — | `{markdown:""}` | 200; section emptied; still present | API | Inv. 2 |
| TC-PIR-EDIT-202 | Large section | 200 KB Markdown | Save | 200 or documented 413/400 limit | API | Gap G-11 |
| TC-PIR-EDIT-203 | Unicode/RTL/emoji text | — | Save | Round-trips byte-exact | API | §3.1 |
| TC-PIR-EDIT-204 | Duplicate tags after normalisation | `["DNS","dns"," Dns "]` | PUT tags | Stored once `["dns"]` | Unit | Inv. 6 |
| TC-PIR-EDIT-205 | Tag of exactly 1 and 40 chars | — | PUT tags | 200 | Unit | Inv. 6 |
| TC-PIR-EDIT-206 | Owner set to same owner | owner RAVI | PUT owner RAVI | Assumption: no-op; no `PirOwnerChanged` | API | Gap G-11 |
| TC-PIR-EDIT-207 | KeyTimestampsUpdated after publish | PUBLISHED | Consume event | Ignored; METRICS not marked stale | Integration | §6 |
| TC-PIR-EDIT-208 | Redelivered KeyTimestampsUpdated | Same eventId twice | Consume | Idempotent: single stale flag; no extra events | Contract | §6 |
| TC-PIR-EDIT-209 | Refresh races a save | Refresh while another user saves | Parallel | One wins by section version; the other gets 409; no silent loss | Integration | §3.4 |
| TC-PIR-EDIT-210 | Owner deactivated | `UserDeactivated(owner)` | Consume | Assumption: owner kept; flagged in UI; reminders still attempted | Integration | Gap G-09 |
| TC-PIR-EDIT-211 | Edit while IN_REVIEW | [v1] IN_REVIEW | Save section | Spec silent; Assumption: allowed and status stays IN_REVIEW, or 409 — must be decided | API | Gap G-03 |
| TC-PIR-EDIT-212 | Tag names case/unicode | `["Ünïcode","DNS"]` | PUT tags | Lower-cased with locale-independent rule (`ünïcode`, `dns`) | Unit | Inv. 6 |

### 2.5 Co-editing with section locks (LOCK) [v1]

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-LOCK-001 | Take a lock | `summary` unlocked | A `POST …/sections/summary/lock` | 200 `SectionLock(lockedBy=A, lockedAt)`; `PirSectionLocked(userId=A)` pushed | API | §3.10, G3 |
| TC-PIR-LOCK-002 | Heartbeat renews | A holds lock at t0 | A POST lock at t0+4m | Lock expiry extended to t0+9m | Integration | §3.10, §4.1 lockSection |
| TC-PIR-LOCK-003 | Save refreshes lock | A holds lock | A saves | 200; expiry refreshed; `PirSectionEdited` pushed | Integration | §3.10 |
| TC-PIR-LOCK-004 | Leave releases lock | A holds lock | A `DELETE …/lock` | 200; `PirSectionUnlocked(userId=A)` | API | §3.10 |
| TC-PIR-LOCK-005 | Owner takes over expired lock | A lock idle >5 min | Owner `DELETE …/lock?takeOver=true` then POST lock | Lock moves to owner; Unlocked + Locked events | API | §3.10 |
| TC-PIR-LOCK-006 | Admin takes over stale lock | A lock idle | ADA takeOver | 200 | API | §3.10 |
| TC-PIR-LOCK-007 | Other section editable while locked | A locks `summary` | B locks/saves `impact` | 200 | API | AC27 |
| TC-PIR-LOCK-008 | Lock auto-expiry | A locks, no activity 5 min | B POST lock at 5m+1s | 200 for B | Integration | §3.10 |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-LOCK-101 | Save while another holds lock | A holds `summary` | B PUT with correct If-Match | 409; A's text unchanged | API | AC27 |
| TC-PIR-LOCK-102 | Take lock held by other | A holds lock (fresh) | B POST lock | 409 naming holder | API | §7 |
| TC-PIR-LOCK-103 | Non-owner takeover | A holds stale lock | RHEA (not owner/Admin) `takeOver=true` | 403 | API | §3.10 |
| TC-PIR-LOCK-104 | Viewer locks | VIC | POST lock | 403/404 | API | §7 |
| TC-PIR-LOCK-105 | Lock on published PIR | PUBLISHED | POST lock | Assumption: 409 | API | Gap G-03 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-LOCK-201 | Lock at exactly 5:00 | A last activity t0 | B POST lock at t0+5m00s | Boundary documented (Assumption: expired at ≥ 5 min) | Unit | §3.10 |
| TC-PIR-LOCK-202 | Simultaneous lock requests | Unlocked | A and B POST at once | Exactly one 200, one 409 | Integration | §3.10 |
| TC-PIR-LOCK-203 | Owner takeover of fresh lock | A lock active 1 min | Owner takeOver | Spec says "expired or stale"; Assumption: 409 when fresh | API | Gap G-04 |
| TC-PIR-LOCK-204 | If-Match still guards with lock | A holds lock, saves stale version | PUT | 409 | API | §3.10 final guard |
| TC-PIR-LOCK-205 | Holder's lock expired and another saved | A idle 6 min; B locks and saves | A saves | 409 | Integration | §3.10 |
| TC-PIR-LOCK-206 | DELETE by non-holder without takeOver | A holds | B DELETE | 403/409; lock kept | API | §3.10 |
| TC-PIR-LOCK-207 | 50 editors on 50 sections | Large PIR | Each locks and saves own section | No conflicts; all 200 | Integration | NFR-05 |
| TC-PIR-LOCK-208 | Save without holding any lock (no one holds it) | [v1] unlocked section | PUT with valid If-Match | Spec silent; Assumption: 200 (lock is soft, If-Match is guard) | API | Gap G-04 |

### 2.6 Review / approval workflow (WF) [v1]

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-WF-001 | Submit for review | DRAFT, owner RAVI | RAVI `POST …/pir/review` `{reviewerIds:[RON,RHEA]}` with version | 200; `status=IN_REVIEW`; reviewers PENDING; `PirSubmittedForReview(reviewerIds)` (timeline visible); `PirStatusChanged(DRAFT→IN_REVIEW)` (not timeline) | API | §3.3, FR-DOC-06 |
| TC-PIR-WF-002 | Responder editor (non-owner) submits | RHEA editor | Submit | 200 | API | §3.3 "Owner or Responder editor" |
| TC-PIR-WF-003 | Partial approval stays IN_REVIEW | 2 reviewers | RON `POST …/review/decision` `{decision:APPROVED, note}` | 200; RON APPROVED with `decidedAt`; status IN_REVIEW; `PirReviewRecorded` | API | §3.3 |
| TC-PIR-WF-004 | Last approval moves to APPROVED | RON approved | RHEA approves | `status=APPROVED`; `PirStatusChanged(IN_REVIEW→APPROVED)` | API | §3.3, AC8 |
| TC-PIR-WF-005 | Changes requested returns to DRAFT and resets | RON APPROVED | RHEA `CHANGES_REQUESTED` with note | `status=DRAFT`; RHEA CHANGES_REQUESTED kept with note; RON reset to PENDING | API | AC9, §3.3 |
| TC-PIR-WF-006 | Owner withdraws | IN_REVIEW | RAVI `POST …/review/withdraw` | `status=DRAFT`; `PirStatusChanged` | API | §3.3 |
| TC-PIR-WF-007 | Edit after approval returns to DRAFT | APPROVED | Save a section | 200; `status=DRAFT`; `PirStatusChanged(APPROVED→DRAFT)` | API | §3.3 |
| TC-PIR-WF-008 | Re-submit after changes | DRAFT after CHANGES_REQUESTED | Submit again | IN_REVIEW; all decisions PENDING | API | §3.3 |
| TC-PIR-WF-009 | Owner is one of several reviewers | Reviewers [RAVI(owner), RON] | Submit | 200 | Unit | Inv. 8 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-WF-101 | Submit with no reviewers | DRAFT | `{reviewerIds:[]}` | 400/409; status DRAFT | API | Inv. 8 |
| TC-PIR-WF-102 | Owner as only reviewer | DRAFT, owner RAVI | `{reviewerIds:[RAVI]}` | 400/409 with message; status DRAFT | API | Inv. 8 |
| TC-PIR-WF-103 | Unassigned user records decision | IN_REVIEW, reviewers [RON] | RHEA decision | 403 | API | §7 "assigned reviewer" |
| TC-PIR-WF-104 | Decision when not IN_REVIEW | DRAFT | RON decision | 409 | API | §3.3 |
| TC-PIR-WF-105 | Non-owner withdraws | IN_REVIEW | RHEA withdraw | 403 | API | §7 "R (owner)" |
| TC-PIR-WF-106 | Submit from IN_REVIEW / APPROVED / PUBLISHED | each | Submit | 409 | API | §3.3 |
| TC-PIR-WF-107 | Viewer submits | VIC | Submit | 404 (draft) | API | AC12 |
| TC-PIR-WF-108 | Invalid decision value | IN_REVIEW | `{decision:"PENDING"}` or `"MAYBE"` | 400 | API | §3.1 PirReviewer |
| TC-PIR-WF-109 | Stale version on submit | version moved | Submit with old version | 409 | API | §3.1 version |
| TC-PIR-WF-110 | Reviewer from other org / unknown user | — | reviewerIds [ORG_B user] | 400/404 | API | Tenancy |
| TC-PIR-WF-111 | Reviewer cannot view restricted incident | INC-4, NORA as reviewer | Submit | Assumption: 400 (reviewer must pass `canView`) | API | Inv. 5, Gap G-03 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-WF-201 | Duplicate reviewer ids | — | `[RON,RON]` | De-duplicated to one reviewer (Assumption) | Unit | Inv. 8 |
| TC-PIR-WF-202 | Reviewer changes own decision | RON APPROVED, 2 reviewers | RON CHANGES_REQUESTED | DRAFT; others reset | Unit | §3.3 |
| TC-PIR-WF-203 | Concurrent last approval and changes requested | 2 pending reviewers decide at once | Parallel | Serialised by PIR version: final state either APPROVED then DRAFT, never APPROVED with a CHANGES_REQUESTED decision | Integration | §3.1 version |
| TC-PIR-WF-204 | Decision note empty / long | — | note `""`; note 10 KB | Accepted (note optional, Assumption) | API | §3.1 |
| TC-PIR-WF-205 | Reviewer deactivated while pending | `UserDeactivated(RON)` | — | Spec silent; Assumption: PIR stays IN_REVIEW; owner can withdraw and resubmit | Integration | Gap G-03 |
| TC-PIR-WF-206 | Re-open incident while IN_REVIEW | INC-8 IN_REVIEW, re-opened (L1) | Consume `IncidentStateChanged(reopened)` | PIR keeps status and draft | Integration | L1, §6 |

### 2.7 Publish, close incident, amendments (PUB)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-PUB-001 | Publish DRAFT (MVP, reviewRequired=false) | INC-1 PIR DRAFT, owner RAVI | `POST …/pir/publish` `If-Match: <version>` | 200; `status=PUBLISHED`; `publishedAt`, `publishedBy=RAVI`; `IncidentLifecycleService.close(INC-1)` called; `PirPublished` (timeline visible); `PirStatusChanged`; `AuditEvent` | API | AC10, §3.3 |
| TC-PIR-PUB-002 | Publish APPROVED | [v1] reviewRequired=true, APPROVED | Publish | 200; PUBLISHED; incident Closed | API | AC8 [v1] |
| TC-PIR-PUB-003 | Admin publishes on behalf | ADA not owner | Publish | 200 | API | §3.3 "Owner or Admin" |
| TC-PIR-PUB-004 | Publish optional PIR closes non-required incident | INC-2 SEV3 PIR | Publish | Incident Closed | Integration | §3.8 |
| TC-PIR-PUB-005 | PirPublished payload | SEV1, services S1,S2, tags, factor tags, dueAt | Publish | Event carries `pirId`, `severityKey=SEV1`, `serviceIds`, `tags`, `factorTags`, `dueAt`, `publishedAt`, `withinDue` | Contract | §5, A-3 |
| TC-PIR-PUB-006 | Amend published PIR | PUBLISHED | `POST …/pir/amendments` `{sectionKey, markdown, reason}` | 200; section updated; `PirRevision(reason=AMENDMENT)`; `PirAmended(sectionKey, reason)`; audit before/after; status PUBLISHED; `IncidentLifecycleService` not called | API | AC11, §3.3 |
| TC-PIR-PUB-007 | Archive reflects publish | PIR published | Search as Viewer | Hit shows `pirStatus=PUBLISHED`, state Closed; published PIR text searchable | Integration | §3.7 |
| TC-PIR-PUB-008 | Publish with blameless warnings open | [v1] cause field contains "Ana López" | Publish | 200 (warnings do not block) | API | Inv. 4, AC13, D6 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-PUB-101 | Publish DRAFT when review required | [v1] SEV1 `reviewRequired=true`, DRAFT | Publish | 409; status DRAFT; no events; incident not closed | API | AC8 |
| TC-PIR-PUB-102 | Publish IN_REVIEW | [v1] | Publish | 409 | API | §3.3 |
| TC-PIR-PUB-103 | Incident refuses close | `close` throws `ConflictException` | Publish | 409; PIR stays DRAFT; `publishedAt` null; no `PirPublished` (rollback) | Integration | AC10 |
| TC-PIR-PUB-104 | Non-owner Responder publishes | RHEA not owner | Publish | 403 | API | §7 |
| TC-PIR-PUB-105 | Viewer publishes | VIC | Publish | 404 (draft) | API | AC12 |
| TC-PIR-PUB-106 | Stale If-Match | version moved | Publish with old version | 409 | API | §7 |
| TC-PIR-PUB-107 | Publish already published | PUBLISHED | Publish | 409; `publishedAt` unchanged | API | Inv. 3, §3.3 terminal |
| TC-PIR-PUB-108 | Amend non-published PIR | DRAFT | POST amendments | Assumption: 409 (use section PUT) | API | §3.3 |
| TC-PIR-PUB-109 | Amend by non-owner Responder | RHEA | POST amendments | 403 | API | §7 |
| TC-PIR-PUB-110 | Amend without reason / unknown section | — | `reason=""`; `sectionKey=nope` | 400 / 404 | API | §4.1 amend |
| TC-PIR-PUB-111 | Withdraw/submit/edit after publish | PUBLISHED | withdraw, review, PUT section | 409 each (terminal) | API | §3.3 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-PUB-201 | Double-click publish | Two identical publish requests | Parallel | One 200; other 409; one `PirPublished`; `close` called once | Integration | Inv. 3 |
| TC-PIR-PUB-202 | `publishedAt` never cleared | PUBLISHED | Amend ×3 | `publishedAt`, `publishedBy` unchanged | Unit | Inv. 3 |
| TC-PIR-PUB-203 | Publish while incident re-opened | INC-8 re-opened to Investigating, PIR DRAFT | Publish | `close` refuses (not in PIR state) → 409; PIR unchanged | Integration | L1, AC10 |
| TC-PIR-PUB-204 | Publish with no dueAt | SEV3 optional PIR, no due period | Publish | `PirPublished.dueAt=null`, `withinDue=null` | Contract | §5 `withinDue?` |
| TC-PIR-PUB-205 | Integrations down at publish | All SPI fakes failing | Publish | 200; incident closed; exports/reminders unaffected publish | Integration | NFR-02 |
| TC-PIR-PUB-206 | Concurrent amendments same section | Two owners amend | Parallel | Both stored as sequential revisions or second 409; never lost | Integration | NFR-07 |
| TC-PIR-PUB-207 | Severity changed after publish | `IncidentSeverityChanged` after publish | Consume | Assumption: ignored for PIR (incident Closed is read-only, incident inv. 3); archive unchanged | Integration | §6 |
| TC-PIR-PUB-208 | Amend a cause field with a name | [v1] PUBLISHED | Amend with "Will Smith" | 200; warnings returned | API | §3.5, Inv. 4 |

### 2.8 Contributing factors and tag vocabulary (CF) [v1]

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-CF-001 | Add factor | DRAFT | `POST …/contributing-factors` `{description, tags:["config-change"]}` | 201 `ContributingFactorView` with `id`, `createdBy`, `createdAt`; `ContributingFactorsChanged(factorTags)` (not timeline); audit; warnings returned | API | FR-DOC-06 |
| TC-PIR-CF-002 | Update factor | Factor F1 | `PUT …/contributing-factors/F1` | 200; values updated; event + audit | API | §4.1 |
| TC-PIR-CF-003 | Remove factor | F1 | `DELETE …/F1` | 204/200; gone; `ContributingFactorsChanged` | API | §4.1 |
| TC-PIR-CF-004 | Factor tags in PirPublished | 2 factors tags `a`,`b` | Publish | `PirPublished.factorTags=["a","b"]` | Contract | FR-RPT-04 |
| TC-PIR-CF-005 | Org tag vocabulary list/create | — | `GET /pir/tags` (VIC); `POST /pir/tags` (RHEA) `{name:"Capacity"}` | GET 200; POST stores `capacity` | API | §3.1 PirTag, §7 |
| TC-PIR-CF-006 | Admin renames tag | tag `db` used by PIRs and factors | `PUT /pir/tags/db` `{to:"database"}` | Vocabulary renamed; PIR + factor tags updated; archive re-indexed | API | §7 Rename |
| TC-PIR-CF-007 | Admin merges tag into existing | `db` and `database` exist | Rename `db`→`database` | Merged; no duplicates on any PIR | API | §7 "Rename / merge" |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-CF-101 | Empty description | — | `description=""` | Assumption: 400 | API | Gap G-11 |
| TC-PIR-CF-102 | Invalid factor tag | — | 41-char tag | 400 | API | Inv. 6 |
| TC-PIR-CF-103 | Unknown factor id | — | PUT/DELETE random fid | 404 | API | §7 |
| TC-PIR-CF-104 | Viewer posts tag | VIC | POST /pir/tags | 403 | API | §7 |
| TC-PIR-CF-105 | Responder renames tag | RHEA | PUT /pir/tags/x | 403 | API | §7 |
| TC-PIR-CF-106 | Factor change on published PIR | PUBLISHED | POST factor | Assumption: 409 (amend only via sections) | API | Gap G-03 |
| TC-PIR-CF-107 | Duplicate tag create | `capacity` exists | POST `Capacity` | 409 or idempotent 200 (Assumption) | API | Inv. 6 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-CF-201 | Free tag not yet in vocabulary | — | Factor tag `new-tag` | Assumption: auto-added to `PirTag` vocabulary | Integration | Gap G-10 |
| TC-PIR-CF-202 | Rename to invalid name | — | rename to `"  "` | 400 | API | Inv. 6 |
| TC-PIR-CF-203 | Many factors | 100 factors | GET PIR | All returned in insertion order | Integration | §3.1 |
| TC-PIR-CF-204 | Factor description always a cause field | Description "Mark Chen pushed config" | Add | Warning returned regardless of section settings | Unit | §3.1, §3.5 |
| TC-PIR-CF-205 | Tag rename affects published PIRs | Published PIR with tag `db` | Rename | Assumption: published PIR tags updated (not an amendment); no new `PirPublished` | Integration | Gap G-10 |

### 2.9 Blameless nudges (BL) [v1]

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-BL-001 | Full name in contributing factor | Active user "Will Smith" | Add factor "Will Smith restarted the DB" | Response `BlamelessWarning(fieldRef=factor F, matchedText="Will Smith", offset=0, userId=WILL)` | API | AC13, §3.5 |
| TC-PIR-BL-002 | Publish still succeeds | TC-BL-001 state | Publish | 200 | API | AC13, Inv. 4, D6 |
| TC-PIR-BL-003 | Full name in cause section | Section `causeField=true` | Save "…by Mark Chen…" | Warning with correct offset | API | §3.5 |
| TC-PIR-BL-004 | @mention warns | — | Cause text "@ana.lopez forgot" (mention token of org user) | Warning with `userId=ANA` | Unit | AC23, G5 |
| TC-PIR-BL-005 | Display name match | Display "Ana López" | Text "Ana López" | Warning | Unit | §3.5 |
| TC-PIR-BL-006 | First+last name match | First "Ana", last "López", display "AL" | Text "Ana López" | Warning | Unit | §3.5 |
| TC-PIR-BL-007 | Case-insensitive | — | "WILL SMITH" | Warning | Unit | §3.5 |
| TC-PIR-BL-008 | Accent-insensitive | — | "Ana Lopez" | Warning for Ana López | Unit | §3.5 |
| TC-PIR-BL-009 | Check endpoint | Names in 2 fields | `GET …/pir/blameless-check` | 200 list of all warnings across cause sections and factors | API | §4.1 BlamelessCheck |
| TC-PIR-BL-010 | Name cache refresh on UserCreated/Updated | New user "Zed Q" created | Consume `UserCreated`; save "Zed Q" | Warning | Integration | §6 |
| TC-PIR-BL-011 | Guidance shown | Default template | Open cause section | Template `guidance` (blameless text) displayed | E2E/UI | FR-DOC-11 |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-BL-101 | First name alone | "Will" is a user's first name | "We will retry; Will said ok" | No warning | Unit | AC23, G5 |
| TC-PIR-BL-102 | Name in non-cause section | Section `causeField=false` (e.g. Timeline) | "Will Smith joined" | No warning | API | AC14 |
| TC-PIR-BL-103 | Deactivated user | "Dee Gone" deactivated (`UserDeactivated` consumed) | Text "Dee Gone" | No warning | Integration | §3.5 "active org user" |
| TC-PIR-BL-104 | Other org's user | "Bob Stone" in ORG_B | ORG_A text "Bob Stone" | No warning | Unit | Tenancy |
| TC-PIR-BL-105 | Partial word | User "Mark Chen" | "Mark Chenoweth" / "BenMark Chen" | No warning (whole-word) | Unit | §3.5 |
| TC-PIR-BL-106 | Last name alone | — | "Smith's change" | No warning | Unit | G5 |
| TC-PIR-BL-107 | Viewer calls check | VIC | GET blameless-check | 403/404 | API | §7 |
| TC-PIR-BL-108 | Warnings never stored as blockers | Warnings exist | Submit, approve, publish | All transitions succeed | Integration | Inv. 4 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-BL-201 | Common-word full name | User "Will Mark" | "we will mark it done" | Warning (whole-word, case-insensitive full-name match) — documents known false positive | Unit | §3.5, Gap G-06 |
| TC-PIR-BL-202 | Name across line break / multiple spaces | — | "Will\nSmith", "Will  Smith" | Assumption: whitespace-normalised match → warning | Unit | Gap G-06 |
| TC-PIR-BL-203 | Apostrophe/hyphen names | "Jo O'Neil" | "jo o'neil" / "Jo O’Neil" (curly) | Warning for both (Assumption on quote normalisation) | Unit | Gap G-06 |
| TC-PIR-BL-204 | Name inside Markdown | — | "**Will Smith**", "[Will Smith](url)", code block | Warning for bold/link; code block Assumption: still matched | Unit | §3.5 |
| TC-PIR-BL-205 | Multiple occurrences | — | Name twice | Two warnings with distinct offsets | Unit | §3.5 |
| TC-PIR-BL-206 | Offset with unicode before match | Emoji / accented chars before name | Save | Offset computed in documented unit (UTF-16 or code points) consistent with UI highlight | Unit | §3.5 |
| TC-PIR-BL-207 | Two users with same full name | 2 "Will Smith" | Text | Warning(s) list both userIds or one per user (Assumption) | Unit | Gap G-06 |
| TC-PIR-BL-208 | Possessive | — | "Will Smith's deploy" | Warning | Unit | §3.5 |
| TC-PIR-BL-209 | 5,000-user directory, 200 KB text | NFR-05 scale | Save | Check completes < 200 ms (Assumption target) and returns all matches | NFR | NFR-05 |
| TC-PIR-BL-210 | Name cache stale on Directory update | `UserUpdated` rename "Will Smith"→"Will Jones" | Save "Will Smith" | No warning; "Will Jones" warns | Integration | §6 |
| TC-PIR-BL-211 | Empty cause field | — | `""` | Empty warning list | Unit | §3.5 |

### 2.10 Due dates and reminders (DUE) [v1]

Calendar used: 2026-12-03 is a Thursday. `ORG_A` is `America/New_York`; US DST ends Sunday 2026-11-01.

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-DUE-001 | Friday 16:00 + 5 BD | SEV1, `dueBusinessDays=5`, resolved Fri 2026-12-04 16:00 local | Create PIR | `dueAt` = Fri 2026-12-11 16:00 America/New_York (21:00Z) | Unit | AC15, G4 |
| TC-PIR-DUE-002 | Thursday + 3 BD ignores holiday | resolved Thu 2026-12-03 10:00 local, due 3; Monday is a public holiday | Compute | `dueAt` = Tue 2026-12-08 10:00 local | Unit | AC28, G4 |
| TC-PIR-DUE-003 | dueAt on PirCreated | SEV1 resolved | Generate | `PirCreated.dueAt` set and equal to `PirView.dueAt` | Contract | §5, A-3 |
| TC-PIR-DUE-004 | PendingPir starts clock at resolve | SEV1 `autoCreate=false`, due 5; resolved Mon 09:00 | Generate PIR on Wed | `dueAt` = next Mon 09:00 (from resolve, not generation) | Integration | §3.6 PendingPir |
| TC-PIR-DUE-005 | DUE_SOON reminder | dueAt Fri 12-11 16:00, `reminderBusinessDaysBefore=1` | Run job at Thu 12-10 16:00 (and each 15 min) | One `PirReminderSender.send(org, owner, DUE_SOON, incident title, dueAt, link)`; one `PirDueSoon` | Integration | §3.6, AC16 |
| TC-PIR-DUE-006 | OVERDUE at dueAt then each business day | Not published | Run job through Fri 12-11 16:00 … Wed 12-16 | OVERDUE sent Fri 12-11, Mon 12-14, Tue 12-15, Wed 12-16 (none Sat/Sun); `PirOverdue.businessDaysOverdue` increments | Integration | AC16, §3.6 |
| TC-PIR-DUE-007 | No reminders after publish | Overdue PIR | Publish; run job next day | No further sends or events | Integration | AC16 |
| TC-PIR-DUE-008 | withinDue true at boundary | dueAt T | Publish at exactly T | `withinDue=true` | Unit | AC17 |
| TC-PIR-DUE-009 | withinDue false after | dueAt T | Publish at T+1 ms | `withinDue=false` | Unit | AC17 |
| TC-PIR-DUE-010 | Severity change recomputes dueAt | SEV2 PIR due 5 → severity SEV1 with due 3 | Consume `IncidentSeverityChanged` | `dueAt` recomputed from `resolvedAt` with 3 BD | Integration | §3.6, §6 |
| TC-PIR-DUE-011 | Reminder goes to current owner | Owner changed RAVI→RHEA | DUE_SOON fires | Sent to RHEA only | Integration | §3.1 ownerId |
| TC-PIR-DUE-012 | Overdue tab / filter | 2 overdue PIRs | `GET /pirs?overdue=true` | Exactly the overdue unpublished PIRs | API | §7, §8 |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-DUE-101 | No due period | SEV3, `dueBusinessDays=null` | Resolve, generate | `dueAt=null`; no PendingPir; no reminders | Integration | §3.1 dueAt |
| TC-PIR-DUE-102 | Close without PIR stops clock | SEV3 policy with due period set; PendingPir exists | Consume `IncidentStateChanged(to=CLOSED, closedWithoutPir=true)` | PendingPir dropped; job sends nothing | Integration | AC25, §6, C5 |
| TC-PIR-DUE-103 | Re-open stops clock | PendingPir / PIR DRAFT, incident re-opened | Run job past dueAt | No DUE_SOON/OVERDUE while re-opened | Integration | §6, L1 |
| TC-PIR-DUE-104 | Reminder SPI failure | `PirReminderSender` throws | Job run | Retried on next run; publish unaffected; failure visible to user (NFR-02) | Integration | NFR-02 |
| TC-PIR-DUE-105 | Declined incident | Incident Declined | Job | No PendingPir, no reminders | Integration | §6 |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-DUE-201 | DST boundary | Resolved Fri 2026-10-30 16:00 EDT, due 5 | Compute | `dueAt` = Fri 2026-11-06 16:00 EST (21:00Z, not 20:00Z) | Unit | AC15 "org time zone" |
| TC-PIR-DUE-202 | Resolved on Saturday | Resolved Sat 2026-12-05 10:00, due 1 | Compute | Assumption: Mon 2026-12-07 23:59:59? / Mon 10:00 — rule for weekend start must be specified | Unit | Gap G-02 |
| TC-PIR-DUE-203 | Local day differs from UTC day | Resolved 2026-12-04T03:00Z (Thu 22:00 New York) | Compute 1 BD | Uses local Thursday → Fri 22:00 local | Unit | §3.6 |
| TC-PIR-DUE-204 | Org time zone change | Admin changes tz after PIR creation | — | Assumption: existing `dueAt` instant unchanged | Integration | Gap G-02 |
| TC-PIR-DUE-205 | Scheduler idempotency | Job runs every 15 min, 2 instances | Run 8 times across DUE_SOON window | Exactly one DUE_SOON per PIR | Integration | AC16 |
| TC-PIR-DUE-206 | Missed scheduler runs | Job down for 3 business days past dueAt | Job resumes | Assumption: one OVERDUE sent (not a burst of 3) with current `businessDaysOverdue` | Integration | Gap G-02 |
| TC-PIR-DUE-207 | Reminders for PendingPir with no PIR | SEV1 `autoCreate=false`, never generated | Job past dueAt | `PirOverdue(pirId=null, ownerId=null?, dueAt)`; recipient rule needed (Assumption: incident IC) | Integration | §5 `pirId?`, Gap G-01 |
| TC-PIR-DUE-208 | Re-resolve after re-open | Resolved Mon, re-opened Tue, resolved again Thu | Compute | Clock restarts from Thursday `resolvedAt`; DUE_SOON may be sent again for new due (Assumption) | Integration | §6, Gap G-02 |
| TC-PIR-DUE-209 | Severity change to non-due severity | SEV1→SEV3 (no due period) before publish | Consume | Assumption: `dueAt=null`; reminders stop | Integration | Gap G-08 |
| TC-PIR-DUE-210 | Severity change after publish | PUBLISHED | Consume `IncidentSeverityChanged` | `dueAt` not recomputed | Integration | §6 "if not published" |
| TC-PIR-DUE-211 | DUE_SOON already past at creation | Resolved Thu, due 1, reminder 1 | First job run | One DUE_SOON at most; never after dueAt (Assumption) | Unit | Gap G-08 |
| TC-PIR-DUE-212 | Out-of-order resolve and severity events | `IncidentSeverityChanged` delivered before `IncidentStateChanged(RESOLVED)` | Consume both | Final `dueAt` reflects the latest severity and resolve time | Contract | §6 |
| TC-PIR-DUE-213 | Leap/year end | Resolved Thu 2026-12-31, due 5 | Compute | Thu 2027-01-07 same local time (no holidays) | Unit | G4 |

### 2.11 Comments (CMT) [v1]

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-CMT-001 | Add section-anchored comment | DRAFT | `POST …/pir/comments` `{sectionKey:"impact", quotedText:"30 min", body}` | 201; `PirCommentAdded(commentId, sectionKey, authorId)` pushed, `timelineVisible=false`; audit | API | FR-DOC-06, §5 |
| TC-PIR-CMT-002 | Add general comment | — | No sectionKey | 201; `sectionKey=null` | API | §3.1 PirComment |
| TC-PIR-CMT-003 | Reply one level | Comment C1 | `{parentId: C1}` | 201; threaded under C1 | API | §3.1 |
| TC-PIR-CMT-004 | Resolve comment | C1 open | `POST …/comments/C1/resolve` | `resolvedAt`, `resolvedBy` set | API | §4.1 |
| TC-PIR-CMT-005 | List excludes resolved by default | C1 resolved, C2 open | `GET …/comments` (includeResolved=false) / includeResolved=true | First returns C2; second returns both | API | §4.1 list |
| TC-PIR-CMT-006 | Comment reaches other viewers < 2 s | Two browsers | Add comment | Other viewer sees it within 2 s | E2E/UI | NFR-03 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-CMT-101 | Reply to a reply | C2 is reply to C1 | `{parentId: C2}` | 400 (one level only) | API | §3.1 |
| TC-PIR-CMT-102 | Empty body | — | `body=""` | 400 | API | Gap G-11 |
| TC-PIR-CMT-103 | Unknown sectionKey | — | `sectionKey:"nope"` | 400/404 | API | Inv. 2 |
| TC-PIR-CMT-104 | Parent from another PIR | — | parentId of other PIR's comment | 400/404 | API | §3.1 |
| TC-PIR-CMT-105 | Viewer reads comments | VIC on published PIR | GET comments | 403 (R only) | API | §7 |
| TC-PIR-CMT-106 | Non-member on restricted | NORA, INC-4 | GET/POST comments | 404 | API | Inv. 5 |
| TC-PIR-CMT-107 | Resolve unknown comment | — | Random cid | 404 | API | §7 |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-CMT-201 | Resolve twice | C1 resolved | Resolve again | Idempotent 200; `resolvedAt` unchanged (Assumption) | API | Gap G-11 |
| TC-PIR-CMT-202 | Comment on published PIR | PUBLISHED | Add comment | Spec silent; Assumption: allowed (comments are not PIR text) | API | Gap G-03 |
| TC-PIR-CMT-203 | quotedText no longer in section | Section edited after comment | GET comments | Comment kept with original `quotedText` | API | §3.1 |
| TC-PIR-CMT-204 | Name in comment | "Will Smith broke it" | Add comment | No blameless warning (not a cause field) | Unit | §3.5 |
| TC-PIR-CMT-205 | Resolve parent with open replies | C1 with reply | Resolve C1 | Assumption: thread resolved as a whole | API | Gap G-11 |
| TC-PIR-CMT-206 | Large body / script | 20 KB body with `<script>` | Add | Stored; rendered sanitized | API | NFR-06 |

### 2.12 Exports (EXP) [v1]

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-EXP-001 | Markdown export order | PIR with 9 sections | `GET …/pir/export?format=markdown` | File download (`text/markdown`); every section title + body in template order; metadata header | API | AC18, FR-DOC-08 |
| TC-PIR-EXP-002 | PDF same content | Same PIR | `format=pdf` | `application/pdf`; extracted text equals Markdown content (sections, order) | Integration | AC18 |
| TC-PIR-EXP-003 | Viewer exports published PIR | VIC, PUBLISHED | Markdown/PDF | 200 | API | §7 |
| TC-PIR-EXP-004 | Confluence export creates page | Confluence exporter present, no previous ref | `POST …/pir/exports` `{target:CONFLUENCE}` | 200 `{externalUrl}`; `PirDocExporter.export(org, doc, Optional.empty())`; `ExternalDocRef` stored; `PirExported(target, externalUrl, restricted=false)` (not timeline, not pushed); audit | API | FR-DOC-08 |
| TC-PIR-EXP-005 | Confluence re-export updates same page | Previous `ExternalDocRef` exists | Export again | `export(…, Optional.of(previous))` called; same `externalUrl`; no new page | Integration | AC19 |
| TC-PIR-EXP-006 | Google Docs and Notion exports | Exporters present | Target GOOGLE_DOCS / NOTION | 200 each with externalUrl | API | FR-DOC-08, OQ-11 |
| TC-PIR-EXP-007 | Follow-up statuses snapshotted at export time | Action status changed after generation | Export Markdown | Export shows current status at export time | Integration | §3.4 |
| TC-PIR-EXP-008 | Restricted export by member with ack | RAVI member of INC-4 | `{target:CONFLUENCE, acknowledgeRestricted:true}` | 200; `AuditEvent` with target, `externalUrl`, `restricted=true`; `PirExported.restricted=true` | API | AC24, B8, Inv. 9 |
| TC-PIR-EXP-009 | Restricted export by Admin with ack | ADA | Same | 200; audited `restricted=true` | API | §3.9, B8 |
| TC-PIR-EXP-010 | Restricted Markdown/PDF for member | RAVI, INC-4 | `format=markdown` without ack | 200 (normal view rules) | API | §3.9 last bullet |
| TC-PIR-EXP-011 | Responder exports draft | RHEA, DRAFT | Markdown | 200 | API | §7 "V (published), R" |
| TC-PIR-EXP-012 | Exporter receives rendered Markdown | — | External export | `PirExportDocument` contains Markdown, title, metadata; pir holds no credentials | Contract | §4.2, NFR-06 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-EXP-101 | Restricted external without ack | RAVI, INC-4 | `{target:CONFLUENCE}` | 409 `ApiError.code=RESTRICTED_EXPORT_NOT_ACKNOWLEDGED`; exporter not called; no `PirExported` | API | AC24, §3.9 |
| TC-PIR-EXP-102 | Restricted external by non-member | NORA (cannot view) | With ack | 404 per AC24 (§3.9 says 403 — see Gap G-13); exporter not called | API | AC24, Inv. 9 |
| TC-PIR-EXP-103 | Exporter failure | Fake throws | Export Confluence | Error `ApiError` (5xx/502); PIR unchanged (version, sections, stored ref); no `PirExported` | Integration | AC19 |
| TC-PIR-EXP-104 | Viewer downloads draft | VIC, DRAFT | Markdown | 404 | API | AC12 |
| TC-PIR-EXP-105 | Viewer external export | VIC, PUBLISHED | POST exports | 403 (R only) | API | §7 |
| TC-PIR-EXP-106 | Unknown format / target | — | `format=docx`; `target:SHAREPOINT` | 400 | API | §4.1 |
| TC-PIR-EXP-107 | Target with no implementation | No Notion exporter registered | POST NOTION | Option hidden in UI; API Assumption: 400/409 | API | §4.2, Gap G-14 |
| TC-PIR-EXP-108 | Non-member Markdown on restricted | NORA | GET export | 404 | API | §3.9, Inv. 5 |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-EXP-201 | Ack flag on non-restricted incident | INC-1 | `acknowledgeRestricted:true` | Ignored; 200; `restricted=false` | API | §3.9 |
| TC-PIR-EXP-202 | Incident becomes restricted after earlier export | Exported unrestricted; then `IncidentVisibilityChanged` → restricted | Re-export without ack | 409 `RESTRICTED_EXPORT_NOT_ACKNOWLEDGED` | Integration | §3.9 |
| TC-PIR-EXP-203 | Empty sections | Several empty sections | Markdown | Section headings present with empty body | Unit | AC18 |
| TC-PIR-EXP-204 | Unicode / large PDF | 50 sections, 200 KB, CJK + emoji | PDF | Renders without missing glyphs or truncation | Integration | AC18 |
| TC-PIR-EXP-205 | Exporter transient failure retried | Fake fails once then succeeds | Export | Retried; user shown status; single page created (no duplicate) | Integration | NFR-02 |
| TC-PIR-EXP-206 | Export after amendment | PUBLISHED, amended | Re-export Confluence | Same page updated with amended text | Integration | AC19, §3.3 |
| TC-PIR-EXP-207 | Admin who is not a member and has no canView | ADA, restricted INC-4 | External export with ack | Allowed per §3.9 ("org Admin or incident member"); conflicts with AC24 "cannot view → 404" if Admin lacks canView (Gap G-13) | API | B8 |
| TC-PIR-EXP-208 | Concurrent exports to same target | Two parallel Confluence exports | Parallel | One page; second updates the same ref (no duplicate pages) | Integration | AC19 |
| TC-PIR-EXP-209 | Unaccepted AI draft section exported | [Later] | Export | Assumption: export marks section as AI draft | Integration | Gap G-15 |

### 2.13 Archive search (ARC)

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-ARC-001 | Archive entry on declare | — | Consume `IncidentDeclared` | `ArchiveEntry` with title, type, severity, state, services, `restricted`, `declaredAt` | Integration | §6 |
| TC-PIR-ARC-002 | Text in title | Title "Checkout latency spike" | `GET /archive/incidents?q=latency` | Hit returned | API | AC20 |
| TC-PIR-ARC-003 | Text in impact summary (no PIR) | `ImpactSummaryUpdated` "EU card payments failed" | `q=payments` | Hit, `hasPir=false` | API | AC20, §6 |
| TC-PIR-ARC-004 | Text in published PIR | Published PIR "root cause: expired certificate" | `q=certificate` as VIC | Hit | API | AC20 |
| TC-PIR-ARC-005 | Filter by service | 3 incidents, 2 on S1 | `serviceId=S1` | Exactly the 2 | API | FR-DOC-10 |
| TC-PIR-ARC-006 | Filter by severity multi-value | — | `severity=SEV1&severity=SEV2` | Union within filter | API | §3.7 |
| TC-PIR-ARC-007 | Filter by tag (PIR + factor tags) | Tag on PIR of A, factor tag on B | `tag=dns` | A and B | API | §3.1 ArchiveEntry tags |
| TC-PIR-ARC-008 | Date range on declaredAt | — | `from=2026-11-01&to=2026-11-30` | Only incidents declared in range | API | §3.7 |
| TC-PIR-ARC-009 | Filters combine with AND | — | `q=db&serviceId=S1&severity=SEV1&tag=dns&from…&to…` | Only entries matching all | API | AC20 |
| TC-PIR-ARC-010 | Default states | Resolved, PIR, Closed, Declined, Investigating incidents | No state filter | Resolved, Post-Incident Review, Closed only | API | §3.7 |
| TC-PIR-ARC-011 | Declined via state filter | — | `state=DECLINED` | Declined incidents included | API | §3.7 |
| TC-PIR-ARC-012 | hasPir filter | Closed without PIR + published PIR | `hasPir=false` / `true` | Correct split; closed-without-PIR shows `hasPir=false` | API | §3.8 |
| TC-PIR-ARC-013 | Sort by relevance with q | Title match vs body match | `q=redis` | Title-match (weight A) ranked above D-weight match | Integration | §3.7 weights |
| TC-PIR-ARC-014 | Sort without q | — | No q | `declaredAt desc` | API | §3.7 |
| TC-PIR-ARC-015 | Pagination | 45 hits | `page=0&size=20`, `page=2` | 20/20/5; stable ordering; total excludes inaccessible entries | API | §7 |
| TC-PIR-ARC-016 | Responder matches draft text | DRAFT text "zookeeper" | `q=zookeeper` as RHEA | Hit | API | §3.7 |
| TC-PIR-ARC-017 | Restricted member sees entry | RAVI member of INC-4 | Search | INC-4 included | API | Inv. 5 |
| TC-PIR-ARC-018 | Archive updated from incident events | `IncidentDetailsUpdated`, `AffectedServicesChanged`, `IncidentSeverityChanged`, `IncidentStateChanged` | Consume each | Entry title/type, `serviceIds`, `severityKey`, `state`, `resolvedAt`/`closedAt` updated | Integration | §6 |
| TC-PIR-ARC-019 | English stemming | Title "Database failures" | `q=failure` | Hit (english config) | Integration | §3.7 |
| TC-PIR-ARC-020 | websearch syntax | — | `q="connection pool" -redis`, `q=dns OR tls` | Phrase, negation and OR honoured | Integration | §3.7 websearch_to_tsquery |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-ARC-101 | Restricted hidden from non-member | NORA; INC-4 matches q | Search | INC-4 absent; total count excludes it; no highlight leak | API | AC21, Inv. 5 |
| TC-PIR-ARC-102 | Viewer does not match draft text | DRAFT text "zookeeper" only in PIR | VIC `q=zookeeper` | No hit | API | AC21, §3.7 |
| TC-PIR-ARC-103 | Cross-org | ORG_B incident "latency" | ORG_A search `q=latency` | No ORG_B hits | API | Tenancy |
| TC-PIR-ARC-104 | from > to | — | `from=2026-12-01&to=2026-11-01` | 400 (Assumption) or empty | API | Gap G-11 |
| TC-PIR-ARC-105 | Invalid parameters | — | `state=FOO`, `size=-1`, malformed date | 400 `ApiError` with `details[]` | API | common §3.6 |
| TC-PIR-ARC-106 | Unauthenticated | No session/API key | Search | 401 | API | common §3.6 |
| TC-PIR-ARC-107 | Investigating incident not in default results | INC-3 | No state filter | Absent | API | §3.7 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-ARC-201 | Visibility changed to restricted | `IncidentVisibilityChanged` restricted | NORA search | Excluded immediately after event processed | Integration | §6 |
| TC-PIR-ARC-202 | Visibility changed to standard | Restricted → standard | NORA search | Included | Integration | §6 |
| TC-PIR-ARC-203 | Out-of-order events | `IncidentStateChanged` arrives before `IncidentDeclared` | Consume both | Final entry correct (upsert / ordered by occurredAt) | Contract | §6 |
| TC-PIR-ARC-204 | Redelivered events | Same eventId twice | Consume | No duplicate entries | Contract | common eventId |
| TC-PIR-ARC-205 | Rebuild job | Archive table truncated | Run rebuild from `incident.api` + `context.api` | Entries equal pre-truncate state (restricted flags included) | Integration | §6 |
| TC-PIR-ARC-206 | Empty q | `q=` | Search | Treated as no text filter; sort `declaredAt desc` | API | §3.7 |
| TC-PIR-ARC-207 | Injection/special characters | `q=' OR 1=1 --`, `q=&|!:*` | Search | 200, no SQL error, safe parse | API | NFR-06 |
| TC-PIR-ARC-208 | Draft text after publish visible to Viewer | DRAFT then publish | VIC search draft words | Hit after publish | Integration | §3.7 |
| TC-PIR-ARC-209 | Index follows amendments | Published PIR amended: word "kafka" replaced by "rabbitmq" | VIC `q=rabbitmq`, `q=kafka` | First hits; second no longer matches PIR text; highlights from current text | Integration | §3.7, §3.3 |
| TC-PIR-ARC-210 | Unicode / accents in q | Title "Zürich outage" | `q=zurich`, `q=Zürich` | `Zürich` matches; `zurich` Assumption: matches only if unaccent configured | Integration | Gap G-16 |
| TC-PIR-ARC-211 | Date boundary inclusivity | Declared exactly at `to` | Search | Assumption: `from` inclusive, `to` inclusive; documented | API | Gap G-16 |
| TC-PIR-ARC-212 | Retention policy | `RetentionPolicyChanged` removes incidents older than N | Run | Archive entries, PIRs, revisions, comments for removed incidents gone; others intact | Integration | §6, NFR-11 |
| TC-PIR-ARC-213 | Tag rename reflected | Rename `db`→`database` | `tag=database` | Previously `db` entries returned | Integration | §7 |
| TC-PIR-ARC-214 | Deep page beyond results | 5 hits | `page=10` | 200, empty list | API | §7 |
| TC-PIR-ARC-215 | Filter by tag case | Stored `dns` | `tag=DNS` | Assumption: normalised, matches | API | Inv. 6 |

### 2.14 Access control, restricted incidents and tenancy (ACL)

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-ACL-001 | Viewer reads published PIR | VIC, INC-1 PUBLISHED | `GET /incidents/INC-1/pir` | 200 with sections, tags, factors, reviewers, metrics, `blamelessWarnings` | API | AC12, §7 |
| TC-PIR-ACL-002 | Responder reads draft | RHEA, DRAFT | GET | 200 | API | §7 |
| TC-PIR-ACL-003 | Restricted member reads draft | RAVI, INC-4 DRAFT | GET | 200 | API | Inv. 5 |
| TC-PIR-ACL-004 | Viewer who is member of restricted incident reads published | VIC added as member of INC-4, PUBLISHED | GET | 200 | API | Inv. 5, AC12 |
| TC-PIR-ACL-005 | Every change is audited | Run each write endpoint once | — | One `AuditEvent` per change with `entityType`, `entityId`, `action`, `before`, `after`, actor | Integration | NFR-07, §5 |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-ACL-101 | Viewer gets 404 for draft | VIC, DRAFT | GET | 404 (not 403) | API | AC12 |
| TC-PIR-ACL-102 | Non-member gets 404 on restricted | NORA, INC-4 DRAFT and PUBLISHED | GET | 404 both | API | AC12, Inv. 5 |
| TC-PIR-ACL-103 | Restricted check on every incident-scoped endpoint | NORA, INC-4 | Call every `/incidents/{id}/pir/**` endpoint in §7 (parametrised) | 404 for all; no side effects; no events | API | §7, NFR-08 |
| TC-PIR-ACL-104 | Cross-org PIR access | ORG_A user, ORG_B incident id | All PIR endpoints | 404 | API | Tenancy |
| TC-PIR-ACL-105 | Viewer on Responder-only endpoints | VIC, PUBLISHED | revisions, blameless-check, comments, `/pirs`, tags/owner PUT | 403 | API | §7 |
| TC-PIR-ACL-106 | No PIR yet | INC-1 without PIR | GET pir | 404 | API | §4.1 findByIncident |
| TC-PIR-ACL-107 | Visibility flips to restricted mid-edit | NORA editing INC-1 PIR; incident made restricted (NORA not member) | NORA saves | 404 | Integration | Inv. 5 |
| TC-PIR-ACL-108 | Member with view but not edit | User with `canView=true`, `canEdit=false` on INC-4 | PUT section | Assumption: 403 | API | §4.4, Gap G-03 |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-ACL-201 | Seatless paged user | PAT paged into INC-1, no seat | Generate, edit, comment | Acts as R (200) | API | FR-ADM-06, §7 |
| TC-PIR-ACL-202 | Paged user not member of restricted | PAT paged into INC-4 (member via page) | GET | 200 | API | Inv. 5 |
| TC-PIR-ACL-203 | Restricted PIR not leaked via `/pirs` | NORA | `GET /pirs` | INC-4 PIR absent | API | Inv. 5 |
| TC-PIR-ACL-204 | ApiError shape | Any 4xx | — | Body has `code`, `message`, `details[]`, `traceId`; no stack trace, no restricted title in message | API | common ApiError |
| TC-PIR-ACL-205 | Restricted 404 indistinguishable from missing | NORA | GET INC-4 pir vs random id | Same status, same `code`, similar timing | API | NFR-08 |

### 2.15 Queries and SPI implementation (QRY)

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-QRY-001 | My PIRs | RAVI owns 3 | `GET /pirs?ownerId=RAVI` | Those 3 | API | §7, §8 |
| TC-PIR-QRY-002 | Review queue by status | 2 IN_REVIEW | `GET /pirs?status=IN_REVIEW` | Those 2 | API | §7 [v1] |
| TC-PIR-QRY-003 | Combined filters | — | `status=DRAFT&severity=SEV1&overdue=true` | AND of filters | API | §4.1 PirFilter |
| TC-PIR-QRY-004 | `PirQuery.byIncident` | PIR exists | call | `PirSummary` | Integration | §4.1 |
| TC-PIR-QRY-005 | `PirQuery.page` bulk read | 250 PIRs | `page(org, empty, 100)` then cursor | 100/100/50; no duplicates/omissions; final cursor empty | Integration | H4 [v1] |
| TC-PIR-QRY-006 | `PastIncidentSource.findSimilar` | Same org, shared services, closed PIR 2 months ago | call with viewer RHEA | Returns score, match reasons, PIR summary, link | Integration | §4.3, FR-CTX-08 [v1] |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-QRY-101 | Viewer on `/pirs` | VIC | GET | 403 | API | §7 |
| TC-PIR-QRY-102 | findSimilar excludes > 12 months | Incident closed 13 months ago | call | Excluded | Integration | §4.3 |
| TC-PIR-QRY-103 | findSimilar excludes other org | ORG_B incident identical | call | Excluded | Integration | §4.3 |
| TC-PIR-QRY-104 | findSimilar excludes restricted for non-member viewer | INC-4 similar; viewer NORA | call | Excluded | Integration | §4.3, Inv. 5 |
| TC-PIR-QRY-105 | findSimilar excludes Declined / open incidents | — | call | Only Resolved / PIR / Closed | Integration | §4.3 |
| TC-PIR-QRY-106 | Invalid filter value | — | `status=FOO` | 400 | API | §7 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-QRY-201 | Exactly 12 months boundary | Closed exactly 12 months ago | call | Assumption: included (inclusive) | Integration | Gap G-18 |
| TC-PIR-QRY-202 | Draft PIR summary in similar incidents for Viewer | Similar incident has only DRAFT PIR | viewer VIC | Assumption: draft summary not returned (§7 viewer rule) | Integration | Gap G-18 |
| TC-PIR-QRY-203 | `page` while PIRs being created | Insert during iteration | Iterate | Cursor stable: no duplicates; new rows may appear at end | Integration | H4 |
| TC-PIR-QRY-204 | "Awaiting my review" source | RON reviewer on 2 PIRs | UI tab | Requires reviewer filter not in `GET /pirs` params (Gap G-17) | API | §8 |

### 2.16 AI-drafted narrative (AI) [Later]

#### 2.16.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-AI-001 | Request AI draft | Drafter present | `POST …/pir/ai-draft` `{sectionKey:"summary"}` | `PirNarrativeDrafter.draft(org, incident, timeline refs)` called; section text replaced; `aiDraft=true` | API | FR-DOC-09 [Later] |
| TC-PIR-AI-002 | Banner shown | `aiDraft=true` | Open editor | `AiDraftBanner` "AI draft — review before publishing" with Accept | E2E/UI | AC22 |
| TC-PIR-AI-003 | Accept AI draft | `aiDraft=true` | `POST …/sections/summary/accept-ai-draft` | `aiDraft=false`; text unchanged; audited | API | Inv. 7 |
| TC-PIR-AI-004 | Editing clears flag | `aiDraft=true` | Save edited text | `aiDraft=false` | API | Inv. 7 |
| TC-PIR-AI-005 | Publish after accept | All AI sections accepted | Publish | 200 | API | Inv. 7 |

#### 2.16.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-AI-101 | Publish with unaccepted AI section | `summary.aiDraft=true` | Publish | 409; `ApiError.details[]` names `summary`; incident not closed | API | AC22, Inv. 7 |
| TC-PIR-AI-102 | Drafter not present | No implementation | POST ai-draft | Option hidden; API Assumption: 409/400 | API | Gap G-15 |
| TC-PIR-AI-103 | Drafter failure | Drafter throws | POST ai-draft | Error; section unchanged; `aiDraft` unchanged | Integration | NFR-02 |
| TC-PIR-AI-104 | Viewer requests AI draft | VIC | POST | 403/404 | API | §7 |
| TC-PIR-AI-105 | AI draft on published PIR | PUBLISHED | POST | Assumption: 409 | API | §3.3 |

#### 2.16.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-AI-201 | AI draft over human-edited text | `editedSincePrefill=true` | POST ai-draft | Spec silent; Assumption: requires confirmation/force like refresh | API | Gap G-15 |
| TC-PIR-AI-202 | Accept on non-AI section | `aiDraft=false` | accept | Assumption: idempotent 200 or 409 | API | Gap G-15 |
| TC-PIR-AI-203 | Multiple AI sections unaccepted | 2 sections | Publish | 409 naming both | API | AC22 |
| TC-PIR-AI-204 | AI text contains a user name in cause field | — | Draft | Blameless warning returned | Unit | §3.5 |

### 2.17 Frontend (UI)

#### 2.17.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-UI-001 | Reviews page tabs | RAVI | Open `/reviews` | `PirPage` tabs "My PIRs", "Awaiting my review", "Overdue" (v1) populated from `GET /pirs` | E2E/UI | §8 |
| TC-PIR-UI-002 | Archive page filters in URL | — | Set service, severity, tag, date range, state; reload / share URL | Same filters and results restored; highlights shown; pagination works | E2E/UI | §8, FR-DOC-10 |
| TC-PIR-UI-003 | Generate with template picker | INC-1 Resolved, no PIR | `/incidents/INC-1/pir` → "Generate PIR" → pick template | Editor opens with DRAFT | E2E/UI | §8 |
| TC-PIR-UI-004 | Header | DRAFT with dueAt tomorrow | Open editor | `PirStatusBadge`, `DueDateBadge` "due soon", owner picker, primary action matches status (Submit/Approve/Publish) | E2E/UI | §8 |
| TC-PIR-UI-005 | Section editor | — | Open section | Markdown editor + preview; template `guidance`; "Refresh from incident" button | E2E/UI | §8 |
| TC-PIR-UI-006 | Presence and lock badge | [v1] A editing `summary` | B opens editor | "Ana is editing" badge; section read-only for B; text updates live after A saves | E2E/UI | §3.10, AC27 |
| TC-PIR-UI-007 | Blameless warnings UI | [v1] Name in cause field | Save | Inline highlight + side list; text "Warning only — you can still publish"; icon + text | E2E/UI | §8, NFR-10 |
| TC-PIR-UI-008 | Publish dialog | Warnings present | Click Publish | Dialog states publish closes the incident and lists open warnings; confirm publishes | E2E/UI | §8, D6 |
| TC-PIR-UI-009 | Restricted export warning dialog | [v1] RAVI on INC-4 | ExportMenu → Confluence | `RestrictedExportWarning` with "This incident is restricted. The exported copy will be visible to anyone with access to the target page."; confirm sends `acknowledgeRestricted=true` | E2E/UI | §3.9, B8 |
| TC-PIR-UI-010 | PIR required badge | SEV1 vs SEV3 | Open editor | "PIR required" vs "PIR optional — incident can be closed without one" | E2E/UI | §8, C5 |
| TC-PIR-UI-011 | Follow-up list live | — | Change action status in actions | `FollowUpActionsList` shows new status; "Add follow-up action" works | E2E/UI | §8 |
| TC-PIR-UI-012 | Admin settings | ADA | Template, policy, tag settings | `PirTemplatesSettings` edits sections; `PirPolicySettings` per-severity due days / review required / auto-create; `PirTagsSettings` rename | E2E/UI | §8, FR-ADM-01 |
| TC-PIR-UI-013 | Comments sidebar | [v1] | Add, reply, resolve | Threaded, anchored to section | E2E/UI | §8 |
| TC-PIR-UI-014 | Review panel | [v1] IN_REVIEW | Open | Reviewers, decisions, notes; reviewer sees Approve/Request changes | E2E/UI | §8 |

#### 2.17.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-UI-101 | Viewer has no Generate button | VIC | Open PIR tab, no PIR | No Generate button; no edit controls on published PIR | E2E/UI | §7 |
| TC-PIR-UI-102 | External targets hidden for non-member on restricted | NORA cannot see incident anyway; Admin/member visible | Open ExportMenu | External targets only for Admins and incident members | E2E/UI | §8 ExportMenu |
| TC-PIR-UI-103 | Unconnected targets hidden | No Notion exporter | ExportMenu | Notion not listed | E2E/UI | §4.2 |
| TC-PIR-UI-104 | 409 conflict handling | Stale save | Save | User told section changed; reload/merge offered; no silent overwrite | E2E/UI | AC7 |
| TC-PIR-UI-105 | Edit after approval warns | [v1] APPROVED | Start editing | Client warning that editing returns PIR to Draft; cancel keeps APPROVED | E2E/UI | §3.3 |

#### 2.17.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PIR-UI-201 | Mobile read view | 375×812 | Open published PIR | Readable, no horizontal scroll; core actions usable | E2E/UI | NFR-09 |
| TC-PIR-UI-202 | Re-open prompt | INC-8 re-opened | Open editor | "Refresh from timeline" prompt shown | E2E/UI | L1 |
| TC-PIR-UI-203 | Stale METRICS prompt | `KeyTimestampsUpdated` received | Open editor | "Refresh" offered on METRICS | E2E/UI | §6 |
| TC-PIR-UI-204 | Overdue badge | dueAt passed | Open | `DueDateBadge` overdue (text + icon) | E2E/UI | §8, NFR-10 |
| TC-PIR-UI-205 | Lock expiry while typing | A idle 5 min, B takes over | A types | A notified lock lost; local text preserved for copy | E2E/UI | §3.10 |

---

## 3. Event contract tests (published + consumed)

### 3.1 Published events

Common checks for every published event (TC-PIR-EVT-001): implements `IncidentEvent` (`orgId`, `incidentId`, `actor`, `occurredAt`, unique `eventId`); record in `com.firebreak.pir.api.events`; carries ids and changed values, not aggregates; published after commit only (rolled-back transaction publishes nothing); accompanied by an `AuditEvent`.

| ID | Event | Trigger | Expected fields | `timelineVisible()` | Pushed | Ref |
|----|-------|---------|-----------------|---------------------|--------|-----|
| TC-PIR-EVT-001 | All pir events | ArchUnit + reflection over `api.events` | Implement `IncidentEvent`; past-tense names; `eventId` unique per instance | — | — | common §3.3 |
| TC-PIR-EVT-002 | `PirCreated` | Generate (user and SystemActor) | `pirId`, `templateId`, `ownerId`, `dueAt?` (null when no due period) | true | Yes | §5 |
| TC-PIR-EVT-003 | `PirOwnerChanged` | PUT owner | `pirId`, `fromOwner`, `toOwner` | true | Yes | §5 |
| TC-PIR-EVT-004 | `PirSectionEdited` | Section save, refresh, amend? (Assumption: amend publishes `PirAmended` only) | `pirId`, `sectionKey`, `sectionVersion`, `editorId` | false; no timeline entry | Yes | §5, AC26, G2 |
| TC-PIR-EVT-005 | `PirSectionLocked` / `PirSectionUnlocked` | lock / unlock / takeover / expiry | `pirId`, `sectionKey`, `userId`; Assumption: expiry also publishes Unlocked | false | Yes | §5, §3.10 [v1] |
| TC-PIR-EVT-006 | `PirCommentAdded` | Add comment | `pirId`, `commentId`, `sectionKey?`, `authorId`; no body | false; no timeline entry | Yes | AC26 [v1] |
| TC-PIR-EVT-007 | `PirSubmittedForReview` | Submit | `pirId`, `reviewerIds` | true | Yes | §5 [v1] |
| TC-PIR-EVT-008 | `PirReviewRecorded` | Decision | `pirId`, `reviewerId`, `decision` | true | Yes | §5 [v1] |
| TC-PIR-EVT-009 | `PirStatusChanged` | Every status transition | `pirId`, `from`, `to` | false; no timeline entry | Yes | AC26 |
| TC-PIR-EVT-010 | `PirPublished` | Publish | `pirId`, `severityKey`, `serviceIds`, `tags`, `factorTags`, `dueAt?`, `publishedAt`, `withinDue?`; creates one timeline entry | true | Yes | AC10, AC17, AC26, A-3 |
| TC-PIR-EVT-011 | `PirAmended` | Amendment | `pirId`, `sectionKey`, `reason` | true | Yes | AC11 |
| TC-PIR-EVT-012 | `PirDueSoon` | Scheduler | `pirId?`, `ownerId?`, `dueAt`; once per PIR | false | No | §3.6, AC16 [v1] |
| TC-PIR-EVT-013 | `PirOverdue` | Scheduler | `pirId?`, `ownerId?`, `dueAt`, `businessDaysOverdue` | false | No | AC16 [v1] |
| TC-PIR-EVT-014 | `PirExported` | File and external export | `pirId`, `format` or `target`, `externalUrl?`, `restricted` | false | No | §3.9 [v1] |
| TC-PIR-EVT-015 | `ContributingFactorsChanged` | Add/update/remove factor | `pirId`, `factorTags` | false; no timeline entry | Yes | AC26 [v1] |
| TC-PIR-EVT-016 | MVP event set | MVP build | `PirCreated`, `PirSectionEdited`, `PirPublished`, `PirAmended`, `PirOwnerChanged` present | — | — | §11 |
| TC-PIR-EVT-017 | No event on failure | 409 / 403 / 404 / rollback on any command | No pir event and no `AuditEvent` | — | — | AC10 |
| TC-PIR-EVT-018 | Restricted incident events | Edit PIR on INC-4 | Events carry no section text; `app` must push only to `canView` users (boundary, A-4) | — | — | NFR-08, Gap G-21 |
| TC-PIR-EVT-019 | Reporting sufficiency | `reporting` consumer stub | §10 SLA metric computable from `PirCreated.dueAt` + `PirPublished` without callbacks | — | — | §5, A-3 |
| TC-PIR-EVT-020 | Actor on auto-create | Auto generate | `actor = SystemActor("pir")` | — | — | §6 |

### 3.2 Consumed events

Common checks (TC-PIR-EVT-101): idempotent on `eventId` redelivery; tolerant of out-of-order delivery (ordered by `occurredAt`/upsert); cross-org events never touch another org's data; failure of one listener retried by the Modulith event publication registry.

| ID | Event (from) | Scenario | Expected | Ref |
|----|--------------|----------|----------|-----|
| TC-PIR-EVT-101 | All consumed | Deliver each event twice | Single effect | common §3.3 |
| TC-PIR-EVT-102 | `IncidentDeclared` | New incident | `ArchiveEntry` created | §6 |
| TC-PIR-EVT-103 | `IncidentStateChanged` → RESOLVED | PIR-required, policy autoCreate + due | `resolvedAt` set; `PendingPir`; PIR auto-generated by `SystemActor("pir")` | §6 |
| TC-PIR-EVT-104 | `IncidentStateChanged` → RESOLVED | autoCreate=false, no due | Archive updated only | §6 |
| TC-PIR-EVT-105 | `IncidentStateChanged` → CLOSED (`closedWithoutPir=true`) | PendingPir exists | Archive state Closed, `hasPir=false`; PendingPir dropped; no reminders | §6, C5, AC25 |
| TC-PIR-EVT-106 | `IncidentStateChanged` → DECLINED | — | Archive state updated; excluded from default search | §6 |
| TC-PIR-EVT-107 | `IncidentStateChanged` reopened from RESOLVED | PendingPir | Due clock stopped | §6 |
| TC-PIR-EVT-108 | `IncidentStateChanged` reopened from POST_INCIDENT_REVIEW | Draft PIR | PIR status and text kept; "Refresh from timeline" flag set | §6, L1 |
| TC-PIR-EVT-109 | `IncidentStateChanged` → CLOSED caused by own publish | Event after publish | No-op apart from archive state | §6 |
| TC-PIR-EVT-110 | `IncidentSeverityChanged` | Unpublished / published | Archive updated; `dueAt` recomputed only if unpublished | §6 |
| TC-PIR-EVT-111 | `IncidentDetailsUpdated` | Title/type change | Archive title/type and search vector updated | §6 |
| TC-PIR-EVT-112 | `AffectedServicesChanged` | `current` set | Archive `serviceIds = current` | §6 |
| TC-PIR-EVT-113 | `IncidentVisibilityChanged` | standard ↔ restricted | Archive `restricted` flag updated | §6 |
| TC-PIR-EVT-114 | `ImpactSummaryUpdated` (context) | Incident without PIR | Text searchable | §6 |
| TC-PIR-EVT-115 | `KeyTimestampsUpdated` (timeline) | Unpublished / published | METRICS stale only if unpublished | §6 |
| TC-PIR-EVT-116 | `UserCreated` / `UserUpdated` / `UserDeactivated` (admin) | — | Blameless name cache refreshed for that org only | §6 |
| TC-PIR-EVT-117 | `RetentionPolicyChanged` (admin) | — | Retention applied to PIRs, revisions, comments, archive | §6, NFR-11 |
| TC-PIR-EVT-118 | Event for unknown incident | `IncidentSeverityChanged` before `IncidentDeclared` | Stored/upserted or retried; no exception lost; final state correct | §6 |
| TC-PIR-EVT-119 | Event names match owners | Compile-time | Consumed records are the owners' `api.events` types (A-1) | common §3.8 |

---

## 4. Non-functional tests

| ID | Title | Setup | Measure | Pass criterion | Ref |
|----|-------|-------|---------|----------------|-----|
| TC-PIR-NFR-001 | Edit propagation latency | 20 viewers on one PIR, real `app` push | Save → other viewers see text + lock state | p95 < 2 s | NFR-03, AC27 |
| TC-PIR-NFR-002 | Comment propagation | Same | Add comment → visible | p95 < 2 s | NFR-03 |
| TC-PIR-NFR-003 | Archive search latency | 100,000 entries/org, 10 concurrent searches with q + filters | Response time | p95 < 2 s; plan uses GIN index | NFR-03, NFR-05 |
| TC-PIR-NFR-004 | Many section editors | 50 editors on 50 sections | Conflict rate, errors | 0 cross-section conflicts | NFR-05 |
| TC-PIR-NFR-005 | 500 concurrent viewers of a PIR | GET + push subscription | Error rate, latency | 0 errors; GET p95 < 2 s | NFR-05 |
| TC-PIR-NFR-006 | Degraded mode | All integrations (SPI fakes) down | Edit, publish, archive search | All succeed; export/reminder failures retried and shown | NFR-02 |
| TC-PIR-NFR-007 | No stored credentials | Inspect pir schema/config | Search for tokens/secrets | None; exports via `integrations` only | NFR-06 |
| TC-PIR-NFR-008 | OWASP | DAST on pir endpoints | XSS in Markdown preview/exports, SQLi in search, IDOR on ids | No findings | NFR-06 |
| TC-PIR-NFR-009 | Audit completeness | Script every write endpoint | `AuditEvent` count/shape | One per change with before/after; `PirRevision` per edit/amendment | NFR-07 |
| TC-PIR-NFR-010 | Privacy matrix | Users × endpoints × restricted/standard | Status codes | 100% match §7 + Inv. 5 | NFR-08 |
| TC-PIR-NFR-011 | Accessibility | axe-core on editor, archive, reviews, dialogs | Violations | 0 WCAG 2.1 AA violations; warnings text + icon | NFR-10 |
| TC-PIR-NFR-012 | Mobile | 375 px published PIR, archive | Layout | No horizontal scroll; actions reachable | NFR-09 |
| TC-PIR-NFR-013 | Retention default | No policy | PIRs/revisions/comments after long time | Retained indefinitely | NFR-11 |
| TC-PIR-NFR-014 | Generation time | 5,000 timeline entries, 200 participants | Generate | Assumption: < 5 s | NFR-05, Gap G-11 |
| TC-PIR-NFR-015 | Scheduler cost | 10,000 unpublished PIRs with dueAt | 15-min job run | Completes well inside 15 min; no duplicate sends | §3.6 |

---

## 5. Acceptance criteria traceability

| AC | Summary | Test IDs |
|----|---------|----------|
| AC1 | One DRAFT with all sections; second generate 409 | GEN-001, GEN-002, GEN-101, GEN-201 |
| AC2 | Not Resolved → 409 | GEN-102, GEN-103 |
| AC3 | Pre-fill content | GEN-004..009, GEN-204, GEN-206, GEN-211 |
| AC4 | Generate moves incident to PIR state | GEN-003, GEN-113 |
| AC5 | Refresh edited without force 409; force overwrites | EDIT-004, EDIT-105 |
| AC6 | Template edit does not change PIRs | TPL-003 |
| AC7 | Same-version conflict; different sections OK | EDIT-002, EDIT-101, EDIT-102, UI-104 |
| AC8 | reviewRequired DRAFT publish 409; approved OK | PUB-101, PUB-002, WF-004 |
| AC9 | CHANGES_REQUESTED → DRAFT, reset | WF-005, WF-202 |
| AC10 | Publish sets publishedAt, event, incident Closed atomically | PUB-001, PUB-103, PUB-203, EVT-010 |
| AC11 | Amendment revision, incident stays Closed | PUB-006, EDIT-107, EVT-011 |
| AC12 | Viewer 404 draft/200 published; non-member 404 | ACL-001, ACL-101, ACL-102, ACL-103 |
| AC13 | Factor with full name warns; publish succeeds | BL-001, BL-002, PUB-008 |
| AC14 | Non-cause section no warning | BL-102 |
| AC15 | Friday 16:00 + 5 BD | DUE-001, DUE-201 |
| AC16 | DUE_SOON once; OVERDUE schedule; none after publish | DUE-005, DUE-006, DUE-007, DUE-205 |
| AC17 | withinDue iff publishedAt ≤ dueAt | DUE-008, DUE-009, PUB-204 |
| AC18 | Markdown order; PDF same | EXP-001, EXP-002, EXP-203 |
| AC19 | Confluence update same page; failure leaves PIR unchanged | EXP-005, EXP-103, EXP-206, EXP-208 |
| AC20 | Text in title/impact/published PIR; AND filters | ARC-002..004, ARC-009 |
| AC21 | Restricted hidden; Viewer draft text not matched | ARC-101, ARC-102 |
| AC22 | AI banner; unaccepted AI section publish 409 naming section | AI-002, AI-101, AI-203 |
| AC23 | @mention warns; first name alone does not | BL-004, BL-101 |
| AC24 | Restricted external export: 404 / 409 / success + audit | EXP-102, EXP-101, EXP-008, EXP-009 |
| AC25 | SEV3 closed without PIR: no PIR, no reminders, generate 409; SEV1 closed only by publish | GEN-105, DUE-102, EVT-105, PUB-001 |
| AC26 | G2 timelineVisible values | EVT-004, EVT-006, EVT-009, EVT-010, EVT-015 |
| AC27 | Lock blocks other's save; text visible < 2 s; other section editable | LOCK-101, LOCK-007, UI-006, NFR-001 |
| AC28 | Thursday + 3 BD = Tuesday despite holiday | DUE-002 |

All 28 ACs covered.

---

## 6. Requirement traceability

| Requirement | Test IDs |
|-------------|----------|
| FR-DOC-05 | GEN-001..020, GEN-1xx, GEN-2xx, TPL-007 |
| FR-DOC-06 | LOCK-*, CMT-*, CF-*, WF-*, UI-006, UI-013, UI-014 |
| FR-DOC-07 | POL-*, DUE-*, EVT-012, EVT-013 |
| FR-DOC-08 | EXP-*, UI-009, UI-103 |
| FR-DOC-09 [Later] | AI-* |
| FR-DOC-10 | ARC-*, UI-002, NFR-003 |
| FR-DOC-11 / D6 | BL-*, PUB-008, UI-007, UI-008, GEN-017 |
| FR-ADM-01 | TPL-*, POL-002, UI-012 |
| FR-ADM-06 | GEN-018, EDIT-010, ACL-201 |
| FR-DEC-07 | ACL-102, ACL-103, ARC-101, EXP-102 |
| FR-CTX-08 | QRY-006, QRY-102..105, QRY-201, QRY-202 |
| FR-RPT-04 | CF-004, EVT-010, EVT-019 |
| FR-DOC-04 (consumed) | GEN-008, EDIT-009 |
| §4 lifecycle | GEN-003, PUB-001, PUB-103, EVT-108 |
| §10 SLA metric | DUE-003, DUE-008, DUE-009, EVT-019 |
| NFR-02 | PUB-205, DUE-104, EXP-205, AI-103, NFR-006 |
| NFR-03 | CMT-006, UI-006, NFR-001..003 |
| NFR-05 | LOCK-207, BL-209, ARC (NFR-003), NFR-004, NFR-005 |
| NFR-06 | GEN-207, EXP-012, ARC-207, NFR-007, NFR-008 |
| NFR-07 | EDIT-001, EDIT-007, PUB-006, ACL-005, NFR-009 |
| NFR-08 | ACL-*, ARC-101, EXP-101/102, NFR-010 |
| NFR-09 / NFR-10 | UI-201, UI-007, NFR-011, NFR-012 |
| NFR-11 | ARC-212, EVT-117, NFR-013 |
| Decisions C5, B8, G2, G3, G4, G5, L1, L4, H4, OQ-11 | GEN-105/015 · EXP-008/101/102 · EVT-004..015 · LOCK-* · DUE-001/002 · BL-004/101 · EDIT-008, WF-206 · GEN-209 · QRY-005 · EXP-006 |

(Test IDs abbreviated without the `TC-PIR-` prefix.)

---

## 7. Gaps, ambiguities and assumptions

| # | Gap / ambiguity | Tests affected |
|---|-----------------|----------------|
| G-01 | `PendingPir` reminders: no PIR means no owner (`ownerId?`). Who receives them (IC? policy?) is unspecified. | DUE-207 |
| G-02 | Business-day edge rules: start when resolved on a weekend; behaviour after missed scheduler runs; org time-zone change after `dueAt` set; whether re-resolve recomputes `dueAt` of an existing PIR; overdue counter base (0 at `dueAt`?). | DUE-202, 204, 206, 208 |
| G-03 | Which operations are allowed per status: edit while `IN_REVIEW`, factor/comment/lock on `PUBLISHED`, reviewer must pass `canView`, reviewer deactivated, view-only member writing. | EDIT-211, LOCK-105, WF-111, WF-205, CF-106, CMT-202, ACL-108 |
| G-04 | Soft-lock details: save when nobody holds the lock (v1), takeover of a fresh lock, exact 5-minute boundary, whether expiry publishes `PirSectionUnlocked`. | LOCK-201, 203, 208, EVT-005 |
| G-05 | False alarm (L4): pir spec never mentions it; autoCreate on Resolved should use `IncidentStateChanged.pirRequired`/`isPirRequired`, not only severity policy. | GEN-209 |
| G-06 | Name matching: whitespace/newline normalisation, curly apostrophes, duplicate full names, common-word full names (e.g. "Will Mark"), matches in code blocks, offset unit. | BL-201..207 |
| G-07 | Template validation (empty name/sections), using an archived template, archiving the default, policy pointing to archived template. | GEN-109, TPL-105, TPL-201, TPL-203 |
| G-08 | Policy validation ranges; effect of policy edits on existing PIRs; when `reviewRequired` is evaluated; severity changed to one without due period; `reminderBusinessDaysBefore ≥ dueBusinessDays`. | POL-103, 201..205, DUE-209, DUE-211 |
| G-09 | Owner fallback when incident has no IC; deactivated owner. | GEN-208, EDIT-210 |
| G-10 | Tag vocabulary: are unknown tags auto-added; does rename/merge rewrite published PIRs; rename request body. | CF-201, CF-205 |
| G-11 | Validation limits and codes: max Markdown/comment size, missing `If-Match` status, empty bodies, `from > to`; `ValidationException` HTTP code (400 assumed); generate success code (200 vs 201); no-op owner change. | EDIT-103, 202, 206, CMT-102, ARC-104, NFR-014 |
| G-12 | Pre-fill failure of a source module during generation; refresh semantics for `FREE_TEXT`. | GEN-114, EDIT-111 |
| G-13 | Restricted external export by a non-viewer: §3.9/§7 say 403, AC24 says 404. Also whether an Admin without `canView` passes (§3.9 "Admin or member"). | EXP-102, EXP-207 |
| G-14 | API behaviour when an export target has no `PirDocExporter` (spec only says option hidden). | EXP-107 |
| G-15 | AI draft: overwrite of edited text, accept on non-AI section, drafter absent, how unaccepted AI text is marked in exports. | AI-102, AI-201, AI-202, EXP-209 |
| G-16 | Archive: accent-insensitive search not implied by `english` config; `from`/`to` inclusivity; tag filter case. | ARC-210, ARC-211, ARC-215 |
| G-17 | "Awaiting my review" tab needs a reviewer filter that `GET /pirs` does not list. | QRY-204 |
| G-18 | `PastIncidentSource`: 12-month boundary; whether draft PIR summaries are returned to Viewers. `PirQuery.page` restricted handling (system read). | QRY-201, QRY-202 |
| G-19 | §3.3 "Only if `reviewRequired = false` (always true in MVP)" is ambiguous wording; read as "in MVP the condition always holds". MVP event list omits `PirStatusChanged`. | PUB-001, EVT-016 |
| G-20 | Push of events for restricted incidents relies on `app` filtering by `canView` (A-4); not specified in pir. | EVT-018 |
| G-21 | Reminder content (incident title) for restricted incidents sent via email/Slack — leakage rules unspecified. | DUE-005 |
| G-22 | Retention specifics (what happens to `ExternalDocRef`, exported copies). | ARC-212 |

Assumptions used in tests are labelled "Assumption:" inline and must be confirmed before implementation.
