# firebreak-incident Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the incident module: declaring incidents, the lifecycle state machine, severities and types, restricted incidents and membership, alert ingest and triage (promote / merge / dismiss / report), plus the `features/incident` web area.

**Architecture:** `Incident` is one JPA aggregate (a triage item is an `Incident` in `DETECTED`) whose state machine is pure and unit-tested; services in `internal` implement the `api` interfaces; REST controllers live in `internal.web`. Events are published with `ApplicationEventPublisher` and delivered after commit through Spring Modulith; every write also publishes one `AuditEvent`. Persistence is PostgreSQL via Flyway, tested with Testcontainers.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0, Spring Data JPA, Flyway, PostgreSQL (Testcontainers), JUnit 5, MockMvc, ArchUnit; web: React, Vite, TypeScript, React Router, vitest + Testing Library (added in Task 24).

**Spec:** `backend/firebreak-incident/specs.md` (module spec), `backend/firebreak-incident/test.md` (test cases, IDs `TC-INC-*`), `requirement.md` (FR-DEC-01..07, FR-ADM-01/04/06, FR-CTX-01/03, FR-DOC-04, NFR-01..11), `backend/firebreak-common/specs.md` (shared contracts), `docs/open-questions.md` (decisions B6, B7, C1-C7, D4, D10, F6, H4, L1, L4, A7), `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`.

Shorthand used below: `INC` = `backend/firebreak-incident/src/main/java/com/firebreak/incident`, `INC_T` = `backend/firebreak-incident/src/test/java/com/firebreak/incident`, `WEB` = `frontend/apps/web/src/features/incident`. Test IDs drop the `TC-INC-` prefix.

## Current status

Done by the scaffold plan (`docs/superpowers/plans/2026-12-03-module-scaffold.md`, committed in `a1b22c4`; not re-run for this plan):
- [x] Maven module `backend/firebreak-incident` (`pom.xml`: parent, `firebreak-common`, `spring-modulith-api` only), listed in `backend/pom.xml` and as a dependency of `firebreak-app`.
- [x] `INC/package-info.java` (`@ApplicationModule(displayName = "Incident")`), `INC/api/package-info.java` (`@NamedInterface("api")`), `INC/internal/package-info.java`.
- [x] `firebreak-app`: `FirebreakApplication`, `HealthEndpointTest`, `ModuleStructureTest` (boundary + cycle check). `firebreak-common` has only `DomainEvent { Instant occurredAt(); }`.
- [x] Web: `WEB/IncidentPage.tsx` (placeholder), `WEB/index.ts`; area registered as path `incident` in `src/areas.tsx`. `@firebreak/shared` has `IncidentState` (9 states) and `Severity = string`.

Missing (all remaining work is planned below):
- [ ] No source or tests in the module beyond the three `package-info.java` files; no `src/test` at all.
- [ ] `firebreak-common` lacks every shared type the spec uses (`OrgId`, `UserId`, `ServiceId`, `IncidentId`, `Actor`, `IncidentEvent`, `AuditEvent`, `RequestContext`, exceptions, `ApiError`) and `DomainEvent.eventId()/orgId()`.
- [ ] `firebreak-admin` and `firebreak-catalog` contain only `package-info.java` files, so `admin.api` (role lookup, user lookup, `OrganisationCreated`) and `catalog.api` (service lookup) do not exist yet.
- [ ] No database, JPA, Flyway, Testcontainers, web-MVC or validation dependency anywhere (the scaffold deliberately had none; this is the first feature that needs them).
- [ ] No `Clock` bean, no exception-to-HTTP mapping, no `RequestContext` implementation in `firebreak-app`.
- [ ] Web: no incident components, API client, routes `/incidents`, `/incidents/:incidentId/*`, `/triage`, and no frontend test runner.

## Global Constraints

