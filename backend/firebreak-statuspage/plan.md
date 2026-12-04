# firebreak-statuspage MVP Backend Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the MVP backend of `firebreak-statuspage`: one status page per org, components mapped to services with manual and suggested state, public incident updates published from an incident, a static snapshot pipeline, and double opt-in email subscribers.

**Architecture:** Domain and services live in `com.firebreak.statuspage.internal`; only interfaces, ids, views, events and SPIs are in `com.firebreak.statuspage.api` (`api.events`, `api.spi`). Everything the module needs from `admin`, `catalog`, `incident` and `comms` is reached through small ports declared in `internal.port`, because those modules are still empty scaffolds (see Current status); tests use fakes, and real adapters are wired when those `api` packages exist. Persistence is behind repository interfaces with in-memory implementations (no database in the repo yet). The public site is static JSON/HTML pushed to `StaticSiteStore`, never read from the app.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0 (`@ApplicationModuleListener`, event registry, `Scenario`), JUnit 5 + AssertJ, `java.time.Clock` injected everywhere, SHA-256 / HMAC-SHA-256 from the JDK. Maven wrapper at `backend/mvnw`.

**Spec:** `backend/firebreak-statuspage/specs.md` (module spec), `backend/firebreak-statuspage/test.md` (case IDs `TC-SP-*`), `requirement.md` v0.3 (FR-COM-04/04a/04b, FR-COM-03/07/08, FR-DEC-07, NFR-06/08a/10/11), `docs/open-questions.md` (A5, E3, E6-E9), `backend/firebreak-common/specs.md` (§3 contracts).

## Global Constraints

- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0; package root `com.firebreak.statuspage`.
- Only `com.firebreak.statuspage.api` (+ `api.events`, `api.spi`) is public; everything else is `internal`. The module root package holds only `package-info.java` (enforced by `ModuleStructureTest`).
- Dependencies: Maven dependency on `firebreak-common` only for now (scaffold design). Spec §9 allows admin, catalog, incident, comms later; never `integrations`, never `pir` -> `statuspage`.
- One status page per org on every plan (A5). Slug unique, 3-40 chars `[a-z0-9-]`.
- Default `severityStateMapping`: rank 1 -> `MAJOR_OUTAGE`, rank 2 -> `PARTIAL_OUTAGE`, rank >= 3 -> `DEGRADED_PERFORMANCE`. Overall status order `MAJOR_OUTAGE > PARTIAL_OUTAGE > DEGRADED_PERFORMANCE > UNDER_MAINTENANCE > OPERATIONAL`.
- Suggested state is computed on read, never persisted, never auto-applied.
- Public update body 1-5,000 chars (code points, G-41); published updates immutable (E7): PATCH/DELETE -> 409.
- Public incident created only by the first published update; at most one per (page, incident); >= 1 component; never exposes internal title, `IncidentId`, severity or responders.
- Confirm token valid 7 days; tokens random 256-bit, stored only as SHA-256 hashes. Unsubscribe deletes the subscriber row and keeps only a `SuppressionEntry` (HMAC-SHA-256 of the normalised address). `EXPIRED` rows deleted 30 days after token expiry. 3 soft bounces in a row unsubscribe.
- Publish upload order: detail files -> history -> `data/summary.json` -> `index.html`, then purge. Coalesce window 2 s; retry backoff 2 s -> 5 min cap; `StatusPageSnapshotFailed` after 3 failures; fallback notification after 2 min.
- Cache-Control: `assets/*` `max-age=31536000, immutable`; `index.html` `max-age=60, stale-if-error=604800`; `data/summary.json` and `data/incidents/*` `max-age=30, stale-while-revalidate=30, stale-if-error=604800`; `data/history/*` `max-age=300`.
- Public API endpoints always answer 202 for sign-up (no enumeration); rate-limited -> 429; unknown siteKey -> 404 (assumptions G-01, G-02, G-20).
- Every write emits an `AuditEvent` with addresses masked (`j***@example.com`). No `System.currentTimeMillis`/`Instant.now()` in logic: use injected `Clock`.
- v1 scope is excluded (custom domain, branding, maintenance, RSS/webhook/SMS, approval/bypass, edge queue, `PublicUpdateBulkQuery`, `StatusSmsSender`, `StatusWebhookSender`, `SignupQueue`). Frontend (`apps/status-page`, `features/statuspage`) is a separate plan.

## Review Focus

- Restricted incident (`INC-R`) referenced by a non-member in suggestions, component list, draft routes: must be hidden, 404 not 403 (SEC-021, G-09).
- Hostile content (`<script>`, `javascript:` links, `onerror`) in update body, component name/description, page name: must be sanitised/escaped in every snapshot file (SEC-004, SEC-005).
- Double submit / concurrency: double-click publish, two drafts published as first update, concurrent same-address sign-up, concurrent slug claim: exactly one public incident / subscriber / slug owner (PUB-040, PUB-041, SUB-047, PAGE-041).
- Redelivered or out-of-order consumed events and repeated delivery feedback: no duplicate state, no exception (EVT-028, EVT-029, FDBK-020, COMP-044).
- Snapshot failure paths: failed upload must leave the previous snapshot live and never publish a summary that points at a missing file; notifications must not block on a failing store (SNAP-023, SNAP-024, SNAP-026).

---

## Current status

**Exists (from the scaffold plan, implemented):**
- [x] `backend/firebreak-statuspage/pom.xml` (parent `firebreak-parent`; deps `firebreak-common`, `spring-modulith-api`).
- [x] `com.firebreak.statuspage` (`@ApplicationModule(displayName = "Status Page")`), `api` and `internal` `package-info.java` only.
- [x] Module registered in `backend/pom.xml` and wired into `firebreak-app`; `ModuleStructureTest`, `HealthEndpointTest` in `firebreak-app`.
- [x] `firebreak-common` has only `DomainEvent { Instant occurredAt(); }`.
- [x] `specs.md` and `test.md` committed (git log: `a1b22c4`, `7c3a425`).

**Missing (this plan):** everything else. No domain, services, events, SPIs, snapshot pipeline, subscribers, REST, tests in this module. No `src/test` exists. Also absent project-wide: `IncidentEvent`, `Actor`, `AuditEvent`, `ApiError`, ids (`OrgId`, `IncidentId`, `ServiceId`, `UserId`, `TemplateId`) and exceptions in `common`; no web, persistence or Flyway; `admin`, `catalog`, `incident`, `comms` modules have empty `api` packages and are not Maven dependencies of this module.

**Decision recorded here:** consumed/consuming contracts that belong to other modules are modelled as internal ports with fakes (Task 0 lists them). Task 0 adds the minimum shared types to `firebreak-common`, which needs the common owner's sign-off; if rejected, declare the same types in `statuspage.api` and move them later.

---

### Task 0: Module prerequisites (shared types, ports, test dependencies)

Traces: common §3.3, §3.8; specs §5, §9; test.md §1.5-1.6, EVT-014.

**Files:**
- Modify: `backend/firebreak-statuspage/pom.xml` (add `spring-boot-starter-test`, `spring-modulith-starter-test` test scope; `spring-context` and `spring-modulith-events-api`; `spring-web` for Task 14)
- Create in `backend/firebreak-common/src/main/java/com/firebreak/common/`: `IncidentEvent.java`, `Actor.java`, `AuditEvent.java`, `OrgId.java`, `UserId.java`, `IncidentId.java`, `ServiceId.java`, `TemplateId.java`, `exception/{ValidationException,ForbiddenException,NotFoundException,ConflictException}.java`
- Create in `internal/port/`: `OrgAccessPort`, `IncidentPort`, `CatalogPort`, `TemplatePort`
- Create in `src/test/java/com/firebreak/statuspage/support/`: `Fixtures.java`, `FakeIncidentPort`, `FakeOrgAccessPort`, `FakeCatalogPort`, `FakeTemplatePort`, `FakeStaticSiteStore`, `FakeSiteHosting`, `FakeStatusEmailSender`, `MutableClock`

