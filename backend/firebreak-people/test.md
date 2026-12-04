# firebreak-people — Test Plan

**Module:** `firebreak-people` (`com.firebreak.people`) **Source:** specs.md (module), requirement.md v0.3 **Status:** Draft **Date:** 2026-12-03

Secondary sources: `backend/firebreak-common/specs.md` (ApiError, exception mapping, events, `RequestContext`, ids), `docs/open-questions.md` (decision IDs).

> **Decision-ID convention.** `requirement.md` §12 and `docs/open-questions.md` both use IDs `D1`–`D3` for different decisions. In this plan, `Req-D2` = requirement.md §12 D2 ("on-call from integrations only; direct paging built in"); bare `D1`, `D2`, `D3`, `A7`, `C6`, `C7`, `H4`, `I2`, `I3`, `K3` = open-questions.md decisions, as used in specs.md §3–§12. See Gap G-01.

---

## 1. Scope and approach

### 1.1 Under test

- Role definitions per org: built-in IC / COMMS_LEAD / SCRIBE / TECH_LEAD, custom roles, archive, incident-type defaults [v1] (specs §3.1, `RoleDefinitionService`, `/incident-roles`).
- Role assignment, reassignment, unassignment, handover with note, declarer → IC default (specs §3.2, `RoleAssignmentService`, `/incidents/{id}/roles…`).
- Participants and sessions, join sources, seatless flag (specs §3.3, `ParticipantService`).
- On-call lookup via `OnCallProvider` SPI, owning-team fallback, broken-reference warning, lookup cache (specs §3.4, §3.6, §3.6a, `OnCallService`).
- Paging (person / team / service), routing, direct channels, NFR-02 fallback, channel-by-channel ack timeout, acknowledgements, cancellation, declaration paging and idempotency (specs §3.4, `PagingService`).
- Provisional paged users without an account (A7) and seatless participation (FR-ADM-06) (specs §3.4a).
- Reaction to `IncidentDeclared` / `IncidentStateChanged`; non-reaction to `AffectedServicesChanged` / `IncidentSeverityChanged` (specs §6).
- `PeopleSettings` (specs §3.6).
- Shift handovers [v1], fatigue indicators [Later], `ResponderLoadQuery` [Later], `PeopleBulkQuery` [v1].
- REST API (specs §7), events published (specs §5), frontend components (specs §8) at E2E level.

### 1.2 Out of scope (owned elsewhere; only the people side of the contract is tested)

- On-call schedules, rotations and escalation-policy execution inside PagerDuty / Opsgenie / Grafana OnCall (external, Req-D2).
- Real SMS / voice / push / Slack sending and tool API calls (`integrations` implements the SPIs; stubbed here).
- Service catalog content (`catalog`), users / teams / contact methods / seats / RBAC (`admin`), incident membership and `IncidentAccess` logic (`incident`), checklist templates and completion (`actions`), timeline entries and TTA computation (`timeline`), responder-load dashboard UI (`reporting`).

### 1.3 Test levels

| Level | Meaning | Tooling (expected) |
|-------|---------|--------------------|
| Unit | Domain rules, state machine, routing decisions, with fakes | JUnit 5, fake `Clock` |
| Int | Module-level with Spring Modulith `@ApplicationModuleTest`, stubbed SPIs and stubbed `admin` / `catalog` / `incident` / `context` APIs, event capture via `PublishedEvents` / `Scenario` | Spring Modulith test |
| API | REST through `firebreak-app` with real auth, exception → HTTP mapping, `ApiError` body | MockMvc / RestAssured |
| Contract | Event payload shape and SPI call contracts (published and consumed) | JSON schema / record assertions |
| E2E | Browser flows on the web app (`features/people`) | Playwright, axe-core |
| NFR | Latency, load, resilience, accessibility, audit coverage | Gatling / k6, chaos stubs |

### 1.4 Test ID scheme

`TC-PPL-<AREA>-NNN`. Areas: `ROLEDEF` role definitions, `ROLE` assignment/handover, `DECL` declaration handling, `PART` participants, `ONCALL` on-call lookup, `PAGE` paging/routing, `FALLBACK` direct channels/fallback/ack timeout, `ACK` acknowledgements, `SEAT` provisional & seatless users, `END` incident end/re-open, `SET` settings, `ACC` access & tenancy, `SHIFT` shift handover [v1], `FAT` fatigue [Later], `LOAD` load/bulk queries, `UI` frontend, `EVT` event contracts, `NFR` non-functional. Tests labelled **Assumption:** assert behaviour the spec does not state; each links to a gap in §7.

### 1.5 Test data and fixtures

| Fixture | Content |
|---------|---------|
| Orgs | `org-A` (main), `org-B` (isolation checks); `org-new` created fresh per test for seeding checks |
| Users (org-A) | `alice` Admin; `bob`, `carol`, `dan` Responder; `vera` Viewer; `rita` Responder deactivated; `nick` Responder with **no contact methods**; `uma` Responder with unicode name "Ümit 山田 🚒"; `zoe` (org-B) Responder |
| Contact methods | from `admin.api.Directory` (I3): bob SMS+VOICE phone; carol SMS only; nick none; push registrations stubbed in integrations fake (I2) |
| Teams | `team-pay` (escalationContactIds=[bob], leadIds=[carol], members bob,carol,dan); `team-leads` (no contacts, leadIds=[carol]); `team-flat` (no contacts, no leads, members dan, rita(deactivated)); `team-empty` (no members); `team-pd` with PagerDuty on-call reference |
| Services (`catalog` stub, A3) | `svc-pd` → PAGERDUTY ref; `svc-og` → OPSGENIE ref; `svc-gr` → GRAFANA_ONCALL ref; `svc-none` → no ref, owner team-pay; `svc-broken` → PAGERDUTY ref the tool reports as not found; `svc-orphan` → no ref, no owning team |
| Incidents | `INC-1` open, public; `INC-R` open, restricted, members alice, bob; `INC-RES` resolved; `INC-B` in org-B |
| `StubOnCallProvider` (per tool) | Configurable: `isConnected`, `currentOnCall` responders (with/without email, matching/non-matching users, empty), latency (0 s / 2.9 s / 3.1 s / hang), exceptions, "reference not found", `trigger` returning `providerRef`, `resolve` recorder |
| `StubDirectPageChannel` (PUSH/SLACK/SMS/VOICE) | Configurable `isAvailable`, `deliver` result (OK / FAILED / exception / latency), call recorder |
| Other stubs | `admin` Directory / AccessPolicy / `PagedParticipation` (`provisionPagedUser`, `grantPagedParticipation`, `endPagedParticipation`) spies; `incident` `IncidentAccess` + `IncidentMembershipService` spy; `context` `CurrentStateService` / `HypothesisService` stubs; fake `Clock` for timeouts, cache TTL, fatigue |
| Auth | Session tokens per user; signed ack tokens (valid, tampered, other page, expired); system caller identity for `PeopleBulkQuery` |

---

## 2. Test cases

### 2.1 Role definitions (ROLEDEF)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ROLEDEF-001 | New org lists four built-in roles | `org-new`, no prior access | Viewer `GET /api/v1/incident-roles` | 200; exactly keys `IC`, `COMMS_LEAD`, `SCRIBE`, `TECH_LEAD`; each `builtIn=true`, `archived=false`, non-empty `name` and `description` | API | AC1, §3.1, FR-PPL-01 |
| TC-PPL-ROLEDEF-002 | Built-ins seeded on first access only once | `org-new` | Call `list(org,false)` three times | Always 4 built-ins; no duplicate rows; `AuditEvent(CREATED)` for seeding at most once per role | Int | §3.1 |
| TC-PPL-ROLEDEF-003 | Admin creates custom role | org-A, Admin alice | `POST /incident-roles {name:"Customer Liaison", description:"Talks to key accounts"}` | 201; `builtIn=false`, slug `key` unique in org, `archived=false`; `AuditEvent(entityType=RoleDefinition, action=CREATED)`; no feature event published | API | AC1, FR-ADM-01, §5 |
| TC-PPL-ROLEDEF-004 | Admin edits custom role | custom role exists | `PUT /incident-roles/{id} {name, description}` | 200; values updated; `AuditEvent(UPDATED)` with before/after | API | AC1, NFR-07 |
| TC-PPL-ROLEDEF-005 | Admin renames and re-describes a built-in | org-A | `PUT /incident-roles/{icId} {name:"Incident Lead", description:"…"}` | 200; `name` changed; `key` still `IC`; `builtIn=true` | API | §3.1 |
| TC-PPL-ROLEDEF-006 | Admin archives custom role | custom role exists | `DELETE /incident-roles/{id}` | 2xx; `archived=true`; `list(includeArchived=false)` omits it; `AuditEvent(UPDATED or DELETED)` | API | AC1, §3.1 |
| TC-PPL-ROLEDEF-007 | includeArchived lists archived roles | one archived custom role | `list(org, true)` | Archived role present with `archived=true` | Int | §4.1 |
| TC-PPL-ROLEDEF-008 | Archived role stays readable on past incident | INC-1 had role R assigned; R then archived | `GET /incidents/INC-1/roles/history` | 200; history rows show R's `roleId`, `key`, `name` | API | §3.1 |
| TC-PPL-ROLEDEF-009 | List respects sortOrder | roles with sortOrder 3,1,2 | `GET /incident-roles` | Returned ordered by `sortOrder` ascending | API | §3.1 |
| TC-PPL-ROLEDEF-010 | [v1] Role scoped to incident types | Custom role with `incidentTypeIds={outage}` | `defaultsForType(org, outage)`, `defaultsForType(org, security)` | Role in first list, absent from second | Int | FR-DEC-06, §3.1 [v1] |
| TC-PPL-ROLEDEF-011 | [v1] Empty incidentTypeIds = all types | Role with `incidentTypeIds={}` | `defaultsForType` for every seeded type | Role returned for each type | Int | §3.1 [v1] |
| TC-PPL-ROLEDEF-012 | No checklist reference stored in people | Any role | Inspect `RoleDefinition` record / REST payload | No checklist id field; `RoleDefinitionId` is the only link actions needs | Contract | §3.1 design decision, A4 |
| TC-PPL-ROLEDEF-013 | Unicode name/description round-trip | Admin | Create role `name:"Ansprechpartner — 対応 🚒"` | Stored and returned byte-identical; slug key valid | API | §3.1 |
| TC-PPL-ROLEDEF-014 | Role definition change emits AuditEvent only | Admin edits role | Capture events | Exactly one `AuditEvent`; no `IncidentEvent`; nothing pushed to clients | Int | §5 |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ROLEDEF-020 | Built-in cannot be archived | org-A | Admin `DELETE /incident-roles/{scribeId}` | 4xx (**Assumption:** 409 `ConflictException`, `ApiError.code` set); role unchanged `archived=false`; no AuditEvent | API | AC1, §3.1, G-05 |
| TC-PPL-ROLEDEF-021 | IC key is fixed | org-A | Admin `PUT /incident-roles/{icId}` with `key:"BOSS"` | Key unchanged (`IC`); **Assumption:** 422 `ValidationException` or field ignored | API | §3.1, G-05 |
| TC-PPL-ROLEDEF-022 | Duplicate key in org rejected | custom key `liaison` exists | `POST` with key/slug `liaison`; and with `IC` | 409 `ConflictException`; no new row | API | §3.1 |
| TC-PPL-ROLEDEF-023 | Blank name rejected | Admin | `POST {name:"", description:"x"}` | 422; `ApiError.details[]` names `name` | API | §3.1, common ApiError |
| TC-PPL-ROLEDEF-024 | Responder cannot create role | bob Responder | `POST /incident-roles` | 403 `ForbiddenException`; nothing created; no AuditEvent | API | §7 |
| TC-PPL-ROLEDEF-025 | Viewer cannot edit or archive | vera Viewer | `PUT` and `DELETE /incident-roles/{id}` | 403 for both | API | §7 |
| TC-PPL-ROLEDEF-026 | Unauthenticated list | no session | `GET /incident-roles` | 401 `ApiError` | API | §7 |
| TC-PPL-ROLEDEF-027 | Edit unknown role | Admin | `PUT /incident-roles/{random}` | 404 `NotFoundException` | API | common §3.6 |
| TC-PPL-ROLEDEF-028 | Cross-org role edit hidden | role in org-B | org-A Admin `PUT`/`DELETE` on it | 404 (not 403); org-B role unchanged | API | NFR-08 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ROLEDEF-030 | Same custom key in two orgs | org-A, org-B | Each creates `liaison` | Both 201; keys unique per org only | API | §3.1 |
| TC-PPL-ROLEDEF-031 | Concurrent create of same key | org-A | Two parallel `POST` same name | Exactly one 201, other 409; one row | Int | §3.1 |
| TC-PPL-ROLEDEF-032 | Concurrent first-access seeding | `org-new` | 10 parallel `GET /incident-roles` | All 200; exactly 4 built-ins persisted | Int | §3.1 |
| TC-PPL-ROLEDEF-033 | Archive already-archived role | archived custom role | `DELETE` again | **Assumption:** idempotent 2xx, no second AuditEvent | API | G-05 |
| TC-PPL-ROLEDEF-034 | Assign an archived role | archived role R | `PUT /incidents/INC-1/roles/{R}` | **Assumption:** 422; no assignment; no event | API | G-06 |
| TC-PPL-ROLEDEF-035 | Name / description length limits | Admin | name 10,000 chars | **Assumption:** 422 above a documented max | API | G-07 |
| TC-PPL-ROLEDEF-036 | [v1] Unknown incidentTypeId | Admin | `PUT {incidentTypeIds:[random]}` | **Assumption:** 422 | API | G-08 [v1] |
| TC-PPL-ROLEDEF-037 | Built-in renamed to a custom role's name | custom "Liaison" | Rename SCRIBE to "Liaison" | **Assumption:** 200 (uniqueness is on key, not name) | API | §3.1 |
| TC-PPL-ROLEDEF-038 | [v1] Archived role excluded from type defaults | archived role with `incidentTypeIds={}` | `defaultsForType` | **Assumption:** not returned | Int | G-06 [v1] |