- Maven `groupId` `com.firebreak`, version `0.1.0-SNAPSHOT`; Java package root `com.firebreak.incident`; `api` is public, `internal` is private. Every `api.*` sub-package (`api.events`, later none else) gets its own `package-info.java` with `@NamedInterface("<name>")`, otherwise Modulith treats it as internal.
- Allowed Maven dependencies for this module: `common`, `admin`, `catalog` only (common specs §3.2). Never `integrations`, `people`, `comms`, `actions`, `context`, `timeline`, `pir`; only use other modules' `api` packages.
- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0. Use the Boot 4.2 artifact names for web, JPA, Flyway, test starters.
- Inject `java.time.Clock`; never `Instant.now()` (enforced by ArchUnit in Task 23). Test default clock: `2026-12-03T10:00:00Z`.
- REST: base `/api/v1`; JSON camelCase; ISO-8601 instants that must carry an offset, stored and returned in UTC; errors as `ApiError {code, message, details[], traceId}`; 400 `ValidationException`, 403 `ForbiddenException`, 404 `NotFoundException`, 409 `ConflictException`. Unknown JSON properties are rejected with 400 (test.md §7 #30).
- Field limits: `title` 1-200 chars, trimmed non-blank; `reportText` max 5,000; break-glass `reason` 10-500 chars after trim; every other free-text `reason`/`note` max 2,000 (plan-chosen cap, spec is silent, §7 #10).
- Every write carries `version`; stale means 409, missing means 400. One `version` per `Incident` aggregate.
- An incident the caller cannot view yields `NotFoundException` with the same `code` and `message` as a nonexistent id (404, never 403). Viewable but not editable yields 403.
- Every successful write publishes exactly one `AuditEvent` (entityType `Incident` for incident, member, alert and triage writes with `entityId` = incident id; `SeverityDefinition`, `IncidentType`, `AlertSeverityMapping` for config); failed writes publish nothing. Events are delivered after commit; a failing listener never rolls back a write.
- Event convention: every event record starts with `UUID eventId, OrgId orgId, Instant occurredAt`; incident events add `IncidentId incidentId, Actor actor` and implement `IncidentEvent` (`timelineVisible()` stays true); config events implement `DomainEvent` only. Extra fields exactly as specs.md §5. Push flags per §5 are metadata only (relay is `app`'s job).
- Flyway: this module owns versions `V100`-`V199` in `src/main/resources/db/migration/incident/` (avoids collisions with other modules).
- Where test.md says "Assumption:", implement that behaviour. Where it says "record behaviour", pick the simplest rule, state it in the test with a `// test.md §7 #n` comment, and keep it.
- Integration tests are named `*Test` (surefire picks them up) and need Docker running. Run one test class: `backend\mvnw.cmd -pl firebreak-incident -am test -Dtest=<Class> -Dsurefire.failIfNoSpecifiedTests=false`. Full gate: `backend\mvnw.cmd verify`.
- Commits: each task ends with a commit step; execute it only if the user has asked for commits (scaffold rule: "Nothing committed unless asked").
- Phase tags: tasks 20-22 are v1 (specs.md §11) and may ship after the MVP gate (end of Task 19 + 23 + 24-26 for MVP screens).

## Review Focus

Inputs and conditions the spec implies but the cases rarely exercise. Each has a pinned test in the owning task.
1. Hidden restricted incident leaks through a secondary path (list totals and page counts, `q` search, similar results, bulk query, the 404 body shape). Expected: indistinguishable from nonexistent. Tests in Tasks 9, 11, 21.
2. Two requests race (declare numbering, identical alert delivered twice, promote vs dismiss, `startReview` vs close without PIR). Expected: no duplicate or skipped numbers, exactly one winner, loser gets 409. Tests in Tasks 8, 12/13, 17, 19.
3. Hostile or odd text and times: whitespace-only titles, 200-char titles with surrogate pairs, 10,000-char reasons, HTML in titles, `%`/`_` in `q`, zone-less or future timestamps. Expected: 400 or stored verbatim and rendered as text, never a 500. Tests in Tasks 10, 11, 12, 15.
4. A person restricts an incident they are not a member of (locks themselves out, UPD-043) and removal of the last restricted member. Expected: documented behaviour, no orphaned or invisible-to-everyone state created silently. Tests in Tasks 9 and 14.
5. Side-effect failure: Slack, paging or any listener throws or sleeps. Expected: declare and every transition still return fast and stay committed. Tests in Tasks 10 and 23.

---

### Task 1: Shared kernel in `firebreak-common`

Cross-module task: no other plan creates these types, so this plan does. Skip any file another module already added with the same shape.

**Files:**
- Modify: `backend/firebreak-common/src/main/java/com/firebreak/common/DomainEvent.java`
- Create (same package `com.firebreak.common`): `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId` (records wrapping `UUID`, non-null), `Actor`, `IncidentEvent`, `AuditEvent`, `RequestContext`, `FirebreakException`, `NotFoundException`, `ForbiddenException`, `ConflictException`, `ValidationException`, `ApiError`
- Modify: `backend/firebreak-common/pom.xml` (test dependency `spring-boot-starter-test` if absent)
- Test: `backend/firebreak-common/src/test/java/com/firebreak/common/CommonKernelTest.java`

**Interfaces:**
- Produces:
  - `interface DomainEvent { UUID eventId(); OrgId orgId(); Instant occurredAt(); }`
  - `interface IncidentEvent extends DomainEvent { IncidentId incidentId(); Actor actor(); default boolean timelineVisible() { return true; } }`
  - `sealed interface Actor permits UserActor, SystemActor, IntegrationActor` with `record UserActor(UserId userId)`, `record SystemActor(String component)`, `record IntegrationActor(String source)`
  - `record AuditEvent(UUID eventId, OrgId orgId, Actor actor, String entityType, UUID entityId, Action action, String beforeJson, String afterJson, Instant occurredAt) implements DomainEvent` with `enum Action { CREATED, UPDATED, DELETED }`
  - `interface RequestContext { OrgId orgId(); Actor actor(); default UserId userId() }` (`userId()` throws `ForbiddenException` unless the actor is a `UserActor`)
  - `FirebreakException(String code, String message, List<String> details)` and the four subclasses; `record ApiError(String code, String message, List<String> details, String traceId)`

- [ ] **Step 1: Write the failing tests** in `CommonKernelTest`: `idsRejectNull` (each id record throws `NullPointerException` for null), `incidentEventTimelineVisibleDefaultsTrue`, `exceptionsCarryCodeAndDetails` (`new ValidationException("BAD_TITLE","bad",List.of("title"))` exposes all three; all four extend `FirebreakException`), `requestContextUserIdFailsForSystemActor` (`ForbiddenException`).
- [ ] **Step 2: Run** `-pl firebreak-common test` - Expected: FAIL (types missing).
- [ ] **Step 3: Implement** the types above (common specs §2). No Spring beans, no persistence.
- [ ] **Step 4: Run** `backend\mvnw.cmd verify` - Expected: `BUILD SUCCESS` (existing app tests still pass; `DomainEvent` has no implementers yet).
- [ ] **Step 5: Commit** `feat(common): add shared kernel types`.

### Task 2: `admin.api` / `catalog.api` contract slices and module dependencies

Traces: specs.md §6, §9; common §3.2; NFR-020. These are minimal slices of interfaces the owners will extend (admin specs §4, catalog specs §4). Only members this module calls are declared.

**Files:**
- Create: `backend/firebreak-admin/src/main/java/com/firebreak/admin/api/{AccessPolicy,Directory,OrgRole,Plan,UserSummary}.java`, `.../admin/api/events/{OrganisationCreated.java,package-info.java}` (`@NamedInterface("events")`), `.../admin/internal/NotYetImplementedAdmin.java`
- Create: `backend/firebreak-catalog/src/main/java/com/firebreak/catalog/api/{ServiceCatalog,ServiceView}.java`, `.../catalog/internal/NotYetImplementedCatalog.java`
- Modify: `backend/firebreak-incident/pom.xml` (add `firebreak-admin`, `firebreak-catalog`)
- Test: `backend/firebreak-app/src/test/java/com/firebreak/IncidentDependenciesTest.java`

**Interfaces:**
- Produces:
  - `interface AccessPolicy { OrgRole roleOf(OrgId org, UserId user); }`, `enum OrgRole { ADMIN, RESPONDER, VIEWER }`
  - `interface Directory { Optional<UserSummary> user(OrgId org, UserId id); }`, `record UserSummary(UserId id, String name, OrgRole orgRole)`
  - `record OrganisationCreated(UUID eventId, OrgId orgId, Instant occurredAt, String name, Plan plan) implements DomainEvent`, `enum Plan { FREE, PAID }`
  - `interface ServiceCatalog { List<ServiceView> findAll(OrgId org, Collection<ServiceId> ids); boolean isActive(OrgId org, ServiceId id); }`, `record ServiceView(ServiceId id, String key, String name, boolean archived)`
- The `NotYetImplemented*` classes are `@Component` placeholders that throw `UnsupportedOperationException`; they keep the app context bootable until the owning modules land and are deleted by them.

- [ ] **Step 1: Write the failing test** `IncidentDependenciesTest.incidentDependsOnlyOnCommonAdminCatalog`: from `ApplicationModules.of(FirebreakApplication.class)` take module `incident`, collect direct dependency module names, assert `containsOnly("common","admin","catalog")` (NFR-020). Add `incidentCanUseAdminEventsInterface`: `modules.verify()` passes.
- [ ] **Step 2: Run** `-pl firebreak-app -am test -Dtest=IncidentDependenciesTest` - Expected: FAIL (no dependencies yet).
- [ ] **Step 3: Add** the slices, placeholders and incident pom dependencies.
- [ ] **Step 4: Run** `backend\mvnw.cmd verify` - Expected: `BUILD SUCCESS`, `ModuleStructureTest` and `HealthEndpointTest` green.
- [ ] **Step 5: Commit** `feat(admin,catalog): add contract slices used by incident`.

### Task 3: Persistence, web and test foundation

Traces: scaffold spec ("PostgreSQL + Flyway get added with the first real feature"); test.md §1.3, §1.5.

**Files:**
- Modify: `backend/firebreak-incident/pom.xml` (web, validation, data-jpa, flyway + postgres flyway module, postgresql runtime, `spring-modulith-starter-jpa`; test: web MVC test starter, `spring-modulith-starter-test`, `spring-boot-testcontainers`, Testcontainers PostgreSQL, ArchUnit)
- Modify: `backend/firebreak-app/pom.xml` (jpa, flyway, postgresql, testcontainers test deps), `backend/firebreak-app/src/main/resources/application.yml` (datasource from `FIREBREAK_DB_URL`, `FIREBREAK_DB_USER`, `FIREBREAK_DB_PASSWORD`; `spring.flyway.locations: classpath:db/migration/*`; `spring.jackson.deserialization.fail-on-unknown-properties: true`)
- Create: `backend/firebreak-app/src/main/java/com/firebreak/ClockConfig.java`, `backend/firebreak-app/src/test/java/com/firebreak/PostgresTestConfig.java` (`@ServiceConnection` container); modify `HealthEndpointTest` and `ModuleStructureTest` to `@Import(PostgresTestConfig.class)`
- Create (tests): `INC_T/support/{IncidentTestApplication,IncidentTestConfig,AbstractIncidentTest,MutableClock,TestRequestContext,TestApiExceptionHandler,Fixtures}.java`
- Test: `INC_T/support/FoundationTest.java`

**Interfaces:**
- Produces: `Clock` bean (`Clock.systemUTC()` in app; `MutableClock` in tests, `advanceTo(Instant)`); `TestRequestContext.as(OrgId, Actor)`; `AbstractIncidentTest` (shared Postgres container, `MockMvc`, `PublishedEvents`, `@Transactional`-free, truncates module tables between tests); `Fixtures` implementing test.md §1.5 (OrgA/OrgB, users `adminA admin2A respA resp2A viewA pagedV roleV provU resp6A adminB respB`, services `svc1 svc2 svcB svcGhost`, with `AccessPolicy`/`Directory`/`ServiceCatalog` Mockito beans driven by it); `TestApiExceptionHandler` maps the four exceptions to `ApiError` + 400/403/404/409 (mirrors the future `app` handler, whose real version is out of scope).

- [ ] **Step 1: Write the failing test** `FoundationTest`: `contextStartsAndMigrationsApply` (Flyway reports success on empty DB), `clockIsInjectedAndFrozen` (`Clock` bean equals `2026-12-03T10:00:00Z`), `exceptionsMapToStatusCodes` (a probe controller throwing each exception returns 400/403/404/409 with an `ApiError` body that has no stack trace, NFR-013).
- [ ] **Step 2: Run** - Expected: FAIL (no test application).
- [ ] **Step 3: Add** dependencies, config and support classes. `HealthEndpointTest` must still report `UP` with the container.
- [ ] **Step 4: Run** `backend\mvnw.cmd verify` - Expected: `BUILD SUCCESS`.
- [ ] **Step 5: Commit** `build(incident): add persistence, web and test foundation`.

### Task 4: Severity definitions

Traces: FR-DEC-03, FR-ADM-01; specs.md §3.3, §4 `SeverityService`, §7; test.md SEV-001..007, SEV-020..026, SEV-040..044, CWP-009, EVT-014.

**Files:**
- Create: `INC/api/{SeverityId,SeverityView,SeverityService,CreateSeverity,UpdateSeverity}.java`, `INC/api/events/{package-info.java,SeverityDefinitionsChanged.java}`, `INC/internal/{SeverityDefinition,SeverityRepository,SeverityServiceImpl}.java`, `INC/internal/web/SeverityController.java`, `src/main/resources/db/migration/incident/V101__severity.sql`
- Test: `INC_T/SeverityApiTest.java`

**Interfaces:**
- Produces: `record SeverityId(UUID value)`; `record SeverityView(SeverityId id, String key, String name, int rank, String definition, List<String> examples, boolean pirRequired, boolean active)`; `SeverityService { List<SeverityView> list(boolean includeArchived); SeverityView create(CreateSeverity c); SeverityView update(SeverityId id, UpdateSeverity u); SeverityView archive(SeverityId id); List<SeverityView> reorder(List<SeverityId> orderedIds); }`; event `SeverityDefinitionsChanged(…, SeverityId severityId, Change change)` with `enum Change { CREATED, UPDATED, ARCHIVED, REORDERED }`. REST: `GET /severities` (Viewer+, active, by rank), `POST /severities`, `PUT /severities/{id}`, `POST /severities/{id}/archive`, `PUT /severities/order` (Admin). No delete route.

- [ ] **Step 1: Write the failing tests** in `SeverityApiTest`: `listReturnsActiveOrderedByRankWithDefinitionAndExamples` (SEV-001; archived `SEVX` hidden), `adminCreatesSeverity` (SEV-002: 201, `SeverityDefinitionsChanged{CREATED}`, one `AuditEvent`), `togglePirRequiredOnSev3` (SEV-004), `archiveKeepsExistingIncidentsAndHidesFromList` (SEV-005), `reorderRewritesRanks` (SEV-006: `[SEV2,SEV1,SEV3,SEV4]` gives ranks 1-4; `REORDERED`), `archivingLastActiveSeverityIs409` (SEV-020), `noDeleteRoute` (SEV-021: 404/405), `nonAdminWritesAre403` (SEV-022), `duplicateKeyOrRankIs409` (SEV-023/024: rank on create must be unused), `badReorderListIs400` (missing, extra, duplicate, foreign id), `otherOrgSeverityIs404`, `concurrentArchiveOfLastTwoLeavesOneActive` (SEV-041: lock the org's severity rows `FOR UPDATE` in archive), `reorderDoesNotChangeIncidentSeverity` (SEV-040). Defaults: new rows `pirRequired=false` unless given.
- [ ] **Step 2: Run** `-Dtest=SeverityApiTest` - Expected: FAIL.
- [ ] **Step 3: Implement** entity, repository, `SeverityServiceImpl` (Admin check through `AccessPolicy.roleOf`; invariant: at least one active severity per org; unique `(org_id, key)` and `(org_id, rank)`), controller, migration. Records `AuditEvent` through the helper added in Task 8; until then call `ApplicationEventPublisher` directly with a local private helper and move it in Task 8.
- [ ] **Step 4: Run** `-Dtest=SeverityApiTest` - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): severity definitions`.

### Task 5: Incident types

Traces: FR-DEC-06, FR-ADM-01; specs.md §3.4; test.md TYP-001..004, TYP-020..023, TYP-040..042, EVT-015.

**Files:**
- Create: `INC/api/{IncidentTypeId,IncidentTypeView,IncidentTypeService,SaveIncidentType}.java`, `INC/api/events/IncidentTypesChanged.java`, `INC/internal/{IncidentType,IncidentTypeRepository,IncidentTypeServiceImpl}.java`, `INC/internal/web/IncidentTypeController.java`, `V102__incident_type.sql`
- Test: `INC_T/IncidentTypeApiTest.java`

**Interfaces:**
- Consumes: `SeverityService`/`SeverityRepository` (validate `defaultSeverityId` is active, same org).
- Produces: `record IncidentTypeId(UUID value)`; `record IncidentTypeView(IncidentTypeId id, String name, String description, SeverityId defaultSeverityId, Visibility defaultVisibility, boolean active)`; `IncidentTypeService { List<IncidentTypeView> list(boolean includeArchived); IncidentTypeView create(SaveIncidentType t); IncidentTypeView update(IncidentTypeId id, SaveIncidentType t); IncidentTypeView archive(IncidentTypeId id); }`; `enum Visibility { STANDARD, RESTRICTED }` (in `api`, first used here); event `IncidentTypesChanged(…, IncidentTypeId typeId, Change change)`. REST `GET /incident-types`, `POST`, `PUT /{id}`, `POST /{id}/archive`.

- [ ] **Step 1: Write the failing tests** in `IncidentTypeApiTest`: `listReturnsActiveTypesOnly` (TYP-001), `adminCreatesType` (201; `CREATED`; audit), `updateChangesFutureDeclarationsOnly` (TYP-003/042: existing incidents keep visibility), `archiveKeepsIncidentTypeId` (TYP-004), `nonAdminWritesAre403`, `duplicateNameIsConflictCaseInsensitive` (TYP-021/041: "outage" vs "Outage" gives 409), `defaultSeverityMustBeActiveSameOrg` (TYP-022: 400), `missingNameIs400`, `archivingEveryTypeIsAllowed` (TYP-040).
- [ ] **Step 2: Run** - Expected: FAIL. **Step 3: Implement** (unique `(org_id, lower(name))`). **Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): incident types`.

### Task 6: Seeding on `OrganisationCreated`

Traces: specs.md §6; FR-DEC-03, FR-DEC-06, decision C5; test.md SEED-001..006, EVT-030, EVT-031. (Alert mapping seeding is added in Task 20.)

**Files:**
- Create: `INC/internal/OrganisationSeeder.java`
- Test: `INC_T/OrganisationSeederTest.java`

**Interfaces:**
- Consumes: `OrganisationCreated` (Task 2), repositories from Tasks 4-5.
- Produces: `@ApplicationModuleListener void on(OrganisationCreated e)`; actor `SystemActor("incident")`.

- [ ] **Step 1: Write the failing tests**: `seedsFourSeveritiesWithPirOnSev1AndSev2` (SEV1 critical rank 1 true, SEV2 major 2 true, SEV3 moderate 3 false, SEV4 minor 4 false; all active), `seedsFourDefaultTypes` (Outage, Security `RESTRICTED`, Data loss, Degraded performance `STANDARD`), `redeliveryIsIdempotent` (same event twice: still 4 and 4), `doesNotTouchOtherOrgs` (OrgA customised, seed OrgC), `doesNotOverwriteExistingConfig` (EVT-031), `midSeedFailureRollsBackEverything` (force repository failure after severities: zero rows).
- [ ] **Step 2: Run** - Expected: FAIL. **Step 3: Implement** one transaction; skip if the org already has any severity or type. **Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): seed org defaults on OrganisationCreated`.

### Task 7: `Incident` aggregate and state machine (pure domain)

Traces: specs.md §3.1 invariants 1-5, §3.6, §3.7; FR-DOC-04; decisions C3, C5, L1, L4; test.md LC-001..009, LC-015, LC-020..028, LC-041..047, REO-001..009, REO-020..028, REO-040..044, CWP-004.

**Files:**
- Create: `INC/api/{IncidentState,DeclineReason,DeclarationSource,TriageOrigin}.java`, `INC/internal/domain/{Incident,TransitionRules}.java`
- Test: `INC_T/domain/TransitionRulesTest.java`, `INC_T/domain/IncidentTest.java` (no Spring, fixed `Instant` arguments)

**Interfaces:**
- Produces:
  - `enum IncidentState { DETECTED, DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED, RESOLVED, POST_INCIDENT_REVIEW, CLOSED, DECLINED; boolean isActive(); }` (active = DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED)
  - `TransitionRules.isAllowed(IncidentState from, IncidentState to)` and `isReopen(from, to)` for the REST-reachable pairs only
  - `Incident` (JPA entity, fields per §3.1; persistence mapping finished in Task 8) with `TransitionResult transition(IncidentState to, String reason, boolean falseAlarm, Instant now)`, `void startReview(Instant now)`, `void close(Instant now)`, `void closeWithoutPir(boolean pirRequired, Instant now)`; `record TransitionResult(IncidentState from, boolean reopened)`. Failures: `ConflictException` (illegal pair), `ValidationException` (missing reopen reason, `falseAlarm` with a target other than `RESOLVED`).

- [ ] **Step 1: Write the failing tests.** `TransitionRulesTest.exactlyTwentyPairsAreRestReachable`: over all 81 `(from,to)` pairs exactly these 20 are allowed: active to a different active state (12), active to `RESOLVED` (4), `RESOLVED` to `INVESTIGATING`/`IDENTIFIED`/`MITIGATED` (3), `POST_INCIDENT_REVIEW` to `INVESTIGATING` (1); everything else false (LC-020/021/022/023/024/025/026/027/028). `IncidentTest`: `mitigatedSetsMitigatedAtOnlyWhenNull` (LC-005/006), `resolveFromInvestigatingSetsMitigatedAtEqualResolvedAt` (LC-007; also LC-009 from `DECLARED`), `resolveFromMitigatedKeepsMitigatedAt` (LC-008), `reopenFromResolvedToInvestigatingClearsTimestampsAndCountsOnce` (REO-001: `resolvedAt=null`, `mitigatedAt=null`, `reopenCount=1`, `reopened=true`), `reopenToMitigatedKeepsMitigatedAt` (REO-003), `reopenFromReviewGoesToInvestigating` (REO-004; to any other target 409, REO-025), `reopenWithoutOrBlankReasonIs400` (REO-020/021/022), `falseAlarmOnlyWithResolve` (REO-007/023/024/028; `falseAlarm:false` elsewhere allowed, REO-040), `reopenClearsFalseAlarm` (REO-008), `mitigatedToInvestigatingKeepsMitigatedAt` (LC-047, §7 #7), `sameInstantResolveThenReopenAccepted` (LC-043, REO-044), `detectedItemRejectsTransition` (LC-044), `closedAndDeclinedAreTerminal` (invariant 3), `startReviewOnlyFromResolved`, `closeOnlyFromReview` (sets `closedAt`, `closedWithoutPir=false`), `closeWithoutPirOnlyFromResolvedWhenNotRequired` (409 when `pirRequired`).
- [ ] **Step 2: Run** `-Dtest=TransitionRulesTest,IncidentTest` - Expected: FAIL.
- [ ] **Step 3: Implement** `TransitionRules` as a static table (no `switch` on strings) and the `Incident` behaviour methods; timestamp order invariant 4 enforced by one private `checkOrder()` used by every mutator.
- [ ] **Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): Incident aggregate and state machine`.

### Task 8: Incident persistence, number sequence, audit and event helpers

Traces: specs.md §3.1 `number`, `version`, invariant 5, §10 indexes; NFR-05, NFR-07; test.md DEC-003, DEC-004, DEC-048, NFR-005, AUD-001 (helper part).

**Files:**
- Create: `INC/internal/{IncidentRepository,IncidentMember,IncidentMemberRepository,IncidentNumbers,AuditRecorder,IncidentStore}.java`, `src/main/resources/db/migration/incident/V103__incident.sql` (tables `incident`, `incident_service`, `incident_member`, `incident_link`, `incident_number_seq`; unique `(org_id, number)`; indexes `(org_id, state)`, `(org_id, number)`; `version bigint`)
- Modify: `INC/internal/domain/Incident.java` (JPA mapping, `@Version`)
- Create (tests): `INC_T/support/IncidentFixtures.java` (builders for `I-std`, `I-res`, `I-closed`, `I-declined`, `T-alert`, `T-report` from test.md §1.5, inserted through repositories)
- Test: `INC_T/IncidentPersistenceTest.java`

**Interfaces:**
- Produces: `IncidentNumbers.next(OrgId): long` (starts at 1 per org; implemented as one atomic `INSERT ... ON CONFLICT (org_id) DO UPDATE SET last_number = incident_number_seq.last_number + 1 RETURNING last_number` in the caller's transaction, so a rollback releases the number and concurrent callers serialize); `IncidentStore { Incident load(IncidentId id); Incident save(Incident i); }` (`load` filters by `RequestContext.orgId()`, throws `NotFoundException`; `save` maps `OptimisticLockingFailureException` to `ConflictException`); `AuditRecorder.record(String entityType, UUID entityId, Action action, Object before, Object after)` (builds the `AuditEvent` from `RequestContext` and `Clock`); `IncidentMember` entity `(incidentId, userId, source, reason, addedBy, addedAt)` unique `(incidentId, userId)`; `enum MemberSource { DECLARER, INVITED, PAGED, ROLE_ASSIGNED, BREAK_GLASS }` in `api`. Task 4 and 5 move their private audit helper onto `AuditRecorder`.

- [ ] **Step 1: Write the failing tests** `IncidentPersistenceTest`: `numbersAreSequentialPerOrg` (OrgA 9, 10; OrgB starts at 1, OrgA next 11), `twentyParallelDeclaresGetConsecutiveDistinctNumbers` (DEC-048), `rolledBackTransactionDoesNotBurnANumber`, `staleVersionSaveIsConflict` (two loads, both change, second `save` throws `ConflictException`), `loadOfOtherOrgIsNotFound`, `requiredIndexesExist` (query `pg_indexes` for `(org_id,state)` and `(org_id,number)`; NFR-005).
- [ ] **Step 2: Run** - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): incident persistence and numbering`.

### Task 9: `IncidentAccess` and membership

Traces: FR-DEC-07, FR-ADM-04, FR-ADM-06, NFR-08; specs.md §3.2, §4 `IncidentAccess`/`IncidentMembershipService`, §7 members endpoints; test.md ACC-001..006, ACC-020, ACC-025..032, ACC-040, ACC-044, ACC-048, MEM-001..009, MEM-020..026, MEM-040..046, EVT-009, EVT-010, EVT-041.

**Files:**
- Create: `INC/api/{IncidentAccess,IncidentMembershipService,IncidentMemberView}.java`, `INC/api/events/{IncidentMemberAdded,IncidentMemberRemoved}.java`, `INC/internal/{IncidentAccessImpl,IncidentMembershipServiceImpl}.java`, `INC/internal/web/IncidentMemberController.java`
- Test: `INC_T/IncidentAccessTest.java` (decision table, stubs only), `INC_T/IncidentMembershipApiTest.java`

**Interfaces:**
- Consumes: `IncidentStore`, `IncidentMemberRepository`, `AuditRecorder`, `AccessPolicy.roleOf`, `Directory.user`.
- Produces:
  - `IncidentAccess { boolean canView(IncidentId, UserId); boolean canEdit(IncidentId, UserId); void requireView(IncidentId); void requireEdit(IncidentId); }` (`requireView` throws the shared "Incident not found" `NotFoundException`; `requireEdit` throws `ForbiddenException` when viewable but not editable)
  - `IncidentMembershipService { void addMember(IncidentId, UserId, MemberSource); void removeMember(IncidentId, UserId); List<IncidentMemberView> members(IncidentId); }`; `record IncidentMemberView(UserId userId, MemberSource source, String reason, Actor addedBy, Instant addedAt)`
  - Events `IncidentMemberAdded(…, UserId userId, MemberSource source, String reason)` and `IncidentMemberRemoved(…, UserId userId, MemberSource source)`.
  - REST `GET /incidents/{id}/members` (View), `POST /incidents/{id}/members` `{userId}` (Edit, source `INVITED`), `DELETE /incidents/{id}/members/{userId}` (Edit).
- Rules: STANDARD `canView` = any org user; RESTRICTED = members only (Admins are not implicit members); `canEdit` = `canView` and (role ADMIN/RESPONDER or member with source `PAGED`); other-org users get false. `addMember(..., BREAK_GLASS)` is a `ValidationException`. Adding an existing member is a no-op (no row, no event) except that `PAGED` upgrades an `INVITED`/`ROLE_ASSIGNED` row to `PAGED` so FR-ADM-06 holds (MEM-041, §7 #1). Removing the last member of a RESTRICTED incident is `ConflictException`.

- [ ] **Step 1: Write the failing tests.** `IncidentAccessTest`: `standardCanViewForEveryRole` (ACC-001), `standardCanEditTruthTable` (ACC-002: Admin true, Responder true, Viewer false, PAGED Viewer true, PAGED provisional true), `restrictedDecisionTable` (ACC-003: members view true; edit true for `respA`, `pagedV`, break-glass `adminA`; false for `viewA`, `roleV`; `admin2A` false/false), `requireViewIsNotFoundAndRequireEditIsForbidden` (ACC-004), `otherOrgUserSeesNothing` (ACC-032). `IncidentMembershipApiTest`: `membersListed` (MEM-001), `inviteAddsInvitedMemberAndPublishesEvent` (MEM-002: `IncidentMemberAdded{userId:resp2A, source:INVITED, reason:null}`, one audit, `resp2A` can GET), `peopleAddsPagedAndRoleAssigned` (MEM-003/004), `removeMemberThenImmediately404` (MEM-005, ACC-031), `lastRestrictedMemberRemovalIs409` (MEM-020; standard incident allowed, MEM-008), `invitingByViewerIs403AndByNonMemberIs404` (MEM-021), `invitingForeignUserIs400` (MEM-022), `removingNonMemberIs404` (MEM-023), `breakGlassSourceViaAddMemberRejected` (MEM-025), `invitedViewerLaterPagedGainsEditRights` (MEM-041), `concurrentAddOfSameUserYieldsOneRowOneEvent` (MEM-042), `removedPagedMemberLosesEdit` (MEM-009), `hiddenIncident404OnMembersEndpoint` (MEM-026) and `hiddenAndNonexistentBodiesIdentical` (ACC-040: same `code`, `message`, `details`).
- [ ] **Step 2: Run** `-Dtest=IncidentAccessTest,IncidentMembershipApiTest` - Expected: FAIL.
- [ ] **Step 3: Implement** both services and the controller. Pin Review Focus #4 (last restricted member) and #1 (404 body).
- [ ] **Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): incident access and membership`.

### Task 10: Declaration

Traces: FR-DEC-01, FR-DEC-04 (payload), FR-DEC-07; specs.md §3.1, §3.6 first row, §4 `IncidentDeclarationService`, §5 `IncidentDeclared`, §7 `POST /incidents`, §12 Decl-1..5; test.md DEC-001..013, DEC-020..038, DEC-040..054 (except DEC-009), EVT-001, EVT-040.

**Files:**
- Create: `INC/api/{IncidentDeclarationService,DeclareIncident,IncidentView,KeyTimestamps,IncidentLink,LinkKind}.java`, `INC/api/events/IncidentDeclared.java`, `INC/internal/{IncidentDeclarationServiceImpl,IncidentViewMapper}.java`, `INC/internal/web/{IncidentController,DeclareRequest}.java`
- Test: `INC_T/IncidentDeclarationApiTest.java`

**Interfaces:**
- Consumes: `IncidentNumbers`, `IncidentStore`, `SeverityService`, `IncidentTypeService`, `ServiceCatalog.findAll`, `Directory.user`, `IncidentMembershipService`, `AuditRecorder`.
- Produces:
  - `record DeclareIncident(String title, SeverityId severityId, IncidentTypeId typeId, Set<ServiceId> affectedServiceIds, Visibility visibility, Instant detectedAt, String impactSummary, UserId declaredBy, DeclarationSource source)`
  - `IncidentDeclarationService { IncidentView declare(DeclareIncident cmd); }` (`findSimilarOpen` is added in Task 21)
  - `record KeyTimestamps(Instant detectedAt, Instant declaredAt, Instant mitigatedAt, Instant resolvedAt, Instant closedAt)`; `enum LinkKind { CHAT_CHANNEL, VIDEO_BRIDGE }`; `record IncidentLink(LinkKind kind, URI url, String label)`
  - `record IncidentView(IncidentId id, OrgId orgId, Long number, String title, IncidentTypeId typeId, SeverityId severityId, IncidentState state, Visibility visibility, Set<ServiceId> affectedServiceIds, UserId declaredBy, DeclarationSource declarationSource, TriageOrigin triageOrigin, UserId reportedBy, String reportText, DeclineReason declineReason, IncidentId mergedIntoId, boolean falseAlarm, boolean closedWithoutPir, int reopenCount, KeyTimestamps timestamps, List<IncidentLink> externalLinks, long version, Instant createdAt, Instant updatedAt)`
  - `IncidentDeclared(…, long number, String title, SeverityId severityId, int severityRank, IncidentTypeId typeId, Visibility visibility, Set<ServiceId> affectedServiceIds, UserId declaredBy, DeclarationSource source, List<AlertId> alertIds, String impactSummary, Instant detectedAt, Instant declaredAt)` (`AlertId` record is created here in `api`, reused in Task 17)
  - REST `POST /incidents` (Admin/Responder, 201). `declare` validation order: role (403), title, severity, type, services, `detectedAt`. REST records `declarationSource=WEB`; Slack/API callers via `integrations` pass their own `source`.
- Rules: `visibility` = explicit value, else type default, else `STANDARD`; severity and type must be active and same org (400, also for unknown ids); `detectedAt` default = `declaredAt`, must not be after now; services deduplicated; declarer added as `DECLARER` member in the same transaction; response does not wait for any listener.

- [ ] **Step 1: Write the failing tests** `IncidentDeclarationApiTest`: `responderDeclaresWithTitleAndSeverityOnly` (DEC-001: last number 7 gives 8; `DECLARED`; `detectedAt=declaredAt=10:00Z`; `declarationSource=WEB`; `visibility=STANDARD`; services empty; `reopenCount=0`; `falseAlarm=false`; member `respA` `DECLARER`; exactly one `IncidentDeclared` with every §5 field; one `AuditEvent` CREATED), `adminDeclaresWithAllOptionalFields` (DEC-002: `detectedAt=09:40Z`, `declaredAt=10:00Z`), `securityTypeDefaultsToRestricted` (DEC-005: `admin2A` gets 404), `explicitStandardOverridesSecurityDefault` (DEC-049), `declaredEventCarriesRankAndEmptyAlertIds` (DEC-010: SEV3 gives rank 3), `slackDeclareUsesMappedUser` (DEC-008: `source=SLACK`), `viewerPagedAndProvisionalGet403` (DEC-020/021/022; no row, no number consumed, no events), `titleValidation` (DEC-023/024/025/040: missing, `""`, `"   "`, 201 chars all 400; 1 and 200 chars 201; `details` names `title`), `severityAndTypeValidation` (DEC-026..031, DEC-037: missing, archived `SEVX`, foreign, unknown, archived/foreign type, severity omitted despite type default all 400), `badServiceIds` (DEC-032: `svcGhost`, `svcB` 400 with ids in `details`), `futureDetectedAtIs400` (DEC-033; DEC-043 equal-to-now 201), `offsetDetectedAtStoredAsUtc` (DEC-044: `2026-12-03T15:20:00+05:30` gives `09:50:00Z`), `malformedBodyIs400WithoutInternals` (DEC-035), `foreignDeclaredByIs400` (DEC-036), `duplicateServicesStoredOnce` (DEC-046), `unicodeAndHtmlTitleStoredVerbatim` (DEC-041/042: 200 chars with surrogate pairs counted in code points, a UTF-16-unit count is the documented choice §7 #10), `doubleSubmitCreatesTwo` (DEC-050), `overSeatLimitResponderCanDeclare` (DEC-051), `declareReturnsFastWhenListenersSleep` (DEC-012/052: a test `@ApplicationModuleListener` for `IncidentDeclared` sleeps 10 s or throws; response in < 1 s, incident committed, publication stays incomplete; Review Focus #5), `numberingIsPerOrg` (DEC-003/004).
- [ ] **Step 2: Run** `-Dtest=IncidentDeclarationApiTest` - Expected: FAIL.
- [ ] **Step 3: Implement** service, mapper, controller (`DeclareRequest` is a record with `@NotNull`/size constraints; `OffsetDateTime` fields converted to `Instant`).
- [ ] **Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): declare incidents`.

### Task 11: Query, list and by-number

Traces: FR-DEC-04 (incident page data), NFR-05, NFR-08; specs.md §4 `IncidentQueryService`, §7 GET rows; test.md QRY-001..007, QRY-020..023, QRY-040..045, ACC-005, ACC-020..024, ACC-026, ACC-027, ACC-041, DEC-013.

**Files:**
- Create: `INC/api/{IncidentQueryService,IncidentSummary,IncidentFilter}.java`, `INC/internal/IncidentQueryServiceImpl.java`; extend `IncidentController`
- Test: `INC_T/IncidentQueryApiTest.java`

**Interfaces:**
- Produces: `IncidentQueryService { IncidentView get(IncidentId id); Optional<IncidentView> findByNumber(long number); Page<IncidentSummary> list(IncidentFilter f, PageRequest p); }` (`Page`/`PageRequest` are Spring Data's); `record IncidentFilter(IncidentState state, SeverityId severityId, IncidentTypeId typeId, ServiceId serviceId, String q)`; `record IncidentSummary(IncidentId id, Long number, String title, SeverityId severityId, IncidentState state, Visibility visibility, IncidentTypeId typeId, Set<ServiceId> affectedServiceIds, Instant declaredAt)`. REST `GET /incidents` (Viewer+), `GET /incidents/{id}`, `GET /incidents/by-number/{number}`.
- Rules: visibility is filtered in the query itself (restricted rows only for members) so `totalElements` and page counts never count hidden rows; `DETECTED` and `DECLINED` items are excluded from `/incidents` (they live in `/triage`, QRY-040); default sort active states first, then `declaredAt` desc, then id; default page size 50, max 200; `q` is a case-insensitive literal substring with `%`, `_`, `\` escaped; filters combine with AND; `by-number` is per org.

- [ ] **Step 1: Write the failing tests** `IncidentQueryApiTest`: `detailHasEveryViewField` (QRY-001, DEC-013: `externalLinks=[]`), `byNumberMatchesById` (QRY-002), `filtersCombineWithAnd` (QRY-003..006), `paginationIsStable` (QRY-007: 120 incidents give 50/50/20, no duplicates), `unknownNumber404AndBadNumber400` (QRY-020/021/045: `abc` 400; `0`, `-1` 404), `invalidFilterValueIs400` (QRY-022), `malformedUuid400UnknownUuid404` (QRY-023), `specialCharactersInQAreLiteral` (QRY-041: `%`, `_`, `' OR 1=1--`, regex chars; Review Focus #3), `pageBeyondLastIsEmpty` (QRY-043), `restrictedHiddenFromListSearchAndFilters` (ACC-021/023/024: `admin2A` totals exclude `I-res`), `paginationDoesNotLeak` (ACC-041: 3 restricted among 25, size 10, totals 22 for non-member), `memberViewerReadsRestricted` (ACC-005), `crossOrgByNumberReturnsOwnOrgOnly` (ACC-027), `crossOrgIdIs404` (ACC-026), `triageAndDeclinedExcludedFromList`.
- [ ] **Step 2: Run** `-Dtest=IncidentQueryApiTest` - Expected: FAIL. **Step 3: Implement** with a `JpaSpecificationExecutor` or a query with the member-exists predicate. **Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): incident queries`.

### Task 12: Lifecycle transitions (including re-open, false alarm) and PIR policy

Traces: FR-DOC-04; specs.md §3.6, §4 `transition`/`startReview`/`close`/`isPirRequired`, §5 `IncidentStateChanged`, §7 `POST /transitions`; decisions C3, C5, L1, L4; test.md LC-001..015, LC-020..048, REO-001..009, REO-020..045, CWP-004, CWP-008, TS-001, EVT-004, EVT-042.

**Files:**
- Create: `INC/api/{IncidentLifecycleService}.java` (first methods), `INC/api/events/IncidentStateChanged.java`, `INC/internal/{IncidentLifecycleServiceImpl,PirPolicy}.java`, `INC/internal/web/{IncidentTransitionController,TransitionRequest}.java`
- Test: `INC_T/IncidentLifecycleApiTest.java`, `INC_T/PirPolicyTest.java`

**Interfaces:**
- Consumes: `Incident` methods (Task 7), `IncidentAccess.requireEdit`, `SeverityRepository`.
- Produces:
  - `IncidentLifecycleService`: `IncidentView transition(IncidentId id, IncidentState to, String reason, boolean falseAlarm, long version)`, `boolean isPirRequired(IncidentId id)`, `IncidentView startReview(IncidentId id)`, `IncidentView close(IncidentId id)` (the last two are `pir`-only entry points, system actor; they also bypass `canEdit` but still enforce the state guard)
  - `PirPolicy.isRequired(Severity severity, boolean falseAlarm)`: severity current `pirRequired` and not a false alarm (L4); a `DETECTED` item with no severity is false (CWP-044)
  - `IncidentStateChanged(…, IncidentState from, IncidentState to, String reason, boolean reopened, SeverityId severityId, Visibility visibility, boolean falseAlarm, boolean pirRequired, boolean closedWithoutPir)`
  - REST `POST /incidents/{id}/transitions` `{to, reason?, falseAlarm?, version}`; `to = POST_INCIDENT_REVIEW`/`CLOSED`/`DETECTED`/`DECLINED` are 409; no REST route for `startReview`/`close` (LC-036).

- [ ] **Step 1: Write the failing tests.** `PirPolicyTest.pirRequiredTruthTable` (CWP-004: SEV1 not false alarm true; SEV1 false alarm false; SEV2 true; SEV3 false; SEV4 false). `IncidentLifecycleApiTest`: `declaredToInvestigatingPublishesEvent` (LC-001: `version` 1 to 2; `IncidentStateChanged{from:DECLARED, to:INVESTIGATING, reopened:false, severityId:SEV2, visibility:STANDARD, falseAlarm:false, pirRequired:true, closedWithoutPir:false}`; audit before/after), `forwardAndBackwardActiveMoves` (LC-002/003/004), `resolveSetsTimestampsViaApi` (LC-007/009), `adminAndPagedViewerCanTransition` (LC-010/011), `pirStartsAndClosesReview` (LC-012/013/014: `closedAt=15:00Z`), `everyOtherPairIs409` (LC-020: parameterised through REST over the 61 non-allowed pairs; state and `version` unchanged, no events), `sameStateIs409` (LC-021), `restRejectsReviewAndClosed` (LC-022/023/028), `terminalStatesReject` (LC-026/027), `startReviewAndCloseGuards` (LC-029/030), `viewerIs403NonMemberAdminIs404` (LC-031/032/045), `staleOrMissingVersion` (LC-033 409, LC-034 400), `unknownTargetIs400` (LC-035), `startReviewCloseNotOnRest` (LC-036), `crossOrgIs404` (LC-037), `parallelTransitionsOneWins` (LC-040: exactly one `IncidentStateChanged`; Review Focus #2), `reasonOptionalOnNormalMoves` (LC-041), `reasonOver2000Is400` (LC-042; Review Focus #3), `transitionOnTriageItemIs409` (LC-044), `eventCarriesCurrentSeverityAndVisibility` (LC-046), `archivedSeverityDoesNotBlockResolve` (LC-048), `reopenFromResolvedViaApi` (REO-001..003, REO-005: three re-opens give `reopenCount=3`), `reopenFromReviewKeepsPirUntouched` (REO-004: no call to a `pir` stub), `falseAlarmFlow` (REO-007/008/009/041: event `falseAlarm`, `pirRequired:false` while flagged), `reopenAndFalseAlarmValidation` (REO-020..028, REO-040), `reviewReopenResolveAgainEmitsPirRequiredTrue` (REO-043), `reopenKeepsCorrectedTimestampsInAudit` (REO-042), `fullLifecycleTimestamps` (TS-001: 10:00, 10:20, 11:00, 12:00, 15:00).
- [ ] **Step 2: Run** `-Dtest=PirPolicyTest,IncidentLifecycleApiTest` - Expected: FAIL.
- [ ] **Step 3: Implement** the service (load, `requireEdit`, call aggregate, save, publish `IncidentStateChanged` and `AuditEvent` with before/after of state and timestamps) and controller. `startReview`/`close` run as `SystemActor("pir")`.
- [ ] **Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): lifecycle transitions and PIR policy`.

### Task 13: Close without PIR

Traces: decision C5, L4; specs.md §3.6, §4 `closeWithoutPir`, §7; test.md CWP-001..003, CWP-005..008, CWP-020..027, CWP-040..045, LC-9..11 (acceptance).

**Files:**
- Modify: `INC/api/IncidentLifecycleService.java` (add method), `INC/internal/IncidentLifecycleServiceImpl.java`; Create: `INC/internal/web/CloseWithoutPirRequest.java`; add the route to `IncidentTransitionController`
- Test: `INC_T/CloseWithoutPirApiTest.java`

**Interfaces:**
- Consumes: `PirPolicy`, `Incident.closeWithoutPir`.
- Produces: `IncidentView closeWithoutPir(IncidentId id, String note, long version)`; REST `POST /incidents/{id}/close-without-pir` `{note?, version}` (Edit). Emits `IncidentStateChanged{from:RESOLVED, to:CLOSED, pirRequired:false, closedWithoutPir:true}`. Uses the current severity definition at call time (CWP-042/045); a note longer than 2,000 is 400 (CWP-043).

- [ ] **Step 1: Write the failing tests**: `closesResolvedSev3WithoutPir` (CWP-001: `closedAt=13:00Z`, `closedWithoutPir=true`, event fields), `noteOptional` (CWP-002), `sev1FalseAlarmCloses` (CWP-003), `adminTogglesPirOnSev3ThenCloseIs409` (CWP-005/045), `adminTurnsPirOffForSev1ThenCloses` (CWP-006), `loweredSeverityAfterResolveAllowsClose` (CWP-007) and `raisedSeverityBlocksClose` (CWP-026), `pirRequiredIncidentIs409AndStaysResolved` (CWP-020; no events), `notResolvedIs409` (CWP-021), `inReviewNonRequiredIs409` (CWP-022), `alreadyClosedIs409` (CWP-023), `viewerIs403NonMemberIs404` (CWP-024), `staleVersionIs409` (CWP-025), `sev1ClosesOnlyThroughStartReviewThenClose` (CWP-027: `closedWithoutPir=false`), `startReviewAndCloseWithoutPirRaceHasOneWinner` (CWP-040; Review Focus #2), `closeAfterReviewReopenedResolveAllowed` (CWP-041), `archivedSeverityStillUsesItsPirFlag` (CWP-042), `pirRequiredFlagInResolvedEvent` (CWP-008).
- [ ] **Step 2: Run** `-Dtest=CloseWithoutPirApiTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): close without PIR`.

### Task 14: Details, severity, affected services, visibility and external links

Traces: FR-CTX-01 (services), FR-DEC-04 (links), FR-DEC-07, decisions B7, C6; specs.md §4, §5, §7; test.md UPD-001..010, UPD-020..031, UPD-040..051, LNK-001..010, EVT-005..008, EVT-040.

**Files:**
- Modify: `INC/api/IncidentLifecycleService.java` (add four methods); Create: `INC/api/IncidentLinkService.java`, `INC/api/events/{IncidentSeverityChanged,IncidentDetailsUpdated,AffectedServicesChanged,IncidentVisibilityChanged}.java`, `INC/internal/{IncidentLinkServiceImpl}.java`, `INC/internal/web/{IncidentEditController,EditRequests}.java`; modify `IncidentLifecycleServiceImpl`
- Test: `INC_T/IncidentEditApiTest.java`, `INC_T/IncidentLinkServiceTest.java`

**Interfaces:**
- Produces: `IncidentView updateDetails(IncidentId, String title, IncidentTypeId typeId, long version)` (null `typeId` clears, UPD-003); `IncidentView changeSeverity(IncidentId, SeverityId, String reason, long version)`; `IncidentView setAffectedServices(IncidentId, Set<ServiceId>, long version)`; `IncidentView setVisibility(IncidentId, Visibility, long version)`; `IncidentLinkService { void setLink(IncidentId, LinkKind, URI url, String label); void removeLink(IncidentId, LinkKind); }`; events `IncidentDetailsUpdated(…, String title, IncidentTypeId typeId)`, `IncidentSeverityChanged(…, SeverityId fromSeverityId, SeverityId toSeverityId, int fromRank, int toRank, String reason)`, `AffectedServicesChanged(…, Set<ServiceId> added, Set<ServiceId> removed, Set<ServiceId> current)`, `IncidentVisibilityChanged(…, Visibility from, Visibility to)`. REST `PATCH /incidents/{id}` `{title, typeId, version}`, `PUT .../severity` `{severityId, reason?, version}`, `PUT .../affected-services` `{serviceIds, version}`, `PUT .../visibility` `{visibility, version}`; no REST for links.
- Rules: title/severity/type/services are 409 on `CLOSED`/`DECLINED` (invariant 3); visibility and links stay changeable on terminal incidents (spec lists only the other fields, UPD-045, LNK-007); a write that changes nothing returns the view with no event and no audit (UPD-040..043/041); changing type does not re-derive visibility (UPD-044); the actor who restricts an incident is not auto-added (UPD-043, §7 #3; Review Focus #4); links are one per kind, replaced on set, scheme must be `http` or `https` (LNK-006); links need no `IncidentAccess` for `IntegrationActor`/`SystemActor` (LNK-009, §7 #20); no push event for links.

- [ ] **Step 1: Write the failing tests.** `IncidentEditApiTest`: `editTitle` (UPD-001: v5 to v6; `IncidentDetailsUpdated`; audit), `changeAndClearType` (UPD-002/003), `changeSeverityWithReason` (UPD-004: `fromRank:2, toRank:1`), `replaceAndAddServices` (UPD-005/006: `added`, `removed`, `current`; no page triggered, C6), `emptyServiceSet` (UPD-047), `standardToRestricted` (UPD-007: `viewA` then 404), `restrictedToStandardKeepsMembers` (UPD-008/051: everyone can GET; chat link unchanged), `severityChangeOnResolvedAllowed` (UPD-009), `pagedViewerEditsTitle` (UPD-010), `terminalIncidentsAre409` (UPD-020/021/022), `validation400` (UPD-023..026, UPD-031: blank/201-char title, archived or foreign type/severity/services, bad visibility), `viewerIs403NonMemberIs404OnEveryEndpoint` (UPD-027/028), `staleVersionOnEveryEndpoint` (UPD-029), `readOnlyBodyFieldsRejected` (UPD-030: `state`, `number`, `orgId`), `noOpWritesPublishNothing` (UPD-040..042), `restrictingAsNonMemberLocksActorOut` (UPD-043), `parallelDifferentFieldEditsOneWins` (UPD-046), `archivedServiceStillSetIsAccepted` (UPD-049, §7 #18), `visibilityOnClosedAllowed` (UPD-045). `IncidentLinkServiceTest`: `setChatAndVideo` (LNK-001/002), `setReplacesSameKind` (LNK-003), `removeAndRemoveAbsent` (LNK-004/005), `javascriptUrlRejected` (LNK-006), `closedIncidentAllowed` (LNK-007), `integrationActorCanLinkRestricted` (LNK-009), `noRestRoute` (LNK-008).
- [ ] **Step 2: Run** `-Dtest=IncidentEditApiTest,IncidentLinkServiceTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): edit details, severity, services, visibility and links`.

### Task 15: Key timestamp correction

Traces: FR-DOC-04, FR-DOC-03, NFR-07; specs.md §3.7, §4 `correctTimestamps`, §5 `KeyTimestampsCorrected`, §12 TS-1/TS-2; test.md TS-002..007, TS-020..028, TS-040..046, EVT-013.

**Files:**
- Modify: `INC/api/IncidentLifecycleService.java`, `IncidentLifecycleServiceImpl`; Create: `INC/api/events/KeyTimestampsCorrected.java`, `INC/internal/web/TimestampRequest.java`; extend `IncidentEditController`
- Test: `INC_T/KeyTimestampsApiTest.java`

**Interfaces:**
- Produces: `IncidentView correctTimestamps(IncidentId, KeyTimestamps corrected, long version)` where only non-null `detectedAt`/`mitigatedAt`/`resolvedAt` are applied and non-null `declaredAt`/`closedAt` are a `ValidationException`; `KeyTimestampsCorrected(…, String field, Instant oldValue, Instant newValue)` (one per changed field, not pushed). REST `PATCH /incidents/{id}/timestamps` `{detectedAt?, mitigatedAt?, resolvedAt?, reason?, version}` where `reason` (max 2,000) is stored only in the `AuditEvent` `after` payload (TS-046, §7 #12).
- Rules: invariant 4 (`detectedAt <= declaredAt <= mitigatedAt <= resolvedAt <= closedAt`, none after now; equal allowed); correcting a currently-null timestamp is 400 (TS-028); same value publishes nothing (TS-043); zone-less instants are 400 (TS-042); terminal incidents 409; a `DETECTED` item is 409 (TS-044 decision).

- [ ] **Step 1: Write the failing tests** `KeyTimestampsApiTest`: `correctDetectedAtEarlier` (TS-002: `10:00Z` to `09:30Z`; `KeyTimestampsCorrected{field:detectedAt, oldValue:10:00Z, newValue:09:30Z}`; audit holds old value), `correctMitigatedAtAndResolvedAt` (TS-003/004), `severalFieldsGiveOneEventEach` (TS-005), `notPushed` (TS-006 metadata), `pagedViewerCanCorrect` (TS-007), `mitigatedBeforeDeclaredIs400` (TS-020: 09:55 vs 10:00; no events), `detectedAfterDeclaredIs400` (TS-021), `resolvedBeforeMitigatedIs400` (TS-022), `futureValueIs400` (TS-023; TS-041 boundary now ok, +1 ms 400), `declaredAtAndClosedAtAreNotCorrectable` (TS-024), `terminalIs409` (TS-025), `accessRules` (TS-026), `staleVersion409` (TS-027), `nullTimestampCorrectionIs400` (TS-028), `equalityBoundariesAccepted` (TS-040), `offsetStoredAsUtcZoneLessRejected` (TS-042; Review Focus #3), `promotedAlertDetectedAtMovedLater` (TS-045; run after Task 19 data exists, else use a fixture), `reasonIsInAuditAfterOnly` (TS-046).
- [ ] **Step 2: Run** `-Dtest=KeyTimestampsApiTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): correct key timestamps`.

### Task 16: Break-glass join

Traces: decision B6, FR-DEC-07, NFR-07; specs.md §3.2 "Break-glass join", §4, §7, §12 Acc-3; test.md BG-001..006, BG-020..029, BG-040..044, UI-019 (data side), AUD-006.

**Files:**
- Modify: `INC/api/IncidentMembershipService.java`, `IncidentMembershipServiceImpl`; Create: `INC/internal/web/BreakGlassController.java`
- Test: `INC_T/BreakGlassApiTest.java`

**Interfaces:**
- Produces: `IncidentMemberView breakGlassJoin(long incidentNumber, String reason)`; REST `POST /incidents/by-number/{number}/break-glass` `{reason}` (Admin). `{number}` is numeric only (`INC-8` in the path is 400, BG-028). Publishes `IncidentMemberAdded{source:BREAK_GLASS, reason}` and an `AuditEvent` carrying the reason.
- Rules: only on `RESTRICTED` incidents of the caller's org and only for Admins; non-Admin, unknown number, standard incident, other org's number all return the identical `NotFoundException` (BG-023..027, BG-041); `reason` 10-500 chars after trim (400 otherwise, checked after the 404 conditions so it cannot leak existence); an Admin who is already a member gets the existing view with no new row or event (BG-040 decision); rejoin after removal works (BG-043); closed restricted incidents allowed (BG-005); the member list keeps the `BREAK_GLASS` mark after restricted to standard (BG-044).

- [ ] **Step 1: Write the failing tests** `BreakGlassApiTest`: `adminJoinsRestricted` (BG-001: reason "All members on leave; legal hold"; member `BREAK_GLASS`; audit with reason; event; then GET 200 and transition 200), `reasonBoundaries` (BG-002: exactly 10 and 500 chars 2xx), `memberListMarksBreakGlass` (BG-003), `worksWhenOnlyMemberDeactivated` (BG-004), `closedRestrictedAllowed` (BG-005), `apiEntryPoint` (BG-006), `noReasonIs400NotMember` (BG-020), `shortAndLongReason400` (BG-021: 9 and 501), `whitespaceReason400` (BG-022), `responderViewerUnknownNumberStandardAllReturnIdenticalNotFound` (BG-023..026, BG-041), `otherOrgAdminNeverJoinsOtherOrg` (BG-027), `prefixedNumberIs400` (BG-028), `nonAdminViaApiIsNotFound` (BG-029), `alreadyMemberIsNoOp` (BG-040), `twoAdminsAtOnce` (BG-042), `rejoinAfterRemoval` (BG-043), `afterRestrictedToStandardStillListed` (BG-044).
- [ ] **Step 2: Run** `-Dtest=BreakGlassApiTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): break-glass join for restricted incidents`.

### Task 17: Alert entity and ingest

Traces: FR-DEC-02, FR-CTX-03 (data), decisions C1, D4, D10; specs.md §3.5 ingest rules 1-3, §4 `TriageService.ingest`, `AlertQueryService`, §5 `TriageItemCreated`/`AlertStateChanged`/`AlertsLinked`; test.md ALR-001..008, ALR-020..025, ALR-040..052, EVT-002, EVT-012, EVT-040, NFR-007.

**Files:**
- Create: `INC/api/{AlertSource,AlertState,IngestAlert,AlertView,TriageService,AlertQueryService}.java` (`TriageService` gets `ingest` now; other methods in Tasks 18, 19), `INC/api/events/{TriageItemCreated,AlertStateChanged,AlertsLinked}.java`, `INC/internal/{Alert,AlertRepository,TriageServiceImpl,AlertQueryServiceImpl}.java`, `INC/internal/web/IncidentAlertController.java`, `V104__alert.sql` (index `(org_id, source, fingerprint)`)
- Modify: `INC/internal/domain/Incident.java` (add `Incident.detectedFromAlert(...)` factory)
- Test: `INC_T/AlertIngestTest.java`

**Interfaces:**
- Produces:
  - `enum AlertSource { GENERIC_WEBHOOK, GRAFANA, ALERTMANAGER, CLOUDWATCH, DATADOG, NEW_RELIC }` (all six accepted; gating by phase belongs to `integrations`, §7 #8); `enum AlertState { FIRING, RESOLVED }`
  - `record IngestAlert(AlertSource source, String fingerprint, String title, String description, AlertState state, URI sourceUrl, Map<String,String> labels, String payloadJson, Set<ServiceId> serviceIds, Instant firstSeenAt)`
  - `record AlertView(AlertId id, AlertSource source, String fingerprint, String title, AlertState state, URI sourceUrl, Map<String,String> labels, Set<ServiceId> serviceIds, IncidentId incidentId, Instant firstSeenAt, Instant lastSeenAt, Instant resolvedAt)`
  - `TriageService.ingest(IngestAlert cmd): AlertView`; `AlertQueryService.alertsFor(IncidentId): List<AlertView>`; REST `GET /incidents/{id}/alerts` (View).
  - `TriageItemCreated(…, String title, TriageOrigin triageOrigin, AlertId alertId, AlertSource source, UserId reportedBy, Set<ServiceId> serviceIds, Instant detectedAt)`; `AlertStateChanged(…, AlertId alertId, AlertState state, URI sourceUrl, Instant lastSeenAt)`; `AlertsLinked(…, List<AlertId> alertIds)`. Actor is the calling `IntegrationActor` from `RequestContext`.
- Algorithm (spec rules 1-3 plus concurrency): take `pg_advisory_xact_lock(hashtextextended(orgId || source || fingerprint, 0))` first, then (1) alert with same `(org, source, fingerprint)` whose incident is not `CLOSED`/`DECLINED` exists: update `state`, `lastSeenAt = max(old, new)`, clear `resolvedAt` on re-fire, set it on resolve, publish `AlertStateChanged` every time (literal rule 1, ALR-051); (2) else if firing: new `Alert` plus `DETECTED` item (`triageOrigin=ALERT`, title truncated to 200 chars, `detectedAt = min(firstSeenAt, now)`, services from the command), publish `TriageItemCreated`; (3) else ignore (no rows, no events). A triage item created by ingest has exactly one alert (§7 #5).

- [ ] **Step 1: Write the failing tests** `AlertIngestTest`: `newFiringAlertCreatesAlertAndTriageItem` (ALR-001: `fp-9`, GRAFANA, services `{svc1}`, `firstSeenAt 09:58Z`; one `Alert` FIRING, one `DETECTED` item, `number=null`, `severityId=null`, `detectedAt=09:58Z`, `TriageItemCreated{triageOrigin:ALERT, reportedBy:null}`), `repeatFiringUpdatesLastSeenOnly` (ALR-002: at 10:05, no new item, `AlertStateChanged`), `resolveKeepsItemDetected` (ALR-003), `repeatAfterPromotionOrInResolvedOrReview` (ALR-004/005), `allSixSourcesCreateItems` (ALR-006/007/022), `alertsForReturnsLinkedAlerts` (ALR-008), `resolvedUnknownFingerprintIgnored` (ALR-020; ALR-021 closed; no events), `hiddenIncidentAlerts404` (ALR-023), `missingFingerprintOrSourceIsValidationError` (ALR-024), `noRestWebhookHere` (ALR-025: `POST /api/v1/alerts` 404), `sameFingerprintAfterClosedOrDismissedCreatesNew` (ALR-040/041), `differentSourceOrOrgIsSeparate` (ALR-042/043), `emptyServicesAllowed` (ALR-044), `parallelIdenticalDeliveriesYieldOneAlertOneItem` (ALR-045; Review Focus #2), `resolvedBeforeFiringIsIgnoredThenFiringCreates` (ALR-046), `olderLastSeenNeverGoesBackwards` (ALR-047), `refireAfterResolveClearsResolvedAt` (ALR-048), `longTitleTruncatedTo200` (ALR-049), `futureFirstSeenClampedToNow` (ALR-050), `largePayloadAndUnicodeLabelsStored` (ALR-052), `alertStorm` (NFR-007: 1,000 repeats of one fingerprint plus 100 distinct give 101 items).
- [ ] **Step 2: Run** `-Dtest=AlertIngestTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): alert ingest and alert queries`.

### Task 18: Report a problem and the triage inbox

Traces: FR-DEC-02, decisions C1, C2; specs.md §3.5 triage rules, §4, §7 `/triage` rows; test.md TRI-001..009, TRI-020..027, TRI-040..046, EVT-002, ACC-028.

**Files:**
- Modify: `INC/api/TriageService.java`; Create: `INC/api/{ReportProblem,TriageItemView}.java`, `INC/internal/web/{TriageController,ReportRequest}.java`; extend `TriageServiceImpl`; add `Incident.report(...)` factory in `INC/internal/domain/Incident.java`
- Test: `INC_T/TriageInboxApiTest.java`

**Interfaces:**
- Produces: `record ReportProblem(String title, String text, Set<ServiceId> affectedServiceIds, Instant detectedAt, UserId reportedBy)`; `TriageItemView report(ReportProblem cmd)`; `Page<TriageItemView> listOpen(PageRequest p)`; `record TriageItemView(IncidentId id, String title, TriageOrigin triageOrigin, Set<ServiceId> affectedServiceIds, Instant detectedAt, UserId reportedBy, String reportText, List<AlertView> alerts, boolean allAlertsResolved, SeverityId suggestedSeverityId, long version)` (`suggestedSeverityId` stays null until Task 20). REST `POST /triage` (any org user, 201), `GET /triage` (Admin/Responder, paginated), `GET /triage/{id}`.
- Rules: `allAlertsResolved` = at least one alert and every alert `RESOLVED`; reports with no alerts are false (TRI-041 decision); inbox lists only `DETECTED` items ordered by `detectedAt` desc then id (stable across pages, TRI-046); `GET /triage/{id}` on a non-`DETECTED` item is 404 (TRI-027); `text:""` is stored as null; API keys and 401 are out of scope here (test.md §7 #4, #16): TRI-003 and TRI-026 are not implemented.

- [ ] **Step 1: Write the failing tests** `TriageInboxApiTest`: `viewerReportsAProblem` (TRI-001: `viewA` at 10:00; 201; `DETECTED`, `triageOrigin=REPORT`, `reportedBy=viewA`, `reportText=null`, `detectedAt=10:00Z`, `number=null`, `TriageItemCreated{triageOrigin:REPORT, reportedBy:viewA, alertId:null, source:null}`), `reportWithAllFields` (TRI-002: `detectedAt=09:30Z`), `anyRoleCanReport` (TRI-004), `inboxListsOpenItemsWithFlags` (TRI-005), `allAlertsResolvedKeepsItemOpen` (TRI-006: no `TriageItemDeclined`), `oneFiringAlertMeansFalse` (TRI-007), `detailWithAlerts` (TRI-008), `inboxPaginates` (TRI-009: 60 items give 25/25/10, no duplicates or gaps), `titleAndTextLimits` (TRI-020/021/022/040), `futureDetectedAt400` (TRI-023; TRI-044 three days back is 201), `badServices400` (TRI-024), `viewerCannotReadInbox403` (TRI-025), `detailOfDeclaredIncidentIs404` (TRI-027), `reportFieldsNullForAlertItems` (TRI-043), `inboxExcludesNonOpen` (TRI-042), `reportWithoutAlertsIsNotAllResolved` (TRI-041), `crossOrgTriage404` (ACC-028), `htmlInReportTextStoredVerbatim` (TRI-045).
- [ ] **Step 2: Run** `-Dtest=TriageInboxApiTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): report a problem and triage inbox`.

### Task 19: Promote, merge and dismiss

Traces: FR-DEC-02, decisions C1, C2, D4; specs.md §3.6 rows 4-5, §4, §5, §7; test.md PRO-001..009, PRO-020..027, PRO-040..043, MRG-001..005, MRG-020..026, MRG-040..042, DIS-001..003, DIS-020..024, DIS-040..043, ACC-028, EVT-003, EVT-011.

**Files:**
- Modify: `INC/api/TriageService.java`; Create: `INC/api/events/TriageItemDeclined.java`, `INC/internal/web/{PromoteRequest,MergeRequest,DismissRequest}.java`; extend `TriageServiceImpl`, `TriageController`, `INC/internal/domain/Incident.java` (`promote`, `decline`)
- Test: `INC_T/TriagePromoteMergeDismissApiTest.java`

**Interfaces:**
- Produces: `IncidentView promote(IncidentId triageId, SeverityId severityId, String title, IncidentTypeId typeId, Visibility visibility, Set<ServiceId> affectedServiceIds)`; `void merge(IncidentId triageId, IncidentId targetId)`; `void dismiss(IncidentId triageId, DeclineReason reason, String note)`; `TriageItemDeclined(…, DeclineReason reason, IncidentId mergedIntoId, List<AlertId> movedAlertIds)`. REST `POST /triage/{id}/promote` `{severityId, title?, typeId?, visibility?, serviceIds?}` (Admin/Responder), `POST /triage/{id}/merge` `{targetIncidentId}` (Admin/Responder and `canEdit` on target), `POST /triage/{id}/dismiss` `{reason, note?}`.
- Rules: promote publishes `IncidentDeclared` (not `IncidentStateChanged`) with `source = ALERT_TRIAGE` or `REPORT_TRIAGE`, `alertIds`, `detectedAt` = earliest linked alert `firstSeenAt` or the report's `detectedAt`; severity is always required in the request even when suggested (C4); a visibility and type default follow the Task 10 rule; supplied `serviceIds` replace the item's services (PRO-041 decision); promoter becomes a `DECLARER` member and gets the next number; promote works when all alerts are resolved. Merge: target must be active and viewable (hidden target is 404, inactive is 409, itself is 409); sets item `DECLINED/MERGED`, `mergedIntoId`, moves alerts, publishes `TriageItemDeclined` then `AlertsLinked{alertIds}` on the target. Dismiss: reason `FALSE_ALARM` or `NOT_AN_INCIDENT` only (`MERGED` is 400). Concurrent actions on one item use the item's `version`: one wins, the other 409.

- [ ] **Step 1: Write the failing tests** `TriagePromoteMergeDismissApiTest`: `promoteAlertItem` (PRO-001: `respA` at 10:00, `{severityId:SEV2}`; `DECLARED`, next number, `declaredAt=10:00Z`, `detectedAt=09:58Z`, `declarationSource=ALERT_TRIAGE`, `IncidentDeclared{source:ALERT_TRIAGE, alertIds:[a1]}`, audit), `promoteUsesEarliestAlertTime` (PRO-002: 09:50 beats 09:58, fixture with two alerts), `promoteReport` (PRO-003: `REPORT_TRIAGE`, `detectedAt=09:45Z`, `alertIds:[]`), `promoteWithOverrides` (PRO-004/007), `servicePickWhenNoneMatched` (PRO-005) and `declaredWithoutServices` (PRO-006), `promotedItemLeavesInboxAndListsAsIncident` (PRO-008), `promoteAllResolvedItem` (PRO-009), `missingSeverityIs400DespiteSuggestion` (PRO-020), `badSeverityOrOverrides400` (PRO-021/027), `viewerAndPagedViewerGet403` (PRO-022), `repromoteDeclinedOrActiveIs409` (PRO-023/024/026), `unknownOrForeignId404` (PRO-025), `parallelPromoteOneWinsOneIncidentDeclared` (PRO-040; Review Focus #2), `suppliedServicesReplaceExisting` (PRO-041), `titleOmittedKeepsAlertTitle` (PRO-042), `alertKeepsFiringAfterPromotion` (PRO-043), `mergeIntoActiveIncident` (MRG-001: item `DECLINED/MERGED`, `a1.incidentId=I-std`, `TriageItemDeclined{reason:MERGED, movedAlertIds:[a1]}`, `AlertsLinked`, `alertsFor(I-std)` includes `a1`), `mergeTargetsInEachActiveState` (MRG-002), `mergeReportMovesNothing` (MRG-003), `mergeIntoRestrictedAsMember` (MRG-004) and `nonMemberGets404` (MRG-021, MRG-042), `laterRepeatsGoToTarget` (MRG-005), `inactiveTargetIs409AndNothingMoves` (MRG-020/025), `mergeValidation` (MRG-022/023/024/026; PAGED Viewer 403, MRG-041), `mergeRacesTargetResolve` (MRG-040), `dismissFalseAlarm` (DIS-001: `TriageItemDeclined{reason:FALSE_ALARM, mergedIntoId:null, movedAlertIds:[]}`), `dismissNotAnIncidentWithoutNote` (DIS-002), `dismissAfterAllResolved` (DIS-003), `dismissValidation` (DIS-020..024; note over 2,000 is 400, DIS-043), `fingerprintAfterDismissCreatesNewItem` (DIS-040), `dismissRacesPromote` (DIS-042).
- [ ] **Step 2: Run** `-Dtest=TriagePromoteMergeDismissApiTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): promote, merge and dismiss triage items`.

### Task 20 [v1]: Alert severity mapping and suggested severity

Traces: decision C4, FR-ADM-01; specs.md §3.3a, §4 `AlertSeverityMappingService`, §6 seeding, §7; test.md MAP-001..011, MAP-020..024, MAP-040..043, SEED-003.

**Files:**
- Create: `INC/api/{AlertSeverityMapping,AlertSeverityMappingService}.java`, `INC/internal/{AlertSeverityMappingEntity,AlertSeverityMappingRepository,AlertSeverityMappingServiceImpl,SuggestedSeverityResolver}.java`, `INC/internal/web/AlertSeverityMappingController.java`, `V105__alert_severity_mapping.sql`
- Modify: `OrganisationSeeder` (seed mapping), `TriageServiceImpl` (fill `suggestedSeverityId`)
- Test: `INC_T/AlertSeverityMappingApiTest.java`, `INC_T/SuggestedSeverityResolverTest.java`

**Interfaces:**
- Produces: `record AlertSeverityMapping(String labelKey, List<Entry> entries)` with `record Entry(String labelValue, SeverityId severityId)`; `AlertSeverityMappingService { AlertSeverityMapping get(); AlertSeverityMapping update(AlertSeverityMapping m); }`; `SuggestedSeverityResolver.resolve(AlertSeverityMapping, Collection<AlertView>, Function<SeverityId, SeverityView>): SeverityId` (null when none). REST `GET /alert-severity-mapping` (Admin/Responder), `PUT` (Admin). `suggestedSeverityId` is always present (null when no match) in every build (MAP-043 decision).
- Rules: values compared case-insensitively after trim; each value at most once (400 on duplicates); entries to an archived severity are accepted on PUT but ignored when resolving (MAP-040/006); suggestion = lowest rank across linked alerts; reports get null; never applied without the request carrying a severity (PRO-020).

- [ ] **Step 1: Write the failing tests.** `SuggestedSeverityResolverTest`: `caseInsensitiveMatch` (MAP-003), `mostSevereWins` (MAP-004: `warning` and `high` give SEV2), `noMatchIsNull` (MAP-005), `archivedTargetIgnored` (MAP-006), `trimsLabelValue` (MAP-041), `reportsGetNull` (MAP-010). `AlertSeverityMappingApiTest`: `seededMapping` (MAP-001/SEED-003: `labelKey=severity`; `critical to SEV1`, `high to SEV2`, `warning to SEV3`, `info to SEV4` using the org's own ids), `triageItemSuggestsSev1` (MAP-002), `customLabelKey` (MAP-007: `priority`, `P1 to SEV1`), `adminUpdatesWithAudit` (MAP-008), `responderReads` (MAP-009), `responderWriteAndViewerRead403` (MAP-020), `duplicateValues400` (MAP-021), `foreignSeverity400` (MAP-022), `emptyLabelKey400` (MAP-024), `emptyEntriesGiveNoSuggestions` (MAP-042), `rankReorderChangesSuggestion` (MAP-011).
- [ ] **Step 2: Run** `-Dtest=AlertSeverityMappingApiTest,SuggestedSeverityResolverTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): alert severity mapping and suggested severity`.

### Task 21 [v1]: Duplicate detection

Traces: FR-DEC-05; specs.md §4 `findSimilarOpen`, §7 `GET /incidents/similar`, §8 `DuplicatePanel`; test.md DUP-001..008, ACC-022.

**Files:**
- Modify: `INC/api/IncidentDeclarationService.java`, `IncidentDeclarationServiceImpl`, `IncidentController`; Create: `INC/api/DuplicateCandidate.java`
- Test: `INC_T/DuplicateDetectionApiTest.java`

**Interfaces:**
- Produces: `List<DuplicateCandidate> findSimilarOpen(String title, Set<ServiceId> services)`; `record DuplicateCandidate(IncidentId id, long number, String title, IncidentState state, SeverityId severityId, Set<ServiceId> matchedServiceIds)`; REST `GET /incidents/similar?title=&serviceIds=` (Admin/Responder). The path is declared so it wins over `/incidents/{id}`.
- Rules (spec leaves the algorithm open, §7 #23): candidates are active incidents visible to the caller; a candidate matches when it shares a service with the query or at least half of the query's lowercase tokens of 3+ letters appear in its title; service names from `catalog` are not needed for the token rule and are used only to add the service-name tokens to the incident title side; at most 10 results, most recent first; no parameters returns an empty list. "Join instead" is navigation to the incident page only (no membership change).

- [ ] **Step 1: Write the failing tests** `DuplicateDetectionApiTest`: `similarTitleMatches` (DUP-001: "Checkout errors EU" vs `checkout errors`), `overlappingServiceMatches` (DUP-002), `onlyActiveIncidents` (DUP-003: `DETECTED`, `RESOLVED`, `CLOSED`, `DECLINED`, review excluded), `restrictedHiddenFromNonMembers` (DUP-004, ACC-022), `viewerIs403` (DUP-005), `crossOrgAbsent` (DUP-006), `noParametersIsEmpty` (DUP-007), `routeDoesNotCollideWithIdPath` (`/incidents/similar` is not parsed as an id).
- [ ] **Step 2: Run** `-Dtest=DuplicateDetectionApiTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): duplicate detection`.

### Task 22 [v1]: Bulk query for the reporting rebuild

Traces: decision H4; specs.md §4 `IncidentBulkQuery`; test.md BLK-001..006.

**Files:**
- Create: `INC/api/{IncidentBulkQuery,BulkPage,IncidentBulkView}.java`, `INC/internal/IncidentBulkQueryImpl.java`
- Test: `INC_T/IncidentBulkQueryTest.java`

**Interfaces:**
- Produces: `IncidentBulkQuery { BulkPage<IncidentBulkView> page(OrgId org, String cursor, int size); }`; `record BulkPage<T>(List<T> items, String nextCursor)`; `record IncidentBulkView(IncidentView view)` carrying `visibility`. Keyset order `(created_at, id)` with an opaque cursor; `size` 1-500 else `ValidationException` (§7 #29 decision). Rejects `UserActor` callers with `ForbiddenException`; no REST route.

- [ ] **Step 1: Write the failing tests**: `pagesThroughAllIncidentsIncludingRestricted` (BLK-001: 30 incidents, 3 restricted, `size=10`, each carries `visibility`), `stableWithConcurrentInserts` (BLK-002), `scopedToOrg` (BLK-003), `userActorIsForbidden` (BLK-004), `notExposedOverRest` (BLK-005), `sizeBoundaries` (BLK-006: 0 and 501 are 400, 1 and 500 fine).
- [ ] **Step 2: Run** `-Dtest=IncidentBulkQueryTest` - Expected: FAIL. **Step 3: Implement. Step 4: Run** - Expected: PASS.
- [ ] **Step 5: Commit** `feat(incident): bulk query for reporting`.

### Task 23: Audit visibility filter and cross-cutting contract tests

Traces: NFR-02, NFR-07, NFR-08, NFR-09 (clock), NFR-020; specs.md §4 SPIs implemented, §5, §10; test.md AUD-001..008, EVT-016..021, NFR-001..006, NFR-008..010, NFR-012..016, NFR-019, NFR-020.

**Files:**
- Create: `backend/firebreak-admin/src/main/java/com/firebreak/admin/api/spi/{AuditVisibilityFilter,AuditEntryRef,package-info}.java` (`@NamedInterface("spi")`), `INC/internal/IncidentAuditVisibilityFilter.java`
- Test: `INC_T/IncidentAuditVisibilityFilterTest.java`, `INC_T/EventContractTest.java`, `INC_T/IncidentArchitectureTest.java`, `INC_T/IncidentNfrTest.java`

**Interfaces:**
- Produces: `interface AuditVisibilityFilter { boolean visible(OrgId org, UserId viewer, AuditEntryRef ref); }`, `record AuditEntryRef(String entityType, UUID entityId)`; `IncidentAuditVisibilityFilter` (a `@Component` in `internal`): entries with `entityType = "Incident"` are visible when the incident is `STANDARD` (historical entries become visible after restricted to standard, §7 #25 decision) or the viewer is a member; every other entity type is visible.

- [ ] **Step 1: Write the failing tests.** `IncidentAuditVisibilityFilterTest`: `hiddenFromNonMemberAdmin` (AUD-004), `visibleToMemberAdmin` (AUD-005), `visibleAfterBreakGlass` (AUD-006), `afterRestrictedToStandardVisible` (AUD-007), `configEntriesVisibleToAllAdmins` (AUD-008). `EventContractTest`: `everySuccessfulWriteAuditsOnce` (AUD-001/EVT-016: parameterised over every service method listed in AUD-001; checks `orgId`, `actor`, `entityType`, `entityId`, `action`, before/after, `occurredAt`), `actorTypesAreCorrect` (AUD-002: user, mapped Slack user, `IntegrationActor` for ingest, `pir` system actor), `failedWritesAreNotAudited` (AUD-003/EVT-016), `envelopeRules` (EVT-017: incident events implement `IncidentEvent`, `timelineVisible()` true; config events implement `DomainEvent` only; unique `eventId`; `orgId` set), `rollbackDeliversNothing` (EVT-018), `failingListenerDoesNotBlockOthers` (EVT-021, NFR-014: stub `integrations` listener throws; the incident write is committed and a second listener still receives it), `eventsCarryIdsNotAggregates` (EVT-020: no `Incident` type in any event record component), `pushFlagsMatchSpec` (EVT-019: a constant table of event to push yes/no equals specs.md §5). `IncidentArchitectureTest` (ArchUnit): `noInstantNowInModule` (NFR-019, also `System.currentTimeMillis`, `LocalDateTime.now`), `onlyCommonAdminCatalogApiPackagesUsed` (NFR-020), `noSpringWebTypesInApi`. `IncidentNfrTest`: `authorizationMatrix` (NFR-008: every endpoint x Admin, Responder, Viewer, PAGED Viewer, provisional, non-member, other org matches §7 and §3.2; anonymous and API-key rows are skipped, test.md §7 #4/#16), `idorScan` (NFR-009: swapping any id across orgs returns or changes nothing), `massAssignment` (NFR-012: extra fields on every write body are 400), `errorHygiene` (NFR-013), `injectionAttemptsInQAndTitles` (NFR-010), `declareLatency` (NFR-002: p95 < 1 s over 200 declares with sleeping listeners), `detailLatency` (NFR-001: p95 < 300 ms server time on seeded data), `paginatedEndpointsOnLargeData` (NFR-006: 10,000 incidents and 5,000 triage items, p95 < 300 ms per page), `retentionDefaultKeepsData` (NFR-016).
- [ ] **Step 2: Run** `-Dtest=IncidentAuditVisibilityFilterTest,EventContractTest,IncidentArchitectureTest,IncidentNfrTest` - Expected: FAIL.
- [ ] **Step 3: Implement** the SPI slice and filter; fix any gap the tests find in earlier tasks (each fix goes in the owning class, not a workaround here).
- [ ] **Step 4: Run** `backend\mvnw.cmd verify` - Expected: `BUILD SUCCESS`, `ModuleStructureTest` green.
- [ ] **Step 5: Commit** `test(incident): audit visibility filter and cross-cutting contract tests`.

### Task 24: Web foundation, incident list and declare dialog

Traces: FR-DEC-01, FR-DEC-03, NFR-09, NFR-10; specs.md §8 (`IncidentListPage`, `DeclareIncidentDialog`, `SeverityBadge`, `StateBadge`); test.md UI-001..010, UI-027.

**Files:**
- Modify: `frontend/apps/web/package.json` (add `vitest`, `jsdom`, `@testing-library/react`, `@testing-library/user-event`, script `test`), `frontend/apps/web/vite.config.ts` (test environment `jsdom`), `frontend/packages/shared/src/index.ts` (add `Visibility`, `DeclineReason`, `TriageOrigin`, `MemberSource`, `IncidentView`, `IncidentSummary`, `SeverityView`, `ApiError` types mirroring Tasks 4-10), `frontend/apps/web/src/areas.tsx` and `frontend/apps/web/src/routes.tsx` (replace area `incident` with routes `/incidents`, `/incidents/:incidentId` (index = Overview), `/triage`; index redirect to `incidents`; remove top-level nav items Context, Timeline, Actions per decision F6), `WEB/index.ts` (export `IncidentListPage`, `SeverityBadge`, `StateBadge`)
- Create: `WEB/api/client.ts`, `WEB/components/{SeverityBadge,StateBadge}.tsx`, `WEB/IncidentListPage.tsx`, `WEB/DeclareIncidentDialog.tsx`, tests beside each (`*.test.tsx`)

**Interfaces:**
- Produces: `client.ts` exports `api.get/post/put/patch/delete<T>(path, body?)` against `/api/v1` that throws `ApiRequestError {status, code, details}` and always sends `version` where the caller supplies it; `listIncidents(filter, page)`, `declareIncident(body)`, `listSeverities()`, `listIncidentTypes()`, `listServices()` (the last reads catalog and is typed loosely until catalog lands); `<SeverityBadge severityKey rank />`, `<StateBadge state />`.

- [ ] **Step 1: Write the failing tests**: `SeverityBadge/StateBadge render text and accessible name` (UI-027, lock icon has an accessible name), `IncidentListPage orders active first then recent and shows a lock for restricted rows` (UI-001), `IncidentListPage filters reflect in URL query` (UI-002), `DeclareIncidentDialog submit empty shows errors on title and severity only` (UI-004), `severity picker shows definition and examples on focus` (UI-005), `choosing a type pre-fills severity and turns Private on for Security, both stay editable` (UI-006), `optional fields are sent in the POST body` (UI-007), `declare dialog is completable by keyboard only with visible focus` (UI-008), `declare dialog has no horizontal overflow classes at 375px` (UI-009; use a layout assertion on the CSS container, a real viewport check is the Playwright follow-up).
- [ ] **Step 2: Run** `npm run test --workspace @firebreak/web` - Expected: FAIL.
- [ ] **Step 3: Implement** the client, components and routes. Live updates (UI-003) and the 30-second timing study (UI-010) need the `app` push relay and real users; leave them as documented manual checks in the PR.
- [ ] **Step 4: Run** `npm run test --workspace @firebreak/web && npm run build && npm run lint` from `frontend/` - Expected: all pass; `backend\mvnw.cmd verify` still green.
- [ ] **Step 5: Commit** `feat(web): incident list and declare dialog`.

### Task 25: Incident page shell, header, members, timestamps, break-glass and report dialogs

Traces: FR-DEC-04 (incident page), FR-DEC-07, FR-DOC-04, decisions B6, B7, C2, C3, C5, F6; specs.md §8; test.md UI-012..021, UI-028, UI-029.

**Files:**
- Create: `WEB/IncidentShell.tsx` (header plus tab layout with nested routes `/incidents/:incidentId`, `/context`, `/timeline`, `/actions`, `/pir`; other features register panels, here the other tabs render an outlet), `WEB/IncidentHeader.tsx`, `WEB/StatePicker.tsx`, `WEB/MembersDialog.tsx`, `WEB/BreakGlassDialog.tsx`, `WEB/KeyTimestampsCard.tsx`, `WEB/ReportProblemDialog.tsx`, matching `*.test.tsx`; modify `src/routes.tsx` (nested tab routes, `BreakGlassDialog` exposed to the admin area through `WEB/index.ts`)

**Interfaces:**
- Consumes: Task 24 client; `IncidentView`.
- Produces: `<IncidentShell />` route element; `StatePicker` offers only the 20 allowed REST transitions of Task 7 for the current state (re-open asks for a reason; "Resolved — false alarm" only under resolve); "Close without PIR" button visible exactly when state is `RESOLVED` and (`pirRequired` false for the severity or `falseAlarm`); 409 responses show a "changed by someone else, reload" message (UI-028 decision); a not-found incident renders the same page for hidden and unknown ids (UI-029).

- [ ] **Step 1: Write the failing tests**: `tab routes select the right tab and nav has no Context, Timeline or Actions item` (UI-012/013), `header shows INC-n, inline-editable title, SeverityBadge, lock and service chips` (UI-014), `StatePicker lists only allowed next states, asks reason on re-open, offers false alarm only for resolve` (UI-015), `Close without PIR shown for RESOLVED SEV3, hidden for SEV1, shown for SEV1 false alarm` (UI-016), `after restricted to standard a note says the Slack channel stays private` (UI-017), `MembersDialog lists, invites, removes and marks break-glass members` (UI-018), `BreakGlassDialog accepts INC-n, strips the prefix, requires 10-500 char reason, warns about audit` (UI-019), `KeyTimestampsCard shows five timestamps and surfaces the 400 message when mitigated is set before declared` (UI-020), `ReportProblemDialog creates a triage item and shows confirmation for a Viewer` (UI-021), `stale version shows conflict message` (UI-028), `hidden incident renders the not-found page identical to unknown id` (UI-029).
- [ ] **Step 2: Run** `npm run test --workspace @firebreak/web` - Expected: FAIL. **Step 3: Implement. Step 4: Run** the same command plus `npm run build && npm run lint` - Expected: pass.
- [ ] **Step 5: Commit** `feat(web): incident page shell, header and dialogs`.

### Task 26: Triage inbox and config settings

Traces: FR-DEC-02, FR-ADM-01, decisions C1, C4, C5, D4, FR-DEC-05 (v1 panel); specs.md §8; test.md UI-011, UI-022..026, UI-030, NFR-017, NFR-018.

**Files:**
- Create: `WEB/TriageInboxPage.tsx`, `WEB/PromoteDialog.tsx`, `WEB/MergeDialog.tsx`, `WEB/DismissDialog.tsx`, `WEB/settings/{SeveritySettings,IncidentTypeSettings,AlertSeverityMappingSettings}.tsx`, `WEB/DuplicatePanel.tsx` (v1), matching `*.test.tsx`; modify `WEB/DeclareIncidentDialog.tsx` (mount `DuplicatePanel`), `WEB/index.ts` (export the three settings components for the admin area)

**Interfaces:**
- Consumes: Task 24 client, Tasks 17-21 endpoints.
- Produces: `/triage` route; settings components exported for the admin area (which routes to them; the admin area itself is not part of this plan).

- [ ] **Step 1: Write the failing tests**: `inbox shows origin, alert state, source link and an "all alerts resolved" badge with a Dismiss hint` (UI-022), `Promote dialog prefills the suggested severity marked "suggested" and declares nothing until click` (UI-023), `service picker is shown and highlighted for items without services and promotion is still possible` (UI-024), `Merge searches incidents and Dismiss requires a reason, both remove the item` (UI-025), `settings are editable by Admin including the "needs a PIR" switch and read-only otherwise` (UI-026), `DuplicatePanel lists similar active incidents with Join instead` (UI-011), `triage inbox, promote dialog and settings have no axe serious or critical violations` (UI-030, NFR-017, using `vitest-axe` or `jest-axe`).
- [ ] **Step 2: Run** `npm run test --workspace @firebreak/web` - Expected: FAIL. **Step 3: Implement. Step 4: Run** the tests, `npm run build`, `npm run lint`, then the full backend gate `backend\mvnw.cmd verify` - Expected: all green.
- [ ] **Step 5: Commit** `feat(web): triage inbox and incident settings`.

---

## Self-review notes

- **Spec coverage:** every specs.md §12 acceptance criterion maps to a task: Decl-1..5 Task 10; LC-1..12 Tasks 7, 12, 13, 8 (seed in 6); Tri-1..10 Tasks 17-20; Acc-1..5 Tasks 9, 11, 16, 14, 23 (Acc-5 is each module's own test, only this module's half is here); Cfg-1..3 Tasks 4-6; TS-1/2 Task 15; Page-1 Tasks 24-25. Requirements: FR-DEC-01..07, FR-ADM-01/04/06, FR-CTX-01/03 data, FR-DOC-04, NFR-01..11.
- **Not covered, by design:** Playwright E2E and real-viewport/timing checks (UI-003, UI-010, NFR-003 push latency, ACC-043 push filtering), because the `app` push relay, auth and API-key identity do not exist yet. They are test.md cases to schedule when `app` lands.