**Interfaces (produces):**
- `record OrgId(UUID value)`, `UserId`, `IncidentId`, `ServiceId`, `TemplateId` likewise.
- `interface IncidentEvent extends DomainEvent { IncidentId incidentId(); default boolean timelineVisible() { return true; } }`
- `record Actor(UserId userId, Role role)`; `enum Role { ADMIN, RESPONDER, VIEWER, SYSTEM }` (SYSTEM for jobs and public sign-up).
- `record AuditEvent(OrgId orgId, Actor actor, String entityType, String entityId, String action, Map<String,String> before, Map<String,String> after, Instant occurredAt) implements DomainEvent`
- `interface OrgAccessPort { Role roleOf(OrgId org, UserId user); }`
- `interface IncidentPort { List<OpenIncident> openIncidentsForServices(OrgId org, Set<ServiceId> services); boolean canView(UserId u, IncidentId i); boolean canEdit(UserId u, IncidentId i); Optional<IncidentSummary> find(IncidentId i); }` with `OpenIncident(IncidentId id, int severityRank, Set<ServiceId> services)` (open = Declared..Identified).
- `interface CatalogPort { boolean serviceExists(OrgId org, ServiceId id); }`
- `interface TemplatePort { Optional<String> externalBody(OrgId org, TemplateId id, PublicStatus status); }` (empty for unknown, other-org or non-external template).
- `FakeStaticSiteStore` records `put/delete/purge` calls in order and has `failNextPuts(int n)`; `FakeStatusEmailSender` has an outbox and a fail switch; `MutableClock` starts at `2026-12-03T10:00:00Z` and `advance(Duration)`.

- [ ] **Step 1: Write the failing test** `src/test/java/com/firebreak/statuspage/ModuleBoundaryTest.java::statuspageDependsOnlyOnAllowedModules` (TC-SP-EVT-014): `ApplicationModules.of(FirebreakApplication.class)`... the module cannot see the app class, so instead assert via ArchUnit/`ApplicationModules.of("com.firebreak")`'s module `statuspage` direct dependencies `isSubsetOf(common, admin, catalog, incident, comms)` and `doesNotContain(integrations, pir)`.
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage -am test -Dtest=ModuleBoundaryTest` (from `backend/`). Expected: FAIL (no test dependencies / no test class compiled).
- [ ] **Step 3: Implement** the pom changes, common types, ports and support fakes above. Fakes are plain classes with public fields; no Mockito.
- [ ] **Step 4: Run** the same command; then `backend/mvnw verify`. Expected: PASS, `ModuleStructureTest` still green.
- [ ] **Step 5: Commit** `git add backend && git commit -m "feat(statuspage): shared types, ports and test fakes"` (common additions may be a separate commit for the common owner).

---

### Task 1: Domain vocabulary and overall status

Traces: specs §3.1 (ids, `ComponentState`), overall status rule; STATE-006, STATE-007, STATE-008, STATE-009, STATE-041.

**Files:**
- Create in `api/`: `StatusPageId`, `ComponentId`, `PublicIncidentId`, `PublicUpdateId`, `SubscriberId` (records wrapping `UUID`), `ComponentState`, `PublicStatus` (`INVESTIGATING, IDENTIFIED, MITIGATED, RESOLVED`), `PublicUpdateState` (`DRAFT, PENDING_APPROVAL, PUBLISHED, DISCARDED`; `PENDING_APPROVAL` defined now, used in v1), `Page<T>`, `Cursor`
- Create: `internal/domain/OverallStatus.java`
- Test: `src/test/java/com/firebreak/statuspage/internal/domain/OverallStatusTest.java`

**Interfaces:**
- Produces: `static ComponentState OverallStatus.of(Collection<ComponentState> states)`; empty collection -> `OPERATIONAL`.

- [ ] **Step 1: Write failing tests**: `outageBeatsMaintenance` (`[UNDER_MAINTENANCE, PARTIAL_OUTAGE]` -> `PARTIAL_OUTAGE`, STATE-008); `maintenanceBeatsOperational` (`[OPERATIONAL, UNDER_MAINTENANCE]` -> `UNDER_MAINTENANCE`, STATE-009); `worstWinsAcrossAllFive` (parameterised over the order in specs §3.1, STATE-007); `emptyPageIsOperational` (STATE-041).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest=OverallStatusTest`. Expected: FAIL (class missing).
- [ ] **Step 3: Implement** `OverallStatus.of` using an explicit rank map, not enum ordinal.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): ids, enums and overall status`.

---

### Task 2: StatusPageService (page lifecycle and settings)

Traces: FR-COM-04, A5, §11.1; specs §3.1 StatusPage, §4.1 `StatusPageService`; PAGE-001..014, 020-033, 040-047; AC1 (Free/Paid 409); G-03/G-04/G-05.

**Files:**
- Create in `api/`: `StatusPageService`, `StatusPageView`, `StatusPageSettings`, `SeverityStateMapping`, `api/spi/SiteHosting` (MVP methods `bindSubdomain`, `unbind`), `api/spi/SiteKey`
- Create in `internal/`: `StatusPage` (entity), `StatusPageRepository` + `InMemoryStatusPageRepository`, `DefaultStatusPageService`, `SlugPolicy`, `internal/event/SnapshotRequested` (internal record `(StatusPageId pageId)`)
- Test: `internal/StatusPageServiceTest.java`, `internal/SlugPolicyTest.java`

**Interfaces:**
- Produces (signatures from specs §4.1): `StatusPageView create(Actor, OrgId, String name, String slug)`; `StatusPageView update(Actor, StatusPageId, StatusPageSettings)`; `Optional<StatusPageView> findForOrg(OrgId)`; `void republish(Actor, StatusPageId)`. `StatusPageView(id, orgId, name, subdomainSlug, siteKey, severityStateMapping, lastPublishedVersion, lastPublishStatus)`. `Actor` first param is an addition to the spec's brief signatures so RBAC and audit work; callers pass it from `RequestContext` later.
- Consumes: `OrgAccessPort`, `SiteHosting`, `ApplicationEventPublisher`, `Clock`.

- [ ] **Step 1: Write failing tests** (`SlugPolicyTest`): accepts `abc`, 40-char slug, `a-1` (PAGE-008/009/010); rejects `ab`, 41 chars, `Acme`, `acme_status` (PAGE-022..025). Record leading/trailing hyphen (`-abc`, `abc-`) as rejected (PAGE-042, G-03) and reserved labels `www`, `api` rejected. `StatusPageServiceTest`: `adminCreatesPageOnFree` (page has non-empty opaque `siteKey`; `FakeSiteHosting.bound == {siteKey: "acme-status"}`; one `AuditEvent` action `CREATED`; one `SnapshotRequested`) (PAGE-001); `secondCreateIsConflict` (same org -> `ConflictException`) (PAGE-020/021); `slugTakenByOtherOrgIsConflict` (PAGE-026); `concurrentSlugClaimHasOneWinner` (two threads, one `ConflictException`) (PAGE-041); `responderCannotCreateOrPatch` -> `ForbiddenException` (PAGE-028); `missingNameIsValidation` (PAGE-030); `rename` updates name, audit `UPDATED` with before/after, `SnapshotRequested` (PAGE-005); `slugChangeKeepsSiteKeyAndUnbindsOldHost` (PAGE-006, 043, 044); `mappingWithUnknownStateRejected` (PAGE-033); `mappingMissingRankFallsBackToDefault` (PAGE-045/046, G-05); `noOpPatchEmitsNothing` (PAGE-047); `findForOrgEmptyWhenNone` (PAGE-004/013); `crossOrgPageIdIsNotFound` (PAGE-032); `viewerCannotRepublish` (PAGE-029); `adminRepublishRecordsFullRepublishRequest` (PAGE-012).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest='SlugPolicyTest,StatusPageServiceTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** `DefaultStatusPageService`. Uniqueness enforced atomically in the in-memory repository (`putIfAbsent` on slug index and org index) so the concurrency tests hold under a real DB unique constraint later. `siteKey` = 32 random bytes URL-safe Base64. Role gate: Admin for create/update/republish.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): status page lifecycle and slug rules`.

