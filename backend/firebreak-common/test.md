# firebreak-common — Test Plan

**Module:** `firebreak-common` (`com.firebreak.common`, Spring Modulith `OPEN` module) **Source:** `specs.md` (module), `requirement.md` v0.3 **Status:** Draft **Date:** 2026-12-03

---

## 1. Scope and approach

### 1.1 Under test

- Typed identifiers: `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId` (spec §2).
- Event contracts: `DomainEvent` (`occurredAt()`, `eventId()`, `orgId()`), `IncidentEvent` (`incidentId()`, `actor()`, `default timelineVisible()`), and the generic `AuditEvent` (spec §2, §3.3).
- `Actor` sealed interface: `UserActor(UserId)`, `SystemActor(String component)`, `IntegrationActor(String source)`.
- `RequestContext` interface contract and its placement rule (decision K2).
- `FirebreakException` hierarchy (`NotFoundException`, `ForbiddenException`, `ConflictException`, `ValidationException`) and the `ApiError` REST error body (`code`, `message`, `details[]`, `traceId`).
- `Clock` convention (inject `java.time.Clock`; never call `Instant.now()`).
- Kernel content rules (spec §1, §2 "Rule", §7) and the cross-module contracts that common owns: allowed dependency matrix (§3.2), event conventions and event catalog (§3.3, §3.8), SPI placement (§3.4, §3.9), REST error/timestamp conventions (§3.6).
- Every acceptance criterion in spec §8.

### 1.2 Out of scope

- Behaviour of other modules (who publishes which `AuditEvent`, timeline recording logic, admin audit store). Only the contract shape and the architecture rules that common defines are tested here; each owning module's `test.md` covers its own behaviour.
- The `RequestContext` implementation logic in `firebreak-app` beyond what the contract requires (tenant/actor resolution correctness is listed here as Integration tests run in `firebreak-app`, marked as such).
- Entity ownership (§3.1) write-exclusivity: no persistence exists yet; see Gaps.
- The spec template (§3.7) — a documentation convention, not executable.

### 1.3 Test levels

| Level | Meaning | Where it runs |
|-------|---------|---------------|
| Unit | Plain JUnit 5 on common types; no Spring context | `firebreak-common/src/test` |
| Architecture | ArchUnit / Spring Modulith rules over compiled classes; Maven POM inspection for the dependency matrix | `firebreak-app/src/test` (`ModuleStructureTest` and companions), because only `app` sees every module (README) |
| Contract | JSON serialization with the application's JSON mapper; cross-language check against `@firebreak/shared` | `firebreak-app/src/test` (mapper config lives in app) and `frontend/packages/shared` |
| Integration | Spring context or MockMvc in `firebreak-app` for exception → HTTP mapping and `RequestContext` | `firebreak-app/src/test` |

Architecture rules are each accompanied by a **rule self-test**: the rule is run against a deliberately violating fixture package (imported separately, never part of the production class set) and must fail. This guards against rules that pass vacuously.

### 1.4 Test ID scheme

`TC-CMN-<AREA>-NNN`

| AREA | Functional area |
|------|-----------------|
| KRN | Kernel content and scope |
| ID | Typed identifiers |
| EVT | `DomainEvent` contract |
| IEV | `IncidentEvent` contract |
| ACT | `Actor` |
| AUD | `AuditEvent` |
| CTX | `RequestContext` |
| CLK | `Clock` convention |
| EXC | `FirebreakException` hierarchy and HTTP mapping |
| ERR | `ApiError` |
| ARC | Module structure and allowed dependencies |
| CNV | Event conventions and event catalog |
| SPI | SPI placement and catalog |
| SER | Contract / serialization (section 3) |
| NFR | Non-functional (section 4) |

### 1.5 Fixtures

| Fixture | Definition |
|---------|-----------|
| `UUID_A` | `3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10` (v4, lowercase canonical) |
| `UUID_B` | `7c9e6679-7425-40de-944b-e07fc1f90ae7` |
| `UUID_A_UPPER` | `3F2A1C4E-8B7D-4E21-9A6F-0C5D2E7B9A10` |
| `UUID_NIL` / `UUID_MAX` | `00000000-0000-0000-0000-000000000000` / `ffffffff-ffff-ffff-ffff-ffffffffffff` |
| `UUID_V7` | a time-ordered v7 UUID, e.g. `01937f5a-7c3e-7b2a-8f4d-2c6e9a1b3d5f` |
| `ID_TYPES` | parameter source over `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId` |
| `FIXED_CLOCK` | `Clock.fixed(Instant.parse("2026-12-03T10:15:30.123456789Z"), ZoneOffset.UTC)` |
| `IST_CLOCK` | same instant, `ZoneId.of("Asia/Kolkata")` |
| `MAPPER` | the JSON mapper bean exactly as configured by `firebreak-app` (dates as ISO strings, not timestamps) |
| `TestDomainEvent` | test-only record `(UUID eventId, OrgId orgId, Instant occurredAt)` implementing `DomainEvent` |
| `TestIncidentEvent` | test-only record `(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor)` implementing `IncidentEvent`, no override |
| `TestHiddenIncidentEvent` | as above, overrides `timelineVisible()` to return `false` |
| `TestListEvent` | test-only `DomainEvent` record with a `List<String> tags` component (immutability checks) |
| `StubRequestContext` | test-scope implementation returning a configured `OrgId` and `Actor` |
| `ALL_MAIN_CLASSES` | `new ClassFileImporter().withImportOption(DO_NOT_INCLUDE_TESTS).importPackages("com.firebreak")` |
| `ARCH_FIXTURES` | separate violating fixture packages under `com.firebreak.archfixtures..` imported only by rule self-tests |
| `ALLOWED_DEPS` | the §3.2 matrix encoded as a map `module → allowed modules` |
| `EVENT_CATALOG` | the §3.8 table encoded as rows `(event, owner, isIncidentEvent)` |

---

## 2. Test cases

### 2.1 Kernel content and scope (KRN)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-KRN-001 | All shared types exist in common | Common compiled | Reflectively load `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId`, `DomainEvent`, `IncidentEvent`, `Actor`, `UserActor`, `SystemActor`, `IntegrationActor`, `AuditEvent`, `RequestContext`, `FirebreakException`, `NotFoundException`, `ForbiddenException`, `ConflictException`, `ValidationException`, `ApiError` from `com.firebreak.common..` | Every type is found and is public | Architecture | §2 |
| TC-CMN-KRN-002 | No Spring beans with behaviour | `ALL_MAIN_CLASSES` | ArchUnit: classes in `com.firebreak.common..` should not be annotated `@Component`, `@Service`, `@Repository`, `@Configuration`, `@Controller`, `@RestController`, nor declare `@Bean` methods | Rule passes | Architecture | §1 |
| TC-CMN-KRN-003 | No persistence in common | `ALL_MAIN_CLASSES` | ArchUnit: common should not depend on `jakarta.persistence..`, `org.springframework.data..`, `org.springframework.jdbc..`, `java.sql..`, `javax.sql..` | Rule passes | Architecture | §1 |
| TC-CMN-KRN-004 | No REST endpoints or HTTP clients in common | `ALL_MAIN_CLASSES` | ArchUnit: common should not depend on `org.springframework.web..`, `org.springframework.http..`, `java.net.http..` | Rule passes | Architecture | §1, §6 |
| TC-CMN-KRN-005 | Common depends only on JDK and Modulith annotations (bytecode) | `ALL_MAIN_CLASSES` | ArchUnit: common should only depend on `java..`, `com.firebreak.common..`, `org.springframework.modulith..` | Rule passes | Architecture | §7 |
| TC-CMN-KRN-006 | Common POM declares no Firebreak or extra compile dependency | `firebreak-common/pom.xml` | Parse compile/runtime dependencies | Only `spring-modulith` (annotations) artifacts; no `com.firebreak` artifact | Architecture | §7, §3.2 |
| TC-CMN-KRN-007 | Common is an OPEN application module | Common `package-info.java` | Read `@ApplicationModule` on `com.firebreak.common` | `type == OPEN` | Architecture | §8 AC2 |
| TC-CMN-KRN-008 | Common publishes and listens to no events | `ALL_MAIN_CLASSES` | ArchUnit: common should not depend on `ApplicationEventPublisher`; no methods annotated `@EventListener`, `@TransactionalEventListener`, `@ApplicationModuleListener` | Rule passes | Architecture | §5 |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-KRN-009 | No product-area concept in common | `ALL_MAIN_CLASSES`; denylist: `State`, `Severity`, `Role`, `Template`, `Checklist`, `StatusPage`, `Component`, `Seat`, `Pir`, `Hypothesis`, `Evidence`, `Cadence`, `Approval` | ArchUnit: no class, enum constant, field or method name in common matches the denylist; no enum in common holds incident states or severities | Rule passes | Architecture | §8 AC1, §1 |
| TC-CMN-KRN-010 | Common references no other Firebreak module | `ALL_MAIN_CLASSES` | ArchUnit: common should not depend on `com.firebreak.(any area or app)..` | Rule passes | Architecture | §8 AC1, §3.2 |
| TC-CMN-KRN-011 | Product-area rule self-test | `ARCH_FIXTURES` contains a common-package class with an `IncidentSeverity` enum and a reference to `com.firebreak.incident.api` | Run KRN-009 and KRN-010 rules on fixture | Both rules fail and name the offending class | Architecture | §8 AC1 |
| TC-CMN-KRN-012 | Module-specific ids are not in common | `ALL_MAIN_CLASSES` | Assert no type named `ActionId`, `HypothesisId`, or any `*Id` record other than the five shared ids exists in `com.firebreak.common..` | None found | Architecture | §2 |
| TC-CMN-KRN-013 | Spring bean rule self-test | `ARCH_FIXTURES` class in common package annotated `@Component` | Run KRN-002 rule on fixture | Rule fails | Architecture | §1 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-KRN-014 | Spec-sanctioned "Incident" names are not false positives | Denylist from KRN-009 | Run rule on `IncidentId`, `IncidentEvent` | Rule allows them (explicit allow-list of spec types) | Architecture | §2, §8 AC1 |
| TC-CMN-KRN-015 | `SystemActor`/`IntegrationActor` strings are not product concepts | Denylist from KRN-009 | Run rule on `Actor` variants | Rule passes; free-text `component`/`source` values are not inspected | Architecture | §2 |
| TC-CMN-KRN-016 | Assumption: three-module rule for common types | All modules contain code using common | For each public common type, count distinct `com.firebreak.<area>` modules referencing it | Each type referenced by ≥ 3 modules (pending until modules have code; report-only until then) | Architecture | §2 Rule |
| TC-CMN-KRN-017 | Common types may live in the common root package | Existing `ModuleStructureTest.AREAS` | Verify `areaRootPackagesHoldNoTypes` does not include `com.firebreak.common`, and `DomainEvent` in `com.firebreak.common` does not break it | Test passes; common root is exempt (see Gaps G-01) | Architecture | README, §8 AC2 |

