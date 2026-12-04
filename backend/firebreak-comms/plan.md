# firebreak-comms Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the MVP of the Comms module: internal status updates with one-action fan-out, templates, cadence/reminders/overdue flags, and admin configuration (FR-COM-01/02/03/07/08, FR-ADM-01, NFR-02).

**Architecture:** One Maven module (`com.firebreak.comms`) with a public `api` (services, records, `api.events`, `api.spi`) and a private `internal` package split by feature (`template`, `cadence`, `update`, `delivery`, `settings`, `web`, `port`). Publishing commits the update and its delivery rows in one transaction; SPI calls run afterwards in an async worker with retry. Everything that lives in another module (incident data, access checks, role holders, context text, user directory) is reached through narrow consumer-side ports in `internal.port`, faked in tests, until the upstream `api` packages exist (Task 14).

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0, Spring Web, Spring Data JPA, Flyway + PostgreSQL, JUnit 5, AssertJ, ArchUnit, Testcontainers (PostgreSQL).

**Spec:** `backend/firebreak-comms/specs.md` (module), `backend/firebreak-comms/test.md` (test cases), `requirement.md` v0.3 §5.4/§5.8/§7/§9/§10/§11, `backend/firebreak-common/specs.md` §2-§3, `docs/open-questions.md` (E1, E2, E5, E10), `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`.

## Current status

| Exists (from the scaffold plan, done) | Missing |
|---|---|
| `backend/firebreak-comms/pom.xml` (parent `firebreak-parent`, deps: `firebreak-common`, `spring-modulith-api`) | Any Java type beyond `package-info.java` |
| `com.firebreak.comms` (`@ApplicationModule(displayName = "Comms")`), `.api` (`@NamedInterface("api")`), `.internal` package-infos | `api.events` / `api.spi` sub-packages (need their own `@NamedInterface`) |
| `firebreak-app` with `ModuleStructureTest` (Modulith `verify()`, every area is a module, area root packages hold no types) and `HealthEndpointTest` | Persistence (no DB, Flyway, JPA or Testcontainers anywhere yet), Spring Web, validation |
| `firebreak-common` contains **only** `DomainEvent { Instant occurredAt(); }` | Everything common spec §2 promises: `OrgId`, `UserId`, `IncidentId`, `ServiceId`, `Actor`, `IncidentEvent`, `AuditEvent`, `RequestContext`, exceptions, `ApiError`, `eventId()`/`orgId()` on `DomainEvent` |
| Upstream modules (`admin`, `incident`, `people`, `context`, `catalog`) are empty shells with `package-info.java` only | Their `api` packages, events and Maven dependencies |

Nothing of comms behaviour is implemented; git history is only `first commit` and `added test files and specs`. All tasks below are open.

**Scope of this plan:** MVP rows of specs.md §11 (backend). Out of this plan, each needing its own later plan: v1 approval workflow (`ApprovalService`, `ApprovalPolicy`, FR-COM-05), subscriptions (FR-COM-06), per-incident-type templates (FR-DEC-06; the `incidentTypeId` column exists but is always null), `/incident update` from Slack (needs only `source = CHAT` which Task 9 already accepts), `CommsBulkQuery` (H4), AI drafting (FR-COM-09, `UpdateDraftAssistant`), and the frontend (`features/comms`, specs.md §8).

## Global Constraints

- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0; base package `com.firebreak.comms`.
- Comms may depend on Maven modules `common, admin, catalog, incident, context, people` only (common spec §3.2), and only on their `api` packages. **Until Task 14 comms depends on `firebreak-common` only** (scaffold rule); never on `integrations`, `statuspage`, `timeline` or Slack code.
- `api` is public, `internal` is private; the module root package holds only `package-info.java`.
- Modules inject `java.time.Clock`; never call `Instant.now()`.
- Events are records in `api.events`, past tense, implement `IncidentEvent` (`orgId, incidentId, actor, occurredAt, eventId`); only `UpdateReminderSent` overrides `timelineVisible()` to `false` (E5). Every data change also publishes an `AuditEvent` with before/after (NFR-07). Events are published after commit.
- Body 1-4,000 chars, counted in Unicode code points. Cadence values 1-1,440. Audience for updates is `INTERNAL_TECHNICAL | INTERNAL_BUSINESS` only.
- Only `INTERNAL_BUSINESS` published updates reset cadence; public status-page updates never do (E1, E10). Published updates are immutable.
- A user who cannot view an incident gets 404, not 403. Errors use `ApiError` via common exceptions (`ValidationException` 400, `ForbiddenException` 403, `NotFoundException` 404, `ConflictException` 409).
- REST base `/api/v1`, camelCase JSON, ISO-8601 UTC.
- Default cadence policies: SEV1 first 15 / interval 30; SEV2 15 / 60; SEV3 60 / 120; SEV4 no cadence; `reminderLeadMinutes` 5, `overdueRepeatMinutes` 15. Retry backoff 30 s, 1, 2, 4, 8 min ... up to 1 h total, then `GAVE_UP`. Scheduler polls every 30 s with `FOR UPDATE SKIP LOCKED`.
- Run a single test class: `cd backend && ./mvnw -pl firebreak-comms -am test -Dtest=<Class> -Dsurefire.failIfNoSpecifiedTests=false`. Full module: `./mvnw -pl firebreak-comms -am verify`. Whole build: `./mvnw verify` (includes `ModuleStructureTest`).

## Review Focus

Failure modes the spec implies but no single task's happy-path tests would catch, most likely first. Each has its pinning test in the named task.

1. Two stakeholder updates published at the same moment (or a double click): both must succeed, exactly one carries `firstStakeholderUpdate = true` (Task 9, PUB-048/049).
2. Incident turned restricted while the visibility event is not yet consumed: routing must read live visibility, never leak to broadcast/email (Task 8, RTE-030/031).
3. Crash between commit and send, or the same delivery claimed twice: no lost deliveries, one SPI call per attempt (Task 10, DLV-031/032/034).
4. App down across a due time, or several instances polling: overdue fires once on restart, reminders never duplicated (Task 11, CAD-055/056).
5. Hostile or oversized template content: single-pass rendering with no recursive expansion, raw insertion of markup, rendered body over 4,000 chars rejected only at publish (Task 3, TPL-045/046/050); 4,000 emoji accepted, 4,001 rejected (Task 9, PUB-042).

---

### Task 1: Prerequisite gate, build setup and test harness

**Files:**
- Modify: `backend/firebreak-comms/pom.xml` (add `spring-boot-starter-web`, `spring-boot-starter-validation`, `spring-boot-starter-data-jpa`, `flyway-core`, `flyway-database-postgresql`, `postgresql`; test: `spring-boot-starter-test`, `spring-modulith-starter-test`, `archunit-junit5`, `testcontainers-postgresql`, `spring-boot-testcontainers`)
- Create: `src/test/java/com/firebreak/comms/support/MutableClock.java`, `PostgresIntegrationTest.java` (abstract base with a shared Testcontainers container), `CommsTestApplication.java` (`@SpringBootApplication` scanning `com.firebreak.comms`, test-only, registers a `ForbiddenException`/`NotFoundException`/`ValidationException`/`ConflictException` to `ApiError` advice because the real mapping lives in `firebreak-app`)
- Create: `src/main/resources/db/migration/comms/` (empty dir marker) and `application` properties in `src/test/resources/application.yml` (`spring.flyway.locations: classpath:db/migration/comms`)

