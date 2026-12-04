# firebreak-pir Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the Post-Incident Review module: template-driven PIR generation with pre-fill, editing, publish-closes-incident, contributing factors, review workflow, due dates and reminders, exports, blameless nudges, and the searchable incident archive.

**Architecture:** A domain core in `com.firebreak.pir.internal` (status machine, pre-fill renderers, business-day calculator, name matcher) sits behind public service interfaces in `com.firebreak.pir.api`. Because the scaffold only allows `pir -> common` and the `incident`, `context`, `timeline`, `people`, `actions`, `catalog` and `admin` modules are still empty, every outbound call goes through a **port** interface in `pir.internal.port`. Tests use in-memory fakes. Real adapters are added last, once the owning modules publish their `api` (Task 20). Every inbound event is first built as a plain handler method taking the event's fields; `@ApplicationModuleListener` wiring is added in Task 20.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0 (`@NamedInterface("api")`), Maven multi-module (`backend/mvnw`), JUnit 5 + AssertJ, PostgreSQL + Flyway (Testcontainers in tests), Spring `JdbcClient` for persistence (decision below), PostgreSQL FTS (`tsvector`, GIN, `websearch_to_tsquery('english', ...)`). Frontend: React + Vite + TS under `frontend/apps/web/src/features/pir/`.

**Spec:** `backend/firebreak-pir/specs.md` (module), `backend/firebreak-pir/test.md` (test cases `TC-PIR-<AREA>-NNN`), `requirement.md` v0.3 (FR-DOC-05..11, FR-ADM-01, §4, §8, §10), `backend/firebreak-common/specs.md` (cross-module contracts), `docs/open-questions.md` (B8, C5, G2-G5, L1, L4), `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`.

## Current status

Implemented (scaffold only, from `docs/superpowers/plans/2026-12-03-module-scaffold.md`):
- [x] `backend/firebreak-pir/pom.xml` (depends on `firebreak-common`, `spring-modulith-api` only), registered in `backend/pom.xml`.
- [x] Packages `com.firebreak.pir` (`package-info`), `com.firebreak.pir.api` (`@NamedInterface("api")`), `com.firebreak.pir.internal` (`package-info`). No classes, no tests, no resources, no migrations.
- [x] `firebreak-common` contains only `DomainEvent` with `occurredAt()`. The shared types the spec relies on (`OrgId`, `UserId`, `IncidentId`, `Actor`, `IncidentEvent`, `AuditEvent`, `RequestContext`, exception hierarchy, `ApiError`, `eventId()`/`orgId()` on `DomainEvent`) **do not exist yet**.
- [x] `firebreak-incident`, `-timeline`, `-actions` (and the other feature modules) are empty scaffolds: no `api` types to call.

Missing: everything functional, i.e. all of Tasks 1-23 below. Do not re-plan scaffold work.

## Global Constraints

- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0, base package `com.firebreak.pir`; public API only in `com.firebreak.pir.api` (and `api.events`, `api.spi`); everything else in `com.firebreak.pir.internal.*` (private to module).
- Feature modules depend only on `firebreak-common` (scaffold rule). No Maven dependency on `incident`, `context`, `timeline`, `people`, `actions`, `catalog`, `admin`, `integrations`, `app`, `reporting`. Modulith verification must pass.
- Modules inject `java.time.Clock`; never call `Instant.now()` (common §2).
- Events are `record`s named in past tense in `com.firebreak.pir.api.events`, implement `IncidentEvent`; PIR editing events return `timelineVisible() = false` per specs §5 (G2). Every change also publishes `AuditEvent` with before/after (NFR-07).
- Errors use `NotFoundException` (404), `ForbiddenException` (403), `ConflictException` (409), `ValidationException` (400, assumption). Restricted incident, unauthorised caller: 404, never leak existence (Inv. 5).
- Tags: trimmed, lower-case, 1-40 chars (Inv. 6). Business days: Mon-Fri in org time zone, no holidays (G4). Blameless: full names and @mentions only, never first names, never blocks (G5, D6, Inv. 4).
- One PIR per incident (unique `incident_id`); `PUBLISHED` is terminal and `publishedAt` is never cleared; corrections are `PirRevision(AMENDMENT)`.
- Every table has `org_id`; every query filters by it (tenancy, ACL tests).
- Markdown is stored as escaped CommonMark; previews are sanitised (GEN-207, NFR-06).
- Archive search p95 < 2 s; section edits visible to others < 2 s (NFR-03).
- Phase markers follow specs §11: MVP = Tasks 1-12, v1 = Tasks 13-21, Later = Task 22.

## Review Focus

1. Publish when `IncidentLifecycleService.close` throws: PIR must stay unpublished, no `PirPublished` event, no `publishedAt` (PUB-103); pinned in Task 8.
2. Concurrent generate / auto-create versus manual generate / redelivered Resolved event: exactly one PIR, one `PirCreated` (GEN-201..203); pinned in Task 5.
3. Restricted incident: PIR, archive hit, `PastIncidentSource` result and draft text never reach a non-member or a Viewer (ACL-101..103, ARC-101/102); pinned in Tasks 4, 9, 20.
4. Business-day maths across DST (`America/New_York`), weekend resolve, and holiday ignored (AC15, AC28, DUE-201/202); pinned in Task 13.
5. Name matcher on accents, curly apostrophes, "Jo O'Neil", first-name-only "Will", name inside code block (BL-101, BL-201..207); pinned in Task 17.

---

## Prerequisites and decisions (confirm before Task 1)

- **P1 common types.** Tasks 1+ need the `firebreak-common` types listed in "Current status". They belong to the common owner. If not yet merged, Task 1 adds only the minimal records and interfaces from `firebreak-common/specs.md` §2 (no behaviour) and flags it for the common owner. Nothing else outside `firebreak-pir` is edited.
- **P2 ports instead of module dependencies.** See Architecture. Specs §9 lists dependencies on `admin`, `catalog`, `incident`, `people`, `context`, `actions`, `timeline`; the scaffold rule forbids adding them until those modules have an `api`.
- **P3 persistence.** `spring-boot-starter-jdbc` + Flyway + PostgreSQL driver; migrations under `src/main/resources/db/migration/pir/V<n>__*.sql` with table prefix `pir_`. Confirm with `app` owner how Flyway locations are shared (the scaffold design defers DB to first feature).
- **P4 paging types.** `Page`, `PageRequest` are not in common; define `com.firebreak.pir.api.Page<T>(List<T> items, int page, int size, long total)` and `PageRequest(int page, int size)`.
- **P5 web layer.** Controllers live in `pir.internal.web` with `spring-boot-starter-web`; the exception-to-HTTP mapper is `app`'s job (test.md §1.3).

---

## MVP

### Task 1: Module wiring, shared kernel, ports

