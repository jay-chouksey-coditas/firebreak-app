# firebreak-catalog — Tasks

Purpose: service catalog (services, owning team, tier, on-call reference, dependencies, runbook links, alert match rules, YAML/JSON import and export) behind `com.firebreak.catalog.api`, MVP first, then v1.

Sources: `requirement.md` (FR-PPL-05, FR-ADM-02, FR-CTX-05, FR-ACT-07, NFR-05/07), `specs.md` (§2 requirements, §11 phasing), `plan.md` (19 tasks), `test.md` (`TC-CAT-*`). Test commands: `cd backend && ./mvnw -pl firebreak-catalog -am test -Dtest=...`. Tag legend: [MVP], [v1].

## Status snapshot

Exists:
- [x] `pom.xml` (deps `firebreak-common`, `spring-modulith-api` only); registered in `backend/pom.xml` and `firebreak-app`.
- [x] Packages `com.firebreak.catalog`, `.api` (`@NamedInterface("api")`), `.internal`: `package-info.java` only.
- [x] `firebreak-app`: `FirebreakApplication`, `ModuleStructureTest`, `HealthEndpointTest`.
- [x] `specs.md`, `test.md` drafted.

Missing: all classes, tests, resources, migrations (`src/test` does not exist). Also missing in other modules: common `OrgId`, `TeamId`, `ServiceId`, `UserId`, `Actor`, `AuditEvent`, exceptions, `ApiError`, `DomainEvent.eventId()/orgId()`; admin `Directory`, `AccessPolicy`, `TeamArchived`; app exception-to-HTTP mapping, datasource/Flyway config, security.

## Prerequisites / cross-module dependencies

- `firebreak-common` (via CAT-T01 if absent): ids, `Actor`, extended `DomainEvent`, `AuditEvent`, `ValidationException`/`ConflictException`/`ForbiddenException`/`NotFoundException`, `RequestContext`, `ApiError`.
- `firebreak-admin` (`admin.api`): `Directory` (`team`, `findTeamByName`, `teamsOf`), `AccessPolicy` (needs MANAGE_CATALOG and EDIT_OWNED_SERVICE_LINKS), `TeamArchived` event. Catalog pom gains a dependency on `firebreak-admin` (only allowed deviation, specs §9).
- `firebreak-app`: exception mapping, PostgreSQL/Flyway config, security. Not built yet; catalog tests install stubs.
- Catalog consumes only admin events (`TeamArchived`). Depends on nothing else.
- Provides to others: `ServiceCatalog`, `ResponderSuggestions`, `CatalogAdmin`, `CatalogImport` (MVP); `DependencyGraphQuery`, `CatalogExport`, SPI `OnCallReferenceValidator` (v1, implemented by `integrations`/`people`); events `ServiceCreated/Updated/Archived/Restored`, `ServiceDependenciesChanged`, `RunbookLinksChanged`, `ServiceCatalogImported`. Consumers: `incident`, `people`, `statuspage`, `integrations`, reporting.

## Tasks

- [x] **CAT-T01 Prerequisite contracts and module wiring** [MVP]
  - Requirements: enabling (specs §4, §9).
  - Depends on: common and admin contracts (skip any that exist).
  - Deliverables: pom deps (admin, web, data-jpa, flyway, postgres, snakeyaml, Testcontainers, ArchUnit); missing common/admin.api types; `CatalogTestApplication`, `application-test.yml`, `CatalogWiringTest`.
  - Tests: no TC ids (test.md §1.5 doubles).
  - Done when: `./mvnw -pl firebreak-catalog -am test -Dtest=CatalogWiringTest` and `./mvnw -pl firebreak-app -am verify` pass.
  - Note: Done. Deviations: JdbcClient + Flyway (no JPA); H2 in PostgreSQL mode instead of Testcontainers (not available offline); Flyway folder `db/migration/catalog` registered in `firebreak-app` `application.yml`, versions start at V100 so they never collide with admin's V1..V9; `CatalogFixture`/`CatalogTestContext` replace `CatalogTestApplication`; common/admin contracts already existed.

