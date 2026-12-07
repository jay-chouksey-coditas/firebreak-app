# firebreak-incident — Tasks

Declaring incidents, lifecycle state machine, severities and types, restricted incidents and membership, alert ingest and triage (promote / merge / dismiss / report), plus the `features/incident` web area.

Sources: `requirement.md`, `specs.md`, `plan.md` (26 tasks; shorthand `INC`, `INC_T`, `WEB` as defined there), `test.md` (TC-INC-*; plan drops the `TC-INC-` prefix).

## Status snapshot

- Exists: Maven module `backend/firebreak-incident` (parent, `firebreak-common`, `spring-modulith-api`), registered in `backend/pom.xml` and `firebreak-app`; three `package-info.java` files; `firebreak-app` has `FirebreakApplication`, `HealthEndpointTest`, `ModuleStructureTest`; web placeholder `WEB/IncidentPage.tsx` + `index.ts`, area `incident` in `areas.tsx`; `@firebreak/shared` has `IncidentState` (9 states) and `Severity = string`.
- Missing: all source and tests in the module (no `src/test`); `firebreak-common` kernel types (`OrgId`, `UserId`, `ServiceId`, `IncidentId`, `Actor`, `IncidentEvent`, `AuditEvent`, `RequestContext`, exceptions, `ApiError`, `DomainEvent.eventId()/orgId()`); `admin.api` / `catalog.api` (empty scaffolds); any DB/JPA/Flyway/Testcontainers/web/validation dependency; `Clock` bean, exception mapping and `RequestContext` impl in `firebreak-app`; all web components, API client, routes `/incidents`, `/triage`, frontend test runner.

## Prerequisites / cross-module dependencies

- Needs: `firebreak-common` kernel (INC-T01 creates it if no other plan has); minimal `admin.api` (`AccessPolicy`, `Directory`, `OrganisationCreated`) and `catalog.api` (`ServiceCatalog`) slices (INC-T02 creates them with `NotYetImplemented*` placeholders; owners replace later); PostgreSQL + Docker for Testcontainers.
- Allowed Maven deps: `common`, `admin`, `catalog` only. Flyway versions `V100`-`V199` owned here.
- Provides: `IncidentAccess`, `IncidentMembershipService` (used by `people`), `IncidentDeclarationService`, `IncidentQueryService`, `IncidentLifecycleService` (`startReview`/`close`/`isPirRequired` for `pir`), `IncidentLinkService` (for `integrations`), `TriageService.ingest` (for `integrations`), `IncidentBulkQuery` (reporting), `SeverityService`, `IncidentTypeService`, `AuditVisibilityFilter` SPI impl, events in `incident.api.events` (`IncidentDeclared`, `IncidentStateChanged`, member/severity/services/visibility/triage events) consumed by `people`, `timeline`, `comms`, `integrations`, `app`.
- Phasing: INC-T20..T22 are v1; MVP gate = T01..T19 + T23 + T24..T26 (minus v1 pieces).

## Tasks

- [x] **INC-T01 Shared kernel in `firebreak-common`** [MVP]
  - Requirements: enabler (NFR-07, NFR-08 types)
  - Depends on: none (cross-module; skip types another plan already added)
  - Deliverables: `DomainEvent` extension, id records, `Actor`, `IncidentEvent`, `AuditEvent`, `RequestContext`, `FirebreakException` family, `ApiError`
  - Tests: `CommonKernelTest`
  - Done when: `backend\mvnw.cmd verify` passes

- [x] **INC-T02 `admin.api` / `catalog.api` slices and module deps** [MVP]
  - Requirements: NFR-020 (test.md id: dependency rule)
  - Depends on: INC-T01
  - Deliverables: `AccessPolicy`, `Directory`, `OrgRole`, `Plan`, `UserSummary`, `OrganisationCreated` (+ `events` named interface), `ServiceCatalog`, `ServiceView`, placeholders; incident pom deps on admin, catalog
  - Tests: `IncidentDependenciesTest` (NFR-020)
  - Done when: `-pl firebreak-app -am test -Dtest=IncidentDependenciesTest` and `verify` pass

