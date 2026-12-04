# firebreak-comms — Tasks

Purpose: internal status updates with one-action fan-out (incident channel, broadcast channel, email lists), templates, cadence/reminders/overdue flags, delivery retry and admin configuration. MVP backend only.

Sources: `requirement.md` (§5.4, §5.8, §7, §9-§11), `specs.md` (§2, §11), `plan.md` (14 tasks), `test.md` (IDs `TC-COM-<AREA>-NNN`; abbreviated below, e.g. `PUB-001` = `TC-COM-PUB-001`).

## Status snapshot

Exists (scaffold plan, done):
- `pom.xml` (parent `firebreak-parent`; deps `firebreak-common`, `spring-modulith-api`).
- `com.firebreak.comms` (`@ApplicationModule`), `.api` (`@NamedInterface("api")`), `.internal`: only `package-info.java`.
- `firebreak-app` with `ModuleStructureTest` and `HealthEndpointTest`.

Missing: all Java types, `api.events`/`api.spi` named interfaces, persistence (no DB/Flyway/JPA/Testcontainers anywhere), web/validation deps, all tests and migrations.

## Prerequisites / cross-module dependencies

Needed first:
- `firebreak-common` currently has only `DomainEvent`. Required before T01 (plan: stop if absent, do not add in comms): `OrgId`, `UserId`, `IncidentId`, `ServiceId`, `Actor` (`UserActor`, `SystemActor`, `IntegrationActor`), `DomainEvent.eventId()/orgId()`, `IncidentEvent` (`timelineVisible()`), `AuditEvent`, `RequestContext`, four exceptions, `ApiError`.
- Platform plan: PostgreSQL datasource + Flyway in `firebreak-app`. Comms migrations: `db/migration/comms`, versions `V<yyyyMMddHHmm>__comms_<name>.sql`.
- Upstream APIs (`admin`, `incident`, `people`, `context`, `catalog`) are empty shells: T02 defines consumer-side ports with test fakes; T14 swaps them for real adapters.
- Runtime SPI implementers live in `integrations` (`StakeholderChannelPublisher`, `NotificationSender`); comms must never depend on integrations/statuspage/timeline/Slack code.

Provides to others:
- `api` services: `StatusUpdateService`, `TemplateService`, `CadenceService`, `CommsSettingsService`.
- `api.spi`: `StakeholderChannelPublisher`, `NotificationSender` (implemented by integrations).
- `api.events`: `StatusUpdatePublished`, `StatusUpdateDeliveryFailed`, `UpdateReminderSent` (not timeline-visible), `UpdateOverdue`, `UpdateCadenceChanged`.
- External-customer templates exposed to `statuspage`; event data for `timeline` and `reporting` (first-update time, cadence adherence).

## Tasks

- [ ] **COM-T01 Prerequisite gate, build setup, test harness** [MVP]
  - Requirements: NFR-02 (foundation); platform scaffolding
  - Depends on: firebreak-common types, app datasource/Flyway (verify, do not build)
  - Deliverables: pom deps (web, validation, JPA, Flyway, Postgres, test, ArchUnit, Testcontainers); `MutableClock` (start 2026-12-03T10:00Z), `PostgresIntegrationTest`, `CommsTestApplication` (test-scope exception advice), `Fixtures` (orgs O1/O2/OX, users, SEV1-4, INC-1..4, INC-R); `@NamedInterface` on `api.events` and `api.spi`
  - Tests: boot test `CommsModuleBootTest` (harness, no TC id)
  - Done when: `./mvnw -pl firebreak-comms -am verify` and `./mvnw verify` pass (`ModuleStructureTest` green)

