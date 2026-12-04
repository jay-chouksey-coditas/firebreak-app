# firebreak-timeline Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the incident timeline (automatic, pinned and manual entries; edit/annotate/retract; key timestamps with TTA/TTM/TTR) behind `com.firebreak.timeline.api`, per FR-DOC-01..04.

**Architecture:** One Spring Modulith module. A single generic `@ApplicationModuleListener` on `IncidentEvent` turns events into `TimelineEntry` rows through internal `EntryMapper` beans (unknown events fall to `OTHER`). Commands go through `TimelineService`, reads through `TimelineQueries` / `KeyTimestampQueries`. Everything outside `common` is reached through narrow internal ports, so the module compiles and is testable while the other modules are still empty scaffolds.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0 (event publication registry, `Scenario` tests), Spring JDBC (`JdbcClient`) + Flyway + PostgreSQL, Testcontainers, JUnit 5, ArchUnit, Micrometer.

**Spec:** `backend/firebreak-timeline/specs.md` (module spec), `backend/firebreak-timeline/test.md` (test IDs `TC-TL-*`), `requirement.md` §5.6, `docs/open-questions.md` (C3, C7, E5, G1, G2, K3, L1). Scaffold: `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`.

## Global Constraints

- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0; package root `com.firebreak.timeline`.
- Public surface only in `com.firebreak.timeline.api` (and `api.events`); everything else in `com.firebreak.timeline.internal.*`. No `api.spi` package (spec §4). Never import another module's `internal`.
- Feature modules depend on `firebreak-common` only for now (scaffold rule). Spec §9 lists admin, incident, people, context, comms, statuspage, actions; add each Maven dependency only when that module's `api` exists, never `catalog` or `integrations` (AC20).
- Time: inject `java.time.Clock`; never `Instant.now()` (CON-014). All instants UTC ISO-8601 `Z`; durations ISO-8601.
- Limits: `title` <= 200, `body` <= 10,000, `payload` <= 16 KB, annotation text <= 2,000, `UPDATE.excerpt` <= 500, push payload <= 4 KB.
- Invariants T1..T8 (spec §3.1); manual `occurredAt` <= now + 1 min; `backdated` = MANUAL and `occurredAt < recordedAt - 60 s` (strict).
- Every timeline-published event returns `timelineVisible() = false`. Every create/edit/annotate/retract/key-timestamp change publishes exactly one `AuditEvent` (`entityType` `"TimelineEntry"` or `"KeyTimestamps"`).
- Restricted incidents: non-members get `404`, identical to a missing incident.
- Dedupe key = upstream `eventId()`; pins `source:channel:messageId`; unique per incident (T7).
- Test IDs: `TC-TL-<AREA>-NNN` from `test.md`. Fixed `Clock` `T0 = 2026-12-03T10:00:00Z`.

## Review Focus

1. Out-of-order and redelivered events (`PageAcknowledged` before `IncidentDeclared`, same `eventId` twice, concurrent lifecycle + ack): final key timestamps must match `incident.api` and no lost update (KTS-040, KTS-047; Task 7).
2. Evidence redaction must not survive in `OTHER.raw`, `/history` or the CREATED audit `after` JSON (GAP-01, GAP-02, RED-022, RED-025; Task 10).
3. Oversized or unserialisable input (40,000-char pin text, 50 KB event field, 400-char alert title, non-serialisable event): entry still stored, truncated with a marker, never an endless redelivery loop (MOD-013, PIN-026, UNK-021, UNK-025; Tasks 3 and 4).
4. Malformed REST input (bad cursor, `limit=0`, `from > to`, missing `If-Match`, blank title, null bytes) returns 4xx `ApiError`, never 500 (QRY-021..027, MAN-022, MAN-051, EDIT-019; Task 9).
5. Cursor paging stability with tied `occurredAt` and back-dated inserts during paging (QRY-030, QRY-031, QRY-034; Task 3).

---

## Current status

Scaffold plan (`docs/superpowers/plans/2026-12-03-module-scaffold.md`) is implemented; `git log` shows only the scaffold and spec/test commits.

| Exists | Missing |
|--------|---------|
| [x] `firebreak-timeline/pom.xml` (depends on `firebreak-common`, `spring-modulith-api`) | Everything functional: no domain, API, listener, REST, DB |
| [x] `com.firebreak.timeline` `@ApplicationModule` + `api` `@NamedInterface` + empty `internal` `package-info.java` | Test sources (module has no `src/test`); test deps (JUnit via Boot test, Testcontainers, ArchUnit) |
| [x] Module registered in `backend/pom.xml` and `firebreak-app` | Flyway / JDBC / PostgreSQL wiring (scaffold deferred the DB; no schema anywhere) |
| [x] `firebreak-app` `ModuleStructureTest` (Modulith verify) and `HealthEndpointTest` | `common` types the spec relies on: only `DomainEvent { Instant occurredAt(); }` exists. No `IncidentEvent`, `Actor`, `AuditEvent`, ids, `RequestContext`, `Clock` bean, `ApiError` |
| | All other feature modules are empty scaffolds: no upstream event classes, no `IncidentAccess`, `admin.api`, `ParticipantService`, `actions.api` |

Consequences for this plan:
- Task 1 adds the missing `common` types (coordinate with the `common` owner; shapes copied from `firebreak-common/specs.md` §2/§3.3).
- Upstream collaborators are reached through internal ports (`internal.port.*`) with stub adapters in tests; real adapters land in Task 11 when the owning `api` exists.
- Upstream event mappers (Task 11) cannot compile until owners publish their events; Tasks 2-10 use test-defined events.

## File Structure (module root `backend/firebreak-timeline/src/main/java/com/firebreak/timeline/`)