- [x] **INC-T03 Persistence, web and test foundation** [MVP]
  - Requirements: NFR-05 (indexed storage), NFR-13 (error hygiene, test.md id)
  - Depends on: INC-T01
  - Deliverables: JPA/Flyway/Testcontainers deps, `ClockConfig`, `PostgresTestConfig`, `application.yml` (fail on unknown JSON props), test support (`AbstractIncidentTest`, `MutableClock`, `Fixtures`, `TestApiExceptionHandler`)
  - Tests: `FoundationTest`
  - Done when: `backend\mvnw.cmd verify` passes with Docker running

- [x] **INC-T04 Severity definitions** [MVP]
  - Requirements: FR-DEC-03, FR-ADM-01
  - Depends on: INC-T02, INC-T03
  - Deliverables: `SeverityService`, `SeverityDefinitionsChanged`, entity/repo, `SeverityController`, `V101__severity.sql`; at-least-one-active invariant
  - Tests: TC-INC-SEV-001..007, 020..026, 040..044; CWP-009; EVT-014
  - Done when: `-Dtest=SeverityApiTest` passes

- [x] **INC-T05 Incident types** [MVP]
  - Requirements: FR-DEC-06 (entity), FR-ADM-01
  - Depends on: INC-T04
  - Deliverables: `IncidentTypeService`, `Visibility` enum, `IncidentTypesChanged`, `IncidentTypeController`, `V102`
  - Tests: TC-INC-TYP-001..004, 020..023, 040..042; EVT-015
  - Done when: `-Dtest=IncidentTypeApiTest` passes

- [x] **INC-T06 Seeding on `OrganisationCreated`** [MVP]
  - Requirements: FR-DEC-03, FR-DEC-06
  - Depends on: INC-T02, INC-T04, INC-T05
  - Deliverables: `OrganisationSeeder` (4 severities, 4 types, idempotent, transactional)
  - Tests: TC-INC-SEED-001..006 (SEED-003 in T20); EVT-030, EVT-031
  - Done when: `-Dtest=OrganisationSeederTest` passes

- [x] **INC-T07 `Incident` aggregate and state machine (pure domain)** [MVP]
  - Requirements: FR-DOC-04
  - Depends on: INC-T01
  - Deliverables: `IncidentState`, `DeclineReason`, `DeclarationSource`, `TriageOrigin`, `TransitionRules` (20 REST-reachable pairs), `Incident` behaviour methods
  - Tests: TC-INC-LC-001..009, 015, 020..028, 041..047; REO-001..009, 020..028, 040..044; CWP-004
  - Done when: `-Dtest=TransitionRulesTest,IncidentTest` passes

- [x] **INC-T08 Incident persistence, number sequence, audit and event helpers** [MVP]
  - Requirements: FR-DOC-04, NFR-05, NFR-07
  - Depends on: INC-T03, INC-T07
  - Deliverables: `IncidentStore`, `IncidentNumbers` (atomic per-org sequence), `AuditRecorder`, `IncidentMember`, `MemberSource`, `V103` (incident, service, member, link, number tables; indexes), `IncidentFixtures`
  - Tests: TC-INC-DEC-003, 004, 048; NFR-005; AUD-001 (helper part)
  - Done when: `-Dtest=IncidentPersistenceTest` passes

- [x] **INC-T09 `IncidentAccess` and membership** [MVP]
  - Requirements: FR-DEC-07, FR-ADM-04, FR-ADM-06, NFR-08
  - Depends on: INC-T08
  - Deliverables: `IncidentAccess`, `IncidentMembershipService`, `IncidentMemberAdded/Removed`, `IncidentMemberController`; restricted = members only, last-member rule, PAGED upgrade
  - Tests: TC-INC-ACC-001..006, 020, 025..032, 040, 044, 048; MEM-001..009, 020..026, 040..046; EVT-009/010/041
  - Done when: `-Dtest=IncidentAccessTest,IncidentMembershipApiTest` passes

