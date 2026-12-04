# firebreak-timeline — Tasks

Purpose: the incident timeline (automatic, pinned and manual entries; edit/annotate/retract; key timestamps with TTA/TTM/TTR) behind `com.firebreak.timeline.api`.

Sources: `requirement.md` (§5.6 FR-DOC-*), `backend/firebreak-timeline/specs.md`, `backend/firebreak-timeline/plan.md`, `backend/firebreak-timeline/test.md` (IDs `TC-TL-<AREA>-NNN`; areas MOD, AUTO, VIS, UNK, PIN, MAN, EDIT, ANN, RET, RED, KTS, LINK, QRY, ACC, PUB, CON, UI).

Phasing tags: [MVP] / [v1] / [later]. Task order follows plan.md; do not start v1 before MVP tasks pass.

## Status snapshot

Exists:
- [x] `firebreak-timeline/pom.xml` (depends on `firebreak-common`, `spring-modulith-api`)
- [x] `@ApplicationModule` + `api` `@NamedInterface` + empty `internal` `package-info.java`
- [x] Module registered in `backend/pom.xml` and `firebreak-app`; `ModuleStructureTest` and `HealthEndpointTest` exist in app
- [x] `common` has only `DomainEvent { Instant occurredAt(); }`

Missing:
- [ ] All functional code (domain, API, listener, REST, DB schema), no `src/test`
- [ ] Test deps (Boot test, Testcontainers, ArchUnit) and Flyway/JDBC/PostgreSQL wiring
- [ ] `common` types: `IncidentEvent`, `Actor`, `AuditEvent`, ids, `RequestContext`, `Clock` bean, `ApiError`, exceptions
- [ ] Upstream event classes and ports (`IncidentAccess`, `admin.api`, `ParticipantService`, `actions.api`): all other modules are empty scaffolds

## Prerequisites / cross-module dependencies

Needed first:
- `firebreak-common`: `IncidentEvent` (with `timelineVisible()`), `DomainEvent.eventId()`, `Actor`, `AuditEvent`, ids, `RequestContext`, `ApiError`, `Validation/Conflict/NotFound/ForbiddenException` (added in T01/T02, coordinate with common owner).
- `firebreak-app`: `Clock` bean, datasource config, exception-to-HTTP advice, Modulith event publication registry.
- Owner modules' `api` / `api.events` (T12 and port adapters only): `incident` (events, `IncidentAccess`, timestamps read), `people` (`ParticipantService`), `context` (`EvidenceAttached`, `EvidenceRedacted`, `CurrentStateUpdated`, hypothesis), `comms`, `statuspage`, `actions` (`ActionLookup`), `admin` (history/audit read, display names). Until each exists, ports use stubs and the event falls to `OTHER` (spec-compliant).
- Never depend on `catalog` or `integrations` (AC20).

Provides to others:
- `TimelineService` (manual entries, edit, annotate, retract, pin/unpin via `integrations`), `TimelineQueries`, `KeyTimestampQueries` (to `pir`, `reporting`).
- Five published events: `TimelineEntryAdded/Edited/Annotated/Retracted`, `KeyTimestampsUpdated` (all `timelineVisible()=false`).
- REST under `/api/v1/incidents/{incidentId}/timeline` and `/key-timestamps`; `AuditEvent`s for `admin`.

## Tasks

- [ ] **TL-T01 Prerequisites: common types and module build wiring** [MVP]
  - Requirements: enabler for all (NFR-004 clock, CON-014).
  - Depends on: `firebreak-common` owner; scaffold.
  - Deliverables: common `OrgId/IncidentId/UserId`, sealed `Actor` (3 subtypes), `IncidentEvent`, `AuditEvent`, `RequestContext`, `ApiError`, `DomainEvent.eventId()`; timeline pom deps (jdbc, flyway, postgresql, modulith-starter-jdbc, micrometer, test deps); `PostgresIntegrationTest`, `FixedClockConfig` (T0 = 2026-12-03T10:00:00Z).
  - Tests: `CommonContractsTest` (default `timelineVisible()==true`, `Actor` sealed with 3 permitted).
  - Done when: `backend\mvnw.cmd -pl firebreak-common,firebreak-timeline -am verify` and `-pl firebreak-app -am verify` pass.

