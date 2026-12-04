# firebreak-actions — Tasks

Purpose: backend for live actions, checklists (templates + per-incident instances) and follow-up actions with two-way tracker sync, so no action item is lost (G4).

Sources: `requirement.md` §5.5 (FR-ACT-01..07), `backend/firebreak-actions/specs.md`, `plan.md` (task order, decisions G-*), `test.md` (TC-ACT-* IDs). Commands run from `backend/`.

## Status snapshot

- Exists: module registered in `backend/pom.xml`; `firebreak-actions/pom.xml` (common + modulith-api only); packages with `package-info.java` (`com.firebreak.actions`, `.api` `@NamedInterface("api")`, `.internal`); Maven enforcer, `mvnw`, `firebreak-app` boot class and Modulith boundary test.
- Missing: all Java classes, tests, resources and `src/test`; `firebreak-common` has only `DomainEvent` (no ids, `Actor`, `IncidentEvent`, `AuditEvent`, exceptions, `ApiError`, `RequestContext`); owner modules (admin, incident, people, catalog, context, comms, statuspage) are empty scaffolds; no JPA/Flyway/PostgreSQL/Testcontainers anywhere; `integrations` has no tracker implementations.
- Frontend (`frontend/apps/web/src/features/actions/`, `TC-ACT-UI-*`, BRD-004..006/010, LIFE-002) is out of scope here.

## Prerequisites / cross-module dependencies

- Needs first: `firebreak-common` shared types (T01); Docker for Testcontainers (T02).
- Consumer-side ports (faked until owners exist): `IncidentPort` (incident access/state), `DirectoryPort` (admin users/teams/tz/contacts), `PeopleFactsPort`, `CommsFactsPort`, `StatusPageFactsPort`, `HypothesisPort` (context, T15), `CatalogPort` (catalog, T18), `CallerPort`.
- Real wiring blocked on owner `api` packages: incident, admin, people, comms, statuspage (T14); `firebreak-app` needs datasource and `spring.flyway.locations` (coordinate with app owner).
- Never depend on `integrations` (use `IssueTracker`/`ActionNotifier` SPIs) or `timeline`.
- Provides to others: `ActionService`, `ActionQuery` (PIR read, FR-DOC-05), `ChecklistService`, `ChecklistTemplateService`, `FollowUpStatsQuery` + `allFollowUpsForRebuild` (reporting), `ExternalIssueSync` (integrations webhooks), SPIs (`IssueTracker`, `ActionNotifier`), and events in `api.events` (timeline, reporting, Slack).

## Tasks

- [ ] **ACT-T01 Shared types in `firebreak-common`** [MVP]
  - Requirements: NFR-07 (audit event shape), FR-DOC-01 (IncidentEvent)
  - Depends on: none (gate: check `git log -- backend/firebreak-common`; implement only what is missing, coordinate if owned elsewhere)
  - Deliverables: ids (`OrgId, UserId, TeamId, ServiceId, IncidentId`), sealed `Actor`, `IncidentEvent`, `AuditEvent`/`AuditAction`, `DomainEvent` extension, exception hierarchy, `ApiError`, `RequestContext`
  - Tests: `CommonTypesTest` (no TC ids)
  - Done when: `./mvnw -q -pl firebreak-common -am verify` passes incl. app boundary test

- [ ] **ACT-T02 Module build, persistence stack, ports, test fixtures** [MVP]
  - Requirements: NFR-08 (supports), scaffold rules
  - Depends on: T01
  - Deliverables: pom deps (JPA, web, validation, Flyway, PostgreSQL, Testcontainers); `V1000__actions_baseline.sql`; `internal/port/*` (8 ports); test support (`ActionsTestApplication`, `PostgresContainerConfig`, `FixedClockConfig`, `Fakes`, `EventCapture`, `Fixtures` per test.md §1.5)
  - Tests: `PersistenceSmokeTest`
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest=PersistenceSmokeTest` and `./mvnw -q verify` pass; app health test still UP without DB

- [ ] **ACT-T03 API types, events and SPIs (contract only)** [MVP]
  - Requirements: FR-DOC-01, FR-ACT-01..05 (contract), NFR-07
  - Depends on: T01
  - Deliverables: ids, enums, views, commands, filters, service interfaces (specs §4), `api/spi` (`IssueTracker`, `ActionNotifier`, DTOs, exceptions), `api/events` (specs §5; `FollowUpReminderSent.timelineVisible()=false`)
  - Tests: `ApiContractTest`; contract shapes of TC-ACT-EVT (section 3)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest=ApiContractTest` and `./mvnw -q -pl firebreak-app -am test` pass