**Files:**
- Modify: `backend/firebreak-pir/pom.xml` (add jdbc, web, flyway, postgresql, `spring-boot-starter-test`, Testcontainers PostgreSQL, `spring-modulith-starter-test` as test)
- Create (only if missing, see P1): `backend/firebreak-common/src/main/java/com/firebreak/common/{OrgId,UserId,IncidentId,Actor,IncidentEvent,AuditEvent,RequestContext}.java` and exceptions
- Create: `backend/firebreak-pir/src/main/java/com/firebreak/pir/api/{PirId,PirTemplateId,PirStatus,SectionKind,Page,PageRequest}.java`
- Create: `backend/firebreak-pir/src/main/java/com/firebreak/pir/internal/port/*.java`
- Create: `backend/firebreak-pir/src/test/java/com/firebreak/pir/internal/fake/*.java`, `.../PirModuleStructureTest.java`

**Interfaces:**
- Produces: `PirId(UUID)`, `PirTemplateId(UUID)`; `enum PirStatus {DRAFT, IN_REVIEW, APPROVED, PUBLISHED}`; `enum SectionKind {SUMMARY, IMPACT, TIMELINE, PARTICIPANTS, METRICS, FOLLOW_UP_ACTIONS, CONTRIBUTING_FACTORS, FREE_TEXT}`.
- Ports (all in `pir.internal.port`, one per specs §4.4 row): `IncidentGateway {IncidentSnapshot get(IncidentId); boolean canView(IncidentId, UserId); boolean canEdit(IncidentId, UserId); List<SeverityInfo> severities(OrgId); void startReview(IncidentId); void close(IncidentId);}`, `ContextGateway {ImpactData impact(IncidentId); String currentState(IncidentId);}`, `TimelineGateway {List<TimelineEntryData> entries(IncidentId); KeyTimestampsData keyTimestamps(IncidentId);}`, `PeopleGateway {List<ParticipantData> participants(IncidentId); Optional<UserId> holderOf(IncidentId, String role);}`, `ActionsGateway {List<ActionData> followUps(IncidentId); ActionRef createFollowUp(IncidentId, String title, Optional<UserId> owner);}`, `CatalogGateway {Map<ServiceId,String> names(OrgId, Set<ServiceId>);}`, `DirectoryGateway {List<DirectoryUser> activeUsers(OrgId); OrgSettings settings(OrgId); Role roleOf(OrgId, UserId);}`.
- Fakes in test tree: `FakeIncidentGateway` (switchable failure on `startReview`/`close`, fixtures INC-1..INC-8 from test.md §1.5), plus one fake per other port.

- [ ] **Step 1: Write the failing test** `PirModuleStructureTest.modulesVerify()`: `ApplicationModules.of(<test app class>).verify()` passes and `pir` has no dependency on any module except `common`. Also `PirIdTest.rejectsNullUuid()`.
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-pir -am test`. Expected: FAIL (types missing).
- [ ] **Step 3: Add pom dependencies, create the types and ports above.** Only signatures; value records are plain records. A small `@SpringBootApplication` test class lives in `src/test`.
- [ ] **Step 4: Run** `backend/mvnw -pl firebreak-pir -am verify`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): wire module, ports and shared ids`.

Traces: scaffold rules; specs §4.4, §9; test.md §1.3, §1.5.

### Task 2: PIR domain core, status machine, tag normaliser

**Files:**
- Create: `internal/domain/{PostIncidentReview,PirSection,PirRevision,TagNormalizer,PirStateMachine}.java`
- Test: `internal/domain/{PirStateMachineTest,TagNormalizerTest,PostIncidentReviewTest}.java`

**Interfaces:**
- Produces: `PostIncidentReview` aggregate with the §3.1 attributes (MVP subset: no reviewers/factors yet, but `reviewers` list present and empty); `PirStateMachine.publish(PostIncidentReview, boolean reviewRequired)`; `TagNormalizer.normalize(Collection<String>): Set<String>` throws `ValidationException` outside 1-40 chars after trim.

- [ ] **Step 1: Failing tests** `publishFromDraftAllowedWhenReviewNotRequired()` (PUB-001 core), `publishFromDraftRejectedWhenReviewRequired()` (AC8, PUB-101), `publishedIsTerminal()`, `publishedAtNeverCleared()` (Inv. 3), `normalizesTags()`: `["DNS","  Network "]` -> `{"dns","network"}` (EDIT-005), `rejects41CharTag()`, `rejectsBlankTag()`, `sectionKeysUnique()` (Inv. 2).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-pir test -Dtest=PirStateMachineTest+TagNormalizerTest+PostIncidentReviewTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the aggregate with pure-Java transition table from specs §3.3 (MVP rows: generate, DRAFT->PUBLISHED, amend). Later tasks add the review rows without changing signatures.
- [ ] **Step 4: Run** same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): PIR aggregate and status machine`.

Traces: specs §3.1-3.3, Inv. 2/3/6; test.md EDIT-005, PUB-001/101.

### Task 3: Templates (FR-ADM-01) and seeded default

**Files:**
- Create: `internal/template/{PirTemplate,TemplateSection,PirTemplateRepository,PirTemplateServiceImpl,DefaultTemplateSeeder}.java`, `api/PirTemplateService.java`, `api/PirTemplateView.java`, Flyway `V1__pir_templates.sql`
- Test: `internal/template/PirTemplateServiceTest.java` (+ Testcontainers repository test)

**Interfaces:**
- Produces: `PirTemplateService {List<PirTemplateView> list(); PirTemplateView get(PirTemplateId); PirTemplateView create(String name, List<TemplateSectionSpec> sections); PirTemplateView update(PirTemplateId, String name, List<TemplateSectionSpec>)  /* new version */; void archive(PirTemplateId); void setDefault(PirTemplateId);}`; `TemplateSectionSpec(String key, String title, SectionKind kind, String guidance, boolean causeField, String defaultBody)`. Versions are immutable rows keyed `(template_id, version)` so existing PIRs keep theirs (AC6).

- [ ] **Step 1: Failing tests:** `createsVersion1NotArchived()` (TPL-001), `updateCreatesVersion2KeepsV1()` (TPL-002), `setDefaultClearsPreviousDefault()` (TPL-004), `archiveHidesFromList()` (TPL-005), `acceptsAllSectionKinds()` (TPL-007), `seedsDefaultTemplate()` asserting section titles in order `Summary, Impact, Timeline, Metrics, Participants, Contributing factors, What went well, What went wrong, Follow-up actions` and `causeField=true` plus non-empty guidance on cause sections (GEN-017), `rejectsEmptyNameOrNoSections()` (TPL-105, assumption G-07).
- [ ] **Step 2: Run** `-Dtest=PirTemplateServiceTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Store sections as JSONB. Seeder runs per org on a `createDefaultFor(OrgId)` call that Task 20 wires to org creation. Resolve G-07 by rejecting archived templates for new PIRs and refusing to archive the default (ValidationException).
- [ ] **Step 4: Run.** Expected: PASS (Docker required for Testcontainers).
- [ ] **Step 5: Commit** `feat(pir): PIR templates with versioning`.