### 2.2 Role assignment, reassignment, unassignment and handover (ROLE)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ROLE-001 | Assign empty role | INC-1, COMMS_LEAD empty, bob canEdit | `PUT /incidents/INC-1/roles/{commsId} {userId: bob}` | 200; view `kind=ASSIGNED`, `assignedBy`=caller actor, `assignedAt` set; `RoleAssigned(roleKey=COMMS_LEAD,userId=bob,previousUserId=null,kind=ASSIGNED)`; AuditEvent | API | FR-PPL-02, §5 |
| TC-PPL-ROLE-002 | Reassign held role with note | COMMS_LEAD held by bob | `PUT … {userId: carol, note:"bob off shift"}` | 200; bob row `endedAt` set, `endedReason=REPLACED`; new row `kind=REASSIGNED`, `handoverNote` stored; `RoleAssigned(previousUserId=bob,kind=REASSIGNED,note)`; exactly one active holder | API | AC3, §3.2 |
| TC-PPL-ROLE-003 | Reassign without note allowed | held by bob | `PUT … {userId: carol}` | 200; `handoverNote=null` | API | §3.2 |
| TC-PPL-ROLE-004 | Assign non-participant makes participant | carol not participant | Assign SCRIBE to carol | `ParticipantJoined(userId=carol, joinSource=ROLE)`; session open | Int | §3.2 |
| TC-PPL-ROLE-005 | Assign existing participant | bob participant | Assign TECH_LEAD to bob | No new session; no `ParticipantJoined` | Int | §3.3 |
| TC-PPL-ROLE-006 | One person holds several roles | bob IC | Assign SCRIBE to bob | Both active; `GET /roles` lists bob in IC and SCRIBE | API | §3.2 |
| TC-PPL-ROLE-007 | Handover by holder with note | SCRIBE held by bob | bob `POST …/roles/{scribeId}/handover {toUserId: carol, note:"notes in doc"}` | 200; bob row ended `REPLACED`; new `kind=HANDOVER` with note; `RoleHandedOver(fromUserId=bob,toUserId=carol,note,shiftHandoverId=null)`; history shows from, to, note, time | API | AC4, FR-PPL-02 |
| TC-PPL-ROLE-008 | IC hands over a role they do not hold | IC alice, SCRIBE bob | alice handover SCRIBE to dan | 200 | API | §7 |
| TC-PPL-ROLE-009 | Admin hands over any role | alice Admin, not holder/IC | handover TECH_LEAD | 200 | API | §7 |
| TC-PPL-ROLE-010 | Unassign non-IC role | SCRIBE held by bob | `DELETE /incidents/INC-1/roles/{scribeId}` | 2xx; row `endedReason=UNASSIGNED`; `RoleUnassigned(userId=bob)`; slot empty in `GET /roles`; bob remains participant | API | §3.2, §5 |
| TC-PPL-ROLE-011 | Current holders plus empty slots | 2 of 4 roles filled + 1 custom | `GET /incidents/INC-1/roles` | One entry per non-archived role; filled show holder; others empty | API | §7 |
| TC-PPL-ROLE-012 | History lists all rows with notes | assign → reassign → handover | `GET …/roles/history` | 3 rows in `assignedAt` order with kind, note, endedAt, endedReason | API | §3.2, FR-DOC-05 |
| TC-PPL-ROLE-013 | holderOf by key | COMMS_LEAD held by bob | `holderOf(INC-1,"COMMS_LEAD")`, then unassign, repeat | `Optional[bob]`, then `Optional.empty()` | Int | §4.1 |
| TC-PPL-ROLE-014 | IC handover on open incident | IC alice | alice handover IC to bob with note | 200; exactly one active IC (bob) | API | §3.2 |
| TC-PPL-ROLE-015 | Role holder in restricted incident becomes member | INC-R, carol not member | alice assigns SCRIBE to carol | `IncidentMembershipService.addMember(INC-R, carol, ROLE_ASSIGNED)` called; carol `GET /incidents/INC-R/roles` → 200 | Int | A1, FR-DEC-07 |
| TC-PPL-ROLE-016 | Assign custom role | custom `liaison` | Assign to bob | `RoleAssigned.roleKey="liaison"` | Int | §5 |
| TC-PPL-ROLE-017 | Slack command assigns role | integrations calls `assign` with UserActor | Call service API | Same state and events as REST; actor = Slack user | Int | §6 inbound |
| TC-PPL-ROLE-018 | First assign with note | empty role | `PUT {userId, note:"x"}` | Note stored; `RoleAssigned.note="x"` | API | §4.1 |
| TC-PPL-ROLE-019 | Reassign IC from declarer | IC alice `DEFAULT_DECLARER` | Reassign to bob | alice row ended `REPLACED`; new `REASSIGNED`; `previousUserId=alice` | Int | §3.2 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ROLE-030 | Unassign IC on open incident | INC-1 open, IC alice | `DELETE /incidents/INC-1/roles/{icId}` | 409 `ConflictException` `ApiError`; IC still alice; no `RoleUnassigned`; no AuditEvent | API | AC5, §3.2, §7 |
| TC-PPL-ROLE-031 | Handover without note | SCRIBE held by bob | `POST …/handover {toUserId: carol}` | 422 `ValidationException`; `details[]` names `note`; no change; no event | API | AC4, §7 |
| TC-PPL-ROLE-032 | Handover with whitespace note | held by bob | `note:"   "` | **Assumption:** 422 | API | G-07 |
| TC-PPL-ROLE-033 | Handover by non-holder, non-IC Responder | SCRIBE bob, IC alice | dan (canEdit) handover SCRIBE | 403; no change | API | §7 |
| TC-PPL-ROLE-034 | Assign without edit rights | vera Viewer, not paged, public INC-1 | `PUT …/roles/{scribeId}` | 403 | API | §7 |
| TC-PPL-ROLE-035 | Assign unknown user | | `PUT {userId: random}` | **Assumption:** 422 (or 404) `ApiError`; no assignment | API | G-09 |
| TC-PPL-ROLE-036 | Assign user from another org | | `PUT {userId: zoe}` | **Assumption:** 422/404; no assignment; no org-B data echoed | API | NFR-08, G-09 |
| TC-PPL-ROLE-037 | Unknown roleId | | `PUT /incidents/INC-1/roles/{random}` | 404 | API | §7 |
| TC-PPL-ROLE-038 | Role of other org | role from org-B | `PUT` on INC-1 | 404 | API | NFR-08 |
| TC-PPL-ROLE-039 | Unknown incident | | `PUT /incidents/{random}/roles/{icId}` | 404 | API | §7 |
| TC-PPL-ROLE-040 | Missing userId | | `PUT {}` | 422 | API | common ApiError |
| TC-PPL-ROLE-041 | Unassign empty role | SCRIBE empty | `DELETE …/roles/{scribeId}` | **Assumption:** idempotent 2xx, no event (or 404) | API | G-10 |
| TC-PPL-ROLE-042 | Handover of role with no holder | TECH_LEAD empty | `POST …/handover {toUserId, note}` | **Assumption:** 409 (nothing to hand over) | API | G-10 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ROLE-050 | Re-assign same user | SCRIBE held by bob | `PUT {userId: bob}` | **Assumption:** 200 no-op; no new row; no `RoleAssigned` | API | G-11 |
| TC-PPL-ROLE-051 | Handover to self | SCRIBE held by bob | bob handover to bob | **Assumption:** 422 | API | G-11 |
| TC-PPL-ROLE-052 | Two people claim empty IC concurrently | IC empty (non-user declaration) | bob and carol `PUT …/roles/{icId}` with own id in parallel | Never two active IC rows; second request either 409 (per §7 "second active holder") or applied as `REASSIGNED` after the first; final state exactly one active IC | Int | §3.2, §7, G-12 |
| TC-PPL-ROLE-053 | Concurrent reassign and unassign | SCRIBE held by bob | parallel `PUT carol` and `DELETE` | Serialized; at most one active; history consistent (each row ended once) | Int | §3.2 |
| TC-PPL-ROLE-054 | Assign deactivated user | rita deactivated | `PUT {userId: rita}` | **Assumption:** 422 | API | G-13 |
| TC-PPL-ROLE-055 | IC holder leaves participant list | IC bob | bob `DELETE /participants/me` | **Assumption:** session closes; IC assignment stays active; UI may warn | Int | G-14 |
| TC-PPL-ROLE-056 | IC holder deactivated in admin mid-incident | IC bob | admin `UserDeactivated(bob)` | **Assumption:** IC stays until reassigned; spec silent | Int | G-14, G-15 |
| TC-PPL-ROLE-057 | Assign role to Viewer not paged | vera Viewer, not paged | Admin assigns SCRIBE to vera on public INC-1 | **Assumption:** allowed, `addMember(ROLE_ASSIGNED)`; seatless flag only applies to page joins | API | G-16 |
| TC-PPL-ROLE-058 | Assignments never deleted | | 5 successive reassigns of SCRIBE | History has 6 rows, 5 ended `REPLACED`, 1 active; no physical delete | Int | §3.2 |
| TC-PPL-ROLE-059 | Unicode and long notes | | Handover note "引き継ぎ — 🚒" and 10,000-char note | Unicode stored verbatim; long note **Assumption:** accepted or 422 at documented max | API | G-07 |
| TC-PPL-ROLE-060 | Assign on Resolved incident | INC-RES | `PUT …/roles/{scribeId}` | **Assumption:** allowed (PIR corrections) or 409; spec silent | API | G-17 |
| TC-PPL-ROLE-061 | Unassign IC after Resolved | INC-RES, IC set | `DELETE …/roles/{icId}` | **Assumption:** 2xx (rule applies only "while the incident is open") | API | §3.2, G-17 |
| TC-PPL-ROLE-062 | Unassign IC after Declined | Declined incident | `DELETE …/roles/{icId}` | **Assumption:** 2xx | API | §3.2 |
| TC-PPL-ROLE-063 | IC empty then set, then unassign | IC empty (system declaration) → assigned bob | `DELETE` IC | 409 ("once an IC is set") | API | §3.2 |