- `api/` : `TimelineService`, `TimelineQueries`, `KeyTimestampQueries`, ids, enums, views, commands, filter/page types.
- `api/events/` : the five published event records.
- `internal/domain/` : `TimelineEntry`, `Annotation`, `KeyTimestamps`, ordering, validation.
- `internal/persistence/` : repositories (`JdbcClient`), cursor codec; Flyway SQL in `src/main/resources/db/migration/timeline/`.
- `internal/record/` : `TimelineRecorder` (listener), `EntryMapper`, `UnknownEventMapper`, `mappers/*`.
- `internal/command/`, `internal/query/`, `internal/keytimestamps/`, `internal/web/`, `internal/port/`.
- Tests mirror these under `src/test/java/com/firebreak/timeline/`.

---

### Task 1: Prerequisites - common types and module build wiring

**Files:**
- Create (in `backend/firebreak-common/src/main/java/com/firebreak/common/`): `OrgId`, `IncidentId`, `UserId` (UUID records), `Actor` (sealed: `UserActor(UserId)`, `SystemActor(String component)`, `IntegrationActor(String source)`), `IncidentEvent`, `AuditEvent`, `RequestContext`, `ApiError`.
- Modify: `DomainEvent.java` (add `UUID eventId()`, common spec Q3); `backend/firebreak-timeline/pom.xml` (add `spring-boot-starter-jdbc`, `flyway-core`, `flyway-database-postgresql`, `postgresql`, `spring-modulith-starter-jdbc`, `micrometer-core`, and test: `spring-boot-starter-test`, `spring-modulith-starter-test`, `testcontainers-postgresql`, `archunit-junit5`); add the same Boot/JDBC deps only where needed in `firebreak-app` (datasource config).
- Test: `backend/firebreak-timeline/src/test/java/com/firebreak/timeline/PostgresIntegrationTest.java` (base class with a Testcontainers PostgreSQL), `FixedClockConfig` (mutable `Clock` at `T0`).

**Interfaces:**
- Produces: `IncidentEvent extends DomainEvent { IncidentId incidentId(); OrgId orgId(); Actor actor(); default boolean timelineVisible() { return true; } }`; `AuditEvent(OrgId orgId, Actor actor, String entityType, String entityId, Action action, String beforeJson, String afterJson, Instant occurredAt)`; `RequestContext { OrgId orgId(); Actor actor(); }`; a `java.time.Clock` bean in `firebreak-app`.

- [ ] **Step 1: Write failing test** `CommonContractsTest` in common: `IncidentEvent.timelineVisible()` defaults to `true` for an anonymous implementation; `Actor` is sealed with exactly the three permitted subtypes (reflection `isSealed()` and `getPermittedSubclasses().length == 3`).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-common test` - expect compile FAIL (types missing).
- [ ] **Step 3: Add the common types** above, exactly per `firebreak-common/specs.md` §2/§3.3; `eventId()` has no default.
- [ ] **Step 4: Add timeline deps and test base classes**; add `src/test/resources/application.properties` enabling Flyway location `classpath:db/migration/timeline`.
- [ ] **Step 5: Run** `backend\mvnw.cmd -pl firebreak-common,firebreak-timeline -am verify` and `backend\mvnw.cmd -pl firebreak-app -am verify` (Modulith verify + health still pass). Expect PASS.
- [ ] **Step 6: Commit** `feat(common): add incident-event contracts needed by timeline`.

---

### Task 2: Domain model, enums and invariants (pure unit)

Traces: spec §3.1, T1-T8; TC-TL-MOD-001/004/006/010/012/013/020/026, MAN-004/005/021/040, AUTO-043.

**Files:**
- Create: `api/TimelineEntryId`, `api/TimelineEntryType` (`STATE_CHANGE, SEVERITY_CHANGE, ROLE_CHANGE, PAGE, UPDATE, ACTION, NOTE, EVIDENCE, ALERT, PINNED_MESSAGE, OTHER`), `api/Origin` (`AUTOMATIC, MANUAL, PINNED`), `api/TimelineEntryView`, `api/AnnotationView`; `internal/domain/TimelineEntry`, `Annotation`, `EntryOrder` (comparator), `EntryLimits`, `Truncator`.
- Test: `internal/domain/TimelineEntryTest`, `EntryOrderTest`.

**Interfaces:**
- Produces: `TimelineEntry.manual(OrgId, IncidentId, Actor, String title, String body, Instant occurredAt, Clock) -> TimelineEntry` (type `NOTE`, origin `MANUAL`, computes `backdated`, throws `ValidationException` if `occurredAt > now + 1 min`); `TimelineEntry.automatic(...)`; `entry.edit(EditEntry, Actor, Clock)` returning changed field names; `entry.retract(Actor, String reason, Clock)` (throws `ConflictException` for AUTOMATIC); `Truncator.title(String)` / `.body(String)` / `.payload(String)` (truncate with `"..."` or a `{"truncated":true}` marker); `EntryOrder.COMPARATOR` = `occurredAt` ASC then `sequence` ASC.

- [ ] **Step 1: Write failing tests** with fixed clock `T0`:
  - `manualEntryAtNowPlusOneMinuteIsAccepted` / `...At61SecondsRejected` (MAN-005, MAN-021).
  - `backdatedIsStrictlyLessThanMinus60s`: 09:59:00 -> false, 09:58:59 -> true (MAN-040); automatic late entry is never backdated (AUTO-043).
  - `manualEntryIsAlwaysNote` (T8); `retractAutomaticThrowsConflict` (T5); `editOccurredAtOfAutomaticOrPinnedThrowsValidation` (T3); `editNeverChangesImmutableFields` (T2, MOD-007).
  - `truncatesTitleTo200AndBodyTo10000` and `payloadOver16KbIsTruncatedWithMarker` (MOD-013).
  - `orderIsOccurredAtThenSequence` for three entries at identical `occurredAt` (MOD-020).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am test -Dtest=TimelineEntryTest,EntryOrderTest` - expect FAIL (classes missing).
- [ ] **Step 3: Implement the domain classes** above. `ValidationException`/`ConflictException`/`NotFoundException`/`ForbiddenException` live in `common` (add if missing, mapping owned by `app`). Hand-created typed entries are rejected at the command layer (Task 6), not here.
- [ ] **Step 4: Run** the same command - expect PASS.
- [ ] **Step 5: Commit** `feat(timeline): domain model and invariants`.

---

### Task 3: Persistence, sequence assignment and cursor paging