**Interfaces:**
- Produces: `MutableClock extends java.time.Clock` with `advance(Duration)`, `set(Instant)`, start `2026-12-03T10:00:00Z`; fixtures builder `Fixtures` (orgs `O1` paid/`O2` free/`OX`, users ADM/CL/IC/RSP/VWR/VWR2/PGD, severities SEV1-4 ranks 1-4, incidents INC-1..INC-4, INC-R per test.md §1.5) used by every later task.

- [ ] **Step 1: Verify the prerequisites.** Confirm `firebreak-common` now contains `OrgId`, `UserId`, `IncidentId`, `ServiceId` (UUID records), `Actor` (`UserActor`, `SystemActor`, `IntegrationActor`), `DomainEvent` with `eventId()`/`orgId()`, `IncidentEvent` with `timelineVisible()`, `AuditEvent`, `RequestContext`, the four exceptions and `ApiError`. Expected: all present. **If any is missing, stop: the common-types plan must land first. Do not add them in comms.**
- [ ] **Step 2: Confirm persistence bootstrap.** A PostgreSQL datasource and Flyway for `firebreak-app` must be configured by the platform plan (scaffold deferred it). Comms migrations use location `db/migration/comms` and version numbers `V<yyyyMMddHHmm>__comms_<name>.sql` so they cannot collide with other modules' versions (Gap: see report).
- [ ] **Step 3: Write failing test `CommsModuleBootTest`** (extends `PostgresIntegrationTest`): context loads against Testcontainers PostgreSQL with Flyway running and `Clock` bean = `MutableClock`. Run it; expected FAIL (no pom deps).
- [ ] **Step 4: Update `pom.xml`, add the harness classes, add `package-info.java` with `@NamedInterface("events")` in `api.events` and `@NamedInterface("spi")` in `api.spi`** (Modulith treats sub-packages of a named interface as private otherwise).
- [ ] **Step 5: Run `CommsModuleBootTest` and `./mvnw verify`.** Expected: PASS, `ModuleStructureTest` still green.
- [ ] **Step 6: Commit** `build(comms): add persistence, web and test harness`.

---

### Task 2: Public API surface, SPIs, ports and event contracts

Traces: specs.md §4.1/§4.2 (MVP parts), §5, §3.1 enums; test.md EVT-001, 004-007, 012, 015; CHT-031.

**Files:**
- Create in `api`: `StatusUpdateId`, `TemplateId`, `SeverityId`, `IncidentTypeId` (UUID records; `SeverityId`/`IncidentTypeId` are placeholders to be replaced by `incident.api` types in Task 14), enums `UpdateAudience {INTERNAL_TECHNICAL, INTERNAL_BUSINESS}`, `TemplateAudience {INTERNAL_TECHNICAL, INTERNAL_BUSINESS, EXTERNAL_CUSTOMER}`, `TemplateState {INVESTIGATING, IDENTIFIED, MITIGATED, RESOLVED}`, `UpdateSource {WEB, API, CHAT}`, `UpdateState`, `DeliveryTarget`, `DeliveryState`; records `ComposeUpdate` (exact signature in specs §4.1), `StatusUpdateView`, `DeliveryView`, `RoutingPreview(boolean restricted, List<String> channels, List<String> emails, int subscribers)`, `RenderedMessage` (specs §4.1), `TemplateView`, `UpsertTemplate`, `CadenceStatus`, `CadencePolicyView`, `CadencePolicyInput`, `CommsSettingsView`, `CommsSettingsInput`; interfaces `StatusUpdateService`, `TemplateService`, `CadenceService`, `CommsSettingsService` (signatures as in specs §4.1, dropping `CommsBulkQuery`, `ApprovalService`, `SubscriptionService`)
- Create in `api.spi`: `StakeholderChannelPublisher`, `NotificationSender` (specs §4.2), `OutboundMessage`, `DeliveryReceipt`, `DeliveryChannel {EMAIL, CHAT_DM, SMS}`, `Recipient` (sealed: `UserRecipient(UserId)`, `EmailRecipient(String)`)
- Create in `api.events` (all `record`s implementing `IncidentEvent`): `StatusUpdatePublished`, `StatusUpdateDeliveryFailed`, `UpdateReminderSent` (overrides `timelineVisible()` false), `UpdateOverdue`, `UpdateCadenceChanged` with the extra fields listed in specs §5
- Create in `internal.port` (consumer-side, no upstream dependency): `IncidentLookup { Optional<IncidentSnapshot> find(OrgId, IncidentId) }` with `IncidentSnapshot(IncidentId id, OrgId org, SeverityId severity, int severityRank, String state, boolean restricted, String title, String url, List<ServiceName> affectedServices, Instant declaredAt)`; `IncidentAccessPort { boolean canView(IncidentId, UserId); boolean canEdit(IncidentId, UserId); }`; `OrgRolePort { OrgRole roleOf(UserId) }` (`ADMIN|RESPONDER|VIEWER`); `RoleHolders { Optional<UserId> commsLead(IncidentId); Optional<UserId> incidentCommander(IncidentId); }`; `ContextReader { Optional<String> impact(IncidentId); Optional<String> currentState(IncidentId); }`; `UserDirectory { Optional<String> displayName(UserId); boolean isActive(UserId); }`
- Test: `src/test/java/.../api/EventContractTest.java`, `CommsArchitectureTest.java`

**Interfaces:**
- Produces: every name above; later tasks use them verbatim. Ports have in-memory fakes in `src/test/.../support/` (`FakeIncidents`, `FakeAccess`, `FakeRoles`, `FakeContext`, `FakeDirectory`, `FakePublisher` with modes `OK|DOWN|REJECT|THROW`, `FakeSender` per channel, same modes).

- [ ] **Step 1: Write failing tests.**
  - `EventContractTest.statusUpdatePublishedHasAllSpecFields` (EVT-001): record components include `eventId, orgId, incidentId, actor, occurredAt, updateId, audience, body, authorId, incidentState, templateId, publishedAt, nextUpdateAt, firstStakeholderUpdate, aiAssisted, source`; `timelineVisible()` true.
  - `updateReminderSentIsHiddenFromTimeline` (EVT-005): `timelineVisible()` false; `UpdateOverdue.timelineVisible()` true (CAD-029).
  - `deliveryFailedAndCadenceChangedFields` (EVT-004, 007).
  - `CommsArchitectureTest.incidentScopedEventsImplementIncidentEvent` (EVT-012): every class in `api.events` with an `incidentId` component implements `IncidentEvent`; only `UpdateReminderSent` overrides `timelineVisible`.
  - `commsDoesNotDependOnIntegrationsOrSlack` (CHT-031): no class in `com.firebreak.comms..` depends on `com.firebreak.integrations..`, `..slack..`, `com.firebreak.timeline..`, `com.firebreak.statuspage..`.
  - `eventJsonUsesPlainUuidAndIsoInstants` (EVT-015): Jackson round trip of each event.
- [ ] **Step 2: Run** `-Dtest=EventContractTest,CommsArchitectureTest`. Expected: FAIL (types missing).
- [ ] **Step 3: Create the types above.** Signatures only; no logic. Events are plain records.
- [ ] **Step 4: Run both classes and `./mvnw verify`.** Expected: PASS (`ModuleStructureTest` proves `events`/`spi` are exposed named interfaces).
- [ ] **Step 5: Commit** `feat(comms): public api, spi, events and consumer-side ports`.

---

### Task 3: Template placeholder parser and renderer (pure)