Traces: specs §3.1 PirTemplate, §3.4, §4.1, §7 `/pir/templates`; test.md TPL-*, GEN-017; FR-ADM-01.

### Task 4: Access guard (restricted incidents, roles)

**Files:**
- Create: `internal/access/PirAccessGuard.java`
- Test: `internal/access/PirAccessGuardTest.java`

**Interfaces:**
- Consumes: `IncidentGateway.canView/canEdit`, `DirectoryGateway.roleOf`, `RequestContext`.
- Produces: `PirAccessGuard {void requireView(IncidentId); void requireResponder(IncidentId); void requireOwnerOrAdmin(PostIncidentReview); boolean canSeeDrafts(IncidentId)}`. Viewer sees PUBLISHED only; a hidden PIR throws `NotFoundException`; Viewer writing throws `ForbiddenException`; seatless paged participant counts as Responder (FR-ADM-06).

- [ ] **Step 1: Failing tests:** `viewerGets404ForDraftAnd200ForPublished()` (ACL-001, AC12), `nonMemberGets404OnRestricted()` (ACL-102/103, GEN-107), `viewerGenerate403()` (GEN-106), `seatlessPagedParticipantActsAsResponder()` (GEN-018), `crossOrgIsNotFound()` (ACL tenancy).
- [ ] **Step 2: Run** `-Dtest=PirAccessGuardTest`. Expected: FAIL.
- [ ] **Step 3: Implement** with the gateway fakes. Check order: org match, then `canView` (404), then role (403).
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): access guard`.

Traces: specs §3.2 Inv. 5, §7 roles; test.md §2.14, GEN-106/107/018; FR-DEC-07, NFR-08.

### Task 5: Pre-fill renderers and `generate`

**Files:**
- Create: `internal/prefill/{SectionRenderer,PrefillService}.java` (one renderer per `SectionKind`), `internal/pir/{PirRepository,PirServiceImpl}.java`, `api/{PirService,PirView,PirSectionView,PirMetrics}.java`, `api/events/{PirCreated}.java`, Flyway `V2__pir.sql` (`pir`, `pir_section`, `pir_revision`, unique `(incident_id)`)
- Test: `internal/prefill/PrefillServiceTest.java`, `internal/pir/PirGenerateIT.java`

**Interfaces:**
- Consumes: all gateways (Task 1), `PirTemplateService`, `PirAccessGuard`.
- Produces: `PirService.generate(IncidentId, Optional<PirTemplateId>): PirView` and `findByIncident(IncidentId): Optional<PirView>`; `PrefillService.render(PirSectionSpec, PrefillContext): String`; `PirCreated(pirId, templateId, ownerId, dueAt?)` implementing `IncidentEvent`, `timelineVisible()` true.

- [ ] **Step 1: Failing tests (unit):** `summaryContainsTitleTypeSeverityTimesAndCurrentState()` (GEN-004), `impactListsServiceNamesNotIds()` ("Checkout", "Payments", GEN-005), `timelineOrderedAscendingIncludingPinnedManualBackdated()` (GEN-006), `timelineStableOrderOnEqualTimestamps()` (GEN-211), `participantsListRolesAndJoinedLeft()` (GEN-007), `metricsEqualTimelineValues()` TTA=4m TTM=30m TTR=2h (GEN-008), `followUpsShowTitleOwnerPriorityDueStatusLink()` (GEN-009), `freeTextUsesDefaultBody()` and `emptyDefaultBodyKeepsSection()` (GEN-010/205), `emptySourcesRenderEmptyStateText()` (GEN-204), `escapesMarkdownInjection()` for `# x <script>` and `|` (GEN-207), `unknownServiceFallsBackToPlaceholder()` (GEN-210).
- [ ] **Step 2: Failing tests (IT):** `generatesDraftWithAllSectionsInTemplateOrder()` (GEN-001, AC1), `explicitTemplateUsesItsVersion()` (GEN-002), `callsStartReviewOnce()` (GEN-003), `ownerDefaultsToIcHolder()` / `ownerFallsBackToCreatorWhenNoIc()` (GEN-012/208), `secondGenerate409()` (GEN-101), `notResolvedIs409ForInvestigatingDeclaredMitigatedDeclined()` (GEN-102..104), `afterCloseWithoutPir409()` (GEN-105, Inv. 10), `startReviewFailureRollsBackAndNoEvent()` (GEN-113), `sourceFailureDoesNotPersistPartialPir()` (GEN-114, atomic failure), `concurrentGenerateYieldsOneWinner()` (GEN-201), `inPostIncidentReviewStateWithoutPirGenerates()` (GEN-016), `optionalPirForNonRequiredSeverity()` (GEN-015), `unknownTemplate404`, `archivedTemplate409`, `otherOrgTemplate404` (GEN-108..110).
- [ ] **Step 3: Run** `-Dtest=PrefillServiceTest+PirGenerateIT`. Expected: FAIL.
- [ ] **Step 4: Implement** `PirServiceImpl.generate(IncidentId, Optional<PirTemplateId>): PirView` in one transaction: guard, state check (Resolved, or PIR-state with no PIR row), pre-fill, persist (unique constraint maps to `ConflictException`), `IncidentGateway.startReview` (skipped when already in PIR state), publish `PirCreated` + `AuditEvent(CREATED)`. Snapshot `PirMetrics` from `TimelineGateway.keyTimestamps`. Success code 200/201 per G-11: pick 201.
- [ ] **Step 5: Run.** Expected: PASS.
- [ ] **Step 6: Commit** `feat(pir): generate PIR with pre-fill`.

Traces: specs §3.2, §3.4, §4.1, §12 AC1-4,6; test.md GEN-*; FR-DOC-05, FR-DOC-04 (consumed).

### Task 6: Section editing, refresh, tags, owner, revisions

**Files:**
- Modify: `internal/pir/PirServiceImpl.java`, `api/PirService.java`
- Create: `api/events/{PirSectionEdited,PirOwnerChanged}.java`, `internal/pir/RevisionRecorder.java`
- Test: `internal/pir/PirEditIT.java`

**Interfaces:**
- Produces on `PirService`: `PirView updateSection(PirId, String sectionKey, String markdown, long expectedSectionVersion)`, `PirView refreshSection(PirId, String sectionKey, boolean force)`, `PirView setTags(PirId, Set<String>, long expectedVersion)`, `PirView setOwner(PirId, UserId, long expectedVersion)`, `List<PirRevisionView> revisions(PirId)`. Events: `PirSectionEdited(pirId, sectionKey, sectionVersion, editorId)` with `timelineVisible()=false`; `PirOwnerChanged(pirId, fromOwner, toOwner)` visible.

