# firebreak-common Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the shared kernel (typed ids, `Actor`, `DomainEvent`/`IncidentEvent`, `AuditEvent`, `RequestContext`, exceptions, `ApiError`) and the app-side contract and architecture tests that enforce the cross-module rules common owns.

**Architecture:** `firebreak-common` stays a plain-Java OPEN Modulith module: immutable records and interfaces in `com.firebreak.common`, no Spring beans, no Jackson, no persistence. JSON shape (plain-UUID ids, `Actor` discriminator), exception-to-HTTP mapping, and the ArchUnit/Maven rules that need to see every module live in `firebreak-app` (which already holds `ModuleStructureTest`). Rules are each paired with a self-test that runs the rule against a deliberately violating fixture.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0 (`spring-modulith-api` only in common), JUnit 5 + AssertJ (common tests, no Spring context), ArchUnit (arrives via `spring-modulith-starter-test` in app), Jackson as autoconfigured by Boot 4.2 (verify whether it is Jackson 3 / `tools.jackson`; the plan says "mapper" so either works).

**Spec:** `backend/firebreak-common/specs.md` (module spec), `backend/firebreak-common/test.md` (test IDs `TC-CMN-*`, gaps `G-nn`), `requirement.md` v0.3 (FR-DOC-01, NFR-06/07/08), `docs/open-questions.md` (K2, K3, G2, E5, B4). Scaffold: `docs/superpowers/specs/2026-12-03-module-scaffold-design.md` and its plan (already implemented).

## Current status

Done by the scaffold (do not redo):
- [x] `backend/firebreak-common/pom.xml` (parent `firebreak-parent`, one dependency: `spring-modulith-api`).
- [x] `com.firebreak.common.package-info` with `@ApplicationModule(type = OPEN, displayName = "Common")` (specs §8 AC2, TC-CMN-KRN-007 already true).
- [x] `com.firebreak.common.DomainEvent` with only `Instant occurredAt()`.
- [x] `firebreak-app`: `FirebreakApplication`, `HealthEndpointTest`, `ModuleStructureTest` (modulith `verify()`, `everyProductAreaIsAModule`, `areaRootPackagesHoldNoTypes`; its `AREAS` excludes common).
- [x] 12 empty feature modules (`api`/`internal` packages, depend on `firebreak-common`); parent POM with enforcer (JDK 25) and Modulith BOM.

Missing (this plan): every other type in specs §2; `DomainEvent.eventId()/orgId()`; all of `firebreak-common/src/test` (no test dir, no JUnit/AssertJ dependency); Jackson wiring, exception handler and any config in app; ArchUnit rules for kernel scope, event conventions, Clock convention, dependency matrix, and their self-tests. No other module publishes events or implements `DomainEvent` yet (verified: none exist), so extending `DomainEvent` breaks nothing.

## Global Constraints

- Java 25; Spring Boot 4.2.0; Spring Modulith 2.2.0; package root `com.firebreak.common` (G-01: common stays flat in its root package; the root is exempt from the "root holds only package-info" rule, which is why `ModuleStructureTest.AREAS` omits it).
- Common may depend only on the JDK and `org.springframework.modulith` annotations at compile/runtime scope (specs §7, KRN-005/006). Test scope adds JUnit 5 and AssertJ only. No Jackson annotations in common (G-20): serializers are registered in `firebreak-app`.
- Common contains no Spring beans, persistence, REST endpoints, HTTP clients, or product-area concepts (specs §1, §8 AC1). No `Instant.now()`; use an injected `java.time.Clock` (specs §2).
- Feature modules depend only on modules in the specs §3.2 matrix and use only their `api` packages; `api` is public, `internal` private; area root packages hold only `package-info`.
- Types are immutable records/final classes; collection components are copied with `List.copyOf` (TC-CMN-NFR-001).
- Ids: `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId` are the only `*Id` types in common (KRN-012). Nil UUID accepted (G-04 assumption); `null` rejected with `NullPointerException` naming the component (ID-008).
- JSON: camelCase, ISO-8601 UTC timestamps ending `Z`, ids as plain canonical 36-char UUID strings, uppercase input accepted and re-serialised lowercase (specs §3.6, §8 AC3).
- Resolved decisions to honour: K2 (`RequestContext` interface in common, only implementation in app, none in common/admin), K3 (`SeatlessParticipationRecorded` is the single non-`IncidentEvent` exception), G2/E5 (only PIR editing events and `UpdateReminderSent` override `timelineVisible()` to false).
- No commits unless the user asks; each task ends at a green `backend\mvnw.cmd verify` (run from `backend/`; `-pl firebreak-common` skips `ModuleStructureTest`, so the final gate is always the full build, ARC-022).

## Review Focus