- [x] **INC-T10 Declaration** [MVP]
  - Requirements: FR-DEC-01, FR-DEC-04 (payload), FR-DEC-07, FR-CTX-01
  - Depends on: INC-T04, INC-T05, INC-T08, INC-T09
  - Deliverables: `IncidentDeclarationService.declare`, `DeclareIncident`, `IncidentView`, `KeyTimestamps`, `IncidentLink`, `IncidentDeclared`, `AlertId`, `POST /incidents`
  - Tests: TC-INC-DEC-001..013, 020..038, 040..054 (not 009); EVT-001, 040
  - Done when: `-Dtest=IncidentDeclarationApiTest` passes (declare < 1 s with sleeping listeners)

- [x] **INC-T11 Query, list and by-number** [MVP]
  - Requirements: FR-DEC-04 (incident page data), NFR-05, NFR-08
  - Depends on: INC-T10
  - Deliverables: `IncidentQueryService`, `IncidentFilter`, `IncidentSummary`; `GET /incidents`, `/{id}`, `/by-number/{n}`; visibility filtered in query (no total leaks)
  - Tests: TC-INC-QRY-001..007, 020..023, 040..045; ACC-005, 020..024, 026, 027, 041; DEC-013
  - Done when: `-Dtest=IncidentQueryApiTest` passes

- [x] **INC-T12 Lifecycle transitions, re-open, false alarm, PIR policy** [MVP]
  - Requirements: FR-DOC-04, NFR-08
  - Depends on: INC-T07, INC-T09, INC-T10
  - Deliverables: `IncidentLifecycleService` (`transition`, `isPirRequired`, `startReview`, `close`), `IncidentStateChanged`, `PirPolicy`, `POST /incidents/{id}/transitions`
  - Tests: TC-INC-LC-001..015, 020..048; REO-001..009, 020..045; CWP-004, 008; TS-001; EVT-004, 042
  - Done when: `-Dtest=PirPolicyTest,IncidentLifecycleApiTest` passes

- [x] **INC-T13 Close without PIR** [MVP]
  - Requirements: FR-DOC-04 (decisions C5, L4)
  - Depends on: INC-T12
  - Deliverables: `closeWithoutPir`, `POST /incidents/{id}/close-without-pir`
  - Tests: TC-INC-CWP-001..003, 005..008, 020..027, 040..045
  - Done when: `-Dtest=CloseWithoutPirApiTest` passes

- [x] **INC-T14 Details, severity, services, visibility, external links** [MVP]
  - Requirements: FR-CTX-01, FR-DEC-04 (links), FR-DEC-07
  - Depends on: INC-T12
  - Deliverables: `updateDetails`, `changeSeverity`, `setAffectedServices`, `setVisibility`, `IncidentLinkService`, four change events, PATCH/PUT endpoints (no REST for links)
  - Tests: TC-INC-UPD-001..010, 020..031, 040..051; LNK-001..010; EVT-005..008, 040
  - Done when: `-Dtest=IncidentEditApiTest,IncidentLinkServiceTest` passes

- [x] **INC-T15 Key timestamp correction** [MVP]
  - Requirements: FR-DOC-04, NFR-07
  - Depends on: INC-T12
  - Deliverables: `correctTimestamps`, `KeyTimestampsCorrected`, `PATCH /incidents/{id}/timestamps` (reason only in audit)
  - Tests: TC-INC-TS-002..007, 020..028, 040..046; EVT-013
  - Done when: `-Dtest=KeyTimestampsApiTest` passes

- [x] **INC-T16 Break-glass join** [MVP]
  - Requirements: FR-DEC-07, FR-ADM-04, NFR-07
  - Depends on: INC-T09, INC-T11
  - Deliverables: `breakGlassJoin`, `POST /incidents/by-number/{n}/break-glass` (Admin, reason 10-500, identical 404s)
  - Tests: TC-INC-BG-001..006, 020..029, 040..044; AUD-006
  - Done when: `-Dtest=BreakGlassApiTest` passes

- [x] **INC-T17 Alert entity and ingest** [MVP]
  - Requirements: FR-DEC-02, FR-CTX-03 (data)
  - Depends on: INC-T08, INC-T09
  - Deliverables: `Alert`, `TriageService.ingest`, `AlertQueryService`, `TriageItemCreated/AlertStateChanged/AlertsLinked`, `GET /incidents/{id}/alerts`, `V104`; advisory-lock dedup
  - Tests: TC-INC-ALR-001..008, 020..025, 040..052; EVT-002, 012, 040; NFR-007
  - Done when: `-Dtest=AlertIngestTest` passes