Traces: spec §3.1 (sequence, dedupe), §7 cursor, §10 index; TC-TL-MOD-002/003/005/011/023/024/025, QRY-030/031/034, NFR-005.

**Files:**
- Create: `src/main/resources/db/migration/timeline/V100__timeline.sql` (tables `timeline_entry`, `timeline_annotation`, `timeline_entry_action`, `key_timestamps`; unique `(incident_id, dedupe_key)`; unique `(incident_id, sequence)`; index `(incident_id, occurred_at, sequence)`; `version bigint`; `timestamptz` columns); `internal/persistence/TimelineEntryRepository`, `CursorCodec`, `IncidentSequence` (per-incident counter).
- Test: `internal/persistence/TimelineEntryRepositoryIT` (extends `PostgresIntegrationTest`).

**Interfaces:**
- Produces: `TimelineEntryRepository.insert(TimelineEntry) -> InsertResult { entry, boolean duplicate }` (conflict on dedupe key returns the existing row, no exception); `findPage(IncidentId, TimelineFilter, Cursor, int limit, boolean asc) -> List<TimelineEntry>`; `findById(IncidentId, TimelineEntryId)`; `save(TimelineEntry, long expectedVersion)` (optimistic, throws `ConflictException`); `CursorCodec.encode/decode(occurredAt, sequence)` (opaque base64; `decode` of garbage throws `ValidationException`).
- Sequence rule: assign inside the insert transaction with `UPDATE incident_sequence ... RETURNING` (row lock per incident), not `max()+1`, so 20 parallel inserts stay strictly increasing without deadlock.

- [ ] **Step 1: Write failing ITs:** `sequenceStrictlyIncreasingPerIncident` and `sequenceIsIndependentAcrossIncidents` (MOD-002/003); `twentyParallelInsertsYieldDistinctIncreasingSequences` (MOD-024); `duplicateDedupeKeyReturnsExistingRow` (MOD-011); `microsecondOrderSurvivesRoundTrip` (MOD-023); `cursorPagingWithTenTiedEntriesLimit4ReturnsFourFourTwo` (QRY-034); `pagingWhileInsertingNeverDuplicatesOrSkips` and `backdatedInsertBehindCursorIsNotReturnedByLaterPages` (QRY-030/031); `listQueryUsesIndex` via `EXPLAIN` on the 5,000-entry seed (NFR-005); `tamperedCursorThrowsValidation` (QRY-022).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=TimelineEntryRepositoryIT` (or `-Dtest=` if failsafe is not configured) - expect FAIL.
- [ ] **Step 3: Write the migration and repository.** `payload` is `jsonb`; `retracted*`, `edited*` columns per §3.1; annotations and action links in child tables.
- [ ] **Step 4: Run** the same command - expect PASS.
- [ ] **Step 5: Commit** `feat(timeline): schema, repository and cursor paging`.

---

### Task 4: Published events and audit helper

Traces: spec §5; TC-TL-PUB-001..005/008/010/011/013/020, CON-006/008, NFR-006.

**Files:**
- Create: `api/events/TimelineEntryAdded`, `TimelineEntryEdited`, `TimelineEntryAnnotated`, `TimelineEntryRetracted`, `KeyTimestampsUpdated` (records implementing `IncidentEvent`, `timelineVisible()` false, fields exactly as spec §5); `internal/command/TimelineEvents` (publisher + `AuditEvent` factory using `ApplicationEventPublisher` and `Clock`).
- Test: `api/events/PublishedEventsTest`, `internal/command/TimelineEventsTest`.

**Interfaces:**
- Produces: `TimelineEvents.added(TimelineEntry)`, `.edited(entry, changedFields)`, `.annotated(entry, annotation)`, `.retracted(entry)`, `.audit(entityType, entityId, action, beforeJson, afterJson, actor)`. `TimelineEntryAdded` carries title and ids only (no body), serialised <= 4 KB for a 200-char 4-byte-unicode title (PUB-020).

- [ ] **Step 1: Write failing tests:** each record exposes the exact fields of §5 and `timelineVisible()==false` (PUB-001..005, CON-006); serialised `TimelineEntryAdded` with max title <= 4096 bytes; `auditHasEntityTypeTimelineEntryAndBeforeAfterJson` (CON-008).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am test -Dtest=PublishedEventsTest,TimelineEventsTest` - FAIL.
- [ ] **Step 3: Implement** records and publisher. Events are published inside the caller's transaction, so a rollback publishes nothing (PUB-013).
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(timeline): published events and audit factory`.

---

### Task 5: Generic recorder, `timelineVisible` skip and unknown-event rule

Traces: spec §6.1 (listener), §6.2, §6.3 dedupe; TC-TL-VIS-001..022, UNK-001..025, AUTO-040/041/032/036, MOD-021, NFR-004/011.

**Files:**
- Create: `internal/record/TimelineRecorder` (`@ApplicationModuleListener void on(IncidentEvent)`), `EntryMapper<E extends IncidentEvent>` (`Class<E> eventType(); MappedEntry map(E e)`), `EntryMapperRegistry`, `UnknownEventMapper`, `MappedEntry` (type, title, body?, payload map), `Humanizer` (class name -> sentence), `UnmappedEventMetrics` (Micrometer counter `timeline.unmapped_events{eventType}` + WARN once per class per start).
- Test: `internal/record/TimelineRecorderIT`, `HumanizerTest`, `UnknownEventMapperTest`; test events `TestUnmappedEvent`, `TestHiddenEvent`, `TestMappedEvent` under `src/test/java/.../support`.

**Interfaces:**
- Consumes: `TimelineEntryRepository.insert` (Task 3), `TimelineEvents.added/audit` (Task 4), `EntryMapper` beans.
- Produces: `TimelineRecorder` records exactly one entry per visible event with `origin=AUTOMATIC`, `occurredAt=event.occurredAt()`, `actor=event.actor()`, `sourceEvent=FQCN`, `dedupeKey=eventId`; mapper SPI that Tasks 7 and 11 extend.

- [ ] **Step 1: Write failing tests:**
  - Skip first: `hiddenEventCreatesNoEntryNoCounterNoWarn` (VIS-001), `skipWinsEvenWhenMapperRegistered` (VIS-022), hidden redelivered leaves no dedupe row (VIS-020), 1,000 hidden events cause zero inserts (VIS-021).
  - Timeline's own five events are never recorded and the count is stable (VIS-005, PUB-023); `PirPublished`-like visible event without mapper becomes `OTHER`, no module-name ignore (VIS-010); non-`IncidentEvent` `DomainEvent` never reaches the listener (VIS-012).
  - Unknown rule: `OTHER` entry, title via `Humanizer` ("Participant joined", "Page failed", "Incident resource status changed"), payload `eventType` + `raw`; counter = 3 and exactly one WARN for three deliveries (UNK-001..003); counter not incremented for a mapped event (UNK-012); redelivery of an unmapped event makes one entry and counts once (UNK-020).
  - Robustness (Review Focus 3): 50 KB event field stores payload <= 16 KB with a truncation marker (UNK-021); non-serialisable event stores `raw` as an error marker and still records actor/`occurredAt` (UNK-025).
  - Dedupe: every mapped test event twice with the same `eventId` gives one entry, one `TimelineEntryAdded`, one `AuditEvent(CREATED, before=null)` (AUTO-040); same content with different `eventId` gives two (AUTO-041); event B (10:05) before A (10:01) displays A,B with `sequence(B) < sequence(A)` (MOD-021).
  - Mapper exception rolls the transaction back: no entry, no event, publication stays incomplete, redelivery succeeds (AUTO-032).
  - Non-lifecycle events make zero calls to any port (AUTO-036).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=TimelineRecorderIT -Dtest=HumanizerTest,UnknownEventMapperTest` - FAIL.