1. A malformed, blank, whitespace-padded, wrong-type, or non-canonical id string (`"1-1-1-1-1"`, `""`, `" 3f2a… "`, `123`) on an API request must produce a 400 `ApiError`, never an id or a 500 (Task 5, SER-013..017/024/025; Task 6).
2. Any thrown exception (DB message with a password, a deep or cyclic cause chain) must never leak class names, stack frames or cause text into the `ApiError` body (Task 6, EXC-012/013/016, NFR-005).
3. An architecture rule that passes vacuously because the module under test is still empty must be proven live by its self-test fixture (Tasks 7-9; every rule has a failing-fixture test).
4. Event records receiving nulls/missing JSON fields (`eventId`, `orgId`, `occurredAt`, `actor`) must fail at construction/deserialisation, and unknown extra JSON fields must be ignored (Task 3 AUD-010..015; Task 5 SER-020/027).
5. Mutable inputs smuggled into immutable records: caller mutating a list passed to `ApiError`/`ValidationException`, or a null element inside it (Task 4, ERR-009/010).

---

### Task 1: Test setup and typed ids

Traces: specs §2 (ids), §8 AC3; test IDs TC-CMN-ID-001..008, 011..017, KRN-012 (partly), NFR-006.

**Files:**
- Modify: `backend/firebreak-common/pom.xml` (add test-scope `org.junit.jupiter:junit-jupiter` and `org.assertj:assertj-core`; versions come from the Boot BOM)
- Create: `backend/firebreak-common/src/main/java/com/firebreak/common/{OrgId,UserId,TeamId,ServiceId,IncidentId}.java`
- Test: `backend/firebreak-common/src/test/java/com/firebreak/common/TypedIdsTest.java`, `.../Fixtures.java` (shared constants)

**Interfaces:**
- Produces: `public record OrgId(UUID value)` and identically `UserId`, `TeamId`, `ServiceId`, `IncidentId`; compact constructor `Objects.requireNonNull(value, "value")`. Component name is `value` (G-03: no string factory; YAGNI, so ID-009/010 are dropped until one is specified).
- Produces (test-only): `Fixtures.UUID_A = 3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10`, `UUID_B = 7c9e6679-7425-40de-944b-e07fc1f90ae7`, `UUID_NIL`, `UUID_MAX`, `UUID_V7 = 01937f5a-7c3e-7b2a-8f4d-2c6e9a1b3d5f`, `FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-03T10:15:30.123456789Z"), ZoneOffset.UTC)`, `IST_CLOCK` (same instant, `Asia/Kolkata`), and a `Stream<Class<?>>`/factory source `ID_TYPES` that builds an id of each type from a UUID (`Function<UUID,Object>` per type).

- [ ] **Step 1: Write failing tests** in `TypedIdsTest` (`@ParameterizedTest` over `ID_TYPES`; no Spring):
  - `holdsUuid` (ID-001): `new T(UUID_A)` returns `UUID_A` from `value()`.
  - `isRecordWithSingleUuidComponent` (ID-002): `T.isRecord()`, one component of type `UUID`; `Modifier.isFinal(T.getModifiers())` (ID-006).
  - `valueEqualityAndHashing` (ID-003/004/005): equal for same UUID, unequal for `UUID_A` vs `UUID_B`, `HashSet` of two equal instances has size 1.
  - `rejectsNull` (ID-008): `assertThatNullPointerException().isThrownBy(() -> new T(null)).withMessageContaining("value")`.
  - `acceptsAnyUuidVersion` (ID-007/015/016): `UUID_V7`, `UUID.randomUUID()`, `UUID_NIL`, `UUID_MAX` all construct.
  - `uppercaseSourceEqualsLowercase` (ID-014): `UUID.fromString("3F2A1C4E-8B7D-4E21-9A6F-0C5D2E7B9A10")` yields an equal id; `toString()` contains `UUID_A.toString()` (ID-017).
  - `typesAreDistinct` (ID-011/012/013): for all 20 ordered type pairs `T1.isAssignableFrom(T2)` is false; `new T1(UUID_A).equals(new T2(UUID_A))` is false; a `Set<Object>` holding both has size 2.
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-common test` — Expected: compile FAIL (types missing).
- [ ] **Step 3: Implement** the five records in `com.firebreak.common`, each with a one-line Javadoc and the null check above.
- [ ] **Step 4: Run** the same command — Expected: PASS, no Spring context started (NFR-006).

### Task 2: `Actor`, `DomainEvent`, `IncidentEvent`, `RequestContext`

Traces: specs §2 (`DomainEvent`, `IncidentEvent`, `Actor`, `RequestContext`), FR-DOC-01, NFR-08, decisions G2/K2; test IDs TC-CMN-ACT-001..015, EVT-001..005/010..013, IEV-001..005/014/017, CTX-001/002/004.

**Files:**
- Create: `.../common/{Actor,UserActor,SystemActor,IntegrationActor,IncidentEvent,RequestContext}.java`
- Modify: `.../common/DomainEvent.java`
- Test: `.../common/ActorTest.java`, `.../common/EventContractTest.java`, `.../common/RequestContextContractTest.java`; test-only fixtures `TestDomainEvent`, `TestIncidentEvent`, `TestHiddenIncidentEvent`, `StubRequestContext` (test.md §1.5) in `src/test/java/com/firebreak/common/`

**Interfaces:**
- Consumes: ids from Task 1.
- Produces:
  - `public sealed interface Actor permits UserActor, SystemActor, IntegrationActor`
  - `public record UserActor(UserId userId) implements Actor` (null rejected; no personal data, ACT-014)
  - `public record SystemActor(String component) implements Actor`, `public record IntegrationActor(String source) implements Actor` — null, empty and blank rejected (G-05 assumption: `NullPointerException` for null, `IllegalArgumentException` for blank), stored verbatim: no trimming, case-sensitive (ACT-012/013).
  - `public interface DomainEvent { Instant occurredAt(); UUID eventId(); OrgId orgId(); }` (exactly these three, EVT-010).
  - `public interface IncidentEvent extends DomainEvent { IncidentId incidentId(); Actor actor(); default boolean timelineVisible() { return true; } }`
  - `public interface RequestContext { OrgId orgId(); Actor actor(); }` (no args, no void; G-08: accessor names chosen here; fail-fast behaviour without a request is the app implementation's job, deferred).
  - Event records validate their own envelope in compact constructors (the interface cannot); the test fixtures do not, so EVT-007..009 and IEV-009/010 are exercised on `AuditEvent` in Task 3 and on real events by their owning modules.

- [ ] **Step 1: Write failing tests.**
  - `ActorTest`: `isSealed()` with permitted subclasses exactly the three (ACT-001); each record exposes its component (ACT-002..004); an exhaustive `switch` with no `default` returns a distinct label per variant (ACT-005); equality per variant and `SystemActor("slack")` != `IntegrationActor("slack")` (ACT-006/011/015); `SystemActor("Slack")` != `SystemActor("slack")` (ACT-012); `null`, `""`, `"   "` rejected for `SystemActor`, `null`, `""`, `"\t"` for `IntegrationActor`, `UserActor(null)` rejected (ACT-007..009); `UserActor` has exactly one component of type `UserId` (ACT-014).
  - `EventContractTest`: `DomainEvent` declares only `occurredAt/eventId/orgId` (EVT-001/010); event built with `Instant.now(FIXED_CLOCK)` has `occurredAt()` equal to `2026-12-03T10:15:30.123456789Z` and `getNano() == 123456789` (EVT-002/013); `Instant.now(IST_CLOCK)` equals `Instant.now(FIXED_CLOCK)` (EVT-012); 10,000 events with `UUID.randomUUID()` have 10,000 distinct `eventId()`; a dedup set keyed by `eventId()` holds 1 after double delivery (EVT-004/005/011); `IncidentEvent` extends `DomainEvent`, `timelineVisible` is a default method returning `true` on `TestIncidentEvent` and `false` on `TestHiddenIncidentEvent` (IEV-001..003); accessors return `IncidentId(UUID_A)` and `UserActor(UserId(UUID_B))`; all three `Actor` variants accepted, including `SystemActor("comms-reminder")` (IEV-004/005/014); same `incidentId`, different `orgId` events are unequal (IEV-017).
  - `RequestContextContractTest`: public interface, exactly two methods returning `OrgId` and `Actor`, both zero-arg (CTX-001/002); `StubRequestContext` returns configured `OrgId(UUID_A)` / `UserActor(UserId(UUID_B))` (CTX-004).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-common test` — Expected: compile FAIL.