### 2.3 Declaration handling — declarer → IC and declaration paging (DECL)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-DECL-001 | Declarer becomes IC and participant | alice declares via web | Publish `IncidentDeclared(actor=UserActor(alice), declaredBy=alice, affectedServiceIds=[])` | IC assignment `kind=DEFAULT_DECLARER`, `userId=alice`; `RoleAssigned(kind=DEFAULT_DECLARER, roleKey=IC)`; `ParticipantJoined(joinSource=DECLARER)`; AuditEvent | Int | AC2, FR-PPL-02, §6 |
| TC-PPL-DECL-002 | Slack declaration as UserActor | bob declares from Slack | `IncidentDeclared(actor=UserActor(bob), source=SLACK)` | Same as DECL-001 for bob | Int | A1, AC2 |
| TC-PPL-DECL-003 | Two affected services → two declaration pages | svc-pd, svc-og connected | `IncidentDeclared(affectedServiceIds=[svc-pd, svc-og])` | Two pages, `reason=DECLARATION`, `target=SERVICE`; 2× `PageTriggered(reason=DECLARATION)`, 2× `PageDispatched` | Int | AC7, FR-DEC-04 |
| TC-PPL-DECL-004 | Declaration page uses tool escalation policy | svc-pd PagerDuty | Declare with [svc-pd] | `OnCallProvider(PAGERDUTY).trigger(org, ref, msg)` called once; `route=ON_CALL_TOOL`, `tool=PAGERDUTY`, `providerRef` stored; `state=DISPATCHED` | Int | §3.4, FR-PPL-04 |
| TC-PPL-DECL-005 | Declaration without affected services | | Declare with `[]` | No page; IC set | Int | §6 |
| TC-PPL-DECL-006 | Restricted declaration page hides title | INC-R restricted, svc-pd | Declare restricted with [svc-pd] | `PageMessage` has incident id + severity only; no title text anywhere in payload | Int | FR-DEC-07, NFR-08, §3.4 |
| TC-PPL-DECL-007 | Declaration paging grants membership and paged participation | INC-R, svc-pd on-call = carol | Declare | `addMember(INC-R, carol, PAGED)`; `grantPagedParticipation(org, carol, INC-R, pagedAt)` | Int | A1, A2 |
| TC-PPL-DECL-008 | [v1] Default role slots for incident type | role "Security Lead" with `incidentTypeIds={security}` | Declare type=security; `GET /incidents/{id}/roles` | "Security Lead" slot shown (empty); not shown for type=outage | API | FR-DEC-06 [v1], §6 |
| TC-PPL-DECL-009 | Declaration page records severity snapshot | SEV1 | Declare | `severitySnapshot=SEV1`; `triggeredBy` = declaring actor | Int | §3.4 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-DECL-020 | Non-user declarer leaves IC empty | Alert/system declaration | `IncidentDeclared(actor=SystemActor)` | No IC assignment; no `RoleAssigned`; roles view flags "Assign IC"; declaration pages still created | Int | §6, FR-PPL-02 |
| TC-PPL-DECL-021 | Redelivered IncidentDeclared (same eventId) | DECL-003 done | Redeliver identical event | No new pages; no second `RoleAssigned`; no second session; no extra events | Int | AC7, §3.4 Idempotent |
| TC-PPL-DECL-022 | Replay with new eventId | DECL-003 done | Publish copy with new `eventId` | Key `(incidentId, serviceId, DECLARATION)` blocks duplicates: still 2 pages | Int | AC7 |
| TC-PPL-DECL-023 | Severity change does not page | open incident | `IncidentSeverityChanged(SEV3→SEV1)` | No page; no event from people | Int | §6 design decision |
| TC-PPL-DECL-024 | Affected service added → no auto page | open incident | `AffectedServicesChanged(added=[svc-gr])` | No page created by backend; no `PageTriggered` | Int | AC13b, C6, §6 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-DECL-030 | Same service listed twice | | `affectedServiceIds=[svc-pd, svc-pd]` | One page (idempotency key) | Int | §3.4 |
| TC-PPL-DECL-031 | Unknown / deleted service in list | catalog returns not found | Declare with [svc-x] | **Assumption:** that page ends `FAILED` with reason (or skipped); other services paged | Int | G-18 |
| TC-PPL-DECL-032 | One tool down, other up | PagerDuty stub timeout, Opsgenie ok | Declare [svc-pd, svc-og] | svc-og `ON_CALL_TOOL`; svc-pd `FALLBACK_DIRECT` (§2.7); both dispatched | Int | NFR-02 |
| TC-PPL-DECL-033 | Redelivery after IC reassigned | IC moved alice→bob | Redeliver `IncidentDeclared` | IC stays bob; no new DEFAULT_DECLARER row | Int | §3.4 Idempotent |
| TC-PPL-DECL-034 | Manual page to service exists before declaration listener runs | MANUAL page svc-pd | Process `IncidentDeclared` [svc-pd] | **Assumption:** DECLARATION page still created (key includes reason) | Int | G-19 |
| TC-PPL-DECL-035 | Declarer is also the on-call | alice on call for svc-pd | Declare | alice IC + page to alice; single participant session | Int | §3.3 |
| TC-PPL-DECL-036 | Listener partial failure and retry | DB error after first page persisted | Event redelivered by publication registry | Final: exactly one page per service; IC once | Int | common §3.3, AC7 |

### 2.4 Participants (PART)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-PART-001 | Self join | bob canView INC-1 | `POST /incidents/INC-1/participants/me` | 2xx; session `joinedAt`, `joinSource=SELF`; `ParticipantJoined(userId=bob, joinSource=SELF, seatless=false)` | API | FR-PPL-06, §7 |
| TC-PPL-PART-002 | Self leave | bob participant | `DELETE …/participants/me` | 2xx; `leftAt` set; `ParticipantLeft(leaveReason, activeDuration=leftAt−joinedAt)` | API | §5 |
| TC-PPL-PART-003 | Rejoin opens new session | bob left | `POST …/me` again | Two sessions; list shows both join/leave pairs | API | AC15, §3.3 |
| TC-PPL-PART-004 | List shows roles, sessions, activeFor | bob IC, 2 sessions | `GET …/participants` | Per participant: current roles, sessions with `joinedAt`/`leftAt`/`joinSource`, `activeFor`, fatigue flag, `seatless` | API | AC15, §7 |
| TC-PPL-PART-005 | Slack channel join/leave | integrations calls `join(…, CHAT_CHANNEL)` then `leave` | Service calls | Session with `joinSource=CHAT_CHANNEL` opened then closed; events emitted | Int | §6 inbound |
| TC-PPL-PART-006 | isActiveParticipant | | join → check → leave → check | true then false | Unit | §4.1 |
| TC-PPL-PART-007 | Derived values with fake clock | joined 10:00, left 11:00, rejoined 12:00, now 12:30 | `list` | first joined 10:00, last left 11:00, `activeFor=PT30M` | Unit | §3.3 |
| TC-PPL-PART-008 | Seatless paged responder listed | vera acked page | `GET …/participants` | vera `seatless=true`, `joinSource=PAGE_ACK` | API | FR-ADM-06 |
| TC-PPL-PART-009 | Timestamps ISO-8601 UTC | caller in Asia/Kolkata | `GET …/participants` | All times `…Z` UTC | API | common §3.6 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-PART-020 | Join restricted incident without access | dan not member of INC-R | `POST /incidents/INC-R/participants/me` | 404; no session | API | AC16, NFR-08 |
| TC-PPL-PART-021 | Leave when not a participant | bob never joined | `DELETE …/me` | **Assumption:** 404 or idempotent 2xx; no event | API | G-20 |
| TC-PPL-PART-022 | Join other org's incident | zoe (org-B) | `POST /incidents/INC-1/participants/me` | 404 | API | NFR-08 |
| TC-PPL-PART-023 | Unauthenticated | | `GET …/participants` | 401 | API | §7 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-PART-030 | Double join while session open | bob active | `POST …/me` twice | **Assumption:** one open session, one `ParticipantJoined`; unique `(incidentId,userId)` row | API | §3.3, G-20 |
| TC-PPL-PART-031 | Double leave | bob left | `DELETE …/me` again | No second `ParticipantLeft` | API | G-20 |
| TC-PPL-PART-032 | Already joined via SELF, then acks page | bob SELF session | bob acks page | No new session; **Assumption:** `joinSource` of open session unchanged | Int | G-21 |
| TC-PPL-PART-033 | Concurrent join from Slack and web | | parallel `join(CHAT_CHANNEL)` and `POST …/me` | Exactly one open session | Int | §3.3 |
| TC-PPL-PART-034 | Join on Resolved incident | INC-RES | `POST …/me` | **Assumption:** 409 (sessions are closed at end); spec silent | API | G-17 |
| TC-PPL-PART-035 | Unicode names in list | uma participant | `GET …/participants` | Display name "Ümit 山田 🚒" intact | API | — |
| TC-PPL-PART-036 | Leave reason for self leave | | DELETE | **Assumption:** `leaveReason` value is documented (e.g. `LEFT`); only `INCIDENT_ENDED` is named in spec | Contract | G-22 |

### 2.5 On-call lookup (ONCALL)

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ONCALL-001 | PagerDuty service on-call | svc-pd, PD connected, stub returns carol L1, dan L2 | Responder `GET /services/svc-pd/on-call` | 200; `source=PAGERDUTY`; responders name/email/level/until; `fetchedAt`; `stale=false`; no `warning` | API | AC6, FR-PPL-03 |
| TC-PPL-ONCALL-002 | Opsgenie service on-call | svc-og | same | `source=OPSGENIE`, stub responders | API | AC6 |
| TC-PPL-ONCALL-003 | Grafana OnCall service on-call | svc-gr | same | `source=GRAFANA_ONCALL` | API | AC6 |
| TC-PPL-ONCALL-004 | No tool connected → owning team | all `isConnected=false`, svc-none owner team-pay | `GET /services/svc-none/on-call` | `source=OWNING_TEAM_FALLBACK`; responders from `Directory.escalationContacts(org, team-pay)` = [bob]; **Assumption:** `warning=TOOL_NOT_CONNECTED` | API | AC6, D1, §4.1 |
| TC-PPL-ONCALL-005 | Team on-call via team reference | team-pd has PD ref | `GET /teams/team-pd/on-call` | `source=PAGERDUTY`; tool responders | API | §4.1 |
| TC-PPL-ONCALL-006 | Incident on-call with suggestions | INC-1 affected [svc-pd, svc-og]; catalog lists svc-pd dependency svc-gr | `GET /incidents/INC-1/on-call` | One `OnCallAnswer` per affected service + catalog-based suggestions | API | FR-PPL-05, §4.1 |
| TC-PPL-ONCALL-007 | Display cache hit within 60 s | first call at t0 | second call at t0+59 s | Provider not called again; same `fetchedAt` | Int | §3.6 |
| TC-PPL-ONCALL-008 | Cache expires after 60 s | | call at t0+61 s | Provider called; new `fetchedAt` | Int | §3.6 |
| TC-PPL-ONCALL-009 | Responder mapped to user by email | stub email = bob's | lookup | responder `userId=bob`; unknown email → `userId=null` | Int | §4.1 |
| TC-PPL-ONCALL-010 | Tool chosen by service reference | PD and Opsgenie both connected | `GET /services/svc-og/on-call` | Opsgenie provider called; PD not called | Int | A3 |
| TC-PPL-ONCALL-011 | Team without reference, no tool | team-leads | `GET /teams/team-leads/on-call` | `OWNING_TEAM_FALLBACK` with team lead carol | API | D1, §3.6a |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ONCALL-020 | Broken on-call reference | svc-broken, tool says reference not found | `GET /services/svc-broken/on-call` | 200; `warning=REFERENCE_NOT_FOUND`; responders from owning team escalation contacts | API | AC6b, D3 |
| TC-PPL-ONCALL-021 | Viewer cannot use service/team lookup | vera Viewer | `GET /services/svc-pd/on-call`, `GET /teams/team-pay/on-call` | 403 both | API | §7 |
| TC-PPL-ONCALL-022 | Unknown service / team | | `GET /services/{random}/on-call` | 404 | API | §7 |
| TC-PPL-ONCALL-023 | Other org's service | svc in org-B | org-A Responder lookup | 404 | API | NFR-08 |
| TC-PPL-ONCALL-024 | Incident on-call on restricted incident without access | dan, INC-R | `GET /incidents/INC-R/on-call` | 404 | API | AC16 |
| TC-PPL-ONCALL-025 | Tool times out, cache present | cached answer 5 min old, stub hangs | lookup | Returns within ~3 s; **Assumption:** cached responders with `stale=true` | Int | §3.6, NFR-02, G-23 |
| TC-PPL-ONCALL-026 | Tool times out, no cache | stub hangs, empty cache | lookup | **Assumption:** owning-team fallback answer, `stale` or warning set; never 5xx | Int | G-23 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ONCALL-030 | Schedule gap — tool returns nobody | stub returns `[]` | lookup | **Assumption:** `responders=[]`, source = tool; UI shows "no one on call"; no silent fallback | Int | G-24 |
| TC-PPL-ONCALL-031 | SPI call bounded at 3 s | stub latency 2.9 s vs 3.1 s | lookup | 2.9 s: tool answer; 3.1 s: call aborted at 3 s and fallback path used | Int | §4.2 |
| TC-PPL-ONCALL-032 | Service with no owner and no tool | svc-orphan | lookup | **Assumption:** `OWNING_TEAM_FALLBACK` with empty responders and a warning | API | G-25 |
| TC-PPL-ONCALL-033 | Owning team: no contacts → leads → all ACTIVE members | team-leads, team-flat | lookups | team-leads → [carol]; team-flat → [dan] (rita deactivated excluded) | Int | D1, §3.6a |
| TC-PPL-ONCALL-034 | `until` across timezones | stub `until` with +05:30 offset | lookup | Returned normalized to UTC ISO-8601 | API | common §3.6 |
| TC-PPL-ONCALL-035 | Cache not shared across orgs | org-A and org-B services with same external ref | lookups | Each org calls provider with own `OrgId`; no cross-org answer | Int | NFR-08 |
| TC-PPL-ONCALL-036 | Fallback cache max 24 h | cached answer 24 h + 1 min old, tool down | page target | Cache not used; escalation contacts used | Int | §3.6 |
| TC-PPL-ONCALL-037 | Responder without email | stub responder name only | lookup | Shown by name, `userId=null`, no email; no provisional user created by lookup | Int | §3.4a |
| TC-PPL-ONCALL-038 | Unicode responder names | stub "José Müller 田中" | lookup | Name intact | Int | — |