### 2.2 Typed identifiers (ID)

All tests are parameterized over `ID_TYPES` unless stated.

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ID-001 | Construct id from valid UUID | — | `new T(UUID_A)` | Accessor returns `UUID_A` | Unit | §2 |
| TC-CMN-ID-002 | Each id is a record wrapping one UUID | — | Reflect on `T` | `T.isRecord()`; exactly one component of type `java.util.UUID` | Unit | §2 |
| TC-CMN-ID-003 | Value equality within a type | — | `new T(UUID_A)` twice | `equals` true; equal `hashCode` | Unit | §2 |
| TC-CMN-ID-004 | Different values are unequal | — | `new T(UUID_A)` vs `new T(UUID_B)` | `equals` false | Unit | §2 |
| TC-CMN-ID-005 | Ids work as map/set keys | — | Put `new T(UUID_A)` twice into a `HashSet`, look up with a third instance | Set size 1; lookup succeeds | Unit | §2 |
| TC-CMN-ID-006 | Ids are immutable | — | Reflect on `T` | Class final; component field final; no setter or mutator methods | Unit | §2 |
| TC-CMN-ID-007 | Any UUID version accepted | — | `new T(UUID_V7)`, `new T(UUID.randomUUID())`, v1 UUID | All construct; accessor returns input | Unit | §2 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ID-008 | Null is rejected | — | `new T(null)` | Exception thrown at construction (Assumption: `NullPointerException` from `Objects.requireNonNull`, message names the component); no instance created | Unit | §8 AC3 |
| TC-CMN-ID-009 | Assumption: string factory rejects malformed input | Only if a parse factory (e.g. `T.of(String)`) is added | Inputs `"not-a-uuid"`, `"123"`, `"3f2a1c4e8b7d4e219a6f0c5d2e7b9a10"` (no hyphens), `UUID_A + "0"` | `IllegalArgumentException` (or `ValidationException`) for each | Unit | §8 AC3, Gap G-03 |
| TC-CMN-ID-010 | Assumption: string factory rejects null, empty, blank | Only if a parse factory exists | `null`, `""`, `"   "`, `"\t\n"` | Exception for each; never an id wrapping a random or nil UUID | Unit | §8 AC3, Gap G-03 |
| TC-CMN-ID-011 | No id type is assignable to another | — | Reflect: for each pair `(T1, T2)`, `T1.isAssignableFrom(T2)` | Always false; no shared supertype other than `Record`/`Object` (marker interfaces excepted) | Unit | §2 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ID-012 | Cross-type inequality with same UUID | — | All 20 ordered pairs, e.g. `new OrgId(UUID_A).equals(new UserId(UUID_A))` | Always false | Unit | §2 |
| TC-CMN-ID-013 | Mixed-type set keeps distinct entries | — | `Set<Object>` with `OrgId(UUID_A)` and `UserId(UUID_A)` | Size 2 | Unit | §2 |
| TC-CMN-ID-014 | Case-insensitive UUID source yields equal ids | — | `new T(UUID.fromString(UUID_A_UPPER))` vs `new T(UUID_A)` | Equal; `toString` of the UUID is lowercase | Unit | §2 |
| TC-CMN-ID-015 | Nil UUID | — | `new T(UUID_NIL)` | Assumption: accepted (spec only rejects `null`); see Gap G-04 | Unit | §2, Gap G-04 |
| TC-CMN-ID-016 | Max UUID | — | `new T(UUID_MAX)` | Accepted; accessor returns input | Unit | §2 |
| TC-CMN-ID-017 | `toString` contains the UUID | — | `new T(UUID_A).toString()` | Contains `3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10` (record default) | Unit | §2 |
| TC-CMN-ID-018 | Concurrent use is safe | 32 threads | Each thread creates, hashes, compares and serializes the same 1,000 ids | No exception; results identical across threads | Unit | §2 (immutability) |

### 2.3 `DomainEvent` contract (EVT)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-EVT-001 | Interface declares the envelope methods | — | Reflect on `DomainEvent` | Is a public interface with abstract `Instant occurredAt()`, `UUID eventId()`, `OrgId orgId()` | Unit | §2 |
| TC-CMN-EVT-002 | `occurredAt` comes from the injected Clock | `FIXED_CLOCK` | Build `TestDomainEvent` with `Instant.now(FIXED_CLOCK)` | `occurredAt()` equals `2026-12-03T10:15:30.123456789Z` exactly | Unit | §2 Clock |
| TC-CMN-EVT-003 | `orgId` returns the tenant | — | `TestDomainEvent(..., new OrgId(UUID_A), ...)` | `orgId()` equals `new OrgId(UUID_A)` | Unit | §2 |
| TC-CMN-EVT-004 | `eventId` unique per event | — | Create 10,000 `TestDomainEvent` with generated ids | 10,000 distinct `eventId()` values | Unit | §2 |
| TC-CMN-EVT-005 | Consumers can de-duplicate on `eventId` | — | Same event instance delivered twice to a dedup set keyed by `eventId()` | Set size 1 | Unit | §2 |
| TC-CMN-EVT-006 | `AuditEvent` is a `DomainEvent` | — | `DomainEvent.class.isAssignableFrom(AuditEvent.class)` | True | Unit | §2 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-EVT-007 | Assumption: null `eventId` rejected | Event records validate envelope fields in compact constructors | Build `TestDomainEvent` with `eventId = null` | Exception at construction | Unit | §2, Gap G-06 |
| TC-CMN-EVT-008 | Assumption: null `orgId` rejected | As above | `orgId = null` | Exception at construction (every event is tenant-scoped) | Unit | §2 |
| TC-CMN-EVT-009 | Assumption: null `occurredAt` rejected | As above | `occurredAt = null` | Exception at construction | Unit | §2 |
| TC-CMN-EVT-010 | `DomainEvent` has no setters or default mutators | — | Reflect on `DomainEvent` | No methods other than the three accessors (and no `default` mutator) | Unit | §2 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-EVT-011 | Same payload, different `eventId` | — | Two `TestDomainEvent` differing only in `eventId` | Not equal; both kept by an `eventId` dedup | Unit | §2 |
| TC-CMN-EVT-012 | Non-UTC Clock zone does not change the instant | `IST_CLOCK`, `FIXED_CLOCK` | `Instant.now(IST_CLOCK)` vs `Instant.now(FIXED_CLOCK)` | Equal `occurredAt` | Unit | §2 Clock, §3.6 |
| TC-CMN-EVT-013 | Nanosecond precision kept in memory | `FIXED_CLOCK` | Build event; read `occurredAt().getNano()` | `123456789` | Unit | §2 |
| TC-CMN-EVT-014 | Collection components defensively copied | `TestListEvent` (convention for all event records) | Build with mutable list `["a"]`, then add `"b"` to the source list | `tags()` still `["a"]`; `tags().add("c")` throws `UnsupportedOperationException` | Unit | §3.3, NFR-07 |
| TC-CMN-EVT-015 | Epoch and far-future instants accepted | — | `occurredAt` = `Instant.EPOCH`, `9999-12-31T23:59:59.999999999Z` | Both construct and round-trip (see SER-026) | Unit | §2 |

