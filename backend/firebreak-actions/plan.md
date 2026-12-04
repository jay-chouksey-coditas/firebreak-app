# firebreak-actions Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the backend of `firebreak-actions`: live actions, checklists (templates and per-incident instances) and follow-up actions with two-way tracker sync, so no action item is lost during or after an incident (G4).

**Architecture:** A Spring Boot module (`com.firebreak.actions`) with a public `api` package (ids, views, commands, service interfaces, SPIs, events) and a private `internal` package (domain, persistence, services, REST, listeners). Everything the module needs from other areas (incident access and state, admin users/teams/time zone, people role facts, comms and statuspage facts, hypotheses, catalog runbooks) is reached through **consumer-side ports** in `internal.port`, faked in tests, because those owner modules are still empty scaffolds. Domain logic (status machine, due-date and business-day rules, conflict resolver, auto-complete matcher, stats) is pure Java and unit-tested; persistence, events, outbox and REST are integration-tested against PostgreSQL (Testcontainers).

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0 (`@ApplicationModuleListener`, boundary verification in `firebreak-app`), Spring Data JPA (`@Version` gives the spec's optimistic locking), Flyway, PostgreSQL, JUnit 5, Testcontainers, MockMvc. Fixed `Clock` in tests.

**Spec:** `backend/firebreak-actions/specs.md` (module spec), `backend/firebreak-actions/test.md` (test plan, case IDs `TC-ACT-*`), `backend/firebreak-common/specs.md` §2-§3 (shared contracts), `requirement.md` §5.5 (FR-ACT-01..07), `docs/open-questions.md` (decisions G4, H2, H4, H6, I7, L2, F6). Scaffold rules: `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`.

## Global Constraints

- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0; package root `com.firebreak.actions`; Maven artifact `firebreak-actions`.
- `api` package is public (`@NamedInterface("api")`); `internal` is private. Other modules use only `api` (and `api.spi`, `api.events`).
- Feature modules depend only on `firebreak-common` until an owner's `api` exists. Allowed eventual dependencies (common spec §3.2): common, admin, catalog, incident, people, context, comms, statuspage. **Never** `integrations` (use SPIs) or `timeline`.
- Inject `java.time.Clock`; never `Instant.now()`. Due dates are `LocalDate` in the org time zone (G4). Reminder counts are business days Mon-Fri, no holidays (G4).
- Events are `record`s in `com.firebreak.actions.api.events`, past tense, implement `IncidentEvent`; every successful change also publishes exactly one `AuditEvent` with before/after (NFR-07); failed writes and no-ops publish nothing.
- Every write checks `IncidentAccess.canEdit`, every read `canView` (FR-DEC-07); non-members of a restricted incident get 404 (not 403).
- Errors: `NotFoundException` 404, `ForbiddenException` 403, `ConflictException` 409, `ValidationException` 400 naming the field in `details[]`; body `ApiError{code,message,details[],traceId}`. Base path `/api/v1`.
- Field limits: title 1-200, description <= 10 000 (code points, trimmed), `number` per incident (`A-7`), `version` required on writes, stale -> 409.
- Status machine (spec §3.2): TODO -> IN_PROGRESS|DONE|ABANDONED; IN_PROGRESS -> TODO|DONE|ABANDONED; DONE -> TODO|IN_PROGRESS; ABANDONED -> TODO. Same status = no-op.
- No tracker credentials, no HTTP to Jira/Slack here (owned by `integrations`).
- Commit messages end with `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.

## Review Focus

Failure modes the spec implies; each has a test in the owning task.

1. Concurrent creates / retried `requestId` produce duplicate numbers or duplicate actions (TC-ACT-LIVE-203, -204) - Task 5.
2. Day boundaries: "today" and `doneOnTime` must use the org time zone, not UTC (TC-ACT-FUP-201, -202, -206, TC-ACT-STS-004) - Task 4.
3. Webhook redelivery, out-of-order versions and ping-pong echoes of our own change (TC-ACT-SYNC-202, -203, -204) - Task 12.
4. Restricted-incident leakage through lists, stats, push and `findByNumber` (404 not 403; TC-ACT-ACC-102, -107, TC-ACT-STS-201, -202) - Task 13.
5. Replayed or out-of-order owner events creating duplicate checklists or missing auto-complete (TC-ACT-CHK-201, -203, -204) - Task 9.

## Current status (inspected 2026-12-04)

Done (scaffold plan `2026-12-03-module-scaffold.md`, already implemented):

- [x] Module registered in `backend/pom.xml` (module list, `dependencyManagement`); `firebreak-actions/pom.xml` exists with only `firebreak-common` and `spring-modulith-api`.
- [x] Packages with `package-info.java`: `com.firebreak.actions` (`@ApplicationModule(displayName = "Actions")`), `.api` (`@NamedInterface("api")`), `.internal`.
- [x] Maven enforcer (JDK >= 25), wrapper `backend/mvnw(.cmd)`, `firebreak-app` boot class and the Modulith boundary test in `firebreak-app`.

Missing (everything functional):

- [ ] **No Java classes, no tests, no resources, no `src/test` in this module.** Git history is two commits (first commit, "added test files and specs"); nothing else is implemented.
- [ ] `firebreak-common` contains only `DomainEvent` (`occurredAt()` only). `OrgId/UserId/TeamId/IncidentId`, `IncidentEvent`, `Actor`, `AuditEvent`, exception hierarchy, `ApiError`, `RequestContext` (common spec §2) do **not exist yet**.
- [ ] Owner modules `admin`, `incident`, `people`, `catalog`, `context`, `comms`, `statuspage` contain only empty `package-info.java` files: no `api` types, no events. `integrations` has no `IssueTracker`/`ActionNotifier` implementations (not needed; faked).
- [ ] No persistence stack anywhere (no JPA, Flyway, PostgreSQL, Testcontainers); `firebreak-app` has no datasource and its health test runs without a DB.
- [ ] Frontend `frontend/apps/web/src/features/actions/` (spec §8) is **out of scope for this plan** (separate frontend plan); UI cases `TC-ACT-UI-*`, BRD-004..006/010, LIFE-002 are not planned here.

## Decisions taken where the spec is silent or contradictory

Resolved using the assumptions in `test.md` §7 so executors do not re-decide.

| Gap | Decision |
|-----|----------|
| G-1 priority | Spec contradicts itself (§3.1 "default MEDIUM" vs AC4 400). `createFollowUp` and convert **require** priority; absent -> 400 naming `priority` (AC4 authoritative). Revisit if product wants the MEDIUM default. |
| G-3 | Abandon reason required only for FOLLOW_UP; ignored on other transitions. |
| G-5 | `ActionLink` in `api` has only `Hypothesis(UUID)`; the `TimelineEvent(UUID)` variant is dropped (timeline owns those links, OQ 1). |
| G-6 | `requestId` scoped per org; same id returns the original action regardless of payload. |
| G-9/G-10 | Detected/Declined incidents -> 409 for any creation. Conversion allowed in any incident state and action status; status and existing owner/priority preserved/reused. |
| G-11 | "Has open live actions" is derived on read (`ActionQuery.hasOpenLiveActions(IncidentId)`), no stored flag. |
| G-15/16/17 | Any Edit user may tick checklist items; checklist writes allowed after Resolved/Closed; last write wins; auto-complete re-applies on a new matching event. |
| G-18 | Template item keys unique, >= 1 item; no re-enable endpoint. |
| G-20 | Tracker link on LIVE or tracker not connected -> 400; keys trimmed and upper-cased; pending outbox rows dropped on unlink. |
| G-21 | Disallowed remote transition / ABANDONED without reason / unmapped priority -> warning, no change; stale `remoteVersion` ignored; unknown key ignored silently. |
| G-23 | Server-managed fields ignored on create, 400 on PATCH for immutables. |
| G-25 | No-ops return 200 without events. |
| G-30 | `overdue` = open and `dueDate < today` (org tz). |
| Ports | `hypothesisIds` stored as `UUID` and role ids as `UUID` until `context.api.HypothesisId` / `people.api` role ids exist. |

## File Structure (module root `backend/firebreak-actions/src`)

- `main/java/com/firebreak/actions/api/` - ids, enums, views, commands, `ActionService`, `ActionQuery`, `ChecklistService`, `ChecklistTemplateService`, `FollowUpStatsQuery`, `ExternalIssueSync`; `api/spi/` (`IssueTracker`, `ActionNotifier`, DTOs, exceptions); `api/events/` (spec §5).
- `main/java/.../internal/domain/` - pure rules: `ActionStatusMachine`, `ActionRules`, `DueDates`, `BusinessDays`, `ConflictResolver`, `AutoCompleteRule`, `TemplateMatcher`, `StatsCalculator`.
- `main/java/.../internal/persistence/` - JPA entities and Spring Data repositories; migrations in `main/resources/db/migration/actions/`.
- `main/java/.../internal/service/` - `DefaultActionService`, `DefaultChecklistService`, `DefaultChecklistTemplateService`, `TrackerSyncService`, `OutboxWorker`, `ReminderJob`, `ActionEvents` (publish event + audit helper).
- `main/java/.../internal/port/` - consumer-side ports (Task 2).
- `main/java/.../internal/web/` - controllers and DTOs.
- `main/java/.../internal/listener/` - owner-event handlers (Task 14).
- `test/java/com/firebreak/actions/` - mirrors the above; `support/` holds fakes, fixtures and `ActionsTestApplication`.

---

### Task 1: Prerequisite - shared types in `firebreak-common`

**Gate:** another owner may already have implemented common by the time this runs. First run `git log -- backend/firebreak-common` and read `common/src/main`; implement only what is missing, exactly as common spec §2. If common is owned by someone else, stop and coordinate instead of editing.

**Files:**
- Modify: `backend/firebreak-common/src/main/java/com/firebreak/common/DomainEvent.java` (add `UUID eventId()`, `OrgId orgId()`)
- Create (package `com.firebreak.common`): `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId` (records wrapping `UUID`), `Actor` (sealed: `UserActor(UserId)`, `SystemActor(String component)`, `IntegrationActor(String source)`), `IncidentEvent`, `AuditEvent`, `NotFoundException`, `ForbiddenException`, `ConflictException`, `ValidationException`, `ApiError`
- Test: `backend/firebreak-common/src/test/java/com/firebreak/common/CommonTypesTest.java`

**Interfaces:**
- Produces: `interface IncidentEvent extends DomainEvent { IncidentId incidentId(); Actor actor(); default boolean timelineVisible() { return true; } }`; `record AuditEvent(UUID eventId, OrgId orgId, Actor actor, String entityType, String entityId, AuditAction action, String before, String after, Instant occurredAt) implements DomainEvent` with `enum AuditAction {CREATED, UPDATED, DELETED}`; `ValidationException(String message, List<String> details)` where `details` names fields; `RequestContext { OrgId orgId(); Actor actor(); }` (interface only).

- [ ] **Step 1: Write failing test** `CommonTypesTest`: `timelineVisibleDefaultsToTrue` (anonymous `IncidentEvent` returns true); `validationExceptionCarriesFieldNames` (`new ValidationException("bad", List.of("title")).details()` equals `["title"]`); `idsAreValueEquals` (`new OrgId(u).equals(new OrgId(u))`).
- [ ] **Step 2:** Run `cd backend && ./mvnw -q -pl firebreak-common test` - Expected: compile FAIL (types missing).
- [ ] **Step 3: Implement the types above** as plain records/classes; no Spring beans (common spec §1).
- [ ] **Step 4:** Run `./mvnw -q -pl firebreak-common -am verify` - Expected: PASS, including `firebreak-app` boundary test.
- [ ] **Step 5: Commit** `feat(common): shared ids, actor, incident/audit events, errors`

---

### Task 2: Module build, persistence stack, collaborator ports and test fixtures

Traces: scaffold rules, common §3.4, test.md §1.5 fixtures.

**Files:**
- Modify: `backend/firebreak-actions/pom.xml` (add `spring-boot-starter-data-jpa`, `spring-boot-starter-web`, `spring-boot-starter-validation`, `flyway-core`, `flyway-database-postgresql`, `postgresql` runtime; test: `spring-boot-starter-test`, `spring-boot-testcontainers`, `testcontainers-postgresql`)
- Create: `src/main/resources/db/migration/actions/V1000__actions_baseline.sql` (empty marker comment only; real tables arrive per task with `V10nn` numbering, prefix `actions_` on every table)
- Create ports in `internal/port/`: `IncidentPort`, `DirectoryPort`, `PeopleFactsPort`, `CommsFactsPort`, `StatusPageFactsPort`, `HypothesisPort`, `CatalogPort`, `CallerPort`
- Create test support: `ActionsTestApplication` (`@SpringBootApplication` scanning `com.firebreak.actions`), `PostgresContainerConfig` (`@ServiceConnection`), `FixedClockConfig` (2026-12-03T06:00:00Z, Thursday), `Fakes` (programmable in-memory implementations of every port and SPI), `EventCapture` (wraps Modulith `PublishedEvents`), `Fixtures` (orgs O1/O2/O3, users A1,R1..R4,V1,P1,D1,U2, incidents INC-1..INC-R from test.md §1.5)

**Interfaces (Produces, exact):**
```java
public interface IncidentPort {
  IncidentSnapshot get(IncidentId id);                 // NotFoundException if unknown or other org
  boolean canView(IncidentId id, UserId user);
  boolean canEdit(IncidentId id, UserId user);         // true for paged seatless users (FR-ADM-06)
}
record IncidentSnapshot(IncidentId id, OrgId orgId, IncidentPhase phase, UUID severityId, UUID typeId, boolean restricted) {}
enum IncidentPhase { DETECTED, DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED, RESOLVED, POST_INCIDENT_REVIEW, CLOSED, DECLINED }
public interface DirectoryPort {
  Optional<DirectoryUser> user(UserId id);             // active flag, primaryTeamId?, displayName, org
  boolean teamExists(OrgId org, TeamId team);
  ZoneId timeZone(OrgId org);
  List<UserId> escalationContacts(TeamId team);        // default team leads (L2/D1)
  OrgRole orgRole(UserId user);                        // ADMIN, RESPONDER, VIEWER
}
public interface PeopleFactsPort { Optional<UserId> currentHolder(IncidentId i, UUID roleId); Optional<UUID> roleIdByKey(OrgId org, String roleKey); }
public interface CommsFactsPort { boolean hasPublishedUpdate(IncidentId i, Optional<UpdateAudience> audience); }
public interface StatusPageFactsPort { boolean hasPublicUpdate(IncidentId i); }
public interface CallerPort { OrgId orgId(); Actor actor(); boolean isSystemCaller(); }   // adapter over common RequestContext
```
`HypothesisPort.existsInIncident(IncidentId, UUID)` and `CatalogPort.runbookSteps(...)` are declared in Tasks 15 and 17 when first used.

- [ ] **Step 1: Write failing test** `PersistenceSmokeTest` (`@DataJpaTest` + Testcontainers): Flyway applies `db/migration/actions` and the context starts; `FixedClockConfig` clock reads `2026-12-03T06:00:00Z`.
- [ ] **Step 2:** Verify Docker is running (`docker info` shows a Server section), then `./mvnw -q -pl firebreak-actions -am test -Dtest=PersistenceSmokeTest` - Expected: FAIL (missing dependencies/config).
- [ ] **Step 3: Update the pom, add ports, support classes and baseline migration.** Document in a one-line comment on each port that the adapter binds to the owner's `api` when it exists (Task 14). Flyway locations are per module: `firebreak-app` must later list `classpath:db/migration/actions` among `spring.flyway.locations` (Task 14, not edited here).
- [ ] **Step 4:** Run the smoke test and `./mvnw -q verify` from `backend` - Expected: PASS; `firebreak-app` health test still UP without a database (the module config must not force a datasource in the app: gate JPA/Flyway auto-config behind the app's own properties; if verify fails here, note it for Task 14 rather than adding a DB to `firebreak-app`).
- [ ] **Step 5: Commit** `feat(actions): persistence stack, collaborator ports, test fixtures`

---

### Task 3: API types, events and SPIs (contract only, no behaviour)

Traces: specs §3.1, §4, §4.1, §5; TC-ACT-EVT contract shapes.

**Files:**
- Create in `api/`: `ActionId`, `ChecklistTemplateId`, `ChecklistId`, `ChecklistItemId` (records over `UUID`); enums `ActionKind {LIVE, FOLLOW_UP}`, `ActionStatus`, `ActionPriority {URGENT, HIGH, MEDIUM, LOW}`, `ActionSource {WEB, SLACK, API, RUNBOOK, PIR, TRACKER}`, `TrackerType {JIRA, LINEAR, GITHUB}`, `SyncState`, `ItemStatus {OPEN, DONE, SKIPPED}`; `ActionView`, `ChecklistView`, `ChecklistItemView`, `ChecklistTemplateView`, `ChecklistTemplateDraft`, `TrackerLinkView`; commands `CreateLiveAction`, `CreateFollowUp`, `UpdateAction`, `ConvertToFollowUp`, `RunbookStepsCommand`; filters `ActionFilter`, `FollowUpFilter`; `TeamFollowUpStats`; service interfaces exactly as specs §4 (`ActionService`, `ActionQuery`, `ChecklistService`, `ChecklistTemplateService`, `FollowUpStatsQuery`, `ExternalIssueSync`)
- Create in `api/spi/`: `IssueTracker`, `ActionNotifier`, `RemoteIssue`, `IssueDraft`, `IssueFieldChanges`, `RemoteIssueChange`, `ActionReminder`, `TrackerUnavailableException`, `TrackerRejectedException`
- Create in `api/events/`: all events of spec §5 as records implementing `IncidentEvent` (`FollowUpReminderSent` overrides `timelineVisible()` to `false`, G-26)
- Test: `ApiContractTest`

**Interfaces:**
- Produces: signatures verbatim from specs §4/§4.1, with `ActionLink` reduced to `record HypothesisLink(UUID hypothesisId)`; `ActionView` carries all §3.1 attributes plus `boolean overdue`, `boolean unowned`, `boolean ownerLeft` (G-13); `ActionReminder.kind` in `DUE_SOON|OVERDUE|ESCALATED|ASSIGNED`.
- Consumes: Task 1 types.

- [ ] **Step 1: Write failing test** `ApiContractTest`: `actionCreatedCarriesSpecFields` (record components of `ActionCreated` equal `actionId, number, kind, title, ownerId, teamId, status, priority, dueDate, source, runbookStep` plus `IncidentEvent` fields); `reminderEventNotVisibleOnTimeline` (`new FollowUpReminderSent(...).timelineVisible()` is false); `allOtherEventsTimelineVisible`; `actionServiceExposesSpecMethods` (reflection lists the nine `ActionService` methods).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest=ApiContractTest` - Expected: FAIL (types missing).
- [ ] **Step 3: Create the types above** (records/interfaces only, no logic).
- [ ] **Step 4:** Run the test and the app boundary test (`./mvnw -q -pl firebreak-app -am test`) - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): public api, spi and event contracts`

---

### Task 4: Pure domain rules (status machine, invariants, due dates)

Traces: specs §3.1 invariants 1-4, §3.2; TC-ACT-STAT-104/201/202/204, FUP-201/202/206, FUP-101/104/105, UPD-203; Review Focus 2.

**Files:**
- Create: `internal/domain/ActionStatusMachine`, `ActionRules`, `DueDates`
- Test: `internal/domain/ActionStatusMachineTest`, `ActionRulesTest`, `DueDatesTest`

**Interfaces:**
- Produces:
```java
final class ActionStatusMachine {
  static boolean allowed(ActionStatus from, ActionStatus to);   // §3.2 table; same-status handled by caller
  static Transition apply(ActionStatus from, ActionStatus to, ActionKind kind, String reason, Instant now, Instant completedAt);
  record Transition(boolean noop, Instant completedAt, String abandonReason) {}   // ConflictException if disallowed; ValidationException(["reason"]) if FOLLOW_UP abandoned without non-blank reason
}
final class DueDates { static LocalDate today(Clock clock, ZoneId orgZone); static void requireNotPast(LocalDate due, LocalDate today) /* ValidationException(["dueDate"]) */; }
final class ActionRules {
  static void requireLiveCreationAllowed(IncidentPhase p);       // DECLARED..MITIGATED only (re-opened shows as INVESTIGATING); else ConflictException
  static void requireFollowUpCreationAllowed(IncidentPhase p);   // DECLARED..CLOSED; DETECTED/DECLINED -> ConflictException
  static List<String> missingFollowUpFields(UUID ownerId, UUID teamIdAfterDefault, ActionPriority p, LocalDate due);   // names all at once
}
```

- [ ] **Step 1: Write failing tests.** `statusMachineMatrix` parameterised over all 16 pairs: allowed set is exactly {TODO->IN_PROGRESS, TODO->DONE, TODO->ABANDONED, IN_PROGRESS->TODO, IN_PROGRESS->DONE, IN_PROGRESS->ABANDONED, DONE->TODO, DONE->IN_PROGRESS, ABANDONED->TODO}; the rest throw `ConflictException` (STAT-104). `doneSetsCompletedAtAndReopenClears` (STAT-002/007/008); `abandonedToTodoClearsReason`; `sameStatusIsNoopAndKeepsCompletedAt` (STAT-201/202); `doneTodoDoneGetsFreshCompletedAt` (STAT-204); `followUpAbandonNeedsReason` for `null`, `""`, `"  "` (STAT-105) while LIVE abandon without reason passes (STAT-203). `dueDateToday` : clock `2026-12-03T19:00Z`, zone `Asia/Kolkata` -> today `2026-12-04`; `requireNotPast(2026-12-03, ..)` throws naming `dueDate`, `2026-12-04` passes (FUP-201, UPD-203); `America/New_York` at `2026-12-04T03:00Z` -> today `2026-12-03` (FUP-202); `Europe/London` at `2027-03-28T00:30Z` -> `2027-03-28` (FUP-206). `liveCreationPhases`: allowed DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED; Conflict for RESOLVED, POST_INCIDENT_REVIEW, CLOSED, DETECTED, DECLINED (LIVE-101..103). `followUpCreationPhases`: allowed DECLARED..CLOSED; Conflict for DETECTED, DECLINED (FUP-109). `missingFollowUpFieldsNamesAll` -> `[ownerId, dueDate, priority, teamId]` for all-null input (AC4, FUP-105).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest='ActionStatusMachineTest,ActionRulesTest,DueDatesTest'` - Expected: FAIL.
- [ ] **Step 3: Implement the three classes** as pure static functions (no Spring); transition table as an `EnumMap<ActionStatus, EnumSet<ActionStatus>>`.
- [ ] **Step 4:** Run the same command - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): action status machine and due-date rules`

---

### Task 5: Action persistence and live-action creation

Traces: FR-ACT-01, specs §3.1 (number, requestId), §4 `createLive`, AC1-AC3, AC22; TC-ACT-LIVE-001..010, 101..113, 201..210; Review Focus 1.

**Files:**
- Create: `internal/persistence/ActionEntity`, `ActionRepository`, `IncidentCounterRepository`, `RequestIdRepository`; `internal/service/DefaultActionService` (createLive only), `ActionEvents`; migration `V1010__actions_action.sql` (`actions_action`, `actions_incident_counter(incident_id, last_number)`, `actions_request_id(org_id, request_id, action_id)` unique `(org_id, request_id)`, unique `(incident_id, number)`)
- Test: `DefaultActionServiceCreateLiveTest` (integration, Postgres)

**Interfaces:**
- Consumes: Task 2 ports, Task 4 rules, Task 3 api.
- Produces: `ActionView DefaultActionService.createLive(IncidentId, CreateLiveAction)` and package-private `ActionEvents.publishCreated(...)` helper: `<T extends IncidentEvent> void publish(T event, AuditAction a, String entityType, UUID entityId, Object before, Object after)` publishing the event and one `AuditEvent` in the same transaction (before/after serialized as JSON). `ActionEntity` has `@Version long version`; `number` allocated by `UPDATE actions_incident_counter SET last_number = last_number + 1 ... RETURNING` (atomic, gaps allowed, G-24).

- [ ] **Step 1: Write failing tests.** `createsTodoUnownedWithNextNumber` (LIVE-001/002: title only -> `status=TODO`, `number=1`, `unowned=true`, `overdue=false`, `kind=LIVE`, `createdBy=UserActor(R1)`; with 6 existing actions -> `number=7`; one `ActionCreated` and one `AuditEvent(CREATED)`); `allOptionalFields` (LIVE-003: owner R2, priority HIGH, `unowned=false`); `numbersPerIncident` (LIVE-206); `allowedInEachLivePhase` (LIVE-004/209); `slackSourceAndIdempotent` (LIVE-005/006: `createLive` twice with `requestId "slk-1"` -> same id/number, one row, exactly one `ActionCreated` and one `AuditEvent`); `differentRequestIdsDistinct` (LIVE-008); `requestIdScopedPerOrgNotPerIncident` (LIVE-205: same id in another incident returns the original, G-6); `concurrentCreatesUniqueNumbers` (LIVE-203: 50 parallel -> 50 distinct numbers, no duplicates); `concurrentSameRequestIdOneAction` (LIVE-204: 2 threads -> 1 row, same id, one event); `resolvedIncidentConflict` / `pirClosedDetectedDeclinedConflict` (LIVE-101..103: `ConflictException`, no events, no audit); validation: missing/blank/201-char title names `title`, 10 001-char description names `description` (LIVE-104..107), 200-char emoji title round-trips and counts code points (LIVE-010, 201); owner of another org or deactivated names `ownerId` (LIVE-111, 210); seatless paged owner P1 accepted (LIVE-009); unknown incident -> `NotFoundException` (LIVE-110); caller without `canEdit` -> `ForbiddenException`/404 via port (Task 13 wires HTTP).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest=DefaultActionServiceCreateLiveTest` - Expected: FAIL.
- [ ] **Step 3: Implement** entity, repositories, migration and `createLive` in the order: idempotency lookup, incident load via `IncidentPort`, `canEdit`, `ActionRules.requireLiveCreationAllowed`, validate, allocate number, save, publish `ActionCreated` + `AuditEvent`, record `requestId` row. Concurrent same-`requestId` race resolved by the unique index (catch violation, re-read the winner, publish nothing).
- [ ] **Step 4:** Run the test - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): live action creation with numbering and idempotency`

---

### Task 6: Update, status change and optimistic locking

Traces: specs §3.1 version, §3.2, §4 `update`/`changeStatus`, AC5, AC6; TC-ACT-STAT-001..012, 101..108, 201..208; TC-ACT-UPD-001..005, 101..107, 201, 204, 205.

**Files:**
- Modify: `DefaultActionService` (add `update`, `changeStatus`)
- Test: `DefaultActionServiceUpdateTest`

**Interfaces:**
- Consumes: Tasks 4-5. Produces: `ActionView update(ActionId, UpdateAction, long version)` (partial: only non-null/present fields change; `UpdateAction` distinguishes "absent" from "set to null" for `ownerId`) and `ActionView changeStatus(ActionId, ActionStatus to, String reason, long version)`.

- [ ] **Step 1: Write failing tests.** Status: `todoToInProgressPublishesStatusChanged` (STAT-001: `ActionStatusChanged{from=TODO,to=IN_PROGRESS,kind=LIVE}`, version +1); `doneSetsCompletedAt` / `reopenClearsCompletedAt` (STAT-002/007/008); `abandonedReopenClearsReason` (STAT-009); follow-up abandon stores reason (STAT-010); disallowed pairs throw `ConflictException` with no event/audit (STAT-101..103); missing reason on follow-up abandon -> `ValidationException` naming `reason` (STAT-105); stale version -> `ConflictException` (STAT-106, UPD-101); same status: version unchanged, no event, no audit (STAT-201); concurrent DONE vs ABANDONED with the same version -> exactly one succeeds, one `ActionStatusChanged` (STAT-205); allowed after Resolved and on Closed follow-ups (STAT-012, 208); seatless paged user P1 actor recorded (STAT-011). Update: single field -> one `ActionUpdated{changes: {title: {before, after}}}` (UPD-001); assign/clear owner on LIVE (UPD-002/003); three fields -> one event and one `AuditEvent` (UPD-004); follow-up due date moved keeps `originalDueDate`, count of due-date changes +1 (UPD-005); `teamId` explicit change (UPD-006); clearing owner/dueDate/priority/teamId of a follow-up -> `ValidationException` naming the field (UPD-102/103); past due date rejected only when `dueDate` is being set (UPD-104, 204); title 201 chars rejected (UPD-107); immutable fields in PATCH -> 400 (UPD-105, G-23); identical values -> no event (UPD-201); owner change does not change `teamId` (UPD-202, AC23); edit on Closed follow-up allowed (UPD-205).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest=DefaultActionServiceUpdateTest` - Expected: FAIL.
- [ ] **Step 3: Implement** both methods. Compute a `Map<String, Change>` diff once and feed both `ActionUpdated.changes` and the `AuditEvent` before/after; skip publishing when the diff is empty. Optimistic lock: compare supplied `version` first (409), plus JPA `@Version` for the race.
- [ ] **Step 4:** Run the test - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): update and status change with optimistic locking`

---

### Task 7: Follow-ups and conversion

Traces: FR-ACT-05, specs §3.1 invariants 2-4, `teamId` rule (H2), AC3, AC4, AC23, AC24; TC-ACT-FUP-001..010, 101..109, 201..208; TC-ACT-CNV-001..204; TC-ACT-LNK-003.

**Files:**
- Modify: `DefaultActionService` (add `createFollowUp`, `convertToFollowUp`)
- Test: `DefaultActionServiceFollowUpTest`

**Interfaces:**
- Produces: `ActionView createFollowUp(IncidentId, CreateFollowUp)` (`CreateFollowUp(title, ownerId, teamId?, priority, dueDate, description?, source, syncTo?)`; `syncTo` is honoured in Task 11) and `ActionView convertToFollowUp(ActionId, ConvertToFollowUp, long version)`. `teamId` resolution: explicit, else owner's `DirectoryUser.primaryTeamId`, else `ValidationException(["teamId"])`.

- [ ] **Step 1: Write failing tests.** `createsFollowUpWithOriginalDueDate` (FUP-001: `originalDueDate == dueDate`, `ActionCreated` carries owner/team/priority/dueDate); allowed Declared..Closed (FUP-002/003); default team T2 for R2 (FUP-004, AC23); due today accepted, due Saturday `2026-12-05` accepted (FUP-005/008); `source=PIR` stored (FUP-006); PIR read: `ActionQuery.list(INC-RES, kind=FOLLOW_UP)` returns only the 3 follow-ups (FUP-007, after Task 8); missing owner/dueDate/priority names the field, multiple missing named together in one exception (FUP-101..105, AC4); owner R3 without primary team and no `teamId` -> names `teamId` (FUP-104); yesterday in org tz -> `dueDate` (FUP-106); unknown/other-org team -> `teamId` (FUP-108); Detected/Declined -> Conflict (FUP-109); explicit team differs from owner's primary (FUP-203); owner primary team changing later does not change `teamId` (FUP-204). Conversion: keeps `number` and `hypothesisIds`, defaults `teamId=T1`, status preserved, publishes `ActionConvertedToFollowUp{ownerId,teamId,priority,dueDate}` (CNV-001..004); follow-up -> LIVE impossible (CNV-101); missing owner/dueDate/priority/team named (CNV-102..106); stale version Conflict (CNV-107); concurrent convert vs status change one wins (CNV-204); converted action appears in `followUps(...)` (CNV-203, after Task 8).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest=DefaultActionServiceFollowUpTest` - Expected: FAIL.
- [ ] **Step 3: Implement** both methods reusing `ActionRules.missingFollowUpFields` and `DueDates`; org zone from `DirectoryPort.timeZone`. Outcome of conversion on an action that already has owner/priority: reuse existing values (G-10).
- [ ] **Step 4:** Run the test - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): follow-up creation and live-to-follow-up conversion`

---

### Task 8: ActionQuery, board ordering, org follow-up list, deactivation and resolve prompt

Traces: FR-ACT-02, specs §4 `ActionQuery`, §6 `UserDeactivated`/`IncidentStateChanged`, AC7; TC-ACT-BRD-001..003, 008, 009, 011, 012, 101..103, 201, 203..207; TC-ACT-LIFE-001, 003, 101, 201..203; TC-ACT-STAT-207.

**Files:**
- Create: `internal/service/DefaultActionQuery`, `internal/service/ActionDeactivationHandler` (pure method, listener added in Task 14), migration `V1011__actions_owner_left.sql` if `ownerLeft` is stored
- Test: `DefaultActionQueryTest`, `ActionDeactivationHandlerTest`

**Interfaces:**
- Produces: `ActionQuery` as in specs §4 except `allFollowUpsForRebuild` (Task 18) plus `boolean hasOpenLiveActions(IncidentId)`; `list` ordering: open actions first with unowned before owned, then by `number`; follow-up list default sort `dueDate asc, id asc` (G-22); `void ActionDeactivationHandler.onUserDeactivated(OrgId, UserId, UUID eventId)` and `void onIncidentResolved(IncidentId)` (a no-op that exists only to document that nothing changes; prompt is derived, G-11).

- [ ] **Step 1: Write failing tests.** `listsWithFlags` (BRD-001); filters `unownedOnly`, `kind`, `status`, `ownerId` (BRD-002/003); `openMeansTodoAndInProgress` (STAT-207); `unownedOpenFirst` (A-2/A-4 before A-1/A-3; done unowned not promoted, BRD-202); `findByNumber` hit/miss (BRD-011); detail by wrong incident path -> `NotFoundException` (BRD-103); empty board (BRD-201); `overdueFalseForLive` (BRD-207) and follow-up `overdue` = open and `dueDate < today` (G-30); 200 actions list p95 < 300 ms smoke (BRD-206). Deactivation: open live owned by D1 -> `ownerId=null`, `unowned=true`, `ActionUpdated` (D1->null) and `AuditEvent` by `SystemActor` (BRD-008, AUD-006); open follow-up keeps owner and gets `ownerLeft=true` (BRD-009); user owning nothing -> no events (BRD-203); redelivered same `eventId` -> no new events (BRD-204); done live action keeps owner (BRD-205). Resolve prompt: `hasOpenLiveActions` true with 2 open live actions, false when all done (LIFE-001/003/202); non-Resolved state changes and redelivery cause nothing (LIFE-101, 201); open live action stays open after Closed (LIFE-203).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest='DefaultActionQueryTest,ActionDeactivationHandlerTest'` - Expected: FAIL.
- [ ] **Step 3: Implement** with repository queries; `followUps(OrgId, FollowUpFilter, PageRequest)` accepts `teamId, ownerId, status, overdue, dueFrom, dueTo`, rejects `dueFrom > dueTo` with `ValidationException`; per-row `canView` filtering happens in Task 13 (query takes a `Predicate<IncidentId>` visibility filter so counts exclude hidden rows). De-duplicate events by recording processed `eventId`s in `actions_processed_event(event_id)`.
- [ ] **Step 4:** Run the tests - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): action queries, board ordering, deactivation handling`

---

### Task 9: Checklist templates, default seeding and instance creation

Traces: FR-ACT-04, FR-PPL-01, FR-ADM-01, specs §3.3, AC9, AC11-AC14; TC-ACT-TPL-001..007, 101..108, 201..205; TC-ACT-CHK-001, 002, 008..012, 015, 016, 018, 019, 101..103, 110, 111, 201..206, 212..216, 219; Review Focus 5.

**Files:**
- Create: `internal/domain/AutoCompleteRule` (sealed: `Manual`, `RoleAssigned(UUID roleId)`, `StatusUpdatePublished(Optional<UpdateAudience>)`, `PublicUpdatePublished`), `TemplateMatcher`; `internal/persistence/ChecklistTemplateEntity`, `ChecklistEntity`, `ChecklistItemEntity` and repositories (unique `incident_id, template_id, role_id`); `internal/service/DefaultChecklistTemplateService`, `ChecklistTriggerService`, `DefaultTemplateSeeder`; migration `V1020__actions_checklists.sql`
- Test: `TemplateMatcherTest`, `AutoCompleteRuleTest`, `DefaultChecklistTemplateServiceTest`, `ChecklistTriggerServiceTest`

**Interfaces:**
- Produces: `ChecklistTemplateService` as specs §4 (Admin only; create sets `version=1`, update bumps, `disable` sets `enabled=false`); `TemplateMatcher.matches(ChecklistTemplate t, UUID severityId, UUID typeId)` (empty filter = all); `DefaultTemplateSeeder.seed(OrgId)` (creates "Incident basics" and one role template per IC, Comms Lead, Scribe, Technical Lead; role ids from `PeopleFactsPort.roleIdByKey`); `ChecklistTriggerService`: `onIncidentDeclared(IncidentId, UUID severityId, UUID typeId, UUID eventId)`, `onSeverityChanged(IncidentId, UUID from, UUID to, UUID eventId)`, `onTypeChanged(IncidentId, UUID newTypeId, UUID eventId)` (v1 behaviour, see Task 21), `onRoleAssigned(IncidentId, UUID roleId, UserId user, Optional<UserId> previous, UUID eventId)`, `onRoleHandedOver(IncidentId, UUID roleId, UserId from, UserId to, UUID eventId)`, `onStatusUpdatePublished(IncidentId, UpdateAudience, UUID updateId)`, `onPublicUpdatePublished(IncidentId, UUID updateId)`.

- [ ] **Step 1: Write failing tests.** Templates: seeding creates the five default templates all enabled with items and rules exactly as specs §3.3 table (TPL-001); admin create -> `version=1`, only `AuditEvent` published (TPL-002); role template (TPL-003); update bumps to 2 with audit before/after (TPL-004); disable keeps it listed (TPL-005); all five rule types stored (TPL-007); Responder write -> `ForbiddenException`, Viewer list -> Forbidden (TPL-101/102); stale version Conflict (TPL-103); item text empty or 201 chars names `items[i].text` (TPL-104); unknown role id names the field (TPL-105); duplicate keys and zero items rejected (TPL-201/202, G-18); item order honoured (TPL-203); other-org template -> NotFound (TPL-108). Matching: `emptyFiltersMatchAll` (CHK-213); severity/type conjunction (CHK-212). Triggers: `declareSev1CreatesBasicsWithAssignIcDone` (CHK-001, AC9: "Assign IC" `DONE`, `autoCompleted=true`, `completedBy=SystemActor("actions.checklist")`, other two OPEN, `ChecklistCreated{itemCount=3}`, `ChecklistItemCompleted{autoCompleted=true}`); SEV1 template added on SEV1 declare, not on SEV2 (CHK-002, 111); disabled template skipped (CHK-110); start-up checks complete items whose trigger already happened (CHK-015/016) and event order does not matter (CHK-203); STATUS_UPDATE_PUBLISHED without audience completes on EXTERNAL, with INTERNAL ignores EXTERNAL (CHK-018, 101); other incident or role ignored (CHK-102/103); first `RoleAssigned` creates a role checklist owned by the assignee (CHK-008); reassign moves OPEN items, keeps DONE `completedBy`, no new instance (CHK-009, AC13); handover same (CHK-010, 215); handover with no role template no-op (CHK-216); severity raise SEV3->SEV1 adds TPL-SEV1, keeps progress (CHK-011, AC12); lower-then-raise never removes or duplicates (CHK-204); template edit after instance leaves instance untouched, `templateVersion` and items copied (CHK-019, 206, 207, AC14, TPL-205); replay of `IncidentDeclared` or first `RoleAssigned` creates nothing and publishes nothing (CHK-201/202, AC11, via unique key); never auto-reopen (CHK-205); unicode text copied exactly (CHK-219).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest='TemplateMatcherTest,AutoCompleteRuleTest,DefaultChecklistTemplateServiceTest,ChecklistTriggerServiceTest'` - Expected: FAIL.
- [ ] **Step 3: Implement.** Instance creation is `INSERT ... ON CONFLICT DO NOTHING` on the unique key; events are published only when a row was actually inserted. After inserting, evaluate each item's rule against current facts (ports) so items start DONE when the trigger already happened. Algorithm worth stating: item completion by event is idempotent - a DONE item is never re-completed (CHK-208); a reopened auto item may be auto-completed again by a new matching event (CHK-209, G-15).
- [ ] **Step 4:** Run the tests - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): checklist templates, seeding and instance triggers`

---

### Task 10: ChecklistService (attach, complete, reopen, skip, list)

Traces: specs §4 `ChecklistService`, §3.3 manual add; TC-ACT-CHK-003..007, 013, 014, 017, 020, 104..109, 208..211, 217, 218, 220; AUD-002.

**Files:**
- Create: `internal/service/DefaultChecklistService`
- Test: `DefaultChecklistServiceTest`

**Interfaces:**
- Produces: `ChecklistService` exactly as specs §4; `ChecklistView` includes progress `{done, skipped, open}`; manual complete records `UserActor`, `autoCompleted=false`.

- [ ] **Step 1: Write failing tests.** `manualTickRecordsActor` (CHK-004: `DONE`, `completedBy=UserActor(R1)`, `autoCompleted=false`, `ChecklistItemCompleted`); reopen clears `completedBy/At` and works on auto-completed items (CHK-005/006, `ChecklistItemReopened`); skip stores reason, blank reason -> `ValidationException` naming `reason` (CHK-007/104, `ChecklistItemSkipped`); attach enabled template once (CHK-013), second attach Conflict (CHK-105), disabled template rejected (CHK-106), other-org NotFound (CHK-107), role template attach owned by current holder (CHK-220); public-update auto-completion through `onPublicUpdatePublished` (CHK-014); first internal update completes "Post first update" but leaves "Notify support" OPEN (CHK-003, AC10); list returns progress counts (CHK-017); wrong item/checklist ids NotFound (CHK-109); completing a DONE item no-op without event (CHK-210); skip DONE / complete SKIPPED handled per G-15 (CHK-211); concurrent tick yields one DONE and one event (CHK-217); allowed after Closed (CHK-218); seatless paged user ticks (CHK-020); every write publishes one `AuditEvent` (AUD-002).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest=DefaultChecklistServiceTest` - Expected: FAIL.
- [ ] **Step 3: Implement** the five methods; guard concurrent ticks with a conditional `UPDATE ... WHERE status <> 'DONE'` and publish only when one row changed.
- [ ] **Step 4:** Run the test - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): checklist service`

---

### Task 11: Tracker link, outbound sync and outbox worker

Traces: FR-ACT-05, D5, I7, specs §3.4, §4.1, AC15, AC25; TC-ACT-TRK-001..009, 011, 101..112, 201..210; TC-ACT-UPD-206, 207; TC-ACT-FUP-010.

**Files:**
- Create: `internal/persistence/TrackerLinkEntity` (embedded on action or own table `actions_tracker_link`, unique `(org_id, tracker, external_key)`), `OutboxEntity`/repository; `internal/service/TrackerSyncService`, `OutboxWorker`; migration `V1030__actions_tracker_outbox.sql`
- Modify: `DefaultActionService` (add `linkExistingIssue`, tracker create path used by `createFollowUp(syncTo)`; enqueue outbox rows on synced-field changes in `update`/`changeStatus`)
- Test: `TrackerSyncServiceTest`, `OutboxWorkerTest`

**Interfaces:**
- Produces: `ActionView linkExistingIssue(ActionId, TrackerType, String externalKey, long version)`; `ActionView TrackerSyncService.createIssue(ActionId, TrackerType, long version)`; `TrackerPreview TrackerSyncService.preview(ActionId, TrackerType, String externalKey)` (`TrackerPreview(List<FieldDiff> differences)`, `FieldDiff(String field, Object firebreak, Object remote)`); `void TrackerSyncService.unlink(ActionId, long version)`; `void TrackerSyncService.resync(ActionId)`; `void OutboxWorker.drain()` (scheduled, backoff). Synced fields only: title(summary), status, owner(assignee), dueDate, priority; description sent once at creation.

- [ ] **Step 1: Write failing tests.** Create: `IssueTracker.create` called once with `IssueDraft{title, description, priority, dueDate, assignee=ownerId, teamId, actionId, incidentUrl}`; link stored `SYNCED` with `externalKey`, `url`, `lastSynced`; `ActionTrackerLinked` published (TRK-001, AC15). Tracker down: action saved, `syncState=PENDING`, retried with backoff, after recovery `SYNCED` (TRK-002); every non-description edit writes an outbox row and the worker calls `update` with only that field mapped (TRK-003/004, UPD-206); description edit enqueues nothing (UPD-207); tracker outage never fails patch/status/convert (TRK-011); change order preserved, final remote title is last local (TRK-203); failures for 24 h -> `ERROR` plus one `ActionSyncFailed` (23h59m still PENDING, TRK-201); `TrackerRejectedException` -> `ERROR` no retry (TRK-202). Link existing: `fetch` called, `create` never, link `PENDING` with `lastSynced` = fetched values, Firebreak values pushed via `update`, description/comments not sent, then `SYNCED` (TRK-006, AC25); preview lists only differing fields and writes nothing, empty diff when equal (TRK-005, 205); unknown key or unreachable tracker -> `ValidationException` "issue not found" (TRK-101/102); key linked to A-2 -> `ConflictException` naming A-2 (TRK-103); action already linked -> Conflict (TRK-104); LIVE action -> `ValidationException` (TRK-105); `LINK_EXISTING` without key names `externalKey` (TRK-106); not connected (O3) -> Validation (TRK-108); stale version Conflict (TRK-110); Linear/GitHub rejected in MVP via a feature flag `actions.trackers.enabled=JIRA` (TRK-112); key `" ops-123 "` normalised to `OPS-123` (TRK-207); concurrent link of one key to two actions -> one wins (TRK-204); unlink keeps remote issue, publishes `ActionTrackerUnlinked`, drops pending outbox rows (TRK-007, 209); relink after unlink (TRK-009); resync from ERROR (TRK-008); linking a converted action works (TRK-208); assignee unknown to Firebreak still pushes Firebreak owner (TRK-206); restricted incident sends only `incidentUrl` plus draft fields (TRK-210).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest='TrackerSyncServiceTest,OutboxWorkerTest'` - Expected: FAIL.
- [ ] **Step 3: Implement.** Outbox row = `(action_id, link_key, payload fields, created_at, attempts, next_attempt_at)`; the worker processes rows in `created_at` order per action, and on success updates `lastSynced` and `lastRemoteVersion` (this is what echo suppression in Task 12 compares).
- [ ] **Step 4:** Run the tests - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): tracker link, link-existing, outbox sync`

---

### Task 12: Inbound sync and conflict resolution (`ExternalIssueSync`)

Traces: specs §3.4 conflict table, AC16-AC18; TC-ACT-SYNC-001..010, 101..105, 201..212; AUD-004, AUD-005; Review Focus 3.

**Files:**
- Create: `internal/domain/ConflictResolver`, `internal/service/DefaultExternalIssueSync`
- Test: `ConflictResolverTest`, `DefaultExternalIssueSyncTest`

**Interfaces:**
- Produces: `ConflictResolver.resolve(FieldState local, FieldState remote, Object lastSynced)` returning `Resolution{value, winner(LOCAL|REMOTE|NONE), conflict}` where same-field changes since `lastSynced` go to the later timestamp and a tie goes to remote; `DefaultExternalIssueSync implements ExternalIssueSync` (`applyRemoteChange`, `remoteIssueDeleted`) acting as `IntegrationActor("jira")`.

- [ ] **Step 1: Write failing tests.** Unit: `tieRemoteWins` (SYNC-201); `differentFieldsKeepBoth`; `sameFieldLaterWins` both directions. Integration: Jira Done -> action DONE with `completedAt`, `ActionStatusChanged` and `AuditEvent` actor `IntegrationActor("jira")`, no outbound echo (SYNC-001, AC16); echo equal to `lastSynced` ignored, no events or writes (SYNC-002); different fields both kept, no conflict event (SYNC-003); same field remote later: `ActionSyncConflictResolved{field=title, localValue="L", remoteValue="R", winner=remote}` and "L" in audit before-value (SYNC-004/005, AUD-005, AC17); remote owner mapped to a user keeps `teamId` (SYNC-006); remote past due date accepted as is (SYNC-007); `remoteIssueDeleted` -> `REMOTE_DELETED`, action kept, later remote changes ignored (SYNC-008, 208); remote reopen clears `completedAt` (SYNC-009); unmapped status, unknown or cleared assignee, cleared due date keep local values and add warnings "remote status not mapped", "assignee not a Firebreak user" (SYNC-101..104, AC18); unknown key ignored silently (SYNC-105); redelivery of same `remoteVersion` is a no-op (SYNC-202); older `remoteVersion` than `lastRemoteVersion` ignored (SYNC-203); 10 sync cycles after one local edit -> exactly 1 outbound update and 0 inbound applied (SYNC-204); disallowed transition (ABANDONED -> DONE), ABANDONED without reason and title > 200 chars become warnings (SYNC-205..207, G-21); description-only change ignored (SYNC-211); key routing by org (SYNC-210); remote change bumps `version` so a client PATCH with the old version gets 409 (SYNC-209); applies on Closed incident follow-up (SYNC-212).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest='ConflictResolverTest,DefaultExternalIssueSyncTest'` - Expected: FAIL.
- [ ] **Step 3: Implement.** Sequence per field: skip if `remote == lastSynced`; if local changed since `lastSynced` (outbox row pending or local timestamp newer) run `ConflictResolver`; apply through the same status machine as local writes so rules cannot be bypassed.
- [ ] **Step 4:** Run the tests - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): inbound tracker sync with conflict resolution`

---

### Task 13: REST API, access control and error mapping

Traces: specs §7 MVP rows, §10 NFR-08, AC1-AC8; TC-ACT-ACC-001..007, 101..107, 201..206; TC-ACT-LIVE-007, 113; TC-ACT-BRD-101, 102; TC-ACT-STS-001, 002, 102, 104, 201, 207, 208; Review Focus 4.

**Files:**
- Create: `internal/web/ActionController`, `ChecklistController`, `ChecklistTemplateController`, `FollowUpController`, request/response DTOs, `AccessGuard` (role + `IncidentPort` checks), `ApiExceptionHandler` (`@RestControllerAdvice` mapping `FirebreakException` to status and `ApiError`; unknown restricted incident -> 404)
- Test: `ActionControllerTest`, `ChecklistControllerTest`, `ChecklistTemplateControllerTest`, `AccessControlTest` (MockMvc with fake `CallerPort`)

**Interfaces:**
- Produces endpoints (all under `/api/v1`): `GET|POST /incidents/{incidentId}/actions`, `GET|PATCH /incidents/{incidentId}/actions/{actionId}`, `POST .../status`, `POST .../convert-to-follow-up`, `POST|DELETE|GET(preview) .../tracker-link`, `POST .../tracker-link/resync`, `GET|POST /incidents/{incidentId}/checklists`, `POST .../checklists/{checklistId}/items/{itemId}/(complete|reopen|skip)`, `GET /actions/follow-ups`, `GET|POST|PUT /checklist-templates`, `POST /checklist-templates/{id}/disable`. Roles per spec §7 column; `AccessGuard.requireEdit(IncidentId)` lets `IncidentPort.canEdit` override the org-role Viewer check for paged users (G-4); view failures on restricted incidents throw `NotFoundException`.

- [ ] **Step 1: Write failing tests.** `postLiveReturns201WithBody` (AC1: 201, `status=TODO`, `number`, `unowned=true`); `requestIdTwiceViaRestSameAction` (LIVE-007); body with `number: 99, status: DONE` creates `number` from sequence, status TODO (LIVE-113); resolved incident -> 409 (AC3); follow-up missing fields -> 400 with `details[]` naming each and `traceId` present, no stack trace (AC4, ACC-206); invalid filter values and `ownerId=not-uuid` -> 400 naming the parameter (BRD-101); wrong-incident path -> 404 (BRD-102); `Viewer` gets 403 on every write endpoint listed in ACC-101 and nothing is published; paged seatless Viewer P1 may write and actor is `UserActor(P1)` (ACC-002, 205); restricted incident: non-member 404 on list/detail/checklists/preview/writes (ACC-102/103), restricted Viewer-member write 403 (ACC-104), cross-org 404 (ACC-105), unauthenticated 401 (ACC-106); `findByNumber` on restricted for non-member returns empty (ACC-107); API-key caller creates with `source=API` (ACC-004); removed member gets 404 on next GET (ACC-201); `/actions/follow-ups` excludes restricted follow-ups from rows and total, filters and paging (21 rows, size 20 -> 20, 1, 0; STS-001, 201, 207), rejects `dueFrom > dueTo` and `page=-1` (STS-102), O2 rows never appear (STS-208); owner who lost access does not see the follow-up (ACC-204); Admin-only template writes, Responder-only list (TPL-101/102).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest='ActionControllerTest,ChecklistControllerTest,ChecklistTemplateControllerTest,AccessControlTest'` - Expected: FAIL.
- [ ] **Step 3: Implement controllers as thin adapters** over services; DTO validation annotations for lengths; pass `AccessGuard`'s visibility predicate into `ActionQuery.followUps`. The `ApiExceptionHandler` in the module is a stopgap: common §2 says `app` maps exceptions to HTTP, so register it only in the test configuration if `firebreak-app` already provides one when this task runs (check first).
- [ ] **Step 4:** Run the tests - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): REST endpoints with access control`

---

### Task 14: Event listeners, owner adapters, app wiring and boundary check (BLOCKED on owner modules)

Traces: specs §6, §9; TC-ACT-EVT-*, TC-ACT-AUD-001..003, 101, 102, 201; common §3.3.

**Gate:** do only the parts whose owner `api` exists (check `backend/firebreak-<owner>/src/main`); the rest stays unchecked and is reported. If an owner is still empty, keep the port faked and leave the item open.

**Files:**
- Create: `internal/listener/ActionsEventListeners` (`@ApplicationModuleListener` methods for `IncidentDeclared`, `IncidentSeverityChanged`, `IncidentDetailsUpdated`, `IncidentStateChanged`, `RoleAssigned`, `RoleHandedOver`, `StatusUpdatePublished`, `PublicUpdatePublished`, `UserDeactivated`, `OrganisationCreated` -> `DefaultTemplateSeeder.seed`), each translating the owner event into the Task 8/9 handler call; `internal/adapter/*Adapter` implementing each port over the owner's `api` (`IncidentAccess`, `Directory`, `RoleAssignmentService.current`, `StatusUpdateService.list`, `PublicIncidentQuery.findByIncident`)
- Modify: `backend/firebreak-actions/pom.xml` (add `firebreak-incident`, `firebreak-admin`, `firebreak-people`, `firebreak-comms`, `firebreak-statuspage` dependencies one owner at a time, only for modules whose `api` exists); `backend/firebreak-app` `application` config for `spring.flyway.locations` and datasource (coordinate with app owner)
- Test: `ActionsEventListenersTest`, `AuditCompletenessTest`, `ModuleStructureTest` (existing in `firebreak-app`, must stay green)

**Interfaces:**
- Consumes: Task 8/9 handler methods. Produces: exactly one `@ApplicationModuleListener` per consumed event; `eventId` forwarded for de-duplication.

- [ ] **Step 1: Write failing tests.** `declaredEventCreatesBasics` and `roleAssignedEventCompletesAssignIc` through Modulith `Scenario` (CHK-001/008 end to end); `redeliveredEventsAreIdempotent` for each consumed event (BRD-204, LIFE-201, CHK-201/202); contract tests asserting published event field sets and `timelineVisible` (EVT-001..009, `FollowUpReminderSent` false); `everyWriteHasExactlyOneAuditEvent` across `createLive, createFollowUp, update, changeStatus, convertToFollowUp, linkExistingIssue, createIssue, unlink` (AUD-001), failed writes and no-ops publish none (AUD-101/102), forced persistence failure leaves neither domain event nor `AuditEvent` (AUD-201).
- [ ] **Step 2:** Run `./mvnw -q -pl firebreak-actions -am test -Dtest='ActionsEventListenersTest,AuditCompletenessTest'` - Expected: FAIL.
- [ ] **Step 3: Implement listeners and adapters** for the unblocked owners; for the blocked ones leave a `TODO` free list in the PR description, not in code.
- [ ] **Step 4:** Run `./mvnw -q verify` from `backend` - Expected: PASS including `ModuleStructureTest` (actions uses only owners' `api`, never `internal`, and has no dependency on `timeline`/`integrations`).
- [ ] **Step 5: Commit** `feat(actions): owner event listeners and port adapters`

---

## Phase v1 (planned now, built after the MVP gate)

### Task 15: Hypothesis links (FR-ACT-03)

Traces: specs §3.1 `hypothesisIds`, AC21; TC-ACT-LNK-001..003, 101..105, 201..204; TC-ACT-LIVE-112.

**Files:** Create `internal/service` additions to `DefaultActionService` (`link`, `unlink`), `HypothesisPort` (`boolean existsInIncident(IncidentId, UUID)`); Modify `ActionController` (`POST|DELETE .../links`); Test `ActionLinkTest`.

**Interfaces:** `ActionView link(ActionId, ActionLink)` / `unlink(...)` with `ActionLink` = `HypothesisLink(UUID)`.

- [ ] **Step 1: Write failing tests.** same-incident link publishes `ActionLinked{linkType=HYPOTHESIS, targetId}` (LNK-001); unlink publishes `ActionUnlinked` (LNK-002); hypothesis of another incident, other org, unknown id -> `ValidationException`, no event (LNK-101..103, LIVE-112, AC21); `TIMELINE_EVENT` type rejected by REST with 400 (LNK-104); Viewer 403 (LNK-105); duplicate link and unlink of non-linked are no-ops (LNK-201/202); `ActionView` has no timeline id field (LNK-203); deleted hypothesis does not 500 on read (LNK-204); links survive conversion (LNK-003).
- [ ] **Step 2:** `./mvnw -q -pl firebreak-actions -am test -Dtest=ActionLinkTest` - Expected: FAIL.
- [ ] **Step 3: Implement** link storage as a join table `actions_action_hypothesis` (migration `V1040`); `createLive(hypothesisId)` reuses the same validation.
- [ ] **Step 4:** Same command - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): link actions to hypotheses`

### Task 16: Business days, FollowUpPolicy and reminder job (FR-ACT-06)

Traces: specs §3.5, AC19, AC26, decisions G4, L2; TC-ACT-REM-001..009, 101..109, 201..210; TC-ACT-FUP-008.

**Files:** Create `internal/domain/BusinessDays`; `internal/persistence/FollowUpPolicyEntity`, `ReminderLogEntity` (migration `V1050`); `internal/service/ReminderJob`, `FollowUpPolicyService`; `internal/web/SettingsController` (`GET|PUT /actions/settings`); Test `BusinessDaysTest`, `ReminderJobTest`, `SettingsControllerTest`.

**Interfaces:**
```java
final class BusinessDays { static int between(LocalDate from, LocalDate to); /* Mon-Fri days, exclusive of from, signed */ static boolean isBusinessDay(LocalDate d); }
void ReminderJob.runForOrg(OrgId org);  // @Scheduled hourly; runs the org only when its local date is a business day
```

- [ ] **Step 1: Write failing tests.** Unit: Friday->Monday counts 1; due Monday 2026-12-07 is within 2 business days on Thursday 2026-12-03 but not on Wednesday 2026-12-02 (REM-002, AC26); due Tuesday 12-08 not DUE_SOON (REM-106); due today = DUE_SOON (REM-206); overdue 6 business days no escalation, 7 escalates (REM-105, 005); local-date weekend detection: `2026-12-04T20:00Z` is Saturday in IST, no run (REM-201, 101). Integration: due Friday 12-04 -> one `ActionNotifier.send{DUE_SOON, recipients=[R1]}` + `FollowUpReminderSent` (not pushed) + `ReminderLog` row (REM-001, AC19); overdue -> `OVERDUE` once then again after 5 business days (REM-003/004, G-7); 7 business days overdue -> one `ESCALATED` to owner then T1 contacts `[L1]`, T2 default leads (REM-005/006, L2); re-run sends nothing (REM-007); Saturday due is late from Monday run (REM-008); disabled policy, DONE/ABANDONED, live actions ignored (REM-102..104); notifier failure not logged and retried next run while others proceed (REM-207); per-org time zones evaluated separately (REM-208); policy change effective next run (REM-209); policy PUT Admin only, GET Responder, invalid values (`-1`, `0`) -> 400 (REM-009, 107..109); deactivated owner still escalates to contacts (REM-204); due-date change keys `ReminderLog` by level + due date (REM-202, G-7).
- [ ] **Step 2:** `./mvnw -q -pl firebreak-actions -am test -Dtest='BusinessDaysTest,ReminderJobTest,SettingsControllerTest'` - Expected: FAIL.
- [ ] **Step 3: Implement** with defaults `remindBeforeDays=2`, `escalateAfterDaysOverdue=7`, `enabled=true` seeded per org; job sizes batches so 100 k open follow-ups per run stay paged.
- [ ] **Step 4:** Same command - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): follow-up policy and reminder job`