- [ ] **Step 1: Failing tests:** `saveSectionBumpsVersionSetsEditedFlagWritesRevisionAndAudit()` (EDIT-001), `sameIfMatchSecondSaveConflicts409()` (AC7, EDIT-101), `differentSectionsNeverConflict()` (EDIT-002), `refreshUneditedUpdatesPrefilledAt()` (EDIT-003), `refreshEditedWithoutForce409()` and `...WithForceOverwrites()` (AC5, EDIT-004/105), `setTagsNormalises()` (EDIT-005), `setOwnerPublishesPirOwnerChanged()` (EDIT-006), `revisionsListedWithReasonEdit()` (EDIT-007), `metricsStaleFlagOnKeyTimestampsUpdated()` via handler `onKeyTimestampsUpdated(IncidentId)` (EDIT-009), `refreshFromTimelineKeepsEditedSections()` (EDIT-008, L1), `editAfterPublishRejected()` (use amend; EDIT-107 boundary).
- [ ] **Step 2: Run** `-Dtest=PirEditIT`. Expected: FAIL.
- [ ] **Step 3: Implement** with `UPDATE ... WHERE version = ?` (affected rows 0 -> `ConflictException`). Section text size limit: 200 KB per section (NFR large-data fixture), over-limit `ValidationException`. Missing `If-Match` -> 400 (G-11 assumption).
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): section editing and revisions`.

Traces: specs §3.1 PirSection/PirRevision, §3.4 refresh, §5, AC5, AC7; test.md §2.4; NFR-07.

### Task 7: Blameless-free MVP publish and amend

**Files:**
- Modify: `internal/pir/PirServiceImpl.java`, `api/PirService.java`
- Create: `api/events/{PirPublished,PirAmended,PirStatusChanged}.java`
- Test: `internal/pir/PirPublishIT.java`

**Interfaces:**
- Produces: `PirView publish(PirId, long expectedVersion)`, `PirView amend(PirId, String sectionKey, String markdown, String reason)`; `PirPublished(pirId, String severityKey, Set<ServiceId> serviceIds, Set<String> tags, Set<String> factorTags, Instant dueAt, Instant publishedAt, Boolean withinDue)` timeline-visible; `PirAmended(pirId, sectionKey, reason)` visible; `PirStatusChanged(pirId, from, to)` `timelineVisible()=false` (emitted from v1 on, Task 14).

- [ ] **Step 1: Failing tests:** `publishDraftSetsPublishedFieldsClosesIncidentEmitsEvent()` (PUB-001), `adminCanPublishOnBehalf()` (PUB-003), `publishNonRequiredSeverityClosesIncident()` (PUB-004), `pirPublishedCarriesReportingFields()` (PUB-005), `closeRefusedKeepsPirUnpublishedNoEvent()` (PUB-103, AC10, Review Focus 1), `staleIfMatch409()`, `publishTwice409()`, `amendWritesAmendmentRevisionKeepsIncidentClosed()` and verifies `close` not called (PUB-006, AC11), `amendRequiresReason()` (validation), `amendOnNonPublished409`.
- [ ] **Step 2: Run** `-Dtest=PirPublishIT`. Expected: FAIL.
- [ ] **Step 3: Implement** publish as one transaction: state machine check, set fields, `IncidentGateway.close`, events after commit (outbox via Modulith event publication registry when Task 20 lands; until then `ApplicationEventPublisher` inside the transaction). `withinDue` null when `dueAt` null.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): publish closes incident, amendments`.

Traces: specs §3.3, §4, §5, AC8, AC10, AC11, AC17; test.md PUB-001..006, 101, 103; requirement §4. (Task title intentionally says MVP: `PirService.publish` honours `reviewRequired` once Task 13/14 supply it; MVP fixture is `false` everywhere.)

### Task 8: Archive read model and full-text search (FR-DOC-10)

**Files:**
- Create: `internal/archive/{ArchiveEntry,ArchiveRepository,ArchiveProjector,ArchiveSearchImpl}.java`, `api/{ArchiveSearch,ArchiveQuery,ArchiveHit}.java`, Flyway `V3__pir_archive.sql` (`tsvector` column, GIN index, weights A-D)
- Test: `internal/archive/ArchiveSearchIT.java`

**Interfaces:**
- Produces: `ArchiveSearch.search(ArchiveQuery, PageRequest): Page<ArchiveHit>`; `ArchiveQuery(Optional<String> q, Set<ServiceId> serviceIds, Set<String> severityKeys, Set<String> tags, Optional<LocalDate> from, Optional<LocalDate> to, Set<String> states, Optional<Boolean> hasPir)`; projector handlers `onIncidentDeclared`, `onIncidentStateChanged`, `onSeverityChanged`, `onDetailsUpdated`, `onAffectedServicesChanged`, `onVisibilityChanged`, `onImpactSummaryUpdated`, `onPirChanged(PirId)`.

- [ ] **Step 1: Failing tests:** `entryCreatedOnDeclare()` (ARC-001), `matchesTitleWord()` (ARC-002), `matchesImpactSummaryWithoutPir()` and `hasPirFalse` (ARC-003), `matchesPublishedPirText()` as Viewer (ARC-004), `filterByService()`, `filterBySeverityUnion()`, `filterByTagIncludesFactorTags()`, `filterByDateRangeOnDeclaredAt()` (ARC-005..008), `filtersCombineWithAnd()` (ARC-009, AC20), `restrictedHiddenFromNonMembers()` (ARC-101, AC21), `viewerDoesNotMatchDraftText()` while Responder does (ARC-102), `defaultStatesResolvedPirClosed()` and `declinedOnlyWhenStateFilterAsks()` (§3.7), `sortsByRelevanceThenDeclaredAtDesc()`, `redeliveredEventIsIdempotent()`, `fromAfterToIs400()` (ARC-104, G-11), `crossOrgIsolation()`.
- [ ] **Step 2: Run** `-Dtest=ArchiveSearchIT`. Expected: FAIL.
- [ ] **Step 3: Implement** `websearch_to_tsquery('english', :q)` with `ts_rank`; weights: A title, B PIR summary + tags, C impact + factors, D other sections. Keep two vectors (published, and draft) so Viewers query only the published one. Resolve G-16: `from`/`to` inclusive on org-local dates; tag filter lower-cased; accent-insensitive search is not promised.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): archive read model and FTS`.

Traces: specs §3.7, §6, §7 `/archive/incidents`, AC20/21; test.md §2.13; FR-DOC-10.

### Task 9: REST controllers (MVP endpoints)

**Files:**
- Create: `internal/web/{PirController,PirTemplateController,ArchiveController}.java`, request/response records
- Test: `internal/web/PirApiTest.java` (MockMvc)

**Interfaces:**
- Consumes: Tasks 3-8 services.
- Produces endpoints (base `/api/v1`): `GET|POST /incidents/{id}/pir`, `PUT /incidents/{id}/pir/sections/{key}` (`If-Match`), `POST .../sections/{key}/refresh`, `PUT .../pir/tags`, `PUT .../pir/owner`, `POST .../pir/publish` (`If-Match`), `POST .../pir/amendments`, `GET .../pir/revisions`, `GET|POST /pir/templates`, `GET|PUT|DELETE /pir/templates/{tid}`, `GET /archive/incidents`, `GET /pirs`.

- [ ] **Step 1: Failing tests:** `postPirReturnsCreatedBody()`, `putSectionWithoutIfMatchIs400()`, `putSectionConflictIs409WithApiError()` (`ApiError.code`, `traceId`), `viewerGetsDraft404()`, `viewerPostPir403()`, `templatesPostAdminOnly403ForResponder()` (§7 roles), `archiveRequiresViewerRole()`, `restrictedIncident404ForNonMember()`.
- [ ] **Step 2: Run** `-Dtest=PirApiTest`. Expected: FAIL.
- [ ] **Step 3: Implement** thin controllers, no logic. Local `@ControllerAdvice` is test-only; mapping lives in `app` (P5).
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): MVP REST API`.