- [x] **INC-T18 Report a problem and triage inbox** [MVP]
  - Requirements: FR-DEC-02
  - Depends on: INC-T17
  - Deliverables: `report`, `listOpen`, `TriageItemView`, `POST/GET /triage`, `GET /triage/{id}`
  - Tests: TC-INC-TRI-001..009, 020..027, 040..046 (not 003, 026); EVT-002; ACC-028
  - Done when: `-Dtest=TriageInboxApiTest` passes

- [x] **INC-T19 Promote, merge and dismiss** [MVP]
  - Requirements: FR-DEC-02
  - Depends on: INC-T10, INC-T18
  - Deliverables: `promote`, `merge`, `dismiss`, `TriageItemDeclined`, three POST endpoints
  - Tests: TC-INC-PRO-001..009, 020..027, 040..043; MRG-001..005, 020..026, 040..042; DIS-001..003, 020..024, 040..043; EVT-003, 011
  - Done when: `-Dtest=TriagePromoteMergeDismissApiTest` passes

- [ ] **INC-T20 Alert severity mapping and suggested severity** [v1]
  - Requirements: FR-ADM-01, FR-DEC-02 (decision C4)
  - Depends on: INC-T06, INC-T19
  - Deliverables: `AlertSeverityMappingService`, `SuggestedSeverityResolver`, `GET/PUT /alert-severity-mapping`, `V105`, seeder + triage view updated
  - Tests: TC-INC-MAP-001..011, 020..024, 040..043; SEED-003
  - Done when: `-Dtest=AlertSeverityMappingApiTest,SuggestedSeverityResolverTest` passes

- [ ] **INC-T21 Duplicate detection** [v1]
  - Requirements: FR-DEC-05
  - Depends on: INC-T10, INC-T11
  - Deliverables: `findSimilarOpen`, `DuplicateCandidate`, `GET /incidents/similar`
  - Tests: TC-INC-DUP-001..008; ACC-022
  - Done when: `-Dtest=DuplicateDetectionApiTest` passes

- [ ] **INC-T22 Bulk query for reporting rebuild** [v1]
  - Requirements: none in specs §2 (decision H4; supports reporting)
  - Depends on: INC-T08
  - Deliverables: `IncidentBulkQuery`, `BulkPage`, `IncidentBulkView`, keyset cursor, system callers only
  - Tests: TC-INC-BLK-001..006
  - Done when: `-Dtest=IncidentBulkQueryTest` passes

- [x] **INC-T23 Audit visibility filter and cross-cutting contract tests** [MVP]
  - Requirements: NFR-02, NFR-03, NFR-05, NFR-07, NFR-08, NFR-11
  - Depends on: INC-T04..T19 (T20..T22 optional)
  - Deliverables: `AuditVisibilityFilter` SPI (admin.api.spi) + `IncidentAuditVisibilityFilter`; `EventContractTest`, `IncidentArchitectureTest`, `IncidentNfrTest`; fixes land in owning classes
  - Tests: TC-INC-AUD-001..008; EVT-016..021; NFR-001..006, 008..010, 012..016, 019, 020
  - Done when: `backend\mvnw.cmd verify` passes incl. `ModuleStructureTest`

- [ ] **INC-T24 Web foundation, incident list, declare dialog** [MVP]
  - Requirements: FR-DEC-01, FR-DEC-03, NFR-09, NFR-10 (requirement.md ids)
  - Depends on: INC-T10, INC-T11
  - Deliverables: vitest setup, shared types, `client.ts`, `SeverityBadge`, `StateBadge`, `IncidentListPage`, `DeclareIncidentDialog`, routes `/incidents`, `/triage`
  - Tests: TC-INC-UI-001..010, 027 (UI-003, UI-010 manual)
  - Done when: `npm run test --workspace @firebreak/web && npm run build && npm run lint` pass

