# firebreak-common — Tasks

Shared kernel (typed ids, `Actor`, events, `AuditEvent`, `RequestContext`, exceptions, `ApiError`) plus the app-side JSON/exception contract and architecture rules common owns.

Sources: `requirement.md` (FR-DOC-01, FR-DEC-07, NFR-06/07/08), `backend/firebreak-common/specs.md`, `backend/firebreak-common/plan.md`, `backend/firebreak-common/test.md` (TC-CMN-*, gaps G-01..G-22).

Phase: every task is **MVP** (specs.md has no per-phase split; common is the foundation every other module needs).

## Status snapshot

Exists (scaffold):
- [x] `firebreak-common/pom.xml` (only `spring-modulith-api`), `package-info` with `@ApplicationModule(type = OPEN)` (KRN-007 already true).
- [x] `DomainEvent` with only `occurredAt()`.
- [x] `firebreak-app`: `FirebreakApplication`, `HealthEndpointTest`, `ModuleStructureTest` (`AREAS` excludes common); 12 empty feature modules; parent POM (JDK 25 enforcer, Modulith BOM).

Missing: all other specs §2 types; `DomainEvent.eventId()/orgId()`; all `firebreak-common/src/test` (no JUnit/AssertJ yet); Jackson wiring, `ApiExceptionHandler`, `ClockConfig` in app; ArchUnit rules (kernel scope, event/Clock conventions, dependency matrix) and their self-tests; TS mirror types in `@firebreak/shared`.

## Prerequisites / cross-module dependencies

- Needs: nothing from other modules (common is the root). Tasks 5-9 live in `firebreak-app` (test + config only) and need `spring-modulith-starter-test` (ArchUnit) already there.
- Provides to others: ids, `Actor`, `DomainEvent`/`IncidentEvent`, `AuditEvent`, `RequestContext`, exception hierarchy, `ApiError` (consumed by app T5-T9, admin, incident, timeline, every event publisher); the JSON contract and architecture rules that every later module must keep green.
- Decisions to honour: K2 (`RequestContext` impl only in app), K3 (`SeatlessParticipationRecorded` sole non-`IncidentEvent`), G2/E5 (hidden-timeline events), B4 (ids only in Actor/audit).
- Overlap with app plan: see "Open items" (ClockConfig, ApiExceptionHandler and dependency-matrix rules appear in both plans).

## Tasks

- [ ] **CMN-T01 Test setup and typed ids** [MVP]
  - Requirements: specs §2 ids; AC3 (ids reject null).
  - Depends on: none.
  - Deliverables: test-scope JUnit 5 + AssertJ in `pom.xml`; records `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId` (`UUID value`, null check); `Fixtures` (UUID constants, `FIXED_CLOCK`, `IST_CLOCK`, `ID_TYPES`); `TypedIdsTest`.
  - Tests: TC-CMN-ID-001..008, 011..017, KRN-012 (partly), NFR-006.
  - Done when: `backend\mvnw.cmd -pl firebreak-common test` passes with no Spring context started.

- [ ] **CMN-T02 `Actor`, `DomainEvent`, `IncidentEvent`, `RequestContext`** [MVP]
  - Requirements: FR-DOC-01 (timestamp + actor), NFR-08, NFR-07 (actor), decisions G2, K2, B4.
  - Depends on: CMN-T01.
  - Deliverables: sealed `Actor` + `UserActor`/`SystemActor`/`IntegrationActor` (blank rejected, verbatim); `DomainEvent` extended with `eventId()`, `orgId()`; `IncidentEvent` (`incidentId()`, `actor()`, default `timelineVisible()` true); `RequestContext` (`orgId()`, `actor()`); test fixtures `TestDomainEvent`, `TestIncidentEvent`, `TestHiddenIncidentEvent`, `StubRequestContext`.
  - Tests: TC-CMN-ACT-001..015, EVT-001..005/010..013, IEV-001..005/014/017, CTX-001/002/004.
  - Done when: `mvnw -pl firebreak-common test` passes (`ActorTest`, `EventContractTest`, `RequestContextContractTest`).

