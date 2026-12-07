# firebreak-people — Tasks

Incident roles and handovers, participants, on-call lookup, paging with fallback and acknowledgement, plus REST API and events (requirement.md §5.2, FR-PPL-01..08).

Sources: `requirement.md` (v0.3), `specs.md`, `plan.md` (17 tasks), `test.md` (TC-PPL-*; plan drops the `TC-PPL-` prefix in its IDs).

## Status snapshot

- Exists (as of the MVP tasks T01..T14, see their Status lines): the module is implemented and tested; the original snapshot read: Maven module registered in `backend/pom.xml` and `firebreak-app`; depends on `firebreak-common` + `spring-modulith-api`; packages `com.firebreak.people`, `.api`, `.internal` with `package-info.java` only; `ModuleStructureTest` passes on the empty module; `firebreak-common` has only `DomainEvent { occurredAt() }`.
- Missing: every class (api types, services, SPIs, events, controllers, tests, `src/test`); pom deps for web/validation/test; common kernel types (`OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId`, `IncidentEvent`, `Actor`, `AuditEvent`, `RequestContext`, `FirebreakException` family, `ApiError`, `DomainEvent.eventId()/orgId()`); upstream `admin/catalog/incident/context` `api` types; frontend `features/people/` (separate plan).

## Prerequisites / cross-module dependencies