Traces: specs §7; test.md API-level cases per area, ACL-*.

### Task 10: `PirQuery` and event contract tests (MVP set)

**Files:**
- Create: `internal/query/PirQueryImpl.java`, `api/{PirQuery,PirSummary,PirFilter}.java`
- Test: `internal/query/PirQueryIT.java`, `internal/events/PirEventContractTest.java`

**Interfaces:**
- Produces: `PirQuery {Optional<PirSummary> byIncident(IncidentId); Page<PirSummary> list(PirFilter, PageRequest);}` (`page(...)` is v1, Task 20). `PirFilter(Optional<PirStatus> status, Optional<UserId> ownerId, Optional<Boolean> overdue, Optional<String> severityKey)`.

- [ ] **Step 1: Failing tests:** `listFiltersByStatusOwnerSeverity()` (QRY-001..003), `listExcludesRestrictedForCaller()`, event contract: every pir event implements `IncidentEvent` with `eventId`, `orgId`, `incidentId`, `actor`; `PirSectionEdited`, `PirStatusChanged`, `PirCommentAdded`, `ContributingFactorsChanged`, `PirDueSoon`, `PirOverdue`, `PirExported` return `timelineVisible()=false`; `PirCreated`, `PirPublished`, `PirAmended`, `PirOwnerChanged` return `true` (AC26, EVT-004/006/009/010/015).
- [ ] **Step 2: Run** `-Dtest=PirQueryIT+PirEventContractTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Events not yet created are added by their own tasks; the contract test grows with them.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): PirQuery and event contracts`.

Traces: specs §4.1 `PirQuery`, §5, AC26; test.md §2.15, §3.1.

### Task 11: Frontend MVP (`features/pir`)

**Files:**
- Create under `frontend/apps/web/src/features/pir/`: `PirPage.tsx` (replace placeholder, routes `/reviews`), `ArchiveSearchPage.tsx`, `PirEditorPage.tsx`, `components/{PirHeader,PirStatusBadge,SectionEditor,MetricsCard,FollowUpActionsList,PublishDialog,PirRequiredBadge,ArchiveFilters,ArchiveResultList}.tsx`, `api.ts`
- Test: `*.test.tsx` beside each page (Testing Library)

**Interfaces:**
- Consumes: REST endpoints of Task 9; types in `packages/shared`.

- [ ] **Step 1: Failing tests:** `PirEditorPage` shows "Generate PIR" with template picker when none exists (UI-001); `SectionEditor` shows template guidance and a Refresh button; save with stale version shows conflict message (UI-104); `PublishDialog` states that publish closes the incident; `ArchiveSearchPage` keeps filters in the URL; `PirRequiredBadge` text "PIR required" vs "PIR optional - incident can be closed without one" (C5).
- [ ] **Step 2: Run** `npm test --workspace apps/web -- features/pir`. Expected: FAIL.
- [ ] **Step 3: Implement** components against `api.ts`. Responsive layout, text + icon for any warning (NFR-09/10).
- [ ] **Step 4: Run** the same plus `npm run build` in `frontend/`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir-web): PIR editor and archive search`.

Traces: specs §8; test.md §2.17 (MVP cases); NFR-09/10.

### Task 12: MVP verification gate

**Files:**
- Test: `internal/PirTenancyIT.java`, `internal/PirDegradedModeIT.java`

- [ ] **Step 1: Failing tests:** two orgs (`ORG_A`, `ORG_B`) cannot read each other's PIR, template, archive entry or tag; publish and archive search work with every non-incident gateway failing (NFR-02, PUB-205); audit event carries before/after on edit and publish (NFR-07).
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-pir -am verify`. Expected: FAIL then, after fixes, all MVP tasks green including `PirModuleStructureTest`.
- [ ] **Step 3: Fix** gaps found; no new features.
- [ ] **Step 4: Run** same. Expected: PASS.
- [ ] **Step 5: Commit** `test(pir): MVP tenancy and degraded-mode gate`.

Traces: NFR-02, NFR-07, NFR-08; test.md §2.14, §4.

---

## v1

### Task 13: Policy, business days, due dates, `PendingPir`, reminders (FR-DOC-07)

**Files:**
- Create: `internal/policy/{PirPolicy,PirPolicyServiceImpl}.java`, `api/PirPolicyService.java`, `internal/due/{BusinessDayCalculator,DueDateService,PendingPir,PendingPirRepository,ReminderJob}.java`, `api/spi/{PirReminderSender,PirReminder}.java`, `api/events/{PirDueSoon,PirOverdue}.java`, Flyway `V4__pir_policy_due.sql`
- Test: `internal/due/{BusinessDayCalculatorTest,ReminderJobTest}.java`, `internal/policy/PirPolicyServiceTest.java`

**Interfaces:**
- Produces: `BusinessDayCalculator.addBusinessDays(Instant from, int days, ZoneId zone): Instant` (algorithm: step the local date forward one day at a time counting only Mon-Fri, keep the local wall-clock time, convert back with the zone so DST is respected; start day Saturday or Sunday counts from the next Monday at the same local time, G-02 assumption); `PirPolicyService {List<PirPolicy> list(); PirPolicy upsert(PirPolicy)}`; `PirReminderSender.send(OrgId, UserId recipient, PirReminder)`; `PirReminder(kind DUE_SOON|OVERDUE, incidentTitle, dueAt, link)`.

