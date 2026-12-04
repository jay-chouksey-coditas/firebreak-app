# firebreak-pir — Tasks

Purpose: Post-Incident Review module: template-driven PIR generation with pre-fill, editing, publish-closes-incident, review workflow, due dates/reminders, contributing factors, exports, blameless nudges, and the searchable incident archive.

Sources: `requirement.md` (FR-DOC-05..11, FR-ADM-01, §4, §8, §10), `backend/firebreak-pir/specs.md`, `backend/firebreak-pir/plan.md`, `backend/firebreak-pir/test.md` (IDs `TC-PIR-<AREA>-NNN`; areas GEN, TPL, POL, EDIT, LOCK, WF, PUB, CF, BL, DUE, CMT, EXP, ARC, ACL, QRY, AI, UI, EVT).

Phasing per specs §11 / plan: MVP = T01-T12, v1 = T13-T21, Later = T22, final gate T23. Backend commands use `backend/mvnw`; frontend `npm`.

## Status snapshot

Exists (scaffold only):
- [x] `backend/firebreak-pir/pom.xml` (depends on `firebreak-common`, `spring-modulith-api`), registered in `backend/pom.xml`
- [x] Packages `com.firebreak.pir` (`package-info`), `.api` (`@NamedInterface("api")`), `.internal` (`package-info`)

Missing:
- [ ] Everything functional: no classes, tests, resources or migrations
- [ ] `firebreak-common` shared types (`OrgId`, `UserId`, `IncidentId`, `Actor`, `IncidentEvent`, `AuditEvent`, `RequestContext`, exception hierarchy, `ApiError`, `eventId()`/`orgId()` on `DomainEvent`): only `DomainEvent.occurredAt()` exists
- [ ] `incident`, `context`, `timeline`, `people`, `actions`, `catalog`, `admin` are empty scaffolds, so there are no `api` types to call
- [ ] Frontend `features/pir` (placeholder only)

## Prerequisites / cross-module dependencies

Decisions to confirm before T01 (plan P1-P5):
- P1 common types: owned by common owner; T01 adds only minimal records/interfaces if not merged yet, and flags them.
- P2 ports (`pir.internal.port`) instead of module dependencies (scaffold rule: `pir -> common` only) until the owning module has an `api`.
- P3 persistence: JDBC + Flyway under `db/migration/pir/`, `pir_` table prefix; confirm shared Flyway locations with `app` owner.
- P4 `Page<T>` / `PageRequest` defined in `pir.api`. P5 controllers in `pir.internal.web`; exception-to-HTTP mapping is `app`'s job.

Needed from other modules (real adapters in T20): `incident` (snapshot, `canView/canEdit`, `startReview`, `close`, events), `context` (impact, current state, `PastIncidentSource` SPI contract), `timeline` (entries, key timestamps), `people` (participants, role holders), `actions` (follow-ups, create), `catalog` (service names), `admin` (users, settings, roles, retention, org-created), `integrations` (implements `PirDocExporter`, `PirReminderSender`).

Provides to others:
- `PirService`, `PirQuery` (`byIncident`, `list`, `page`), `ArchiveSearch`, `PirTemplateService`, `PirPolicyService`, `PirTagService`, `PirCommentService`, `PirExportService`.
- SPIs: `PirDocExporter`, `PirReminderSender`, `PirNarrativeDrafter`; implements `context.api.spi.PastIncidentSource`.
- Events (`api.events`): `PirCreated`, `PirPublished`, `PirAmended`, `PirOwnerChanged` (timeline-visible); `PirSectionEdited`, `PirStatusChanged`, `PirCommentAdded`, `ContributingFactorsChanged`, `PirDueSoon`, `PirOverdue`, `PirExported`, `PirSectionLocked/Unlocked`, `PirSubmittedForReview`, `PirReviewRecorded` (not timeline-visible). `PirPublished` carries reporting fields (FR-RPT-04 data).

## Tasks