### 2.4 `IncidentEvent` contract (IEV)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-IEV-001 | Interface shape | — | Reflect on `IncidentEvent` | Extends `DomainEvent`; declares `IncidentId incidentId()`, `Actor actor()`, and `boolean timelineVisible()` | Unit | §2 |
| TC-CMN-IEV-002 | `timelineVisible` is a default method returning true | — | `IncidentEvent.class.getMethod("timelineVisible").isDefault()`; call on `TestIncidentEvent` | `isDefault()` true; returns `true` | Unit | §2, §8 AC5 |
| TC-CMN-IEV-003 | Override to false is honoured | — | Call on `TestHiddenIncidentEvent` | Returns `false` | Unit | §2, §8 AC5, G2 |
| TC-CMN-IEV-004 | Accessors return construction values | — | `TestIncidentEvent` with `IncidentId(UUID_A)`, `UserActor(UserId(UUID_B))` | `incidentId()` and `actor()` equal inputs | Unit | §2 |
| TC-CMN-IEV-005 | Every `Actor` variant accepted | — | Build with `UserActor`, `SystemActor("scheduler")`, `IntegrationActor("slack")` | All construct; `actor()` returns given variant | Unit | §2, FR-DOC-01 |
| TC-CMN-IEV-006 | PIR editing events hidden from timeline | All modules on classpath | Instantiate (test data) `PirSectionEdited`, `PirCommentAdded`, `PirStatusChanged`, `ContributingFactorsChanged` | Each implements `IncidentEvent`; `timelineVisible()` returns `false` | Architecture | §3.3, §8 AC5, G2 |
| TC-CMN-IEV-007 | `UpdateReminderSent` hidden from timeline | All modules on classpath | Instantiate `UpdateReminderSent` | Implements `IncidentEvent`; `timelineVisible()` false | Architecture | §3.3, §8 AC5, E5 |
| TC-CMN-IEV-008 | Only listed events override `timelineVisible` | `ALL_MAIN_CLASSES` | ArchUnit: classes implementing `IncidentEvent` that declare `timelineVisible()` | Set equals {`PirSectionEdited`, `PirCommentAdded`, `PirStatusChanged`, `ContributingFactorsChanged`, `UpdateReminderSent`}; all others inherit default `true` | Architecture | §3.3, §8 AC5 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-IEV-009 | Assumption: null `incidentId` rejected | Event records validate in compact constructors | `TestIncidentEvent` with `incidentId = null` | Exception at construction | Unit | §2 |
| TC-CMN-IEV-010 | Assumption: null `actor` rejected | As above | `actor = null` | Exception at construction (FR-DOC-01 needs an actor) | Unit | §2, FR-DOC-01 |
| TC-CMN-IEV-011 | `SeatlessParticipationRecorded` is not an `IncidentEvent` | admin on classpath | Reflect on `SeatlessParticipationRecorded` | Implements `DomainEvent`, not `IncidentEvent`; still carries an `incidentId` component | Architecture | §3.3, §8 AC4, K3 |
| TC-CMN-IEV-012 | Unlisted override rule self-test | `ARCH_FIXTURES` event `FooHappened` overrides `timelineVisible()` | Run IEV-008 rule | Rule fails naming `FooHappened` | Architecture | §8 AC5 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-IEV-013 | Redundant override returning `true` | `ARCH_FIXTURES` event overrides to return `true` | Run IEV-008 rule | Assumption: flagged as unlisted override (keeps the list authoritative) | Architecture | §3.3 |
| TC-CMN-IEV-014 | `SystemActor` on an incident event | — | `TestIncidentEvent` with `SystemActor("comms-reminder")` | Valid; `timelineVisible()` true | Unit | §2 |
| TC-CMN-IEV-015 | Events marked "not on timeline" in §3.8 but not in §3.3 list | Catalog rows `ResponderFatigueThresholdReached`, `RecentChangesRefreshed`, `CatchUpSummaryGenerated`, `StatusUpdateDeliveryFailed` | Inspect `timelineVisible()` | Per §3.3 they return `true` (default); flagged as Gap G-09 until spec reconciles | Architecture | §3.3, §3.8 |
| TC-CMN-IEV-016 | Timeline's own events | `TimelineEntryAdded`/`Edited`/`Annotated`/`Retracted` | Inspect interfaces and `timelineVisible()` | Implement `IncidentEvent` and keep default `true` per §3.3; conflict with "timeline ignores its own events" recorded as Gap G-10 | Architecture | §3.3, §3.8 |
| TC-CMN-IEV-017 | Same `incidentId`, different `orgId` | — | Two events, same `IncidentId`, different `OrgId` | Not equal; both carry their own tenant | Unit | §2 |

### 2.5 `Actor` (ACT)

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ACT-001 | `Actor` is sealed with exactly three permits | — | `Actor.class.isSealed()`, `getPermittedSubclasses()` | True; permits exactly `UserActor`, `SystemActor`, `IntegrationActor` | Unit | §2 |
| TC-CMN-ACT-002 | `UserActor` wraps a `UserId` | — | `new UserActor(new UserId(UUID_A))` | Accessor returns `UserId(UUID_A)`; exactly one component | Unit | §2 |
| TC-CMN-ACT-003 | `SystemActor` holds component name | — | `new SystemActor("comms-reminder-scheduler")` | `component()` returns the string | Unit | §2 |
| TC-CMN-ACT-004 | `IntegrationActor` holds source | — | `new IntegrationActor("alert-webhook")`, `new IntegrationActor("slack")` | `source()` returns the string | Unit | §2 |
| TC-CMN-ACT-005 | Exhaustive switch without default | — | Compile `switch (actor) { case UserActor u -> …; case SystemActor s -> …; case IntegrationActor i -> …; }` | Compiles without `default`; each branch reached for its variant | Unit | §2 |
| TC-CMN-ACT-006 | Value equality per variant | — | `UserActor(UserId(UUID_A))` twice; `SystemActor("x")` twice | Equal and same hashCode | Unit | §2 |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ACT-007 | Assumption: `UserActor(null)` rejected | — | `new UserActor(null)` | Exception at construction | Unit | §2, Gap G-05 |
| TC-CMN-ACT-008 | Assumption: `SystemActor` null/empty/blank rejected | — | `null`, `""`, `"   "` | Exception for each | Unit | §2, Gap G-05 |
| TC-CMN-ACT-009 | Assumption: `IntegrationActor` null/empty/blank rejected | — | `null`, `""`, `"\t"` | Exception for each | Unit | §2, Gap G-05 |
| TC-CMN-ACT-010 | No fourth implementation possible | — | Compile a class `implements Actor` outside the permits list | Compilation fails | Unit | §2 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ACT-011 | Same string, different variant | — | `SystemActor("slack")` vs `IntegrationActor("slack")` | Not equal | Unit | §2 |
| TC-CMN-ACT-012 | Case sensitivity | — | `SystemActor("Slack")` vs `SystemActor("slack")` | Assumption: not equal (no normalisation) | Unit | §2, Gap G-05 |
| TC-CMN-ACT-013 | Surrounding whitespace | — | `IntegrationActor(" slack ")` | Assumption: either rejected or stored verbatim; behaviour must be fixed by spec (Gap G-05) | Unit | §2 |
| TC-CMN-ACT-014 | `UserActor` carries no personal data | — | Reflect on `UserActor` components | Only `UserId`; no name/email (supports anonymisation) | Unit | §2, B4, NFR-07 |
| TC-CMN-ACT-015 | Same `UserId` across actors | — | `UserActor(UserId(UUID_A))` vs `UserActor(UserId(UUID_B))` | Not equal | Unit | §2 |