- [x] **CAT-T02 Value rules (validation, no I/O)** [MVP]
  - Requirements: FR-PPL-05, NFR-06 (URL policy), I6, I9.
  - Depends on: CAT-T01.
  - Deliverables: `Tier`, `OnCallTool`, `OnCallReference`, `AlertMatchRule`, `RunbookLink(Draft)`, `ServiceDraft`, `ServiceStatus`; `ServiceRules`, `RunbookUrlPolicy`.
  - Tests: TC-CAT-SVC-003/005/007/008/011/026/027/028/031/032/050, RUN-006/020..026/040..043, AMR-005/006/008/020..022/040/041.
  - Done when: `-Dtest='ServiceRulesTest,RunbookUrlPolicyTest'` passes.
  - Note: Done. `ServiceRules`, `RunbookUrlPolicy` (http/https only after normalisation).

- [x] **CAT-T03 Persistence and tenant scoping** [MVP]
  - Requirements: NFR-05, NFR-11 (no hard delete), tenant isolation.
  - Depends on: CAT-T02.
  - Deliverables: `V1__catalog.sql` (unique `(org_id,key)`, partial unique active `name_fold`), JPA entities, `ServiceRepository` (org-scoped finders, `@Version`).
  - Tests: TC-CAT-SVC-042..045, ORG-043, DEP-005.
  - Done when: `-Dtest=ServiceRepositoryIT` passes (cross-org empty, optimistic lock race, name reuse after archive).
  - Note: Done. `V100__catalog.sql`; no partial index (H2): a nullable `active_name_fold` column (NULL when archived) with unique `(org_id, active_name_fold)`; optimistic lock via `UPDATE ... WHERE version=?` in `ServiceRepository` (JdbcClient, not JPA).

- [x] **CAT-T04 Authorization and create** [MVP]
  - Requirements: FR-ADM-02, NFR-07 (audit), B5.
  - Depends on: CAT-T01..T03.
  - Deliverables: `CatalogAdmin` (create), `ServiceView`, `ServiceCreated`, `CatalogAuthorization` (`requireAdmin`, `requireLinkEditor`), mapper; events and audit after commit.
  - Tests: TC-CAT-SVC-001/002/004/006/009/012/020..025/029/030/040/041/044/045/046, AUTH-001/005/020..023/046, AUD-001/007, EVT-001/002.
  - Done when: `-Dtest=CatalogAdminCreateTest` passes; failed attempts publish no event or audit.
  - Note: Done. Events and audit go through an `Outbox` flushed inside the transaction only after every write succeeded (not literally after commit). `CatalogAdmin` also has a 5-arg create (dependsOn + runbooks) for REST.

- [x] **CAT-T05 Update, versioning, ownerMissing** [MVP]
  - Requirements: FR-ADM-02, I8 (optimistic locking).
  - Depends on: CAT-T04.
  - Deliverables: `CatalogAdminService.update`, `ChangeSet.diff`, `ServiceUpdated` (`changedFields`); no-op update emits nothing.
  - Tests: TC-CAT-UPD-001..006/020/023..026/040..046, AUTH-023/024, AMR-003/009, EVT-003/012.
  - Done when: `-Dtest=CatalogAdminUpdateTest` passes; stale `expectedVersion` gives 409.
  - Note: Done. No-op update emits nothing.

- [x] **CAT-T06 Archive and restore** [MVP]
  - Requirements: NFR-11 (no hard delete), NFR-07.
  - Depends on: CAT-T05.
  - Deliverables: `archive`/`restore`, `ServiceArchived`, `ServiceRestored`; idempotent, name re-check on restore.
  - Tests: TC-CAT-LIFE-001..007/020..023/040..046, AUD-003/009, EVT-004/005.
  - Done when: `-Dtest=CatalogAdminLifecycleTest` passes; no delete method on `CatalogAdmin`.
  - Note: Done. No delete method on `CatalogAdmin`.