### 2.6 Paging and routing (PAGE)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-PAGE-001 | Page service through tool | svc-pd, bob canEdit | `POST /incidents/INC-1/pages {targetType:SERVICE,targetId:svc-pd,message:"DB down"}` | 2xx `PageView`: `route=ON_CALL_TOOL`, `tool=PAGERDUTY`, `providerRef`, `reason=MANUAL`, recipients = tool on-call, `state=DISPATCHED`, `dispatchedAt`; `PageTriggered` then `PageDispatched(fallback=false)`; AuditEvent | API | FR-PPL-04, §3.4 |
| TC-PPL-PAGE-002 | Page team through team reference | team-pd | `POST … {targetType:TEAM,targetId:team-pd}` | `route=ON_CALL_TOOL`; `trigger` called with team ref from `admin` | API | §3.4 Routing |
| TC-PPL-PAGE-003 | Page person direct with default channels | settings `[PUSH,SMS,VOICE]`, bob | `POST … {targetType:PERSON,targetId:bob}` | `route=DIRECT`; PUSH `deliver` called first; delivery row `(PUSH, bob, attemptedAt, OK)`; `DISPATCHED` | API | §3.4, FR-PPL-04 |
| TC-PPL-PAGE-004 | Page person with explicit channel | | `{…PERSON, channels:[SMS]}` | Only SMS `deliver` called with bob's phone `ContactMethod` from `admin` | API | §3.4, I3 |
| TC-PPL-PAGE-005 | Person mapped to tool user | bob maps to PD user | Page bob | **Assumption:** tool route usable when mapped; rule for choosing tool vs direct documented | Int | FR-PPL-04, G-26 |
| TC-PPL-PAGE-006 | Paged user becomes member + paged participation | INC-R, page carol | alice `POST /incidents/INC-R/pages {PERSON, carol}` | `addMember(INC-R, carol, PAGED)`; `grantPagedParticipation(org, carol, INC-R, pagedAt)`; carol then `GET /incidents/INC-R/roles` → 200 | Int | A1, A2, FR-ADM-06 |
| TC-PPL-PAGE-007 | List pages | 2 pages | `GET /incidents/INC-1/pages` | Each with state, route, recipients, deliveries, acknowledgedBy/At | API | §7 |
| TC-PPL-PAGE-008 | Cancel dispatched tool page | PAGE-001 | `POST …/pages/{id}/cancel` | `state=CANCELLED`, `endedAt`; `OnCallProvider.resolve(org, providerRef)`; `PageCancelled(reason)` | API | §3.4 |
| TC-PPL-PAGE-009 | Cancel triggered (not yet dispatched) page | dispatch executor paused | cancel | `CANCELLED`; no `deliver`/`trigger` afterwards; no `PageDispatched` | Int | §3.4 state machine |
| TC-PPL-PAGE-010 | One-click page for added service | `AffectedServicesChanged` added svc-gr | `POST … {SERVICE, svc-gr}` (from banner) | Normal `reason=MANUAL` page; same flow as PAGE-001 | API | AC13b, C6 |
| TC-PPL-PAGE-011 | No tool connected → service owner escalation contacts | all tools disconnected, svc-none | Page SERVICE svc-none | `route=DIRECT` to bob (team-pay escalation contact) | Int | D1, §3.4 |
| TC-PPL-PAGE-012 | Team page: escalation contacts set | no tool, team-pay | Page TEAM team-pay | Recipients = [bob] only | Int | AC6a |
| TC-PPL-PAGE-013 | Team page: no contacts → leads | no tool, team-leads | Page TEAM | Recipients = [carol] | Int | AC6a |
| TC-PPL-PAGE-014 | Team page: no leads → all ACTIVE members | no tool, team-flat | Page TEAM | Recipients = [dan]; rita (deactivated) not paged | Int | AC6a, §3.6a |
| TC-PPL-PAGE-015 | Broken reference page falls back | svc-broken | Page SERVICE | Lookup `warning=REFERENCE_NOT_FOUND`; page goes DIRECT to owning team escalation contacts; dispatched | Int | AC6b, D3 |
| TC-PPL-PAGE-016 | Restricted incident page message | INC-R | Page with `message` | Outbound `PageMessage` contains id + severity, no title; custom `message` **Assumption:** handling per G-27 | Int | FR-DEC-07, NFR-08 |
| TC-PPL-PAGE-017 | Severity snapshot and triggeredBy | SEV2 | Page | `severitySnapshot=SEV2`, `triggeredBy` = caller actor, `triggeredAt` set | Int | §3.4 |
| TC-PPL-PAGE-018 | Slack command pages | integrations calls `PagingService.page` | | Same as REST; actor = Slack user | Int | §6 inbound |
| TC-PPL-PAGE-019 | PUSH passes user, not contact | | Page bob channels [PUSH] | `DirectPageChannel(PUSH).deliver` receives bob's user reference; integrations resolves web-push registrations; no native-app channel exists | Contract | I2, I3, §4.2 |
| TC-PPL-PAGE-020 | Page audited | | Page | `AuditEvent(entityType=Page, CREATED)` with recipients in `after` | Int | NFR-07 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-PAGE-030 | Page without edit rights | vera Viewer, public INC-1, not paged | `POST /incidents/INC-1/pages` | 403; no page; no SPI call | API | §7 |
| TC-PPL-PAGE-031 | Invalid targetType | | `{targetType:"ROBOT"}` | 422 | API | §7 |
| TC-PPL-PAGE-032 | Unknown target id | | `{PERSON, random}` | 422/404 `ApiError`; no page | API | §7 |
| TC-PPL-PAGE-033 | Target in other org | | `{PERSON, zoe}` / `{SERVICE, org-B svc}` | 422/404; no page; no SPI call | API | NFR-08 |
| TC-PPL-PAGE-034 | Invalid channel | | `{PERSON, bob, channels:["EMAIL"]}` | 422 | API | §3.4 |
| TC-PPL-PAGE-035 | All routes fail | tool down, no cache, escalation contacts' channels all fail | Page SERVICE | `state=FAILED`; `PageFailed(reason)`; no `PageDispatched`; deliveries list each failed attempt | Int | §3.4 state machine |
| TC-PPL-PAGE-036 | Cancel acknowledged page | page ACKNOWLEDGED | `POST …/cancel` | **Assumption:** 409; state unchanged | API | G-28 |
| TC-PPL-PAGE-037 | Cancel page via wrong incident | page on INC-1 | `POST /incidents/INC-2/pages/{id}/cancel` | 404 | API | §7 |
| TC-PPL-PAGE-038 | Page on restricted incident without access | dan, INC-R | `POST /incidents/INC-R/pages` | 404 | API | AC16 |
| TC-PPL-PAGE-039 | Cancel without edit rights | vera | `POST …/cancel` | 403 | API | §7 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-PAGE-050 | Double manual page same person | | Two `POST {PERSON,bob}` 1 s apart | **Assumption:** two independent pages (only DECLARATION pages are idempotent) | API | §3.4, G-29 |
| TC-PPL-PAGE-051 | Client retry of same POST | network retry | identical POST twice | **Assumption:** no idempotency key → two pages; document | API | G-29 |
| TC-PPL-PAGE-052 | Person without contact methods | nick, channels [SMS, VOICE] | Page nick | Each delivery `result=FAILED` with error; page `FAILED`; `PageFailed` | Int | §3.4, G-30 |
| TC-PPL-PAGE-053 | Deactivated person | rita | Page rita | **Assumption:** 422; no delivery | API | G-13 |
| TC-PPL-PAGE-054 | Team with no members, no tool | team-empty | Page TEAM | **Assumption:** `FAILED` with reason "no recipients" | Int | G-30 |
| TC-PPL-PAGE-055 | Escalation contact deactivated | contactIds include rita | Page team | **Assumption:** rita skipped; others paged | Int | G-13 |
| TC-PPL-PAGE-056 | Tool responder without email | stub responder name only | Page SERVICE | Recipient `(userId=null, displayName, externalRef)`; paged via tool only; no `provisionPagedUser` | Int | §3.4a |
| TC-PPL-PAGE-057 | Paged person already participant | bob active | Page and ack | No duplicate session | Int | §3.3 |
| TC-PPL-PAGE-058 | Concurrent cancel and ack | DISPATCHED page | parallel cancel + ack | Exactly one terminal state; one of `PageCancelled` / `PageAcknowledged`, never both | Int | §3.4 |
| TC-PPL-PAGE-059 | Page on Resolved incident | INC-RES | `POST /incidents/INC-RES/pages` | **Assumption:** 409; spec silent | API | G-17 |
| TC-PPL-PAGE-060 | channels for SERVICE target | | `{SERVICE, svc-pd, channels:[SMS]}` | **Assumption:** ignored for tool route; used only for DIRECT/fallback | API | G-31 |
| TC-PPL-PAGE-061 | Unicode / long message | | message "サービス停止 🔥" × 1000 | Unicode preserved; **Assumption:** length limit documented, SMS truncation done by integrations | Int | G-07 |
| TC-PPL-PAGE-062 | Caller pages themselves | bob pages bob | | **Assumption:** allowed | API | — |
| TC-PPL-PAGE-063 | Large team fallback | team of 200 ACTIVE members, no tool, no leads/contacts | Page TEAM | All 200 paged; dispatched within 10 s (see NFR-001) | Int | D1, NFR-04 |

### 2.7 Direct channels, fallback and ack timeout (FALLBACK)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-FALLBACK-001 | Tool timeout → SMS + voice to cached on-call | svc-pd cached on-call [carol] (10 min old); PD `trigger` hangs | Page SERVICE svc-pd | `trigger` aborted at 3 s; `route=FALLBACK_DIRECT`; SMS and VOICE `deliver` to carol; `PageDispatched(fallback=true, route=FALLBACK_DIRECT)`; `dispatchedAt − triggeredAt ≤ 10 s` | Int | AC9, NFR-02, §3.4 |
| TC-PPL-FALLBACK-002 | Tool error, no cache → escalation contacts | PD `trigger` throws; no cache; owner team-pay | Page SERVICE svc-pd | `FALLBACK_DIRECT`; SMS + VOICE to bob | Int | §3.4 Tool down, D1 |
| TC-PPL-FALLBACK-003 | Slack fails → SMS still sent | Person page bob `channels:[SLACK]`; SLACK `deliver` FAILED | Page | Delivery `(SLACK, FAILED, error)`; SMS (and VOICE) delivered to bob; `PageDispatched.fallback=true` | Int | AC10, NFR-02 |
| TC-PPL-FALLBACK-004 | Push fails → SMS + voice | `channels:[PUSH]`, PUSH fails | Page bob | SMS + VOICE attempted | Int | §3.4 Direct channels |
| TC-PPL-FALLBACK-005 | Channel-by-channel ack timeout (5 min) | new org defaults; channels `[PUSH,SMS,VOICE]`; fake clock | Page bob at T0, never ack | T0 PUSH; T0+5 min SMS; T0+10 min VOICE; T0+15 min `state=UNACKNOWLEDGED`, `PageUnacknowledged`; `endedAt` set | Int | AC12, D2, §3.4 |
| TC-PPL-FALLBACK-006 | Ack stops escalation | as FALLBACK-005 | Ack at T0+7 min | `ACKNOWLEDGED`; no VOICE delivery; no `PageUnacknowledged` | Int | §3.4 |
| TC-PPL-FALLBACK-007 | Custom ack timeout | `directAckTimeout=PT2M` | Page bob, no ack | Escalations at +2, +4; UNACKNOWLEDGED at +6 min | Int | §3.6 |
| TC-PPL-FALLBACK-008 | Tool pages not re-escalated | PD page DISPATCHED | Advance clock 1 h with no ack | State remains `DISPATCHED`; no direct `deliver` calls; no `PageUnacknowledged` | Int | §3.4 design decision |
| TC-PPL-FALLBACK-009 | Late SMS undelivered triggers next channel | SMS `deliver` returned OK | `recordDeliveryStatus(page, SMS, UNDELIVERED, "carrier")` | Delivery row updated with error; next channel (VOICE) attempted immediately | Int | §4.1 |
| TC-PPL-FALLBACK-010 | Paging works with Slack entirely down | SLACK `isAvailable=false`; settings `[SLACK,SMS]` | Page bob | SLACK skipped; SMS delivered; page dispatched | Int | NFR-01, NFR-02, §10 |
| TC-PPL-FALLBACK-011 | Unavailable channel skipped | PUSH `isAvailable=false` | Page bob default channels | First attempt is next available channel | Int | §4.2 |
| TC-PPL-FALLBACK-012 | Escalation order follows `defaultDirectChannels` | settings `[SMS,VOICE,PUSH]` | Page bob, no channels in request | Attempts SMS → VOICE → PUSH at timeout intervals | Int | §3.6 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-FALLBACK-020 | All direct channels fail | every channel FAILED | Page bob | `FAILED`; `PageFailed(reason)`; all attempts in `deliveries` | Int | §3.4 |
| TC-PPL-FALLBACK-021 | Delivery status for unknown page | | `recordDeliveryStatus(randomPageId, SMS, FAILED)` | **Assumption:** `NotFoundException`; no side effects | Int | G-32 |
| TC-PPL-FALLBACK-022 | DELIVERED status does not escalate | | `recordDeliveryStatus(page, SMS, DELIVERED)` | Delivery updated; no new channel attempt | Int | §4.1 |
| TC-PPL-FALLBACK-023 | Fallback recipient without phone | cached on-call = nick | tool down | SMS & VOICE FAILED; **Assumption:** move to escalation contacts or `FAILED` | Int | G-30 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-FALLBACK-030 | Ack exactly at timeout boundary | T0+5:00.000 | Ack and timer fire same instant | Deterministic: either ACKNOWLEDGED with no SMS, or SMS sent then ACKNOWLEDGED; never UNACKNOWLEDGED after ack | Int | G-33 |
| TC-PPL-FALLBACK-031 | Late failure after ack | page ACKNOWLEDGED | `recordDeliveryStatus(SMS, UNDELIVERED)` | Recorded; no new channel | Int | §4.1 |
| TC-PPL-FALLBACK-032 | Late failure after cancel | page CANCELLED | `recordDeliveryStatus` | Recorded; no new channel | Int | §4.1 |
| TC-PPL-FALLBACK-033 | Single-channel list | `channels:[SMS]` | no ack | After 5 min `UNACKNOWLEDGED` | Int | D2 |
| TC-PPL-FALLBACK-034 | No duplicate SMS when Slack fails and SMS is next in order | `channels:[SLACK,SMS,VOICE]`, SLACK fails | Page | **Assumption:** SMS sent once (not twice at T0 and at T0+5) | Int | G-34 |
| TC-PPL-FALLBACK-035 | Settings changed mid-page | page waiting on PUSH | Admin changes timeout to 10 min | **Assumption:** in-flight page keeps the timeout snapshot at trigger | Int | G-35 |
| TC-PPL-FALLBACK-036 | Restart during ack wait | page waiting, app restarted | Advance clock past timeout | Escalation still happens (timer persisted / rescheduled) | Int | G-35 |
| TC-PPL-FALLBACK-037 | Tool recovers after fallback | tool timed out, fallback sent | Tool `trigger` later succeeds | **Assumption:** no second dispatch; page stays `FALLBACK_DIRECT` | Int | G-36 |
| TC-PPL-FALLBACK-038 | 2.9 s tool latency is not a failure | stub 2.9 s | Page | `route=ON_CALL_TOOL`, `fallback=false` | Int | §4.2 |