Traces: specs §3.4; FR-COM-03; TPL-003 (rendering part), 005, 006, 008, 013, 040-043, 044-049, 051; Review Focus 5.

**Files:**
- Create: `internal/template/PlaceholderRenderer.java`, `internal/template/KnownPlaceholders.java`, `internal/template/TemplateStateMapper.java`
- Test: `internal/template/PlaceholderRendererTest.java`, `TemplateStateMapperTest.java`

**Interfaces:**
- Produces: `KnownPlaceholders.ALL: Set<String>` = `incident.title, incident.severity, incident.state, incident.url, affectedServices, commsLead, incidentCommander, nextUpdateAt, impactSummary, currentState`; `PlaceholderRenderer.validate(String text): List<String>` (unknown names, plus `{{}}` as invalid); `PlaceholderRenderer.render(String text, Map<String,String> values): RenderResult(String text, List<String> missing)`; `TemplateStateMapper.map(String incidentState): Optional<TemplateState>` (`DECLARED`/`INVESTIGATING` -> `INVESTIGATING`; `IDENTIFIED`, `MITIGATED`, `RESOLVED` 1:1; empty for `DETECTED`, `PIR`/`POST_INCIDENT_REVIEW`, `CLOSED`).

- [ ] **Step 1: Write failing tests** with these assertions:
  - `rendersEveryPlaceholderAndRepeats`: `"{{incident.title}} {{incident.title}}"` with title `T` -> `"T T"`, missing `[]` (TPL-047).
  - `missingValueRendersEmptyAndIsListed`: no `commsLead` -> `""`, missing `["commsLead"]`; zero services and SEV4 `nextUpdateAt` likewise (TPL-040/042/051).
  - `extraVarsOverrideAndFill`: `incident.title -> "Override"` wins; `commsLead -> "Sam"` clears it from missing (TPL-008/043); unknown key `foo` ignored (TPL-044).
  - `singlePassNoRecursiveExpansion`: title `"{{commsLead}}"` renders literally `{{commsLead}}` (TPL-045).
  - `valuesInsertedRawNotInterpreted`: title `<script>alert(1)</script><img src=x onerror=alert(1)>` unchanged in output (TPL-046); `UNICODE` in/out unchanged (TPL-049).
  - `validateRejectsUnknownAndEmpty`: `{{incident.foo}}`, `{{eta}}`, `{{}}` reported; unclosed `{{incident.title` is literal and valid; `{{ incident.title }}` (spaces) treated as unknown, reported (TPL-048, assumption G-25).
  - `renderDoesNotTruncate`: 4,500-char result returned whole (TPL-050 render side).
  - `TemplateStateMapperTest`: the mapping table above, including empty for `DETECTED`, `POST_INCIDENT_REVIEW`, `CLOSED` (TPL-005/006/031).
- [ ] **Step 2: Run** `-Dtest=PlaceholderRendererTest,TemplateStateMapperTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Single regex scan `\{\{([^{}]*)\}\}` over the source text with one `Matcher.appendReplacement` pass, so substituted values are never rescanned.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): template placeholder renderer`.

---

### Task 4: Templates: persistence, seeding of the 12 defaults, TemplateService, REST

Traces: FR-COM-03, FR-ADM-01; specs §3.1 CommsTemplate, §4.1, §7 `/comms/templates`, `/incidents/{id}/updates/render`; AC13, AC14; TPL-001, 002, 003, 004, 009, 011-014, 020-033, 052, 055; SEC-003, 004.

**Files:**
- Create: `internal/template/TemplateEntity.java`, `TemplateRepository.java`, `TemplateSeeder.java`, `TemplateServiceImpl.java`, `TemplateValues.java` (builds placeholder map from `IncidentSnapshot`, `RoleHolders`, `UserDirectory`, `ContextReader`, cadence `nextDueAt`), `internal/web/TemplateController.java`, `RenderController.java`
- Create: `db/migration/comms/V<ts>__comms_templates.sql` (unique `(org_id, incident_type_id, state, audience)` treating null type as the org default via a partial unique index)
- Test: `TemplateServiceTest` (`PostgresIntegrationTest`), `TemplateApiTest`

**Interfaces:**
- Consumes: Task 2 ports; Task 3 `PlaceholderRenderer`, `TemplateStateMapper`.
- Produces: `TemplateService` implementation; `TemplateSeeder.seed(OrgId): void` (idempotent, never overwrites edited defaults), called by the org-created listener wired in Task 14 and directly by tests; `TemplateValues.forIncident(IncidentSnapshot, Map<String,String> extraVars): Map<String,String>`.

- [ ] **Step 1: Write failing tests.**
  - `seedCreatesExactlyTwelveDefaults` (TPL-001): 4 states x 3 audiences, `incidentTypeId` null, `isDefault` true; `find(org, empty, INVESTIGATING, EXTERNAL_CUSTOMER)` present (TPL-002); seeding twice keeps 12 and keeps an admin-edited body (TPL-052).
  - `renderFillsAllTenPlaceholders` (TPL-003): output has title, `SEV1`, state, URL, service names, Comms Lead and IC names, `10:15` next-update time, impact and current-state text; `missingPlaceholders` empty; no rows or events written (TPL-014).
  - `renderToleratesUnavailableContext` (TPL-041): `ContextReader` empty/throwing -> empty values, both names in `missingPlaceholders`, no exception.
  - `renderSuggestedUsesStateMapping` (TPL-004); `renderSuggestedOnClosedIncidentIsEmptyResult` -> `NotFoundException` (TPL-031, assumption G-23); explicit template of another state renders (TPL-055).
  - `adminEditsDefaultKeepsIsDefaultAndAudits` (TPL-009): `updatedAt` changes, one `AuditEvent(UPDATED)` with before/after.
  - `unknownPlaceholderInBodyOrTitleRejected` (TPL-020/021/022/AC14): `ValidationException` naming `incident.foo`; nothing saved.
  - `defaultCannotBeDeleted` -> `ConflictException`, still 12 (TPL-023, assumption G-22); non-default delete audits `DELETED` and lookup falls back (TPL-011).
  - `duplicateKeyConflicts` (TPL-024/025); foreign-org template -> `NotFoundException` (TPL-029).
  - API (`TemplateApiTest`): RSP can GET with `?state=RESOLVED&audience=EXTERNAL_CUSTOMER` (TPL-012); VWR GET -> 403 (TPL-027); RSP POST/PUT/DELETE -> 403 (TPL-026); invalid enum `state: "PIR"` -> 400 (TPL-028); render by VWR -> 403 (TPL-030); render on INC-R by RSP -> 404 (TPL-033).
- [ ] **Step 2: Run** `-Dtest=TemplateServiceTest,TemplateApiTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the entity, migration, `TemplateServiceImpl` (signatures from specs §4.1, `create` for non-default org templates only in MVP, `delete` refuses `isDefault`), seeder with specs-faithful default copy (one sensible body per state x audience using only known placeholders; external-customer copy contains no technical placeholders such as `{{currentState}}`), `TemplateValues` and controllers (`POST /incidents/{id}/updates/render` accepts `templateId` or `audience`, plus `extraVars`). RBAC via `OrgRolePort`, incident visibility via `IncidentAccessPort` before any data is read.
- [ ] **Step 4: Run** the two classes. Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): templates, defaults and rendering`.

---

### Task 5: Cadence policies and comms settings

Traces: FR-COM-02 config, FR-ADM-01, E2; specs §3.1 CadencePolicy/CommsSettings, §7 `/comms/cadence-policies`, `/comms/settings`; AC26; CFG-001-006, 020-028, 030-033, 035-038; SEC-004.