- [x] **CAT-T07 Dependencies** [MVP]
  - Requirements: FR-PPL-05, B5 (owning-team Responder edit), I3-I6.
  - Depends on: CAT-T04..T06.
  - Deliverables: `setDependencies`, `DependencyWriter.replace` (reused by import), `ServiceDependenciesChanged` (`added`/`removed`); max 100, cycles allowed, no self-edge, ACTIVE targets only.
  - Tests: TC-CAT-DEP-001..008/020..028/040..046, AUTH-002/004/040/041/042/045, AUD-004, EVT-006.
  - Done when: `-Dtest=CatalogAdminDependenciesTest` passes; invalid input leaves no partial edges.
  - Note: Done.

- [x] **CAT-T08 Runbook links** [MVP]
  - Requirements: FR-PPL-05, FR-ACT-07 (links part), NFR-06.
  - Depends on: CAT-T04..T06.
  - Deliverables: `setRunbooks` (full replace, ids preserved, position from order), `RunbookLinksChanged`; `steps` rejected until v1.
  - Tests: TC-CAT-RUN-001..005/024/028/044/045, AUTH-003, AUD-005, EVT-007.
  - Done when: `-Dtest=CatalogAdminRunbooksTest` passes.
  - Note: Done. `steps` rejected until v1 (T17).

- [x] **CAT-T09 Read API and alert match rules feed** [MVP]
  - Requirements: FR-PPL-03, FR-COM-04 (lookup only), FR-ADM-02, D4.
  - Depends on: CAT-T03..T08.
  - Deliverables: `ServiceCatalog` (`search`, `find`, `findByKey`, `findAll`, `isActive`, `runbooks`, `alertMatchRules`), `ServiceQuery`, `ServicePage`, `ServiceSummary`, `ServiceAlertMatchRules`; paging max 200, literal `q` match.
  - Tests: TC-CAT-READ-001..013/040..048, ORG-001/041/042, AMR-001/002/004/042/043, LIFE-006, SPC-005, ARCH-006.
  - Done when: `-Dtest=ServiceCatalogServiceIT` passes.
  - Note: Done.

- [x] **CAT-T10 Graph traversal and responder suggestions** [MVP]
  - Requirements: FR-PPL-05, FR-PPL-03/04, FR-DEC-04, NFR-04 (no external calls).
  - Depends on: CAT-T03, T09.
  - Deliverables: `GraphTraversal` (BFS, cycle-safe), `GraphSnapshot`, `ResponderSuggestions.contactsFor` (depth 0..1), `ServiceContact`, `Relation`, `Direction`.
  - Tests: TC-CAT-SUG-001..004/006/007/020..022/040..047, GRAPH-001..003/005/007/008/040..042/044/048/049, DEP-007, LIFE-004/043, NFR-005.
  - Done when: `-Dtest='GraphTraversalTest,ResponderSuggestionsIT'` passes.
  - Note: Done. `ResponderSuggestions.MAX_DEPTH = 1`; no `DependencyGraphQuery` (v1, T16).

- [x] **CAT-T11 TeamArchived listener** [MVP]
  - Requirements: FR-PPL-05 (stale owner handling), admin event consumption (specs §6).
  - Depends on: CAT-T05; admin `TeamArchived`.
  - Deliverables: `TeamArchivedListener` (`@ApplicationModuleListener`), bulk update `ownerMissing=true`, `SystemActor("catalog")`, redelivery-safe.
  - Tests: TC-CAT-TEAM-001/002/004/020..022/040..046, EVT-020..022.
  - Done when: `-Dtest=TeamArchivedListenerIT` passes.
  - Note: Done. Listener is package-private and tested by calling it directly (no event-publication replay in the test); archived services get no ownerMissing audit/event.

- [x] **CAT-T12 Safe YAML/JSON parsing** [MVP]
  - Requirements: FR-ADM-02 (import), NFR-06.
  - Depends on: CAT-T02.
  - Deliverables: `ImportDocumentParser`, `ImportParseException`, `ServiceSpec`, `ImportRequest` and spec records; SnakeYAML safe loader (no tags, alias and depth caps, single document, 5 MB, 1,000 items).
  - Tests: TC-CAT-YAML-001/002/020..026/040..044, IMP-024/031/035/053, SPC-004.
  - Done when: `-Dtest=ImportDocumentParserTest` passes (evil fixtures rejected).
  - Note: Done. Strings-only YAML resolver so `no`, `on`, `1e3` stay text; unknown fields rejected in import (G6), ignored in REST.