- [ ] **ACT-T04 Pure domain rules (status machine, invariants, due dates)** [MVP]
  - Requirements: FR-ACT-01, FR-ACT-05
  - Depends on: T03
  - Deliverables: `ActionStatusMachine`, `ActionRules`, `DueDates` (org time zone, `Clock`)
  - Tests: TC-ACT-STAT-104/201/202/204, FUP-101/104/105/201/202/206, UPD-203, LIVE-101..103, FUP-109
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='ActionStatusMachineTest,ActionRulesTest,DueDatesTest'` passes

- [ ] **ACT-T05 Action persistence and live-action creation** [MVP]
  - Requirements: FR-ACT-01, FR-DOC-01, NFR-07
  - Depends on: T02, T03, T04
  - Deliverables: `ActionEntity` (`@Version`), repositories, per-incident atomic counter, `requestId` idempotency table, `DefaultActionService.createLive`, `ActionEvents` (event + audit in one tx), migration `V1010`
  - Tests: TC-ACT-LIVE-001..010, 101..113, 201..210 (AC1-AC3, AC22)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest=DefaultActionServiceCreateLiveTest` passes (incl. 50-way concurrent numbering)

- [ ] **ACT-T06 Update, status change, optimistic locking** [MVP]
  - Requirements: FR-ACT-01, FR-DOC-01, NFR-07
  - Depends on: T05
  - Deliverables: `update` (diff-based single event + audit), `changeStatus`; stale version -> 409; no-ops publish nothing
  - Tests: TC-ACT-STAT-001..012, 101..108, 201..208; TC-ACT-UPD-001..005, 101..107, 201, 204, 205 (AC5, AC6)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest=DefaultActionServiceUpdateTest` passes

- [ ] **ACT-T07 Follow-ups and conversion** [MVP]
  - Requirements: FR-ACT-05, FR-DOC-05, FR-ACT-06 (data capture: `originalDueDate`, team H2)
  - Depends on: T06
  - Deliverables: `createFollowUp` (team default from owner primary team), `convertToFollowUp`; `syncTo` honoured in T11
  - Tests: TC-ACT-FUP-001..010, 101..109, 201..208; TC-ACT-CNV-001..204; TC-ACT-LNK-003 (AC3, AC4, AC23, AC24)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest=DefaultActionServiceFollowUpTest` passes (list-dependent cases FUP-007, CNV-203 finish after T08)

- [ ] **ACT-T08 ActionQuery, board ordering, follow-up list, deactivation, resolve prompt** [MVP]
  - Requirements: FR-ACT-02, FR-DOC-05, FR-ACT-01 (owner-left handling)
  - Depends on: T07
  - Deliverables: `DefaultActionQuery` (ordering, filters, `hasOpenLiveActions`, visibility predicate), `ActionDeactivationHandler`, `actions_processed_event` de-dup, migration `V1011`
  - Tests: TC-ACT-BRD-001..003, 008, 009, 011, 012, 101..103, 201, 203..207; LIFE-001, 003, 101, 201..203; STAT-207
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='DefaultActionQueryTest,ActionDeactivationHandlerTest'` passes

- [ ] **ACT-T09 Checklist templates, default seeding, instance creation** [MVP]
  - Requirements: FR-ACT-04, FR-PPL-01, FR-ADM-01
  - Depends on: T05 (ActionEvents), T02 (ports)
  - Deliverables: `AutoCompleteRule`, `TemplateMatcher`, template/checklist/item entities (unique incident+template+role), `DefaultChecklistTemplateService`, `DefaultTemplateSeeder` (5 defaults), `ChecklistTriggerService` handlers (declared, severity, role assigned/handover, status/public update), migration `V1020`
  - Tests: TC-ACT-TPL-001..007, 101..108, 201..205; TC-ACT-CHK-001, 002, 008..012, 015, 016, 018, 019, 101..103, 110, 111, 201..206, 212..216, 219 (AC9, AC11-AC14)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='TemplateMatcherTest,AutoCompleteRuleTest,DefaultChecklistTemplateServiceTest,ChecklistTriggerServiceTest'` passes; replayed events create no duplicates