- [ ] **PIR-T01 Module wiring, shared kernel, ports** [MVP]
  - Requirements: enabler (scaffold rules, NFR-04 clock).
  - Depends on: common owner (P1).
  - Deliverables: pom deps (jdbc, web, flyway, postgresql, test, Testcontainers); `PirId`, `PirTemplateId`, `PirStatus`, `SectionKind`, `Page`, `PageRequest`; seven gateway ports; test fakes (`FakeIncidentGateway` with switchable failure, fixtures INC-1..INC-8); `PirModuleStructureTest`.
  - Tests: `PirModuleStructureTest.modulesVerify`, `PirIdTest`; fixtures per test.md §1.5.
  - Done when: `backend/mvnw -pl firebreak-pir -am verify` passes.

- [ ] **PIR-T02 PIR domain core, status machine, tag normaliser** [MVP]
  - Requirements: FR-DOC-05, Inv. 2/3/6.
  - Depends on: T01.
  - Deliverables: `PostIncidentReview`, `PirSection`, `PirRevision`, `TagNormalizer`, `PirStateMachine.publish(pir, reviewRequired)` (MVP transition rows).
  - Tests: TC-PIR-EDIT-005, PUB-001/101 (unit parts).
  - Done when: `backend/mvnw -pl firebreak-pir test -Dtest=PirStateMachineTest+TagNormalizerTest+PostIncidentReviewTest` passes.

- [ ] **PIR-T03 Templates and seeded default** [MVP]
  - Requirements: FR-ADM-01, FR-DOC-05.
  - Depends on: T01.
  - Deliverables: `PirTemplateService` (+ versioned immutable rows, default flag, archive), `DefaultTemplateSeeder` (`createDefaultFor(OrgId)`), `V1__pir_templates.sql`.
  - Tests: TC-PIR-TPL-001..007/105, GEN-017.
  - Done when: `-Dtest=PirTemplateServiceTest` passes (Docker for Testcontainers).

- [ ] **PIR-T04 Access guard (restricted incidents, roles)** [MVP]
  - Requirements: FR-DEC-07, NFR-08, FR-ADM-06 (seatless paged participant = Responder).
  - Depends on: T01.
  - Deliverables: `PirAccessGuard` (`requireView`, `requireResponder`, `requireOwnerOrAdmin`, `canSeeDrafts`); order org match, `canView` (404), role (403).
  - Tests: TC-PIR-ACL-001/102/103, GEN-018/106/107.
  - Done when: `-Dtest=PirAccessGuardTest` passes.

- [ ] **PIR-T05 Pre-fill renderers and `generate`** [MVP]
  - Requirements: FR-DOC-05, FR-DOC-04 (consumed metrics).
  - Depends on: T02, T03, T04.
  - Deliverables: `PrefillService` + renderer per `SectionKind`, `PirRepository`, `PirService.generate`/`findByIncident`, `PirView`, `PirMetrics`, `PirCreated`, `V2__pir.sql` (unique `incident_id`); atomic generate incl. `startReview`.
  - Tests: TC-PIR-GEN-001..018 (unit + IT), 101..114, 201..211.
  - Done when: `-Dtest=PrefillServiceTest+PirGenerateIT` passes (one PIR under concurrency).

- [ ] **PIR-T06 Section editing, refresh, tags, owner, revisions** [MVP]
  - Requirements: FR-DOC-05, NFR-07 (audit).
  - Depends on: T05.
  - Deliverables: `updateSection` (`If-Match` version), `refreshSection(force)`, `setTags`, `setOwner`, `revisions`; `PirSectionEdited`, `PirOwnerChanged`, `RevisionRecorder`; 200 KB section limit; metrics-stale handler.
  - Tests: TC-PIR-EDIT-001..009, 101, 105, 107.
  - Done when: `-Dtest=PirEditIT` passes.

- [ ] **PIR-T07 MVP publish and amend** [MVP]
  - Requirements: FR-DOC-05, requirement §4 (publish closes incident), NFR-07.
  - Depends on: T06.
  - Deliverables: `PirService.publish(expectedVersion)` (calls `IncidentGateway.close`), `amend(sectionKey, markdown, reason)`, `PirPublished`, `PirAmended`, `PirStatusChanged` (emitted from T14).
  - Tests: TC-PIR-PUB-001..006, 101, 103 (close failure keeps PIR unpublished, no event).
  - Done when: `-Dtest=PirPublishIT` passes.