---

### Task 3: ComponentService and service mapping

Traces: FR-COM-04, specs §3.1 Component, §4.1 `ComponentService` (excluding `setState`), §6 `ServiceArchived`; COMP-001..010, 020-028, 040-048; G-06/G-07/G-08/G-39.

**Files:**
- Create in `api/`: `ComponentService`, `ComponentView`, `ComponentDraft(name, description, Set<ServiceId> serviceIds)`
- Create in `internal/`: `Component`, `ComponentRepository` + in-memory impl, `DefaultComponentService`, `ComponentServiceArchivedHandler#onServiceArchived(OrgId, ServiceId)` (plain method; annotated `@ApplicationModuleListener` once `catalog.api.events.ServiceArchived` exists)
- Test: `internal/ComponentServiceTest.java`

**Interfaces:**
- Produces: `ComponentView create(Actor, StatusPageId, ComponentDraft)`; `update(Actor, ComponentId, ComponentDraft)`; `void delete(Actor, ComponentId)`; `void reorder(Actor, StatusPageId, List<ComponentId>)`; `List<ComponentView> list(StatusPageId)`. New components start `OPERATIONAL` (G-39). `ComponentView(id, pageId, name, description, displayOrder, serviceIds, state, stateChangedAt, stateChangedBy)`.
- Consumes: `CatalogPort`, `OrgAccessPort`, publisher of `SnapshotRequested`.

- [ ] **Step 1: Write failing tests**: `createMappedToOneService` (state `OPERATIONAL`, audit `CREATED`, snapshot requested) (COMP-001); `severalServicesAndServiceInSeveralComponents` (COMP-002/003); `noServicesAllowed` (COMP-004); `duplicateNameOnPageIsConflict` and rename-to-existing (COMP-020/021); name uniqueness is case-insensitive (COMP-045, G-08 resolved here: treat as unique ignoring case); `unknownServiceIsValidation`, `serviceOfOtherOrgIsValidation` (COMP-022/023); `responderCannotWriteViewerCanList` (COMP-024/025); `reorderRequiresExactIdSet` (COMP-026); `emptyNameIsValidation` (COMP-027); `componentOfOtherPageIsNotFound` (COMP-028); `duplicateServiceIdInRequestIsDeduped` (COMP-047); `thousandServicesAccepted` (COMP-046); `serviceArchivedRemovesFromEveryComponentButKeepsComponent` (COMP-010); `archivedOnlyServiceLeavesEmptyMapping` (COMP-042); `archivedUnmappedServiceIsNoOp` (COMP-043); `archivedRedeliveredIsIdempotent` (COMP-044); `deleteBlockedWhenReferencedByPublishedIncident` (COMP-040; G-06 resolved here as blocked with `ConflictException`; the check uses a `PublicIncidentRepository` that Task 6 introduces, so stub with a repository interface now); `deleteRemovesComponentFromSubscriberSelections` (COMP-041, G-07: subscribers with a now-empty selection are switched to `allComponents=true`... record as open question to the spec owner, test pins the chosen behaviour).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest=ComponentServiceTest`. Expected: FAIL.
- [ ] **Step 3: Implement** `DefaultComponentService`. Display order is dense 0..n-1; delete re-compacts.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): components and service mapping`.

---

### Task 4: Manual component state and ComponentStateChanged

Traces: FR-COM-04a, specs §3.2 first paragraph, §4.1 `setState`, §5 `ComponentStateChanged`; STATE-001..005, 011, 020-024, 040-044; EVT-001, EVT-002, EVT-010.

**Files:**
- Create in `api/events/`: `ComponentStateChanged` (fields exactly per specs §5; `@Nullable IncidentId incidentId`; implements `DomainEvent`)
- Modify: `api/ComponentService.java` (add `setState`), `internal/DefaultComponentService.java`
- Test: `internal/ComponentStateTest.java`

**Interfaces:**
- Produces: `ComponentView setState(Actor, ComponentId, ComponentState, String reason, Optional<IncidentId>)`. Reason optional (null or blank allowed), max 500 chars (G-42 proposed limit, flag to spec owner), stored as plain text, never rendered as HTML.
- Consumes: `IncidentPort.canView` for `incidentId` validation.

- [ ] **Step 1: Write failing tests**: `responderSetsStateWithReasonAndIncident` (event has from, to, reason, incidentId, actor; `stateChangedAt = 2026-12-03T10:00:00Z`; snapshot requested) (STATE-001, EVT-001); `withoutReasonOrIncident` (event incidentId null) (STATE-002, EVT-002); `allFiveStatesAndAnyToAnyTransition` (parameterised 5x5) (STATE-003/004); `adminMaySet` (STATE-005); `viewerForbidden`, `invalidStateIsValidation`, `missingStateIsValidation` (STATE-020..022); `unknownIncidentIsNotFound` (STATE-023); `incidentUserCannotViewIsNotFound` (404, G-09) (STATE-024); `sameStateSetEmitsNoEventAndNoSnapshot` (STATE-040; G-10 resolved: no-op, audit skipped); `concurrentSetsLastWriterWinsBothEventsRecorded` (STATE-042); `reasonWithHtmlStoredVerbatimAndOverLimitRejected` (STATE-043); `everyChangeEmitsAudit` (EVT-010).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest=ComponentStateTest`. Expected: FAIL.
- [ ] **Step 3: Implement** `setState`. Event published only on actual change.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): manual component state with events`.

---

### Task 5: Suggested component state

Traces: FR-COM-04a, specs §3.2 steps 1-4, `ComponentSuggestionQuery`; SUGG-001..016, 020-024, 040-047; AC2, AC3, AC4; G-11.

**Files:**
- Create in `api/`: `ComponentSuggestionQuery`, `ComponentSuggestion(ComponentId componentId, ComponentState currentState, ComponentState suggestedState, List<IncidentId> basedOn)`
- Create in `internal/`: `DefaultComponentSuggestionQuery`, `SuggestionCalculator` (pure, no ports)
- Test: `internal/SuggestionCalculatorTest.java` (unit), `internal/ComponentSuggestionQueryTest.java` (with `FakeIncidentPort`)

**Interfaces:**
- Produces: `List<ComponentSuggestion> forIncident(UserId viewer, IncidentId)`; `List<ComponentSuggestion> forPage(UserId viewer, StatusPageId)`. A `viewer` parameter is added to the spec's signatures because rule 4 (FR-DEC-07) requires the caller's identity. `static ComponentState SuggestionCalculator.suggest(Collection<Integer> openRanks, SeverityStateMapping mapping)` returns `OPERATIONAL` for an empty collection.
- Consumes: `IncidentPort.openIncidentsForServices`, `canView`; `SeverityStateMapping.stateForRank(int)` from Task 2.