### Task 17: Completion stats and bulk read (FR-RPT-03, section 10, H4, H6)

Traces: specs §3.6, §4 `FollowUpStatsQuery`, `allFollowUpsForRebuild`, AC20, AC24, AC27; TC-ACT-STS-003..011, 101..103, 202..206, 209..211; TC-ACT-FUP-007.

**Files:** Create `internal/domain/StatsCalculator`, `internal/service/DefaultFollowUpStatsQuery`; Modify `DefaultActionQuery` (`allFollowUpsForRebuild`), `FollowUpController` (`GET /actions/follow-ups/stats`); Test `StatsCalculatorTest`, `DefaultFollowUpStatsQueryTest`, `StatsEndpointTest`.

**Interfaces:** `TeamFollowUpStats(TeamId team, int due, int doneOnTime, int doneLate, int openOverdue, int abandoned, Double onTimeRate, Ageing ageing)`; `Page<ActionView> allFollowUpsForRebuild(OrgId, PageRequest)` rejects non-system callers (`CallerPort.isSystemCaller()`) with `ForbiddenException`, ordered by id.

- [ ] **Step 1: Write failing tests.** Team T1: 4 due (3 on time, 1 late) plus 1 abandoned -> `due=4`, `doneOnTime=3`, `doneLate=1`, `abandoned=1`, `onTimeRate=0.75` (STS-003, AC20); done at `2027-03-10T18:00Z` (23:30 IST) due 10 March is on time, at `18:31Z` is late (STS-004/005, AC24); credit only the follow-up's own team (STS-006); `openOverdue` and ageing: days open, days past `originalDueDate`, due-date change count 2 (STS-007); `due=0` gives `onTimeRate=null` (STS-203, G-19); 4 due with 2 abandoned -> `due=2`, `onTimeRate=1.0`, `abandoned=2` (STS-204); period by due date (STS-205); live actions excluded (STS-206); `byTeam` equals the REST numbers (STS-008); restricted incidents counted but no titles or ids in the stats response (STS-202); bulk read returns 250 rows including 10 restricted in stable ascending id order across pages of 100 even with concurrent inserts (STS-009, 211, AC27); `UserActor(A1)` -> `ForbiddenException` (STS-101); `from > to` -> 400 (STS-103); historical rows have `completedAt` and `originalDueDate` (STS-209).
- [ ] **Step 2:** `./mvnw -q -pl firebreak-actions -am test -Dtest='StatsCalculatorTest,DefaultFollowUpStatsQueryTest,StatsEndpointTest'` - Expected: FAIL.
- [ ] **Step 3: Implement** the calculator as a pure function of `(follow-ups, zone, period)`; the query loads rows by `dueDate` range and by `teamId`; `doneOnTime` means `completedAt <= end of dueDate in org zone`.
- [ ] **Step 4:** Same command - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): follow-up completion stats and bulk read`

### Task 18: Runbook steps as actions (FR-ACT-07)

Traces: specs §4 `createFromRunbook`, AC21; TC-ACT-RBK-001, 003, 101..105, 201..203.

**Files:** Modify `DefaultActionService` (`createFromRunbook`), `ActionController` (`POST .../actions/from-runbook`); Create `CatalogPort` (`boolean runbookLinkExists(ServiceId, UUID runbookLinkId)`); Test `CreateFromRunbookTest`.

**Interfaces:** `List<ActionView> createFromRunbook(IncidentId, RunbookStepsCommand)` where `RunbookStepsCommand(ServiceId serviceId, UUID runbookLinkId, List<String> steps)`; all-or-nothing in one transaction.

- [ ] **Step 1: Write failing tests.** 5 steps -> 5 TODO actions with consecutive numbers in order, `source=RUNBOOK`, `runbookStep{serviceId, runbookLinkId, stepIndex 0..4}`, 5 `ActionCreated` (RBK-001, AC21); behaves as a normal live action afterwards (RBK-003); unknown link -> 400, nothing created (RBK-101); empty steps -> 400 `steps` (RBK-102); 201-char step rejects the whole batch (RBK-103); Resolved -> 409 (RBK-104); Viewer 403 (RBK-105); concurrent manual create never produces duplicate numbers (RBK-202); resubmit and service-not-affected follow G-2 (RBK-201/203).
- [ ] **Step 2:** `./mvnw -q -pl firebreak-actions -am test -Dtest=CreateFromRunbookTest` - Expected: FAIL.
- [ ] **Step 3: Implement** by allocating N numbers in a single counter update, then saving all rows.
- [ ] **Step 4:** Same command - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): create actions from runbook steps`