- [ ] **Step 3: Implement** the types above and extend `DomainEvent` (keep its Javadoc, add the two accessors and document that every event is tenant-scoped and `eventId` is the consumer de-duplication key).
- [ ] **Step 4: Run** the same command — Expected: PASS.

### Task 3: `AuditEvent`

Traces: specs §2 (`AuditEvent`), §3.3, NFR-07; test IDs TC-CMN-AUD-001..015/018..021 (AUD-016/017 dropped, see below), EVT-006/007..009 (on this record), IEV-009/010 equivalent null checks, AUD-009.

**Files:**
- Create: `.../common/AuditEvent.java`
- Test: `.../common/AuditEventTest.java`

**Interfaces:**
- Consumes: `DomainEvent`, `OrgId`, `Actor`.
- Produces: `public record AuditEvent(UUID eventId, OrgId orgId, Actor actor, String entityType, String entityId, Action action, String before, String after, Instant occurredAt) implements DomainEvent` with nested `public enum Action { CREATED, UPDATED, DELETED }`. Decisions where the spec is silent (G-06/G-07): `eventId` added so the record satisfies `DomainEvent`; `entityType`/`entityId` are non-blank strings stored verbatim and case-sensitive (module-specific id types cannot live in common); `before`/`after` are JSON text, nullable (null for CREATED `before` and DELETED `after`), not parsed or validated in common (no JSON dependency; AUD-016 is the publisher's/app's concern), immutable because `String`. Pseudonymisation of personal fields (B4) is the publisher's/admin's job, not common's. Does not implement `IncidentEvent` (AUD-009).