**Files:**
- Create: `internal/settings/CadencePolicyEntity.java`, `CadencePolicyRepository.java`, `CadencePolicySeeder.java`, `CadencePolicyServiceImpl.java` (implements the policy half of `CadenceService`), `CommsSettingsEntity.java`, `CommsSettingsServiceImpl.java`, `internal/web/CadencePolicyController.java`, `CommsSettingsController.java`
- Create: `db/migration/comms/V<ts>__comms_policy_settings.sql`
- Test: `CadencePolicyServiceTest`, `CommsSettingsServiceTest`, `ConfigApiTest`

**Interfaces:**
- Consumes: `IncidentLookup`-style severity list: add port `SeverityCatalog { List<SeverityRef> severities(OrgId); }` with `SeverityRef(SeverityId id, int rank, String name)` to `internal.port` (+ `FakeSeverities`); `StakeholderChannelPublisher.isChannelRefValid`.
- Produces: `CadencePolicyServiceImpl.policyFor(OrgId, SeverityId): CadencePolicyView` (used by Tasks 6, 7, 11); `CommsSettingsServiceImpl.emailListFor(OrgId, SeverityId): List<String>` and `broadcastChannel(OrgId): Optional<String>` (used by Task 8); `CadencePolicySeeder.seed(OrgId)` (SEV rank 1-4 defaults per Global Constraints; new severity -> null interval, G-29).

- [ ] **Step 1: Write failing tests.**
  - `defaultPoliciesSeeded` (CFG-001): SEV1 15/30, SEV2 15/60, SEV3 60/120, SEV4 null interval, lead 5, repeat 15.
  - `adminUpdatesPolicyAndAudits` (CFG-002): SEV2 -> first 10, interval 45, lead 3, repeat 10; one `AuditEvent(UPDATED)`.
  - `nullIntervalDisablesCadence` (CFG-003); boundary 1 and 1,440 accepted (CFG-030); 0, -1, 1,441 each -> `ValidationException` naming the field (CFG-021); lead >= interval accepted (CFG-031).
  - `unknownOrForeignSeverityNotFound` (CFG-026).
  - `settingsRoundTripAndAudit` (CFG-004/005): broadcast `#incidents`, SEV1 list `[a,b,c]@ex.test`; clearing broadcast to null allowed (CFG-035); empty list allowed (CFG-032).
  - `invalidEmailsRejected` (CFG-024): `not-an-email`, `a@`, `@b.c` -> `ValidationException` with entries in details, nothing saved; unknown severity key -> 400 (CFG-027); invalid channel ref (`isChannelRefValid` false) -> 400 (CFG-025); validator throwing -> email list change still saves, channel change refused with clear message, unchanged settings (CFG-036, assumption G-28); duplicates deduplicated case-insensitively on save (CFG-033).
  - API: RSP GET policies 200 (CFG-006), VWR 403 (CFG-028); RSP PUT policy/settings 403 with no audit (CFG-020/022/AC26); RSP/VWR GET settings 403 (CFG-023); other org's settings untouched (CFG-038).