- [ ] **Step 1: Write failing tests** (unit): rank 1 -> `MAJOR_OUTAGE`, 2 -> `PARTIAL_OUTAGE`, 3 and 4 -> `DEGRADED_PERFORMANCE` (SUGG-001..004); ranks `{1,3}` -> `MAJOR_OUTAGE` (SUGG-005, AC3); none open -> `OPERATIONAL` (SUGG-006/007); custom mapping `{1:PARTIAL_OUTAGE}` used (SUGG-010); mapping keyed by rank not name (SUGG-011). Query tests with fixtures: `INC-1` on `S-API` makes `C-API` and `C-WEB` suggest `MAJOR_OUTAGE` while stored state stays `OPERATIONAL` (SUGG-001, AC2, SUGG-024: repository unchanged); `forIncident(INC-2)` returns only `C-WEB` (SUGG-009); incident on a service in two components affects both (SUGG-042); component with no services -> `OPERATIONAL`, incident with no services -> no components (SUGG-040/041); suggestion equal to current still returned (SUGG-043); restricted `INC-R` absent for `RSP-X`, present for `RSP` (SUGG-020/021, AC4); restricted incident hidden in `forIncident` of another incident (SUGG-022); incident events do not write state (SUGG-023: publish `IncidentSeverityChanged` stand-in, assert no `ComponentStateChanged`); incident port throwing -> `forPage` returns components with `suggestedState = currentState` and empty `basedOn` instead of failing (SUGG-047, G-11 resolved); archived service still affected by an open incident is ignored for mapping but incident remains listed nowhere (SUGG-045: assert no suggestion because mapping was removed in Task 3); 50 incidents x 1,000 services completes in one `openIncidentsForServices` call per page (SUGG-046).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest='SuggestionCalculatorTest,ComponentSuggestionQueryTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** both classes. One batched `IncidentPort` call per page, filter by `canView` afterwards.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): suggested component state`.

---

### Task 6: Public update drafts

Traces: FR-COM-03, FR-COM-04, FR-COM-07, FR-DEC-07; specs §3.1 PublicUpdate, §3.3 DRAFT/DISCARDED, §4.1 `PublicUpdateService` (draft methods), §7.1 draft routes; DRAFT-001..009, 020-033, 040-045; AC5; G-12/G-13/G-14/G-41.

**Files:**
- Create in `api/`: `PublicUpdateService`, `PublicUpdateView`, `PublicUpdateDraft(Optional<String> publicTitle, PublicStatus publicStatus, String body, Set<ComponentId> componentIds)`
- Create in `internal/`: `PublicUpdate`, `PublicUpdateRepository` + in-memory impl, `BodyPolicy` (length in code points), `DefaultPublicUpdateService` (draft part)
- Test: `internal/PublicUpdateDraftTest.java`, `internal/BodyPolicyTest.java`

**Interfaces:**
- Produces: `PublicUpdateView createDraft(Actor, IncidentId, PublicStatus, Optional<TemplateId>)`; `PublicUpdateView updateDraft(Actor, PublicUpdateId, PublicUpdateDraft)`; `void discard(Actor, PublicUpdateId)`. `Actor` added for RBAC/audit.
- Consumes: `TemplatePort.externalBody`, `IncidentPort.canEdit/canView`, page lookup by org (`StatusPageRepository.findByOrg`).

- [ ] **Step 1: Write failing tests**: `BodyPolicyTest`: 1 char ok, 5,000 ok, 0 and 5,001 rejected (DRAFT-005/006/024/025); 5,000 emoji/RTL code points accepted, 5,001 rejected (DRAFT-043). `PublicUpdateDraftTest`: `draftPrefilledFromExternalTemplate` (body equals `TPL-EXT-INV` text, state `DRAFT`, `publicIncidentId` null) (DRAFT-001, AC5); `draftWithoutTemplateHasEmptyBody` (DRAFT-002); `editBodyComponentsStatusAndFirstUpdateTitle` (DRAFT-003); `titleEditOnNonFirstUpdateRejected` (DRAFT-027); `discardMovesToDiscardedAndSecondDiscardIsNoOp` (DRAFT-004, 033; G-12 resolved idempotent); `discardOrPatchPublishedIs409` (DRAFT-028/029; needs state PUBLISHED set directly in repo for now); `viewerCannotCreate`, `responderWithoutCanEditOnRestrictedIs404`, `viewerWithoutCanViewCannotReadPanel` (DRAFT-021..023, G-09); `invalidPublicStatusValidation` (DRAFT-026); `templateOfOtherOrgOrNonExternalIsValidation` (DRAFT-030); `componentOfOtherPageIsValidation` (DRAFT-031); `draftIdUnderWrongIncidentIs404` (DRAFT-032); `severalDraftsPerIncidentAllowed` (DRAFT-040); `templateServiceDownReturnsEmptyBodyDraft` (DRAFT-042); `draftForResolvedIncidentAllowed` (DRAFT-045); `concurrentEditsLastWriterWins` with a `version` field recorded (DRAFT-044, G-14: optimistic lock deferred); `draftsAbsentFromAnySnapshotInput` is pinned in Task 8 (DRAFT-020). Every write emits `AuditEvent`.
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest='BodyPolicyTest,PublicUpdateDraftTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** draft operations. Template placeholders are not interpreted by statuspage (G-13); body is whatever comms returned.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): public update drafts`.

---

### Task 7: Publish, public incident, corrections, query

Traces: FR-COM-04, FR-COM-07, FR-COM-08, E7; specs §3.3 PUBLISHED rules, §4.1 `publish`, `PublicIncidentQuery`, §5 `PublicUpdatePublished`; PUB-001..015 (except 012 integration), 020-029, 040-047; EVT-003, EVT-004, EVT-012; AC6, AC23; G-15/G-43.

**Files:**
- Create in `api/`: `PublicIncidentQuery`, `PublicIncidentView`, `PublishResult` (`PUBLISHED`; `PENDING_APPROVAL` reserved), `api/events/PublicUpdatePublished` (implements `IncidentEvent`, fields per specs §5, `audience = EXTERNAL_PUBLIC`, `firstUpdate`)
- Create in `internal/`: `PublicIncident`, `PublicIncidentRepository` + in-memory impl, publish part of `DefaultPublicUpdateService`
- Modify: `internal/DefaultComponentService` (replace Task 3 stub with the real repository)
- Test: `internal/PublishTest.java`

**Interfaces:**
- Produces: `PublishResult publish(Actor, PublicUpdateId, Optional<String> bypassReason)` (bypass ignored in MVP: non-empty reason on a non-approval update is ignored per G-15, assertion in PUB-029); `Optional<PublicIncidentView> findByIncident(IncidentId)`. `PublicIncidentView(id, incidentId?, publicTitle, componentIds, publicStatus, firstPublishedAt, resolvedAt, List<PublicUpdateView> updates)` where `incidentId` is exposed only through this Java API, never to snapshot files.
- Consumes: `PublicUpdateRepository`, `IncidentPort.canEdit`, `Clock`.