### 2.6 `AuditEvent` (AUD)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-AUD-001 | Record shape | — | Reflect on `AuditEvent` | Record implementing `DomainEvent`; components include `orgId`, `actor`, `entityType`, `entityId`, `action`, `before`, `after`, `occurredAt` | Unit | §2 |
| TC-CMN-AUD-002 | Action values | — | List `action` enum constants | Exactly `CREATED`, `UPDATED`, `DELETED` | Unit | §2 |
| TC-CMN-AUD-003 | UPDATED with before and after | `FIXED_CLOCK` | `action=UPDATED`, `before={"title":"a"}`, `after={"title":"b"}` | Accessors return inputs; `occurredAt` = clock instant | Unit | §2, NFR-07 |
| TC-CMN-AUD-004 | CREATED event | — | `action=CREATED`, `before` absent, `after={"title":"a"}` | Assumption: `before` null/empty accepted for CREATED | Unit | §2, Gap G-07 |
| TC-CMN-AUD-005 | DELETED event | — | `action=DELETED`, `before={"title":"a"}`, `after` absent | Assumption: `after` null/empty accepted for DELETED | Unit | §2, Gap G-07 |
| TC-CMN-AUD-006 | `orgId()` satisfies `DomainEvent` | — | Build with `OrgId(UUID_A)` | `((DomainEvent) e).orgId()` equals `OrgId(UUID_A)` | Unit | §2 |
| TC-CMN-AUD-007 | `eventId()` satisfies `DomainEvent` | — | Build two audit events | Each `eventId()` non-null and distinct | Unit | §2, Gap G-06 |
| TC-CMN-AUD-008 | Who/what/when/before/after captured | — | Build with `SystemActor("retention-job")`, `IntegrationActor("scim")` and `UserActor` | All accepted; actor, entity, action, timestamp and both payloads readable | Unit | NFR-07 |
| TC-CMN-AUD-009 | `AuditEvent` is not an `IncidentEvent` | — | `IncidentEvent.class.isAssignableFrom(AuditEvent.class)` | False | Unit | §2, §3.3 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-AUD-010 | Assumption: null `orgId` rejected | — | `orgId = null` | Exception at construction | Unit | §2 |
| TC-CMN-AUD-011 | Assumption: null `actor` rejected | — | `actor = null` | Exception (the "who" of NFR-07 is mandatory) | Unit | NFR-07 |
| TC-CMN-AUD-012 | Assumption: null/blank `entityType` rejected | — | `null`, `""`, `"  "` | Exception for each | Unit | §2, Gap G-07 |
| TC-CMN-AUD-013 | Assumption: null `entityId` rejected | — | `entityId = null` | Exception | Unit | §2, Gap G-07 |
| TC-CMN-AUD-014 | Assumption: null `action` rejected | — | `action = null` | Exception | Unit | §2 |
| TC-CMN-AUD-015 | Assumption: null `occurredAt` rejected | — | `occurredAt = null` | Exception | Unit | §2 |
| TC-CMN-AUD-016 | Assumption: invalid JSON in `before`/`after` rejected | Only if `before`/`after` are JSON strings | `before = "{not json"` | Exception at construction | Unit | §2, Gap G-07 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-AUD-017 | Immutability of payloads | Only if `before`/`after` are mutable JSON tree types | Build, then mutate source tree | Event payload unchanged (defensive deep copy) | Unit | NFR-07 |
| TC-CMN-AUD-018 | UPDATED with identical before and after | — | `before == after` | Assumption: accepted (no-op detection is publisher's concern); see Gap G-07 | Unit | §2 |
| TC-CMN-AUD-019 | Large payloads | — | `before`/`after` each ~1 MB JSON | Constructs; round-trips unchanged (SER-030) | Unit | NFR-07 |
| TC-CMN-AUD-020 | Unicode and special characters in payloads | — | Payload with `"名前"`, emoji, `\u0000`-escaped control chars, quotes, `</script>` | Stored and round-tripped byte-equivalent | Unit | NFR-07 |
| TC-CMN-AUD-021 | `entityType` case | — | `"Incident"` vs `"incident"` | Assumption: stored verbatim, compared case-sensitively | Unit | Gap G-07 |

### 2.7 `RequestContext` (CTX)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-CTX-001 | Interface exposes tenant and actor | — | Reflect on `RequestContext` | Public interface in common; has accessor returning `OrgId` and accessor returning `Actor` | Unit | §2, K2 |
| TC-CMN-CTX-002 | Read-only contract | — | Reflect on `RequestContext` methods | No methods that take arguments or return `void` (no setters/mutators) | Unit | §2 "Modules only read it" |
| TC-CMN-CTX-003 | Exactly one production implementation, in app | `ALL_MAIN_CLASSES` | ArchUnit: classes implementing `RequestContext` | Exactly one, residing in `com.firebreak.app..` (or `com.firebreak` app root) | Architecture | §8 AC6, K2 |
| TC-CMN-CTX-004 | Test stub usable by modules | `StubRequestContext` | Configure `OrgId(UUID_A)`, `UserActor(UserId(UUID_B))` | Returns configured values | Unit | §2 |
| TC-CMN-CTX-005 | Session user resolves to tenant and `UserActor` | `firebreak-app` context; authenticated session for a user in org A | Call an endpoint that echoes `RequestContext` (test controller) | `OrgId` = org A; actor = `UserActor(userId)` | Integration | NFR-08, K2 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-CTX-006 | No implementation in common | `ALL_MAIN_CLASSES` | ArchUnit: no class in `com.firebreak.common..` implements `RequestContext` | Rule passes | Architecture | §8 AC6 |
| TC-CMN-CTX-007 | No implementation in admin | `ALL_MAIN_CLASSES` | ArchUnit: no class in `com.firebreak.admin..` implements `RequestContext` | Rule passes | Architecture | §8 AC6, K2 |
| TC-CMN-CTX-008 | No implementation in any other feature module | `ALL_MAIN_CLASSES` | ArchUnit over all 12 area packages | No implementations | Architecture | §8 AC6 |
| TC-CMN-CTX-009 | Rule self-test | `ARCH_FIXTURES` class `com.firebreak.admin.internal.AdminRequestContext implements RequestContext` | Run CTX-003/007 rules | Rules fail naming the class | Architecture | §8 AC6 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-CTX-010 | Test-scope stubs do not count | `StubRequestContext` in test sources | Run CTX-003 with `DO_NOT_INCLUDE_TESTS` | Stub ignored; rule still sees exactly one implementation | Architecture | §8 AC6 |
| TC-CMN-CTX-011 | No tenant bleed under concurrency | `firebreak-app`; users in org A and org B | 200 interleaved concurrent requests (100 per org) echoing `RequestContext` | Every response reports the caller's own org and actor | Integration | NFR-08 |
| TC-CMN-CTX-012 | API-key caller actor | `firebreak-app`; request authenticated by API key | Echo `RequestContext` | Assumption: actor is a defined `Actor` variant (spec silent which; Gap G-08) and `OrgId` is the key's org | Integration | §3.6, Gap G-08 |
| TC-CMN-CTX-013 | Unauthenticated / async access | Call outside a request (e.g. inside an `@ApplicationModuleListener`) | Read `RequestContext` | Assumption: fails fast with a clear exception rather than returning a default tenant (Gap G-08) | Integration | NFR-08 |

### 2.8 `Clock` convention (CLK)

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-CLK-001 | No direct `Instant.now()` | `ALL_MAIN_CLASSES` | ArchUnit: no class in `com.firebreak..` calls `Instant.now()` (no-arg) | Rule passes | Architecture | §2 Clock |
| TC-CMN-CLK-002 | Assumption: no other wall-clock shortcuts | `ALL_MAIN_CLASSES` | ArchUnit: no calls to no-arg `LocalDateTime.now()`, `OffsetDateTime.now()`, `ZonedDateTime.now()`, `LocalDate.now()`, `System.currentTimeMillis()`, `Clock.systemUTC()`/`systemDefaultZone()` outside the app's Clock bean config | Rule passes | Architecture | §2 Clock |
| TC-CMN-CLK-003 | `Instant.now(clock)` allowed | `ALL_MAIN_CLASSES` | Class using `Instant.now(clock)` | Not flagged by CLK-001 | Architecture | §2 Clock |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-CLK-004 | Rule self-test | `ARCH_FIXTURES` class calling `Instant.now()` | Run CLK-001 rule | Rule fails naming the class and line | Architecture | §2 Clock |
| TC-CMN-CLK-005 | Common exposes no clock helper with hidden `now()` | `ALL_MAIN_CLASSES` | Inspect common for static time helpers | None (modules inject `java.time.Clock` directly) | Architecture | §2 Clock |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-CLK-006 | Clock zone irrelevant to stored instant | `IST_CLOCK` | Create event and serialize | `occurredAt` serialized with `Z` and equal to UTC instant | Contract | §3.6 |
| TC-CMN-CLK-007 | Assumption: app provides a single `Clock` bean | `firebreak-app` context | Look up beans of type `java.time.Clock` | Exactly one, UTC | Integration | §2 Clock |

### 2.9 `FirebreakException` hierarchy and HTTP mapping (EXC)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-EXC-001 | Hierarchy | — | Reflect | `NotFoundException`, `ForbiddenException`, `ConflictException`, `ValidationException` each extend `FirebreakException` | Unit | §2 |
| TC-CMN-EXC-002 | Assumption: unchecked | — | `RuntimeException.class.isAssignableFrom(FirebreakException.class)` | True | Unit | Gap G-11 |
| TC-CMN-EXC-003 | Message and cause preserved | — | `new NotFoundException("Incident not found", cause)` (Assumption: message+cause constructor) | `getMessage()` and `getCause()` return inputs | Unit | §2 |
| TC-CMN-EXC-004 | Catching base catches all | — | Throw each subtype inside `catch (FirebreakException e)` | All four caught | Unit | §2 |
| TC-CMN-EXC-005 | `NotFoundException` mapping | `firebreak-app`, MockMvc, test controller throwing it | GET test endpoint | Assumption: HTTP 404; body is `ApiError` JSON | Integration | §2, §3.6, Gap G-11 |
| TC-CMN-EXC-006 | `ForbiddenException` mapping | As above | Throw `ForbiddenException` | Assumption: HTTP 403; `ApiError` body | Integration | §2, §3.6 |
| TC-CMN-EXC-007 | `ConflictException` mapping | As above | Throw `ConflictException` | Assumption: HTTP 409; `ApiError` body | Integration | §2, §3.6 |
| TC-CMN-EXC-008 | `ValidationException` mapping | As above | Throw `ValidationException` | Assumption: HTTP 400 (or 422, Gap G-11); `ApiError` body | Integration | §2, §3.6 |
| TC-CMN-EXC-009 | Module subclass maps as its parent | As above | Throw fixture `IncidentNotFoundException extends NotFoundException` | Same status/body shape as `NotFoundException` | Integration | §2 |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-EXC-010 | Subtypes are disjoint | — | Pairwise `isAssignableFrom` across the four subtypes | Always false | Unit | §2 |
| TC-CMN-EXC-011 | Common has no HTTP coupling | `ALL_MAIN_CLASSES` | ArchUnit: exception classes do not reference `HttpStatus`, `ResponseStatus`, `ResponseStatusException`, `ProblemDetail` | Rule passes (mapping lives in app) | Architecture | §2, §7 |
| TC-CMN-EXC-012 | Non-Firebreak exception | `firebreak-app`, test controller throws `IllegalStateException("db password=s3cr3t")` | GET test endpoint | Assumption: HTTP 500 `ApiError` with generic message; body does not contain `s3cr3t`, exception class name or stack frames | Integration | §3.6, NFR-06 |
| TC-CMN-EXC-013 | Cause chain not leaked | Test controller throws `ConflictException("Version conflict", new SQLException("... user=admin pwd=x"))` | GET endpoint | Body `message` = `"Version conflict"`; no cause text, no `stackTrace`/`cause`/`exception` keys | Integration | §2, NFR-06 |
| TC-CMN-EXC-014 | Framework errors also use `ApiError` | `firebreak-app` | Malformed JSON body, unknown route, wrong method | Body shape is `ApiError` (keys `code`, `message`, `details`, `traceId`) | Integration | §3.6 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-EXC-015 | Null message | — | `new NotFoundException(null)` then map via app | Assumption: `ApiError.message` is a non-null default text | Integration | Gap G-12 |
| TC-CMN-EXC-016 | Deep and cyclic cause chains | — | 1,000-level nested causes; a cause cycle (A→B→A via `initCause` workaround) | Mapping completes without `StackOverflowError`; body excludes causes | Integration | NFR-06 |
| TC-CMN-EXC-017 | `ValidationException` with multiple field errors | — | Throw with errors for `title` and `severity` (Assumption: exception carries a details list) | `ApiError.details` has 2 entries in insertion order | Integration | §2, Gap G-12 |
| TC-CMN-EXC-018 | Forbidden on restricted incident | Restricted incident, non-member caller | Module throws `ForbiddenException` | Status per Gap G-13 (403 vs 404 to hide existence); body never reveals the incident title | Integration | NFR-08, FR-DEC-07 |

### 2.10 `ApiError` (ERR)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ERR-001 | Record shape | — | Reflect on `ApiError` | Record with components `code`, `message`, `details`, `traceId` in this order | Unit | §2 |
| TC-CMN-ERR-002 | Accessors | — | `new ApiError("NOT_FOUND", "Incident not found", List.of("incidentId"), "4bf92f3577b34da6")` | Accessors return inputs | Unit | §2 |
| TC-CMN-ERR-003 | Value equality | — | Two equal `ApiError`s | `equals` true, same `hashCode` | Unit | §2 |
| TC-CMN-ERR-004 | Empty details | — | `details = List.of()` | Accepted; `details()` empty | Unit | §2 |
| TC-CMN-ERR-005 | `traceId` matches request trace | `firebreak-app` with tracing | Throw `NotFoundException`; read trace id from response header/log | Assumption: `ApiError.traceId` equals the request's trace id | Integration | §2, Gap G-12 |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ERR-006 | Assumption: null/blank `code` rejected | — | `code = null`, `""` | Exception at construction | Unit | Gap G-12 |
| TC-CMN-ERR-007 | Null `details` | — | `details = null` | Assumption: normalised to empty list (never serialized as `null`) | Unit | Gap G-12 |
| TC-CMN-ERR-008 | No extra fields | — | Reflect on components | Exactly four; no `stackTrace`, `exception`, `cause`, `path` | Unit | §2 |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ERR-009 | Defensive copy of `details` | — | Build with mutable list `["a"]`; add `"b"` to source | `details()` still `["a"]`; `details().add("x")` throws `UnsupportedOperationException` | Unit | §2 |
| TC-CMN-ERR-010 | Null element inside `details` | — | `details = Arrays.asList("a", null)` | Assumption: rejected (`List.copyOf` NPE) | Unit | Gap G-12 |
| TC-CMN-ERR-011 | Very long message | — | `message` of 100,000 chars | Assumption: common stores verbatim; any truncation is app's policy (Gap G-12); round-trip intact | Unit | §2 |
| TC-CMN-ERR-012 | Special characters in message | — | Message with `"`, `\n`, `\t`, `<script>alert(1)</script>`, emoji, RTL text | Stored verbatim; JSON-escaped on serialization (SER-029) | Unit | §2 |
| TC-CMN-ERR-013 | Null `traceId` | No tracing active | `traceId = null` | Assumption: allowed and serialized as `null` (key present) | Unit | Gap G-12 |
| TC-CMN-ERR-014 | Many details | — | 10,000 detail entries | Constructs; serializes as an array of 10,000 | Unit | §2 |

### 2.11 Module structure and allowed dependencies (ARC)

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ARC-001 | `ModuleStructureTest` passes | Full `mvnw verify` | Run `ModuleStructureTest` | All tests green with common as `OPEN` | Architecture | §8 AC2 |
| TC-CMN-ARC-002 | Modulith detects common as OPEN | `ApplicationModules.of(FirebreakApplication.class)` | Find module `com.firebreak.common` | Present; type `OPEN`; `verify()` passes | Architecture | §8 AC2 |
| TC-CMN-ARC-003 | Every product area is a module | As above | Existing `everyProductAreaIsAModule` | 12 area modules present | Architecture | README |
| TC-CMN-ARC-004 | Maven dependency matrix | All module POMs; `ALLOWED_DEPS` | For each module, declared `com.firebreak` dependencies ⊆ allowed set from §3.2 | No module exceeds its row | Architecture | §3.2 |
| TC-CMN-ARC-005 | Bytecode dependencies match matrix | `ALL_MAIN_CLASSES` | ArchUnit: for each module, referenced Firebreak modules ⊆ `ALLOWED_DEPS[module]` ∪ {common} | Rule passes | Architecture | §3.2 |
| TC-CMN-ARC-006 | Only `api` packages of other modules used | `ALL_MAIN_CLASSES` | ArchUnit: cross-module references target `com.firebreak.<area>.api..` or `com.firebreak.common..` only | Rule passes | Architecture | §3.2, README |
| TC-CMN-ARC-007 | Area root packages hold only `package-info` | Existing `areaRootPackagesHoldNoTypes` | Run | Passes | Architecture | README |
| TC-CMN-ARC-008 | No cycles | Modulith `verify()`, Maven reactor | Build | No module cycle reported | Architecture | README, §3.2 |
| TC-CMN-ARC-009 | `app` may depend on every module | `firebreak-app/pom.xml` | Inspect | Depends on all modules; allowed | Architecture | §3.2 |
| TC-CMN-ARC-010 | Common reachable from any package | `ALL_MAIN_CLASSES` | References from `..internal..` packages of areas to common types | Allowed by Modulith (OPEN); no violation | Architecture | §8 AC2 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ARC-011 | Internal access rule self-test | `ARCH_FIXTURES`: catalog class referencing `com.firebreak.admin.internal.X` | Run Modulith verify / ARC-006 rule | Fails | Architecture | README |
| TC-CMN-ARC-012 | Matrix rule self-test | `ARCH_FIXTURES`: catalog class referencing `com.firebreak.incident.api.X` (catalog allows only common, admin) | Run ARC-005 | Fails naming catalog → incident | Architecture | §3.2 |
| TC-CMN-ARC-013 | Feature module may not depend on integrations | `ARCH_FIXTURES`: people class referencing `com.firebreak.integrations.api.X` | Run ARC-005 | Fails | Architecture | §3.2, §3.4 |
| TC-CMN-ARC-014 | `reporting` may not depend on `integrations` or `app` | `ALL_MAIN_CLASSES` and reporting POM | Inspect | No such dependency | Architecture | §3.2 |
| TC-CMN-ARC-015 | `integrations` may not depend on `app` | As above | Inspect | No such dependency | Architecture | §3.2 |
| TC-CMN-ARC-016 | Root package rule self-test | `ARCH_FIXTURES`: class `com.firebreak.people.Foo` | Run ARC-007 rule | Fails | Architecture | README |
| TC-CMN-ARC-017 | Cycle self-test | `ARCH_FIXTURES`: incident references `people.api`, people references `incident.api` | Run Modulith verify | Fails with cycle | Architecture | README |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-ARC-018 | `timeline` may not depend on `catalog` | §3.2 row omits catalog | Inspect timeline POM and bytecode | No catalog dependency | Architecture | §3.2 |
| TC-CMN-ARC-019 | `statuspage` may not depend on `people`, `context`, `actions` | §3.2 row | Inspect | None present | Architecture | §3.2 |
| TC-CMN-ARC-020 | `api.events` / `api.spi` subpackages count as `api` | timeline references `com.firebreak.incident.api.events.IncidentDeclared` | Run Modulith verify and ARC-006 | Passes (subpackages of `api` are exposed) | Architecture | §3.3, §3.4 |
| TC-CMN-ARC-021 | Test-scope dependencies | A module with a test-scope dependency on a non-allowed module | Run ARC-004 | Assumption: matrix applies to compile/runtime scopes; test scope behaviour per Gap G-14 | Architecture | §3.2 |
| TC-CMN-ARC-022 | Single-module build skips structure test | `mvnw -pl firebreak-common verify` | Observe tests run | `ModuleStructureTest` not run (documented); CI must run full `verify` | Architecture | README |
| TC-CMN-ARC-023 | README vs matrix | README "A module depends only on firebreak-common" | Compare with §3.2 | §3.2 is authoritative; tests use `ALLOWED_DEPS` (Gap G-02) | Architecture | §3.2, README |

### 2.12 Event conventions and event catalog (CNV)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-CNV-001 | Every module's events implement `DomainEvent` | `ALL_MAIN_CLASSES` | ArchUnit: classes in `..api.events..` should implement `DomainEvent` | Rule passes | Architecture | §3.3, §8 AC4 |
| TC-CMN-CNV-002 | Events are records | `ALL_MAIN_CLASSES` | ArchUnit: classes implementing `DomainEvent` (outside common/tests) should be records | Rule passes | Architecture | §3.3 |
| TC-CMN-CNV-003 | Events live in `api.events` | `ALL_MAIN_CLASSES` | ArchUnit: classes implementing `DomainEvent` outside common reside in `com.firebreak.<area>.api.events` | Rule passes | Architecture | §3.3 |
| TC-CMN-CNV-004 | Incident-scoped events implement `IncidentEvent` | `ALL_MAIN_CLASSES` | ArchUnit: event records with an `IncidentId` component implement `IncidentEvent`, except `SeatlessParticipationRecorded` | Rule passes | Architecture | §3.3, §8 AC4, K3 |
| TC-CMN-CNV-005 | Exception list is exactly one entry | Rule configuration | Read the exception list used by CNV-004 | Equals {`SeatlessParticipationRecorded`} | Architecture | §8 AC4, K3 |
| TC-CMN-CNV-006 | Catalog conformance | `EVENT_CATALOG`, all modules on classpath | For each row: class exists in `com.firebreak.<owner>.api.events` with that exact name; `IncidentEvent` matches the "IncidentEvent?" column | All rows conform (rows for not-yet-built phases reported as pending) | Architecture | §3.8 |
| TC-CMN-CNV-007 | Events carry ids, not aggregates | `ALL_MAIN_CLASSES` | ArchUnit: event record components do not reference `..internal..` types or `@Entity` classes | Rule passes | Architecture | §3.3 |
| TC-CMN-CNV-008 | Listeners use `@ApplicationModuleListener` | `ALL_MAIN_CLASSES` | ArchUnit: methods with a single `DomainEvent`-typed parameter annotated as listeners use `@ApplicationModuleListener` | Rule passes | Architecture | §3.3 |
| TC-CMN-CNV-009 | No deletion events | `ALL_MAIN_CLASSES` | Search `..api.events..` for `OrganisationDeleted`, `IncidentDeleted` | None exist | Architecture | §3.8 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-CNV-010 | Non-record event self-test | `ARCH_FIXTURES`: `class FooHappened implements DomainEvent` in `api.events` | Run CNV-002 | Fails | Architecture | §3.3 |
| TC-CMN-CNV-011 | Misplaced event self-test | `ARCH_FIXTURES`: event record in `..internal..` | Run CNV-003 | Fails | Architecture | §3.3 |
| TC-CMN-CNV-012 | Missing `IncidentEvent` self-test | `ARCH_FIXTURES`: record with `IncidentId incidentId` implementing only `DomainEvent` | Run CNV-004 | Fails naming the record | Architecture | §8 AC4 |
| TC-CMN-CNV-013 | Non-event in `api.events` self-test | `ARCH_FIXTURES`: plain DTO record in `api.events` | Run CNV-001 | Fails | Architecture | §8 AC4 |
| TC-CMN-CNV-014 | Aggregate in event self-test | `ARCH_FIXTURES`: event with an internal entity component | Run CNV-007 | Fails | Architecture | §3.3 |
| TC-CMN-CNV-015 | `SeatlessParticipationRecorded` turning into `IncidentEvent` is caught | `ARCH_FIXTURES` copy that implements `IncidentEvent` | Run IEV-011 / CNV-006 check | Fails (K3 says it must not) | Architecture | K3 |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-CNV-016 | Nullable `incidentId` (`ComponentStateChanged`) | statuspage event with nullable `IncidentId`, not `IncidentEvent` per §3.8 | Run CNV-004 | Ambiguous: fails under AC4 (single exception) but §3.8 says "no"; resolution per Gap G-15 | Architecture | §3.8, §8 AC4 |
| TC-CMN-CNV-017 | `Optional<IncidentId>` / `List<IncidentId>` components | `ARCH_FIXTURES` records | Run CNV-004 | Assumption: only a direct `IncidentId` component makes an event incident-scoped (Gap G-15) | Architecture | §8 AC4 |
| TC-CMN-CNV-018 | Incident events owned outside `incident` | e.g. `StatusUpdatePublished` (comms) | Run CNV-004 | Passes; rule depends on scope, not owner | Architecture | §3.3 |
| TC-CMN-CNV-019 | Past-tense naming | Catalog names `PirDueSoon`, `PirOverdue`, `UpdateOverdue` | Naming check | Checked against `EVENT_CATALOG` exact names, not a past-tense regex (Gap G-16) | Architecture | §3.3, §3.8 |
| TC-CMN-CNV-020 | Every state change publishes `AuditEvent` | Per-module obligation | Traced to each module's `test.md` | Not asserted in common; listed for traceability | Integration | §3.3, NFR-07 |

### 2.13 SPI placement and catalog (SPI)

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-SPI-001 | SPIs are interfaces in `api.spi` | §3.9 table, all modules | For each SPI row: type exists as an interface in `com.firebreak.<declarer>.api.spi` | All present (later-phase rows pending) | Architecture | §3.4, §3.9 |
| TC-CMN-SPI-002 | SPI implementations live in the listed implementer | `ALL_MAIN_CLASSES` | For each SPI, find implementations | Each in the module(s) named in §3.9 (`integrations`, `pir`, `timeline`, `incident`, or `app` where allowed) | Architecture | §3.9 |
| TC-CMN-SPI-003 | Implementer may depend on declarer | `ALLOWED_DEPS`, §3.9 | For each row, check declarer ∈ `ALLOWED_DEPS[implementer]` | True for every row (e.g. pir→context, timeline→context, incident→admin) | Architecture | §3.9, §3.2 |
| TC-CMN-SPI-004 | Modules declaring no SPIs | `ALL_MAIN_CLASSES` | Look for `..api.spi..` in incident, timeline, reporting, integrations | None | Architecture | §3.9 |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-SPI-005 | Implementation in wrong module self-test | `ARCH_FIXTURES`: `OnCallProvider` implemented in `comms` | Run SPI-002 | Fails | Architecture | §3.9 |
| TC-CMN-SPI-006 | SPI declared outside `api.spi` self-test | `ARCH_FIXTURES`: interface implemented by integrations placed in `people.api` root | Run SPI-001 | Fails | Architecture | §3.4 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-SPI-007 | "integrations (or app infrastructure)" rows | `StaticSiteStore`, `SiteHosting`, `SignupQueue` | Run SPI-002 | Implementation in either `integrations` or `app` accepted | Architecture | §3.9 |
| TC-CMN-SPI-008 | Later-phase SPI with no implementation | e.g. `SummaryGenerator` | Start app context | Behaviour unspecified (Gap G-17); test records outcome only | Integration | §3.9 |

---

## 3. Contract/serialization tests

All use `MAPPER`. Ids are parameterized over `ID_TYPES`.

### 3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-SER-001 | Id serializes to plain UUID string | — | `writeValueAsString(new T(UUID_A))` | `"3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10"` (string, not object) | Contract | §8 AC3 |
| TC-CMN-SER-002 | Id as a field serializes to plain string | Wrapper `{orgId: OrgId}` | Serialize | `{"orgId":"3f2a1c4e-…"}` | Contract | §8 AC3, §3.6 |
| TC-CMN-SER-003 | Id deserializes from plain string | — | `readValue("\"3f2a1c4e-…\"", T.class)` | `new T(UUID_A)` | Contract | §8 AC3 |
| TC-CMN-SER-004 | Id round trip | — | serialize → deserialize | Equal to original | Contract | §8 AC3 |
| TC-CMN-SER-005 | Event envelope JSON | `FIXED_CLOCK`, `TestDomainEvent` | Serialize | Keys `eventId`, `orgId`, `occurredAt` (camelCase); `eventId`/`orgId` plain UUID strings; `occurredAt` ISO-8601 UTC ending in `Z` | Contract | §2, §3.6 |
| TC-CMN-SER-006 | `IncidentEvent` round trip | `TestIncidentEvent` with each `Actor` variant | serialize → deserialize | Equal to original; `incidentId` plain string | Contract | §2 |
| TC-CMN-SER-007 | `Actor` polymorphic round trip | — | Serialize `UserActor`, `SystemActor`, `IntegrationActor` as `Actor` | Each deserializes to the same subtype and value; Assumption: a type discriminator is present (Gap G-05) | Contract | §2 |
| TC-CMN-SER-008 | `AuditEvent` round trip | All fields set, `action=UPDATED` | serialize → deserialize | Equal; `action` serialized as `"UPDATED"`; `before`/`after` preserved | Contract | §2, NFR-07 |
| TC-CMN-SER-009 | `ApiError` JSON shape | `new ApiError("NOT_FOUND","Incident not found",List.of("incidentId"),"4bf9…")` | Serialize | Exactly keys `code`, `message`, `details` (array), `traceId` | Contract | §2, §3.6 |
| TC-CMN-SER-010 | `ApiError` empty details | `details = []` | Serialize | `"details":[]` (not omitted, not null) | Contract | §2 |
| TC-CMN-SER-011 | TypeScript mirror matches | `@firebreak/shared` types for ids, `ApiError`, event envelope | Type-check golden JSON produced by SER-001/005/009 against the TS types (`tsc --noEmit`) | Compiles; field names and types match | Contract | §6 |
| TC-CMN-SER-012 | Offset timestamp normalised | — | Deserialize event with `occurredAt = "2026-12-03T15:45:30.123+05:30"` | Instant `2026-12-03T10:15:30.123Z`; re-serialized with `Z` | Contract | §3.6 |

### 3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-SER-013 | Malformed UUID string | — | `"not-a-uuid"`, `"123"`, `"3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a1Z"` | Deserialization error (app maps to 400 `ApiError`) | Contract | §8 AC3 |
| TC-CMN-SER-014 | JSON `null` for id | — | `readValue("null", T.class)` and `{"orgId":null}` into a required field | Rejected; no id wrapping `null` created | Contract | §8 AC3 |
| TC-CMN-SER-015 | Empty and blank strings | — | `""`, `"   "` | Deserialization error | Contract | §8 AC3 |
| TC-CMN-SER-016 | Wrong JSON type | — | `123`, `true`, `[]`, `["3f2a…"]` | Deserialization error | Contract | §8 AC3 |
| TC-CMN-SER-017 | Object form not accepted | — | `{"value":"3f2a…"}` | Assumption: rejected; only plain string is the contract | Contract | §8 AC3 |
| TC-CMN-SER-018 | Unknown `Actor` discriminator | — | Actor JSON with unknown type (e.g. `"ROBOT"`) | Deserialization error | Contract | §2 |
| TC-CMN-SER-019 | Invalid `AuditEvent.action` | — | `"ARCHIVED"`, `"created"`, `""` | Deserialization error (Assumption: case-sensitive) | Contract | §2 |
| TC-CMN-SER-020 | Missing envelope fields | — | Event JSON without `eventId`, without `orgId`, without `occurredAt` (each separately) | Assumption: deserialization error (fields are required) | Contract | §2 |
| TC-CMN-SER-021 | Zone-less timestamp | — | `occurredAt = "2026-12-03T10:15:30"` | Assumption: rejected (ISO-8601 UTC required) | Contract | §3.6 |
| TC-CMN-SER-022 | Non-ISO timestamp | — | `occurredAt = 1764756930123` (epoch millis), `"03/12/2026"` | Assumption: rejected | Contract | §3.6 |

### 3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-SER-023 | Uppercase UUID input | — | `"3F2A1C4E-…"` | Accepted; re-serialized lowercase | Contract | §8 AC3 |
| TC-CMN-SER-024 | Whitespace around UUID | — | `" 3f2a1c4e-… "` | Assumption: rejected (no trimming) | Contract | §8 AC3 |
| TC-CMN-SER-025 | Non-canonical short UUID form | — | `"1-1-1-1-1"` (accepted by `UUID.fromString`) | Assumption: rejected; only canonical 36-char form accepted (Gap G-03) | Contract | §8 AC3 |
| TC-CMN-SER-026 | Instant extremes and precision | — | `occurredAt` = `Instant.EPOCH`, `9999-12-31T23:59:59.999999999Z`, `…30.123456789Z` | Round trip exact; Assumption: nanoseconds preserved (Gap G-18) | Contract | §3.6 |
| TC-CMN-SER-027 | Unknown fields in event JSON | — | Valid event JSON plus `"extra":1` | Assumption: ignored (tolerant reader) so newer producers do not break older consumers (Gap G-19) | Contract | §9 |
| TC-CMN-SER-028 | Older event version missing a newer optional field | — | JSON lacking a field added later | Assumption: deserializes with default/null; no versioning field defined (Gap G-19) | Contract | §9 |
| TC-CMN-SER-029 | `ApiError` long and special-character message | — | 100,000-char message with quotes, newlines, `</script>`, emoji, RTL | Valid JSON, correctly escaped; round trip equal | Contract | §2 |
| TC-CMN-SER-030 | `AuditEvent` payload fidelity | — | `before`/`after` with nested objects, unicode, `9223372036854775807`, `0.1`, 1 MB size | Round trip preserves values exactly (no float/long precision loss) | Contract | NFR-07 |
| TC-CMN-SER-031 | Id as map key | `Map<OrgId,String>` | Serialize and deserialize | Assumption: keys are plain UUID strings; round trip equal | Contract | §8 AC3 |
| TC-CMN-SER-032 | Nil and max UUID | — | `UUID_NIL`, `UUID_MAX` | Round trip exact (subject to Gap G-04) | Contract | §8 AC3 |
| TC-CMN-SER-033 | `timelineVisible` not serialized | `TestIncidentEvent` | Serialize | Assumption: no `timelineVisible` key (it is behaviour, not data) | Contract | §2 |
| TC-CMN-SER-034 | Cross-type deserialization is not detected by JSON | — | Serialize `UserId(UUID_A)`, deserialize as `OrgId` | Produces `OrgId(UUID_A)` (plain string carries no type); type safety relies on field typing — documented, not a defect | Contract | §8 AC3 |

---

## 4. Non-functional tests

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CMN-NFR-001 | Immutability of all common records | `ALL_MAIN_CLASSES` | ArchUnit/reflection: every class in common has only final fields, no setters; collection components copied with `List.copyOf` or equivalent | Rule passes | Architecture | NFR-07, §3.3 |
| TC-CMN-NFR-002 | Thread-safe sharing of events | 32 threads | Concurrently read accessors, `equals`, `hashCode`, serialize the same `AuditEvent` and `TestIncidentEvent` 10,000 times | No exception; identical outputs (events are consumed async after commit) | Unit | §3.3 |
| TC-CMN-NFR-003 | `eventId` uniqueness at scale | 16 threads | Generate 1,000,000 events | No duplicate `eventId` | Unit | §2 |
| TC-CMN-NFR-004 | Full build enforces rules | CI pipeline | Run `mvnw verify` with a planted violation on a branch | Build fails at `ModuleStructureTest` | Architecture | README, §8 AC2 |
| TC-CMN-NFR-005 | No secrets in error bodies | See EXC-012/013 | Scan response bodies for stack frames, class names, `password`, `token`, `secret` | None found | Integration | NFR-06 |
| TC-CMN-NFR-006 | Common unit tests need no Spring context | `firebreak-common/src/test` | Run unit tests | Pass without starting an application context | Unit | §1, §7 |

---

## 5. Acceptance criteria traceability

| # | Acceptance criterion (spec §8) | Test IDs |
|---|-------------------------------|----------|
| AC1 | No class in common references a product-area concept (incident state, severity, role, …). | TC-CMN-KRN-009, TC-CMN-KRN-010, TC-CMN-KRN-011, TC-CMN-KRN-012, TC-CMN-KRN-014 |
| AC2 | `ModuleStructureTest` passes with common as an `OPEN` module. | TC-CMN-KRN-007, TC-CMN-KRN-017, TC-CMN-ARC-001, TC-CMN-ARC-002, TC-CMN-ARC-010, TC-CMN-NFR-004 |
| AC3 | All shared ids reject `null` and serialise to/from a plain UUID string in JSON. | TC-CMN-ID-008, TC-CMN-ID-009, TC-CMN-ID-010, TC-CMN-SER-001, TC-CMN-SER-002, TC-CMN-SER-003, TC-CMN-SER-004, TC-CMN-SER-013, TC-CMN-SER-014, TC-CMN-SER-015, TC-CMN-SER-016, TC-CMN-SER-017, TC-CMN-SER-023 |
| AC4 | Every module's events implement `DomainEvent`, and every incident-scoped event implements `IncidentEvent` (ArchUnit rule in `ModuleStructureTest`); one listed exception: `SeatlessParticipationRecorded` (K3). | TC-CMN-CNV-001, TC-CMN-CNV-004, TC-CMN-CNV-005, TC-CMN-CNV-012, TC-CMN-CNV-013, TC-CMN-CNV-015, TC-CMN-CNV-016, TC-CMN-IEV-011 |
| AC5 | `IncidentEvent.timelineVisible()` returns `true` unless overridden; PIR editing events and `UpdateReminderSent` return `false` (G2, E5). | TC-CMN-IEV-002, TC-CMN-IEV-003, TC-CMN-IEV-006, TC-CMN-IEV-007, TC-CMN-IEV-008, TC-CMN-IEV-012 |
| AC6 | `RequestContext` has no implementation in common or `admin`; its only implementation is in `app` (K2). | TC-CMN-CTX-003, TC-CMN-CTX-006, TC-CMN-CTX-007, TC-CMN-CTX-008, TC-CMN-CTX-009, TC-CMN-CTX-010 |

All 6 acceptance criteria are covered.

---

## 6. Requirement traceability

| Requirement / decision | How common supports it | Test IDs |
|------------------------|------------------------|----------|
| FR-DOC-01 (timeline with timestamp and actor) | `IncidentEvent` + `Actor` | TC-CMN-IEV-001, TC-CMN-IEV-005, TC-CMN-IEV-010, TC-CMN-ACT-001..006, TC-CMN-CNV-004 |
| NFR-07 (immutable audit: who, what, when, before/after) | `AuditEvent` shape and immutability | TC-CMN-AUD-001..021, TC-CMN-SER-008, TC-CMN-SER-030, TC-CMN-NFR-001 |
| NFR-08 (API-level access, tenant) | `RequestContext` carries tenant and actor | TC-CMN-CTX-001..013, TC-CMN-EXC-018 |
| NFR-06 (security, OWASP) | `ApiError` leaks no internals | TC-CMN-EXC-012, TC-CMN-EXC-013, TC-CMN-EXC-016, TC-CMN-NFR-005 |
| FR-DEC-07 (restricted incidents) | Forbidden mapping does not reveal data | TC-CMN-EXC-018 |
| Decision K2 | `RequestContext` interface in common, impl in app | TC-CMN-CTX-003, TC-CMN-CTX-006..010 |
| Decision K3 | `SeatlessParticipationRecorded` not an `IncidentEvent` | TC-CMN-IEV-011, TC-CMN-CNV-005, TC-CMN-CNV-015 |
| Decision G2 | PIR editing events hidden | TC-CMN-IEV-003, TC-CMN-IEV-006, TC-CMN-IEV-008 |
| Decision E5 | `UpdateReminderSent` hidden | TC-CMN-IEV-007, TC-CMN-IEV-008 |
| Decision B4 | Actor and audit carry ids only | TC-CMN-ACT-014 |
| Spec §3.2 dependency matrix | Maven and bytecode rules | TC-CMN-ARC-004..023 |
| Spec §3.3 / §3.8 event conventions and catalog | ArchUnit rules and catalog conformance | TC-CMN-CNV-001..020 |
| Spec §3.4 / §3.9 SPI | SPI placement rules | TC-CMN-SPI-001..008 |
| Spec §3.6 REST conventions | camelCase, ISO-8601 UTC, `ApiError` | TC-CMN-SER-005, TC-CMN-SER-012, TC-CMN-SER-021, TC-CMN-EXC-014 |

---

## 7. Gaps, ambiguities and assumptions

| # | Gap / ambiguity | Impact on tests | Proposed resolution |
|---|-----------------|-----------------|---------------------|
| G-01 | Package layout of common is not specified. README says a module's root package holds only `package-info.java` with classes in `api`/`internal`, but `DomainEvent` already sits in `com.firebreak.common` and `ModuleStructureTest.AREAS` excludes common. | KRN-017 assumes common's root is exempt. | State in spec that common (OPEN) keeps its types in `com.firebreak.common` (or name the subpackages). |
| G-02 | README says "A module depends only on `firebreak-common`", which contradicts the §3.2 matrix. | ARC tests use §3.2 as authoritative. | Update README to point to §3.2. |
| G-03 | No factory/parse method or component name is specified for ids; `UUID.fromString` accepts non-canonical forms such as `1-1-1-1-1`. | ID-009/010 and SER-024/025 marked Assumption. | Specify `of(String)` (if any), canonical-form-only parsing, and the component name. |
| G-04 | Nil UUID acceptance is not specified. | ID-015, SER-032 assume accepted. | Decide whether `00000000-…` is rejected. |
| G-05 | `Actor` validation (null/blank/whitespace/case for `component` and `source`) and its JSON form (discriminator name and values) are not specified. | ACT-007..013 and SER-007/018 marked Assumption. | Define validation and a JSON discriminator, and mirror it in `@firebreak/shared`. |
| G-06 | `AuditEvent` implements `DomainEvent` but its field list omits `eventId`. Who generates `eventId` for any event (publisher via `UUID.randomUUID()`, an injected generator) is not stated; null validation of envelope fields is not stated. | AUD-007, EVT-007..009 marked Assumption. | Add `eventId` to `AuditEvent`'s fields and specify generation and non-null validation. |
| G-07 | `AuditEvent` field types are open: `before`/`after` "(JSON)" (String vs tree type), nullability for CREATED/DELETED, `entityType`/`entityId` types, the action enum's name, and B4 pseudonymisation responsibility. | AUD-004/005/012/013/016..018/021 marked Assumption. | Specify types, nullability per action, and that pseudonymisation is the publisher's/admin's job. |
| G-08 | `RequestContext` method names, behaviour without an authenticated request (async listeners, schedulers), and which `Actor` an API-key caller gets are not defined. | CTX-012/013 marked Assumption. | Define accessor names, fail-fast behaviour, and API-key actor mapping. |
| G-09 | §3.8 marks `ResponderFatigueThresholdReached` ("not on timeline"), `RecentChangesRefreshed`, `CatchUpSummaryGenerated`, `StatusUpdateDeliveryFailed`, `UpdateCadenceChanged` as `IncidentEvent`s without timeline consumers, yet §3.3 lists only PIR editing events and `UpdateReminderSent` as `timelineVisible() == false`. | IEV-008/015 follow §3.3 literally. | Either add them to the `false` list or confirm they appear on the timeline. |
| G-10 | Timeline's own events are `IncidentEvent`s and "timeline ignores its own events", but §3.3 says timeline keeps no ignore list. | IEV-016 cannot assert a single expected outcome. | Make them return `timelineVisible() == false` or state the mechanism. |
| G-11 | HTTP status per exception is not stated ("mapped to HTTP by `firebreak-app`"); checked vs unchecked base and constructors are not stated. | EXC-002/005..008 assume 404/403/409/400 and `RuntimeException`. | Add a mapping table (incl. 400 vs 422 and the 500 fallback). |
| G-12 | `ApiError` details: element type of `details[]`, null handling, `code` vocabulary, `traceId` source and nullability, message length limits/truncation, null message default. | ERR-005..013, EXC-015/017 marked Assumption. | Specify each field's type, nullability and source. |
| G-13 | For a restricted incident, whether `ForbiddenException` yields 403 or 404 (to hide existence) is not specified. | EXC-018 open. | Decide in incident spec / app mapping. |
| G-14 | Whether the §3.2 matrix applies to test-scope Maven dependencies is not stated. | ARC-021 marked Assumption. | State scope applicability. |
| G-15 | "Incident-scoped" is not defined for the AC4 ArchUnit rule. `ComponentStateChanged` has a nullable `incidentId` and is "no" in §3.8, but AC4 allows only one exception (K3). Optional/collection id components are unaddressed. | CNV-016/017 ambiguous. | Define incident-scoped (e.g. non-null `IncidentId` component) and add `ComponentStateChanged` to the exception list or explain why it is excluded. |
| G-16 | §3.3 requires past-tense names, but catalog names `PirDueSoon`, `PirOverdue`, `UpdateOverdue`, `SeatThresholdReached`-style names vary. | CNV-019 checks exact catalog names instead of a regex. | Relax the rule or rename. |
| G-17 | Startup behaviour when a declared SPI has no implementation (later-phase SPIs) is not specified. | SPI-008 records outcome only. | Specify optional injection or no-op defaults. |
| G-18 | `Instant` precision for events/audit (nanos vs micros once persisted in PostgreSQL) is not specified. | SER-026 assumes nanos preserved in JSON. | State the precision contract. |
| G-19 | Event schema evolution (unknown fields, missing fields, version marker) is not specified; §9 only assumes records may become message schemas. | SER-027/028 marked Assumption. | Specify tolerant-reader policy and versioning approach. |
| G-20 | §7 limits common to JDK and `spring-modulith` annotations, so JSON annotations (`@JsonValue`/`@JsonCreator`) cannot be used on ids; where the plain-UUID serializers live (app mapper module) is not stated. | SER tests run with `MAPPER` from `firebreak-app`. | State that serializers are registered in `firebreak-app`, or allow `jackson-annotations` in common. |
| G-21 | Entity ownership (§3.1, "only the owner writes it") cannot be tested until persistence exists. | No test. | Add an ArchUnit rule on repositories when PostgreSQL arrives. |
| G-22 | The "three modules" admission rule (§2) has no enforcement mechanism. | KRN-016 report-only. | Decide whether to enforce in CI or keep as review guidance. |
| G-23 | Thread-safety is not specified for any common type. | ID-018, NFR-002 assume immutable records are safe to share. | Confirm immutability as a stated invariant. |