- [ ] **TL-T02 Domain model, enums and invariants** [MVP]
  - Requirements: FR-DOC-01, FR-DOC-02, FR-DOC-03 (spec §3.1 T1-T8).
  - Depends on: TL-T01.
  - Deliverables: `api` ids/enums/views (`TimelineEntryType`, `Origin`, `TimelineEntryView`, `AnnotationView`); `internal/domain` `TimelineEntry` (factories `manual`/`automatic`, `edit`, `retract`), `Annotation`, `EntryOrder`, `EntryLimits`, `Truncator`.
  - Tests: TC-TL-MOD-001/004/006/010/012/013/020/026, MAN-004/005/021/040, AUTO-043.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am test -Dtest=TimelineEntryTest,EntryOrderTest` passes.

- [ ] **TL-T03 Persistence, sequence assignment and cursor paging** [MVP]
  - Requirements: FR-DOC-01, NFR-005 (index), T1, T7.
  - Depends on: TL-T02.
  - Deliverables: `V100__timeline.sql` (entry, annotation, entry_action, key_timestamps; unique dedupe and sequence; paging index), `TimelineEntryRepository` (insert with duplicate result, `findPage`, optimistic `save`), `CursorCodec`, `IncidentSequence` (row-lock counter).
  - Tests: TC-TL-MOD-002/003/005/011/023/024/025, QRY-030/031/034, QRY-022.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=TimelineEntryRepositoryIT` passes (20 parallel inserts, tied-cursor paging, EXPLAIN uses index).

- [ ] **TL-T04 Published events and audit helper** [MVP]
  - Requirements: NFR-03 (real-time push source), NFR-07 (audit), FR-DOC-03.
  - Depends on: TL-T02.
  - Deliverables: five `api.events` records (`timelineVisible()=false`), `TimelineEvents` publisher + `AuditEvent` factory; `TimelineEntryAdded` serialised <= 4 KB.
  - Tests: TC-TL-PUB-001..005/008/010/011/013/020, CON-006/008, NFR-006.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am test -Dtest=PublishedEventsTest,TimelineEventsTest` passes.

- [ ] **TL-T05 Generic recorder, `timelineVisible` skip, unknown-event rule** [MVP]
  - Requirements: FR-DOC-01, FR-COM-08, NFR-004, NFR-011.
  - Depends on: TL-T03, TL-T04.
  - Deliverables: `TimelineRecorder` (`@ApplicationModuleListener` on `IncidentEvent`), `EntryMapper` SPI, `EntryMapperRegistry`, `UnknownEventMapper`, `Humanizer`, `UnmappedEventMetrics` (counter + one WARN per class); dedupe on `eventId`; truncation of oversized/unserialisable raw payload.
  - Tests: TC-TL-VIS-001..022, UNK-001..025, AUTO-040/041/032/036, MOD-021.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=TimelineRecorderIT -Dtest=HumanizerTest,UnknownEventMapperTest` passes.