- [ ] **Step 1: Write failing tests**: `firstPublishCreatesExactlyOnePublicIncident` (one `PublicIncident`, `firstPublishedAt = 10:00Z`, event `firstUpdate=true`, audience `EXTERNAL_PUBLIC`, author, `approvalBypassed` false) (PUB-001/002, EVT-003, AC6); `secondPublishReusesIncident` (event `firstUpdate=false`) (PUB-004, EVT-004); `publishSetsIncidentComponentsAndStatusFromUpdate` (PUB-005); `resolvedSetsResolvedAt` and `reopenClearsResolvedAt` (PUB-006/007, G-43); `publishTriggersSnapshotRequest` (PUB-008); `correctionIsNewDraftPrefilledAndFirstUpdateUnchanged` (via `createCorrectionDraft`, below; PUB-009/010, AC23); `correctionMayKeepSameStatus` (PUB-011); `findByIncidentReturnsPublishedUpdatesOnly` (PUB-013); `publishOnFreeNeedsNoApproval` (PUB-015); `zeroComponentsIsValidation` (PUB-020); `firstPublishWithoutPublicTitleIsValidation` (PUB-021); `publishAlreadyPublishedIs409`, `publishDiscardedIs409` (PUB-022/023); `publishWithoutCanEditIs404Or403`, `viewerPublishForbidden` (PUB-024/025); `noMethodEditsPublishedUpdate` (reflection over `PublicUpdateService` methods, PUB-026); `publicIncidentOnlyAfterPublish` (draft-only incident has none, PUB-027); `bypassReasonIgnoredWhenApprovalOff` (PUB-029); `doubleClickPublishPublishesOnce` (two threads, one event) (PUB-040); `twoDraftsPublishedConcurrentlyYieldOnePublicIncident` (one has `firstUpdate=true`) (PUB-041); `publishAfterIncidentResolvedWithoutPublicResolvedKeepsOpenPublicIncident` (PUB-042); `publishCanRemoveComponentFromPublicIncident` (PUB-043); `fivehundredUpdatesOnOnePublicIncident` (PUB-046); `restrictedIncidentPublishedByMemberOk` (PUB-047). `PublicIncidentView` has no field named `internalTitle`, `severity` or `responders` (PUB-028 pinned with SNAP-025 in Task 8). Draft/pending states emit no `PublicUpdatePublished` (EVT-012).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest=PublishTest`. Expected: FAIL.
- [ ] **Step 3: Implement** publish. Algorithm detail that tests do not determine: the "create PublicIncident if missing" and state transition to `PUBLISHED` run in one atomic repository operation keyed by (page, incident) so concurrent first publishes serialize; the loser sees an existing incident and `firstUpdate=false`. Add `PublicUpdateView createCorrectionDraft(Actor, PublicUpdateId published)` to `PublicUpdateService` (spec: "Post a correction").
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): publish updates and public incidents`.

---

### Task 8: SnapshotBuilder (files, content, sanitising)

Traces: NFR-08a, NFR-06, NFR-10; specs §4.3 steps 3, "Files per site"; SNAP-007..011, 025, 043, 044, 047; SITE-006 (noscript content); DRAFT-020, PUB-028, SEC-004, SEC-005, CHAN-026; G-40.

**Files:**
- Create in `internal/snapshot/`: `SnapshotBuilder`, `MarkdownSanitizer`, `SiteFilePaths`, `CachePolicy`
- Create in `api/spi/`: `StaticSiteStore`, `SiteFile(String path, byte[] bytes, String contentType, String cacheControl)`
- Test: `internal/snapshot/SnapshotBuilderTest.java`, `internal/snapshot/MarkdownSanitizerTest.java`

**Interfaces:**
- Produces: `List<SiteFile> SnapshotBuilder.build(StatusPageId pageId, long version)` returning files in upload order (details, history, `data/summary.json`, `index.html`); `String MarkdownSanitizer.toSafeHtml(String markdown)`; `StaticSiteStore { void put(SiteKey, List<SiteFile>); void delete(SiteKey, List<String>); void purge(SiteKey, List<String>); }`.
- Consumes: page, component and public-incident repositories (read-only, published data only), `Clock`.

- [ ] **Step 1: Write failing tests**: `MarkdownSanitizerTest`: allows bold, italic, lists, links with `https:`, paragraphs; strips `<script>alert(1)</script>`, `<img src=x onerror=alert(1)>`, `"><svg onload=alert(1)>`; neutralises `[x](javascript:alert(1))` (SEC-004, PUB-044). `SnapshotBuilderTest`: `summaryJsonHasPublicShape` (keys: `version`, `generatedAt`, page name, overall status, components with public id/name/description/state/order, active incidents with title/status/components/latest update; no `incidentId`, internal title, severity, responders, no `orgId`) (SNAP-007, PUB-028); `incidentDetailFileHasAllPublishedUpdatesNewestFirst` (SNAP-008); `historyIndexAndMonthFilesBucketedInUtc` incl. incident resolved 2026-12-31T23:30Z lands in `2026-12` (SNAP-009, SNAP-043, G-40); `cacheControlPerFileMatchesGlobalConstraints` (SNAP-010); `indexHtmlNoscriptListsOverallStatusComponentsAndActiveIncidents` (SNAP-011, SITE-006); `draftsAndPendingNeverIncluded` (DRAFT-020, SNAP-025, CHAN-026 seam); `componentNamePageNameDescriptionEscaped` for the hostile payload set (SEC-005); `removedIncidentDetailFileIsDeleted` returns a `delete` path list (SNAP-044); `hundredComponentsThousandIncidentsBuilds` within one test timeout (SNAP-047); `summaryOrderIsLastEntry...` file order asserts `data/summary.json` before `index.html` and after all `data/incidents/*` and `data/history/*` (SNAP-005 seam).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest='MarkdownSanitizerTest,SnapshotBuilderTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** the builder with a hand-rolled JSON writer or Jackson (`spring-boot-starter-json`; add to pom). Sanitiser: use an allow-list renderer (CommonMark subset) with raw HTML disabled; reject any link scheme other than `https`/`http`/`mailto`. Assets (`assets/*`) are not built here: Task 9 copies them from a classpath resource bundle on first publish.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): snapshot builder and markdown sanitiser`.

---

### Task 9: SnapshotPublisher (coalescing, upload, retry, events)

Traces: NFR-08a; specs §4.3 steps 1, 2, 4, 5, §5 `StatusPageSnapshotPublished/Failed`; SNAP-001..006, 012, 015, 020-024, 027, 040-042, 045, 046; EVT-008, EVT-009, EVT-013, EVT-031; AC9; G-18, G-19.

**Files:**
- Create in `internal/snapshot/`: `SnapshotPublisher`, `SnapshotCoordinator` (listener on `SnapshotRequested`), `RetryPolicy`
- Create in `api/events/`: `StatusPageSnapshotPublished`, `StatusPageSnapshotFailed`
- Modify: Task 2 services to record `SnapshotRequested` with `fullRepublish` flag; `StatusPage` stores `lastPublishedVersion`, `lastPublishStatus`
- Test: `internal/snapshot/SnapshotPublisherTest.java`, `internal/snapshot/RetryPolicyTest.java`

**Interfaces:**
- Produces: `void SnapshotPublisher.publish(StatusPageId)` (one build+upload attempt cycle); `Duration RetryPolicy.delayAfter(int failedAttempts)` -> 2 s, 4 s, 8 s, ... capped at 5 min; coalescing implemented in `SnapshotCoordinator` using the injected `Clock`/scheduler.
- Consumes: `SnapshotBuilder`, `StaticSiteStore`, event publisher.