- [ ] **Step 1: Failing tests:** `fridayFourPmPlusFiveBusinessDaysIsNextFridayFourPm()` (DUE-001, AC15), `thursdayPlusThreeIsTuesdayIgnoringHolidays()` (DUE-002, AC28), `preservesLocalTimeAcrossDstChange()` (DUE-201), `weekendResolveStartsNextBusinessDay()` (DUE-202), `defaultsPirRequiredSeveritiesAutoCreateDue5()` and `nonRequiredHaveNoDue()` (§3.1), `dueSoonSentOnceAtReminderBusinessDaysBefore()` (DUE-005), `overdueAtDueAtThenOncePerBusinessDay()` (DUE-006), `noRemindersAfterPublish()` and `noRemindersAfterCloseWithoutPir()` (DUE-007, DUE-102, AC16/25), `publishedAtWithinDueSetsWithinDueTrueIffLeDueAt()` (AC17, DUE-008/009), `severityChangeRecomputesDueUnlessPublished()`, `pendingPirTracksDueFromResolveBeforeGeneration()` (§3.6), `reopenStopsClockAndNextResolveRestarts()`, `senderFailureRetriesAndNeverBlocksPublish()` (DUE-104, NFR-02), `policyValidation()` (`dueBusinessDays >= 1`, `reminderBusinessDaysBefore < dueBusinessDays`, G-08 assumption), `publishRequiresReviewWhenPolicyReviewRequired()` (AC8 via policy).
- [ ] **Step 2: Run** `-Dtest=BusinessDayCalculatorTest+ReminderJobTest+PirPolicyServiceTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the calculator per the algorithm above, and a `@Scheduled(fixedDelay=15 min)` `ReminderJob.run()` that delegates to a testable `DueDateService.tick(Clock)`. Recipient with no PIR: policy owner fallback is the incident IC (G-01 assumption). Overdue counter is 0 at `dueAt` (G-02 assumption). Wire `reviewRequired` into `PirStateMachine.publish` (Task 2 signature unchanged). Include `dueAt` in `PirCreated` and `PirPublished`. Add `PendingPir` creation to the Resolved handler `onIncidentResolved(IncidentId, boolean pirRequired)` which also auto-creates the PIR when `autoCreate` and uses `SystemActor("pir")` (GEN-013/014/112/203/209: false alarm or `pirRequired=false` creates nothing).
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): policy, due dates and reminders`.

Traces: specs §3.1 PirPolicy, §3.6, §6, AC15-17, 25, 28, decisions G4, L4; test.md §2.3, §2.10, GEN-013/014/112/203/209; FR-DOC-07, requirement §10.

### Task 14: Review workflow (FR-DOC-06)

**Files:**
- Modify: `internal/domain/PirStateMachine.java`, `internal/pir/PirServiceImpl.java`, `api/PirService.java`
- Create: `internal/domain/PirReviewer.java`, `api/{ReviewDecision}.java`, `api/events/{PirSubmittedForReview,PirReviewRecorded}.java`, Flyway `V5__pir_reviewers.sql`
- Test: `internal/pir/PirReviewIT.java`

**Interfaces:**
- Produces: `PirView submitForReview(PirId, List<UserId> reviewers, long expectedVersion)`, `PirView recordReview(PirId, ReviewDecision decision, String note)`, `PirView withdrawReview(PirId)`; `enum ReviewDecision {PENDING, APPROVED, CHANGES_REQUESTED}`. Editing an `APPROVED` PIR returns it to `DRAFT`. `PirStatusChanged` now emitted on every transition.

- [ ] **Step 1: Failing tests:** `submitMovesToInReviewWithPendingReviewers()` (WF-001), `lastApprovalMovesToApproved()` (WF-004), `changesRequestedReturnsDraftAndResetsOthers()` (AC9, WF-005, WF-202), `withdrawReturnsToDraft()`, `submitWithNoReviewerRejected()` and `ownerCannotBeOnlyReviewer()` (Inv. 8), `onlyAssignedReviewerMayDecide403()`, `publishDraftWith ReviewRequired409()` and `publishApprovedSucceeds()` (AC8, PUB-002/101), `editApprovedReturnsDraft()` (§3.3), `statusChangedEventEmittedNotOnTimeline()` (EVT-016). Resolve G-03 with assumptions: edits in `IN_REVIEW` return it to `DRAFT`; reviewer must pass `canView`; deactivated reviewer rejected on submit.
- [ ] **Step 2: Run** `-Dtest=PirReviewIT`. Expected: FAIL.
- [ ] **Step 3: Implement** the remaining §3.3 rows in the transition table.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): review and approval workflow`.

Traces: specs §3.3, §4.1, §5, §7 review endpoints, AC8/9; test.md §2.6; FR-DOC-06.

### Task 15: Contributing factors and tag vocabulary

**Files:**
- Create: `internal/factor/{ContributingFactor,FactorServiceImpl}.java`, `internal/tag/{PirTag,PirTagServiceImpl}.java`, `api/{PirTagService,ContributingFactorView,ContributingFactorId}.java`, `api/events/ContributingFactorsChanged.java`, Flyway `V6__pir_factors_tags.sql`
- Test: `internal/factor/FactorIT.java`, `internal/tag/PirTagServiceTest.java`

**Interfaces:**
- Produces: `PirService.addFactor/updateFactor/removeFactor` (signatures from specs §4.1); `PirTagService {List<String> list(); void create(String name); void rename(String from, String to);}`; `ContributingFactorsChanged(pirId, Set<String> factorTags)` `timelineVisible()=false`.

- [ ] **Step 1: Failing tests:** `addFactorNormalisesTagsAndEmitsEvent()` (CF-001), `factorTagsAppearInPirPublishedAndArchive()` (CF-004, EVT-019), `contributingFactorsSectionRendersList()` (GEN-011), `removeFactorUpdatesFactorTags()`, `renameTagMergesVocabulary()` (G-10 assumption: unknown tags are auto-added; rename rewrites unpublished PIRs only), `tagCreateRequiresResponderRenameRequiresAdmin()`, `factorOnPublishedPir409()` (G-03 assumption).
- [ ] **Step 2: Run** `-Dtest=FactorIT+PirTagServiceTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Factor `description` is always a cause field for Task 17.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): contributing factors and tag vocabulary`.

Traces: specs §3.1, §4.1, §7 factor/tag endpoints; test.md §2.8; FR-DOC-06, FR-RPT-04.

### Task 16: Section soft locks and pushed updates (G3)

**Files:**
- Create: `internal/lock/{SectionLock,SectionLockService}.java`, `api/SectionLock.java`, `api/events/{PirSectionLocked,PirSectionUnlocked}.java`, Flyway `V7__pir_section_lock.sql`
- Modify: `PirServiceImpl.updateSection` (lock check)
- Test: `internal/lock/SectionLockIT.java`

**Interfaces:**
- Produces: `PirService.lockSection(PirId, String sectionKey): SectionLock` (also heartbeat), `unlockSection(PirId, String sectionKey, boolean takeOver)`; `SectionLock(lockedBy, lockedAt, expiresAt)`; TTL 5 minutes from last save or heartbeat, using `Clock`.

- [ ] **Step 1: Failing tests:** `lockBlocksOthersSave409AndOtherSectionEditable()` (AC27, LOCK-101), `lockExpiresAfterFiveMinutes()` with boundary (LOCK-201..203; G-04 assumption: lock valid while `now < lockedAt+5m`), `heartbeatRenews()`, `saveReleasesLock()`, `ownerOrAdminTakesOverStaleLock()` and `takeOverFreshLockByNonAdmin403()`, `lockedUnlockedEventsNotOnTimeline()` (EVT-004/005), `saveWithoutLockStillGuardedByIfMatch()` (G-04), `concurrentLockYieldsOneWinner()` (LOCK-207).
- [ ] **Step 2: Run** `-Dtest=SectionLockIT`. Expected: FAIL.
- [ ] **Step 3: Implement** with a conditional upsert on `(pir_id, section_key)`; expiry does not publish `PirSectionUnlocked` (G-04 assumption).
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): section soft locks`.