- [ ] **COM-T02 Public API surface, SPIs, ports, event contracts** [MVP]
  - Requirements: FR-COM-08, NFR-07; specs §4.1/§4.2/§5
  - Depends on: T01
  - Deliverables: api ids/enums/records and the four service interfaces (no `CommsBulkQuery`/`ApprovalService`/`SubscriptionService`); `api.spi` types; five events (records implementing `IncidentEvent`); `internal.port` ports (`IncidentLookup`, `IncidentAccessPort`, `OrgRolePort`, `RoleHolders`, `ContextReader`, `UserDirectory`) with in-memory fakes (`FakePublisher`/`FakeSender` with modes OK/DOWN/REJECT/THROW)
  - Tests: EVT-001, 004-007, 012, 015; CHT-031
  - Done when: `-Dtest=EventContractTest,CommsArchitectureTest` and `./mvnw verify` pass

- [ ] **COM-T03 Template placeholder parser and renderer (pure)** [MVP]
  - Requirements: FR-COM-03
  - Depends on: T02
  - Deliverables: `KnownPlaceholders` (10 names), `PlaceholderRenderer` (single-pass regex, no recursive expansion), `TemplateStateMapper` (incident state -> template state)
  - Tests: TPL-003 (render), 005, 006, 008, 013, 040-043, 044-049, 051
  - Done when: `-Dtest=PlaceholderRendererTest,TemplateStateMapperTest` pass; hostile markup inserted raw, unknown placeholders reported

- [ ] **COM-T04 Templates: persistence, 12 defaults, TemplateService, REST** [MVP]
  - Requirements: FR-COM-03, FR-ADM-01
  - Depends on: T02, T03
  - Deliverables: `TemplateEntity/Repository/Seeder` (idempotent, 4 states x 3 audiences), `TemplateServiceImpl`, `TemplateValues`, `TemplateController` (`/comms/templates`), `RenderController` (`POST /incidents/{id}/updates/render`), comms_templates migration
  - Tests: TPL-001, 002, 003, 004, 009, 011-014, 020-033, 052, 055; SEC-003, 004
  - Done when: `-Dtest=TemplateServiceTest,TemplateApiTest` pass; defaults cannot be deleted; Viewer 403, restricted non-member 404

- [ ] **COM-T05 Cadence policies and comms settings** [MVP]
  - Requirements: FR-COM-02 (config), FR-ADM-01, decision E2
  - Depends on: T02 (+ `SeverityCatalog` port)
  - Deliverables: `CadencePolicy*` (entity, seeder SEV1 15/30, SEV2 15/60, SEV3 60/120, SEV4 none), `CommsSettings*` (broadcast channel, per-severity email lists), controllers `/comms/cadence-policies`, `/comms/settings`, migration
  - Tests: CFG-001-006, 020-028, 030-033, 035-038; SEC-004
  - Done when: `-Dtest=CadencePolicyServiceTest,CommsSettingsServiceTest,ConfigApiTest` pass; values 1-1,440 enforced; Responder PUT 403 with no audit

- [ ] **COM-T06 Cadence arithmetic (pure)** [MVP]
  - Requirements: FR-COM-02
  - Depends on: T05 (`CadencePolicyView`)
  - Deliverables: `CadenceState`, `CadenceCalculator` (onDeclared, onStakeholderUpdate, onSeverityChanged, onResolvedOrClosed, onReopened, isOverdue strict, dueSoonAt)
  - Tests: CAD-006, 009, 010, 012, 026, 051, 053, 060, 061, 064
  - Done when: `-Dtest=CadenceCalculatorTest` passes (incl. strict overdue boundary, UTC arithmetic over DST dates)

- [ ] **COM-T07 IncidentCadence lifecycle, CadenceService, cadence REST** [MVP]
  - Requirements: FR-COM-02, §10 adherence data
  - Depends on: T05, T06, T02
  - Deliverables: `IncidentCadenceEntity/Repository`, `CadenceLifecycle` (onIncidentDeclared/SeverityChanged/StateChanged/StakeholderUpdatePublished, idempotent), `CadenceServiceImpl`, `CadenceController` (`/incidents/{id}/cadence`, `/comms/cadence/active`), migration
  - Tests: CAD-001, 006-008, 010, 013-015, 018-023, 028, 040-042, 044 (state), 047, 052, 057-059, 063-065, 067; EVT-007, 030-032, 036, 038
  - Done when: `-Dtest=CadenceLifecycleTest,CadenceApiTest` pass; redelivered events are no-ops; stale events ignored by `occurredAt`

