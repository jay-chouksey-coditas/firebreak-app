# firebreak-context — Tasks

Purpose: incident context: impact summary, versioned current-state summary, linked alerts, evidence with manual redaction, the `/context` aggregate and snapshot (MVP); hypotheses, recent changes, dependency graph, similar incidents (v1).

Sources: `requirement.md` §5.3 (FR-CTX-01..09), `backend/firebreak-context/specs.md`, `plan.md` (task order, resolutions G-*), `test.md` (TC IDs shown by prefix, e.g. IMP-001). Commands from `backend/` (`mvnw.cmd -pl firebreak-context -am verify`). Plan says: no commits unless asked.

## Status snapshot

- Exists: Maven module `firebreak-context` (pom: common + modulith-api) registered in parent and `firebreak-app`; `package-info.java` for root, `.api` (`@NamedInterface("api")`), `.internal`; `ModuleStructureTest` and `HealthEndpointTest` in `firebreak-app`.
- Missing: every production and test class, test dir, spring/test deps in the pom, persistence, REST, frontend.
- `firebreak-common` has only `DomainEvent`; missing `IncidentEvent`, `Actor`, `AuditEvent`, `RequestContext`, ids, exceptions, `ApiError`, `eventId()/orgId()`.
- `incident.api`, `catalog.api`, `admin.api`, `RetentionPolicyChanged` are empty packages.

## Prerequisites / cross-module dependencies

- P1 (hard): common plan lands the shared types above before T01 compiles; if not, stop and escalate, never redeclare them in context.
- P2 (soft): `incident.api` (`IncidentAccess`, details, `AlertQueryService`, `IncidentDeclared`, `AffectedServicesChanged`, `IncidentStateChanged`), `catalog.api` graph, `admin.api` roles. Until then use ports `IncidentGateway`, `CatalogGateway`, `RoleGateway` with test fakes; only T14 waits for these modules.
- Allowed deps: common, admin, catalog, incident (api packages only). Never comms, people, timeline, pir, integrations.
- App-level mapping of 403/409/410 to `ApiError` is owned by `firebreak-app` (check in T09, do not edit app here).
- Provides to others: `ImpactService`, `CurrentStateService`, `LinkedAlertService`, `EvidenceService`, `ContextQueryService`, `ContextSnapshotService` (PIR, FR-DOC-05; actions, FR-ACT-03; people/comms readers), `HypothesisService.find` (actions links, v1), `ChangeSource` and `PastIncidentSource` SPIs (implemented by integrations / pir), events in `context.api.events` (timeline, status page, Slack).

## Tasks

- [ ] **CTX-T01 Module wiring, ports, public id/event types** [MVP]
  - Requirements: AC 20 (module structure)
  - Depends on: P1 (common types)
  - Deliverables: pom deps (starter, modulith events-api, test starters); `EvidenceId`, `HypothesisId`, `RecentChangeId`; ports `IncidentGateway`, `CatalogGateway`, `RoleGateway`; `ContextConfig` (Clock fallback); test fakes `FakeIncidentGateway`, `FixedClockSupport` (clock 2026-12-03T10:00:00Z)
  - Tests: IdTypesTest; ARCH-003/004/005 (shape part)
  - Done when: `mvnw.cmd -pl firebreak-context -am verify` green and app `ModuleStructureTest` still passes

- [ ] **CTX-T02 Access and lifecycle guard** [MVP]
  - Requirements: NFR-08, FR-ADM-06, FR-DEC-07
  - Depends on: T01
  - Deliverables: `ContextAccess` (`requireView` -> 404, `requireEdit` -> 403, `requireWritable` -> 409 on Closed, redaction path edit-only)
  - Tests: ACC-007, 014, 017, 018; LIFE-002 (guard part), 004, 012, 014, 015
  - Done when: `ContextAccessTest` passes; restricted-incident 404 identical to unknown-id 404