- [ ] **Step 2: Run** `-Dtest=CadencePolicyServiceTest,CommsSettingsServiceTest,ConfigApiTest`. Expected: FAIL.
- [ ] **Step 3: Implement** entities, migration, services and controllers. Email validation with a simple RFC-5322-lite check; normalise to lower case on save.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): cadence policies and comms settings`.

---

### Task 6: Cadence arithmetic (pure)

Traces: specs §3.5 table 1; AC9, AC10; CAD-006, 009, 010, 012, 026, 051, 053, 060, 061, 064.

**Files:**
- Create: `internal/cadence/CadenceCalculator.java`, `CadenceState.java`
- Test: `CadenceCalculatorTest`

**Interfaces:**
- Produces: `CadenceState(Status status, Instant anchorAt, Instant lastStakeholderUpdateAt, Instant nextDueAt, Instant reminderSentAt, Instant overdueSince, Instant lastOverdueNoticeAt)` immutable with `with...` copies; `CadenceCalculator` (all `Instant`/`Duration` math, no clock):
  - `CadenceState onDeclared(Instant declaredAt, CadencePolicyView p)`
  - `CadenceState onStakeholderUpdate(CadenceState s, Instant publishedAt, Optional<Instant> authorNextUpdate, CadencePolicyView p)`
  - `CadenceState onSeverityChanged(CadenceState s, CadencePolicyView newPolicy)`
  - `CadenceState onResolvedOrClosed(CadenceState s)`; `CadenceState onReopened(Instant at, CadencePolicyView p)`
  - `boolean isOverdue(CadenceState s, Instant now)` strict `now > nextDueAt`
  - `Instant dueSoonAt(CadenceState s, CadencePolicyView p)`.

- [ ] **Step 1: Write failing tests** (times 2026-12-03 UTC):
  - `declaredSev1DueAtAnchorPlusFirstUpdate`: anchor 10:00 -> `nextDueAt` 10:15 (CAD-001); first null falls back to interval: SEV3 120 -> 12:00 (CAD-026); SEV4 -> `nextDueAt` null, status `ACTIVE` (CAD-014, G-41).
  - `stakeholderUpdateSetsIntervalAndClearsFlags`: 10:12 -> 10:42, `reminderSentAt` and `overdueSince` null (CAD-006); author 10:25 -> 10:25 (CAD-009); author exactly 10:42 accepted (CAD-053).
  - `severityRaiseRecalculatesFromLastUpdate`: SEV2 update 10:05 then SEV1 at 10:20 -> 10:35 (CAD-010); no update uses anchor: anchor 10:00 + 30 -> 10:30 (CAD-012); result in the past reports `isOverdue` true at once (CAD-011); change to a null-interval severity -> `nextDueAt` null, `overdueSince` null (CAD-013); two changes, last wins (CAD-061); on `STOPPED` stays stopped (CAD-064).
  - `overdueIsStrictlyGreater`: at 10:15:00 not overdue, at 10:15:01 overdue (CAD-051).
  - `reopenedUsesIntervalNotFirstUpdate`: 12:00 -> 12:30 (CAD-019/020).
  - `instantArithmeticAcrossDst`: 2027-03-14T06:50Z + 15 min = 07:05Z (CAD-060).
  - `dueSoonAt` = `nextDueAt` minus lead; lead longer than window yields a time before the anchor (caller sends at once, CAD-054, G-18).
- [ ] **Step 2: Run** `-Dtest=CadenceCalculatorTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the calculator as stateless methods over the immutable state.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): cadence calculator`.

---

### Task 7: IncidentCadence lifecycle, CadenceService and cadence REST

Traces: FR-COM-02; specs §3.1 IncidentCadence, §3.5, §5 `UpdateCadenceChanged`, §6, §7 cadence endpoints; AC9-AC11; CAD-001, 006-008, 010, 013-015, 018-023, 028, 041, 042, 044 (state part), 047, 052, 057, 058, 059, 063-065, 067; EVT-007, 030-032, 036, 038.

**Files:**
- Create: `internal/cadence/IncidentCadenceEntity.java`, `IncidentCadenceRepository.java`, `CadenceLifecycle.java`, `CadenceServiceImpl.java`, `internal/web/CadenceController.java`
- Create: `db/migration/comms/V<ts>__comms_incident_cadence.sql`
- Test: `CadenceLifecycleTest`, `CadenceApiTest`

**Interfaces:**
- Consumes: Task 5 `policyFor`; Task 6 `CadenceCalculator`; Task 2 `IncidentLookup`, `RoleHolders`.
- Produces: `CadenceLifecycle` (the entry points the event listeners in Task 14 and the update service call, all idempotent and org-scoped, each publishing `UpdateCadenceChanged` only when `nextDueAt`, interval or status actually changed):
  - `void onIncidentDeclared(OrgId, IncidentId, SeverityId, Instant declaredAt, UUID eventId)`
  - `void onSeverityChanged(OrgId, IncidentId, SeverityId newSeverity, Instant occurredAt, UUID eventId)`
  - `void onStateChanged(OrgId, IncidentId, String toState, boolean reopened, Instant occurredAt, UUID eventId)`
  - `void onStakeholderUpdatePublished(OrgId, IncidentId, Instant publishedAt, Optional<Instant> nextUpdateAt)`; technical updates never call it
  - `CadenceServiceImpl`: `status(IncidentId)` (`intervalMinutes, lastUpdateAt, nextDueAt, overdue, overdueSince`) and `activeForOrg(OrgId)`.

- [ ] **Step 1: Write failing tests.**
  - `declaredCreatesActiveCadence` (CAD-001): one row, `nextDueAt` 10:15, one `UpdateCadenceChanged(SEV1, 30, 10:15, ACTIVE)`; triage promotion anchors on `declaredAt` (CAD-021); redelivered `eventId` creates nothing new (CAD-057/067, EVT-036).
  - `stakeholderUpdateResetsAndEmitsChange` (CAD-006/007): 10:12 -> 10:42, flags cleared; at 10:20 while overdue -> 10:50, `overdue=false`; technical update changes nothing and emits nothing (CAD-008, EVT-007).
  - `severityChangeRecalculates` (CAD-010/011/013); resolved stays stopped (CAD-064).
  - `resolveStopsAndCloseStops` (CAD-015/018); `reopenRestartsFromReopenTime` incl. from PIR (CAD-019/020); stale older `IncidentStateChanged` after a re-open is ignored by `occurredAt` (CAD-059); severity event before declaration yields one row with the latest severity read live from `IncidentLookup` (CAD-058, G-20).
  - `policyChangeAppliesFromNextRecalculation` (CAD-065, G-21).
  - `sev4CadenceIsActiveWithNullDue` and `statusEndpointForSev4OverdueFalse` (CAD-014).
  - API: VWR GET `/incidents/INC-1/cadence` 200 with the five status fields (CAD-022); RSP GET `/comms/cadence/active` returns only ACTIVE incidents of the caller's org, stopped excluded, `INC-R` hidden from non-members (CAD-023/042, SEC-025); VWR on console 403 (CAD-040); non-member `INC-R` 404 (CAD-041); foreign incident 404 (CAD-047).
- [ ] **Step 2: Run** `-Dtest=CadenceLifecycleTest,CadenceApiTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Persist `CadenceState` columns; lifecycle methods run in one transaction with a pessimistic row lock per incident; dedupe by remembering last processed `occurredAt` per incident plus an `eventId` processed-set table for declared/severity/state events.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): incident cadence lifecycle and endpoints`.

---

### Task 8: Audience routing and routing preview

Traces: FR-COM-01, FR-COM-07, NFR-08; specs §3.3, §4.1 `previewRouting`; AC1-AC3; RTE-001-004, 006-009, 020-024, 030-034; PUB-043-047, 054; Review Focus 2.

**Files:**
- Create: `internal/update/RoutingPlanner.java`, `RoutingPlan.java`, `PlannedDelivery.java`
- Test: `RoutingPlannerTest`, `RoutingPreviewApiTest` (the controller lands in Task 12; this task tests the service method)

**Interfaces:**
- Consumes: `IncidentLookup` (live visibility and severity, never event-cached), `CommsSettingsServiceImpl.emailListFor`/`broadcastChannel`.
- Produces: `RoutingPlanner.plan(OrgId, IncidentSnapshot, UpdateAudience): RoutingPlan`; `PlannedDelivery(DeliveryTarget target, String recipient)`; `RoutingPlan(List<PlannedDelivery> deliveries, boolean restricted)` with `toPreview(): RoutingPreview`. Incident channel recipient = the incident id string (resolved to a Slack channel by `integrations`). `subscribers` is 0 in MVP.

- [ ] **Step 1: Write failing tests.**
  - `businessUpdateOnStandardIncidentFansOutToFiveTargets` (AC1/PUB-001 routing part): 1 `INCIDENT_CHANNEL`, 1 `BROADCAST_CHANNEL` (`#incidents`), 3 `EMAIL` (a, b, c @ex.test).
  - `technicalUpdateOnlyIncidentChannel` (AC2, RTE-022).
  - `restrictedSkipsBroadcastAndEmailLists` (AC3, RTE-003/023/033): only `INCIDENT_CHANNEL` even when `a@ex.test` belongs to a member.
  - `restrictedFlagTakenFromLiveIncident` (RTE-006/007/008/030/031): flips with the snapshot passed in, no cached state; no event consumption involved.
  - `emptyListOneAddressNoBroadcastCases` (PUB-043/044/045); duplicates and case-variants of an address produce one row (PUB-046, G-07).
  - `otherOrgBroadcastNeverUsed` (RTE-034).
  - `previewHasNoSideEffects` (RTE-001/002/004): restricted flag true and lists absent for INC-R; preview then Admin adds a fourth address -> `plan` at publish yields four (RTE-032).
  - `severityReadFromSameSnapshot` (PUB-054): a plan never mixes lists of two severities.