- [ ] **Step 3: Implement** the listener, registry (map keyed by concrete event class, resolved once at startup) and unknown mapper. Serialise `raw` with the Boot `JsonMapper`; catch serialisation failure and truncate through `Truncator`.
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(timeline): generic event recorder and unknown-event rule`.

---

### Task 6: `TimelineService` manual entries and `TimelineQueries`

Traces: spec §4, §7 POST/GET; FR-DOC-02, FR-DOC-05; TC-TL-MAN-001..051 (service level), MOD-012, QRY-007/009/010/035, UNK-004/005, RET-020, AC5/AC6.

**Files:**
- Create: `api/TimelineService`, `api/TimelineQueries`, `api/AddManualEntry(String title, String body, Instant occurredAt)`, `api/TimelineFilter`, `api/TimelinePage`, `api/PageRequest`; `internal/command/TimelineServiceImpl` (manual part), `internal/query/TimelineQueriesImpl`.
- Test: `internal/command/ManualEntryIT`, `internal/query/TimelineQueriesIT`.

**Interfaces:**
- Produces: `TimelineEntryView addManualEntry(IncidentId id, AddManualEntry cmd)`; `TimelinePage list(IncidentId, TimelineFilter, PageRequest)`; `List<TimelineEntryView> listAll(IncidentId, TimelineFilter)`; `Optional<TimelineEntryView> get(IncidentId, TimelineEntryId)` (empty when the entry belongs to another incident); `TimelineFilter(Set<TimelineEntryType> types, Set<Origin> origins, Instant from, Instant to, boolean includeRetracted /*false*/, boolean includeOther /*false*/, Instant changedSince)` with `includeOther=false` also excluding `types=OTHER` (UNK-011).
- `changedSince` rule (spec silent, GAP-13): entries with `max(recordedAt, editedAt, last annotation time, retractedAt) > changedSince`, retracted entries included so clients can remove them.

- [ ] **Step 1: Write failing ITs:** default-time manual entry (`occurredAt=recordedAt=T0`, actor from `RequestContext`, payload empty, `TimelineEntryAdded` + `AuditEvent(CREATED)`) (MAN-001); back-dated 2 h placed between neighbours with `backdated=true`, real `recordedAt`, event `backdated=true` (MAN-002, MOD-022); entry before `detectedAt` allowed (MAN-003); `now+5min` throws `ValidationException` with no events (MAN-020/AC6); title-only gives `body=null`; 200/10,000 char accepted, 201/10,001 rejected; blank title rejected (MAN-022); a command carrying `type`/`origin` never yields a non-NOTE entry (MOD-012, MAN-030); `listAll` excludes retracted and `OTHER` by default and includes them when asked (RET-020, UNK-005); `get` across incidents is empty (QRY-010); `changedSince` returns a back-dated entry added after the cutoff (QRY-007).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=ManualEntryIT,TimelineQueriesIT` - FAIL.
- [ ] **Step 3: Implement** the interfaces in `api` and impls in `internal`. Strip/reject `\u0000` (MAN-051) in `Truncator`/validation; store text verbatim otherwise (XSS is a rendering concern, MAN-045).
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(timeline): manual entries and read queries`.

---

### Task 7: Key timestamps, acknowledgement rule and TTA/TTM/TTR

Traces: spec §3.2, §6.3, `KeyTimestampQueries.get`; decisions C3, C7; TC-TL-KTS-001..018, 030..034, 040..048, AUTO-033/035, AC11-13/AC19.

**Files:**
- Create: `api/KeyTimestamps` (record incl. `excludedFromMetrics`, `Duration tta, ttm, ttr`), `api/KeyTimestampQueries` (only `get` now); `internal/keytimestamps/KeyTimestampCalculator` (pure), `KeyTimestampsService`, `KeyTimestampRepository`; `internal/port/IncidentTimestampPort` (`RawTimestamps read(IncidentId)` -> detected, declared, mitigated, resolved; `declaredByHuman`); wire into the lifecycle handling of `TimelineRecorder` (Task 5) via a `LifecycleHook` interface: `void onLifecycle(IncidentEvent)`.
- Test: `internal/keytimestamps/KeyTimestampCalculatorTest` (unit), `KeyTimestampsIT`.

**Interfaces:**
- Consumes: `IncidentTimestampPort` (stubbed in tests); `TimelineEvents` (Task 4).
- Produces: `KeyTimestampCalculator.recompute(RawTimestamps, Optional<Instant> acknowledgedAt, boolean excluded) -> KeyTimestamps`; ack rule: manual declaration or user promotion sets `acknowledgedAt = min(existing, declaredAt)`; `PageAcknowledged` sets `min(existing, ackAt)`; `SystemActor` promotion does not count; ack never moves later and survives re-open (C7, KTS-043).
- Update path is one transaction: lock the `key_timestamps` row (`SELECT ... FOR UPDATE`), merge, publish `KeyTimestampsUpdated` + `AuditEvent("KeyTimestamps")` only when a stored value changed (KTS-006, KTS-030).
- Spec gaps to follow as assumptions (record in code comments): `IncidentDeclared` needs a promoter/declarer discriminator; `PageAcknowledged.ackAt` used rather than `occurredAt` (GAP-04); `IntegrationActor` page acks count (GAP-06); negative TTA clamps to `PT0S` (KTS-041).

- [ ] **Step 1: Write failing unit tests** (T0-relative): AC11 worked example -> `acknowledgedAt=10:03`, `tta=PT3M`, `ttm=PT40M`, `ttr=PT1H10M` (KTS-001); manual declaration -> `tta=PT0S` (KTS-002); system promotion without ack -> `null` (KTS-003); user promotion 10:04 beats ack 10:06 (KTS-004); system promotion + ack 10:06 -> `PT6M` (KTS-005); earlier ack wins (KTS-006); `ttm`/`ttr` null while open (KTS-015); mitigated skipped -> `ttm == ttr` (KTS-014); negative TTA clamped (KTS-041).
- [ ] **Step 2: Write failing ITs:** re-open clears `resolvedAt`/`ttr`, re-resolve sets them, two `KeyTimestampsUpdated` (KTS-007); `falseAlarm` toggles `excludedFromMetrics` true -> false -> false (KTS-008) and Declined sets it (KTS-009); `KeyTimestampsCorrected` recompute (KTS-010/011); values re-read from `incident.api`, not the event (KTS-016); severity change makes no port call and no event (AUTO-035); port failure rolls the listener back and redelivery yields one entry and correct KTS (AUTO-033); ack-before-declaration and 2 parallel lifecycle+ack deliveries end with both changes (KTS-040, KTS-047); ack redelivery adds one PAGE entry and no second KTS change (KTS-042); `KeyTimestampQueries.get` for an incident with no row returns nulls (KTS-050); audit has `entityType="KeyTimestamps"` (KTS-013).
- [ ] **Step 3: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dtest=KeyTimestampCalculatorTest -Dit.test=KeyTimestampsIT` - FAIL.
- [ ] **Step 4: Implement** calculator (pure functions, no `Clock` except `updatedAt`), repository and service; the lifecycle hook is invoked by the recorder for `IncidentDeclared`, `IncidentStateChanged`, `KeyTimestampsCorrected`, `PageAcknowledged`. Until Task 11 lands, tests drive it with test events carrying the same fields.
- [ ] **Step 5: Run** - PASS.
- [ ] **Step 6: Commit** `feat(timeline): key timestamps and TTx computation`.