- [ ] **CTX-T03 Impact summary** [MVP]
  - Requirements: FR-CTX-01, NFR-07
  - Depends on: T02
  - Deliverables: `ImpactService`, `ImpactSummaryView`, `UpdateImpact`, `ImpactSummaryUpdated`; `ImpactSummary` validation; in-memory repo with CAS; `DefaultImpactService` (event + AuditEvent, optimistic version, first version 0)
  - Tests: IMP-001..010, 014..021, 023..030, 032..037 (AC 1, 11)
  - Done when: `ImpactSummaryTest`, `DefaultImpactServiceTest` pass incl. parallel-update single winner (IMP-029)

- [ ] **CTX-T04 Current-state summary (versioned history)** [MVP]
  - Requirements: FR-CTX-02, NFR-07
  - Depends on: T02
  - Deliverables: `CurrentStateService`, `CurrentStateView`, `UpdateCurrentState`, `CurrentStateUpdated`; append-only revisions, history newest first, no cadence/next-update fields
  - Tests: CS-001..006, 008..013, 014..019, 022..026, 028..030 (AC 2-5, 11); `NoCadenceFieldsTest` (CS-007, EVT-002)
  - Done when: `DefaultCurrentStateServiceTest`, `NoCadenceFieldsTest` pass; 20 updates give versions 1..20 without gaps

- [ ] **CTX-T05 Evidence rules, content sniffing, BlobStore** [MVP]
  - Requirements: FR-CTX-06, NFR-06 (upload type checks), F4
  - Depends on: T01
  - Deliverables: `EvidenceKind`, `EvidenceRules`, `ContentSniffer` (magic bytes, not header/extension), `BlobStore` + `LocalDiskBlobStore`, `CountingLimitedStream` (25 MiB streaming cap)
  - Tests: EVD-003..012, 022, 024..043, 048..052, 059, 060, 065, 066 (AC 8)
  - Done when: `EvidenceRulesTest`, `ContentSnifferTest`, `LocalDiskBlobStoreTest` pass; no orphan blob after failed put

- [ ] **CTX-T06 Evidence service (attach, list, download) and events** [MVP]
  - Requirements: FR-CTX-06, FR-DOC-01, NFR-07
  - Depends on: T02, T05
  - Deliverables: `EvidenceService` (`attachLink/Snippet/File`, `list`, `get`, `openContent`), views, `EvidenceAttached`; audit holds metadata + sha256 only; no storage URLs in responses
  - Tests: EVD-001..023, 044, 046, 047, 053..058, 061..064 (AC 7, 8, 11)
  - Done when: `DefaultEvidenceServiceTest` passes; blob failure or client abort leaves no row or event

- [ ] **CTX-T07 Redaction** [MVP]
  - Requirements: NFR-08, F3, NFR-07
  - Depends on: T06
  - Deliverables: `RangeRedactor` (half-open code-point ranges), `RedactionService`, `Redact`, `RedactionMode`, `EvidenceRedacted`; PARTIAL overwrite/replace, REMOVED tombstone; works on Closed incidents
  - Tests: RED-001..017, 018..029, 030..040 (AC 9, 10, 19)
  - Done when: `RangeRedactorTest`, `RedactionServiceTest` pass; PII marker absent from repo, blobs, audit, events and logs

- [ ] **CTX-T08 Linked alerts, `/context` aggregate, snapshot** [MVP]
  - Requirements: FR-CTX-03, NFR-03, NFR-05, FR-DOC-05, FR-ACT-03 (reader), FR-PPL-07/FR-COM-03 (readers)
  - Depends on: T03, T04, T06, T07 (tombstones)
  - Deliverables: `LinkedAlertService` (live read, nothing stored), `ContextQueryService` + `ContextCache` (per incident, evicted on context and alert events), `ContextSnapshotService`
  - Tests: ALR-001..006, 010..015; AGG-001..013; SNAP-001..008, 010 (AC 5, 6)
  - Done when: `LinkedAlertServiceTest`, `ContextQueryServiceTest`, `ContextSnapshotServiceTest` pass; access check precedes cache (AGG-007)