- [ ] **Step 2: Run** `-Dtest=RoutingPlannerTest`. Expected: FAIL.
- [ ] **Step 3: Implement** `RoutingPlanner` as a pure function over the snapshot and settings.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): audience routing planner`.

---

### Task 9: StatusUpdateService (publish, drafts, immutability, events)

Traces: FR-COM-01, FR-COM-07, FR-COM-08, NFR-07, NFR-08; specs §3.1 StatusUpdate/UpdateDelivery, §3.2, §4.1, §5 `StatusUpdatePublished`; AC1, AC2, AC5, AC6, AC12, AC19, AC21; PUB-001-013, 020-032, 040-042, 048-054; DRF-001-006, 020-028, 040-044; CAD-027, 028; CHT-001-003 (the `source = CHAT` path is the same code), CHT-020-022; EVT-002, 013, 014; Review Focus 1 and 5.

**Files:**
- Create: `internal/update/StatusUpdateEntity.java`, `UpdateDeliveryEntity.java`, `StatusUpdateRepository.java`, `UpdateDeliveryRepository.java`, `StatusUpdateServiceImpl.java`, `UpdateBodyRules.java`
- Create: `db/migration/comms/V<ts>__comms_updates_deliveries.sql` (unique `(update_id, target, recipient)`; `first_stakeholder` guarded by a partial unique index on `(incident_id) WHERE first_stakeholder_update`)
- Test: `StatusUpdateServiceTest` (`PostgresIntegrationTest`), `UpdateBodyRulesTest`

**Interfaces:**
- Consumes: Task 8 `RoutingPlanner`; Task 7 `CadenceLifecycle.onStakeholderUpdatePublished`; Task 4 nothing directly except template ownership check by org; `RequestContext` (common) for org and actor; ports for access.
- Produces: `StatusUpdateServiceImpl` implementing `StatusUpdateService` with the exact methods of specs §4.1 (`publishNow`, `saveDraft`, `editDraft`, `publish`, `discard`, `list`, `deliveries`, `previewRouting`; `retryFailedDeliveries` delegates to Task 10's `DeliveryService`). `UpdateBodyRules.validate(String body)` (1-4,000 code points).
- Publish transaction order: access check -> load incident -> validate -> insert update (`incidentStateAtPost` read at publish time, G-04) -> insert delivery rows from `RoutingPlan` as `PENDING` -> set `firstStakeholderUpdate` -> `CadenceLifecycle` call for business audience -> publish `StatusUpdatePublished` and `AuditEvent(CREATED)` (after commit). No SPI call in the transaction.

- [ ] **Step 1: Write failing tests.**
  - `publishNowBusinessCreatesPublishedUpdateWithFiveDeliveries` (PUB-001): `state PUBLISHED`, `publishedAt` = clock, `approvalState` not exposed beyond `NOT_REQUIRED`, `source WEB`, 5 `PENDING` rows, one `StatusUpdatePublished`, one `AuditEvent(CREATED)`; technical -> 1 row (PUB-002); deliveries empty for restricted except incident channel (PUB-013).
  - `authorSourceTemplateStateAndNextUpdateRecorded`: author = caller `UserActor(CL)` (PUB-009); `source API`/`CHAT` stored and in event (PUB-005, CHT-001/003); `templateId` stored (PUB-007); state `IDENTIFIED` captured (PUB-008); `nextUpdateAt` 10:30 stored and drives cadence (PUB-006); 10:43 with interval 30 at 10:12 -> `ValidationException` (PUB-030); `nextUpdateAt` revalidated when a draft is published late (DRF-043, G-05).
  - `bodyRules`: empty/null/4,001 -> `ValidationException` naming `body`; 1 and 4,000 accepted; 4,000 emoji accepted, 4,001 rejected (PUB-042, G-01); `UNICODE`, `XSS`, `SLACK_MENTION` stored and handed on unchanged (PUB-011/050/051); `OutboundMessage` always has non-empty `incidentUrl`, `title`, `body` (PUB-012).
  - `externalOrMissingAudienceRejected` (PUB-026/027 at service level via a null/unsupported value); template of another org -> `NotFoundException` (PUB-031).
  - `accessRules`: VWR publish/draft -> `ForbiddenException` with no side effects (PUB-020/021); non-member on INC-R, unknown and foreign incident -> `NotFoundException` (PUB-022/028/029); paged-in `PGD` (`canEdit` true) publishes (PUB-010).
  - `draftLifecycle` (DRF-001-005): draft has 0 deliveries and no event; edit audits before/after; audience change reroutes at publish; discard -> `DISCARDED`; draft never touches cadence (DRF-006).
  - `publishedIsImmutable` (AC6, DRF-020-024): edit, discard and re-publish -> `ConflictException`; `publishedAt` unchanged, no extra event/deliveries; discarded cannot be published; wrong incident -> 404 (DRF-026); VWR on edit/publish/discard 403 (DRF-027); unknown/foreign id 404 (DRF-028); `list` hides `DISCARDED` and shows drafts to editors only (DRF-044, G-06); `list(audience)` filter and time order (PUB-004).
  - `lifecycleStateGuards` (PUB-052/053): resolved incident publishes without restarting cadence; `CLOSED`/`DECLINED`/`DETECTED` -> `ConflictException` (G-03).
  - `firstStakeholderUpdateExactlyOnce` (CAD-027, AC12): technical false, first business true, second false; **concurrent** two business publishes (PUB-049) and **double submit** (PUB-048, G-02): both succeed as distinct updates, exactly one flagged first.
  - `concurrentDraftPublishOneWins` (DRF-040/041): one success, other `ConflictException`, one event, one delivery set.
  - `rollbackLeavesNothing` (DLV-030, EVT-013): forced failure after delivery insert leaves no rows, no events, and `FakePublisher`/`FakeSender` never called.
  - `publicStatusPageUpdateHasNoEffect` (CAD-028, AC21, EVT-014): no comms listener exists for statuspage events (assert no bean handles them); cadence untouched.
  - `chatSourceSameChecks` (CHT-020/021/022): mapped Viewer `ForbiddenException`, non-member on INC-R `NotFoundException`, invalid body `ValidationException`.
- [ ] **Step 2: Run** `-Dtest=StatusUpdateServiceTest,UpdateBodyRulesTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the entities, migration, `UpdateBodyRules` (`String.codePointCount`) and `StatusUpdateServiceImpl`. First-update flag: `INSERT ... ` with the partial unique index; on unique violation retry the insert with the flag false within the same publish (do not fail the request). Row lock on the incident's `IncidentCadence` serialises cadence updates; `lastStakeholderUpdateAt` keeps the later `publishedAt`.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): status updates with one-action fan-out`.

---

### Task 10: Delivery worker, retries and degraded mode

Traces: NFR-02, NFR-05; specs §3.2 UpdateDelivery, §4.1 `deliveries`/`retryFailedDeliveries`, §5 `StatusUpdateDeliveryFailed`; AC4; DLV-001-009, 020-025, 030-037; PUB-047; EVT-004; Review Focus 3.

**Files:**
- Create: `internal/delivery/DeliveryWorker.java`, `DeliveryService.java`, `BackoffSchedule.java`, `DeliveryDispatcher.java` (maps `DeliveryTarget` to the right SPI call)
- Test: `BackoffScheduleTest`, `DeliveryWorkerTest`, `DeliveryApiTest` (endpoints in Task 12; service-level here)

**Interfaces:**
- Consumes: Task 9 delivery rows (`PENDING`, plus new columns `attempts`, `next_attempt_at`, `first_attempt_at`, `last_error`, `sent_at` already in the migration); SPIs `StakeholderChannelPublisher`, `NotificationSender`.
- Produces: `BackoffSchedule.delayAfter(int attempts): Optional<Duration>` (30 s, 1, 2, 4, 8 min, ... doubling; empty once the next attempt would fall beyond 1 h after the first attempt); `DeliveryWorker.runOnce(): int` (claims due rows with `FOR UPDATE SKIP LOCKED` in batches, calls the dispatcher outside the claim transaction, records outcome, publishes `StatusUpdateDeliveryFailed`); `DeliveryService.retryFailed(StatusUpdateId): void` (re-queues `FAILED` and `GAVE_UP` rows only; `ConflictException` for drafts) and `list(StatusUpdateId): List<DeliveryView>`. The worker is triggered by `@Scheduled` (every 5 s) and by an after-commit hook from Task 9.

- [ ] **Step 1: Write failing tests.**
  - `backoffScheduleIsExponentialUpToOneHour` (DLV-005/033): delays 30 s, 60, 120, 240, 480, 960, 1,920 s; a next attempt past 1 h after first returns empty.
  - `successfulDeliveryMarksSent` (DLV-001): `PENDING -> SENT`, `attempts 1`, `sentAt` set, no failure event.
  - `slackDownUpdateStillPublished` (DLV-003/AC4): channel rows `FAILED` with `lastError`, one `StatusUpdateDeliveryFailed(willRetry = true)` per failed row, email rows `SENT`, update `PUBLISHED`; switching `FakePublisher` to OK and advancing 30 s -> `SENT`, `attempts 2` (DLV-004).
  - `permanentlyDownGivesUpAfterOneHour` (DLV-005/006/NFR-011): final failure event `willRetry = false`, row `GAVE_UP`, update state unchanged.
  - `nonRetryableGoesStraightToGaveUp` (DLV-020, G-11); `throwingSpiTreatedAsRetryable` with no exception to caller (DLV-021); partial email failure retries only that address (DLV-035); email down chat up (DLV-009); everything down (DLV-036).
  - `manualRetryOnlyFailedAndGaveUp` (DLV-007/008): `SENT` rows never re-sent; draft -> `ConflictException` (DLV-023).
  - `claimIsExclusive` (DLV-032/034/037): two workers over 500 rows attempt each row once per cycle; manual retry racing auto-retry makes one SPI call.
  - `crashBetweenCommitAndSendLosesNothing` (DLV-031): rows left `PENDING` are picked up by a fresh worker.
  - `recipientsAreSnapshot` (PUB-047): changing the settings list after publish does not change retry targets.