---

### Task 8: Edit, annotate, retract (optimistic locking and history)

Traces: spec §3.1 T2-T5, §7 PATCH/DELETE/annotations; FR-DOC-03; TC-TL-EDIT-001..038, ANN-001..025, RET-001..023, MOD-005/007/008/010, AC7-AC9.

**Files:**
- Modify: `internal/command/TimelineServiceImpl`.
- Create: `api/EditEntry(String title, String body, Instant occurredAt)`.
- Test: `internal/command/EditEntryIT`, `AnnotationIT`, `RetractEntryIT`.

**Interfaces:**
- Produces: `TimelineEntryView editEntry(IncidentId, TimelineEntryId, EditEntry, long expectedVersion)`; `AnnotationView annotate(IncidentId, TimelineEntryId, String text)`; `AnnotationView editAnnotation(IncidentId, TimelineEntryId, AnnotationId, String text)` (author only; add to `TimelineService` -- spec §7 has the endpoint but §4 omits the method); `void retractEntry(IncidentId, TimelineEntryId, String reason)`.
- Rules: title change publishes `TimelineEntryEdited{changedFields=[title]}` and an `AuditEvent(UPDATED)` whose `before` holds the old title (EDIT-001); version +1 per successful change; no-op edit makes no version bump or events (EDIT-030, assumption); `backdated` recomputed on `occurredAt` edit (EDIT-031); retracted entries reject edit/annotate/link with `ConflictException` (EDIT-032, ANN-022); retract twice is a no-op without events (RET-016); retract requires non-blank reason; annotations <= 2,000 and empty rejected; annotation edit publishes `TimelineEntryAnnotated` (ANN-024 assumption).

- [ ] **Step 1: Write failing ITs:** AC7 title edit audit `before="Old"`; edit body of an automatic entry keeps `sourceEvent`/`payload` byte-identical (EDIT-003/004, MOD-007); `occurredAt` of automatic or pinned -> `ValidationException`, no events (EDIT-010, PIN-011); manual `occurredAt` moved to 10:05 re-orders (EDIT-005) and into the future is rejected (EDIT-013); AC9: two parallel edits with the same expected version -> one success, one `ConflictException`, one event, one audit (EDIT-011); stale version rejected (EDIT-012); immutable-field patch (`type`, `origin`, `payload`, `actor`, `sequence`, `recordedAt`) -> `ValidationException` (MOD-010, EDIT-020); `recordedAt` unchanged after edit/annotate/retract (MOD-005); retract automatic/OTHER/auto-NOTE -> `ConflictException` (RET-010..012); retract manual sets `retractedBy/At/reason`, hidden by default, row kept, annotations kept (RET-001..003, RET-023); annotate automatic and pinned entries allowed (ANN-002/003); non-author annotation edit -> `ForbiddenException` including Admin (ANN-012); 10 parallel annotations all stored (ANN-023); 2,000 ok / 2,001 rejected (ANN-010/020).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=EditEntryIT,AnnotationIT,RetractEntryIT` - FAIL.
- [ ] **Step 3: Implement** in `TimelineServiceImpl` using `TimelineEntryRepository.save(entry, expectedVersion)`; authorisation (Viewer/seat) stays in Task 9, service assumes the caller is allowed. Audit JSON built from a stable `EntryJson` projection.
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(timeline): edit, annotate and retract entries`.