### Task 19: Incident-type checklists and Linear/GitHub trackers (FR-DEC-06, FR-ACT-05 v1)

Traces: specs §3.3 triggers, §6 `IncidentDetailsUpdated`, §3.4; TC-ACT-CHK-012, 214; TC-ACT-TPL-008; TC-ACT-TRK-010.

**Files:** Modify `ChecklistTriggerService.onTypeChanged` (implemented, test enabled), `ActionsEventListeners` (`IncidentDetailsUpdated` handler), `TrackerSyncService` feature flag default `JIRA,LINEAR,GITHUB`; Test additions in `ChecklistTriggerServiceTest`, `TrackerSyncServiceTest`.

- [ ] **Step 1: Write failing tests.** `typeChangeAddsTypeTemplate` (CHK-012: `TPL-SEC` instance added when type becomes `security`); title-only update changes nothing (CHK-214); template with `incidentTypeIds [security]` accepted (TPL-008); CREATE and LINK_EXISTING work for LINEAR and GITHUB fakes exactly as Jira (TRK-010).
- [ ] **Step 2:** `./mvnw -q -pl firebreak-actions -am test -Dtest='ChecklistTriggerServiceTest,TrackerSyncServiceTest'` - Expected: new tests FAIL.
- [ ] **Step 3: Implement** the type trigger via existing `TemplateMatcher` and widen the tracker flag; no new classes.
- [ ] **Step 4:** Same command - Expected: PASS.
- [ ] **Step 5: Commit** `feat(actions): incident-type checklists and Linear/GitHub trackers`