- [ ] **Step 1: Write failing tests**: `RetryPolicyTest`: delays 2 s, 4 s, ... never above 5 min (SNAP-041). `SnapshotPublisherTest` with `FakeStaticSiteStore` and `MutableClock`: `committedChangeRecordsSnapshotRequested` for component, update, settings (SNAP-001, EVT-013); `requestsWithin2sCoalesceIntoOneSnapshotWithNewestData` (SNAP-002); `requestsMoreThan2sApartProduceTwo` (SNAP-003); `versionStrictlyIncreasingEvenWhenCompletionsReorder` (SNAP-004, 040); `uploadOrderDetailsHistorySummaryIndexThenPurge` (SNAP-005); `successStoresVersionAndPublishesEvent` (event has orgId, pageId, version, `publishedAt = 10:00Z`) (SNAP-006, EVT-008); `purgeOnlyChangedPaths` (SNAP-046); `fullRepublishOnReleaseBrandingSlugAdmin` (SNAP-012); `assetsCopiedOnFirstPublishOnly` (SNAP-045); `draftOrPendingChangeDoesNotRequestSnapshot` (SNAP-020); `failsOnceThenSucceeds` (one retry after 2 s, one Published event) (SNAP-021); `threeFailuresPublishFailedEventWithAttemptsAndSummary` (EVT-009, AC9) and retries continue at the capped delay afterwards (SNAP-022, G-19 resolved: continue); `previousSnapshotStaysLiveOnFailure` (no `delete`, no partial summary) (SNAP-023); `summaryNeverUploadedBeforeDetailsSucceed` (fail detail put: summary put count 0) (SNAP-024); `purgeFailureIsRetriedAndDoesNotRollBack` (SNAP-027, G-18); `pendingRequestsSurviveRestart` (use Modulith `Scenario`/event registry: incomplete publication re-delivered) (SNAP-015); `listenerFailureIsRetried` (EVT-031).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest='RetryPolicyTest,SnapshotPublisherTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** Coalescing: per-page debounce, each request resets nothing: the first request starts a 2 s window; requests inside it are merged; the build reads the newest committed data when the window closes. Use an injectable `Scheduler` interface (fake in tests) rather than real timers.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): snapshot publishing pipeline`.

---

### Task 10: Subscriber lifecycle (sign-up, confirm, unsubscribe, manage, admin)

Traces: FR-COM-04b, D8, E8; specs §3.1 StatusPageSubscriber and SuppressionEntry, §3.4, §4.2 `StatusEmailSender`; SUB-001..015, 020-029, 031, 035, 040-053; SEC-024, SEC-043; AC10, AC11, AC13, AC24; G-21, G-22, G-23.

**Files:**
- Create in `api/spi/`: `StatusEmailSender`, `StatusEmail(String to, String subject, String htmlBody, String textBody, String listUnsubscribeUrl, String listUnsubscribePostUrl, String idempotencyKey)`
- Create in `internal/subscriber/`: `StatusPageSubscriber`, `SubscriberState` (`PENDING, CONFIRMED, EXPIRED`), `SuppressionEntry`, `SubscriberRepository`/`SuppressionRepository` + in-memory impls, `SubscriberService` (internal), `AddressNormalizer`, `TokenService`, `AddressHasher`, `SignupRateLimiter`
- Test: `internal/subscriber/SubscriberServiceTest.java`, `AddressNormalizerTest.java`, `TokenServiceTest.java`

**Interfaces:**
- Produces (internal, REST only): `void signUp(SiteKey, String address, boolean allComponents, Set<ComponentId>, ClientKey)` (always returns normally for any existing address state); `void confirm(String token)` (throws `TokenExpiredException` -> 410 `TOKEN_EXPIRED`; other bad tokens -> generic `ValidationException`); `void unsubscribe(String token)` idempotent; `SubscriptionPrefs preferences(String manageToken)`; `void updatePreferences(String manageToken, boolean allComponents, Set<ComponentId>)`; `Page<SubscriberView> list(StatusPageId, Optional<SubscriberState>, Optional<String> q, Cursor, int size)` plus `Counts counts(StatusPageId)` (per state + suppressed); `void remove(Actor, StatusPageId, SubscriberId)`. `AddressNormalizer.normalize(String)`: trim + lower-case (G-21). `TokenService.newToken()` returns 32 random bytes URL-safe Base64 plus its SHA-256 hash.
- Consumes: `StatusEmailSender`, `Clock`, `Component` repository (selection validation).

- [ ] **Step 1: Write failing tests**: `AddressNormalizerTest`: `" Sub-A@Example.com "` -> `sub-a@example.com` (SUB-040/041); IDN/Unicode local part accepted and normalised consistently (SUB-052, record). `TokenServiceTest`: tokens decode to 32 bytes, two tokens differ, stored value is the SHA-256 hex not the token (SUB-048, NFR-020). `SubscriberServiceTest`: `signUpCreatesPendingAndSendsOneConfirmationEmail` (confirmation link uses `#token=` fragment, SUB-049; `PENDING`, `expiresAt = now+7d`) (SUB-001/002, AC10); `confirmWithin7DaysMakesConfirmedAndClearsSuppression` (SUB-003); `confirmAtExactly7DaysAccepted`, `afterSevenDaysTokenExpired` (SUB-044/021); `confirmTokenReuseIsGenericErrorNoStateChange` and `tamperedToken` (SUB-043/028/045, G-22); `oldTokenInvalidAfterResend` (SUB-045); `confirmedAddressSignUpSendsNothingSameResponse` (SUB-020, AC11, SUB-042); `rePendingEmpty` PENDING/EXPIRED/after-unsubscribe re-send confirmation (SUB-010/011/012); `noNotificationsToPendingOrExpired` (SUB-022/023 pinned again in Task 12); `bothAllAndComponentsRejected`, `neitherRejected`, `invalidEmailRejected` (SUB-024..026); `smsOrWebhookChannelRejectedInMvp` (SUB-027); `componentIdsOfOtherPageRejected` (SUB-035, 050); `unsubscribeDeletesRowAndAddsSuppression` with reason `USER` and no plaintext address in either repository (SUB-005/006, AC24); `unsubscribeIdempotentAndUnknownTokenOk200` (SUB-007, 046, AC13); `manageReadAndChangeSelection`, garbage and other-subscriber token rejected (SUB-008/009/029, SEC-024); `adminRemoveDeletesRowAddsSuppressionReasonAdmin` (SUB-014); `adminListCountsIncludeSuppressedAndFilters` (SUB-013), Viewer/Responder forbidden (SUB-030); `subscribersUnlimitedOnFree` 10,000 inserts (SUB-015); `concurrentSameAddressSignUpYieldsOneRow` (SUB-047); `sameAddressOnTwoPagesAreIndependent` (SUB-051); `emailProviderDownLeavesPendingAndRetriesWithSameIdempotencyKey` (SUB-053, G-23); tokens never logged (capture log appender, SEC-043); `rateLimitPerIpAndPerAddressThrowsRateLimited` (SUB-032/033, 429); `unknownSiteKeyNotFound` (SUB-031, G-20); every write emits `AuditEvent` with masked address `s***@example.com` (SEC-002/003).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest='AddressNormalizerTest,TokenServiceTest,SubscriberServiceTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** Uniqueness on (page, channel, normalised address); suppression key = `HMAC-SHA-256(serverKey, normalised address)`; server key from config property `firebreak.statuspage.suppression-key` (tests inject a fixed key; document rotation, FDBK-045). Sign-up never branches visibly on existing state.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): email subscriber lifecycle`.

---

### Task 11: Delivery feedback and subscriber retention job

Traces: specs §3.4 retention and delivery feedback, §4.1 `SubscriberDeliveryFeedback`, NFR-11; FDBK-001..008, 020-024, 040-045; RET-001; AC21, AC22, AC24; G-24, G-25, G-26.

**Files:**
- Create in `api/`: `SubscriberDeliveryFeedback`, `DeliveryFeedback` (`DELIVERED, SOFT_BOUNCE, HARD_BOUNCE, COMPLAINT`)
- Create in `internal/subscriber/`: `DefaultSubscriberDeliveryFeedback`, `FeedbackLedger` (idempotency by `providerMessageId`), `SubscriberRetentionJob` (`@Scheduled` daily; method `void run()` called directly in tests)
- Test: `internal/subscriber/DeliveryFeedbackTest.java`, `SubscriberRetentionJobTest.java`