- [ ] **ACT-T10 ChecklistService (attach, complete, reopen, skip, list)** [MVP]
  - Requirements: FR-ACT-04, FR-PPL-01, NFR-07
  - Depends on: T09
  - Deliverables: `DefaultChecklistService` with progress counts, conditional-UPDATE guard for concurrent ticks
  - Tests: TC-ACT-CHK-003..007, 013, 014, 017, 020, 104..109, 208..211, 217, 218, 220; AUD-002 (AC10)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest=DefaultChecklistServiceTest` passes

- [ ] **ACT-T11 Tracker link, outbound sync, outbox worker** [MVP (Jira)]
  - Requirements: FR-ACT-05
  - Depends on: T07, T06
  - Deliverables: tracker link + outbox persistence, `linkExistingIssue`, `TrackerSyncService` (createIssue, preview, unlink, resync), `OutboxWorker` (backoff, 24 h to ERROR), flag `actions.trackers.enabled=JIRA`, migration `V1030`
  - Tests: TC-ACT-TRK-001..009, 011, 101..112, 201..210; UPD-206, 207; FUP-010 (AC15, AC25)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='TrackerSyncServiceTest,OutboxWorkerTest'` passes; tracker outage never fails local writes

- [ ] **ACT-T12 Inbound sync and conflict resolution** [MVP (Jira)]
  - Requirements: FR-ACT-05
  - Depends on: T11
  - Deliverables: `ConflictResolver` (later timestamp wins, tie -> remote), `DefaultExternalIssueSync` (`applyRemoteChange`, `remoteIssueDeleted`) as `IntegrationActor("jira")`, echo suppression, warnings
  - Tests: TC-ACT-SYNC-001..010, 101..105, 201..212; AUD-004, 005 (AC16-AC18)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='ConflictResolverTest,DefaultExternalIssueSyncTest'` passes

- [ ] **ACT-T13 REST API, access control, error mapping** [MVP]
  - Requirements: FR-DEC-07, FR-ACT-01/02/04/05, FR-ADM-01, NFR-08
  - Depends on: T08, T10, T11 (endpoints for tracker link); T12 not needed
  - Deliverables: `ActionController`, `ChecklistController`, `ChecklistTemplateController`, `FollowUpController` (`GET /actions/follow-ups`), `AccessGuard`, `ApiExceptionHandler` (stopgap, only if app has none); restricted incidents -> 404
  - Tests: TC-ACT-ACC-001..007, 101..107, 201..206; LIVE-007, 113; BRD-101, 102; STS-001, 002, 102, 104, 201, 207, 208 (AC1-AC8)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='ActionControllerTest,ChecklistControllerTest,ChecklistTemplateControllerTest,AccessControlTest'` passes

- [ ] **ACT-T14 Event listeners, owner adapters, app wiring, boundary check** [MVP] (BLOCKED on owner modules)
  - Requirements: FR-DOC-01, NFR-07, FR-PPL-01, FR-ACT-04
  - Depends on: T08, T09, T13; modules incident, admin, people, comms, statuspage (`api` must exist; do unblocked parts only)
  - Deliverables: `ActionsEventListeners` (one `@ApplicationModuleListener` per consumed event, incl. `OrganisationCreated` seeding), `internal/adapter/*Adapter`, pom deps per owner, `firebreak-app` datasource + `spring.flyway.locations`
  - Tests: TC-ACT-EVT-001..009 (section 3), AUD-001..003, 101, 102, 201; CHK-001/008, BRD-204, LIFE-201, CHK-201/202 end to end
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='ActionsEventListenersTest,AuditCompletenessTest'` and `./mvnw -q verify` (incl. `ModuleStructureTest`) pass; blocked owners listed in the PR

- [ ] **ACT-T15 Hypothesis links** [v1]
  - Requirements: FR-ACT-03
  - Depends on: T06, T13; module context (`HypothesisPort`)
  - Deliverables: `link`/`unlink` on `DefaultActionService`, `HypothesisPort`, join table `actions_action_hypothesis` (`V1040`), `POST|DELETE .../links`
  - Tests: TC-ACT-LNK-001..003, 101..105, 201..204; LIVE-112 (AC21)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest=ActionLinkTest` passes