- [ ] **TL-T06 `TimelineService` manual entries and `TimelineQueries`** [MVP]
  - Requirements: FR-DOC-02, FR-DOC-05 (read model for PIR).
  - Depends on: TL-T05.
  - Deliverables: `TimelineService.addManualEntry`, `TimelineQueries` (`list`, `listAll`, `get`), `TimelineFilter` (incl. `changedSince`), `TimelinePage`, `PageRequest`; impls in `internal/command`, `internal/query`; reject/strip `\u0000`.
  - Tests: TC-TL-MAN-001..051 (service level), MOD-012, QRY-007/009/010/035, UNK-004/005, RET-020.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=ManualEntryIT,TimelineQueriesIT` passes.

- [ ] **TL-T07 Key timestamps, acknowledgement rule, TTA/TTM/TTR** [MVP]
  - Requirements: FR-DOC-04 (decisions C3, C7).
  - Depends on: TL-T05, TL-T04; `IncidentTimestampPort` (stub until `incident.api`).
  - Deliverables: `api.KeyTimestamps`, `KeyTimestampQueries.get`; `KeyTimestampCalculator` (pure), `KeyTimestampsService`, `KeyTimestampRepository` (row lock), `IncidentTimestampPort`, `LifecycleHook` wired into recorder; `KeyTimestampsUpdated` only on real change.
  - Tests: TC-TL-KTS-001..018, 030..034, 040..048, AUTO-033/035, AC11-13/AC19.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dtest=KeyTimestampCalculatorTest -Dit.test=KeyTimestampsIT` passes.

- [ ] **TL-T08 Edit, annotate, retract (optimistic locking, history)** [MVP]
  - Requirements: FR-DOC-03, NFR-07.
  - Depends on: TL-T06.
  - Deliverables: `editEntry(expectedVersion)`, `annotate`, `editAnnotation` (author only), `retractEntry`; `api.EditEntry`; `EntryJson` audit projection.
  - Tests: TC-TL-EDIT-001..038, ANN-001..025, RET-001..023, MOD-005/007/008/010, AC7-AC9.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=EditEntryIT,AnnotationIT,RetractEntryIT` passes.

- [ ] **TL-T09 Pinned messages (`integrations` entry point)** [MVP]
  - Requirements: FR-DOC-02.
  - Depends on: TL-T06 (TL-T03 duplicate path).
  - Deliverables: `api.PinMessage`/`UnpinMessage`, `pinMessage`/`unpinMessage`, `IncidentLookupPort`; dedupe key `source:channel:messageId`; idempotent pin, re-pin un-retracts.
  - Tests: TC-TL-PIN-001..033, CON-009, AC10.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=PinMessageIT` passes.

- [ ] **TL-T10 Evidence redaction** [MVP]
  - Requirements: NFR-08, FR-CTX-06, spec T2 exception/T4.
  - Depends on: TL-T05, TL-T08; `EvidenceAttached` mapper (TL-T12) or test double.
  - Deliverables: `EvidenceRedactedHandler`, `EntryMapperRegistry.suppress`, `findByEvidenceId`, evidence audit projection without label/url, tombstone for early redaction.
  - Tests: TC-TL-RED-001..025, EDIT-038.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=EvidenceRedactionIT` passes.

- [ ] **TL-T11 REST API, access control, error mapping** [MVP]
  - Requirements: FR-DEC-07, NFR-08 (restricted incidents), FR-DOC-02/03/04 (HTTP surface).
  - Depends on: TL-T06..T09; `AccessPort` (adapters when `admin.api`, `incident.api`, `people.api` exist); app exception advice.
  - Deliverables: `TimelineController`, `KeyTimestampsController`, DTOs, `AccessPort`, `HistoryPort`, `EtagSupport` (`If-Match`); check order 404 -> 403 -> 422 -> 409; 428 on missing `If-Match`; key-timestamps read-only.
  - Tests: TC-TL-ACC-001..024, QRY-001..037, MAN-025..032, EDIT-015..019, ANN-012..016, KTS-012/015/031/032/046, PIN-014, AC14, AC17.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am test -Dtest=TimelineControllerTest,RestrictedIncidentAccessTest` passes.