- [ ] **Step 2: Run** `-Dtest=BackoffScheduleTest,DeliveryWorkerTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Claim = `SELECT ... WHERE state IN (PENDING, FAILED) AND next_attempt_at <= :now FOR UPDATE SKIP LOCKED LIMIT :batch`, mark an `IN_FLIGHT` lease timestamp, commit, then send. Delivery is at-least-once (G-12). `willRetry` is true only when `BackoffSchedule` still returns a delay and the receipt is retryable.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): delivery worker with retry and degraded mode`.

---

### Task 11: Reminder and overdue scheduler

Traces: FR-COM-02, §10 adherence, E5, NFR-02; specs §3.5 timers, §5 `UpdateReminderSent`/`UpdateOverdue`; AC7, AC8, AC11, AC24; CAD-002-005, 016, 017, 024, 025, 043-046, 050, 051 (runtime), 052, 054-056, 062, 063, 066; EVT-005, 006; Review Focus 4.

**Files:**
- Create: `internal/cadence/ReminderScheduler.java`, `ReminderNotifier.java`, `ReminderRecipients.java`
- Create: `db/migration/comms/V<ts>__comms_reminder_columns.sql` (adds `resolved_reminder_due_at`, `resolved_reminder_sent_at`)
- Test: `ReminderSchedulerTest`, `ReminderNotifierTest`

**Interfaces:**
- Consumes: Task 7 repository/lifecycle, Task 6 calculator, Task 5 policies, ports `RoleHolders`, `UserDirectory`, SPI `NotificationSender`.
- Produces: `ReminderScheduler.tick(): void` (annotated `@Scheduled(fixedDelay = 30_000)`; claims `ACTIVE` rows that are due soon, overdue, or due for overdue-repeat, and `STOPPED`-by-resolve rows with an unsent resolved reminder, using `FOR UPDATE SKIP LOCKED`; re-reads state after claim); `ReminderRecipients.resolve(IncidentId, Kind): List<UserId>` (due-soon: Comms Lead else IC; overdue and repeat: Comms Lead and IC; role holders read from `RoleHolders` at fire time; deactivated users skipped, falling back to the IC, G-15); `ReminderNotifier.notify(List<UserId>, OutboundMessage): void` (chat DM, fall back to email, then SMS, when chat fails).
- Test support: `SchedulerTick.run()` calls `tick()` once synchronously.

- [ ] **Step 1: Write failing tests** (SEV1 `INC-1`, `CL` Comms Lead, `IC` IC, clock `MutableClock`):
  - `dueSoonAtTenTenToCommsLeadOnly` (CAD-002/AC7): `UpdateReminderSent(kind DUE_SOON, dueAt 10:15, recipientUserIds [CL])`, `reminderSentAt 10:10`, `timelineVisible()` false; none at 10:09:59 and exactly one for ticks between 10:10:00 and 10:11:00 (CAD-050).
  - `noCommsLeadFallsBackToIc` (CAD-005/AC8); handover to `RSP` at 10:08 -> reminder to `RSP` (CAD-024); deactivated lead skipped -> IC (CAD-043).
  - `overdueAtTenFifteenNotifiesBoth` (CAD-003): `overdueSince 10:15`, `UpdateOverdue(dueAt 10:15, SEV1, [CL, IC])` timeline visible; overdue boundary strict (CAD-051); no role holders -> flag with empty `notifiedUserIds`, no failure (CAD-046, G-16).
  - `overdueRepeatEveryFifteenMinutes` (CAD-004/062): repeats at 10:30, 10:45, 11:00 ... to both, each repeat a notice; episode recorded once per overdue episode (G-13); repeats stop after a business update (CAD-007).
  - `technicalUpdateKeepsOverdue` (CAD-045).
  - `chatDownFallsBackToEmail` (CAD-025): `UpdateReminderSent` still published once.
  - `resolvedStopsEverythingExceptOneResolvedReminder` (CAD-015/016/AC11): no `DUE_SOON`/`UpdateOverdue` after 10:20; exactly one `RESOLVED_UPDATE` reminder, never repeated; suppressed when a business update arrives first (CAD-017); cancelled by re-open (CAD-063); timer claimed then resolved before send sends nothing (CAD-044).
  - `leadLongerThanWindowSendsAtOnce` (CAD-054, G-18).
  - `restartAfterDowntime` (CAD-055/G-19): overdue fires once at 10:20 after downtime, missed due-soon not sent late, repeat stays on the 15-minute schedule.
  - `multiInstanceExactlyOnce` (CAD-056): three concurrent `tick()` callers produce one reminder and one event.
  - `fiftyIncidentsDueTogether` (CAD-066): 50 `UpdateOverdue` events within one minute of simulated time.
- [ ] **Step 2: Run** `-Dtest=ReminderSchedulerTest,ReminderNotifierTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** One query per timer kind, each `FOR UPDATE SKIP LOCKED`, processed row by row in its own transaction: re-read, recompute with the calculator, act, update marker columns, publish events after commit. The resolved reminder fires on the first tick at least 60 s after `RESOLVED` (assumption G-14).
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): reminder and overdue scheduler`.

---

### Task 12: REST endpoints for updates, routing preview, deliveries and tenant isolation

Traces: specs §7 incident-scoped update rows; AC4, AC19; PUB-003, 005, 023-025, 032; DRF endpoint cases; DLV-002, 007, 022, 024, 025; RTE-001, 020, 021, 024; SEC-001-003, 020-024; CHT via same controller.

**Files:**
- Create: `internal/web/StatusUpdateController.java`, `RoutingPreviewController.java`, `DeliveryController.java`, `internal/web/dto/` (`CreateUpdateRequest` with `publish` flag, `PatchUpdateRequest`), `ApiExceptionAdvice` stays in test scope (real mapping is in `firebreak-app`)
- Test: `UpdateApiTest`, `TenantIsolationApiTest`

**Interfaces:**
- Consumes: `StatusUpdateService`, `DeliveryService`, `CadenceService`, `RequestContext`.
- Produces: `GET/POST /incidents/{id}/updates`, `PATCH/DELETE /incidents/{id}/updates/{updateId}`, `POST .../publish`, `GET .../deliveries`, `POST .../deliveries/retry`, `GET .../routing-preview?audience=` (status codes: create 201, publish 200, discard 204, retry 202; spec silent, G-10).