### 2.8 Acknowledgements (ACK)

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ACK-001 | Ack from tool webhook | PD page DISPATCHED, providerRef P1, responder email = carol | `recordProviderAck(org, PAGERDUTY, P1, who=carol, at)` | `ACKNOWLEDGED`, `acknowledgedBy=carol`, `ackSource=TOOL`, `acknowledgedAt=at`; `PageAcknowledged`; `ParticipantJoined(joinSource=PAGE_ACK)` | Int | AC11, FR-PPL-04 |
| TC-PPL-ACK-002 | Ack from link with signed token | direct page to bob | `POST /api/v1/pages/{id}/acknowledge` with valid token, no session | 2xx; `ackSource=LINK`; acker participant `PAGE_ACK` | API | AC11 |
| TC-PPL-ACK-003 | Ack from web UI session | bob logged in, recipient | `POST /pages/{id}/acknowledge` | 2xx; `ackSource=WEB` | API | AC11 |
| TC-PPL-ACK-004 | Ack via SMS reply / voice keypress / Slack button | integrations calls `acknowledge(page, user, SMS|VOICE|SLACK)` | three pages | `ackSource` matches each | Int | §6 inbound |
| TC-PPL-ACK-005 | Ack grants membership and edit | INC-R, carol paged | carol acks | `addMember(PAGED)` (if not already); carol `PUT /incidents/INC-R/roles/{scribeId}` → 200 | Int | §3.4 Ack side effects, A1 |
| TC-PPL-ACK-006 | Ack cancels pending escalation | direct page waiting | ack | No further channel attempts scheduled | Int | §3.4 |
| TC-PPL-ACK-007 | PageAcknowledged feeds TTA | first ack on incident | ack | `PageAcknowledged.ackAt` equals `acknowledgedAt`; event published once | Contract | C7, A6, FR-DOC-04 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ACK-020 | Tampered token | | Ack with modified signature | **Assumption:** 401/403 `ApiError`; state unchanged | API | G-37 |
| TC-PPL-ACK-021 | Token for another page | token for page A | Ack page B | Rejected; page B unchanged | API | §7 |
| TC-PPL-ACK-022 | Non-recipient session user | dan not a recipient | `POST /pages/{id}/acknowledge` | **Assumption:** 403 (404 if incident restricted and dan not member) | API | §7, G-37 |
| TC-PPL-ACK-023 | Ack cancelled page | page CANCELLED | Ack | **Assumption:** 409; state unchanged; no `PageAcknowledged` | API | G-38 |
| TC-PPL-ACK-024 | Late ack on UNACKNOWLEDGED page | page UNACKNOWLEDGED | Ack link | **Assumption:** recorded; state → ACKNOWLEDGED or stays; acker becomes participant | Int | G-38 |
| TC-PPL-ACK-025 | Ack on FAILED page | | Ack | **Assumption:** 409 | API | G-38 |
| TC-PPL-ACK-026 | Provider ack with unknown providerRef | | `recordProviderAck(org, PD, "nope", …)` | **Assumption:** ignored / logged; no exception to webhook caller | Int | G-39 |
| TC-PPL-ACK-027 | Provider ack for other org's page | page in org-B with ref P1 | `recordProviderAck(org-A, PD, P1, …)` | No change to org-B page | Int | NFR-08 |
| TC-PPL-ACK-028 | Expired ack token | token past expiry | Ack | **Assumption:** 401/410; no change | API | G-37 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ACK-030 | First ack wins | team page, carol acked | dan acks same page | State unchanged; `acknowledgedBy=carol`; dan ack recorded as delivery; dan added as participant `PAGE_ACK`; **Assumption:** no second `PageAcknowledged` | Int | AC11, §3.4 |
| TC-PPL-ACK-031 | Concurrent acks tool + link | | parallel `recordProviderAck` and link ack | Exactly one transition to ACKNOWLEDGED; one `PageAcknowledged` | Int | AC11 |
| TC-PPL-ACK-032 | Ack webhook before providerRef persisted | stub tool acks within ms of `trigger` | `recordProviderAck` before page update commits | **Assumption:** ack applied once page row has providerRef (retry/buffer); not lost | Int | G-39 |
| TC-PPL-ACK-033 | Ack by tool responder with no account/email | responder name only | `recordProviderAck(who without email)` | `ACKNOWLEDGED`; `acknowledgedBy` absent; `PageAcknowledged.acknowledgedBy=null`; no participant added | Int | §3.4a, §5 |
| TC-PPL-ACK-034 | Ack time earlier than trigger (clock skew) | | `at = triggeredAt − 2 s` | **Assumption:** stored as given or clamped to triggeredAt; documented | Int | G-40 |
| TC-PPL-ACK-035 | Acker already participant | bob active | bob acks | No new session | Int | §3.3 |
| TC-PPL-ACK-036 | Same user acks twice | | double tap on ack link | Second is no-op; one `PageAcknowledged` | API | §3.4 |
| TC-PPL-ACK-037 | Ack link token for restricted incident, no session | carol not signed in | Ack via token | 2xx; ack recorded without exposing title in response | API | FR-DEC-07 |

### 2.9 Provisional and seatless paged users (SEAT)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-SEAT-001 | Unknown-email responder gets provisional Viewer | PD on-call returns `newbie@ext.com` (no user) | Page SERVICE svc-pd | `provisionPagedUser(org, "newbie@ext.com", name, incidentId)` called once → UserId U; page recipient `userId=U`; `grantPagedParticipation(org,U,inc,pagedAt)`; `addMember(inc,U,PAGED)` | Int | AC13a, A7, §3.4a |
| TC-PPL-SEAT-002 | Provisional user acts after sign-in | SEAT-001; U signs in by link | U `GET /incidents/{id}/roles`, acks page, gets role assigned | All 2xx; participant list shows U `seatless=true` | E2E | AC13a, FR-ADM-06 |
| TC-PPL-SEAT-003 | Viewer paged into restricted incident | vera Viewer, INC-R | alice pages vera; vera acks; alice assigns SCRIBE to vera; vera creates action via other module | vera opens INC-R (200); role assigned 200; canEdit true; no seat consumed | E2E | AC13, FR-ADM-06 |
| TC-PPL-SEAT-004 | Seatless flag on join event | vera acks | capture | `ParticipantJoined(seatless=true, joinSource=PAGE_ACK)` | Int | §5, FR-ADM-06 |
| TC-PPL-SEAT-005 | Seated responder not seatless | bob Responder acks | capture | `seatless=false` | Int | §3.3 |
| TC-PPL-SEAT-006 | Paged participation ends with incident | vera paged in INC-1 | Resolve INC-1 | `endPagedParticipation` called for vera | Int | A2 |
| TC-PPL-SEAT-007 | Slack-named responder without account | Slack names responder email unknown | page via Slack command | Same provisional flow as SEAT-001 | Int | §3.4a, A7 |
| TC-PPL-SEAT-008 | [v1] Admin notice of seatless participation | vera seatless participant | Check admin | people's `grantPagedParticipation` call is the trigger; admin's `SeatlessParticipationRecorded` is not an IncidentEvent | Contract | FR-ADM-06 [v1], K3 |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-SEAT-020 | Provisional user cannot open other incidents | U provisional for INC-1 | U `GET /incidents/INC-R/roles` | 404 | API | §3.4a "that incident" |
| TC-PPL-SEAT-021 | Responder without email gets no account | tool responder name only | Page | `provisionPagedUser` not called; paged by name via tool only | Int | §3.4a |
| TC-PPL-SEAT-022 | provisionPagedUser fails | admin throws | Page SERVICE | **Assumption:** tool page still triggered; recipient shown by name; error logged; page not FAILED | Int | G-41 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-SEAT-030 | Email case differs from existing user | tool email `BOB@Org.com`, user `bob@org.com` | Page | **Assumption:** matched to bob (case-insensitive); no provisional user | Int | G-42 |
| TC-PPL-SEAT-031 | Same unknown responder paged twice | | two pages | `provisionPagedUser` returns same UserId; one account | Int | A2 |
| TC-PPL-SEAT-032 | Unicode display name for provisional user | name "Zoë Ångström 李" | Page | Name passed unchanged to admin and shown in list | Int | — |
| TC-PPL-SEAT-033 | Viewer self-joins without page | vera canView public INC-1 | `POST …/participants/me` | **Assumption:** `seatless=false` (seatless only via page) and no edit rights | API | G-16 |
| TC-PPL-SEAT-034 | Provisional user paged into a second incident | U exists | Page U on INC-2 | Existing user reused; `grantPagedParticipation` for INC-2 | Int | A2 |

### 2.10 Incident end and re-open (END)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-END-001 | Resolve cancels open pages and closes sessions | INC-1: tool page DISPATCHED, direct page DISPATCHED, 3 open sessions | `IncidentStateChanged(to=RESOLVED)` | Both pages `CANCELLED` with `endReason`; `resolve(org, providerRef)` called for tool page; `PageCancelled`×2; 3 sessions closed `leaveReason=INCIDENT_ENDED`; `ParticipantLeft`×3 | Int | AC14, §3.3, §6 |
| TC-PPL-END-002 | Declined does the same | | `IncidentStateChanged(to=DECLINED)` | Same as END-001 | Int | §3.4, §6 |
| TC-PPL-END-003 | Acknowledged pages untouched | page ACKNOWLEDGED | Resolve | **Assumption:** stays ACKNOWLEDGED (only open = TRIGGERED/DISPATCHED cancelled) | Int | G-43 |
| TC-PPL-END-004 | Re-open triggers nothing | INC-RES | `IncidentStateChanged(to=reopened state)` | No pages, no joins, no role changes | Int | §6 |
| TC-PPL-END-005 | Active hours stop at resolve | bob joined 10:00; resolved 12:00 | Resolve | `ParticipantLeft.activeDuration=PT2H` | Int | §3.3, FR-RPT-05 |
| TC-PPL-END-006 | Pending ack timers cleared | direct page waiting on PUSH | Resolve, advance clock 15 min | No SMS/VOICE; no `PageUnacknowledged` | Int | §3.4 |
| TC-PPL-END-007 | [Later] Fatigue timers stopped | fatigue 4 h, session 3 h | Resolve, advance 2 h | No `ResponderFatigueThresholdReached` | Int | §6 [Later] |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-END-020 | Tool resolve fails | PD `resolve` throws | Resolve incident | Page still `CANCELLED` locally; **Assumption:** retry / logged | Int | G-44 |
| TC-PPL-END-021 | Redelivered Resolved event | END-001 done | Redeliver same event | No extra `PageCancelled` / `ParticipantLeft`; `resolve` not called again | Int | common §3.3 |
| TC-PPL-END-022 | Non-terminal state change ignored | | `IncidentStateChanged(to=MITIGATED)` | No page or session changes | Int | §6 |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-END-030 | Resolved processed before Declared finished | events out of order | Deliver Resolved, then Declared | **Assumption:** declaration pages not dispatched for an already-ended incident (or immediately cancelled) | Int | G-45 |
| TC-PPL-END-031 | Role assignments after resolve | IC bob | Resolve | Assignments not ended (only sessions close); **Assumption** | Int | G-17 |
| TC-PPL-END-032 | Reopen then unassign IC | reopened incident | `DELETE …/roles/{icId}` | 409 again (incident open) | API | §3.2 |
| TC-PPL-END-033 | Ack arriving after resolve | page cancelled by resolve | Tool ack webhook | No state change (see ACK-023) | Int | G-38 |

