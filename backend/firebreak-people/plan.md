# firebreak-people Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the `firebreak-people` module: incident roles and handovers, participants, on-call lookup, paging with fallback and acknowledgement, and the REST API and events around them (requirement.md §5.2, FR-PPL-01..08).

**Architecture:** Domain services in `com.firebreak.people.internal`, exposed only through interfaces, records, events and SPIs in `com.firebreak.people.api`. The module talks to `admin`, `catalog`, `incident` and `context` through narrow outbound ports it owns in `internal.port`, so it builds and tests today with fakes; real adapters are a separate, blocked task. Storage is behind repository interfaces with in-memory implementations until the app adds PostgreSQL. Time is always an injected `java.time.Clock`. Paging escalation is driven by a persisted `nextEscalationAt` plus a sweeper, so it is deterministic under a fake clock and survives restart.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0, JUnit 5 and AssertJ via `spring-boot-starter-test`, standalone MockMvc for controllers. Maven wrapper at `backend/mvnw.cmd`.

**Spec:** `backend/firebreak-people/specs.md`; test cases `backend/firebreak-people/test.md` (IDs below drop the `TC-PPL-` prefix); `requirement.md` v0.3; contracts in `backend/firebreak-common/specs.md` §2, §3; decisions in `docs/open-questions.md`; scaffold rules in `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`.

## Current status

| Exists | Missing |
|--------|---------|
| Maven module `firebreak-people`, registered in `backend/pom.xml` and `firebreak-app`; depends on `firebreak-common` and `spring-modulith-api` only | Every class: no api types, services, SPIs, events, controllers, tests |
| Packages `com.firebreak.people`, `.api`, `.internal`, each with `package-info.java` only; root has `@ApplicationModule(displayName = "People")` | Dependencies for web, validation and tests (`pom.xml`) |
| `ModuleStructureTest` in `firebreak-app` (Modulith verify, only `package-info` in module roots) passes against the empty module | `src/test` is absent |
| `firebreak-common` has only `DomainEvent { Instant occurredAt(); }` | Common kernel types the spec assumes: `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId`, `IncidentEvent`, `Actor`, `AuditEvent`, `RequestContext`, `FirebreakException` family, `ApiError`, and `DomainEvent.eventId()/orgId()` |
| `admin`, `catalog`, `incident`, `context` exist as empty scaffolds (`package-info` only) | Their `api` types (`Directory`, `IncidentAccess`, `IncidentDeclared`, ...) that people consumes |
| Spec, test plan, scaffold, git history (`a1b22c4` added specs/tests; no people code) | Frontend `features/people/` (tracked separately, see Out of this plan) |

Nothing from the spec is implemented; every task below is open.

## Global Constraints

- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0; Maven group `com.firebreak`, version `0.1.0-SNAPSHOT`.
- Package root `com.firebreak.people`; `api` is public, `internal` is private; the module root holds only `package-info.java`.
- The people pom depends only on `firebreak-common` (scaffold rule). Spec §9 allows admin, catalog, incident, context; do not add them until Task 14.
- Modules talk through events in `com.firebreak.<area>.api.events` and SPIs in `api.spi`; people never depends on `actions`, `comms`, `timeline` or `integrations`.
- Inject `java.time.Clock`; never call `Instant.now()` (common §2). IDs shared via common are `OrgId, UserId, TeamId, ServiceId, IncidentId`; `RoleDefinitionId, RoleAssignmentId, PageId, ShiftHandoverId` live in `people.api`.
- REST base `/api/v1`; JSON camelCase; ISO-8601 UTC; errors are `ApiError`; Validation->422, Conflict->409, NotFound->404, Forbidden->403; restricted incidents the caller cannot view return 404, never 403 (NFR-08).
- Every state change publishes one `AuditEvent` (before/after); rejected requests publish nothing (EVT-016).
- SPI calls (`OnCallProvider`, `DirectPageChannel`) run under a 3 s timeout; pages dispatch on a dedicated executor (NFR-04, NFR-02).
- Restricted incidents: outbound `PageMessage` carries incident id and severity only, never the title (FR-DEC-07).
- Defaults: `directAckTimeout` = 5 min; `fatigueThreshold` = null (off); on-call display cache TTL 60 s, fallback retention 24 h.
- Tests are plain JUnit with fakes and a mutable `Clock`; run one class with `backend\mvnw.cmd -pl firebreak-people -am test -Dtest=<Class> -Dsurefire.failIfNoSpecifiedTests=false`.
- No git commits unless the user asks; each task ends with a green verification run.

### Decisions this plan takes for gaps (test.md section 7 "Suggested resolution")

| Gap | Decision used |
|-----|---------------|
| G-03 | `PageOptions(@Nullable String message, @Nullable List<PageChannel> channels)` |
| G-05/06 | Archiving a built-in or re-key of `IC`: 409 / 422; re-archive is idempotent; assigning or defaulting an archived role: 422 |
| G-09/11/13 | Unknown, cross-org or deactivated user: 422; reassign to same holder is a no-op; handover to self: 422; deactivated recipients are skipped |
| G-10 | Unassign empty role: idempotent 2xx, no event; handover of empty role: 409 |
| G-12 | AC3 wins: assigning a held role replaces the holder; 409 only for a lost concurrent race on an empty IC |
| G-17 | Assign / join / page on Resolved or Declined: 409; unassign IC allowed once not open |
| G-20/21 | join/leave idempotent; original `joinSource` kept |
| G-22 | `LeaveReason { LEFT, INCIDENT_ENDED, SHIFT_HANDOVER }` |
| G-23/26/27/31 | Lookup with tool down returns cache (`stale=true`) else owning-team answer; PERSON pages are always DIRECT in this plan (mapping a person to a tool user is not specified); restricted incidents ignore custom `message`; `channels` ignored for SERVICE/TEAM tool route |
| G-28/38 | Cancel or ack on a terminal page: 409, except late ack on `UNACKNOWLEDGED` which is recorded and moves to `ACKNOWLEDGED` |
| G-30 | No recipients or no contact method: delivery `FAILED`; page `FAILED` with reason when nothing can be sent |
| G-33 | Ack wins over a timer firing at the same instant |
| G-34/35 | Escalation order is the request `channels` else `defaultDirectChannels`; a channel already attempted is not repeated; settings snapshotted onto the page at trigger |
| G-37 | Ack token: HMAC-SHA256 over `pageId|expiry`; default validity 24 h (`firebreak.people.ack-token-ttl`); bad token 401, expired 410, non-recipient session 403 |
| G-40/41/42 | Ack earlier than trigger is clamped to `triggeredAt`; `provisionPagedUser` failure pages by name and logs; email match is case-insensitive |
| G-43 | Open pages = `TRIGGERED` and `DISPATCHED`; acknowledged pages stay |
| G-45 | Declaration handler checks incident state first and skips an already ended incident |
| G-46 | `directAckTimeout` in [30 s, 1 h]; `fatigueThreshold` >= 15 min or null; channel list non-empty, no duplicates, subset of PUSH/SLACK/SMS/VOICE |
| G-02, G-04 | Spec typo fixed in code only: `GET/PUT /people/settings` is its own row; success codes: POST create 201, others 200, DELETE 204 |

## Review Focus

1. Two people claiming an empty IC, or reassign racing unassign, must never yield two active holders (ROLE-052, ROLE-053) -> Task 4.
2. An ack racing a timeout, a cancel, a second ack or a tool webhook that lands before `providerRef` is stored: exactly one terminal transition, one `PageAcknowledged`, no lost ack (FALLBACK-030, PAGE-058, ACK-031, ACK-032) -> Tasks 8, 9.
3. A restricted incident's title leaking in a page message, an ack response or a 403-vs-404 difference (DECL-006, PAGE-016, ACK-037, ACC-020..025) -> Tasks 7, 9, 11, 12.
4. A page to a person with no contact method, an empty team, or a tool returning nobody must end visibly `FAILED` or answer "no one on call", never "dispatched" silently (PAGE-052, PAGE-054, FALLBACK-023, ONCALL-030) -> Tasks 6, 7.
5. Redelivered or out-of-order `IncidentDeclared` / `IncidentStateChanged` (new `eventId`, Resolved before Declared) must not duplicate pages, IC rows or sessions (DECL-021, DECL-022, DECL-036, END-021, END-030) -> Task 10.

---

## File structure (decided once)