- [ ] **PIR-T08 Archive read model and full-text search** [MVP]
  - Requirements: FR-DOC-10, FR-DEC-07.
  - Depends on: T05, T07.
  - Deliverables: `ArchiveSearch.search`, `ArchiveQuery`, `ArchiveHit`, projector handlers, `V3__pir_archive.sql` (tsvector GIN, weights A-D, separate published vs draft vectors).
  - Tests: TC-PIR-ARC-001..009, 101..104, AC20/21.
  - Done when: `-Dtest=ArchiveSearchIT` passes.

- [ ] **PIR-T09 REST controllers (MVP endpoints)** [MVP]
  - Requirements: FR-DOC-05, FR-DOC-10, FR-ADM-01.
  - Depends on: T03-T08.
  - Deliverables: `PirController`, `PirTemplateController`, `ArchiveController` under `/api/v1` (pir CRUD, sections, refresh, tags, owner, publish, amendments, revisions, templates, `/archive/incidents`, `/pirs`).
  - Tests: MockMvc cases per area, ACL-*.
  - Done when: `-Dtest=PirApiTest` passes.

- [ ] **PIR-T10 `PirQuery` and event contract tests (MVP set)** [MVP]
  - Requirements: FR-DOC-05, NFR-07 (events/audit).
  - Depends on: T05-T07.
  - Deliverables: `PirQuery.byIncident`/`list`, `PirSummary`, `PirFilter`; `PirEventContractTest` (every event is `IncidentEvent`; `timelineVisible` per spec §5).
  - Tests: TC-PIR-QRY-001..003, EVT-004/006/009/010/015, AC26.
  - Done when: `-Dtest=PirQueryIT+PirEventContractTest` passes.

- [ ] **PIR-T11 Frontend MVP (`features/pir`)** [MVP]
  - Requirements: FR-DOC-05, FR-DOC-10, NFR-09, NFR-10.
  - Depends on: T09; `packages/shared` types.
  - Deliverables: `PirPage`, `ArchiveSearchPage`, `PirEditorPage`, components (header, status badge, section editor, metrics card, follow-up list, publish dialog, PIR-required badge, archive filters/results), `api.ts`.
  - Tests: TC-PIR-UI MVP cases (UI-001, UI-104).
  - Done when: `npm test --workspace apps/web -- features/pir` and `npm run build` in `frontend/` pass.

- [ ] **PIR-T12 MVP verification gate** [MVP]
  - Requirements: NFR-02, NFR-07, NFR-08.
  - Depends on: T01-T11.
  - Deliverables: `PirTenancyIT`, `PirDegradedModeIT` (publish/archive work with all non-incident gateways failing).
  - Tests: ACL tenancy, PUB-205, test.md §4.
  - Done when: `backend/mvnw -pl firebreak-pir -am verify` passes, all MVP tasks green.

- [ ] **PIR-T13 Policy, business days, due dates, `PendingPir`, reminders** [v1]
  - Requirements: FR-DOC-07, requirement §10 (G4, L4).
  - Depends on: T07, T06; `PirReminderSender` (impl by `integrations`).
  - Deliverables: `PirPolicyService`, `BusinessDayCalculator` (Mon-Fri, org zone, DST-safe), `DueDateService`/`ReminderJob`, `PendingPir`, `PirReminderSender` SPI, `PirDueSoon`/`PirOverdue`, auto-create on Resolved handler, `reviewRequired` wired into publish, `V4__pir_policy_due.sql`.
  - Tests: TC-PIR-DUE-001..009/102/104/201/202, POL-*, GEN-013/014/112/203/209, AC15-17/25/28.
  - Done when: `-Dtest=BusinessDayCalculatorTest+ReminderJobTest+PirPolicyServiceTest` passes.

- [ ] **PIR-T14 Review workflow** [v1]
  - Requirements: FR-DOC-06.
  - Depends on: T07, T13 (policy `reviewRequired`).
  - Deliverables: `submitForReview`, `recordReview`, `withdrawReview`, `ReviewDecision`, `PirReviewer`, `PirSubmittedForReview`, `PirReviewRecorded`, `PirStatusChanged` on every transition, `V5__pir_reviewers.sql`.
  - Tests: TC-PIR-WF-001..005/202, PUB-002/101, EVT-016, AC8/9.
  - Done when: `-Dtest=PirReviewIT` passes.