---

### Task 9: Pinned messages (`integrations` entry point)

Traces: spec §3.1, §4 `PinMessage`; FR-DOC-02; TC-TL-PIN-001..033, CON-009, AC10.

**Files:**
- Create: `api/PinMessage`, `api/UnpinMessage`; extend `TimelineServiceImpl`; `internal/port/IncidentLookupPort` (`boolean exists(OrgId, IncidentId)`).
- Test: `internal/command/PinMessageIT`.

**Interfaces:**
- Produces: `TimelineEntryView pinMessage(PinMessage cmd)`; `void unpinMessage(UnpinMessage cmd)` where `UnpinMessage(OrgId, IncidentId, String source, String channelId, String messageId, Actor unpinnedBy)`; `PinMessage(OrgId orgId, IncidentId incidentId, String source, String channelId, String messageId, String permalink, String text, Instant postedAt, UserId authorUserId /*nullable*/, String authorDisplayName, Actor pinnedBy)`.
- Rules: type `PINNED_MESSAGE`, origin `PINNED`, `occurredAt=postedAt` (any value accepted, T6 is manual-only), `actor=pinnedBy`, `body=text` truncated at 10,000 with marker, `dedupeKey="source:channel:messageId"`; second pin returns the existing view with no event/audit (PIN-010, PIN-023 via unique-conflict path); re-pin of a retracted pin un-retracts it, never a second row (PIN-022 assumption); unpin of an unknown pin is a no-op (PIN-015); org/incident mismatch or unknown incident -> `NotFoundException` (PIN-012/013).

- [ ] **Step 1: Write failing ITs:** PIN-001 values (pinned 10:30 for a 10:02 message, payload fields, dedupe key); PIN-002 events; unmapped Slack author keeps `authorDisplayName` only (PIN-004); unpin retracts with `TimelineEntryRetracted` (PIN-005); duplicate and concurrent pins -> one row, losing call returns existing view without error (PIN-010, PIN-023); same `messageId` in two channels -> two entries (PIN-024); 40,000-char text truncated and `permalink` preserved (PIN-026); body unchanged after Slack outage (no Slack dependency, PIN-008); pin at same instant as an automatic entry sorts after it (PIN-021); `teams` source gets its own dedupe prefix (PIN-025, v1 but free); no REST pin endpoint exists (PIN-014, asserted in Task 10).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=PinMessageIT` - FAIL.
- [ ] **Step 3: Implement** pin/unpin; the insert-conflict path reuses `InsertResult.duplicate` from Task 3.
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(timeline): pinned chat messages`.

---

### Task 10: Evidence redaction

Traces: spec §3.1 T2 exception, T4, Q7; NFR-08; TC-TL-RED-001..025, EDIT-038. Depends on Task 5 (mapper SPI) and Task 11's `EvidenceAttached` mapper (this task can use the test double until then).

**Files:**
- Create: `internal/record/mappers/EvidenceRedactedHandler` (dedicated listener for `EvidenceRedacted`, which must also be registered as a no-entry mapper so the generic path produces no `OTHER`); `TimelineEntryRepository.findByEvidenceId`.
- Test: `internal/record/EvidenceRedactionIT`.

**Interfaces:**
- Consumes: `EntryMapperRegistry.suppress(Class<?>)` (add: marks an event class as handled elsewhere, no `OTHER`, no counter).
- Produces: on `EvidenceRedacted{evidenceId, mode, reason}` with `REMOVED`: set payload `label`, `url` and `title` to `"Redacted evidence"`, `redacted=true`, bump `version`, publish `TimelineEntryEdited{changedFields=[title,payload]}` (RED-024 assumption) and an `AuditEvent` with who/when/`evidenceId`/reason only. `PARTIAL`: no change.

- [ ] **Step 1: Write failing ITs:** REMOVED scrubs and keeps `evidenceId`/`kind` (RED-001); audit holds no removed value (RED-002); PARTIAL is a no-op with no events (RED-003); unknown `evidenceId` is a silent no-op (RED-010); user-edited title also replaced (RED-023); redelivery changes nothing and one audit total (RED-020); redaction racing a PATCH with the old version -> `ConflictException` (EDIT-038); no `OTHER` entry created (RED-025); `/history` source data contains no removed label/url, i.e. the CREATED audit for EVIDENCE entries stores `label`/`url` pseudonymised from the start (RED-022, GAP-01); redaction arriving before `EvidenceAttached` leaves the final entry redacted via a stored tombstone (RED-021).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dit.test=EvidenceRedactionIT` - FAIL.
- [ ] **Step 3: Implement** the handler and the EVIDENCE-specific audit JSON projection (omit `label`/`url`, include `evidenceId`, `kind`). This resolves GAP-01 in favour of never auditing evidence content; note it in the PR as a spec clarification for the owner.
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(timeline): evidence redaction`.

---

### Task 11: REST API, access control and error mapping

Traces: spec §7, §9 (admin, incident, people); TC-TL-ACC-001..024, QRY-001..037, MAN-025..032, EDIT-015..019, ANN-012..016, KTS-012/015/031/032/046, PIN-014, AC14, AC17.

**Files:**
- Create: `internal/web/TimelineController`, `KeyTimestampsController`, request/response DTOs (ISO-8601 `Duration` strings), `internal/port/AccessPort` (`Access check(OrgId, IncidentId)` -> `canView`, `canEdit`, `isResponderOrParticipant`), `internal/web/EtagSupport` (`If-Match` parse: `2`, `"2"`, `W/"2"`).
- Modify: `firebreak-timeline/pom.xml` (add `spring-boot-starter-web` scope as needed by `firebreak-app` conventions) and add the real adapters for ports **only when** `admin.api`, `incident.api` (`IncidentAccess`), `people.api` (`ParticipantService.isActiveParticipant`) exist.
- Test: `internal/web/TimelineControllerTest` (MockMvc, `AccessPort` stub), `RestrictedIncidentAccessTest`.