- [ ] **Step 1: Write failing tests** in `AuditEventTest`: record implements `DomainEvent`, not `IncidentEvent`, components exactly the nine above (AUD-001/006/009); `Action` constants are exactly `CREATED, UPDATED, DELETED` (AUD-002); UPDATED event with `before={"title":"a"}`, `after={"title":"b"}`, `occurredAt = Instant.now(FIXED_CLOCK)` returns inputs (AUD-003); CREATED with `before == null` and DELETED with `after == null` accepted (AUD-004/005); UPDATED with identical before/after accepted (AUD-018); all three `Actor` variants accepted (AUD-008); two events get distinct non-null `eventId` when built with `UUID.randomUUID()` (AUD-007); `null` `eventId`, `orgId`, `actor`, `action`, `occurredAt` each throw `NullPointerException`; `null`/`""`/`"  "` `entityType` and `null` `entityId` rejected (AUD-010..015); payloads with `"名前"`, emoji, quotes, `</script>` and a ~1 MB string round-trip unchanged (AUD-019/020); `"Incident"` vs `"incident"` stay unequal (AUD-021).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-common test` — Expected: compile FAIL.
- [ ] **Step 3: Implement** `AuditEvent` with the validating compact constructor.
- [ ] **Step 4: Run** — Expected: PASS.

### Task 4: `FirebreakException` hierarchy and `ApiError`

Traces: specs §2, §3.6, NFR-06; test IDs TC-CMN-EXC-001..004/010/011, ERR-001..004/006..014 (ERR-005 deferred), SER-shape groundwork.

**Files:**
- Create: `.../common/{FirebreakException,NotFoundException,ForbiddenException,ConflictException,ValidationException,ApiError}.java`
- Test: `.../common/ExceptionHierarchyTest.java`, `.../common/ApiErrorTest.java`

**Interfaces:**
- Produces:
  - `public abstract class FirebreakException extends RuntimeException` with constructors `(String message)` and `(String message, Throwable cause)`; unchecked (G-11 assumption). Abstract so only the four subtypes (and module subclasses, e.g. a fixture `IncidentNotFoundException extends NotFoundException`) exist.
  - `NotFoundException`, `ForbiddenException`, `ConflictException`: public, non-final, same two constructors.
  - `ValidationException` with the same two constructors plus `(String message, List<String> details)` and `List<String> details()` (defaults to empty; defensively copied; nulls rejected). Assumption for EXC-017: `details` entries are plain strings, insertion order kept.
  - `public record ApiError(String code, String message, List<String> details, String traceId)`: `code` non-blank and `message` non-null (else `NullPointerException`/`IllegalArgumentException`); `details == null` becomes `List.of()`, otherwise `List.copyOf` (null element throws NPE, mutation throws `UnsupportedOperationException`); `traceId` nullable; message stored verbatim with no truncation (G-12 assumptions; the app decides default text for null exception messages).

- [ ] **Step 1: Write failing tests.**
  - `ExceptionHierarchyTest`: each subtype extends `FirebreakException`; `RuntimeException.isAssignableFrom(FirebreakException)`; subtypes pairwise not assignable; message and cause preserved via `new NotFoundException("Incident not found", cause)`; `catch (FirebreakException e)` catches all four; `ValidationException("x", List.of("title","severity")).details()` keeps both in order (EXC-001..004/010/017 unit part).
  - `ApiErrorTest`: components exactly `code, message, details, traceId` in that order, no others (ERR-001/008); accessors for `("NOT_FOUND","Incident not found",List.of("incidentId"),"4bf92f3577b34da6")` and value equality (ERR-002/003); `List.of()` and `null` details give empty list (ERR-004/007); blank/null `code` rejected (ERR-006); mutating the source list after construction leaves `details()` as `["a"]` and `details().add("x")` throws `UnsupportedOperationException` (ERR-009); `Arrays.asList("a", null)` rejected (ERR-010); 100,000-char message and `"`, `\n`, `<script>`, emoji, RTL text stored verbatim (ERR-011/012); null `traceId` allowed (ERR-013); 10,000 details construct (ERR-014).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-common test` — Expected: compile FAIL.
- [ ] **Step 3: Implement** the classes (no `org.springframework.http` or `HttpStatus` reference anywhere in these classes, EXC-011).
- [ ] **Step 4: Run** — Expected: PASS. Then run `backend\mvnw.cmd -q verify` (full build) — Expected: `BUILD SUCCESS` (`ModuleStructureTest` still green with the new root-package types in common).

### Task 5: JSON contract in `firebreak-app` (ids, `Actor`, events, `ApiError`)

Traces: specs §3.6, §6, §8 AC3; G-05, G-19, G-20; test IDs TC-CMN-SER-001..010/012..034 (SER-011 TS mirror is Task 9), CLK-006, CLK-007.