- [ ] **PIR-T15 Contributing factors and tag vocabulary** [v1]
  - Requirements: FR-DOC-06, FR-RPT-04 (data from v1).
  - Depends on: T06, T07.
  - Deliverables: `addFactor/updateFactor/removeFactor`, `PirTagService`, `ContributingFactorsChanged`, `V6__pir_factors_tags.sql`; factor tags in `PirPublished` and archive.
  - Tests: TC-PIR-CF-001..004, GEN-011, EVT-019.
  - Done when: `-Dtest=FactorIT+PirTagServiceTest` passes.

- [ ] **PIR-T16 Section soft locks and pushed updates** [v1]
  - Requirements: FR-DOC-06, NFR-03, NFR-05 (decision G3).
  - Depends on: T06.
  - Deliverables: `lockSection` (heartbeat), `unlockSection(takeOver)`, 5-minute TTL on `Clock`, `PirSectionLocked/Unlocked`, `V7__pir_section_lock.sql`.
  - Tests: TC-PIR-LOCK-101/201..203/207, EVT-004/005, AC27.
  - Done when: `-Dtest=SectionLockIT` passes.

- [ ] **PIR-T17 Blameless nudges** [v1]
  - Requirements: FR-DOC-11 (D6, G5).
  - Depends on: T06, T15 (factor description is a cause field).
  - Deliverables: `NameMatcher` (NFKD, whole-word, full names and @mentions only), `BlamelessCheck.check`, `BlamelessWarning`, `DirectoryNameCache`, warnings on `PirView`/save response; never blocks publish.
  - Tests: TC-PIR-BL-001/004/101/102/20x, PUB-008, AC13/14/23.
  - Done when: `-Dtest=NameMatcherTest+BlamelessCheckIT` passes.

- [ ] **PIR-T18 Comments** [v1]
  - Requirements: FR-DOC-06.
  - Depends on: T06.
  - Deliverables: `PirCommentService` (add/resolve/list, one reply level), `PirCommentAdded`, `V8__pir_comments.sql`.
  - Tests: TC-PIR-CMT-001/102/202.
  - Done when: `-Dtest=PirCommentIT` passes.

- [ ] **PIR-T19 Exports and restricted-export rule** [v1]
  - Requirements: FR-DOC-08 (B8), NFR-06, NFR-08.
  - Depends on: T07; `PirDocExporter` SPI (impl by `integrations`).
  - Deliverables: `PirExportService` (`exportFile` MARKDOWN/PDF, `exportExternal`), `MarkdownRenderer`, `PdfRenderer`, `PirExported`, `ExternalDocRef` storage, `V9__pir_exports.sql`; restricted incident acknowledgement rule.
  - Tests: TC-PIR-EXP-001/002/005/008/009/103/107, AC18/19/24.
  - Done when: `-Dtest=PirExportIT` passes.