- [ ] **Step 1: Write failing tests.**
  - `postWithPublishTrueReturns201AndSlackDownStillCreated` (AC4, DLV-003, PUB-001): response body has `state`, `publishedAt`, `source`.
  - `viewerListsAndSeesBothAudiences` (PUB-003, RTE-009, SEC-001); Responder reads deliveries (DLV-002, SEC-003); API key caller gets `source = API` (PUB-005).
  - `badInputGives400` (PUB-023/024/025/027/032): empty, missing, 4,001-char body, unknown audience `EVERYONE`, `publish: "yes"`, body as number; `ApiError` has `code, message, details[], traceId` and no stack trace (SEC-023); `?audience=' OR 1=1--` -> 400 (SEC-024).
  - `viewerForbiddenEverywhereItShouldBe` (PUB-020/021, DLV-022, RTE-020): 403.
  - `restrictedIncidentIs404ForNonMembersOnEveryEndpoint` (SEC-020, PUB-022, RTE-024, DLV-025): body never contains the title or update text; foreign-org user gets 404 on every endpoint (SEC-021, DLV-024).
  - `routingPreviewValidatesAudience` (RTE-021): missing or `EXTERNAL_CUSTOMER` -> 400.
  - `memberViewerOfRestrictedReadsUpdates` (SEC-002).
- [ ] **Step 2: Run** `-Dtest=UpdateApiTest,TenantIsolationApiTest`. Expected: FAIL.
- [ ] **Step 3: Implement** thin controllers: bean-validation on DTOs, delegate to services, no business logic. Ordering: resolve org and actor from `RequestContext`, check visibility (404) before role (403).
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): update, delivery and routing endpoints`.

---

### Task 13: Cross-cutting verification (audit, degraded mode, leakage, push marker)

Traces: NFR-02, NFR-05, NFR-07, NFR-08, §10 metrics data; AC4, AC5, AC12; NFR-001 (fakes), 003, 006, 007, 010, 011; EVT-002, 011; UI/NFR items needing a browser or load rig are explicitly not here.

**Files:**
- Test: `DegradedModeEndToEndTest`, `AuditCompletenessTest`, `RestrictedLeakageSweepTest`, `MetricsDataTest`, `PublishLatencyTest`
- Modify only if a test exposes a gap: the owning task's classes.

- [ ] **Step 1: Write the tests.**
  - `degradedModeEndToEnd` (NFR-001): Slack fake DOWN for a simulated 20 minutes, SEV1 declared, three web publishes all 201 and listed, reminders delivered by email, after recovery every delivery `SENT`.
  - `everyWriteIsAudited` (NFR-006/EVT-011): drive each service method that changes data and assert one `AuditEvent` per change with `entityType`, `entityId`, `action`, `before`, `after`, `actor`.
  - `restrictedLeakageSweep` (NFR-007): with INC-R content, call every comms endpoint as non-members and capture everything handed to the SPI fakes; INC-R title/body appear only in the incident-channel call.
  - `metricsDerivableFromEvents` (NFR-010, AC12): from captured events alone compute first stakeholder update time (via `firstStakeholderUpdate`) and cadence adherence (via `UpdateOverdue`) for 20 scripted incidents.
  - `publishLatencyIndependentOfRecipientCount` (NFR-003 at module level): 0, 100 and 5,000 email-list entries; publish call completes without any SPI call and the row count equals the recipients.
  - `exactlyOnePublishedEventPerUpdate` (EVT-002): drafts, discards, retries and renders emit none.
- [ ] **Step 2: Run** `./mvnw -pl firebreak-comms -am verify`. Expected: PASS, or fix the owning task if a test fails.
- [ ] **Step 3: Run the whole build** `./mvnw verify`. Expected: PASS including `ModuleStructureTest`.
- [ ] **Step 4: Commit** `test(comms): cross-cutting audit, degraded mode and leakage checks`.

---

### Task 14: Wire real upstream modules and listeners (blocked on other modules)

Traces: specs §6, §9; EVT-030-040, TPL-001 (org seeding trigger); CAD events; Global Constraints (dependency list).

**Blocked until** `admin.api`, `incident.api` (incl. `IncidentAccess`, `SeverityId`, `IncidentTypeId`, lifecycle events), `people.api` (`RoleAssignmentService.holderOf`), `context.api` (`ImpactService`, `CurrentStateService`) and `catalog.api` exist. Do not start before then; Tasks 1-13 deliver working, tested behaviour on fakes.

**Files:**
- Modify: `backend/firebreak-comms/pom.xml` (add Maven dependencies on `firebreak-admin`, `firebreak-catalog`, `firebreak-incident`, `firebreak-context`, `firebreak-people`)
- Create: `internal/adapter/` (one adapter per port: `IncidentLookup`, `IncidentAccessPort`, `OrgRolePort`, `SeverityCatalog`, `RoleHolders`, `ContextReader`, `UserDirectory`), `internal/listener/IncidentEventsListener.java`, `AdminEventsListener.java`
- Modify: replace placeholder `SeverityId`/`IncidentTypeId` in `api` with the `incident.api` types
- Test: `IncidentEventsListenerTest`, `AdapterWiringTest`, `ModuleStructureTest` (existing, must stay green)

**Interfaces:**
- Consumes: `CadenceLifecycle` (Task 7), `TemplateSeeder.seed`, `CadencePolicySeeder.seed`, `IncidentVisibilityChanged` needs no handler because routing reads live visibility (Task 8); `UserDeactivated` handled only to skip recipients (Task 11 already checks `UserDirectory.isActive`).
- Produces: `@ApplicationModuleListener` methods: `on(IncidentDeclared)` -> `onIncidentDeclared`; `on(IncidentSeverityChanged)` -> `onSeverityChanged`; `on(IncidentStateChanged)` -> `onStateChanged`; org-created listener -> both seeders.

- [ ] **Step 1: Write failing tests.** `IncidentEventsListenerTest.declaredSeverityStateEventsDriveCadence` (EVT-030/031/032: CAD-001, 010, 015, 019 through real events); `redeliveredEventIsNoOp` (EVT-036); `extraFieldsTolerated` (EVT-037); `foreignOrgEventAffectsOnlyThatOrg` (EVT-038); `failingListenerIsRedelivered` (EVT-039); `noPeopleOrContextListenersExist` (EVT-040); `newOrgGetsTwelveTemplatesAndFourPolicies` (TPL-001/CFG-001).
- [ ] **Step 2: Run** the listener tests. Expected: FAIL.
- [ ] **Step 3: Add the dependencies, adapters and listeners.** Confirm `ModuleStructureTest` still passes (comms uses only `api` packages of upstream modules).
- [ ] **Step 4: Run** `./mvnw verify`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(comms): wire upstream apis and event listeners`.

---

## Self-review (done)

- **Spec coverage (MVP):** FR-COM-01 (T8, T9, T10), FR-COM-02 (T5-T7, T11), FR-COM-03 (T3, T4), FR-COM-07 (T8, T9), FR-COM-08 (T2, T9), FR-ADM-01 (T4, T5), NFR-02 (T10, T13), NFR-07 (T13), NFR-08 (T12, T13); AC1-AC14, AC19, AC21, AC24, AC26 mapped; AC15-AC18, AC20, AC22, AC23, AC25 (approvals, subscriptions, AI) are the deferred v1/Later plans, AC25 is covered at service level by `source = CHAT` tests in T9.
- **Type consistency:** `CadenceLifecycle`, `RoutingPlanner.plan`, `DeliveryService`, `CadencePolicyServiceImpl.policyFor` and `CommsSettingsServiceImpl.emailListFor` are defined once and used by name in later tasks.
- **Not covered by tests in this plan:** frontend E2E (UI-001..015), load/accessibility/ZAP NFR runs (NFR-002, 004, 005 real poller, 008, 009, 012), push relay to clients (owned by `firebreak-app`).