- [ ] **COM-T08 Audience routing and routing preview** [MVP]
  - Requirements: FR-COM-01, FR-COM-07, NFR-08 (restricted)
  - Depends on: T02, T05
  - Deliverables: `RoutingPlanner.plan`, `RoutingPlan`, `PlannedDelivery`, `toPreview()` (reads live visibility/severity, never event-cached)
  - Tests: RTE-001-004, 006-009, 020-024, 030-034; PUB-043-047, 054
  - Done when: `-Dtest=RoutingPlannerTest` passes; restricted gives incident channel only; email list deduplicated case-insensitively

- [ ] **COM-T09 StatusUpdateService (publish, drafts, immutability, events)** [MVP]
  - Requirements: FR-COM-01, FR-COM-07, FR-COM-08, NFR-07, NFR-08
  - Depends on: T07, T08, T02, T04 (template ownership check)
  - Deliverables: `StatusUpdateEntity`, `UpdateDeliveryEntity`, repositories, `StatusUpdateServiceImpl` (publishNow, saveDraft, editDraft, publish, discard, list, deliveries, previewRouting), `UpdateBodyRules` (1-4,000 code points), migration with partial unique index for first stakeholder update; single transaction, no SPI call inside
  - Tests: PUB-001-013, 020-032, 040-042, 048-054; DRF-001-006, 020-028, 040-044; CAD-027, 028; CHT-001-003, 020-022; EVT-002, 013, 014
  - Done when: `-Dtest=StatusUpdateServiceTest,UpdateBodyRulesTest` pass; two concurrent business updates both succeed with exactly one `firstStakeholderUpdate`; published updates immutable; rollback leaves no rows/events

- [ ] **COM-T10 Delivery worker, retries, degraded mode** [MVP]
  - Requirements: NFR-02, NFR-05, FR-COM-01
  - Depends on: T09, SPIs (T02)
  - Deliverables: `DeliveryWorker` (`FOR UPDATE SKIP LOCKED`, lease), `DeliveryService` (retryFailed, list), `BackoffSchedule` (30 s, 1, 2, 4, 8 min .. 1 h then `GAVE_UP`), `DeliveryDispatcher`; emits `StatusUpdateDeliveryFailed`
  - Tests: DLV-001-009, 020-025, 030-037; PUB-047; EVT-004
  - Done when: `-Dtest=BackoffScheduleTest,DeliveryWorkerTest` pass; Slack down leaves update PUBLISHED and email SENT; each row attempted once per cycle

- [ ] **COM-T11 Reminder and overdue scheduler** [MVP]
  - Requirements: FR-COM-02, decision E5, NFR-02
  - Depends on: T05, T06, T07, `RoleHolders`/`UserDirectory` ports, `NotificationSender` SPI
  - Deliverables: `ReminderScheduler` (30 s poll, SKIP LOCKED), `ReminderNotifier` (chat DM, fall back email then SMS), `ReminderRecipients`, reminder columns migration
  - Tests: CAD-002-005, 016, 017, 024, 025, 043-046, 050-052, 054-056, 062, 063, 066; EVT-005, 006
  - Done when: `-Dtest=ReminderSchedulerTest,ReminderNotifierTest` pass; multi-instance gives one reminder; overdue repeats every 15 min until a business update