### 2.11 People settings (SET)

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-SET-001 | New org defaults | `org-new` | Responder `GET /people/settings` | 200; `directAckTimeout=PT5M`; `fatigueThreshold=null`; `defaultDirectChannels` non-empty ordered list | API | AC12, AC18, D2 |
| TC-PPL-SET-002 | Admin updates settings | | Admin `PUT {defaultDirectChannels:[SMS,VOICE], directAckTimeout:PT3M, fatigueThreshold:PT4H}` | 200; persisted; `AuditEvent(UPDATED)` before/after; no feature event | API | §3.6, §5, NFR-07 |
| TC-PPL-SET-003 | Turn fatigue off again | threshold 4 h | `PUT fatigueThreshold:null` | 200; fatigue prompts off | API | §3.6 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-SET-020 | Responder cannot update | bob | `PUT /people/settings` | 403 | API | §7 |
| TC-PPL-SET-021 | Viewer cannot read | vera | `GET /people/settings` | 403 | API | §7 |
| TC-PPL-SET-022 | Duplicate channels | Admin | `defaultDirectChannels:[SMS,SMS]` | 422 (must be a subset) | API | §3.6 |
| TC-PPL-SET-023 | Unknown channel | Admin | `[EMAIL]` or `[TOOL]` | 422 | API | §3.6 |
| TC-PPL-SET-024 | Zero / negative timeout | Admin | `directAckTimeout:PT0S` / `-PT1M` | **Assumption:** 422 | API | G-46 |
| TC-PPL-SET-025 | Negative fatigue threshold | Admin | `fatigueThreshold:-PT1H` | **Assumption:** 422 | API | G-46 |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-SET-030 | Empty channel list | Admin | `defaultDirectChannels:[]` | **Assumption:** 422 (direct paging would have no channel) | API | G-46 |
| TC-PPL-SET-031 | Settings isolated per org | org-A changes | org-B `GET` | org-B unchanged | API | NFR-08 |
| TC-PPL-SET-032 | Very large timeout | Admin | `directAckTimeout:PT24H` | **Assumption:** bounded by a documented max | API | G-46 |
| TC-PPL-SET-033 | Concurrent updates | two Admins | parallel PUT | Last write wins or 409 on version; two AuditEvents with correct before/after | Int | NFR-07 |

### 2.12 Access control and tenancy (ACC)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ACC-001 | Paged participant counts as canEdit | vera Viewer paged into INC-1 | vera calls each canEdit endpoint (assign role, page, cancel, shift-handover POST [v1]) | Not rejected for permissions (2xx / business errors only) | API | §7, FR-ADM-06 |
| TC-PPL-ACC-002 | Member of restricted incident can view | bob member INC-R | `GET /incidents/INC-R/roles`, `…/participants`, `…/pages`, `…/on-call` | 200 each | API | FR-DEC-07 |
| TC-PPL-ACC-003 | Viewer can read public incident roles | vera, INC-1 public | `GET /incidents/INC-1/roles` | 200; `PUT` → 403 | API | §7 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ACC-020 | 404 sweep: roles endpoints on restricted incident | dan not member of INC-R | `GET …/roles`, `GET …/roles/history`, `PUT …/roles/{r}`, `POST …/roles/{r}/handover`, `DELETE …/roles/{r}` | 404 for every call (never 403); body `ApiError` reveals no title | API | AC16, NFR-08 |
| TC-PPL-ACC-021 | 404 sweep: participants endpoints | dan, INC-R | `GET …/participants`, `POST …/participants/me`, `DELETE …/participants/me` | 404 each | API | AC16 |
| TC-PPL-ACC-022 | 404 sweep: on-call and pages endpoints | dan, INC-R | `GET …/on-call`, `POST …/pages`, `GET …/pages`, `POST …/pages/{id}/cancel` | 404 each | API | AC16 |
| TC-PPL-ACC-023 | 404 sweep: shift handover endpoints [v1] | dan, INC-R | `GET …/shift-handovers`, `POST …/shift-handovers`, `GET …/shift-handovers/prefill` | 404 each | API | AC16 [v1] |
| TC-PPL-ACC-024 | 404 for ack endpoint on restricted page | dan session, page on INC-R, no token | `POST /pages/{id}/acknowledge` | 404 | API | AC16 |
| TC-PPL-ACC-025 | Cross-org incident access | zoe (org-B) | Every §7 incident-scoped endpoint on INC-1 | 404 each; no org-A data returned | API | NFR-08 |
| TC-PPL-ACC-026 | Unauthenticated access | no session / no API key | Every §7 endpoint | 401 `ApiError` with `traceId` | API | common §3.6 |
| TC-PPL-ACC-027 | ApiError shape | any error above | Inspect body | JSON `code`, `message`, `details[]`, `traceId`; exception mapping Validation→422, Conflict→409, NotFound→404, Forbidden→403 | Contract | common ApiError |
| TC-PPL-ACC-028 | PeopleBulkQuery restricted to system callers | user session | Invoke via any exposed path | Rejected (Forbidden); only system callers succeed | Int | H4, §4.1 [v1] |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-ACC-030 | Membership revoked mid-session | bob removed from INC-R | bob `GET …/roles` | 404 immediately | API | NFR-08 |
| TC-PPL-ACC-031 | API key authentication | API key with Responder scope | `GET /services/svc-pd/on-call` | Same results as session auth | API | common §3.6 |
| TC-PPL-ACC-032 | Paged participation ended | vera paged, incident resolved, `endPagedParticipation` called | vera `PUT …/roles/{r}` on re-opened incident | **Assumption:** canEdit no longer granted via PAGED; 403/404 per `IncidentAccess` | API | A2, G-43 |
| TC-PPL-ACC-033 | Org role downgraded during incident | bob Responder → Viewer (`OrgRoleChanged`) | bob `GET /services/svc-pd/on-call` | 403 | API | §7 |

### 2.13 Shift handovers [v1] (SHIFT)

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-SHIFT-001 | Prefill from context | INC-1; `CurrentStateService.current` = "DB failover in progress"; hypotheses OPEN H1, CONFIRMED H2, REJECTED H3 | bob `GET /incidents/INC-1/shift-handovers/prefill` | 200; `stateSummary` contains current state; `currentHypothesis` contains H1, H2 not H3; `openActionsSummary` empty (composed by frontend) | API | FR-PPL-07, §3.5 [v1] |
| TC-PPL-SHIFT-002 | Complete handover moves all chosen roles in one step | bob holds IC + SCRIBE | `POST …/shift-handovers {fromUserId:bob,toUserId:carol,roleIds:[IC,SCRIBE],stateSummary,openActionsSummary,currentHypothesis,notes,outgoingLeaves:false}` | 2xx; 2 `RoleAssignment(kind=SHIFT_HANDOVER, shiftHandoverId=S)` with summary as `handoverNote`; bob rows ended `REPLACED`; 2× `RoleHandedOver(shiftHandoverId=S)`; `ShiftHandoverCompleted(S, bob, carol, roleIds)`; AuditEvent | Int | AC17, §3.5 |
| TC-PPL-SHIFT-003 | Outgoing leaves | as SHIFT-002 with `outgoingLeaves:true` | complete | bob session closed; `ParticipantLeft(userId=bob)` | Int | §3.5 |
| TC-PPL-SHIFT-004 | Outgoing stays | `outgoingLeaves:false` | complete | bob session still open | Int | §3.5 |
| TC-PPL-SHIFT-005 | Incoming not yet participant | carol not participant | complete | carol `ParticipantJoined(joinSource=ROLE)` | Int | §3.2 |
| TC-PPL-SHIFT-006 | List handovers | two completed | `GET …/shift-handovers` (canView) | Both, with all four text sections, from/to, roleIds, createdAt/By | API | §7 |
| TC-PPL-SHIFT-007 | Edited text stored verbatim | user edits prefilled text incl. unicode | complete | Stored text identical to request, not re-generated | Int | §3.5 |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-SHIFT-020 | Atomicity on partial failure | bob holds IC; SCRIBE held by dan | `roleIds:[IC,SCRIBE]` from bob | **Assumption:** whole request rejected (409/422); no assignments changed; no events | Int | §3.5 invariant, G-47 |
| TC-PPL-SHIFT-021 | canView-only user cannot complete / prefill | vera, public INC-1, not paged | `POST …/shift-handovers`, `GET …/prefill` | 403 each | API | §7 |
| TC-PPL-SHIFT-022 | Empty roleIds | | `roleIds:[]` | **Assumption:** 422 | API | G-47 |
| TC-PPL-SHIFT-023 | Missing summary | | no `stateSummary` / all text empty | **Assumption:** 422 (handover note required for SHIFT_HANDOVER) | API | §3.2, G-47 |
| TC-PPL-SHIFT-024 | Context unavailable on prefill | `CurrentStateService` throws | `GET …/prefill` | **Assumption:** 200 with empty sections (user can type) rather than 5xx | API | G-48 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-SHIFT-030 | Handover to self | | `toUserId = fromUserId` | **Assumption:** 422 | API | G-11 |
| TC-PPL-SHIFT-031 | Incoming already holds one role | carol already SCRIBE | `roleIds:[IC,SCRIBE]` | **Assumption:** IC moved; SCRIBE no-op or 409 — documented | Int | G-47 |
| TC-PPL-SHIFT-032 | No current state / hypotheses | context empty | prefill | Empty `stateSummary`, `currentHypothesis` | API | §3.5 |
| TC-PPL-SHIFT-033 | MVP build without v1 features | MVP feature set | Call shift-handover endpoints | **Assumption:** 404 / not routed | API | §11, G-49 |
| TC-PPL-SHIFT-034 | Concurrent shift handover and reassign of same role | | parallel | One wins; never two active holders | Int | §3.2 |

### 2.14 Responder fatigue [Later] (FAT)

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-FAT-001 | Prompt after threshold | `fatigueThreshold=PT4H`; dan participant since T0; IC alice | Advance clock to T0+4h | `ResponderFatigueThresholdReached(userId=dan, activeSince=T0, activeDuration=PT4H)` pushed to alice only; `fatiguePromptedAt` set | Int | AC18, FR-PPL-08 [Later] |
| TC-PPL-FAT-002 | One prompt per session | FAT-001 | Advance to T0+6h | No second event | Int | AC18 |
| TC-PPL-FAT-003 | New session → new prompt | dan leaves and rejoins at T1 | Advance to T1+4h | Second event for new session | Int | AC18, §3.3 |
| TC-PPL-FAT-004 | Fatigue flag in participant list | after FAT-001 | `GET …/participants` | dan fatigue flag true | API | §7 |
| TC-PPL-FAT-005 | Form suggests 4 h when enabled | Admin settings form, fatigue off | Toggle on | Threshold field prefilled 4 h | E2E | AC18, D2 |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-FAT-020 | Fatigue off by default | new org | participant active 24 h | No event | Int | AC12, AC18, D2 |
| TC-PPL-FAT-021 | Not pushed to non-IC | FAT-001 | Check bob's / dan's push channel | Not delivered to anyone but IC | Int | §5 |
| TC-PPL-FAT-022 | Not on the timeline | FAT-001 | Inspect event | **Assumption:** `timelineVisible()=false` | Contract | §5, common §3.3, G-50 |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-FAT-030 | Boundary | threshold 4h | at 3h59m59s / 4h00m00s | none / one event | Unit | AC18 |
| TC-PPL-FAT-031 | Session closed before threshold | leaves at 3h | Advance to 5h | No event | Int | §3.3 |
| TC-PPL-FAT-032 | No IC assigned | IC empty | reach threshold | **Assumption:** prompt held until IC set, or dropped; documented | Int | G-51 |
| TC-PPL-FAT-033 | IC is the fatigued participant | alice IC active 4h | | Event pushed to alice about herself | Int | §5 |
| TC-PPL-FAT-034 | Threshold changed mid-session | 3h in, threshold 4h → 2h | | **Assumption:** prompt fires immediately on next check | Int | G-51 |
| TC-PPL-FAT-035 | DST transition during session | session spans DST change | | Duration from `Instant`; prompt at exactly 4h elapsed | Unit | — |

### 2.15 Responder load and bulk queries (LOAD)

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-LOAD-001 | [Later] Load per person | 3 pages to bob (2 acked), 5 h active across 2 incidents | `load(org, from, to, null)` | bob: pagesReceived=3, pagesAcked=2, activeHours=5, incidents=2 | Int | FR-RPT-05 [Later] |
| TC-PPL-LOAD-002 | [Later] Team filter | | `load(org, from, to, team-pay)` | Only team-pay members | Int | FR-RPT-05 |
| TC-PPL-LOAD-003 | Load events emitted in MVP | MVP | page, ack, join, leave | `PageTriggered`, `PageAcknowledged`, `ParticipantJoined`, `ParticipantLeft(activeDuration)` carry fields reporting needs | Contract | §11 MVP |
| TC-PPL-LOAD-004 | [v1] Bulk query pagination | 250 records | `page(org, null, 100)` then follow cursor | 100, 100, 50; stable order; no duplicates/misses; covers assignments, pages, participants | Int | H4 [v1] |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-LOAD-020 | [v1] Invalid cursor | | `page(org, "garbage", 100)` | **Assumption:** `ValidationException` | Int | G-52 |
| TC-PPL-LOAD-021 | Cross-org load isolation | org-B data | `load(org-A, …)` | No org-B rows | Int | NFR-08 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-LOAD-030 | [Later] Session spanning window boundary | session 09:00–11:00, window from 10:00 | load | **Assumption:** 1 h counted (clipped) | Int | G-52 |
| TC-PPL-LOAD-031 | [v1] Records inserted during bulk paging | | insert while paging | Stable order; no duplicates in pages already read | Int | H4 |