- [ ] **CMN-T03 `AuditEvent`** [MVP]
  - Requirements: NFR-07 (who/what/when/before-after).
  - Depends on: CMN-T02.
  - Deliverables: `AuditEvent` record (9 components incl. `eventId`, nested `Action {CREATED, UPDATED, DELETED}`), validating constructor, nullable `before`/`after` JSON text; not an `IncidentEvent`.
  - Tests: TC-CMN-AUD-001..015, 018..021, EVT-006..009 (on this record), IEV-009/010 null checks.
  - Done when: `mvnw -pl firebreak-common test` passes (`AuditEventTest`).

- [ ] **CMN-T04 `FirebreakException` hierarchy and `ApiError`** [MVP]
  - Requirements: NFR-06 (no internals leaked), specs §3.6.
  - Depends on: CMN-T01.
  - Deliverables: abstract `FirebreakException` (unchecked); `NotFoundException`, `ForbiddenException`, `ConflictException`, `ValidationException` (+ `details()`); `ApiError(code, message, details, traceId)` with defensive copy; no HTTP/Spring types.
  - Tests: TC-CMN-EXC-001..004/010/011, ERR-001..004/006..014 (ERR-005 deferred).
  - Done when: `mvnw -pl firebreak-common test` passes, then full `backend\mvnw.cmd -q verify` gives `BUILD SUCCESS` (`ModuleStructureTest` still green).

- [ ] **CMN-T05 JSON contract in `firebreak-app` (ids, Actor, events, ApiError, Clock)** [MVP]
  - Requirements: specs §3.6, AC3, NFR-06 (reject malformed ids), G-05/G-19/G-20.
  - Depends on: CMN-T01..T04.
  - Deliverables: `app/config/FirebreakJsonConfig`, `IdJson` (plain-UUID ser/deser, strict canonical regex, map keys), `Actor` `type` mixin, UTC `Z` timestamps, unknown fields ignored; `ClockConfig` (single UTC `Clock`); `CommonJsonContractTest`.
  - Tests: TC-CMN-SER-001..010, 012..034, CLK-006, CLK-007 (SER-011 is T09).
  - Done when: `mvnw -pl firebreak-app -am test -Dtest=CommonJsonContractTest -Dsurefire.failIfNoSpecifiedTests=false` passes, then `mvnw -q verify` is green.

- [ ] **CMN-T06 Exception-to-HTTP mapping in `firebreak-app`** [MVP]
  - Requirements: NFR-06, FR-DEC-07 (403 does not leak), specs §2 `FirebreakException`.
  - Depends on: CMN-T04, CMN-T05.
  - Deliverables: `app/web/ApiExceptionHandler` (404/403/409/400, catch-all 500 `Internal error`, framework errors as `ApiError`, `traceId` from MDC); MockMvc `ApiExceptionHandlerTest` with throwing test controller.
  - Tests: TC-CMN-EXC-005..009/012..016, NFR-005.
  - Done when: `mvnw -pl firebreak-app -am test -Dtest=ApiExceptionHandlerTest -Dsurefire.failIfNoSpecifiedTests=false` passes; no class name, stack frame or cause text in any body.

- [ ] **CMN-T07 Architecture rules part 1: kernel scope** [MVP]
  - Requirements: AC1, AC2, AC6 (partly), NFR-08 (K2), NFR-01 immutability.
  - Depends on: CMN-T01..T05.
  - Deliverables: `architecture/KernelRules` + `KernelRulesTest` + `Fixtures`; violating fixtures under `com.firebreak.archfixtures` (bean in common, severity enum, `AdminRequestContext`); rules: no beans/persistence/web, JDK+modulith only, no product concepts, only five ids, single `RequestContext` impl in app, immutability, no static time helpers.
  - Tests: TC-CMN-KRN-001..015 (KRN-016 deferred), CTX-006..010, EXC-011, NFR-001, CLK-005.
  - Done when: `mvnw -pl firebreak-app -am test -Dtest=KernelRulesTest -Dsurefire.failIfNoSpecifiedTests=false` passes (each self-test fails on its fixture); `mvnw -q verify` green.