**Interfaces:**
- Produces: `void recordFeedback(SubscriberId, DeliveryFeedback, Instant at, String providerMessageId)`; `SubscriberRetentionJob.run()` marks overdue `PENDING` as `EXPIRED` (daily job, G-26) and deletes `EXPIRED` rows whose token expired >= 30 days ago.
- Consumes: Task 10 repositories.

- [ ] **Step 1: Write failing tests**: `hardBounceDeletesRowAddsSuppressionHardBounce` (FDBK-001, AC21); `complaintReasonComplaint` (FDBK-002); `threeSoftBouncesInARowUnsubscribe` (FDBK-003, AC22); `deliveredResetsSoftCount` (FDBK-004); `softBounceIncrements` (FDBK-005); `noPlaintextRemains` (FDBK-006/024); `sameProviderMessageIdTwiceChangesNothing` and `sameSoftBounceTwiceCountsOnce` (FDBK-020/021); `nothingSentToSuppressedAddress` (FDBK-022: notification fan-out helper `shouldSend(subscriber)` false); `feedbackForDeletedSubscriberIsNoOp` (FDBK-040, G-24); `softBouncesOrderedByArrivalNotAt` (FDBK-041, G-25 resolved: arrival); `hardBounceOnPendingConfirmationRemovesPending` (FDBK-043); `duplicateSuppressionNotCreated` (FDBK-042); `outgoingEmailsCarrySubscriberIdMetadata` (add a `metadata` map to the `StatusEmail` fake assertion, FDBK-008); `retentionJobExpiresPending` (FDBK-044), `deletesExpiredAtThirtyDaysNotAtTwentyNine` (FDBK-007/023, AC24); `defaultPublicIncidentsKeptIndefinitely` (RET-001).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest='DeliveryFeedbackTest,SubscriberRetentionJobTest'`. Expected: FAIL.
- [ ] **Step 3: Implement.** HMAC key rotation (FDBK-045) is not implemented; keep an `addressHash` version prefix `v1:` so a later rotation can dual-check, and record the open item.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): delivery feedback and subscriber retention`.

---

### Task 12: Notification fan-out

Traces: FR-COM-04b; specs §4.3 step 6, NFR-05; NOTIF-001..007, 020-023, 040-043; SNAP-013, SNAP-026, SNAP-042; AC12, AC13; G-27, G-28.

**Files:**
- Create in `internal/subscriber/`: `NotificationFanOut` (listens to `StatusPageSnapshotPublished` and `PublicUpdatePublished`), `NotificationOutbox` (records which published updates still await notification), `EmailComposer`
- Test: `internal/subscriber/NotificationFanOutTest.java`

**Interfaces:**
- Produces: emails per CONFIRMED subscriber with `StatusEmail.idempotencyKey = "{updateId}:{subscriberId}"`, `listUnsubscribeUrl`, `listUnsubscribePostUrl` set, HTML plus text bodies, public data only. Batches of a configured size (`firebreak.statuspage.fanout-batch-size`, default 100).
- Consumes: `NotificationOutbox` rows created on `PublicUpdatePublished`; releases them after the snapshot containing the update is confirmed, or after 2 min fallback (`Clock`).

- [ ] **Step 1: Write failing tests**: `selectedComponentSubscriberGetsMatchingIncident` and skips others, all-components gets all (NOTIF-001..003, AC12; matching uses the update's `componentIds`, G-28); `everyEmailHasListUnsubscribeHeaders` URL contains `#`-free POST endpoint, other link uses `#token=` (NOTIF-004, AC13); `emailHasPlainTextAndHtml` (NOTIF-005); `idempotencyKeyPerUpdateAndSubscriber` (NOTIF-006); `fanOutIsBatched` (1,001 subscribers -> 11 batches, NOTIF-007); `componentStateChangeAloneSendsNothing` (NOTIF-020, G-27); `draftsPendingSendNothing` (NOTIF-021); `senderFailureRetriedWithSameKey` (NOTIF-022); `emailContainsNoInternalData` (title, incident id, severity, responders absent; NOTIF-023); `updateAddingComponentMidIncidentUsesUpdateComponents` (NOTIF-040); `unsubscribedDuringFanOutNotSentRemainder` (NOTIF-041); `subscriberOfTwoMatchingComponentsGetsOneEmail` (NOTIF-042); `correctionNotifies` (NOTIF-043); `notificationsWaitForConfirmedSnapshot` (no email before `StatusPageSnapshotPublished`, emails after) (SNAP-013); `fallbackSendsAfterTwoMinutesWhenPublishingFails` (advance clock 2 min with store failing: emails sent; later snapshot success does not re-send) (SNAP-026, SNAP-042).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest=NotificationFanOutTest`. Expected: FAIL.
- [ ] **Step 3: Implement** with the outbox as the source of truth so restarts do not lose or duplicate sends.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): subscriber notifications after snapshot`.

---

### Task 13: Consumed-event handlers (retention, incident resolved flag)

Traces: specs §6 (`IncidentStateChanged`, `RetentionPolicyChanged`; `ServiceArchived` is Task 3); EVT-020..023, 027..031; RET-002..004; PUB-014; PUB-012 (publisher side); G-17 (not applicable, v1).

**Files:**
- Create in `internal/consumer/`: `IncidentResolvedHandler#onIncidentResolved(OrgId, IncidentId)`, `RetentionPolicyHandler#onRetentionChanged(OrgId, Duration retention)`, `ConsumedEventDedup`
- Modify: `api/PublicIncidentQuery` view with `needsResolvedUpdate` boolean (set by the handler, cleared by a published `RESOLVED` update)
- Test: `internal/consumer/ConsumedEventHandlersTest.java`

**Interfaces:**
- Produces: plain handler methods; they become `@ApplicationModuleListener` methods when `incident.api.events.IncidentStateChanged` and `admin.api.events.RetentionPolicyChanged` exist (added then, with no behavioural change). `PublicIncidentView.needsResolvedUpdate()`.

- [ ] **Step 1: Write failing tests**: `incidentDeclaredSeverityAffectedChangeWritesNothing` (EVT-020); `resolvedWithOpenPublicIncidentFlagsPrompt` (EVT-021, PUB-014); `resolvedWithoutPublicIncidentOrAlreadyResolvedDoesNothing` (EVT-022); `retentionChangeDeletesPublicIncidentsOlderThanPolicyAndRequestsSnapshot` (EVT-027, RET-002); `redeliveredRetentionIsIdempotent` (RET-003); `lengthenedPolicyDoesNotRestore` (RET-004); `anyConsumedEventRedeliveredTwiceHasSameEffectAsOnce` (EVT-028); `outOfOrderResolvedBeforeDeclaredIsHarmless` (EVT-029); `eventForOrgWithoutPageIgnored` (EVT-030); `publicUpdatePublishedIsPublishedForActionsConsumption` (PUB-012 contract only: `PublicUpdatePublished` has `incidentId` and implements `IncidentEvent`; the `actions` listener lives in the `actions` module).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest=ConsumedEventHandlersTest`. Expected: FAIL.
- [ ] **Step 3: Implement** handlers; dedup by `(eventType, orgId, subjectId, occurredAt)`.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): consumed event handlers`.

---

### Task 14: Authenticated REST API (`/api/v1`)

Traces: specs §7.1 (MVP rows), common §3.6; PAGE-001..004, 011, 014, 031, 032; COMP-007, 009; SEC-001, SEC-020..022, SEC-042; DRAFT/PUB/STATE route cases; AC23; G-01.