- [ ] **ACT-T16 Business days, FollowUpPolicy, reminder job** [v1]
  - Requirements: FR-ACT-06
  - Depends on: T07, T13, `ActionNotifier` SPI (T03)
  - Deliverables: `BusinessDays` (Mon-Fri, no holidays), `FollowUpPolicyEntity`, `ReminderLogEntity` (`V1050`), `ReminderJob` (hourly, per-org local date), `FollowUpPolicyService`, `GET|PUT /actions/settings`
  - Tests: TC-ACT-REM-001..009, 101..109, 201..210; FUP-008 (AC19, AC26)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='BusinessDaysTest,ReminderJobTest,SettingsControllerTest'` passes

- [ ] **ACT-T17 Completion stats and bulk read** [v1]
  - Requirements: FR-ACT-06, FR-RPT-03, NFR-08 (H4, H6)
  - Depends on: T08, T13
  - Deliverables: `StatsCalculator`, `DefaultFollowUpStatsQuery`, `allFollowUpsForRebuild` (system caller only), `GET /actions/follow-ups/stats`
  - Tests: TC-ACT-STS-003..011, 101..103, 202..206, 209..211; FUP-007 (AC20, AC24, AC27)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='StatsCalculatorTest,DefaultFollowUpStatsQueryTest,StatsEndpointTest'` passes

- [ ] **ACT-T18 Runbook steps as actions** [v1]
  - Requirements: FR-ACT-07
  - Depends on: T05, T13; module catalog (`CatalogPort`)
  - Deliverables: `createFromRunbook` (all-or-nothing, N numbers in one counter update), `POST .../actions/from-runbook`
  - Tests: TC-ACT-RBK-001, 003, 101..105, 201..203 (AC21)
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest=CreateFromRunbookTest` passes

- [ ] **ACT-T19 Incident-type checklists and Linear/GitHub trackers** [v1]
  - Requirements: FR-DEC-06, FR-ACT-05 (v1 trackers)
  - Depends on: T09, T11, T14 (`IncidentDetailsUpdated` handler)
  - Deliverables: enable `onTypeChanged`, listener for type change, widen tracker flag to `JIRA,LINEAR,GITHUB`
  - Tests: TC-ACT-CHK-012, 214; TPL-008; TRK-010
  - Done when: `./mvnw -q -pl firebreak-actions -am test -Dtest='ChecklistTriggerServiceTest,TrackerSyncServiceTest'` passes

- [ ] **ACT-FINAL Final verification** [MVP]
  - Depends on: all MVP tasks
  - Done when: `./mvnw -q verify` passes for whole reactor; every AC1-AC27 and area (LIVE, STAT, UPD, BRD, LNK, FUP, CNV, LIFE, CHK, TPL, TRK, SYNC, REM, STS, RBK, ACC, AUD, EVT) has a passing test; open owner gates from T14 reported

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-ACT-01 | T04, T05, T06, T08, T13 |
| FR-ACT-02 | T08, T13 |
| FR-ACT-03 (v1) | T15 |
| FR-ACT-04 | T09, T10, T13, T14 |
| FR-ACT-05 | T04, T07, T11, T12, T13, T19 |
| FR-ACT-06 (v1) | T07 (data capture), T16, T17 |
| FR-ACT-07 (v1) | T18 |
| FR-PPL-01 | T09, T10, T14 |
| FR-DEC-06 (v1) | T19 |
| FR-ADM-01 | T09, T13 |
| FR-DOC-01 | T01, T03, T05, T06, T14 |
| FR-DOC-05 | T07, T08 |
| FR-RPT-03 (v1) | T17 |
| FR-DEC-07 (access) | T13 |
| NFR-07 (audit) | T01, T05, T06, T10, T14 |
| NFR-08 | T13, T17 (latency/perf cases tracked separately) |

Gaps: none of specs §2 FR ids is uncovered. NFR performance cases (latency, 100k reminder run, 500 viewers; test.md §4) are explicitly not planned as tasks.

## Out of scope / deferred

- Frontend (specs §8) and `TC-ACT-UI-*`, BRD-004..006/010, LIFE-002: separate frontend plan.
- NFR performance runs (test.md §4): tracked separately.
- Timeline-event links (G-5; owned by `timeline`); Teams `/incident action` (handled in `integrations`).
- Tracker credentials/HTTP (owned by `integrations`).

## Open items

- G-1: priority required on follow-up (AC4) vs spec "default MEDIUM"; revisit if product wants the default.
- Decisions G-3, G-6, G-9/10, G-11, G-15..G-18, G-20, G-21, G-23, G-25, G-30 in plan.md are assumptions to report to spec owners (final verification).
- T14 gates per owner module (incident, admin, people, comms, statuspage) and `firebreak-app` datasource/Flyway config.
- plan.md T09 refers to "Task 21" for onTypeChanged; the task is T19 (plan typo).