- Needs `firebreak-common` kernel types (PPL-T01 adds missing ones, coordinate with common's owner).
- Needs, only for PPL-T14+: `admin.api` (`Directory`, `AccessPolicy`, `PagedParticipation`, `escalationContacts`), `catalog.api` (service owner + on-call ref), `incident.api` (`IncidentAccess`, `IncidentMembershipService`, `IncidentDeclared`, `IncidentStateChanged`), `context.api` (v1), `firebreak-app` `RequestContext` and exception mapping. Until then people uses its own `internal.port.*` with fakes.
- Provides to others: `RoleAssignmentService.holderOf` (comms reminders), `RoleDefinitionService`, `ParticipantService`, `OnCallService`, `PagingService`, `ShiftHandoverService`, `ResponderLoadQuery`, `PeopleBulkQuery` (reporting), `OnCallProvider` and `DirectPageChannel` SPIs (implemented by `integrations`), events in `people.api.events` (consumed by `timeline`, `reporting`).

## Tasks

- [x] **PPL-T01 Foundations (pom, kernel gate, ports, test support)** [MVP]
  - Requirements: none directly (enabler; NFR-04 clock/SPI constraints)
  - Depends on: `firebreak-common`
  - Deliverables: pom deps (web, validation, test); missing common kernel types; `internal.port` (`DirectoryPort`, `OrgAccessPort`, `PagedParticipationPort`, `CatalogPort`, `IncidentPort`); `api` shells; `testsupport` (`MutableClock`, `RecordingEvents`, fakes, `Fixtures`)
  - Tests: `FixturesTest` (test.md §1.5 fixtures)
  - Done when: `backend\mvnw.cmd -pl firebreak-people -am test -Dtest=FixturesTest -Dsurefire.failIfNoSpecifiedTests=false` and `-pl firebreak-app -am test -Dtest=ModuleStructureTest` pass
  - Status: Done. Notes: ports and fakes as planned; kernel types now live in firebreak-common; JDBC (H2 PG-mode) test fixture `PeopleFixture` over Flyway `db/migration/people/V300__people.sql` (registered in firebreak-app application.yml).

- [x] **PPL-T02 Role definitions** [MVP]
  - Requirements: FR-PPL-01, FR-ADM-01
  - Depends on: PPL-T01
  - Deliverables: `RoleDefinitionService`, `RoleDefinition` + id/new/changes records, in-memory repo, `BuiltInRoles` (IC, COMMS_LEAD, SCRIBE, TECH_LEAD seeded idempotently), slug keys, audit-only events
  - Tests: TC-PPL-ROLEDEF-001..009, 012..014, 020..028, 030..035, 037
  - Done when: `-Dtest=RoleDefinitionServiceTest` passes
  - Status: Done. Notes: JDBC repository (not in-memory); built-in keys are upper-case (`IC`, `COMMS_LEAD`, `SCRIBE`, `TECH_LEAD`).

- [x] **PPL-T03 Participants** [MVP]
  - Requirements: FR-PPL-06, FR-ADM-06 (participation/seatless flag)
  - Depends on: PPL-T01
  - Deliverables: `ParticipantService`, `ParticipantView`, sessions, `ParticipantJoined/Left` events, striped lock per (incident, user), internal `endAllSessions/closeSession`
  - Tests: TC-PPL-PART-001..008, 021, 030..033, 036; SEAT-004/005/033; EVT-005/006
  - Done when: `-Dtest=ParticipantServiceTest` passes
  - Status: Done. Notes: `list` and `leave` now enforce incident view access (404 for restricted non-members).

- [x] **PPL-T04 Role assignment, reassignment, handover, unassignment** [MVP]
  - Requirements: FR-PPL-02
  - Depends on: PPL-T02, PPL-T03
  - Deliverables: `RoleAssignmentService`, `RoleAssignmentView`, `RoleAssigned/RoleHandedOver/RoleUnassigned`, per-incident striped lock, internal `assignDefaultIc` and `moveRoles` hook, never-delete history
  - Tests: TC-PPL-ROLE-001..019, 030..042, 050..063 (concurrency 052/053 are Review Focus 1)
  - Done when: `-Dtest=RoleAssignmentServiceTest` passes (no double IC holder under parallel claims)
  - Status: Done. Notes: audit found `current/history` had no view check and assign/handover/unassign no edit check; now `requireView` / `requireEdit` via IncidentPort (viewer 403, non-member 404). `moveRoles` hook is part of PPL-T15, not built.

- [x] **PPL-T05 People settings** [MVP]
  - Requirements: FR-PPL-04 (direct channel defaults), FR-PPL-08 (threshold setting)
  - Depends on: PPL-T01
  - Deliverables: `PeopleSettingsService`, `PeopleSettings` (defaults `[PUSH,SMS,VOICE]`, PT5M, fatigue null), `PageChannel`, bounds validation
  - Tests: TC-PPL-SET-001..003, 020..025, 030..033
  - Done when: `-Dtest=PeopleSettingsServiceTest` passes
  - Status: Done.

- [x] **PPL-T06 On-call lookup and cache** [MVP]
  - Requirements: FR-PPL-03, FR-PPL-05, NFR-02 (3 s SPI timeout)
  - Depends on: PPL-T01
  - Deliverables: `OnCallService`, `OnCallAnswer/OnCallResponder`, `OnCallProvider` SPI + `OnCallRef`, `OnCallCache` (60 s TTL, 24 h fallback), `SpiTimeouts`, owning-team fallback
  - Tests: TC-PPL-ONCALL-001..011, 020, 022, 025, 026, 030..038; EVT-028
  - Done when: `-Dtest=OnCallServiceTest` passes
  - Status: Done. Notes: tool failure with nothing cached answers from the owning team with no warning (stale flag only for cached answers).

- [x] **PPL-T07 Paging core: recipients, routing, dispatch** [MVP]
  - Requirements: FR-PPL-04, FR-DEC-04 (paging), FR-DEC-07, FR-ADM-06, NFR-02, NFR-04
  - Depends on: PPL-T03, PPL-T05, PPL-T06
  - Deliverables: `PagingService.page/cancel/list`, `PageView`, `DirectPageChannel` SPI, `Page` aggregate, `RecipientResolver`, `RouteSelector`, `DirectSender`, `PageMessageFactory` (no title for restricted), `pagingExecutor`, page events, `triggerDeclarationPage`
  - Tests: TC-PPL-PAGE-001..004, 006..009, 011..020, 030..035, 037..039, 050..057, 059..063; FALLBACK-001..004, 010, 011, 020, 023, 038; SEAT-001, 007, 021, 022, 030..032, 034; DECL-006/007; EVT-007/008/019/029
  - Done when: `-Dtest='Paging*Test,RecipientResolverTest'` passes (10 s dispatch under fake clock)
  - Status: Done. Notes: `RecipientResolver`, `RouteSelector`, `DirectSender` are folded into `PageDispatcher` (tested by `RecipientResolverTest`, `PagingRoutingTest`); route enum is `DIRECT / ON_CALL_TOOL / FALLBACK_DIRECT`.

- [x] **PPL-T08 Direct-page escalation timers and delivery status** [MVP]
  - Requirements: FR-PPL-04, NFR-02
  - Depends on: PPL-T07
  - Deliverables: `PageEscalationSweeper.runDue()` (5 s schedule), `EscalationPlanner`, `recordDeliveryStatus`, `PageUnacknowledged`, compare-and-set state transitions
  - Tests: TC-PPL-FALLBACK-005..009, 012, 021, 022, 030..037; END-006
  - Done when: `-Dtest=PageEscalationTest` and `PagingServiceTest` pass
  - Status: Done.

- [x] **PPL-T09 Acknowledgements and paged participation** [MVP]
  - Requirements: FR-PPL-04, FR-PPL-06, FR-ADM-06
  - Depends on: PPL-T03, PPL-T07, PPL-T08
  - Deliverables: `PagingService.acknowledge/recordProviderAck`, `AckTokenService` (HMAC, 24 h), `AckService`, `PageAcknowledged`, `ExternalResponder`, buffered early provider acks
  - Tests: TC-PPL-ACK-001..007, 020..028, 030..037; SEAT-002..006, 020; PAGE-057/058; EVT-009/013/025/026
  - Done when: `-Dtest='AckServiceTest,AckTokenServiceTest'` and all paging tests pass
  - Status: Done.

- [x] **PPL-T10 Declaration and incident-end handlers** [MVP]
  - Requirements: FR-PPL-02, FR-DEC-04, FR-ADM-06
  - Depends on: PPL-T04, PPL-T07, PPL-T09
  - Deliverables: `DeclarationHandler`, `IncidentEndHandler`, `DeclaredFacts/IncidentEndedFacts`, `ProcessedEventLog`, `cancelOpenPages`; idempotent on redelivery/replay
  - Tests: TC-PPL-DECL-001..007, 009, 020..024, 030..036; END-001..006, 020..022, 030..033; SEAT-006; EVT-020..024
  - Done when: `-Dtest='DeclarationHandlerTest,IncidentEndHandlerTest'` passes
  - Status: Done.

- [x] **PPL-T11 REST: role definitions, settings, roles, participants** [MVP]
  - Requirements: FR-PPL-01, FR-PPL-02, FR-PPL-06, FR-ADM-01, NFR-08
  - Depends on: PPL-T02..T05
  - Deliverables: `RoleDefinitionController`, `PeopleSettingsController`, `IncidentRolesController`, `ParticipantsController`, `IncidentGate` (no-view -> 404); `TestExceptionHandler`
  - Tests: TC-PPL-ROLEDEF-*, ROLE-*, PART-001..004, 009, 020, 022, 023; SET-001/002/020/021; ACC-001..003, 020, 021, 025..027, 030
  - Done when: `-Dtest='*ControllerTest,AccessSweepTest'` passes
  - Status: Done. Notes: access is enforced in the services through `IncidentPort` (no separate `IncidentGate`); `WebHarness` (standalone MockMvc with a stand-in for the app's 404/403/409/401 mapping) replaces `TestExceptionHandler`. `AccessSweepTest` covers ACC-001..003, 020..022, 025, 030, 033 (on-call 403 after downgrade); ACC-026 (401 for anonymous) and ACC-031 (API key) are owned by the app security chain (`SecurityChainIntegrationTest`), here only checked as 401/404 behind the chain. JSON ids use a test-local serializer module (the app's `IdJson` is package-private).

- [x] **PPL-T12 REST: on-call, pages, acknowledge** [MVP]
  - Requirements: FR-PPL-03, FR-PPL-04, NFR-08, NFR-09
  - Depends on: PPL-T06, PPL-T07, PPL-T09, PPL-T11
  - Deliverables: `OnCallController`, `PagesController`, `PageAckController` (session or token ack; 401/410/403 mapping)
  - Tests: TC-PPL-ONCALL-001, 004, 020..024; PAGE-001, 007, 008, 010, 030..039; ACK-002, 003, 020..022, 028, 037; ACC-022, 024
  - Done when: `backend\mvnw.cmd -pl firebreak-people -am test` passes
  - Status: Done. Notes: ack lives in `PagesController` (session `POST /pages/{id}/acknowledge`, token `?token=` or public `POST /pages/{id}/ack`); 401 bad token, 410 expired, 403 other page's token.

- [x] **PPL-T13 Event, audit and non-functional contract checks** [MVP]
  - Requirements: NFR-02, NFR-03, NFR-04, NFR-07, NFR-08
  - Depends on: PPL-T02..T10
  - Deliverables: `MicrometerPagingMetrics` (`paging.dispatch.latency`, adds micrometer-core), `EventContractTest`, `AuditCoverageTest`, `PagingNonFunctionalTest`; missing audit publications fixed at owning service
  - Tests: TC-PPL-EVT-001..016, 028, 029; LOAD-003; NFR-003/004/008/009/011
  - Done when: full module suite + `ModuleStructureTest` pass
  - Status: Done. Notes: event shapes pinned by `src/test/resources/event-snapshots` (regenerate with `-Dpeople.updateSnapshots=true`). NFR-001/005/014 wall-clock load tests, NFR-006/010/012/013 not in this module; NFR-007 checked as cache-call count only.

- [x] **PPL-T14 Wire real adapters and event listeners** [MVP]
  - Requirements: FR-PPL-02, FR-DEC-04, FR-ADM-06 (real wiring)
  - Depends on: `admin.api`, `catalog.api`, `incident.api`, `firebreak-app` RequestContext; PPL-T10
  - Deliverables: adapters (`Directory`, `OrgAccess`, `PagedParticipation`, `Catalog`, `Incident`), `IncidentEventListeners` (`IncidentDeclared`, `IncidentStateChanged` only); pom deps on admin/catalog/incident
  - Tests: `*AdapterTest`, `IncidentEventListenersTest`; TC-PPL-EVT-020..024, EVT-030, ACC-032/033
  - Done when: `backend\mvnw.cmd verify` passes incl. `ModuleStructureTest` (no cycles)
  - Status: Done with real adapters for `admin.api` (Directory, AccessPolicy, PagedParticipation), `catalog.api` and `incident.api` (`IncidentAdapter`, `IncidentEventListeners` for `IncidentDeclared` / `IncidentStateChanged` only). No `context` port is needed before PPL-T15. `OnCallProvider` / `DirectPageChannel` have no implementations yet (integrations unbuilt): they are looked up via `ObjectProvider`, no app fallback bean (a fake 'delivered' would hide an outage); tool pages fall back to direct, and direct pages record failed deliveries. EVT-030 (`UserDeactivated`/`OrgRoleChanged`): no reaction implemented, still an open question. ACC-032/033 covered at port/adapter level (`endPagedParticipation` on end; org role downgrade through `OrgAccessPort`). Listener reads severity key/title live and falls back to event data when incident.api needs a request.

- [ ] **PPL-T15 Shift handovers** [v1, blocked on `context.api` and PPL-T14]
  - Requirements: FR-PPL-07
  - Depends on: PPL-T04, PPL-T14, `context.api`
  - Deliverables: `ShiftHandoverService`, `ContextPort/ContextAdapter`, `moveRoles` atomic move, `ShiftHandoverCompleted`, controller behind `firebreak.people.v1.enabled`
  - Tests: TC-PPL-SHIFT-001..007, 020..024, 030..034; ACC-023; EVT-003/011
  - Done when: `-Dtest='ShiftHandover*Test'` and `ModuleStructureTest` pass

- [ ] **PPL-T16 Incident-type default roles and `PeopleBulkQuery`** [v1, blocked on `incident.api` types, system-caller notion in admin]
  - Requirements: FR-DEC-06, FR-RPT-05 (bulk read)
  - Depends on: PPL-T14, PPL-T02, PPL-T04
  - Deliverables: `defaultsForType`, `IncidentPort.typeExists`, `PeopleBulkQuery` (opaque cursor, system callers only)
  - Tests: TC-PPL-ROLEDEF-010, 011, 036, 038; DECL-008; LOAD-004, 020, 031; ACC-028
  - Done when: `-Dtest='RoleDefaultsForTypeTest,PeopleBulkQueryTest'` + module suite pass

- [ ] **PPL-T17 Responder fatigue and load query** [later]
  - Requirements: FR-PPL-08, FR-RPT-05
  - Depends on: PPL-T03, PPL-T05, PPL-T07
  - Deliverables: `FatigueMonitor.runDue()`, `ResponderFatigueThresholdReached` (not timeline-visible), `ResponderLoadQuery/ResponderLoad`, fatigue flag in `ParticipantView`
  - Tests: TC-PPL-FAT-001..004, 020..022, 030..035; END-007; LOAD-001, 002, 021, 030; EVT-012
  - Done when: `-Dtest='FatigueMonitorTest,ResponderLoadQueryTest'` + `ModuleStructureTest` pass

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-PPL-01 | T02, T11 |
| FR-PPL-02 | T04, T10, T11, T14 |
| FR-PPL-03 | T06, T12 |
| FR-PPL-04 | T05, T07, T08, T09, T12 |
| FR-PPL-05 | T06 (consumed via `CatalogPort`) |
| FR-PPL-06 | T03, T09, T11 |
| FR-PPL-07 | T15 |
| FR-PPL-08 | T05 (setting), T17 |
| FR-DEC-04 | T07, T10, T14 |
| FR-DEC-06 | T16 |
| FR-DEC-07 | T07 |
| FR-ADM-01 | T02, T11 |
| FR-ADM-06 | T03, T07, T09, T10 (participation only) |
| FR-RPT-05 | T16, T17 |
| NFR-02 | T06, T07, T08, T13 |
| NFR-03/07 | T13 |
| NFR-04 | T07, T13 |
| NFR-08 | T11, T12, T13 |
| NFR-09 | T12, T13 |

Gaps:
- FR-ADM-06 "admin told afterwards" (v1 admin notice, specs §2) has no task in plan.md.
- FR-PPL-08 "rotate prompt" is covered only as an IC-addressed event; no UI/notification delivery task (frontend out of plan).

## Out of scope / deferred

- Frontend `frontend/apps/web/src/features/people/` (specs §8, UI-001..032, NFR-006/012/013): separate frontend plan.
- Real integrations (PagerDuty, Opsgenie, Grafana OnCall, SMS, voice, push, Slack) live in `integrations`; load tests NFR-001/002/005/007/014 and NFR-010 belong to the app-level test pass.
- Durable storage: done in PPL-T01..T14 (JDBC + Flyway V300).

## Open items

- Plan decisions for test.md §7 gaps (G-03..G-51) are taken in plan.md "Decisions this plan takes"; confirm with owners.
- G-15/EVT-030: whether people must react to `UserDeactivated` / `OrgRoleChanged` (none planned; record as open question in PPL-T14).
- How `catalog` exposes `OnCallRef` and whether `reporting` already owns the bulk-page type (check before PPL-T16).
- PERSON pages are always DIRECT (mapping person to tool user unspecified, G-26); specs §3.4 allows tool routing.
- Spec typo in `GET/PUT /people/settings` row fixed in code only (G-02).