- [ ] **TL-T12 Upstream event mappers (gated on owner events)** [MVP; each mapper blocked until its owner publishes the event]
  - Requirements: FR-DOC-01, FR-COM-08, FR-CTX-06.
  - Depends on: TL-T05, TL-T07, TL-T10; owner modules `incident`, `people`, `context`, `comms`, `statuspage`, `actions`.
  - Deliverables: 17 mappers + `ComponentStateChangedListener` (18 events) under `internal/record/mappers/`, real `IncidentTimestampPort`/`IncidentLookupPort` adapters; titles per spec §6.1; one commit per owner module.
  - Tests: TC-TL-AUTO-001..027, 030..031, 034, 044..050, CON-001/003/005, UNK-007, AC1/AC18.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dtest='*MapperTest,EventContractTest' -Dit.test=AllMappersIT` passes.

- [ ] **TL-T13 Architecture, contract and non-functional gates** [MVP]
  - Requirements: NFR-001..013 (backend parts), NFR-007/008.
  - Depends on: TL-T01..T12.
  - Deliverables: `ArchitectureTest` (ArchUnit), `NfrLoadIT` (tag `nfr`), `AuditCompletenessIT`; optional `ModuleStructureTest` whitelist update.
  - Tests: TC-TL-CON-006/007/011/012/014, PUB-012, VIS-011, NFR (§4), AUTO-049.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify` and whole-backend `backend\mvnw.cmd verify` pass.

- [ ] **TL-T14 Hypothesis mapper, action links, reporting reads** [v1]
  - Requirements: FR-CTX-07, FR-ACT-03, FR-RPT-02.
  - Depends on: TL-T08, TL-T12; `actions.api` (`ActionLookupPort`), `context` hypothesis event.
  - Deliverables: `HypothesisStatusChangedMapper`, `linkAction`/`unlinkAction`/`linkedTo`, `actionId` filter, `KeyTimestampQueries.findResolvedBetween`/`page`, `KeyTimestampPage`.
  - Tests: TC-TL-AUTO-023/031, LINK-001..023, KTS-019/020/035/049, PIN-025.
  - Done when: `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dtest=HypothesisMapperTest -Dit.test=ActionLinkIT,KeyTimestampReportingIT` passes.

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-DOC-01 | T02, T03, T05, T12 |
| FR-DOC-02 | T02, T06, T09, T11 |
| FR-DOC-03 | T02, T04, T08, T11 |
| FR-DOC-04 | T07, T11 |
| FR-DOC-05 | T06, T07 (read APIs), T11 |
| FR-COM-08 | T05, T12 |
| FR-CTX-06 | T10, T12 |
| FR-DEC-07 / NFR-08 | T10, T11 |
| FR-ACT-03 | T14 |
| FR-RPT-02 | T14 |
| FR-CTX-07 (hypothesis mapper) | T14 |
| NFR-002/005 (perf, index) | T03, T13 |
| NFR-004/011 (clock, replay) | T01, T05, T13 |
| NFR-006/007 (events, audit) | T04, T13 |
| FR-CTX-09, FR-DOC-09, FR-COM-09 | none (Later, see below) |

Gaps: none among MVP/v1 FRs in specs.md §2. FR-CTX-09/DOC-09/COM-09 are consumed by other modules and need no timeline task beyond the existing read APIs (CON-013 digest source deferred).

## Out of scope / deferred

- Frontend `features/timeline/` (spec §8, `TC-TL-UI-*`, PUB-006/007/021/022, ACC-022/023): separate frontend plan, depends on TL-T11 JSON and `@firebreak/shared` DTOs (CON-015).
- Push relay transport, per-subscriber access check (A6), cross-node delivery (NFR-001, NFR-010): `firebreak-app` (AC15).
- [later] `TimelineDigestSource` (CON-013) once `context.api.spi` exists; retention purge (NFR-014); AI features.

## Open items

- GAP-01 evidence audit content (resolved in T10 by never auditing label/url; flag to spec owner).
- Spec silent / assumed in plan: `changedSince` rule (GAP-13), `PageAcknowledged.ackAt` vs `occurredAt` (GAP-04), `IntegrationActor` acks count (GAP-06), missing `If-Match` -> 428 (GAP-07), `findResolvedBetween` bounds (GAP-21), `IncidentDeclared` needs promoter/declarer discriminator, `editAnnotation` missing from spec §4 API, `from > to` -> 422. Full list: test.md §7.
- Decisions referenced: C3, C7, E5, G1, G2, K3, L1 (docs/open-questions.md).