**Files:**
- Create in `internal/web/`: `StatusPageController`, `ComponentController`, `IncidentStatusPageController`, `SubscriberAdminController`, `PublishingController`, `ApiErrorAdvice`, `RequestContextResolver` (maps session/API key to `Actor`; stubbed behind an interface until `firebreak-app`/admin provide it)
- Test: `internal/web/AuthenticatedApiTest.java` (`MockMvcBuilders.standaloneSetup` with fakes, no Spring Boot context)

**Interfaces:**
- Produces: routes exactly as specs §7.1 for MVP: `GET/POST /status-pages`, `PATCH /status-pages/{pageId}`, `GET /status-pages/{pageId}/publishing`, `POST .../publishing/republish`, components CRUD + `PUT .../components/order` + `PUT .../components/{id}/state`, `GET/DELETE .../subscribers`, `GET /incidents/{id}/status-page`, `POST .../drafts`, `PATCH .../drafts/{updateId}`, `POST .../drafts/{updateId}/publish`, `DELETE .../drafts/{updateId}`. Error body `ApiError {code, message, details[], traceId}`; `ConflictException` -> 409, etc.

- [ ] **Step 1: Write failing tests**: `postStatusPagesReturns201WithSiteKey` (PAGE-001) and 409 on second (AC1); `getWithNoPageReturns200Empty` (PAGE-004); unauthenticated -> 401 (PAGE-031); cross-org id -> 404 (PAGE-032, SEC-020 sampled across every route via a route table test); role matrix Viewer/Responder/Admin per route (SEC-001); `putStateReturns200AndAuditsAndEvent` (STATE-001); `patchOrDeleteOnPublishedUpdateReturns409` (AC23); `publishReturns200Published` body `{status:"PUBLISHED"}`; `panelReturnsPublicIncidentDraftsAndSuggestions` (DRAFT-008); `restrictedIncidentRoutesReturn404ForNonMember` (SEC-021); errors carry no stack traces or class names (SEC-042); `GET .../publishing` returns last version, status, last error, public URL (PAGE-011); `POST .../republish` Admin only. `logo`, `custom-domain`, `maintenances` routes are not mapped in MVP (404).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest=AuthenticatedApiTest`. Expected: FAIL.
- [ ] **Step 3: Implement** thin controllers delegating to services; no business logic. Add `spring-boot-starter-web` (test and provided scope as needed) to the module pom; web classes stay in `internal`.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): authenticated REST API`.

---

### Task 15: Public REST API and CORS

Traces: specs §7.2, §4.3 subscriber sign-up path (MVP), E6; SUB-001, 003, 005, 008, 009, 021, 031..034, 036, 046, 049; SEC-007, SEC-022, SEC-023, SEC-024, SEC-043; NFR-024; AC10, AC11, AC13, AC14.

**Files:**
- Create in `internal/web/`: `PublicSubscriptionController`, `PublicCorsConfig` (allows only the page's own hosts), `ClientKeyResolver`
- Test: `internal/web/PublicApiTest.java`

**Interfaces:**
- Produces: `POST /api/v1/public/status-pages/{siteKey}/subscriptions` (always 202), `.../subscriptions/confirm {token}` (200 or 410 `TOKEN_EXPIRED`), `.../subscriptions/unsubscribe` (`{token}` or `?token=` with form body `List-Unsubscribe=One-Click`, RFC 8058, 200 idempotent), `GET/PUT .../subscriptions/me` with header `X-Subscription-Token`. No unauthenticated read endpoint exists for page content (SEC-023).

- [ ] **Step 1: Write failing tests**: `signUpAlways202ForNewPendingConfirmedAndSuppressed` same body and status (SUB-042, AC11); `confirmExpiredReturns410TokenExpired` (SUB-021); `oneClickUnsubscribePostWithFormBodyUnsubscribes` and repeat returns 200 (SUB-005, AC13); `manageWithHeaderReadsAndChanges` and wrong token rejected (SUB-008/009/029, SEC-024); no endpoint accepts a session token to list subscribers (SEC-022); unauthenticated access works (SEC-007); unknown siteKey -> 404 (SUB-031); 429 after configured per-IP and per-address limits (SUB-032/033, NFR-024); foreign `Origin` receives no CORS allow header, page host does (SUB-034); token never appears in access or application logs (SEC-043); no `GET` for page content under `/api/v1/public/**` (SEC-023).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest=PublicApiTest`. Expected: FAIL.
- [ ] **Step 3: Implement** controllers over `SubscriberService`. Limits from config keys `firebreak.statuspage.public.rate-limit.per-ip` and `.per-address` (defaults to be set with ops, G-02).
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(statuspage): public subscription API`.

---

### Task 16: Module-level verification

Traces: EVT-011, EVT-014, SEC-002, SEC-006 (v1 excluded), all AC marked MVP; scaffold "Done means".

**Files:**
- Create: `internal/ModuleContractTest.java` (in `src/test`)

- [ ] **Step 1: Write failing tests**: `everyPublishedEventImplementsDomainEvent` and incident-scoped ones implement `IncidentEvent`, with no entity or aggregate fields (EVT-011); `onlyApiPackageTypesAreVisibleOutsideTheModule` (ArchUnit: no `public` type in `internal` is referenced from another module); `moduleRootPackageHoldsOnlyPackageInfo`; `everyWriteServiceMethodEmitsAnAuditEvent` (parameterised over the service methods used in Tasks 2-7, 10).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-statuspage test -Dtest=ModuleContractTest`. Expected: FAIL until gaps are closed.
- [ ] **Step 3: Fix** any gaps found; no new features.
- [ ] **Step 4: Run** `cd backend && ./mvnw verify`. Expected: BUILD SUCCESS across all modules; `ModuleStructureTest` and `HealthEndpointTest` green.
- [ ] **Step 5: Commit** `test(statuspage): module contract checks`.

---

## Self-review notes

- **Spec coverage (MVP):** §3.1-3.4 -> Tasks 1-7, 10, 11; §3.2 suggestion -> 5; §4.1 -> 2-7, 11; §4.2 `StaticSiteStore`, `SiteHosting`, `StatusEmailSender` -> 2, 8, 10; §4.3 -> 8, 9, 12; §5 -> 4, 7, 9; §6 -> 3, 13 (`ApprovalDecided/Cancelled`, `PlanChanged` are v1/entitlement driven and excluded); §7 -> 14, 15; §10 NFRs: availability, load, DAST, a11y and latency (NFR-001..009, 010..019, 021..023) are not unit-testable here and belong to infra/frontend plans. AC1: Free and Paid 409 covered; `PLAN_REQUIRED` on custom-domain/logo calls is v1. AC7, AC8, AC14 (public page behaviour) and AC19 are frontend/E2E. AC15-18, 25-27 are v1.
- **Case IDs not planned:** all `APPR`, `CHAN`, `EDGE`, `DOM`, `MNT`, `SITE` (frontend), SEC-006, SEC-008, SEC-040/041 (seatless billing: needs `admin`), NFR-*.
- **Type consistency:** `Actor` added as first parameter to service methods and `viewer: UserId` to suggestion queries, consistently across Tasks 2-7 and 14; `SnapshotRequested(pageId, fullRepublish)` introduced in Task 2 and extended in Task 9.
- **Spec ambiguities recorded for the owner:** see the final report; test.md §7 (G-01..G-43) are used as assumptions, with the resolutions chosen in this plan noted inline (G-05, G-06/07, G-08, G-10, G-11, G-12, G-14, G-15, G-19, G-25, G-26, G-42, G-43).