- [ ] **CMN-T08 Architecture rules part 2: event and Clock conventions** [MVP]
  - Requirements: AC4, AC5, decisions K3, G2, E5.
  - Depends on: CMN-T02, CMN-T07.
  - Deliverables: `EventRules`, `ClockRules`, `ConventionRulesTest`; constants `INCIDENT_EVENT_EXCEPTIONS`, `TIMELINE_HIDDEN`; event/clock fixtures.
  - Tests: TC-CMN-CNV-001..005/007..015/017/018, CNV-016 (documented), IEV-008/012/013, CLK-001..004.
  - Done when: `mvnw -pl firebreak-app -am test -Dtest=ConventionRulesTest -Dsurefire.failIfNoSpecifiedTests=false` then `mvnw -q verify` pass; only `ClockConfig` builds a system clock.

- [ ] **CMN-T09 Architecture rules part 3: dependency matrix, plus TypeScript mirror** [MVP]
  - Requirements: specs §3.2 matrix, AC2; AC3 (TS side, SER-011).
  - Depends on: CMN-T05, CMN-T07.
  - Deliverables: `DependencyMatrix` (`ALLOWED_DEPS`, POM + bytecode + api-only rules) and `DependencyMatrixTest` with matrix fixtures; `frontend/packages/shared/src/index.ts` types (`OrgId`..`IncidentId`, `ApiError`, event envelope) and a `tsc --noEmit` golden-JSON check.
  - Tests: TC-CMN-ARC-001..021 (ARC-022/023 doc only), SER-011.
  - Done when: `backend\mvnw.cmd verify` gives `BUILD SUCCESS`, and the TS type-check from `frontend/` reports no errors.

## Requirement coverage

| Requirement / decision | Tasks |
|---|---|
| FR-DOC-01 (timestamp + actor) | CMN-T02 |
| FR-DEC-07 (restricted incidents, no leak) | CMN-T06 |
| NFR-06 (security/OWASP, no internals) | CMN-T04, T05, T06 |
| NFR-07 (audit) | CMN-T02, T03 |
| NFR-08 (tenant/API-level access) | CMN-T02, T07 |
| AC1 (no product concepts) | CMN-T07 |
| AC2 (`ModuleStructureTest`, OPEN) | CMN-T04, T07, T09 |
| AC3 (ids null-safe, plain UUID JSON) | CMN-T01, T05, T09 |
| AC4 (events implement DomainEvent/IncidentEvent) | CMN-T08 |
| AC5 (`timelineVisible`) | CMN-T02, T08 |
| AC6 (`RequestContext` impl only in app) | CMN-T07 (CTX-003 deferred) |
| Specs §3.2 matrix / §3.3 conventions / §3.6 REST | CMN-T09 / CMN-T08 / CMN-T05, T06 |
| K2, K3, G2, E5, B4 | T07, T08, T08, T08, T02 |

Gaps: specs.md has no §2 requirement-ID table (it lists types), so coverage is derived from test.md §6. Not covered by any task: specs §3.1 entity ownership (G-21), §3.4/3.9 SPI placement (SPI-001..008), "three modules" admission rule (KRN-016, G-22).

## Out of scope / deferred

- Blocked on other modules: CNV-006 catalog conformance, IEV-006/007/011, CNV-016 resolution, SPI-001..008, KRN-016, CTX-003/005/011/012/013, ERR-005 (trace id), EXC-018 (403 vs 404 on restricted incidents).
- Documentation or low-value: ARC-021..023, NFR-004, ID-018, NFR-002/003 (concurrency/load); ID-009/010 dropped (no id string factory).

## Open items

- Duplicate ownership with `firebreak-app/plan.md`: `ClockConfig` (CMN-T05 vs APP-T02), `ApiExceptionHandler` (CMN-T06 vs APP-T05, which adds `TraceIdFilter`, 415/404 cases), dependency-matrix ArchUnit (CMN-T09 vs APP-T01). Build once; the other plan extends it.
- G-09/G-10 (which `IncidentEvent`s set `timelineVisible=false`), G-13 (403 vs 404), G-15 (definition of incident-scoped), G-16, G-17, G-22 remain open spec questions; plan uses stated assumptions.
- Verify Jackson 2 vs 3 (`tools.jackson`) in Boot 4.2 before CMN-T05.
- Confirm `ModuleStructureTest` accepts `com.firebreak.app.config` and `archfixtures` packages (CMN-T05, T07).