- `api`: ids, enums (`OnCallTool`, `PageChannel`, `PageTarget` types, `PageState`, `PageRoute`, `AckSource`, `JoinSource`, `LeaveReason`, `RoleAssignmentKind`), views (`RoleDefinition`, `RoleAssignmentView`, `ParticipantView`, `PageView`, `OnCallAnswer`, `OnCallResponder`, `PeopleSettings`), service interfaces (spec §4.1), `api.events.*` (spec §5), `api.spi.{OnCallProvider, DirectPageChannel}` and their value types (`OnCallRef`, `PageMessage`, `ProviderPage`, `DeliveryResult`, `AckLink`, `ContactMethod`, `ExternalResponder`).
- `internal.port`: `DirectoryPort`, `PagedParticipationPort`, `CatalogPort`, `IncidentPort`, `OrgAccessPort` (v1 adds `ContextPort`). These are the only seam to other modules.
- `internal.role`, `.participant`, `.assignment`, `.settings`, `.oncall`, `.paging`, `.declaration`, `.web`: one package per responsibility, each with its repository interface and in-memory implementation.
- `src/test/java/com/firebreak/people/...` mirrors `internal`; `testsupport` holds `MutableClock`, `RecordingEvents`, fakes for ports and SPIs.

---

### Task 1: Foundations (pom, common kernel gate, ports, test support)

**Traces:** Global Constraints; common/specs.md §2; spec §9; test.md §1.5 fixtures.