Traces: specs §3.10, §5, §7 lock endpoints, AC27; test.md §2.5; NFR-03.

### Task 17: Blameless nudges (FR-DOC-11, D6, G5)

**Files:**
- Create: `internal/blameless/{NameMatcher,BlamelessCheckImpl,DirectoryNameCache}.java`, `api/{BlamelessCheck,BlamelessWarning}.java`
- Modify: `PirServiceImpl.updateSection` (return warnings), `PirView` (warnings field)
- Test: `internal/blameless/{NameMatcherTest,BlamelessCheckIT}.java`

**Interfaces:**
- Produces: `NameMatcher.match(String text, Collection<DirectoryUser> users): List<Match>` (`matchedText, offset, userId`); `BlamelessCheck.check(PirId): List<BlamelessWarning>`; `BlamelessWarning(String fieldRef, String matchedText, int offset, UserId userId)` with `offset` in UTF-16 chars (G-06 assumption).

- [ ] **Step 1: Failing tests:** `fullNameInFactorWarns()` "Ana López" (BL-001, AC13), `publishStillSucceedsWithWarning()` (PUB-008), `atMentionWarns()` and `firstNameAloneDoesNotWarn()` "Will", "Mark" (BL-004/101, AC23), `nonCauseSectionNoWarning()` (BL-102, AC14), `caseAndAccentInsensitive()` "ana lopez", `wholeWordOnly()`, `jo O'Neil` straight and curly apostrophe (BL-20x), `deactivatedUserNotMatched()` "Dee Gone", `otherOrgUserNotMatched()` "Bob Stone", `nameInCodeBlockMatches()` (G-06 assumption: matches everywhere), `cacheRefreshesOnUserCreatedUpdatedDeactivated()` handler tests, `checkEndpointAndSaveResponseReturnSameWarnings()`.
- [ ] **Step 2: Run** `-Dtest=NameMatcherTest+BlamelessCheckIT`. Expected: FAIL.
- [ ] **Step 3: Implement** matching on NFKD-normalised, lower-cased text with whole-word boundaries, mapping offsets back to the original string; candidates are display name and first+last name only, never a bare first name. Warnings are computed, never stored.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): blameless name nudges`.

Traces: specs §3.5, Inv. 4, AC13/14/23; test.md §2.9; FR-DOC-11.

### Task 18: Comments (FR-DOC-06)

**Files:**
- Create: `internal/comment/{PirComment,PirCommentServiceImpl}.java`, `api/{PirCommentService,PirCommentView,PirCommentId}.java`, `api/events/PirCommentAdded.java`, Flyway `V8__pir_comments.sql`
- Test: `internal/comment/PirCommentIT.java`

**Interfaces:**
- Produces: `PirCommentService {PirCommentView add(PirId, Optional<String> sectionKey, Optional<String> quotedText, Optional<PirCommentId> parent, String body); void resolve(PirId, PirCommentId); List<PirCommentView> list(PirId, boolean includeResolved);}`. One reply level only.

- [ ] **Step 1: Failing tests:** `addAnchoredCommentEmitsNonTimelineEvent()` (CMT-001), `replyToReplyRejected()` (one level), `resolveSetsResolvedByAndAt()`, `listHidesResolvedByDefault()`, `emptyBodyRejected()` (CMT-102), `viewerCannotComment403()`, `commentOnPublishedAllowed?` resolved as: allowed for Responders (G-03 assumption, CMT-202).
- [ ] **Step 2: Run** `-Dtest=PirCommentIT`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): PIR comments`.

Traces: specs §3.1 PirComment, §4.1, §7; test.md §2.11; FR-DOC-06.

### Task 19: Exports and restricted-export rule (FR-DOC-08, B8)

**Files:**
- Create: `internal/export/{MarkdownRenderer,PdfRenderer,PirExportServiceImpl}.java`, `api/{PirExportService,ExportFile,ExternalExport,FileFormat,DocTarget}.java`, `api/spi/{PirDocExporter,PirExportDocument,ExternalDocRef}.java`, `api/events/PirExported.java`, Flyway `V9__pir_exports.sql` (stores `ExternalDocRef` per PIR and target)
- Test: `internal/export/PirExportIT.java` (with `FakePirDocExporter`)

**Interfaces:**
- Produces: `ExportFile exportFile(PirId, FileFormat)` (`MARKDOWN`, `PDF`); `ExternalExport exportExternal(PirId, DocTarget, boolean acknowledgeRestricted)`; `enum DocTarget {CONFLUENCE, GOOGLE_DOCS, NOTION}`; `PirExported(pirId, format|target, externalUrl, restricted)` `timelineVisible()=false`. PDF library: choose one that is already managed by Boot BOM or add `openhtmltopdf` (decision for the implementer; record it in the commit).