- [ ] **PIR-T20 Cross-module adapters, listeners, `PastIncidentSource`, `PirQuery.page`** [v1; blocked on owner modules' `api`]
  - Requirements: FR-CTX-08, FR-RPT-04 (via `page`), FR-DEC-07 (decisions H4, L1).
  - Depends on: T08, T13, T17; `incident`, `context`, `timeline`, `people`, `actions`, `catalog`, `admin` APIs.
  - Deliverables: pom dependencies per available module, one adapter per port, `PirEventListeners` (`@ApplicationModuleListener`), `PastIncidentSourceImpl` (same org, 12 months, `canView`), `PirQuery.page` (stable cursor), org-created template seeding, Modulith event publication registry.
  - Tests: TC-PIR-QRY-102..105/201/202, EVT-1xx, adapter contract tests, `PirModuleStructureTest`.
  - Done when: `backend/mvnw -pl firebreak-pir -am test` passes with the new dependencies.

- [ ] **PIR-T21 Frontend v1** [v1]
  - Requirements: FR-DOC-06/07/08/11, NFR-10.
  - Depends on: T13-T19.
  - Deliverables: `PresenceIndicator`, `ContributingFactorsPanel`, `BlamelessWarnings`, `CommentsSidebar`, `ReviewPanel`, `ExportMenu`, `RestrictedExportWarning`, `DueDateBadge`, settings pages (templates, policy, tags); `reviewerId` filter on `GET /pirs`.
  - Tests: TC-PIR-UI-006..009/103; axe-core clean.
  - Done when: `npm test --workspace apps/web -- features/pir` and `npm run build` pass.

- [ ] **PIR-T22 AI-drafted narrative** [later]
  - Requirements: FR-DOC-09.
  - Depends on: T07, T20; `PirNarrativeDrafter` implementation (`context`/AI).
  - Deliverables: `PirNarrativeDrafter` SPI, `AiDraftService`, `acceptAiDraft`, publish guard on unaccepted AI sections, endpoints `ai-draft` and `accept-ai-draft`, `AiDraftBanner`.
  - Tests: TC-PIR-AI-002/101/103/203, AC22.
  - Done when: `-Dtest=AiDraftIT` passes.

- [ ] **PIR-T23 Non-functional and architecture verification** [v1 final gate]
  - Requirements: NFR-02/03/05/06/07/08/11.
  - Depends on: T01-T21 (T22 when built).
  - Deliverables: `PirArchitectureTest`, `ArchiveScaleIT` (100,000 entries p95 < 2 s), `SectionPushLatencyTest`, retention handler `onRetentionPolicyChanged`.
  - Tests: test.md §4, ARC-212.
  - Done when: `backend/mvnw verify` and `npm run build` in `frontend/` pass.

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-DOC-05 | T02, T03, T05, T06, T07, T09, T11 |
| FR-DOC-10 | T08, T09, T11 |
| FR-ADM-01 (PIR templates) | T03, T09 |
| FR-DOC-06 | T14 (review), T15 (factors), T16 (co-editing), T18 (comments), T21 |
| FR-DOC-07 | T13, T21 |
| FR-DOC-08 | T19, T21 |
| FR-DOC-11 | T17, T21 |
| FR-CTX-08 | T20 |
| FR-DOC-09 | T22 |
| FR-RPT-04 | T15 (data), T20 (`page`) |
| FR-DEC-07 / NFR-08 | T04, T08, T12, T19, T20 |
| NFR-02 | T12, T13, T19, T23 |
| NFR-03 / NFR-05 | T08, T16, T23 |
| NFR-06 | T19, T23 |
| NFR-07 | T06, T07, T12, T23 |
| NFR-09 / NFR-10 | T11, T21 |
| NFR-11 | T23 |

Gaps: none among specs.md §2 FRs. Notes: FR-DOC-04 is consumed (pre-fill metrics) in T05, not owned.

## Out of scope / deferred

- Full push transport (WebSocket/SSE) and cross-node latency: `firebreak-app` (T23 only checks in-process edit-to-event latency).
- Exception-to-HTTP mapping: `app` (P5); local `@ControllerAdvice` is test-only.
- Credentials and external API calls for exports: `integrations` (pir stores none).
- Accent-insensitive archive search is not promised (G-16 assumption).
- Reporting trends (FR-RPT-04 aggregation) belong to `reporting`.

## Open items

- Plan assumptions from test.md §7 (G-01..G-22): examples: G-01 reminder recipient fallback is the IC, G-02 overdue counter 0 at `dueAt` and weekend start rule, G-03 edits in `IN_REVIEW` return to DRAFT and factors/comments on PUBLISHED, G-04 lock valid while `now < lockedAt+5m` and expiry emits no event, G-06 name matcher also matches inside code blocks, G-07 archived/default templates, G-11 missing `If-Match` -> 400 and `generate` returns 201, G-13 restricted export by non-viewer -> 404, G-14 `EXPORT_TARGET_UNAVAILABLE` 409, G-15 no drafter -> 409, G-17 `reviewerId` filter, G-22 retention of `ExternalDocRef`.
- PDF library choice (Boot BOM or `openhtmltopdf`) left to implementer (T19).
- Decisions referenced: B8, C5, G2-G5, H4, L1, L4 (docs/open-questions.md).
- Plan T07 is titled "Blameless-free MVP publish" but contains no blameless logic (naming oddity).