**Interfaces:**
- Produces the table in spec §7 (`/api/v1/incidents/{incidentId}/timeline`, `/timeline/{entryId}`, `/history`, annotations, `DELETE`, `/key-timestamps`). Order of checks: org RBAC + `canView` first (404 if false, same body as unknown incident), then role/`canEdit` (403), then validation (422), then state (409). `GET /timeline` defaults `limit=50`, max 200 (`201` -> 422, `0`/negative/non-numeric -> 400/422), `from > to` -> 422 (assumption), `order=asc|desc`, `actionId` is accepted but only honoured in Task 12.
- `/history` reads audit via a `HistoryPort` (`admin.api`); outage -> 503 (EDIT-035 assumption).

- [ ] **Step 1: Write failing tests:** every endpoint returns identical 404 for a non-member of a restricted incident and for a random incident (ACC-010); Viewer reads 200 and writes 403 (ACC-002/011); seatless active participant may POST/PATCH/annotate/DELETE, one who left gets 403 (MAN-006, MAN-048, ACC-004/017); cross-org 404 (ACC-012); missing auth 401 (ACC-013); entry of another incident 404 (EDIT-017, ACC-021); AC9 and `If-Match` formats incl. missing header (428, GAP-07 assumption) (EDIT-019/037); default list shows 50 items asc without OTHER/retracted (QRY-001); `limit=201`, garbage cursor, unknown `types`/`order`, SQL-ish strings -> 4xx `ApiError`, never 500 (Review Focus 4: QRY-020..027); `PUT/PATCH/POST /key-timestamps` -> 405 (KTS-031); durations as `PT3M`, `PT40M`, `PT1H10M`, `PT30H` (KTS-012/046); `POST /timeline` with `type`/`origin` creates only a MANUAL NOTE or 422, `POST /timeline/pins` 404/405 (PIN-014); unknown-incident POST 404; non-numeric/malformed `occurredAt` -> 4xx (MAN-028); offset timestamp stored as UTC (MAN-041); display names resolved through `admin` port (QRY-012).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am test -Dtest=TimelineControllerTest,RestrictedIncidentAccessTest` - FAIL.
- [ ] **Step 3: Implement** controllers delegating to `TimelineService`/`TimelineQueries`/`KeyTimestampQueries`; exception-to-HTTP mapping stays in `firebreak-app` (do not duplicate it; if absent, add a minimal `@RestControllerAdvice` there and flag it).
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(timeline): REST API with access control`.

---

### Task 12: Upstream event mappers (blocked until owners publish events)

Traces: spec §6.1 table, §3.3 payloads; FR-DOC-01, FR-COM-08, FR-CTX-06; TC-TL-AUTO-001..027, 030..031, 034, 044..050, CON-001/003/005, UNK-007, AC1/AC18.

**Gate:** each mapper is added only when its owner's `api.events` class exists (add the Maven dependency then). Order of expected availability: incident, people, context, comms, statuspage, actions. Until then the event falls to `OTHER`, which is spec-compliant (§6.2). Mapper for `ComponentStateChanged` needs its own listener because it is a `DomainEvent`.

**Files:**
- Create under `internal/record/mappers/`: `IncidentDeclaredMapper`, `IncidentStateChangedMapper`, `IncidentSeverityChangedMapper`, `KeyTimestampsCorrectedMapper`, `AlertsLinkedMapper`, `AlertStateChangedMapper`, `RoleAssignedMapper`, `RoleHandedOverMapper`, `PageDispatchedMapper`, `PageAcknowledgedMapper`, `StatusUpdatePublishedMapper`, `UpdateOverdueMapper`, `PublicUpdatePublishedMapper`, `ComponentStateChangedListener`, `ActionCreatedMapper`, `ActionStatusChangedMapper`, `EvidenceAttachedMapper`, `CurrentStateUpdatedMapper`; real adapters for `IncidentTimestampPort` (Task 7) and `IncidentLookupPort` (Task 9).
- Test: one `*MapperTest` unit per mapper plus `AllMappersIT` (parameterised over the 18 events) and `EventContractTest` (ArchUnit/reflection).

**Interfaces:**
- Consumes: `EntryMapper` (Task 5), payload shapes in spec §3.3.
- Produces titles exactly as the §6.1 table: "Incident declared, SEV2"; "Investigating → Mitigated"; false-alarm resolve "Mitigated → Resolved (false alarm)" with payload `falseAlarm=true` and no `falseAlarm` on non-resolve transitions (AUTO-034); "SEV3 → SEV1"; "Alert linked: HighErrorRate (Grafana)"; "Ana is Incident Commander"; "IC handed over Ana → Raj"; "Paged payments on-call via PagerDuty"; "Raj acknowledged page"; "Internal update posted"; "Status page update: Identified"; "Stakeholder update overdue (due 10:30)" (NOTE, `subject=update-overdue`, `dueAt`); "Status page: Checkout → Major outage"; "Action: Roll back v4.2 (owner Raj)"; "Action done: Roll back v4.2"; "Evidence: p99 latency graph"; "Current state updated". `UPDATE.excerpt` capped at 500; generated titles capped at 200 with ellipsis; evidence payload holds links only (url for `link` kind).