**Files:**
- Create: `backend/firebreak-app/src/main/java/com/firebreak/app/config/{FirebreakJsonConfig,IdJson}.java` (a `@Configuration` exposing a Jackson module bean that Boot's autoconfigured mapper picks up; `IdJson` is the registration helper) and `.../app/config/ClockConfig.java` (single `Clock` bean, `Clock.systemUTC()`; the only place allowed to call it, CLK-002/007)
- Test: `backend/firebreak-app/src/test/java/com/firebreak/app/config/CommonJsonContractTest.java` (`@JsonTest` or `@SpringBootTest` using the real `MAPPER` bean, test.md §1.5), plus test-only event records reused from common via copies in app test sources (`TestDomainEvent`, `TestIncidentEvent`)

**Interfaces:**
- Consumes: ids, `Actor` variants, `AuditEvent`, `ApiError` from Tasks 1-4.
- Produces: `IdJson.register(module, Class<T> type, Function<UUID,T> factory, Function<T,UUID> accessor)` which adds (a) a serializer writing the UUID's lowercase canonical string, (b) a deserializer accepting only a JSON string matching `^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$` with no trimming (so `"1-1-1-1-1"`, `""`, `" … "`, numbers, arrays and objects fail; JSON `null` fails for required fields), (c) key serializer/deserializer for `Map<Id,…>` keys. Called once per each of the five id types. `Actor` is serialised with a `type` discriminator via a mixin (`USER`, `SYSTEM`, `INTEGRATION`; unknown value fails). Unknown JSON properties on events are ignored (Boot default; assert it, do not rely on it silently) and `timelineVisible` is not serialised (SER-033). Timestamps ISO-8601 with `Z`, nanosecond precision preserved, offsets normalised to UTC, zone-less and numeric timestamps rejected (G-18 assumption).

- [ ] **Step 1: Write failing tests** in `CommonJsonContractTest` using the app's mapper:
  - ids (parameterised over the five types): serialises `new T(UUID_A)` to `"3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10"`; as a field `{"orgId":"3f2a1c4e-…"}`; round trip; uppercase input accepted and re-serialised lowercase; `UUID_NIL` and `UUID_MAX` round trip; as `Map<OrgId,String>` key round trip (SER-001..004/023/031/032).
  - id rejections each throw a mapper exception: `"not-a-uuid"`, `"123"`, `"3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a1Z"`, `""`, `"   "`, `" 3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10 "`, `"1-1-1-1-1"`, `123`, `true`, `[]`, `["3f2a…"]`, `{"value":"3f2a…"}`, literal `null` (SER-013..017/024/025). `UserId` JSON read as `OrgId` yields `OrgId(UUID_A)` (SER-034, documented behaviour).
  - envelope: `TestDomainEvent` JSON has keys `eventId`, `orgId`, `occurredAt` with `occurredAt == "2026-12-03T10:15:30.123456789Z"` from `FIXED_CLOCK` and also from `IST_CLOCK` (SER-005, CLK-006); `"2026-12-03T15:45:30.123+05:30"` reads as `2026-12-03T10:15:30.123Z` and re-serialises with `Z` (SER-012); `"2026-12-03T10:15:30"`, `1764756930123`, `"03/12/2026"` rejected (SER-021/022); `Instant.EPOCH` and `9999-12-31T23:59:59.999999999Z` round trip (SER-026); missing `eventId`/`orgId`/`occurredAt` each fail on `AuditEvent` (SER-020, via its validating constructor); extra `"extra":1` ignored (SER-027); `timelineVisible` key absent (SER-033).
  - `TestIncidentEvent` round trip with each `Actor` variant, `incidentId` a plain string (SER-006); `Actor` JSON carries `type`, unknown `"ROBOT"` fails (SER-007/018).
  - `AuditEvent` round trip with `action` serialised `"UPDATED"`; `"ARCHIVED"`, `"created"`, `""` fail (SER-008/019); `before`/`after` with nested objects, unicode, `9223372036854775807`, `0.1` and a 1 MB payload preserved (SER-030, payloads are JSON text in a string so no number coercion).
  - `ApiError`: keys exactly `code`, `message`, `details`, `traceId`; `"details":[]` for empty; null `traceId` serialised as `"traceId":null`; 100,000-char message with `</script>`, quotes, emoji round trips (SER-009/010/029, ERR-013).
  - A `@SpringBootTest` check that exactly one `java.time.Clock` bean exists and its zone is UTC (CLK-007).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-app -am test -Dtest=CommonJsonContractTest -Dsurefire.failIfNoSpecifiedTests=false` — Expected: FAIL (default Jackson serialises ids as `{"value":…}`).
- [ ] **Step 3: Implement** `IdJson`, `FirebreakJsonConfig` (module bean registering the five ids and the `Actor` mixin; confirm `FAIL_ON_UNKNOWN_PROPERTIES` is disabled and dates are not written as timestamps; set via Boot properties in `application.yml` or a mapper customiser only if the default differs) and `ClockConfig`. The only algorithm decided here is the canonical-UUID regex check before `UUID.fromString`.
- [ ] **Step 4: Run** the same command — Expected: PASS. Then `backend\mvnw.cmd -q verify` — Expected: `BUILD SUCCESS` (in particular `ModuleStructureTest`: confirm Modulith accepts the new `com.firebreak.app` package; if it reports it as an unwanted module, move config to a package Modulith already treats as app infrastructure and record the choice).

### Task 6: Exception-to-HTTP mapping in `firebreak-app`

Traces: specs §2 (`FirebreakException`: "mapped to HTTP by `firebreak-app`"), §3.6; NFR-06; G-11, G-13; test IDs TC-CMN-EXC-005..009/012..016, NFR-005.

**Files:**
- Create: `backend/firebreak-app/src/main/java/com/firebreak/app/web/ApiExceptionHandler.java` (`@RestControllerAdvice` extending the Spring MVC error-handling base so framework errors are covered)
- Test: `backend/firebreak-app/src/test/java/com/firebreak/app/web/ApiExceptionHandlerTest.java` (MockMvc with a test-only controller that throws on request)

**Interfaces:**
- Consumes: exceptions and `ApiError` (Task 4), JSON config (Task 5).
- Produces: `ApiExceptionHandler` mapping `NotFoundException` to 404, `ForbiddenException` to 403 (G-13: 403 now; revisit 404-to-hide-existence in the incident spec), `ConflictException` to 409, `ValidationException` to 400 (G-11 assumption; 422 not used) with `details` from the exception, any other `Exception` to 500 with generic message `"Internal error"` and code `INTERNAL_ERROR`, plus malformed JSON, bad id strings, unknown route and wrong method as `ApiError` with 400/404/405. `code` values are the upper-snake name of the status class (`NOT_FOUND`, `FORBIDDEN`, `CONFLICT`, `VALIDATION_FAILED`, `BAD_REQUEST`, `METHOD_NOT_ALLOWED`, `INTERNAL_ERROR`). Body `message` is the exception message, or a fixed default when null (EXC-015). `traceId` is taken from the MDC key `traceId` when present, else null (no tracing dependency yet, ERR-005 deferred). The handler never writes causes, class names or stack frames.

- [ ] **Step 1: Write failing tests** (MockMvc, JSON assertions): each of the four exceptions maps to 404/403/409/400 with body keys exactly `code, message, details, traceId`; fixture `IncidentNotFoundException extends NotFoundException` maps like its parent (EXC-009); `IllegalStateException("db password=s3cr3t")` gives 500, message `Internal error`, body contains neither `s3cr3t` nor `IllegalStateException` nor `"at com."` (EXC-012, NFR-005); `ConflictException("Version conflict", new SQLException("user=admin pwd=x"))` returns `message == "Version conflict"` and no `cause`/`stackTrace`/`exception` keys and no `pwd` (EXC-013); null-message exception gives non-null default text (EXC-015); 1,000-level nested cause chain and a cause cycle complete without `StackOverflowError` and without cause text (EXC-016); `ValidationException` with `details ["title","severity"]` returns both in order (EXC-017); a request body with malformed JSON, an unknown route and a wrong method all return an `ApiError`-shaped body (EXC-014); a request body with an invalid id string returns 400 `ApiError` (Review Focus 1); scan of every response body above finds no `password`, `token`, `secret`, class names or stack frames (NFR-005).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-app -am test -Dtest=ApiExceptionHandlerTest -Dsurefire.failIfNoSpecifiedTests=false` — Expected: FAIL.
- [ ] **Step 3: Implement** `ApiExceptionHandler` (explicit `@ExceptionHandler` per exception type plus a catch-all; rely on the Spring base class's handling for framework exceptions and convert its output to `ApiError`).
- [ ] **Step 4: Run** the same command — Expected: PASS. Then `backend\mvnw.cmd -q verify` — Expected: `BUILD SUCCESS`.

### Task 7: Architecture rules, part 1: kernel scope

Traces: specs §1, §2 "Rule", §5, §7, §8 AC1/AC2/AC6; test IDs TC-CMN-KRN-001..015 (KRN-007 is already true, still asserted; KRN-016 deferred), CTX-006..010, EXC-011 (rule form), NFR-001, CLK-005.

**Files:**
- Create: `backend/firebreak-app/src/test/java/com/firebreak/architecture/KernelRules.java` (rule factories taking the package prefix to check, so fixtures can be targeted), `.../architecture/KernelRulesTest.java`, `.../architecture/Fixtures.java` constants (`ALL_MAIN_CLASSES` = `new ClassFileImporter().withImportOption(DO_NOT_INCLUDE_TESTS).importPackages("com.firebreak")`)
- Create fixtures under `backend/firebreak-app/src/test/java/com/firebreak/archfixtures/` (e.g. `common/IncidentSeverity.java` enum plus a class referencing `com.firebreak.incident.api`; `common/BeanInCommon.java` annotated `@Component`; `admin/internal/AdminRequestContext.java implements RequestContext`). Fixtures sit in test sources, so `ALL_MAIN_CLASSES` never sees them; self-tests import them by package.
- Test: `KernelRulesTest`

**Interfaces:**
- Produces: `KernelRules.noSpringBeans(String pkg)`, `noPersistence(pkg)`, `noWebOrHttp(pkg)`, `onlyJdkAndModulith(pkg)`, `noEventPublishingOrListening(pkg)`, `noProductAreaConcepts(pkg)` (denylist `State, Severity, Role, Template, Checklist, StatusPage, Component, Seat, Pir, Hypothesis, Evidence, Cadence, Approval` matched against type/field/method names, with an explicit allow-list for the spec types: `IncidentId`, `IncidentEvent`, `SystemActor.component`, `IntegrationActor.source` per KRN-014/015), `noOtherModules(pkg)`, `onlyFiveSharedIds(pkg)`, `noRequestContextImplementationOutside(String appPkg)`, `immutableTypes(pkg)`, `noStaticTimeHelpers(pkg)`; each returns an `ArchRule` using `.allowEmptyShould(true)` only where the package may legitimately be empty.

- [ ] **Step 1: Write failing tests** in `KernelRulesTest`:
  - Live rules over `ALL_MAIN_CLASSES` for package `com.firebreak.common..`: KRN-001 (all 19 spec'd types load via `Class.forName` and are public), KRN-002..006 (also parse `firebreak-common/pom.xml`: only `spring-modulith-api` at compile/runtime scope, no `com.firebreak` artifact), KRN-007 (`@ApplicationModule` type `OPEN`), KRN-008, KRN-009, KRN-010, KRN-012, KRN-014/015 (allow-list cases pass), CTX-006/007/008/010 (no class in `com.firebreak.<area>..` for any of the 12 areas or common implements `RequestContext`; test-scope stubs ignored), EXC-011 (exception classes reference no `HttpStatus`/`ResponseStatus*`/`ProblemDetail`), NFR-001 (all fields final, no setters in common), CLK-005 (no static time helpers in common).
  - Self-tests (rule applied to fixture package must throw `AssertionError` naming the offending class): `KRN-011` (severity enum plus `incident.api` reference trips both KRN-009 and KRN-010), `KRN-013` (`@Component` trips KRN-002), `CTX-009` (`AdminRequestContext` trips the admin rule).
  - CTX-003 ("exactly one implementation, in app") is **not** asserted yet: the app implementation needs `admin.api`, which does not exist (deferred, see Deferred work).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-app -am test -Dtest=KernelRulesTest -Dsurefire.failIfNoSpecifiedTests=false` — Expected: FAIL (rule classes absent).
- [ ] **Step 3: Implement** `KernelRules` and the fixtures. Use ArchUnit's `noClasses().that().resideInAPackage(pkg).should().dependOnClassesThat().resideInAnyPackage(...)` style; for the name denylist use a custom `ArchCondition` over classes, fields, methods, enum constants.
- [ ] **Step 4: Run** the same command — Expected: PASS. Then `backend\mvnw.cmd -q verify` — Expected: `BUILD SUCCESS` (confirm Modulith `verify()` does not choke on fixtures; if it scans test classes, keep fixtures out of the `com.firebreak.<area>` namespace by using `com.firebreak.archfixtures.*` as planned and exclude that package in the Modulith scan if required, noting it in `ModuleStructureTest`).

### Task 8: Architecture rules, part 2: event and Clock conventions

Traces: specs §3.3, §8 AC4/AC5, decisions K3/G2/E5; test IDs TC-CMN-CNV-001..005/007..015/017/018, CNV-016 (documented), IEV-008/012/013, CLK-001..004.

**Files:**
- Create: `backend/firebreak-app/src/test/java/com/firebreak/architecture/{EventRules,ClockRules,ConventionRulesTest}.java`
- Create fixtures under `com.firebreak.archfixtures.events` and `...clock`: non-record `FooHappened implements DomainEvent` in an `api.events` package; event record in `..internal..`; record with `IncidentId incidentId` implementing only `DomainEvent`; plain DTO record in `api.events`; event with an internal entity component; `FooHappened` overriding `timelineVisible()` (returning `false`, and a second returning `true`); `SeatlessParticipationRecorded` copy implementing `IncidentEvent`; class calling `Instant.now()`.
- Modify: none (the rules are companions to `ModuleStructureTest`, which stays untouched).

**Interfaces:**
- Produces (rule factories taking the packages to scan so fixtures can be targeted): `EventRules.apiEventsImplementDomainEvent`, `domainEventsAreRecords`, `domainEventsLiveInApiEvents`, `incidentScopedEventsImplementIncidentEvent(Set<String> exceptions)`, `eventsCarryNoInternalOrEntityTypes`, `listenersUseApplicationModuleListener`, `noDeletionEvents`, `timelineVisibleOverridesAreExactly(Set<String>)`; `ClockRules.noDirectWallClock` (flags no-arg `Instant.now()`, `LocalDateTime/OffsetDateTime/ZonedDateTime/LocalDate.now()`, `System.currentTimeMillis()`, `Clock.systemUTC()/systemDefaultZone()` outside `com.firebreak.app.config.ClockConfig`). Constants: `INCIDENT_EVENT_EXCEPTIONS = Set.of("SeatlessParticipationRecorded")` (CNV-005); `TIMELINE_HIDDEN = Set.of("PirSectionEdited","PirCommentAdded","PirStatusChanged","ContributingFactorsChanged","UpdateReminderSent")`. "Incident-scoped" = record with a direct, non-optional `IncidentId` component (G-15 assumption; `Optional`/`List<IncidentId>` do not count, CNV-017; `ComponentStateChanged` with nullable `incidentId` is therefore flagged and must be added to the exception list or reconciled in the spec when statuspage lands, CNV-016).

- [ ] **Step 1: Write failing tests** in `ConventionRulesTest`: every live rule over `ALL_MAIN_CLASSES` (passes today because no events exist; the self-tests prove it is not vacuous); self-tests each expect `AssertionError` naming the fixture: non-record event (CNV-010), event in `internal` (CNV-011), `IncidentId` record without `IncidentEvent` (CNV-012), non-event in `api.events` (CNV-013), aggregate component (CNV-014), `SeatlessParticipationRecorded` becoming an `IncidentEvent` (CNV-015, rule: the exception class must not implement `IncidentEvent`), unlisted `timelineVisible` override returning `false` and returning `true` (IEV-012/013), `Instant.now()` caller (CLK-004), while `Instant.now(clock)` is not flagged (CLK-003); assert `INCIDENT_EVENT_EXCEPTIONS` equals exactly `{SeatlessParticipationRecorded}` and `TIMELINE_HIDDEN` equals the five names.
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-app -am test -Dtest=ConventionRulesTest -Dsurefire.failIfNoSpecifiedTests=false` — Expected: FAIL.
- [ ] **Step 3: Implement** the rule factories and fixtures.
- [ ] **Step 4: Run** the same command, then `backend\mvnw.cmd -q verify` — Expected: PASS and `BUILD SUCCESS`. Production code in common/app must be clean under CLK-001/002 (only `ClockConfig` constructs a system clock).

### Task 9: Architecture rules, part 3: dependency matrix, plus TypeScript mirror

Traces: specs §3.2, §3.4 (ARC part), requirement README rule; test IDs TC-CMN-ARC-001..021 (ARC-022/023 are documentation, noted), SER-011.

**Files:**
- Create: `backend/firebreak-app/src/test/java/com/firebreak/architecture/{DependencyMatrix,DependencyMatrixTest}.java`; fixtures under `com.firebreak.archfixtures.matrix` (catalog class referencing `incident.api`; catalog referencing `admin.internal`; people referencing `integrations.api`; `people.Foo` in a root package; incident/people mutual references)
- Modify: `frontend/packages/shared/src/index.ts` (add `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId` as `string` aliases, `ApiError` interface `{ code: string; message: string; details: string[]; traceId: string | null }`, and the event envelope `{ eventId: string; orgId: OrgId; occurredAt: string }`); Test: a small `tsc --noEmit` type-check of a golden-JSON fixture file in `frontend/packages/shared` (SER-011).

**Interfaces:**
- Produces: `DependencyMatrix.ALLOWED_DEPS: Map<String, Set<String>>`, the specs §3.2 table verbatim (`catalog → {common, admin}`, `incident → {common, admin, catalog}`, `context → {common, admin, catalog, incident}`, `people → …+ context`, `comms → …+ people`, `statuspage → {common, admin, catalog, incident, comms}`, `actions → {common, admin, catalog, incident, people, context, comms, statuspage}`, `timeline → {common, admin, incident, people, context, comms, statuspage, actions}`, `pir → {common, admin, catalog, incident, people, context, actions, timeline}`, `reporting →` every module except integrations and app, `integrations →` every module except app, `admin → {common}`, `common → {}`, `app →` all); `DependencyMatrix.pomDependenciesWithinMatrix()` (parses each `backend/firebreak-*/pom.xml`, compile/runtime scope only, G-14 assumption: test scope exempt) and `bytecodeDependenciesWithinMatrix()` / `crossModuleOnlyApiPackages()` (`com.firebreak.<area>.api..` including `api.events` and `api.spi`, or `com.firebreak.common..`, ARC-020).

- [ ] **Step 1: Write failing tests** in `DependencyMatrixTest`: live checks over the real POMs and `ALL_MAIN_CLASSES` (ARC-004/005/006/008/009/010/014/015/018/019, ARC-003 via the existing test left untouched); self-tests expecting failure: `catalog → incident.api` (ARC-012, names catalog → incident), `catalog → admin.internal` (ARC-011), `people → integrations.api` (ARC-013), `people.Foo` in a root package (ARC-016, reuses the `areaRootPackagesHoldNoTypes` rule logic), `incident ↔ people` cycle (ARC-017, via Modulith `verify` on the fixture package set), plus a passing case for `timeline → incident.api.events` (ARC-020).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-app -am test -Dtest=DependencyMatrixTest -Dsurefire.failIfNoSpecifiedTests=false` — Expected: FAIL (classes absent).
- [ ] **Step 3: Implement** `DependencyMatrix`; extend the shared TS types and add the type-check script (`npm run typecheck -w @firebreak/shared` or `tsc --noEmit`) comparing golden JSON from the Task 5 tests.
- [ ] **Step 4: Run** `backend\mvnw.cmd verify` from `backend/` — Expected: `BUILD SUCCESS` with `ModuleStructureTest`, `HealthEndpointTest` and every new test green; run the TS type-check from `frontend/` — Expected: no errors.

## Deferred work (blocked on other modules; not part of this plan)

- CNV-006 catalog conformance, IEV-006/007/011, CNV-016 resolution, SPI-001..008, KRN-016, TC-CMN-CTX-003/005/011/012/013, ERR-005 (trace id), EXC-018 (403 vs 404 on restricted incidents): each needs events, SPIs, `admin.api` or tracing from a module not yet built. Add them when the owning module's plan runs.
- ARC-021..023, NFR-004, ID-018, NFR-002/003 (concurrency/load) are documentation or low-value on immutable records; not planned.

## Self-review

- Spec coverage: specs §2 types (Tasks 1-4), §3.2 (Task 9), §3.3 (Task 8), §3.4/3.9 (deferred), §3.6 (Tasks 5-6), §7 (Task 7), §8 AC1 (Task 7), AC2 (existing plus Tasks 7-9 verify), AC3 (Tasks 1, 5), AC4 (Task 8), AC5 (Tasks 2, 8), AC6 (Task 7, CTX-003 deferred).
- Names are consistent across tasks: `value` (ids), `component`/`source`, `AuditEvent.Action`, `ApiError(code,message,details,traceId)`, `ALLOWED_DEPS`, `INCIDENT_EVENT_EXCEPTIONS`.