- [x] **CAT-T13 Import service** [MVP]
  - Requirements: FR-ADM-02, NFR-05 (1,000 services), NFR-07.
  - Depends on: CAT-T04..T08, T12; admin `Directory`.
  - Deliverables: `CatalogImport.importServices`, `ImportResult`/`ImportChange`/`ImportError`/`ImportWarning`, `ServiceCatalogImported`; all-or-nothing, dry run, prune, idempotent re-import.
  - Tests: TC-CAT-IMP-001..018/020..036/040..057, AUTH-026, AUD-008, ORG-021/040/057, EVT-008, NFR-004.
  - Done when: `-Dtest=ImportServiceIT` passes; 1,000 services and 10,000 edges import in < 30 s.
  - Note: Done. Import warnings are always empty until v1 (T18); all-or-nothing, dry run, prune, idempotent, name swaps and rename-plus-prune supported; 1,000 services / 10,000 edges import runs in `ImportServiceIT`.

- [x] **CAT-T14 REST API** [MVP]
  - Requirements: FR-ADM-02, FR-PPL-05, B5.
  - Depends on: CAT-T04..T13.
  - Deliverables: `ServiceController`, `CatalogImportController`, `CatalogExceptionAdvice` (413/415/422/428), `ServiceRequests`; endpoints per specs §7 except dependency-graph and export.
  - Tests: TC-CAT-SVC-033/034/049, UPD-021/022/045, READ-020..026, AUTH-020/021/027..029, DEP-025..027, RUN-028, IMP-032..034/036, YAML-022, ORG-020/022, LIFE-005, SPC-003.
  - Done when: `-Dtest='ServiceControllerTest,CatalogImportControllerTest'` passes.
  - Note: Done. Controllers get org/actor from `ObjectProvider<RequestContext>` (401 if none): no `RequestContext` implementation exists yet in `firebreak-app`, so the REST layer is exercised with standalone MockMvc and a fake context, not the full app. Validation is mapped to 422 by a catalog-scoped `@RestControllerAdvice` (the app's general handler answers 400); `dryRun` defaults to false; PUT dependencies and runbooks return the updated service (200) so the caller has the next `ETag`; PUT runbooks body is `{"runbooks":[...]}`; the import body is parsed before the Admin check, so a non-admin sending garbage gets 422 rather than 403.

- [x] **CAT-T15 Contract, architecture and performance tests** [MVP]
  - Requirements: NFR-05, NFR-07, specs §5, §9, §10, I7.
  - Depends on: CAT-T01..T14.
  - Deliverables: `CatalogArchitectureTest`, `EventContractTest` (+snapshots), `CatalogPerformanceIT` (`perf` tag).
  - Tests: TC-CAT-ARCH-001..006, SPC-001..004, EVT-010..013, ORG-003, NFR-001/003/004/005/007/009/011/012/015.
  - Done when: `./mvnw -pl firebreak-app -am verify` passes incl. `ModuleStructureTest`; perf run meets targets.
  - Note: Done. `CatalogArchitectureTest`, `EventContractTest` (shape snapshots under `src/test/resources/event-snapshots`, refresh with `-Dcatalog.updateSnapshots=true`), `CatalogPerformanceIT` (`@Tag("perf")`, excluded by default via the `excludedGroups` property in the catalog pom; run with `-DexcludedGroups=none -Dgroups=perf`; H2 in-process, so a floor check only). ARCH-003 (SPI package) and NFR-006/007 multi-thread/heap parts are v1 or not automated.

- [ ] **CAT-T16 Dependency graph query and contactsFor depth 2** [v1]
  - Requirements: FR-CTX-05.
  - Depends on: CAT-T10, T14.
  - Deliverables: `DependencyGraphQuery`, `DependencyGraph`/`GraphNode`/`GraphEdge`, `GET /services/{id}/dependency-graph` (depth 1..5), `contactsFor` range 0..2.
  - Tests: TC-CAT-GRAPH-004/006/009/010/020..023/043/045..047/050, SUG-005, DEP-043, NFR-002/010.
  - Done when: `-Dtest=DependencyGraphServiceIT` passes; graph depth 3 p95 < 200 ms.

- [ ] **CAT-T17 Runbook steps** [v1]
  - Requirements: FR-ACT-07.
  - Depends on: CAT-T08, T13.
  - Deliverables: accept `steps` (0-50, each <= 500 chars), `V2__runbook_steps.sql`, import mapping.
  - Tests: TC-CAT-RUN-007/027/045, IMP-017, EXP-006 (storage half).
  - Done when: `-Dtest='ServiceRulesTest,CatalogAdminRunbooksTest,ImportServiceIT'` passes.

- [ ] **CAT-T18 On-call reference check (OnCallReferenceValidator SPI)** [v1]
  - Requirements: D3, NFR-02.
  - Depends on: CAT-T04, T05, T13.
  - Deliverables: `OnCallReferenceValidator`, `OnCallReferenceCheck`, `OnCallReferenceChecker` (3 s timeout, optional bean, bounded parallel import checks), `ServiceView.warnings` populated.
  - Tests: TC-CAT-OCR-001..008/020..022/040..045, EVT-030, ARCH-003, NFR-006.
  - Done when: `-Dtest='OnCallReferenceCheckerTest,CatalogAdminCreateTest,ImportServiceIT'` passes.

- [ ] **CAT-T19 Export** [v1]
  - Requirements: J2 (export), FR-ADM-02.
  - Depends on: CAT-T13, T17.
  - Deliverables: `CatalogExport`, `ExportFormat`, `CatalogExporter`, `GET /service-catalog/export`; export-then-import is all UNCHANGED.
  - Tests: TC-CAT-EXP-001..007/020/021/040..045, SPC-004, ORG-001.
  - Done when: `-Dtest=CatalogExporterIT` passes.

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-PPL-05 | CAT-T02, T07, T08, T10, T11, T14 |
| FR-ADM-02 | CAT-T04, T05, T06, T13, T14, T19 |
| FR-COM-04 | CAT-T09 (lookup only) |
| FR-PPL-03 | CAT-T09, T10 |
| FR-PPL-04 | CAT-T10 |
| FR-DEC-04 | CAT-T10 |
| FR-CTX-05 | CAT-T16 |
| FR-ACT-07 | CAT-T08 (links), CAT-T17 (steps) |
| §8 Service entity | CAT-T02, T03, T04 |
| NFR-05 | CAT-T03, T13, T15 |
| NFR-07 | CAT-T04..T08, T13, T15 |

Gaps: none uncovered in specs §2. Note FR-COM-04 and FR-DEC-04 rely only on read API / `contactsFor` shapes; `statuspage` and `incident` own their mappings.

## Out of scope / deferred

- Frontend (`frontend/apps/web/src/features/catalog/`, specs §8, `TC-CAT-UI-*`): separate plan, depends on CAT-T14 (and T16/T19).
- Security/session handling, exception-to-HTTP mapping and datasource config in `firebreak-app`; `admin` and `common` beyond CAT-T01 minimum.
- `OnCallReferenceValidator` implementations and alert matching (`integrations`), on-call resolution and ranking (`people`).
- ZAP scan and axe-core runs (`TC-CAT-NFR-013/014`): CI pipeline.
- Later phase: nothing required by `requirement.md`.

## Open items

- Planning decisions G1-G37 (plan.md "Planning decisions") are adopted defaults; override only with the spec owner. Notable: 422 for validation, 428 on missing `If-Match`, `AccessPolicy.allows(OrgId, Actor, Permission)` assumed (not in specs), JPA + Flyway chosen for persistence.
- G28: `prune=true` with empty file archives everything; only the dry run guards it (documented, no extra safeguard).