- [ ] **Step 1: Failing tests:** `markdownHasAllSectionsInTemplateOrder()` (EXP-001, AC18), `pdfContainsSameText()` (EXP-002), `confluenceExportUpdatesSameExternalDocRef()` (EXP-005, AC19), `exporterFailureLeavesPirUnchangedAndReturnsError()` (EXP-103), `restrictedExportByNonViewer404()` (AC24; resolves G-13 to 404 to match AC24 and not leak), `restrictedExportMemberWithoutAckIs409RestrictedExportNotAcknowledged()`, `restrictedExportWithAckSucceedsWritesAuditRestrictedTrue()` (EXP-008/009), `markdownDownloadFollowsViewRules()`, `noExporterForTargetReturnsDomainError()` (EXP-107, G-14 assumption: 409 `EXPORT_TARGET_UNAVAILABLE`), `followUpStatusSnapshottedAtExportTime()`, `exportNeverBlocksPublish()`.
- [ ] **Step 2: Run** `-Dtest=PirExportIT`. Expected: FAIL.
- [ ] **Step 3: Implement** with CommonMark to HTML to PDF; target options hidden when no `PirDocExporter` bean exists (list via `GET .../export/targets`).
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): exports with restricted-incident rule`.

Traces: specs §3.9, §4.1-4.2, §7 export endpoints, AC18/19/24; test.md §2.12; FR-DOC-08, NFR-06/08.

### Task 20: Cross-module adapters, event listeners, `PastIncidentSource`, `PirQuery.page`

**Blocked on:** the owning modules publishing `api` types and events (incident, context, timeline, people, actions, catalog, admin). Re-check before starting; do each sub-step per available module.

**Files:**
- Modify: `backend/firebreak-pir/pom.xml` (add dependencies on each owning module as it becomes available), `backend/pom.xml` only if module order requires it
- Create: `internal/adapter/*Adapter.java` (one per port), `internal/listener/PirEventListeners.java` (`@ApplicationModuleListener` delegating to handlers from Tasks 6, 8, 13, 17), `internal/spi/PastIncidentSourceImpl.java`
- Modify: `api/PirQuery.java` (add `PirSummaryPage page(OrgId, Optional<String> cursor, int size)`)
- Test: `internal/adapter/*ContractTest.java`, `internal/spi/PastIncidentSourceIT.java`

**Interfaces:**
- Produces: `PastIncidentSourceImpl.findSimilar(...)` per `context.api.spi.PastIncidentSource` (same org, Resolved/PIR/Closed, last 12 months, `canView(viewer)`, returns score, reasons, PIR summary, link); listeners for events in specs §6.

- [ ] **Step 1: Failing tests:** each adapter returns the data shape the matching owning-module stub promises (contract test per port); `findSimilarFiltersRestrictedAndOlderThan12Months()` (QRY-102..105, 201 boundary assumption: inclusive 12 calendar months); `draftSummariesHiddenFromViewers` (G-18 assumption); `pageIsStableCursorAndIncludesRestrictedAsSystemRead()` (H4, QRY-202); redelivered events idempotent (EVT-1xx); `PirModuleStructureTest` still passes with the new dependencies; `onOrgCreatedSeedsDefaultTemplate`.
- [ ] **Step 2: Run** `backend/mvnw -pl firebreak-pir -am test`. Expected: FAIL.
- [ ] **Step 3: Implement** adapters and listeners. Switch event publication to the Modulith event publication registry if persistence is available.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): wire adapters, listeners and PastIncidentSource`.

Traces: specs §4.3, §4.4, §6, §9; test.md §2.15, §3.2; FR-CTX-08, decisions H4, L1.

### Task 21: Frontend v1

**Files:**
- Create under `frontend/apps/web/src/features/pir/components/`: `PresenceIndicator`, `ContributingFactorsPanel`, `BlamelessWarnings`, `CommentsSidebar`, `ReviewPanel`, `ExportMenu`, `RestrictedExportWarning`, `DueDateBadge`, `PirTemplatesSettings`, `PirPolicySettings`, `PirTagsSettings` (+ tests)

- [ ] **Step 1: Failing tests:** `BlamelessWarnings` shows "Warning only - you can still publish" with icon and text (UI-007/008); `PresenceIndicator` shows "Ana is editing" and the section is read-only (UI-006); `ExportMenu` hides external targets without exporter and for non-members of restricted incidents, and opens `RestrictedExportWarning` first (UI-009, UI-103); `PirPage` shows tabs "My PIRs", "Awaiting my review", "Overdue" (G-17 assumption: add `reviewerId` filter to `GET /pirs`; extend `PirFilter` in Task 10 types); axe-core reports no violations.
- [ ] **Step 2: Run** `npm test --workspace apps/web -- features/pir`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** tests and `npm run build`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir-web): v1 editor features`.

Traces: specs §8; test.md §2.17; NFR-10.

---

## Later

### Task 22: AI-drafted narrative (FR-DOC-09)

**Files:**
- Create: `api/spi/{PirNarrativeDrafter,NarrativeDraft,TimelineEntryRef}.java`, `internal/ai/AiDraftService.java`; modify `PirServiceImpl` (`acceptAiDraft`, publish guard), `PirController` (`POST .../ai-draft`, `.../accept-ai-draft`)
- Test: `internal/ai/AiDraftIT.java` (with `FakePirNarrativeDrafter`)

**Interfaces:**
- Produces: `PirService.acceptAiDraft(PirId, String sectionKey): PirView`; `PirNarrativeDrafter.draft(OrgId, IncidentId, List<TimelineEntryRef>): NarrativeDraft`.

- [ ] **Step 1: Failing tests:** `draftedSectionMarkedAiDraft()` (AI-002), `publishWithUnacceptedAiSection409NamingSection()` (AC22, AI-101, AI-203), `editingClearsAiDraftFlag`, `acceptClearsFlag`, `noDrafterAvailableHidesAction` (G-15 assumption: 409), `acceptOnNonAiSection409`, `aiDraftNeverBlocksOtherFlowsWhenDrafterFails()` (AI-103, NFR-02).
- [ ] **Step 2: Run** `-Dtest=AiDraftIT`. Expected: FAIL.
- [ ] **Step 3: Implement.** Re-drafting an edited section needs `force` semantics like refresh (G-15 assumption).
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(pir): AI draft guard and acceptance`.

Traces: specs §3.2 Inv. 7, §4.2, AC22; test.md §2.16; FR-DOC-09. `AiDraftBanner` frontend component is added in this task.

---

## Final gate

### Task 23: Non-functional and architecture verification

**Files:**
- Test: `internal/nfr/{PirArchitectureTest,ArchiveScaleIT,SectionPushLatencyTest}.java`

- [ ] **Step 1: Failing tests:** ArchUnit `apiDoesNotDependOnInternal` and no class outside `com.firebreak.pir` references `pir.internal` (Modulith `verify()`); archive p95 < 2 s with 100,000 entries per org (NFR-03/05, NFR-004); 50 sections x 200 KB PIR saves and loads (NFR-005); edit-to-event latency < 2 s in-process (NFR-001, full push latency verified end-to-end with `app`); retention handler `onRetentionPolicyChanged` removes PIRs, revisions, comments and archive entries for removed incidents (NFR-11, ARC-212; G-22 assumption: `ExternalDocRef` rows deleted, exported copies untouched).
- [ ] **Step 2: Run** `backend/mvnw verify`. Expected: FAIL then PASS after fixes.
- [ ] **Step 3: Fix** findings only.
- [ ] **Step 4: Run** `backend/mvnw verify` and `npm run build` in `frontend/`. Expected: PASS.
- [ ] **Step 5: Commit** `test(pir): NFR and architecture gate`.

Traces: specs §10; test.md §4, NFR-*; NFR-02/03/05/06/07/08/11.

---

## Self-review

- Coverage: specs §3.1-3.10 (Tasks 2-6, 13-17), §4.1 (every interface method has a task; `PirTemplateService` T3, `PirPolicyService` T13, `PirTagService` T15), §4.2 SPIs (T13, T19, T22), §4.3 (T20), §5 events (T5-T7, T10, T13-T19), §6 consumed events (handlers T6, T8, T13, T17; listener wiring T20), §7 REST (T9 plus per-feature controller additions inside T13-T19 and T22), §8 frontend (T11, T21, T22), ACs 1-28 all mapped in tasks above.
- Controller additions for v1/Later endpoints are added in the task that owns the behaviour, extending `PirApiTest`.
- Types: `PirService` methods accumulate across Tasks 5, 6, 7, 14, 15, 16, 22 with the exact specs §4.1 signatures; `PirStateMachine.publish(PostIncidentReview, boolean reviewRequired)` is defined in Task 2 and unchanged afterward.