**Files:**
- Modify: `backend/firebreak-people/pom.xml` (add `spring-boot-starter-web`, `spring-boot-starter-validation`, `spring-boot-starter-test` test scope)
- Modify (only if absent from `firebreak-common`; coordinate with common's owner first): `backend/firebreak-common/src/main/java/com/firebreak/common/` types listed in Interfaces
- Create: `people/api/{ids, enums, views, spi}` shells per File structure; `people/internal/port/*Port.java`
- Create: `src/test/java/com/firebreak/people/testsupport/{MutableClock, RecordingEvents, FakeDirectory, FakeCatalog, FakeIncidents, FakeOrgAccess, StubOnCallProvider, StubDirectPageChannel, Fixtures}.java`
- Test: `src/test/java/com/firebreak/people/testsupport/FixturesTest.java`

**Interfaces:**
- Consumes (from common, required): `record OrgId(UUID)`, `UserId`, `TeamId`, `ServiceId`, `IncidentId`; `interface IncidentEvent extends DomainEvent { IncidentId incidentId(); Actor actor(); default boolean timelineVisible() }`; `DomainEvent.eventId()`, `orgId()`; `sealed interface Actor` (`UserActor(UserId)`, `SystemActor(String)`, `IntegrationActor(String)`); `record AuditEvent(orgId, actor, entityType, entityId, action, before, after, occurredAt)`; `interface RequestContext { OrgId orgId(); Actor actor(); }`; `NotFoundException, ForbiddenException, ConflictException, ValidationException`.
- Produces (ports, in `internal.port`):
  - `DirectoryPort`: `Optional<UserRef> user(UserId)`, `Optional<UserRef> userByEmail(OrgId, String)`, `List<ContactMethod> contactMethods(UserId)`, `List<UserRef> escalationContacts(OrgId, TeamId)`, `Optional<OnCallRef> teamOnCallRef(TeamId)`; `UserRef(UserId id, OrgId orgId, String name, String email, boolean active)`.
  - `OrgAccessPort`: `OrgRole orgRole(UserId)`; `boolean hasSeat(UserId)`.
  - `PagedParticipationPort`: `UserId provisionPagedUser(OrgId, String email, String name, IncidentId)`; `void grantPagedParticipation(OrgId, UserId, IncidentId, Instant)`; `void endPagedParticipation(OrgId, UserId, IncidentId)`.
  - `CatalogPort`: `Optional<ServiceRef> service(OrgId, ServiceId)` with `ServiceRef(ServiceId, Optional<TeamId> owningTeam, Optional<OnCallRef> onCall)`; `List<ServiceId> relatedServices(ServiceId)`.
  - `IncidentPort`: `Optional<IncidentSummary> incident(IncidentId)` (`orgId, severity, restricted, title, state{open|ended}`); `boolean canView(IncidentId, UserId)`; `boolean canEdit(IncidentId, UserId)`; `void addMember(IncidentId, UserId, MemberReason{PAGED, ROLE_ASSIGNED})`.

- [ ] **Step 1: Failing test** `FixturesTest.fixturesBuildTheTestPlanWorld`: `Fixtures.world()` exposes org-A/org-B, users alice..zoe, teams `team-pay`..`team-pd`, services `svc-pd`..`svc-orphan`, incidents `INC-1`, `INC-R`, `INC-RES`; assert `world.directory().escalationContacts(orgA, teamPay)` equals `[bob]` and `team-flat` yields `[dan]` (rita deactivated excluded); `MutableClock.advance(Duration.ofMinutes(5))` moves `instant()`.
- [ ] **Step 2: Run** `-Dtest=FixturesTest`; expected FAIL (classes missing / pom deps).
- [ ] **Step 3: Implement** pom changes, check `firebreak-common` for the kernel types and add any missing as small records/interfaces exactly per common/specs.md §2 (including the `DomainEvent` extension), then the ports and test support. `RecordingEvents` implements `ApplicationEventPublisher` and offers `of(Class<E>)`.
- [ ] **Step 4: Run** `FixturesTest` plus `backend\mvnw.cmd -pl firebreak-app -am test -Dtest=ModuleStructureTest -Dsurefire.failIfNoSpecifiedTests=false`; expected PASS (boundaries still valid, module root still only `package-info`).

---

### Task 2: Role definitions

**Traces:** FR-PPL-01, FR-ADM-01; specs §3.1, §4.1 `RoleDefinitionService`, AC1; ROLEDEF-001..009, 012..014, 020..028, 030..035, 037.

**Files:**
- Create: `api/RoleDefinitionService.java`, `api/RoleDefinition.java`, `api/{NewRoleDefinition, RoleDefinitionChanges}.java`, `api/RoleDefinitionId.java`
- Create: `internal/role/{RoleDefinitionRepository, InMemoryRoleDefinitionRepository, RoleDefinitionServiceImpl, BuiltInRoles}.java`
- Test: `internal/role/RoleDefinitionServiceTest.java`

**Interfaces:**
- Consumes: `RequestContext`, `Clock`, `ApplicationEventPublisher`, `OrgAccessPort`.
- Produces: `RoleDefinitionService` exactly as spec §4.1 (omit `defaultsForType` until Task 16); `RoleDefinition(id, orgId, key, name, description, builtIn, incidentTypeIds, sortOrder, archived)`. Later tasks use `list(org, false)` and a package-level `RoleDefinitionRepository.byId/byKey`.

- [ ] **Step 1: Failing tests** in `RoleDefinitionServiceTest`:
  - `newOrgListsFourBuiltIns` (001): keys exactly `IC, COMMS_LEAD, SCRIBE, TECH_LEAD`, `builtIn=true`, non-blank name and description.
  - `seedingIsIdempotentAndAuditedOnce` (002, 032): three lists and 10 parallel lists -> 4 rows, one `AuditEvent(CREATED)` per built-in.
  - `adminCreatesCustomRoleWithSlugKey` (003, 013): name "Customer Liaison" -> key `customer-liaison`; unicode name round-trips; audit CREATED; `RecordingEvents.of(IncidentEvent)` empty.
  - `updateRenamesBuiltInButKeepsKey` (004, 005): `IC` renamed "Incident Lead", key still `IC`.
  - `archiveHidesFromDefaultList` (006, 007, 008-support, 033): archived omitted unless `includeArchived`; second archive no extra audit.
  - `listOrderedBySortOrder` (009).
  - `builtInCannotBeArchived` (020): `ConflictException`, no audit. `icKeyCannotChange` (021): `ValidationException`.
  - `duplicateKeyRejected` (022, 031): custom `liaison` twice and key `IC` -> `ConflictException`; parallel creates -> exactly one succeeds. `blankNameRejected` (023): `ValidationException` naming `name`; over-length (035, 10,000 chars) rejected (limits 120 name / 2,000 description).
  - `crossOrgAndUnknownAreNotFound` (027, 028). `onlyAdminMayWrite` (024, 025) via `OrgAccessPort`: `ForbiddenException`. Same custom key in two orgs allowed (030); built-in renamed to a custom role's name allowed (037).
  - `roleDefinitionDoesNotCarryChecklistReference` (012): record components contain no checklist field.
- [ ] **Step 2: Run** `-Dtest=RoleDefinitionServiceTest`; expected FAIL.
- [ ] **Step 3: Implement** `RoleDefinitionServiceImpl` and in-memory repository; seeding happens inside `list`/`create` under a per-org lock; slug = lower-case, non-alphanumerics to `-`, collision -> `ConflictException`. Role changes publish `AuditEvent` only (014).
- [ ] **Step 4: Run** `RoleDefinitionServiceTest`; expected PASS.

---

### Task 3: Participants

**Traces:** FR-PPL-06, FR-ADM-06; specs §3.3, `ParticipantService`; PART-001..008 (service level), 021, 030..033, 036; EVT-005, EVT-006.

**Files:**
- Create: `api/ParticipantService.java`, `api/{ParticipantView, ParticipantSession}.java`, `api/{JoinSource, LeaveReason}.java`, `api/events/{ParticipantJoined, ParticipantLeft}.java`
- Create: `internal/participant/{ParticipantRepository, InMemoryParticipantRepository, ParticipantServiceImpl}.java`
- Test: `internal/participant/ParticipantServiceTest.java`

**Interfaces:**
- Consumes: `IncidentPort`, `OrgAccessPort.hasSeat`, `Clock`, events.
- Produces: `ParticipantService` as spec §4.1; `ParticipantView(userId, joinSource, seatless, sessions, currentRoleKeys, firstJoinedAt, lastLeftAt, activeFor)`; internal `endAllSessions(IncidentId, LeaveReason)` and `closeSession(IncidentId, UserId, LeaveReason)` used by Tasks 10 and 15; `ParticipantJoined(orgId, incidentId, actor, occurredAt, eventId, userId, joinSource, seatless)`, `ParticipantLeft(..., userId, leaveReason, activeDuration)`; seatless is true only for `PAGE_ACK` joins by users without an Admin/Responder seat (SEAT-033).

- [ ] **Step 1: Failing tests** `ParticipantServiceTest`:
  - `joinOpensSessionAndPublishes` (001): `ParticipantJoined(joinSource=SELF, seatless=false)`.
  - `leaveClosesSessionWithActiveDuration` (002): `activeDuration == Duration.between(joined, left)`; reason `LEFT`.
  - `rejoinOpensSecondSession` (003); `derivedValuesUseClock` (007): joined 10:00, left 11:00, rejoined 12:00, now 12:30 -> `activeFor == PT30M`, firstJoined 10:00, lastLeft 11:00.
  - `isActiveParticipantTracksSessions` (006).
  - `slackJoinAndLeaveUseChatChannel` (005).
  - `doubleJoinKeepsOneOpenSession` (030, 033 concurrent, 032 keeps original source); `leaveWhenNotParticipantIsNoOp` (021, 031): no event.
  - `seatlessOnlyViaPageAck` (SEAT-004/005/033 service part): `join(inc, vera, PAGE_ACK)` -> `seatless=true`; `join(inc, bob, PAGE_ACK)` -> false; `join(inc, vera, SELF)` -> false.
  - `joinOnEndedIncidentIsConflict` (034).
- [ ] **Step 2: Run** `-Dtest=ParticipantServiceTest`; expected FAIL.
- [ ] **Step 3: Implement** with a per-`(incidentId,userId)` striped lock; unique pair row; sessions list.
- [ ] **Step 4: Run** `ParticipantServiceTest`; expected PASS.

---

### Task 4: Role assignment, reassignment, handover, unassignment

**Traces:** FR-PPL-02; specs §3.2, `RoleAssignmentService`, AC3, AC4, AC5; ROLE-001..019, 030..042, 050..063; DECL-020 support.

**Files:**
- Create: `api/RoleAssignmentService.java`, `api/{RoleAssignmentView, RoleAssignmentId, RoleAssignmentKind}.java`, `api/events/{RoleAssigned, RoleHandedOver, RoleUnassigned}.java`
- Create: `internal/assignment/{RoleAssignmentRepository, InMemoryRoleAssignmentRepository, RoleAssignmentServiceImpl}.java`
- Test: `internal/assignment/RoleAssignmentServiceTest.java`

**Interfaces:**
- Consumes: `RoleDefinitionRepository` (Task 2), `ParticipantService.join` (Task 3), `IncidentPort.addMember/incident`, `DirectoryPort.user`, `RequestContext`.
- Produces: `RoleAssignmentService` as spec §4.1; internal `assignDefaultIc(IncidentId, UserId, Actor)` (kind `DEFAULT_DECLARER`) for Task 10 and `moveRoles(...)` hook for Task 15; `RoleAssignmentView(id, incidentId, roleId, roleKey, roleName, userId, kind, assignedAt, assignedBy, endedAt, endedReason, handoverNote, shiftHandoverId)`; events as spec §5 (`RoleAssigned(roleId, roleKey, userId, previousUserId?, kind, note?)`). Authorisation (holder/IC/Admin may hand over) is enforced here via `IncidentPort` + `OrgAccessPort`.

- [ ] **Step 1: Failing tests** `RoleAssignmentServiceTest`:
  - `assignEmptyRole` (001, 018): `kind=ASSIGNED`, `RoleAssigned(previousUserId=null)`, audit; `addMember(..., ROLE_ASSIGNED)` called (015).
  - `reassignHeldRoleEndsOldRow` (002, 003, 019): old row `endedReason=REPLACED`, new `REASSIGNED`, exactly one active holder; note optional.
  - `assigningNonParticipantJoinsAsRole` (004) / `existingParticipantNoNewSession` (005); `onePersonSeveralRoles` (006).
  - `handoverRequiresNote` (031, 032): blank or whitespace -> `ValidationException` naming `note`, no events, no audit (EVT-016).
  - `handoverRecordsFromToNote` (007, 008, 009, 014): `RoleHandedOver(fromUserId=bob, toUserId=carol, note, shiftHandoverId=null)`; IC and Admin may hand over a role they do not hold; non-holder Responder -> `ForbiddenException` (033).
  - `unassignNonIc` (010): `endedReason=UNASSIGNED`, `RoleUnassigned`, still participant; empty role -> no-op (041); handover of empty role -> `ConflictException` (042).
  - `unassignIcOnOpenIncidentConflicts` (030, 063): `ConflictException`, IC unchanged, no `RoleUnassigned`, no audit; allowed once Resolved/Declined (061, 062).
  - `currentHistoryAndHolderOf` (011, 012, 013): current lists one entry per non-archived role incl. empty slots; history in `assignedAt` order; `holderOf(inc,"COMMS_LEAD")` Optional then empty.
  - `assignmentsNeverDeleted` (058): five reassigns -> 6 rows, 5 `REPLACED`.
  - validation: unknown/other-org user or role -> 422/404 (035..038), deactivated user 422 (054), archived role 422 (ROLEDEF-034), same holder no-op (050), handover to self 422 (051), ended incident 409 (060), unicode and 10,000-char note (059; limit 2,000 -> 422 above).
  - **[Review Focus 1]** `concurrentIcClaimsNeverProduceTwoHolders` (052): bob and carol claim empty IC in parallel -> one active IC; second either applied as `REASSIGNED` or `ConflictException`. `concurrentReassignAndUnassignSerialize` (053).
- [ ] **Step 2: Run** `-Dtest=RoleAssignmentServiceTest`; expected FAIL.
- [ ] **Step 3: Implement** `RoleAssignmentServiceImpl`: all mutations for one incident run under a striped lock keyed by `IncidentId` and validate before writing; one `AuditEvent` per accepted change; publish events after the state is saved.
- [ ] **Step 4: Run** `RoleAssignmentServiceTest`; expected PASS.

---

### Task 5: People settings

**Traces:** specs §3.6; D2; SET-001..003, 020..025, 030..033; AC12 (defaults).

**Files:**
- Create: `api/PeopleSettingsService.java`, `api/PeopleSettings.java`, `api/PageChannel.java`
- Create: `internal/settings/{PeopleSettingsRepository, InMemoryPeopleSettingsRepository, PeopleSettingsServiceImpl}.java`
- Test: `internal/settings/PeopleSettingsServiceTest.java`

**Interfaces:**
- Produces: `PeopleSettings(List<PageChannel> defaultDirectChannels, Duration directAckTimeout, @Nullable Duration fatigueThreshold)` with defaults `[PUSH, SMS, VOICE]`, `PT5M`, `null`; `PeopleSettingsService.get/update`. Task 7 reads `get(org)`.

- [ ] **Step 1: Failing tests:** `newOrgDefaults` (001); `adminUpdatesAndAudits` (002, 003: before/after audit, no feature event, fatigue back to null); `responderCannotUpdateViewerCannotRead` (020, 021); `invalidValuesRejected` (022 duplicates, 023 `EMAIL`/`TOOL` not representable in `PageChannel` subset check, 024 `PT0S` and `-PT1M`, 025 negative fatigue, 030 empty list, 032 `PT24H`) -> `ValidationException`; `settingsIsolatedPerOrg` (031); `concurrentUpdatesBothAudited` (033).
- [ ] **Step 2: Run** `-Dtest=PeopleSettingsServiceTest`; expected FAIL.
- [ ] **Step 3: Implement** with bounds from Global decisions (G-46); `PageChannel` enum has `PUSH, SLACK, SMS, VOICE, TOOL`; settings accept only the first four.
- [ ] **Step 4: Run**; expected PASS.

---

### Task 6: On-call lookup and cache

**Traces:** FR-PPL-03, FR-PPL-05; Req-D2, D1, D3; specs §3.4a/§3.6/§3.6a, `OnCallService`, §4.2 `OnCallProvider`; AC6, 6a, 6b; ONCALL-001..011, 020, 022, 025, 026, 030..038; EVT-028.

**Files:**
- Create: `api/OnCallService.java`, `api/{OnCallAnswer, OnCallResponder, OnCallTool, OnCallWarning, OnCallSource}.java`, `api/spi/{OnCallProvider, OnCallRef, ProviderPage}.java`
- Create: `internal/oncall/{OnCallServiceImpl, OnCallCache, ResponderMapper}.java`, `internal/SpiTimeouts.java` (shared 3 s `call(Supplier<T>, Duration)` helper)
- Test: `internal/oncall/OnCallServiceTest.java`

**Interfaces:**
- Consumes: `CatalogPort`, `DirectoryPort` (`teamOnCallRef`, `escalationContacts`, `userByEmail`), `List<OnCallProvider>` (keyed by `tool()`), `Clock`.
- Produces: `OnCallService` per spec §4.1; `OnCallAnswer(targetRef, source, responders, fetchedAt, stale, warning)`; `OnCallResponder(userId?, name, email?, level, until?)`; `OnCallProvider` per spec §4.2 (`tool, isConnected, currentOnCall, trigger, resolve`); package-visible `OnCallCache.lastKnown(target)` (<= 24 h, per-org keys) and `SpiTimeouts.call` used by Task 7. `OnCallProvider.currentOnCall` signals an unknown reference with a dedicated `OnCallReferenceNotFoundException` (declared in `api.spi`).

- [ ] **Step 1: Failing tests** `OnCallServiceTest`:
  - `toolAnswerPerProvider` (001, 002, 003, 010): `source` matches the service's `OnCallRef.tool`; only that provider called; `stale=false`, `fetchedAt` set.
  - `teamUsesTeamReference` (005); `incidentAnswersListAffectedServicesAndRelated` (006).
  - `noToolConnectedFallsBackToOwningTeam` (004, 011, 033): `OWNING_TEAM_FALLBACK`, responders from `escalationContacts`, `warning=TOOL_NOT_CONNECTED`; contacts -> leads -> ACTIVE members via the port.
  - `cacheTtlSixtySeconds` (007, 008): call at +59 s no provider call, +61 s calls; `cacheIsPerOrg` (035).
  - `brokenReferenceWarns` (020): `warning=REFERENCE_NOT_FOUND`, responders = owning-team contacts.
  - `responderMappedToUserByEmailCaseInsensitive` (009, SEAT-030 lookup part); name-only responder has `userId=null` and no provisioning here (037); unicode names (038); `until` normalised to UTC (034).
  - **[Review Focus 4]** `toolReturnsNobodyIsExplicit` (030): `responders=[]`, source = tool, no silent fallback; `serviceWithoutOwnerOrToolWarns` (032): empty responders plus warning; `unknownServiceIsNotFound` (022).
  - `toolDownServesStaleCacheElseTeam` (025, 026, 031): at 2.9 s tool answer used; at 3.1 s call aborted at 3 s, cached responders `stale=true`, or owning team with no cache; never an exception to the caller; cache older than 24 h not used for fallback (036).
- [ ] **Step 2: Run** `-Dtest=OnCallServiceTest`; expected FAIL.
- [ ] **Step 3: Implement** `SpiTimeouts.call` with a virtual-thread `Future.get(3, SECONDS)` and cancel on timeout; cache keyed `(orgId, targetRef)` storing last success and its time.
- [ ] **Step 4: Run**; expected PASS.

---

### Task 7: Paging core: recipients, routing, dispatch

**Traces:** FR-PPL-04, FR-DEC-04 (paging part), FR-DEC-07, FR-ADM-06; NFR-02, NFR-04; D1, D3, A7, C6, I2, I3; specs §3.4, §3.4a, §4.1 `PagingService.page/cancel/list`, §4.2 `DirectPageChannel`; AC6a, 6b, 9, 10, 13a, 13b; PAGE-001..004, 006, 007..009, 011..020, 030..035, 037..039, 050..057, 059..063; FALLBACK-001..004, 010, 011, 020, 023, 038; SEAT-001, 007, 021, 022, 030..032, 034; DECL-006, 007; EVT-007, 008, 019 contract, 029.

**Files:**
- Create: `api/PagingService.java`, `api/{PageView, PageTarget, PageOptions, PageId, PageState, PageRoute, PageReason, DeliveryStatus, AckSource}.java`, `api/spi/{DirectPageChannel, PageMessage, DeliveryResult, AckLink, ContactMethod}.java`, `api/events/{PageTriggered, PageDispatched, PageFailed, PageCancelled}.java`
- Create: `internal/paging/{Page, PageRepository, InMemoryPageRepository, PagingServiceImpl, RecipientResolver, RouteSelector, DirectSender, PageMessageFactory, PagingExecutorConfig}.java`
- Test: `internal/paging/PagingServiceTest.java`, `internal/paging/RecipientResolverTest.java`, `internal/paging/PagingRoutingTest.java`

**Interfaces:**
- Consumes: `OnCallService` + cache + `SpiTimeouts` (Task 6), `PeopleSettingsService` (Task 5), `ParticipantService` (Task 3), all ports, `DirectPageChannel` beans.
- Produces: `PagingService.page(IncidentId, PageTarget, PageOptions) -> PageView`, `cancel(PageId)`, `list(IncidentId)`; `PageTarget` = `Person(UserId) | Team(TeamId) | Service(ServiceId)`; internal `PagingServiceImpl.triggerDeclarationPage(IncidentId, ServiceId, Actor)` (idempotent on `(incidentId, serviceId, DECLARATION)`) for Task 10; `Page` aggregate carries `settingsSnapshot` and `nextEscalationAt` for Task 8; `PageView(id, incidentId, target, route, reason, state, recipients, deliveries, tool, providerRef, triggeredAt, dispatchedAt, acknowledgedBy, acknowledgedAt, ackSource, endedAt, endReason)`.

Routing, in decision order (the implementer cannot infer this from the signature):

| Target | Condition | Route and recipients |
|--------|-----------|----------------------|
| SERVICE / TEAM | provider connected, reference found, `trigger` ok within 3 s | `ON_CALL_TOOL`; recipients = current on-call |
| SERVICE / TEAM | tool throws, times out, or "reference not found" | `FALLBACK_DIRECT` (timeout/error) or `DIRECT` (broken ref); SMS+VOICE to cached on-call (<=24 h), else owning-team contacts -> leads -> ACTIVE members |
| SERVICE / TEAM | no tool connected / no reference | `DIRECT` to owning-team contacts -> leads -> members |
| PERSON | always | `DIRECT`, channels from `options.channels` else `defaultDirectChannels`; Slack or push failure adds SMS+VOICE (`fallback=true`) |
| any | nothing can be sent | state `FAILED`, `PageFailed(reason)`; no `PageDispatched` |

Recipient resolution: tool responder with email matching no user -> `PagedParticipationPort.provisionPagedUser`; on failure, recipient shown by name, page still triggered; responder without email is never provisioned and is paged through the tool only. Every resolved user gets `IncidentPort.addMember(PAGED)` and `grantPagedParticipation`. Restricted incidents build `PageMessage` from incident id and severity only.

- [ ] **Step 1: Failing tests** (names and assertions):
  - `PagingServiceTest.serviceThroughToolStoresProviderRef` (PAGE-001, 017, 020): `route=ON_CALL_TOOL`, `tool=PAGERDUTY`, `providerRef` set, `state=DISPATCHED`, event order `PageTriggered` then `PageDispatched(fallback=false)`, audit with recipients, `severitySnapshot`, `triggeredBy`.
  - `teamThroughTeamReference` (002); `personDirectDefaultChannels` (003): PUSH first, delivery row `(PUSH, bob, attemptedAt, OK)`; `personExplicitChannel` (004): only SMS with bob's phone; `pushReceivesUserNotContact` (019, EVT-029 `ackLink` ends `/pages/{id}/ack` with token).
  - `pagedUserBecomesMemberAndParticipation` (006, DECL-007): `addMember(PAGED)`, `grantPagedParticipation`.
  - `noToolConnectedGoesToEscalationContacts` (011..014, AC6a): `[bob]`, `[carol]`, `[dan]` not rita; `brokenReferenceFallsBack` (015, 020 warning).
  - `restrictedMessageHasNoTitle` (016, DECL-006): payload contains id and severity, not the title token; custom `message` ignored (G-27).
  - `cancelDispatchedToolPageResolvesInTool` (008): `resolve(org, providerRef)` once, `PageCancelled`; `cancelTriggeredPageSendsNothing` (009, executor paused); terminal cancel -> `ConflictException` (036); wrong incident 404 (037).
  - `oneClickManualPageForAddedService` (010); `pageOnEndedIncidentConflicts` (059); validation: invalid target/channel 422, unknown or cross-org target 422/404, deactivated person 422, nobody to page (030..034, 053).
  - `RecipientResolverTest`: unknown email provisions once and reuses id (SEAT-001, 031, 034), case-insensitive match (030), no-email responder not provisioned (021, PAGE-056), `provisionPagedUser` throws -> by name, not FAILED (022), unicode name unchanged (032), Slack-originated page same path (007).
  - `PagingRoutingTest`: tool timeout -> `FALLBACK_DIRECT` with SMS+VOICE to cached carol and `dispatchedAt - triggeredAt <= 10 s` under fake clock plus 3 s timeout (FALLBACK-001, AC9); error without cache -> bob (002); 2.9 s tool latency is not a failure (038); Slack fails -> SMS and VOICE still sent, `fallback=true` (003, AC10); push fails -> SMS+VOICE (004); Slack unavailable skipped (010, 011); all channels fail -> `FAILED` with each attempt in `deliveries` (020, PAGE-035).
  - **[Review Focus 4]** `personWithoutContactMethodsFails` (PAGE-052): both deliveries `FAILED`, page `FAILED`, `PageFailed`; empty team -> `FAILED` "no recipients" (054); fallback recipient without phone moves to escalation contacts else `FAILED` (FALLBACK-023); deactivated escalation contact skipped (055).
  - `largeTeamFallbackPagesEveryone` (063): 200 members all paged inside 10 s on the dedicated executor.
  - double manual page makes two pages (050, 051); caller may page self (062); unicode/long message preserved (061).
- [ ] **Step 2: Run** `-Dtest='Paging*Test,RecipientResolverTest'`; expected FAIL.
- [ ] **Step 3: Implement** `PagingServiceImpl.page`: persist `TRIGGERED` and publish `PageTriggered`, hand dispatch to the `pagingExecutor` bean (bounded `ThreadPoolTaskExecutor`, named `paging-`), run `RouteSelector` then `DirectSender`, set `dispatchedAt`, publish `PageDispatched(dispatchLatencyMs)` and record Micrometer-free timing via a `PagingMetrics` interface (`paging.dispatch.latency`, wired in Task 13). `PageMessageFactory` is the only place that builds outbound messages.
- [ ] **Step 4: Run**; expected PASS.

---

### Task 8: Direct-page escalation timers and delivery status

**Traces:** D2; specs §3.4 ack timeout, §4.1 `recordDeliveryStatus`; AC12; FALLBACK-005..009, 012, 021, 022, 030..037; END-006 support.

**Files:**
- Create: `internal/paging/{PageEscalationSweeper, EscalationPlanner}.java`
- Modify: `internal/paging/{PagingServiceImpl, Page}.java`; `api/PagingService.java` (add `recordDeliveryStatus`); `api/events/PageUnacknowledged.java`
- Test: `internal/paging/PageEscalationTest.java`

**Interfaces:**
- Consumes: `Page.settingsSnapshot`, `nextEscalationAt` (Task 7), `DirectPageChannel`.
- Produces: `PagingService.recordDeliveryStatus(PageId, PageChannel, DeliveryStatus, @Nullable String error)`; `PageEscalationSweeper.runDue()` (scheduled every 5 s in production, called directly in tests) which advances `DISPATCHED` direct pages whose `nextEscalationAt <= now`; `PageUnacknowledged(pageId)`.

- [ ] **Step 1: Failing tests** `PageEscalationTest` (fake clock, `sweeper.runDue()` after each `advance`):
  - `defaultsEscalatePushSmsVoiceThenUnacknowledged` (005, AC12): T0 PUSH, +5 min SMS, +10 min VOICE, +15 min `UNACKNOWLEDGED`, `PageUnacknowledged`, `endedAt`.
  - `customTimeoutAndOrder` (007, 012): `PT2M` -> +2, +4, +6; settings `[SMS,VOICE,PUSH]` honoured; single channel -> `UNACKNOWLEDGED` after 5 min (033).
  - `toolPagesNeverReEscalate` (008): 1 h with no ack, still `DISPATCHED`, zero direct deliveries.
  - `channelNotRepeated` (034): `[SLACK,SMS,VOICE]`, Slack fails at T0 -> SMS sent once at T0, next escalation VOICE.
  - `lateUndeliveredTriggersNextChannel` (009); `delivered` status only updates the row (022); unknown page -> `NotFoundException` (021); late status after ack or cancel is recorded without a new channel (031, 032).
  - `settingsSnapshotAtTrigger` (035): changing the timeout mid-page does not change that page.
  - `restartSafeSchedule` (036): a new sweeper instance over the same repository escalates after advancing past the timeout.
  - **[Review Focus 2]** `ackAtBoundaryBeatsTimer` (030): ack and `runDue` at `T0+5:00` -> `ACKNOWLEDGED`, never `UNACKNOWLEDGED`, at most one extra delivery.
  - `toolRecoveryDoesNotRedispatch` (037).
- [ ] **Step 2: Run** `-Dtest=PageEscalationTest`; expected FAIL.
- [ ] **Step 3: Implement** the sweeper under the page's own lock; each page state transition uses compare-and-set on `state` so ack, cancel and timer cannot both win.
- [ ] **Step 4: Run** `PageEscalationTest` and `PagingServiceTest`; expected PASS.

---

### Task 9: Acknowledgements and paged participation

**Traces:** FR-PPL-04, FR-PPL-06, FR-ADM-06; C7/A6; specs §3.4 first-ack-wins and ack side effects, §4.1 `acknowledge`, `recordProviderAck`; AC11, AC13; ACK-001..007, 020..028, 030..037; SEAT-002..006, 020; PAGE-057, 058; EVT-009, 013, 025, 026.

**Files:**
- Create: `api/events/PageAcknowledged.java`, `internal/paging/{AckTokenService, AckService}.java`, `api/spi/ExternalResponder.java`
- Modify: `api/PagingService.java` (add `acknowledge`, `recordProviderAck`), `internal/paging/PagingServiceImpl.java`
- Test: `internal/paging/AckServiceTest.java`, `internal/paging/AckTokenServiceTest.java`

**Interfaces:**
- Consumes: Task 7 pages, Task 3 `join(PAGE_ACK)`, `IncidentPort.addMember`, `PagedParticipationPort`.
- Produces: `PageView acknowledge(PageId, UserId, AckSource)`; `recordProviderAck(OrgId, OnCallTool, String providerRef, ExternalResponder, Instant)`; `AckTokenService.issue(PageId, Instant expiresAt) -> String` and `verify(String token, PageId) -> void` (throws `UnauthorizedAckException` mapped to 401/410 in Task 12); `PageAcknowledged(pageId, acknowledgedBy?, ackSource, ackAt)`.

- [ ] **Step 1: Failing tests:**
  - `toolWebhookAcknowledges` (001): `ackSource=TOOL`, `acknowledgedAt=at`, `PageAcknowledged`, `ParticipantJoined(PAGE_ACK)`; `webAndLinkAndChatSources` (002..004).
  - `ackGrantsMembershipAndEditRights` (005): `addMember(PAGED)` once; `ackCancelsPendingEscalation` (006): no later channel (with Task 8 sweeper).
  - `firstAckWinsOthersRecorded` (030): second acker added as participant and a delivery, state unchanged, one `PageAcknowledged`; same user twice no-op (036); acker already a participant gets no new session (035).
  - `seatlessFlagOnJoin` (SEAT-003..005): vera `seatless=true`, bob `false`; paged participation ended when the incident ends (SEAT-006, asserted in Task 10).
  - Negatives: cancelled or failed page -> `ConflictException` (023, 025); late ack on `UNACKNOWLEDGED` accepted -> `ACKNOWLEDGED` and participant (024, END-033 for cancelled); unknown or other-org `providerRef` ignored without exception (026, 027); non-recipient session user `ForbiddenException`, 404 when restricted and not a member (022, ACC-024).
  - `AckTokenServiceTest`: valid token passes; tampered signature, token for another page, expired token rejected (020, 021, 028).
  - `ackWithoutAccountOrEmail` (033): `ACKNOWLEDGED`, `acknowledgedBy=null`, no participant; clock skew clamps `ackAt` to `triggeredAt` (034).
  - **[Review Focus 2]** `concurrentToolAndLinkAckTransitionOnce` (031): exactly one `PageAcknowledged`; `ackBeforeProviderRefPersistedIsBuffered` (032): ack for an unknown `providerRef` within the dispatch window is retried once the page stores it, not lost; `concurrentCancelAndAck` (PAGE-058): one terminal state and one of the two events.
  - **[Review Focus 3]** `restrictedAckByTokenLeaksNoTitle` (037): response body and `PageView` for a restricted incident contain no title.
- [ ] **Step 2: Run** `-Dtest='AckServiceTest,AckTokenServiceTest'`; expected FAIL.
- [ ] **Step 3: Implement** with the same compare-and-set transitions as Task 8; buffer unmatched provider acks in a small in-memory queue keyed by `(org, tool, providerRef)` drained when `providerRef` is stored.
- [ ] **Step 4: Run** all paging tests; expected PASS.

---

### Task 10: Declaration and incident-end handlers

**Traces:** FR-PPL-02, FR-DEC-04, FR-ADM-06; C6, A1; specs §6; AC2, AC7, AC13b, AC14; DECL-001..007, 009, 020..024, 030..036; END-001..006, 020..022, 030..033; SEAT-006; EVT-020..024.

**Files:**
- Create: `internal/declaration/{DeclarationHandler, IncidentEndHandler, DeclaredFacts, IncidentEndedFacts, ProcessedEventLog}.java`
- Test: `internal/declaration/DeclarationHandlerTest.java`, `internal/declaration/IncidentEndHandlerTest.java`

**Interfaces:**
- Consumes: `RoleAssignmentServiceImpl.assignDefaultIc` (Task 4), `ParticipantService`, `PagingServiceImpl.triggerDeclarationPage`, `cancelOpenPages(IncidentId, reason)` (add to paging here), `PagedParticipationPort.endPagedParticipation`, `IncidentPort`.
- Produces: `DeclarationHandler.onDeclared(DeclaredFacts(eventId, orgId, incidentId, actor, declaredBy?, source, type, affectedServiceIds, severity, occurredAt))`; `IncidentEndHandler.onStateChanged(IncidentEndedFacts(eventId, incidentId, toState, occurredAt))`. Facts are people-internal records because `incident.api` does not exist yet; Task 14 maps the real events onto them.

- [ ] **Step 1: Failing tests:**
  - `declarerBecomesIcAndParticipant` (DECL-001, 002): `RoleAssigned(kind=DEFAULT_DECLARER, roleKey=IC)`, `ParticipantJoined(DECLARER)`, audit; `nonUserDeclarerLeavesIcEmpty` (020): no `RoleAssigned`, declaration pages still created.
  - `onePagePerAffectedService` (003, 004, 009, 030): two services -> two `DECLARATION` pages via tool; duplicates collapse; none for `[]` (005); declarer also on call -> one session (035).
  - `restrictedDeclarationPageHidesTitle` (006) via real routing.
  - `oneToolDownOtherUp` (032); unknown service -> that page `FAILED`, others paged (031); manual page does not block the declaration page (034).
  - **[Review Focus 5]** `redeliveryAndReplayCreateNothing` (021, 022): same `eventId` and a new `eventId` both leave 2 pages, one IC row, one session; `redeliveryAfterIcReassigned` (033); `partialFailureRetry` (036): handler failing after page one then retried -> exactly one page per service, IC once.
  - `severityAndServiceChangesDoNotPage` (023, 024): `onSeverityChanged` and `onAffectedServicesChanged` do not exist as handlers; test asserts the public handler surface has only the two methods.
  - `resolveCancelsPagesAndClosesSessions` (END-001, 002, 005): both pages `CANCELLED` with `endReason`, tool `resolve` once, `PageCancelled` x2, sessions closed `INCIDENT_ENDED`, `ParticipantLeft.activeDuration=PT2H`, `endPagedParticipation` called for paged users (SEAT-006); acknowledged pages untouched (003); reopen and non-terminal states change nothing (004, 022); pending ack timers cleared (006).
  - **[Review Focus 5]** `redeliveredResolvedIsIdempotent` (END-021); `resolvedBeforeDeclaredSkipsPaging` (END-030); `toolResolveFailureStillCancelsLocally` (END-020, logged, retried once on next sweep); role assignments are not ended (END-031).
- [ ] **Step 2: Run** `-Dtest='DeclarationHandlerTest,IncidentEndHandlerTest'`; expected FAIL.
- [ ] **Step 3: Implement** both handlers as plain beans; `ProcessedEventLog` remembers `eventId`s and the page idempotency key `(incidentId, serviceId, DECLARATION)` is the second guard; handlers consult `IncidentPort.incident(...).state` first.
- [ ] **Step 4: Run**; expected PASS.

---

### Task 11: REST: role definitions, settings, roles, participants

**Traces:** specs §7 rows for `/incident-roles`, `/people/settings`, `/incidents/{id}/roles*`, `/incidents/{id}/participants*`; NFR-08; AC1, AC4, AC5, AC15, AC16; ROLEDEF-001, 003..006, 020..028, 033; ROLE-001, 007, 030, 031, 034..040; PART-001..004, 009, 020, 022, 023; SET-001, 002, 020, 021; ACC-001..003, 020, 021, 025..027, 030.

**Files:**
- Create: `internal/web/{RoleDefinitionController, PeopleSettingsController, IncidentRolesController, ParticipantsController, IncidentGate}.java` (`IncidentGate.requireView/requireEdit` maps no-view to `NotFoundException`)
- Test: `internal/web/RoleDefinitionControllerTest.java`, `IncidentRolesControllerTest.java`, `ParticipantsControllerTest.java`, `PeopleSettingsControllerTest.java`, `AccessSweepTest.java`, `testsupport/TestExceptionHandler.java` (maps `FirebreakException` family to `ApiError` like `firebreak-app` will)

**Interfaces:**
- Consumes: Tasks 2..5 services, `IncidentPort.canView/canEdit`, `RequestContext`. Request bodies: `{name, description}`, `{userId, note?}`, `{toUserId, note}`.
- Produces: the endpoints and status codes in specs §7 plus the decided codes (create 201, delete 204).

- [ ] **Step 1: Failing tests** (standalone MockMvc):
  - `incidentRolesApi`: `GET /incident-roles` for a new org lists four built-ins (ROLEDEF-001); Admin POST 201 and PUT/DELETE (003..006); Responder POST 403 (024); Viewer PUT/DELETE 403 (025); unauthenticated 401 with `ApiError.traceId` (026, ACC-026); other-org id 404 (028); archive built-in 409 (020); blank name 422 with `details[]` naming `name` (023).
  - `rolesApi`: `PUT /incidents/INC-1/roles/{scribeId}` 200 (ROLE-001); `POST .../handover` without note 422 (031) and with note 200 (007); `DELETE` IC on open incident 409 body `ApiError` (030); Viewer assign 403 (034, ACC-003); missing `userId` 422 (040); unknown role/incident 404 (037..039); `GET .../roles/history` and current list (ROLE-011/012).
  - `participantsApi`: join 2xx (PART-001), leave (002), list with roles, sessions, `activeFor`, UTC `Z` timestamps (004, 009), unauthenticated 401 (023), cross-org 404 (022).
  - `settingsApi`: defaults (SET-001), Admin PUT 200 (002), Responder PUT 403 and Viewer GET 403 (020, 021).
  - **[Review Focus 3]** `AccessSweepTest.restrictedIncidentIs404ForEveryEndpoint` (ACC-020, 021, 025): non-member and cross-org callers get 404 (never 403) from every endpoint in this task, body without title; membership revoked mid-session gives 404 at once (030); `PUT /incident-roles` and the paged-participant canEdit pass-through (ACC-001, 002).
- [ ] **Step 2: Run** `-Dtest='*ControllerTest,AccessSweepTest'`; expected FAIL.
- [ ] **Step 3: Implement** thin `@RestController`s under `/api/v1` calling services only; body validation with `jakarta.validation`; no business logic in controllers.
- [ ] **Step 4: Run**; expected PASS.

---

### Task 12: REST: on-call, pages, acknowledge

**Traces:** specs §7 rows for on-call, pages, `/pages/{pageId}/acknowledge`; NFR-08, NFR-09; AC6, AC6b, AC11, AC13b, AC16; ONCALL-001, 004, 020..024; PAGE-001, 007, 008, 010, 030..039; ACK-002, 003, 020..022, 028, 037; ACC-022, 024.

**Files:**
- Create: `internal/web/{OnCallController, PagesController, PageAckController}.java`
- Test: `internal/web/OnCallControllerTest.java`, `PagesControllerTest.java`, `PageAckControllerTest.java`, extend `AccessSweepTest`

**Interfaces:**
- Consumes: Tasks 6, 7, 9; `AckTokenService`. Page request `{targetType, targetId, message?, channels?}`; ack accepts a session user or `?token=` (query) / `X-Ack-Token` header, never both required.
- Produces: `GET /services/{id}/on-call`, `/teams/{id}/on-call` (Responder), `/incidents/{id}/on-call` (canView), `POST/GET /incidents/{id}/pages`, `POST .../pages/{pageId}/cancel`, `POST /pages/{pageId}/acknowledge`.

- [ ] **Step 1: Failing tests:** on-call 200 with `source=PAGERDUTY` (ONCALL-001), fallback shape with `warning` (004, 020), Viewer 403 (021), unknown/other-org 404 (022, 023), restricted 404 (024); `POST pages` 201 `PageView` (PAGE-001), list (007), cancel (008), Viewer 403 (030, 039), `targetType:"ROBOT"` 422 (031), `channels:["EMAIL"]` 422 (034), wrong incident 404 (037), restricted 404 (038); acknowledge with valid token and no session -> 200 `ackSource=LINK` (ACK-002), session user 200 `WEB` (003), tampered 401 (020), expired 410 (028), other page's token rejected (021), non-recipient 403 / 404 on restricted (022, ACC-024), second tap idempotent 200 (ACK-036); **[Review Focus 3]** restricted ack by token returns no title (037).
- [ ] **Step 2: Run** `-Dtest='OnCallControllerTest,PagesControllerTest,PageAckControllerTest,AccessSweepTest'`; expected FAIL.
- [ ] **Step 3: Implement** controllers; extend `AccessSweepTest` with pages, on-call and ack for restricted and cross-org callers (ACC-022, 024, 025).
- [ ] **Step 4: Run** the people module's full suite: `backend\mvnw.cmd -pl firebreak-people -am test`; expected PASS.

---

### Task 13: Event, audit and non-functional contract checks

**Traces:** NFR-02, NFR-03, NFR-04, NFR-07, NFR-08; specs §5, §10; EVT-001..016, EVT-028, EVT-029; LOAD-003; NFR-003, NFR-004, NFR-008, NFR-009, NFR-011.

**Files:**
- Create: `api/events/package-info.java` rules via test only; `internal/PagingMetrics` implementation `MicrometerPagingMetrics` (add `micrometer-core` to the pom)
- Test: `internal/EventContractTest.java`, `internal/AuditCoverageTest.java`, `internal/paging/PagingNonFunctionalTest.java`

**Interfaces:**
- Consumes: all event records and services from Tasks 2..10. Produces nothing new except the `paging.dispatch.latency` timer.

- [ ] **Step 1: Failing tests:**
  - `EventContractTest.everyPeopleEventIsAnIncidentEvent` (001): reflection over `com.firebreak.people.api.events`: implements `IncidentEvent`, has `eventId`, `orgId`, `incidentId`, `actor`, `occurredAt`; record components match specs §5 table (002..010); `PageTriggered` before `PageDispatched` before `PageAcknowledged` (013); role-definition and settings changes emit only `AuditEvent` (014).
  - `rejectedRequestsEmitNothing` (016): the rejected cases from Tasks 4 and 5 publish zero events.
  - `AuditCoverageTest` (015, NFR-008): each of assignment, handover, unassign, page create, page state change, settings update, role-definition create/update/archive yields exactly one `AuditEvent` with `entityType, entityId, action, before, after`.
  - `PagingNonFunctionalTest`: SPI timeout fires at 3 s +/- 100 ms for both `OnCallProvider` and `DirectPageChannel` stubs that hang (NFR-003); `PageDispatched.dispatchLatencyMs` equals `dispatchedAt - triggeredAt` and the timer records once per page (NFR-004); paging succeeds with all Slack beans absent (NFR-009, FALLBACK-010); 100 restricted incidents with unique title tokens send none of them (NFR-011); `PageTriggered/Acknowledged` and `ParticipantJoined/Left` carry the fields reporting needs (LOAD-003).
- [ ] **Step 2: Run** `-Dtest='EventContractTest,AuditCoverageTest,PagingNonFunctionalTest'`; expected FAIL (metric bean absent, any missing audit).
- [ ] **Step 3: Implement** `MicrometerPagingMetrics`; add any missing `AuditEvent` publications found by the tests (fix at the owning service, not by wrapping).
- [ ] **Step 4: Run** full module suite and `ModuleStructureTest`; expected PASS.

---

### Task 14: Wire real adapters and event listeners [BLOCKED until upstream `api` packages exist]

**Traces:** specs §6, §9; A1, A2, A3; EVT-020..024, EVT-030; ACC-032, ACC-033; scaffold rule on dependencies.

**Blocked on:** `admin.api` (`Directory`, `AccessPolicy`, `PagedParticipation`, `Directory.escalationContacts`), `catalog.api` (service owner and on-call reference), `incident.api` (`IncidentAccess`, `IncidentMembershipService`, `IncidentDeclared`, `IncidentStateChanged`, `AffectedServicesChanged`), `firebreak-app` `RequestContext` and exception mapping. Do not start until those exist; if their shape differs from the ports in Task 1, adapt the adapter, not the port.

**Files:**
- Modify: `backend/firebreak-people/pom.xml` (add `firebreak-admin`, `firebreak-catalog`, `firebreak-incident`; add `firebreak-context` only in Task 15), per common §3.2
- Create: `internal/adapter/{DirectoryAdapter, OrgAccessAdapter, PagedParticipationAdapter, CatalogAdapter, IncidentAdapter}.java`, `internal/declaration/IncidentEventListeners.java`
- Test: `internal/adapter/*AdapterTest.java`, `internal/declaration/IncidentEventListenersTest.java`; `firebreak-app` `ModuleStructureTest` as the gate

**Interfaces:**
- Consumes: the upstream `api` types above. Produces: `@ApplicationModuleListener` methods `onDeclared(IncidentDeclared)` and `onStateChanged(IncidentStateChanged)` that map to `DeclaredFacts` / `IncidentEndedFacts` and call Task 10 handlers; no listener for `AffectedServicesChanged` or `IncidentSeverityChanged`.

- [ ] **Step 1: Failing tests:** `IncidentEventListenersTest`: publishing a real `IncidentDeclared` with two affected services creates two `DECLARATION` pages (AC7); `AffectedServicesChanged` and `IncidentSeverityChanged` create nothing (EVT-023, 024); one `*AdapterTest` per adapter checks each port call delegates to the upstream api with the same arguments (e.g. `grantPagedParticipation(org, user, incident, pagedAt)`).
- [ ] **Step 2: Run** the new tests; expected FAIL.
- [ ] **Step 3: Implement** adapters and listeners; remove nothing from the ports. Decide with the owners how `OnCallRef` is exposed by `catalog` (G-15/EVT-030: if people must react to `UserDeactivated`, `OrgRoleChanged` and similar, record it as an open question; none is planned here because specs §6 lists none).
- [ ] **Step 4: Run** `backend\mvnw.cmd verify`; expected PASS including `ModuleStructureTest` (no cycles, no `internal` access across modules).

---

### Task 15: [v1] Shift handovers

**Traces:** FR-PPL-07; specs §3.5, `ShiftHandoverService`, §7 shift-handover rows, `ShiftHandoverCompleted`; AC17; SHIFT-001..007, 020..024, 030..034; ACC-023; EVT-003, 011.

**Blocked on:** `context.api` (`CurrentStateService.current`, `HypothesisService.list`) and Task 14; start after both.

**Files:**
- Create: `api/ShiftHandoverService.java`, `api/{ShiftHandoverView, ShiftHandoverDraft, ShiftHandoverRequest, ShiftHandoverId}.java`, `api/events/ShiftHandoverCompleted.java`, `internal/port/ContextPort.java`, `internal/handover/{ShiftHandoverServiceImpl, ShiftHandoverRepository, InMemoryShiftHandoverRepository}.java`, `internal/adapter/ContextAdapter.java`, `internal/web/ShiftHandoverController.java`
- Modify: `pom.xml` (add `firebreak-context`), `internal/assignment/RoleAssignmentServiceImpl.java` (add `moveRoles` in one transaction)
- Test: `internal/handover/ShiftHandoverServiceTest.java`, `internal/web/ShiftHandoverControllerTest.java`

**Interfaces:**
- Produces: `ShiftHandoverService` per spec §4.1; `ShiftHandoverRequest(fromUserId, toUserId, roleIds, stateSummary, openActionsSummary, currentHypothesis, notes, outgoingLeaves)`; `ContextPort.currentState(IncidentId) -> Optional<String>`, `hypotheses(IncidentId) -> List<HypothesisRef(statement, status)>`. The summary used as `handoverNote` is `stateSummary` (G-47).

- [ ] **Step 1: Failing tests:** `prefillBuildsFromContext` (001, 032): open and confirmed hypotheses included, rejected excluded, `openActionsSummary` empty; context failure returns empty sections with 200 (024). `completeMovesAllRolesAtomically` (002): bob holds IC+SCRIBE -> two `SHIFT_HANDOVER` rows with `shiftHandoverId`, bob rows `REPLACED`, two `RoleHandedOver`, one `ShiftHandoverCompleted`, audit; `outgoingLeavesClosesSession` (003, 004, reason `SHIFT_HANDOVER`); incoming joins as `ROLE` (005); `listReturnsFullSections` (006); `editedTextStoredVerbatim` incl. unicode (007). Negatives: partial failure (SCRIBE held by dan) rejects everything with no events (020); empty `roleIds` and missing summary 422 (022, 023); self handover 422 (030); viewer 403 on POST and prefill (021); restricted -> 404 for all three endpoints (ACC-023); concurrent shift handover and reassign never two holders (034); incoming already holds a role -> that role is a no-op, others move (031).
- [ ] **Step 2: Run** `-Dtest='ShiftHandover*Test'`; expected FAIL.
- [ ] **Step 3: Implement** through `RoleAssignmentServiceImpl.moveRoles` under the incident lock; the controller exists only when the v1 feature property `firebreak.people.v1.enabled=true` (SHIFT-033: otherwise 404).
- [ ] **Step 4: Run** module suite and `ModuleStructureTest`; expected PASS.

---

### Task 16: [v1] Incident-type default roles and `PeopleBulkQuery`

**Traces:** FR-DEC-06, H4; specs §3.1 `incidentTypeIds`, §4.1 `defaultsForType`, `PeopleBulkQuery`; ROLEDEF-010, 011, 036, 038; DECL-008; LOAD-004, 020, 031; ACC-028.

**Blocked on:** `incident.api` incident types (Task 14) and a system-caller notion in `admin.api`.

**Files:**
- Modify: `api/RoleDefinitionService.java` (add `defaultsForType`), `internal/role/RoleDefinitionServiceImpl.java`, `internal/port/IncidentPort.java` (`boolean typeExists(OrgId, IncidentTypeId)`), `internal/assignment/RoleAssignmentServiceImpl.java` (empty slots honour type)
- Create: `api/PeopleBulkQuery.java`, `api/{BulkPage, PeopleBulkRecord}.java` (or the shared one if `reporting` already owns it, check first), `internal/bulk/PeopleBulkQueryImpl.java`
- Test: `internal/role/RoleDefaultsForTypeTest.java`, `internal/bulk/PeopleBulkQueryTest.java`

**Interfaces:**
- Produces: `List<RoleDefinition> defaultsForType(OrgId, IncidentTypeId)`; `PeopleBulkQuery.page(OrgId, String cursor, int size)` ordered by `(occurredAt, id)`, opaque cursor, system callers only.

- [ ] **Step 1: Failing tests:** role scoped to `outage` is in `defaultsForType(outage)` not `security` (ROLEDEF-010); empty `incidentTypeIds` returned for every type (011); archived roles excluded (038); unknown type id rejected 422 (036); incident roles view shows the type's empty slot (DECL-008). Bulk: 250 records page as 100/100/50 with no duplicates or gaps (LOAD-004), insertion during paging keeps order (031), `"garbage"` cursor -> `ValidationException` (020), user session -> `ForbiddenException` (ACC-028), other org's rows never returned (LOAD-021).
- [ ] **Step 2: Run** `-Dtest='RoleDefaultsForTypeTest,PeopleBulkQueryTest'`; expected FAIL.
- [ ] **Step 3: Implement** both; cursor is base64 of the last `(occurredAt, id)`.
- [ ] **Step 4: Run** module suite; expected PASS.

---

### Task 17: [Later] Responder fatigue and load query

**Traces:** FR-PPL-08, FR-RPT-05; D2; specs §3.3 `fatiguePromptedAt`, §5 `ResponderFatigueThresholdReached`, §4.1 `ResponderLoadQuery`; AC18; FAT-001..004, 020..022, 030..035; END-007; LOAD-001, 002, 021, 030; EVT-012.

**Files:**
- Create: `api/ResponderLoadQuery.java`, `api/ResponderLoad.java`, `api/events/ResponderFatigueThresholdReached.java` (overrides `timelineVisible()` to `false`, G-50), `internal/participant/{FatigueMonitor, ResponderLoadQueryImpl}.java`
- Modify: `internal/participant/ParticipantServiceImpl.java` (fatigue flag in views), `api/ParticipantView.java`
- Test: `internal/participant/FatigueMonitorTest.java`, `internal/participant/ResponderLoadQueryTest.java`

**Interfaces:**
- Produces: `FatigueMonitor.runDue()` (scheduled, fake-clock driven in tests); one event per participant session, addressed to the IC; `ResponderLoad(userId, pagesReceived, pagesAcked, activeHours, incidents)`; `load(OrgId, Instant from, Instant to, @Nullable TeamId)` clips sessions to the window.

- [ ] **Step 1: Failing tests:** `promptAfterThresholdOncePerSession` (001..003): threshold `PT4H`, event at T0+4h with `activeDuration=PT4H`, none at T0+6h, new session prompts again; boundary 3h59m59s none, 4h00m00s one (030); flag appears in participant list (004); fatigue off by default (020); not delivered to non-IC and not timeline-visible (021, 022); session closed or incident resolved before threshold -> none (031, END-007); IC absent -> prompt held until an IC is set (032, G-51); IC is the fatigued user (033); threshold lowered mid-session fires on next run (034); `Instant` arithmetic across DST (035). Load: bob 3 pages (2 acked), 5 h active over 2 incidents -> `3, 2, 5, 2` (LOAD-001); team filter (002); window clipping counts 1 h for 09:00-11:00 with `from` 10:00 (030); cross-org isolation (021).
- [ ] **Step 2: Run** `-Dtest='FatigueMonitorTest,ResponderLoadQueryTest'`; expected FAIL.
- [ ] **Step 3: Implement** `FatigueMonitor` reading `PeopleSettings.fatigueThreshold` each run and `fatiguePromptedAt` on the session; `ResponderLoadQueryImpl` aggregates the page and session repositories.
- [ ] **Step 4: Run** the full suite and `ModuleStructureTest`; expected PASS.

---

## Out of this plan

- Frontend `frontend/apps/web/src/features/people/` (specs §8; UI-001..032, NFR-006, NFR-012, NFR-013): separate frontend plan; the backend here provides every endpoint and event it needs.
- Real integrations (PagerDuty, Opsgenie, Grafana OnCall, SMS, voice, push, Slack) live in `integrations` and implement `OnCallProvider` and `DirectPageChannel`; load tests NFR-001, 002, 005, 007, 014 and NFR-010 (deployment review) belong to the app-level test pass once the whole stack exists.
- Durable storage: repositories are in-memory until `firebreak-app` introduces PostgreSQL and Flyway; swapping them is mechanical because services only see repository interfaces.

## Self-review

- **Spec coverage:** §3.1 Task 2/16; §3.2 Task 4; §3.3 Tasks 3/17; §3.4 Tasks 7/8/9; §3.4a Task 7; §3.5 Task 15; §3.6/§3.6a Tasks 5/6; §4.1 each service has a task (`PeopleBulkQuery` 16, `ResponderLoadQuery` 17); §4.2 SPIs Tasks 6/7; §5 Tasks 3/4/7/8/9/15/17 with sweep in 13; §6 Tasks 10/14; §7 Tasks 11/12/15; §10 NFR Task 13; AC1..AC18 each map to a task above. §8 frontend is explicitly out.
- **Type consistency:** `PageTarget`, `PageOptions`, `PageView`, `AckSource`, `LeaveReason`, `RoleAssignmentKind` are defined once (Tasks 3, 4, 7) and reused; handler facts (Task 10) are the only bridge to upstream events until Task 14.
- **Proportion:** tests carry the assertions; code bodies appear nowhere; the only algorithm spelled out is the routing table.