- [ ] **Step 1: Write failing tests per mapper:** exactly one entry, `origin=AUTOMATIC`, `occurredAt`/`actor` from the event, `sourceEvent`, `dedupeKey=eventId`, `backdated=false`, correct type/title/payload (AUTO-001..022); actor variants preserved (AUTO-024); `ComponentStateChanged` with null `incidentId` -> no entry, no counter (AUTO-030); excerpt 500 / title 200 / Unicode titles (AUTO-044..046); `UpdateReminderSent` and PIR-editing events create nothing (VIS-001..004 re-run against real classes); `CON-003` field presence per event and `CON-005` mapper classes exist in owners' `api.events`; AUTO-050 restricted incident stores entry; parameterised `AllMappersIT` publishes the 18 events once and asserts 18 entries by type (AUTO-025).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dtest='*MapperTest,EventContractTest' -Dit.test=AllMappersIT` - FAIL.
- [ ] **Step 3: Implement** each mapper as a small class returning `MappedEntry`; no remote calls except `IncidentTimestampPort` through the Task 7 hook for the four lifecycle events (AUTO-036).
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(timeline): mappers for upstream events` (one commit per owner module as they become available).

---

### Task 13: Architecture, contract and non-functional gates

Traces: TC-TL-CON-006/007/011/012/014, PUB-012, NFR-001..013 (backend parts), TC-TL-VIS-011.

**Files:**
- Create: `src/test/java/com/firebreak/timeline/ArchitectureTest` (ArchUnit), `internal/NfrLoadIT` (tagged `nfr`, excluded from default `verify`), `internal/AuditCompletenessIT`; modify `firebreak-app` `ModuleStructureTest` only to add the timeline dependency whitelist if the shared test does not already cover it.

- [ ] **Step 1: Write failing tests:** exactly five records in `api.events`, past-tense names, implement `IncidentEvent`, `timelineVisible()==false` (CON-006); no class in the module depends on `integrations` or `catalog` and no Slack client types (CON-011, PUB-012); no `api.spi` package (CON-012); no `Instant.now()` call anywhere in main sources (CON-014); `SeatlessParticipationRecorded` (non-`IncidentEvent`) never reaches the listener (VIS-011); audit completeness over a scripted 200-change session is 1:1 with `AuditEvent`s and timeline has no code path that updates or deletes audit data (NFR-007/008); tagged load tests: first page < 300 ms p95 at 5,000 entries (NFR-002), 1,000-event burst yields 1,000 unique sequences (AUTO-049), 10,000-event replay has no duplicates (NFR-011).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify` - expect FAIL on any rule not yet satisfied; fix the code, not the rule.
- [ ] **Step 3: Run** `backend\mvnw.cmd verify` (whole backend, `ModuleStructureTest` included) - PASS.
- [ ] **Step 4: Commit** `test(timeline): architecture and non-functional gates`.

---

### Task 14: [v1] Hypothesis mapper, action links, reporting reads

Phase: v1 (spec §11). Do not start before MVP tasks pass. Traces: FR-CTX-07, FR-ACT-03, FR-RPT-02, H4; TC-TL-AUTO-023/031, LINK-001..023, KTS-019/020/035/049, PIN-025.

**Files:**
- Create: `internal/record/mappers/HypothesisStatusChangedMapper`; extend `TimelineServiceImpl` (`linkAction`, `unlinkAction`), `TimelineQueriesImpl` (`linkedTo`, `actionId` filter), `KeyTimestampQueries.findResolvedBetween`/`page`, `api/KeyTimestampPage`, `internal/port/ActionLookupPort` (`boolean existsInIncident(IncidentId, ActionId)`).
- Test: `HypothesisMapperTest`, `ActionLinkIT`, `KeyTimestampReportingIT`.

**Interfaces:**
- Produces: `void linkAction(IncidentId, TimelineEntryId, ActionId)`, `void unlinkAction(...)`, `List<TimelineEntryView> linkedTo(IncidentId, ActionId)`, `List<KeyTimestamps> findResolvedBetween(OrgId, Instant from, Instant to)`, `KeyTimestampPage page(OrgId, Optional<String> cursor, int size)`.
- Rules: link validates via port (404 when absent from the incident), is idempotent, publishes `TimelineEntryEdited` + `AuditEvent`; automatic entries can be linked (LINK-004); retracted entries reject (LINK-022); `findResolvedBetween` is inclusive-from / exclusive-to (GAP-21 assumption), excludes open incidents, returns the `excludedFromMetrics` flag; `page` uses a stable cursor, org-scoped.

- [ ] **Step 1: Write failing tests:** MVP build has hypothesis as `OTHER` (AUTO-031) while v1 maps it to NOTE "Hypothesis ruled out: DB failover" with `subject=hypothesis` (AUTO-023); LINK-001..004, 010..012, 020..022; filter by `actionId` returns exactly the linked entries in T1 order (LINK-003); KTS-019 (only the 5 Dec incident), KTS-020 (100/100/50, no duplicates), KTS-035, KTS-049 boundaries.
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-timeline -am verify -Dtest=HypothesisMapperTest -Dit.test=ActionLinkIT,KeyTimestampReportingIT` - FAIL.
- [ ] **Step 3: Implement** per the interfaces; `actions` stores no link (spec Q2).
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(timeline): v1 action links and reporting reads`.

---

## Out of this plan

- Frontend `features/timeline/` (spec §8, `TC-TL-UI-*`, `TC-TL-PUB-006/007/021/022`, `ACC-022/023`): separate frontend plan; it depends on Task 11 JSON and `@firebreak/shared` DTOs (CON-015).
- Push relay transport, per-subscriber access check (A6), and cross-node delivery (`NFR-001`, `NFR-010`): `firebreak-app`.
- [Later]: `TimelineDigestSource` (CON-013) once `context.api.spi` exists; retention purge (NFR-014); AI features.

## Self-review

- **Spec coverage:** §3.1/T1-T8 (Tasks 2, 3, 6, 8), §3.2 (7), §3.3 payloads (12), §4 API (6, 8, 9, 14), §5 events (4), §6.1-6.3 (5, 12), §7 REST (11), §10 NFR (3, 13), §11 MVP/v1/Later (14, "Out of this plan"), AC1-AC20 mapped through the traces above (AC15 is a push/relay test, hence `firebreak-app`).
- **Type consistency:** `TimelineEntryRepository.insert/save`, `EntryMapper`, `MappedEntry`, `TimelineEvents`, `IncidentTimestampPort`, `LifecycleHook` are defined once (Tasks 3-7) and reused by name afterwards.
- **Proportion:** Interfaces and assertions only; bodies appear nowhere.