- [ ] **CTX-T09 REST controllers and error mapping** [MVP]
  - Requirements: FR-ADM-06, NFR-08, FR-CTX-01/02/03/06
  - Depends on: T03, T04, T06, T07, T08
  - Deliverables: `ContextController`, `ImpactController`, `CurrentStateController`, `LinkedAlertController`, `EvidenceController` under `/api/v1/incidents/{incidentId}` (`/context`, `/impact`, `/current-state[/history]`, `/linked-alerts`, `/evidence[/{id}[/content]]`, `/evidence/{id}/redactions`); nosniff + inline-for-images headers; 410 for removed content; web starter dep
  - Tests: ACC-001..003, 006, 008..015; MVP *-API cases of IMP, CS, ALR, AGG, EVD, RED; EVD-016..020; CS-023 (AC 1-12)
  - Done when: `internal/web/*ControllerTest` pass; note in the task whether `firebreak-app` already maps 403/409/410, else raise as dependency

- [ ] **CTX-T10 Lifecycle consumers and retention purge** [MVP]
  - Requirements: NFR-11, FR-CTX-01 (declare seeding)
  - Depends on: T03, T02
  - Deliverables: `ContextLifecycle` (`onDeclared` idempotent per eventId, `onStateChanged`), `RetentionPurgeJob`; Spring listener wrappers deferred to T14
  - Tests: LIFE-001..007, 010, 011, 013, 016, 017; EVT-016, 018..021 (handler part)
  - Done when: `ContextLifecycleTest`, `RetentionPurgeJobTest` pass; purge is idempotent and leaves recent incidents

- [ ] **CTX-T11 Event, audit and module-structure contract tests** [MVP]
  - Requirements: NFR-07, AC 20
  - Depends on: T03..T10
  - Deliverables: `ContextEventContractTest`, `ContextArchitectureTest` (ArchUnit/Modulith rules); fix production gaps
  - Tests: EVT-001..004, 009..012, 015; ARCH-001..006; LIFE-009
  - Done when: `mvnw.cmd -pl firebreak-app -am verify` green incl. `ModuleStructureTest`; no event/audit on 400/403/404/409/410

- [ ] **CTX-T12 Hypotheses** [v1]
  - Requirements: FR-CTX-07, FR-ACT-03
  - Depends on: T08, T09
  - Deliverables: `HypothesisService`, `HypothesisView`, `HypothesisStatus`, `HypothesisRecorded`, `HypothesisStatusChanged`, `HypothesisController`; status machine (note required); hypothesis count in `/context`, snapshot; `find` for actions
  - Tests: HYP-001..034 (AC 13, 14)
  - Done when: `HypothesisStatusMachineTest`, `DefaultHypothesisServiceTest`, `HypothesisControllerTest` pass

- [ ] **CTX-T13 Recent changes and `ChangeSource` SPI** [v1]
  - Requirements: FR-CTX-04, NFR-02, NFR-03, F1, F2
  - Depends on: T10, T09
  - Deliverables: `ChangeSource`, `ChangeRecord`, `ChangeKind`; `RecentChangeService`, `ChangeFetcher` (parallel, 10 s timeout, per-source failure recorded), `RefreshRateLimiter` (1/min -> 429), `RecentChangesRefreshed` (`timelineVisible()=false`), `RecentChangeController`
  - Tests: CHG-001..036; AGG-004 re-run (AC 15, 16)
  - Done when: `ChangeFetcherTest`, `DefaultRecentChangeServiceTest`, `RecentChangeControllerTest` pass; `/context` and GET make zero SPI calls

- [ ] **CTX-T14 Bind to real upstream modules** [v1] (BLOCKED on P2)
  - Requirements: AC 20, NFR-08
  - Depends on: T11; `incident.api`, `catalog.api`, `admin.api`
  - Deliverables: pom deps on admin/catalog/incident; `IncidentApiGateway`, `CatalogApiGateway`, `RoleApiGateway`; `ContextEventListeners` (`@ApplicationModuleListener` for `IncidentDeclared`, `AffectedServicesChanged`, `IncidentStateChanged`, `RetentionPolicyChanged`)
  - Tests: LIFE-009, EVT-016..021, ARCH-001/002; adapter tests, `ContextEventListenersTest` (Scenario)
  - Done when: `ModuleStructureTest.verify()` green; if upstream types are missing, list exact missing signatures for owners and stop