---

## Final verification

- [ ] From `backend`: `./mvnw -q verify` passes for the whole reactor (module tests, `firebreak-app` health and boundary test).
- [ ] Coverage cross-check against `test.md` §5-§6: every acceptance criterion AC1-AC27 and every area `LIVE, STAT, UPD, BRD, LNK, FUP, CNV, LIFE, CHK, TPL, TRK, SYNC, REM, STS, RBK, ACC, AUD, EVT` has at least one passing test; the NFR cases (latency, 100 k reminder run, 500 viewers) are tracked separately as performance runs and are not part of this plan.
- [ ] Report the open owner-module gates from Task 14 and the decisions table above to the spec owners.

## Self-review notes

- Spec coverage: FR-ACT-01 (T5-6), -02 (T8), -03 (T15), -04 (T9-10), -05 (T7, T11-12, T19), -06 (T16-17), -07 (T18), FR-PPL-01/FR-DEC-06/FR-ADM-01 (T9, T19), FR-DOC-01/05 (T3, T5, T14), FR-RPT-03 and section 10 (T17). Frontend (spec §8) deliberately excluded.
- Type consistency: `ActionEvents.publish`, `ChecklistTriggerService` handler names, `DirectoryPort`/`IncidentPort` signatures are defined in Tasks 2, 5, 9 and reused unchanged afterwards.