- [ ] **COM-T12 REST endpoints for updates, routing preview, deliveries, tenant isolation** [MVP]
  - Requirements: FR-COM-01, FR-COM-07, FR-COM-08, NFR-07, NFR-08
  - Depends on: T09, T10, T07
  - Deliverables: `StatusUpdateController`, `RoutingPreviewController`, `DeliveryController`, DTOs (`GET/POST /incidents/{id}/updates`, PATCH/DELETE, publish, deliveries, retry, routing-preview); 404-before-403 ordering
  - Tests: PUB-003, 005, 023-025, 032; DLV-002, 007, 022, 024, 025; RTE-001, 009, 020, 021, 024; SEC-001-003, 020-024
  - Done when: `-Dtest=UpdateApiTest,TenantIsolationApiTest` pass; restricted incident 404 for non-members on every endpoint

- [ ] **COM-T13 Cross-cutting verification (audit, degraded mode, leakage, metrics)** [MVP]
  - Requirements: NFR-02, NFR-05, NFR-07, NFR-08, §10 metrics data
  - Depends on: T01-T12
  - Deliverables: `DegradedModeEndToEndTest`, `AuditCompletenessTest`, `RestrictedLeakageSweepTest`, `MetricsDataTest`, `PublishLatencyTest`
  - Tests: NFR-001, 003, 006, 007, 010, 011; EVT-002, 011
  - Done when: `./mvnw -pl firebreak-comms -am verify` and `./mvnw verify` pass

- [ ] **COM-T14 Wire real upstream modules and listeners** [MVP, blocked on other modules]
  - Requirements: specs §6, §9; cadence/template seeding triggers
  - Depends on: `admin.api`, `incident.api`, `people.api`, `context.api`, `catalog.api` existing
  - Deliverables: pom deps on upstream modules; `internal/adapter/*` (one per port); `IncidentEventsListener`, `AdminEventsListener` (`@ApplicationModuleListener`); replace placeholder `SeverityId`/`IncidentTypeId`
  - Tests: EVT-030-040; TPL-001, CFG-001 (new org seeding)
  - Done when: `./mvnw verify` passes including `ModuleStructureTest`

## Requirement coverage

| Requirement | Tasks |
|---|---|
| FR-COM-01 | T08, T09, T10, T12 |
| FR-COM-02 | T05, T06, T07, T11 |
| FR-COM-03 | T03, T04 |
| FR-COM-07 | T08, T09, T12 |
| FR-COM-08 | T02, T09, T12 |
| FR-ADM-01 | T04, T05 |
| NFR-02 | T10, T11, T13 |
| NFR-07 (audit) | T02, T09, T13 |
| NFR-08 (restricted) | T08, T09, T12, T13 |
| §10 metrics (data) | T07, T09, T13 |

Gaps: none for MVP rows of specs §2. Deferred rows (FR-COM-05, FR-COM-06, FR-COM-09, FR-DEC-06) have no tasks by design. Not covered: specs §11 MVP lists a "Comms console" and specs §8 describes `features/comms`, but plan.md has no frontend task (test.md UI-001..027 untested here). No task for the org-created seeding trigger before T14.

## Out of scope / deferred

- v1: approval workflow (`ApprovalService`, FR-COM-05, APR cases), subscriptions (FR-COM-06, SUB cases), per-incident-type templates (column exists, always null), `/incident update` from Slack (needs only `source = CHAT`, accepted in T09), `CommsBulkQuery` (BLK cases), Teams.
- Later: AI drafting (FR-COM-09, `UpdateDraftAssistant`, AI cases).
- Frontend (`features/comms`), UI-001..015 E2E, load/accessibility/ZAP NFR runs, push relay (owned by `firebreak-app`).

## Open items

- Migration versioning/shared Flyway ownership across modules unresolved (plan Task 1 Step 2 flags a gap).
- Assumptions recorded in plan (G-01..G-41, e.g. G-04 state read at publish, G-12 at-least-once delivery, G-14 resolved reminder after 60 s, G-18 lead longer than window sends at once, G-22/G-23 default template delete/closed-render behaviour) and in test.md §7; REST status codes for create/publish/discard/retry are not specified (G-10).
- T14 blocked until five upstream modules publish `api`.