### 2.16 Frontend (UI)

#### 2.16.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-UI-001 | PeoplePage on-call lookup | | Search service svc-pd, then svc-none (no tool) | Source badge PAGERDUTY; fallback marker for owning team | E2E | §8, FR-PPL-03 |
| TC-PPL-UI-002 | Roles panel highlights missing IC | system-declared incident | Open incident | "Assign IC" highlighted; assign picker works | E2E | §8, §6 |
| TC-PPL-UI-003 | HandoverDialog requires note | | Open dialog | Role description shown; submit disabled until note entered | E2E | §8, AC4 |
| TC-PPL-UI-004 | PageDialog | | Open, pick person / team / service | Current on-call + catalog suggestions; channel choice only for persons; broken-reference text "On-call reference is broken — tell an admin" for svc-broken | E2E | §8, D3 |
| TC-PPL-UI-005 | PageSuggestionBanner | add svc-gr to affected services | Banner "Page on-call for svc-gr?"; click Page; and dismiss in another run | Click creates `MANUAL` SERVICE page; dismiss creates none; no page created before click | E2E | AC13b, C6 |
| TC-PPL-UI-006 | PagesList live updates | page dispatched then acked from another session | Watch list | State, deliveries, fallback used, acker update within 2 s without reload | E2E | §8, NFR-03 |
| TC-PPL-UI-007 | ParticipantsPanel | | Open | Joined/left times per session, roles, active time, seatless badge | E2E | AC15, §8 |
| TC-PPL-UI-008 | AcknowledgePage on phone | 375×812 viewport | Open `/pages/:pageId/ack` link, tap | One-tap ack; confirmation shown | E2E | §8, NFR-09 |
| TC-PPL-UI-009 | Settings form defaults | new org | Open `PeopleSettingsForm` | 5 min ack timeout shown; fatigue off; enabling prefills 4 h | E2E | AC12, AC18 |
| TC-PPL-UI-010 | [v1] ShiftHandoverDialog | | Open | Prefilled state + hypotheses from server; open actions from `actions` API; submit completes | E2E | §8, AC17 |
| TC-PPL-UI-011 | [Later] FatigueBanner IC only | fatigue event | IC and non-IC sessions | IC sees "X active for 4h 10m — rotate?" with handover link; non-IC sees nothing | E2E | §8, AC18 |

#### 2.16.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-UI-020 | Viewer sees read-only roles panel | vera public INC-1 | Open | No assign / handover / page controls | E2E | §7 |
| TC-PPL-UI-021 | Restricted incident link for non-member | dan | Open INC-R URL | Not-found page; no title leakage | E2E | AC16 |

#### 2.16.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-UI-030 | Unicode names render | uma | Open panels | Names render correctly, no truncation artefacts | E2E | — |
| TC-PPL-UI-031 | Accessibility | | axe-core on roles panel, HandoverDialog, PageDialog, AcknowledgePage | No WCAG 2.1 AA violations; keyboard operable | E2E | NFR-10 |
| TC-PPL-UI-032 | Times in viewer local zone | browser TZ Asia/Kolkata | Participants panel | Displayed in local time from UTC payload | E2E | common §3.6 |

---

## 3. Event contract tests (published + consumed)

### 3.1 Published

Common assertions for every published event (EVT-001): implements `IncidentEvent` with `orgId`, `incidentId`, `actor`, `occurredAt` (UTC) and unique `eventId`; record in `com.firebreak.people.api.events`; published after commit; each change also emits an `AuditEvent` with before/after.

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-EVT-001 | Envelope of all people events | any trigger | Capture each event type | Envelope fields present; `eventId` unique across redeliveries of distinct facts; not published on rollback | Contract | §5, common §3.3 |
| TC-PPL-EVT-002 | `RoleAssigned` | ROLE-002 | capture | `roleId, roleKey, userId, previousUserId?, kind, note?`; pushed to clients | Contract | §5 |
| TC-PPL-EVT-003 | `RoleHandedOver` | ROLE-007, SHIFT-002 | capture | `roleId, roleKey, fromUserId, toUserId, note, shiftHandoverId?` (null for plain handover, set for shift) | Contract | §5 |
| TC-PPL-EVT-004 | `RoleUnassigned` | ROLE-010 | capture | `roleId, roleKey, userId` | Contract | §5 |
| TC-PPL-EVT-005 | `ParticipantJoined` | PART-001, ACK-001 | capture | `userId, joinSource, seatless` | Contract | §5 |
| TC-PPL-EVT-006 | `ParticipantLeft` | PART-002, END-001 | capture | `userId, leaveReason, activeDuration` (ISO duration) | Contract | §5 |
| TC-PPL-EVT-007 | `PageTriggered` | PAGE-001 | capture | `pageId, targetType, targetId, route, reason` | Contract | §5 |
| TC-PPL-EVT-008 | `PageDispatched` | PAGE-001, FALLBACK-001 | capture | `pageId, route, tool?, channels, fallback, dispatchLatencyMs = dispatchedAt − triggeredAt` | Contract | §5, NFR-04 |
| TC-PPL-EVT-009 | `PageAcknowledged` | ACK-001, ACK-033 | capture | `pageId, acknowledgedBy?, ackSource, ackAt`; published once per page | Contract | §5, C7 |
| TC-PPL-EVT-010 | `PageUnacknowledged` / `PageFailed` / `PageCancelled` | FALLBACK-005, PAGE-035, PAGE-008 | capture | `pageId` (+ `reason` for Failed/Cancelled) | Contract | §5 |
| TC-PPL-EVT-011 | `ShiftHandoverCompleted` [v1] | SHIFT-002 | capture | `shiftHandoverId, fromUserId, toUserId, roleIds` | Contract | §5 [v1] |
| TC-PPL-EVT-012 | `ResponderFatigueThresholdReached` [Later] | FAT-001 | capture | `userId, activeSince, activeDuration`; pushed to IC only; not on timeline | Contract | §5 [Later] |
| TC-PPL-EVT-013 | Order of page events | PAGE-001 | capture sequence | `PageTriggered` precedes `PageDispatched` precedes `PageAcknowledged` | Contract | §3.4 |
| TC-PPL-EVT-014 | Role definition / settings → AuditEvent only | ROLEDEF-003, SET-002 | capture | Only `AuditEvent`; no IncidentEvent | Contract | §5 |
| TC-PPL-EVT-015 | AuditEvent coverage | assignment, page, settings, role-definition changes | capture | One AuditEvent each with `entityType, entityId, action, before, after` | Contract | NFR-07 |
| TC-PPL-EVT-016 | No event on rejected request | ROLE-030, ROLE-031 | capture | No feature event and no AuditEvent | Contract | §7 |

### 3.2 Consumed and inbound

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-EVT-020 | `IncidentDeclared` consumed | | Publish with `declaredBy`, `source`, `affectedServiceIds`, `type` | DECL-001/003/008 behaviour; listener is `@ApplicationModuleListener` (async after commit) | Contract | §6, A1 |
| TC-PPL-EVT-021 | `IncidentDeclared` redelivery / out-of-order | | Redeliver; deliver after `IncidentStateChanged` | DECL-021, END-030 | Contract | §3.4 |
| TC-PPL-EVT-022 | `IncidentStateChanged` consumed | | Resolved / Declined / re-open | END-001/002/004 | Contract | §6 |
| TC-PPL-EVT-023 | `AffectedServicesChanged` not consumed | | Publish | No backend reaction (web only, C6) | Contract | §6 |
| TC-PPL-EVT-024 | `IncidentSeverityChanged` not consumed | | Publish | No reaction | Contract | §6 |
| TC-PPL-EVT-025 | Inbound tool ack | integrations webhook | `recordProviderAck` | ACK-001 | Contract | §6, A5 |
| TC-PPL-EVT-026 | Inbound SMS/voice/Slack ack | | `acknowledge(…, SMS/VOICE/SLACK)` | ACK-004 | Contract | §6 |
| TC-PPL-EVT-027 | Inbound Slack join/leave | | `ParticipantService.join/leave(CHAT_CHANNEL)` | PART-005 | Contract | §6 |
| TC-PPL-EVT-028 | `OnCallProvider` SPI contract | stub per tool | `tool()`, `isConnected`, `currentOnCall`, `trigger`, `resolve` | Called with correct `OrgId` + `OnCallRef`; each wrapped by 3 s timeout | Contract | §4.2 |
| TC-PPL-EVT-029 | `DirectPageChannel` SPI contract | stub per channel | `deliver(org, ContactMethod, msg, ackLink)` | `ackLink` points to `/pages/{id}/ack` with signed token; channel order decided by people, not integrations | Contract | §4.2, A5 |
| TC-PPL-EVT-030 | Admin events listed by common catalog | | `UserDeactivated`, `UserAnonymised`, `TeamMembershipChanged`, `OrgRoleChanged` | **Assumption:** reaction defined (e.g. drop cached names on anonymise, B4); people spec §6 is silent | Contract | common §3.8, G-15 |

---

## 4. Non-functional tests

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-PPL-NFR-001 | Paging dispatch latency p99 ≤ 10 s | 50 concurrent incidents, 1,000 services, stubs at realistic latency (p50 300 ms, p99 2 s) | Trigger 5,000 pages (declaration + manual) over 30 min | ≥ 99% reach `DISPATCHED` with `dispatchLatencyMs ≤ 10000` | NFR | AC8, NFR-04 |
| TC-PPL-NFR-002 | Fallback within budget | tool stub timeout on every call | 500 pages | All `FALLBACK_DIRECT`, `fallback=true`, p99 ≤ 10 s | NFR | AC9, NFR-02/04 |
| TC-PPL-NFR-003 | SPI timeout enforced | stub hangs forever | Page, lookup | Each SPI call aborted at 3 s ± 100 ms | NFR | §4.2 |
| TC-PPL-NFR-004 | Latency metric and alert | | Run NFR-001 | Metric `paging.dispatch.latency` emitted per page; p99 alert rule at 10 s fires when stub latency forced to 12 s | NFR | §10 |
| TC-PPL-NFR-005 | Dedicated dispatch executor | other modules' `IncidentDeclared` listeners slowed to 20 s | Declare | People dispatch not delayed (≤ 10 s) | NFR | §10 |
| TC-PPL-NFR-006 | Real-time push < 2 s | 50 viewers on incident | Assign role, join, page, ack | Each change visible to all viewers within 2 s (p95) | NFR | NFR-03 |
| TC-PPL-NFR-007 | Scale: lookup cache | 1,000 services, 50 incidents, 200 viewers polling on-call | 10 min | Provider calls ≤ 1 per service per 60 s; one page per affected service | NFR | NFR-05 |
| TC-PPL-NFR-008 | Audit completeness | run full regression | Compare state changes vs AuditEvents | 100% of assignment, page, settings, role-definition changes audited | NFR | NFR-07 |
| TC-PPL-NFR-009 | Paging without Slack | Slack SPI beans removed / down | Page person and service | Paging succeeds via SMS/voice/tool | NFR | NFR-01, NFR-02 |
| TC-PPL-NFR-010 | Firebreak self-monitoring not on its own pipeline | deployment config review | Inspect alert routing | Firebreak alerts do not route through `PagingService` | NFR | NFR-12 |
| TC-PPL-NFR-011 | Restricted title never leaves | 100 restricted incidents with unique title tokens | Capture all outbound `PageMessage`s | No title token found | NFR | NFR-08, FR-DEC-07 |
| TC-PPL-NFR-012 | Mobile ack page performance | 3G throttled phone profile | Open ack link | Interactive < 3 s; ack in one tap | NFR | NFR-09 |
| TC-PPL-NFR-013 | Accessibility | | axe + manual screen-reader pass on AcknowledgePage and roles panel | WCAG 2.1 AA | NFR | NFR-10 |
| TC-PPL-NFR-014 | Tool outage at scale | all 3 tools down, 50 incidents declared within 1 min | Declare | All pages dispatched via fallback ≤ 10 s p99; no thread starvation | NFR | NFR-02, NFR-04 |

---

## 5. Acceptance criteria traceability