- [ ] **INC-T25 Incident page shell, header, members, timestamps, break-glass, report dialogs** [MVP]
  - Requirements: FR-DEC-04 (page), FR-DEC-07, FR-DOC-04
  - Depends on: INC-T24, INC-T12..T16
  - Deliverables: `IncidentShell`, `IncidentHeader`, `StatePicker`, `MembersDialog`, `BreakGlassDialog`, `KeyTimestampsCard`, `ReportProblemDialog`
  - Tests: TC-INC-UI-012..021, 028, 029
  - Done when: web test, build and lint pass

- [ ] **INC-T26 Triage inbox and config settings (UI)** [MVP; DuplicatePanel v1]
  - Requirements: FR-DEC-02, FR-ADM-01, FR-DEC-05 (panel), NFR-09, NFR-10
  - Depends on: INC-T24, INC-T18..T21
  - Deliverables: `TriageInboxPage`, Promote/Merge/Dismiss dialogs, `SeveritySettings`, `IncidentTypeSettings`, `AlertSeverityMappingSettings`, `DuplicatePanel`
  - Tests: TC-INC-UI-011, 022..026, 030; NFR-017, 018
  - Done when: web test/build/lint and `backend\mvnw.cmd verify` pass

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-DEC-01 | T10, T24 |
| FR-DEC-02 | T17, T18, T19, T20, T26 |
| FR-DEC-03 | T04, T06, T24 |
| FR-DEC-04 (payload/page only) | T10, T11, T14, T25 |
| FR-DEC-05 | T21, T26 |
| FR-DEC-06 (entity) | T05, T06 |
| FR-DEC-07 | T09, T10, T14, T16, T25 |
| FR-ADM-01 | T04, T05, T20, T26 |
| FR-ADM-04 | T09, T16 |
| FR-ADM-06 | T09 (PAGED edit rights) |
| FR-CTX-01 | T10, T14 |
| FR-DOC-04 | T07, T12, T13, T15 |
| NFR-01/02/03 | T23 (also T10) |
| NFR-05 | T03, T08, T11, T23 |
| NFR-07 | T08, T15, T16, T23 |
| NFR-08 | T09, T11, T23 |
| NFR-09/10 (web a11y, mobile) | T24, T26 |
| NFR-11 (retention) | T23 |

Gaps:
- None of the FR rows in specs.md §2 is uncovered. FR-CTX-03 is cited by plan T17 but is not in specs.md §2 (see Open items).

## Out of scope / deferred

- Playwright E2E, real-viewport and timing checks (UI-003, UI-010, NFR-003 push latency, ACC-043 push filtering): need the `app` push relay, auth and API keys.
- API-key identity / 401 handling (TRI-003, TRI-026) and the real `app` exception handler and `RequestContext`.
- Channel creation, video link, paging on declaration: other modules via `IncidentDeclared`. Role/checklist defaults for types (FR-DEC-06 v1) belong to `people`/`actions`.
- Admin area UI that mounts the exported settings components.

## Open items

- Plan T23 labels NFR-09/NFR-020 with test.md-local meanings (clock, dependency rule) while T24/T26 use requirement.md NFR-09/10 (mobile, WCAG); IDs collide, cite by source.
- FR-CTX-03 appears in plan T17 but not in specs.md §2; confirm ownership or add to §2.
- test.md §7 items resolved by plan decisions (e.g. #1, #3, #5, #7, #8, #10, #12, #18, #20, #23, #25, #29, #30) need owner sign-off; duplicate-detection algorithm (#23) is a plan choice.
- Placeholders `NotYetImplementedAdmin/Catalog` must be deleted by the admin and catalog owners.
- Each plan task ends with a commit step; execute only if the user asks.

> Implementation notes (MVP backend, T01-T19, T23): T01/T02 were already provided by the done common/admin/catalog modules. Tests use plain-Java fixtures over H2 (PostgreSQL mode), not Testcontainers; no PG advisory locks - alert dedup uses a unique open_key plus retry. suggestedSeverityId is always null (v1). TriageService.ingest returns null when an alert is ignored. Flyway V200-V202 under db/migration/incident. Deferred: API-key/401 HTTP-level cases, Playwright and timing tests, perf tests (tagged, excluded), EVT/ArchUnit table tests beyond the app-level rules. App wiring: IncidentAccessVisibility (stream) replaces the deny-all default; the AuditVisibilityFilter fallback in AdminSpiFallbacks was removed. Frontend T24-T26 not started.