- [ ] **CTX-T15 Dependency graph and similar incidents** [v1]
  - Requirements: FR-CTX-05, FR-CTX-08, F2
  - Depends on: T08, T09; T14 for real catalog data
  - Deliverables: `DependencyViewService`/`GraphBuilder` (depth 1..3, cycle-safe), `SimilarIncidentService`, `PastIncidentSource`/`PastIncidentMatch` SPI, controllers
  - Tests: DEP-001..018; SIM-001..025 (SIM-002/012/014/015 verified in the pir plan); NFR-012 (AC 17, 18)
  - Done when: `GraphBuilderTest`, `DefaultSimilarIncidentServiceTest` and controller tests pass

- [ ] **CTX-T16 Final verification** [v1 gate / MVP exit check]
  - Requirements: AC 20, NFR-02, NFR-03, NFR-05
  - Depends on: all prior tasks
  - Tests: ARCH-001..006; GET `/context` smoke timing (p95 well under 300 ms, in-memory)
  - Done when: `backend\mvnw.cmd verify` BUILD SUCCESS; list intentionally deferred test.md cases (UI, pir ranking, Postgres, S3/KMS NFR-007)

- [ ] **CTX-T17 PostgreSQL + Flyway adapters** [later] (gated on persistence decision)
  - Requirements: NFR-05, NFR-11, NFR-06 (S3 SSE-KMS step)
  - Depends on: T03, T04, T06, T07, T10, T13
  - Deliverables: JPA/JDBC repositories, `db/migration/context/V1__context.sql`, abstract repository contract tests run against Testcontainers Postgres; S3-compatible `BlobStore` with SSE-KMS (needs infra decision)
  - Tests: CS-012 (PK), ALR-006, IMP-029, CS-025, EVD-058 under real concurrency
  - Done when: contract tests pass on in-memory and Postgres adapters

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-CTX-01 | T03, T09, T10 |
| FR-CTX-02 | T04, T09 |
| FR-CTX-03 | T08, T09 |
| FR-CTX-06 | T05, T06, T07, T09 |
| FR-CTX-04 (v1) | T13 |
| FR-CTX-05 (v1) | T15 |
| FR-CTX-07 (v1) | T12 |
| FR-CTX-08 (v1) | T15 |
| FR-CTX-09 (Later) | none (deliberately deferred) |
| NFR-03 | T08, T13, T16 |
| NFR-05 | T08, T16, T17 |
| NFR-08 | T02, T07, T09, T14 |
| NFR-07 (audit) | T03, T04, T06, T07, T11 |
| NFR-11 | T10, T17 |
| NFR-02 | T13, T16 |
| NFR-06 | T05, T17 |
| FR-DOC-01 / FR-DOC-05 | T06 / T08 |

Gaps: FR-CTX-09 (specs §2, phase Later) has no task by design. UI components (specs §8, TC-CTX-UI-*) have no task.

## Out of scope / deferred

- FR-CTX-09 AI catch-up summary and its SPIs (CUP-*, Later phase).
- Frontend panels and `apps/status-page` (TC-CTX-UI-*, AC 21): separate plan.
- Automatic PII detection (F3), direct-upstream toggle (F1), per-region buckets (F5).
- Real load tests NFR-001/004 (need Postgres; performance plan); `pir` ranking SIM cases.

## Open items

- Resolutions G-01..G-41 in plan.md "Adopted resolutions" are assumptions to confirm with the spec owner.
- Whether `firebreak-app` maps 403/409/410 to `ApiError` (check in T09); Gone has no common exception type (use `ConflictException` subtype or context-local `EvidenceRemovedException`, decide in T09).
- Plan text inconsistency: Tech Stack says "no persistence dependency until Task 15" but persistence is T17; T14 vs T15 numbering in places.