| AC | Summary | Test IDs |
|----|---------|----------|
| AC1 | Built-ins listed with description; not archivable; Admin add/edit/archive custom | ROLEDEF-001, -003, -004, -006, -020 |
| AC2 | User declarer → IC + participant + `RoleAssigned(DEFAULT_DECLARER)` | DECL-001, DECL-002 |
| AC3 | Assigning held role leaves one active holder | ROLE-002, ROLE-052 |
| AC4 | Handover without note 422; history shows from/to/note/time | ROLE-031, ROLE-007, UI-003 |
| AC5 | Unassign IC on open incident 409 | ROLE-030, ROLE-063, END-032 |
| AC6 | Tool on-call per tool; `OWNING_TEAM_FALLBACK` if none | ONCALL-001, -002, -003, -004 |
| AC6a | Team page: contacts → leads → all members | PAGE-012, PAGE-013, PAGE-014, ONCALL-033 |
| AC6b | `REFERENCE_NOT_FOUND` + fallback paging | ONCALL-020, PAGE-015, UI-004 |
| AC7 | Two services → two DECLARATION pages; replay creates none | DECL-003, DECL-021, DECL-022, DECL-036 |
| AC8 | 99% pages DISPATCHED ≤ 10 s | NFR-001 |
| AC9 | Tool timeout → SMS+voice to cached on-call ≤ 10 s, `fallback=true` | FALLBACK-001, NFR-002 |
| AC10 | Slack failing → person page still sent by SMS | FALLBACK-003, FALLBACK-010 |
| AC11 | Ack via tool/link/web → ACKNOWLEDGED once; acker participant `PAGE_ACK` | ACK-001, ACK-002, ACK-003, ACK-030, ACK-031 |
| AC12 | Defaults 5 min / fatigue off; PUSH→SMS→VOICE→UNACKNOWLEDGED at 5/10/15 min | SET-001, FALLBACK-005, FAT-020, UI-009 |
| AC13 | Viewer paged into restricted incident can open, act, get role without seat | SEAT-003, ACK-005, ACC-001 |
| AC13a | Unknown email → provisional Viewer, paged, PAGED member, acts after sign-in | SEAT-001, SEAT-002 |
| AC13b | Added service → no page; suggestion; one click → MANUAL page | DECL-024, PAGE-010, UI-005 |
| AC14 | Resolve cancels open pages and closes sessions | END-001, END-002 |
| AC15 | Participant list shows sessions' join/leave and roles | PART-003, PART-004, UI-007 |
| AC16 | No view access → 404 from every §7 endpoint | ACC-020, ACC-021, ACC-022, ACC-023, ACC-024, PART-020, ONCALL-024, PAGE-038 |
| AC17 | (v1) Shift handover moves all roles in one step, stores summary | SHIFT-002, SHIFT-020, UI-010 |
| AC18 | (Later) Form suggests 4 h; one prompt per session after 4 h | FAT-001, FAT-002, FAT-003, FAT-005, FAT-030 |

**Coverage: 22 / 22 AC bullets mapped; none uncovered.** (All IDs above are prefixed `TC-PPL-`.)

---

## 6. Requirement traceability

| Requirement / decision | Test IDs (prefix `TC-PPL-`) |
|------------------------|-----------------------------|
| FR-PPL-01 roles + description (+ checklist via actions) | ROLEDEF-001..014, ROLEDEF-020..038 |
| FR-PPL-02 declarer IC, assign/reassign/handover note | DECL-001..002, DECL-020, ROLE-001..063 |
| FR-PPL-03 on-call per service from tool; owning team fallback | ONCALL-001..038, UI-001 |
| FR-PPL-04 page person/team/service, tool policy or direct, acks | PAGE-001..063, FALLBACK-001..038, ACK-001..037 |
| FR-PPL-05 catalog suggestions (consumed) | ONCALL-006, UI-004 |
| FR-PPL-06 participant list | PART-001..036, UI-007 |
| FR-PPL-07 [v1] shift handovers | SHIFT-001..034, UI-010 |
| FR-PPL-08 [Later] fatigue | FAT-001..035, END-007, UI-011 |
| FR-DEC-04 page on-call on declaration | DECL-003..007, DECL-021..036 |
| FR-DEC-06 [v1] type default roles | ROLEDEF-010, -011, -036, -038, DECL-008 |
| FR-DEC-07 / NFR-08 restricted incidents | DECL-006, PAGE-016, ACC-020..025, NFR-011 |
| FR-ADM-01 configure roles | ROLEDEF-003..006, ROLEDEF-024..025 |
| FR-ADM-06 seatless participation (MVP) / admin notice [v1] | SEAT-001..034, PART-008, ACC-001, SEAT-008 |
| FR-RPT-05 [Later] responder load | LOAD-001..031, END-005 |
| FR-DOC-04 / C7 TTA from first ack | ACK-007, EVT-009 |
| FR-DOC-05 PIR participants from history | ROLE-012, ROLE-058 |
| NFR-01 / NFR-12 no Slack dependency; self-monitoring separate | FALLBACK-010, NFR-009, NFR-010 |
| NFR-02 degraded-mode fallback | FALLBACK-001..004, DECL-032, NFR-002, NFR-014 |
| NFR-03 push < 2 s | UI-006, NFR-006 |
| NFR-04 ≤ 10 s p99 | NFR-001..005, FALLBACK-001 |
| NFR-05 scale | NFR-007, PAGE-063 |
| NFR-07 audit | ROLEDEF-003, ROLEDEF-014, PAGE-020, SET-002, EVT-015, NFR-008 |
| NFR-09 / NFR-10 mobile, accessibility | UI-008, UI-031, NFR-012, NFR-013 |
| Req-D2 on-call from integrations only; direct paging built in | ONCALL-001..010, PAGE-003, EVT-028 |
| D1 escalation contacts → leads → members | ONCALL-004, ONCALL-033, PAGE-011..014, FALLBACK-002 |
| D2 5 min ack timeout; fatigue off, 4 h suggested | FALLBACK-005..007, SET-001, FAT-005, FAT-020 |
| D3 broken reference warning | ONCALL-020, PAGE-015, UI-004 |
| A7 provisional Viewer | SEAT-001, SEAT-002, SEAT-007, SEAT-031 |
| C6 no auto-page, one-click suggestion | DECL-024, PAGE-010, UI-005 |
| H4 [v1] bulk query | LOAD-004, LOAD-020, LOAD-031, ACC-028 |
| I2 / I3 web push only; phones in admin | PAGE-004, PAGE-019 |
| K3 seatless fact not an IncidentEvent | SEAT-008 |
| Spec A1–A6 assumptions | DECL-002, ROLE-015, PAGE-006, ONCALL-010, ROLEDEF-012, EVT-025..029, ACK-007 |

---

## 7. Gaps, ambiguities and assumptions

| # | Gap / ambiguity | Affected tests | Suggested resolution |
|---|-----------------|----------------|----------------------|
| G-01 | Decision IDs `D1`–`D3` collide between requirement.md §12 and open-questions.md; spec §2 "D2" means the requirement decision while §3.4 "decision D2" means the ack-timeout decision | all D-refs | Prefix decision IDs (e.g. `OQ-D2`) in specs |
| G-02 | §7 REST table: `GET / PUT /people/settings` row is merged with `GET /incidents/{id}/roles` on one line (`||`) — table is malformed | SET-*, ROLE-011 | Fix markdown |
| G-03 | `PageOptions` contents not defined (message, channels, use-tool flag?) | PAGE-004, -005, -060 | Define record |
| G-04 | REST response codes for success not specified (200 vs 201 vs 204) | many | Document per endpoint |
| G-05 | Error code for archiving a built-in, changing `IC` key, and re-archiving not stated | ROLEDEF-020, -021, -033 | Specify 409/422 |
| G-06 | Assigning / defaulting an archived role not specified | ROLEDEF-034, -038 | Reject with 422 |
| G-07 | No length limits for names, notes, page messages, handover text; whitespace-only note | ROLEDEF-035, ROLE-032, -059, PAGE-061 | Define max lengths |
| G-08 | [v1] Validation of `incidentTypeIds` against incident module | ROLEDEF-036 | Validate via incident.api |
| G-09 | Error for unknown / cross-org `userId` on assign (404 vs 422) | ROLE-035, -036 | 422 with details |
| G-10 | Unassign empty role / handover of empty role behaviour | ROLE-041, -042 | Define |
| G-11 | Reassign to current holder; handover / shift handover to self | ROLE-050, -051, SHIFT-030 | No-op / 422 |
| G-12 | §7 says 409 for "second active holder" but AC3 says assigning a held role replaces the holder — when exactly does 409 occur (concurrency only?) | ROLE-052 | Clarify (e.g. optimistic version) |
| G-13 | Deactivated users as assignees, page targets, escalation contacts | ROLE-054, PAGE-053, -055 | Reject / skip |
| G-14 | IC leaving the participant list / "last IC leaves" — role stays? warning? | ROLE-055, -056 | Define |
| G-15 | Common event catalog lists people as consumer of `UserDeactivated`, `UserAnonymised`, `OrgRoleChanged`, `TeamMembershipChanged`, `ServiceUpdated`, `IncidentTypesChanged` etc.; people §6 lists none of them | EVT-030, ROLE-056 | Add reactions or remove from catalog |
| G-16 | Can a Viewer who was not paged be assigned a role or self-join, and is that seatless? | ROLE-057, SEAT-033 | Clarify |
| G-17 | Behaviour on Resolved/Declined incidents for assign, join, page | ROLE-060, PART-034, PAGE-059, END-031 | Define |
| G-18 | Declaration with unknown / deleted service | DECL-031 | FAILED page or skip |
| G-19 | Interaction between MANUAL page and DECLARATION idempotency key | DECL-034 | Clarify |
| G-20 | Idempotency of join/leave and leave by non-participant | PART-021, -030, -031 | Idempotent 2xx |
| G-21 | `joinSource` when an active participant joins again via another source | PART-032 | Keep original |
| G-22 | `leaveReason` enum not defined except `INCIDENT_ENDED` | PART-036, EVT-006 | Define enum |
| G-23 | Lookup (not paging) behaviour when tool is down: stale cache? fallback? | ONCALL-025, -026 | Specify |
| G-24 | Schedule gap — tool returns no on-call | ONCALL-030 | Specify display and paging rule |
| G-25 | Service without owning team and no tool | ONCALL-032 | Specify |
| G-26 | When a PERSON page uses the tool vs DIRECT ("may use the tool") | PAGE-005 | Define rule / option |
| G-27 | Restricted incidents: is the user-supplied `message` sent? (could leak title) | PAGE-016 | Clarify |
| G-28 | Cancel on ACKNOWLEDGED/terminal pages | PAGE-036 | 409 |
| G-29 | Manual pages are not idempotent; no client idempotency key | PAGE-050, -051 | Consider key |
| G-30 | Recipient without contact methods; team with no recipients; fallback recipient without phone | PAGE-052, -054, FALLBACK-023 | Define FAILED vs next fallback |
| G-31 | `channels` on SERVICE/TEAM pages | PAGE-060 | Ignore or 422 |
| G-32 | `recordDeliveryStatus` for unknown page | FALLBACK-021 | NotFound |
| G-33 | Ack at exact timeout boundary | FALLBACK-030 | Define ordering |
| G-34 | Ack-timeout order uses request `channels` or `defaultDirectChannels`; duplicate SMS when Slack/push fails and SMS is later in the list | FALLBACK-012, -034 | Clarify |
| G-35 | Settings snapshot for in-flight pages; durability of ack timers across restart | FALLBACK-035, -036 | Snapshot + persisted scheduler |
| G-36 | Tool recovery after fallback (double dispatch?) | FALLBACK-037 | No re-dispatch |
| G-37 | Ack token: signing, expiry, error codes; non-recipient ack | ACK-020, -022, -028 | Specify |
| G-38 | Ack on CANCELLED / FAILED / UNACKNOWLEDGED pages | ACK-023..025, END-033 | Specify |
| G-39 | Provider ack with unknown ref or arriving before `providerRef` persisted | ACK-026, -032 | Buffer / retry |
| G-40 | Ack timestamp earlier than trigger | ACK-034 | Clamp |
| G-41 | `provisionPagedUser` failure handling | SEAT-022 | Page by name, log |
| G-42 | Email match case sensitivity | SEAT-030 | Case-insensitive |
| G-43 | Which pages are "open" at incident end; does paged participation end on re-open | END-003, ACC-032 | Define |
| G-44 | Retry policy when tool `resolve` fails | END-020 | Retry with backoff |
| G-45 | Out-of-order `IncidentStateChanged` before `IncidentDeclared` | END-030 | Check incident state before dispatch |
| G-46 | Bounds for `directAckTimeout`, `fatigueThreshold`, empty channel list | SET-024, -025, -030, -032 | Define ranges |
| G-47 | [v1] Shift handover validation: roles not held by `fromUser`, empty roles, incoming already holds role, which text is "the summary" used as note | SHIFT-020..023, -031 | Specify |
| G-48 | [v1] Prefill when `context` is unavailable | SHIFT-024 | Degrade to empty |
| G-49 | How v1/Later endpoints behave in an MVP build (feature flags) | SHIFT-033 | Specify |
| G-50 | `ResponderFatigueThresholdReached` is an `IncidentEvent` but "not on timeline" — should override `timelineVisible()=false` (common §3.3) | FAT-022 | State explicitly |
| G-51 | [Later] Fatigue prompt with no IC; threshold change mid-session | FAT-032, -034 | Specify |
| G-52 | [Later]/[v1] Load window clipping; invalid bulk cursor | LOAD-020, -030 | Specify |
