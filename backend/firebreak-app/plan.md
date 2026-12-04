# firebreak-app Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn the scaffolded `firebreak-app` (main class + `/actuator/health` + boundary test) into the MVP assembly: Clock, health/metrics groups, PostgreSQL + Flyway, `/api/v1` error mapping, security chain (API key, local-login session, one-time-link session), `RequestContext`, SSE stream with per-subscriber `canView` filtering and PostgreSQL `LISTEN/NOTIFY` fan-out, tightened architecture tests, and the F6 frontend nav rule.

**Architecture:** `firebreak-app` holds no product features. Cross-cutting code lives in sub-packages of `com.firebreak.app` (`config`, `web`, `security`, `stream`), none of which any other module may depend on. It consumes only the `api` packages of other modules (`common`, `admin.api`, `incident.api`). Real-time push sits behind one internal interface (`PushBroker`) so Redis can replace PostgreSQL later without touching modules (decision K1).

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0 (+ ArchUnit, test), Spring Security, Actuator + Micrometer Prometheus, PostgreSQL + Flyway, Testcontainers (PostgreSQL), JUnit 5 / AssertJ / MockMvc. Maven wrapper `backend/mvnw(.cmd)`.

**Spec:** `backend/firebreak-app/specs.md` (module spec), `backend/firebreak-app/test.md` (test cases `TC-APP-*`), `backend/firebreak-common/specs.md` §2-§3 (contracts), `requirement.md` v0.3 (NFR-01..03, 05..08, 12; §6 Public API), `docs/open-questions.md` (decisions A7, B1, B2, F6, K1, K2, K3).

## Global Constraints

- Paths are relative to the repo root `firebreak-app/`; backend module dir is `backend/firebreak-app/` (`APP/` below). Java sources: `APP/src/main/java/com/firebreak/app/...`; tests: `APP/src/test/java/com/firebreak/app/...`.
- Package root is `com.firebreak`. The module has no `api` package; nothing outside `app` may depend on it. Do not add classes to any area module or to `common` from this plan (see "Prerequisites").
- Use only `common` and other modules' `api` packages (common §3.2: `app` may depend on every module). No class named `*Controller` for a product resource (TC-APP-ARCH-014); only the stream endpoint is allowed.
- Modules never reference `PushBroker`, `NOTIFY` or SSE (TC-APP-FAN-003). Always inject `java.time.Clock`; no `Instant.now()` in main code (TC-APP-CLK-002).
- No secrets in any `application*.yml` (NFR-06, TC-APP-BOOT-010); DB URL, user and password come from env vars.
- `/api/v1` is the only API prefix. Errors are always `ApiError {code, message, details[], traceId}`; never a stack trace or class name in a body (NFR-06).
- Third-party connectors being down must never fail startup, liveness, readiness or the aggregate `/actuator/health` (NFR-02).
- v1 work (SSO session, break-glass) is out of scope here; see "Deferred".
- No commits unless asked. Every task ends with `backend\mvnw.cmd -pl firebreak-app -am verify` (full `verify` from `backend/` before sign-off, since TC-APP-ARCH-020 says single-module builds skip nothing for app but CI must run the whole tree).

## Review Focus

1. A request carrying both `Authorization: Bearer` and a session cookie must never yield a mixed `RequestContext` (Gap G1) -> Task 6 pins the precedence rule and tests TC-APP-AUTH-040.
2. A restricted incident's events must not reach non-members on any path: incident topic, org topic, other node, after access revoked or visibility changed -> Tasks 8-9 (TC-APP-STR-011/012/020/022, FAN-002).
3. A rolled-back transaction must produce no push; NOTIFY must carry ids only and stay under 8 KB -> Task 9 (TC-APP-STR-014, FAN-010/021).
4. Connector DOWN must not turn the aggregate health DOWN, while DB DOWN must turn readiness DOWN -> Task 3 (TC-APP-HLT-003/010).
5. Introducing a database must not break fresh clones without Docker-less runs of the scaffold tests -> Task 4 keeps one shared Testcontainers base class and updates `HealthEndpointTest`.
6. Unknown/unauthenticated/cross-tenant responses must not leak existence (401 vs 404 vs 403 rules) -> Tasks 5-6 (TC-APP-AUTH-041, ERR-022).

---

## Current status

Scaffold plan (`docs/superpowers/plans/2026-12-03-module-scaffold.md`) is implemented; `git log` has only the two docs commits, so the scaffold is uncommitted work-tree state.

**Exists**

- [x] `APP/pom.xml`: web + actuator, depends on common and all 12 area modules, test deps `spring-boot-starter-test`, `spring-modulith-starter-test`. (Covers spec §11 "Scaffold (done)".)
- [x] `FirebreakApplication` (`com.firebreak`), `application.yml` (app name; actuator exposes only `health`).
- [x] `HealthEndpointTest` (no DB; `/actuator/health` 200 + `UP`). Partial TC-APP-HLT-001/002, AC 3 (no connector yet to be unreachable).
- [x] `ModuleStructureTest`: `ApplicationModules.verify()` (TC-APP-ARCH-001, ARCH-010 to 012 behaviour), all 12 areas are modules, area root packages hold only `package-info` (ARCH-011). Parent POM enforces JDK 25.
- [x] `common` has only `DomainEvent { Instant occurredAt(); }`. Area modules (`admin`, `incident`, ...) contain only `package-info.java` for root/`api`/`internal`.

**Missing (everything else in specs.md)**

- No Spring Security, JDBC, Flyway, PostgreSQL, Testcontainers, Prometheus, ArchUnit-rule tests beyond the three above.
- No `Clock` bean, error mapping, `/api/v1` handling, security chain, `RequestContext` implementation, stream, `PushBroker`, health groups, profiles.
- Frontend: `frontend/apps/web/src/areas.tsx` still lists context, timeline and actions as top-level areas (violates F6); no Vitest; no stream client in `@firebreak/shared`.
- No `plan`-level CI/NFR harness.

### Prerequisites owned by other modules (not built here)

These types do not exist yet. App tasks that need them are marked **[needs X]**; build those tasks after the owner module lands the contract, or against a test stub in the app's test tree. Do not create them in `app`.

| Needed | Owner | Used by tasks |
|--------|-------|---------------|
| `common`: `OrgId`, `UserId`, `IncidentId`, `Actor` (`UserActor`, `SystemActor`, `IntegrationActor`), `RequestContext`, `FirebreakException` + `NotFoundException/ForbiddenException/ConflictException/ValidationException`, `ApiError`, `IncidentEvent`, `AuditEvent`, `DomainEvent.eventId()/orgId()` | common spec §2 | 5, 6, 7, 8, 9 |
| `admin.api.ApiKeyAuthenticator` (`Optional<ApiKeyPrincipal(orgId, apiKeyId, role)> authenticate(String rawKey)`), spec'd in admin §4 | admin | 6 |
| `admin.api`: session/one-time-link principal resolution and user active check (not specified, see ambiguity A) | admin | 6 |
| `incident.api.IncidentAccess.canView(IncidentId, UserId)` | incident | 8, 9 |
| A client-visible marker on events (common §3.6 says modules "mark" events as pushed; mechanism not specified, see ambiguity D) | common | 8 |

---

## Tasks

### Task 1: Architecture rules (ArchUnit)

Traces: spec §12 AC 1-2; TC-APP-ARCH-002, 003, 014, 020, 021; TC-APP-CLK-002; TC-APP-FAN-003; TC-APP-CTX-011. Independent of every prerequisite (rules use `allowEmptyShould(true)`).

**Files:**
- Create: `APP/src/test/java/com/firebreak/app/ArchitectureRulesTest.java`
- Modify: none (keep `ModuleStructureTest` as is).

**Interfaces:**
- Consumes: `com.firebreak.common.DomainEvent`; class files of all modules on the test classpath.
- Produces: rule set later tasks must keep green; a `Map<String, Set<String>> ALLOWED` literal copied from common §3.2.

- [ ] **Step 1: Write failing tests** (all in `ArchitectureRulesTest`, imported classes = `com.firebreak` without tests):
  - `eachModuleDependsOnlyOnAllowedModules` (ARCH-002/013/021): for each of the 12 areas, classes in `com.firebreak.<area>..` may only access `com.firebreak.<allowed>.api..`, own package, `common`, JDK, Spring. Matrix: admin={}, catalog={admin}, incident={admin,catalog}, context={admin,catalog,incident}, people={admin,catalog,incident,context}, comms={admin,catalog,incident,context,people}, statuspage={admin,catalog,incident,comms}, actions={admin,catalog,incident,people,context,comms,statuspage}, timeline={admin,incident,people,context,comms,statuspage,actions}, pir={admin,catalog,incident,people,context,actions,timeline}, reporting=all except integrations, integrations=all areas.
  - `eventsImplementDomainEvent` (ARCH-003): types in `..api.events..` implement `DomainEvent`; and implement `IncidentEvent` if they have an `incidentId()` method, with `SeatlessParticipationRecorded` the only exemption (K3). `IncidentEvent` check is added once common ships the interface (guard with `Class.forName`).
  - `noWallClockInMainCode` (CLK-002): no class calls `Instant.now()`, `LocalDateTime.now()`, `LocalDate.now()`, `ZonedDateTime.now()`, `OffsetDateTime.now()` without a `Clock` argument.
  - `appHoldsNoProductControllers` (ARCH-014): `@RestController`/`@Controller` classes in `com.firebreak.app..` reside only in `..app.stream..` and `..app.web..`.
  - `modulesDoNotKnowThePushBroker` (FAN-003): no class outside `com.firebreak.app..` depends on `com.firebreak.app..`.
  - `singleRequestContextImplementation` (CTX-011): exactly one non-test implementor of `RequestContext`, in `com.firebreak.app..` (allow zero until Task 7).
- [ ] **Step 2:** Run `backend\mvnw.cmd -pl firebreak-app -am test -Dtest=ArchitectureRulesTest` -> expected PASS on the empty modules (rules are guards). Prove each rule bites with one throwaway violation per rule (e.g. `Instant.now()` in a scratch class under `com.firebreak.app.config`); expected FAIL naming the class; remove it. For ARCH-010/011/012 repeat once with a temp import of `incident.internal` and a root-package class (existing `ModuleStructureTest` must fail).
- [ ] **Step 3:** Document TC-APP-ARCH-020 in the class Javadoc: single-module builds skip this test, CI runs full `verify`.
- [ ] **Step 4:** `backend\mvnw.cmd verify` -> `BUILD SUCCESS`.

### Task 2: UTC Clock bean

Traces: spec §4 (`java.time.Clock`); TC-APP-CLK-001, CLK-003; common §3 Clock.

**Files:**
- Create: `APP/src/main/java/com/firebreak/app/config/ClockConfig.java`
- Test: `APP/src/test/java/com/firebreak/app/config/ClockConfigTest.java`

**Interfaces:** Produces `@Bean java.time.Clock clock()` returning `Clock.systemUTC()`.

- [ ] **Step 1: Failing test** `exactlyOneUtcClockBean` (`ApplicationContextRunner` with `ClockConfig`): `context.getBeansOfType(Clock.class)` has size 1 and `getZone()` equals `ZoneOffset.UTC`.
- [ ] **Step 2:** Add `ClockConfig`. Run the test -> PASS.
- [ ] **Step 3 (CLK-003):** Add `serializationIsUtcRegardlessOfJvmZone`: set `TimeZone.setDefault("Asia/Kolkata")` in the test, serialise an `Instant` with the Boot `ObjectMapper`, assert it ends with `Z`. If it fails, set `spring.jackson.serialization.write-dates-as-timestamps=false` and `spring.jackson.time-zone=UTC` in `application.yml`; re-run.
- [ ] **Step 4:** `backend\mvnw.cmd -pl firebreak-app test`.

### Task 3: Actuator health groups, metrics, prometheus, closed endpoints

Traces: NFR-01, NFR-02, NFR-12; spec §7 table, §10, AC 3; TC-APP-HLT-001..004, 010..012, 020, 021; TC-APP-BOOT-003, 020; TC-APP-AUTH-042, 043 (metrics exposure part; security rules land in Task 6).

**Files:**
- Modify: `APP/pom.xml` (add `micrometer-registry-prometheus`), `APP/src/main/resources/application.yml`
- Create: `APP/src/main/java/com/firebreak/app/config/ConnectorHealthConfig.java`
- Test: `APP/src/test/java/com/firebreak/app/config/HealthGroupsTest.java` (extends the shared base from Task 4 once it exists; until then `@SpringBootTest` with `management.*` properties and stub indicators)

**Interfaces:**
- Produces config contract for `integrations`: connector health indicators are named `connector-<name>` and report `Status.DOWN`; app maps them (see Step 3). No dependency on `integrations`.

- [ ] **Step 1: Failing tests** (stub `HealthIndicator` beans `connector-slack`, `connector-pagerduty`, toggled by an `AtomicBoolean`):
  - `liveness_200_UP`, `readiness_200_UP` (HLT-001/002).
  - `aggregateStaysUpWithAllConnectorsDown` (HLT-003, BOOT-003): `/actuator/health` 200 `UP`; `/actuator/health/connectors` lists both as DOWN.
  - `connectorFlappingChangesOnlyItsGroup` (HLT-020, BOOT-020): toggle slack up/down with no restart; aggregate `UP` throughout, `connectors` group follows.
  - `healthExposesNoDetailsAnonymously` (HLT-011): body has no `components`, `details`, hostnames.
  - `otherActuatorEndpointsClosed` (HLT-012): `/actuator/env`, `/beans`, `/heapdump` return 404.
  - `prometheusServesTextFormat` (HLT-004): `/actuator/prometheus` 200, contains `jvm_memory_used_bytes` and `http_server_requests`.
- [ ] **Step 2:** `application.yml`: `management.endpoints.web.exposure.include: health,metrics,prometheus`; `management.endpoint.health.probes.enabled: true`; `show-details: never`; groups `readiness` (`readinessState,db`), `liveness` (`livenessState`), `connectors`.
- [ ] **Step 3:** `ConnectorHealthConfig`: keep connector failures out of the aggregate. Mechanism to implement: a `HealthContributorRegistry` post-processor that wraps every contributor named `connector-*` so it reports `Status("DEGRADED")` in the aggregate and its real status in the `connectors` group; custom status order `DOWN,OUT_OF_SERVICE,UP,DEGRADED,UNKNOWN`; HTTP mapping DEGRADED -> 200. (Ambiguity C: spec says "connector groups show DOWN separately".)
- [ ] **Step 4 (HLT-021, NFR-12):** add `monitoringDoesNotDependOnPaging`: with no bean from `people`/`integrations` paging beans loaded (test property excludes them or `@MockitoBean` absent), health and prometheus still answer. (Trivial now; keep as guard.)
- [ ] **Step 5 (HLT-010):** `readinessDownWhenDatabaseDown` -> add to Task 4 once Postgres is present (stop container, expect 503 DOWN).
- [ ] **Step 6:** run `backend\mvnw.cmd -pl firebreak-app test`.

### Task 4: PostgreSQL, Flyway, Testcontainers base, profiles

Traces: spec §1 (DB wiring), §11 MVP; NFR-01, NFR-06; TC-APP-BOOT-001, 002, 004, 010, 011, 021; HLT-010.

**Files:**
- Modify: `APP/pom.xml` (add `spring-boot-starter-jdbc`, `flyway-core`, `flyway-database-postgresql`, `postgresql` runtime; test: `spring-boot-testcontainers`, `testcontainers-postgresql`, `testcontainers-junit-jupiter`), `APP/src/main/resources/application.yml`, `APP/src/test/java/com/firebreak/HealthEndpointTest.java`
- Create: `APP/src/main/resources/application-region-a.yml`, `APP/src/main/resources/db/migration/` (empty until a module adds migrations; see ambiguity E), `APP/src/test/java/com/firebreak/app/PostgresIntegrationTest.java` (abstract base), `ApplicationBootTest.java`, `NoSecretsInConfigTest.java`
- Test: as listed

**Interfaces:**
- Produces `abstract class PostgresIntegrationTest` — `@SpringBootTest(RANDOM_PORT)` + one static `@Container PostgreSQLContainer` wired by `@ServiceConnection`. All later integration tests extend it.
- Config keys: `spring.datasource.url|username|password` read from `${FIREBREAK_DB_URL}`, `${FIREBREAK_DB_USER}`, `${FIREBREAK_DB_PASSWORD}`; `spring.flyway.locations: classpath:db/migration`; `failOnMissingLocations: false`.

- [ ] **Step 1: Failing tests**
  - `ApplicationBootTest.contextLoadsWithAllModules` (BOOT-001): context starts; every area module jar contributes (assert `ApplicationModules.of(FirebreakApplication.class)` size >= 13 and context has no startup errors).
  - `flywayAppliesMigrationsInOrder` (BOOT-002): `flyway_schema_history` has zero rows with `success = false` (add a test-only migration in `src/test/resources/db/migration` if no module ships one).
  - `failedMigrationStopsStartup` (BOOT-011): second context with a test migration `V999__bad.sql` (`SELECT * FROM missing_table`) -> `SpringApplicationBuilder.run` throws; readiness never UP.
  - `twoNodesShareMigrationsExactlyOnce` (BOOT-021): start two contexts concurrently on one DB; history has one row per version, both `/actuator/health/readiness` UP.
  - `regionProfileOverridesConfig` (BOOT-004): `spring.profiles.active=region-a` -> property `firebreak.region` equals `region-a`.
  - `NoSecretsInConfigTest` (BOOT-010, static): scan `application*.yml` on the classpath; fail on keys matching `(?i)(password|secret|token|api-?key)` unless the value is a `${...}` placeholder.
- [ ] **Step 2:** Implement pom, yml, profile, base class; **update `HealthEndpointTest` to extend `PostgresIntegrationTest`** (it currently relies on no DB).
- [ ] **Step 3:** Add `readinessDownWhenDatabaseDown` (HLT-010) from Task 3: `postgres.stop()`, poll `/actuator/health/readiness` -> 503 `DOWN`.
- [ ] **Step 4:** `backend\mvnw.cmd -pl firebreak-app verify` with Docker running (Docker 29.2.1 present locally).

### Task 5: Error mapping and `/api/v1` conventions  **[needs common]**

Traces: spec §4 (`FirebreakException` hierarchy), §7, AC 5; NFR-06, NFR-12; TC-APP-ERR-001..005, 010..013, 020..023; TC-APP-BOOT-005, 012.

**Files:**
- Create: `APP/src/main/java/com/firebreak/app/web/ApiExceptionHandler.java`, `web/TraceIdFilter.java`, `web/ApiErrorSanitizer.java`
- Modify: `application.yml` (logging pattern includes `%X{traceId}`)
- Test: `APP/src/test/java/com/firebreak/app/web/ApiExceptionHandlerTest.java` (MockMvc, test-only controller in `src/test` throwing each exception), `ApiErrorSanitizerTest.java`

**Interfaces:**
- `@RestControllerAdvice class ApiExceptionHandler` mapping: `NotFoundException`->404, `ForbiddenException`->403, `ConflictException`->409, `ValidationException`->400 (field names in `details[]`), `HttpMessageNotReadableException`->400, `HttpMediaTypeNotSupportedException`->415, `NoResourceFoundException`/`NoHandlerFoundException`->404, `Exception`->500 with generic message. Body `ApiError(code, message, details, traceId)`.
- `TraceIdFilter`: reads/creates `traceId`, puts it in MDC, echoes `X-Trace-Id`; handler copies it into `ApiError`.
- `String ApiErrorSanitizer.sanitize(String)`: masks bearer tokens, 32+ char hex/base64 strings, emails.

- [ ] **Step 1: Failing tests** (assert status + body fields `code`, `message`, `details`, `traceId` non-blank): ERR-001/002/003 (404/403/409); ERR-004 (400, `details` contains `"title"` for a `@Valid` failure) and ERR-023 (emoji field value round-trips as valid UTF-8); ERR-010 (NPE -> 500, body contains neither `NullPointerException` nor `at com.`); ERR-011 (`{` body -> 400); ERR-012 (`text/plain` -> 415, Ambiguity G5 assumption); ERR-013 (`GET /api/v1/nope` -> 404 `ApiError`); BOOT-012 (`GET /api/incidents` -> 404 `ApiError`); ERR-021 (exception message `"token sk_live_ABCDEF..."` -> sanitised); ERR-020 (`traceId` in body equals MDC value captured by a `ListAppender` log line for the 500).
- [ ] **Step 2:** Implement; run tests -> PASS.
- [ ] **Step 3 (ERR-005, ERR-022, BOOT-005):** record integration cases, blocked until area modules expose endpoints: parametrised test hitting one resource per module expecting 404 `ApiError`, restricted incident for non-member -> 404 (module's duty, app only maps). Leave as `@Disabled("needs module endpoints")` with the reason; enable per module.
- [ ] **Step 4:** `backend\mvnw.cmd -pl firebreak-app test`.

### Task 6: Security filter chain (API key + local-login session + one-time link) **[needs common, admin.api]**

Traces: spec §2 NFR-06/07/08, §6 Public API, §7.1 (MVP rows), AC 4, AC 10; decisions B1, A7; TC-APP-AUTH-001..005, 009, 010, 020..028, 032..034, 040..041, 042, 043, 047; TC-APP-STR-010 (401 part).

**Files:**
- Modify: `APP/pom.xml` (add `spring-boot-starter-security`; test: `spring-security-test`)
- Create: `APP/src/main/java/com/firebreak/app/security/SecurityConfig.java`, `ApiKeyAuthenticationFilter.java`, `SessionPrincipalAdapter.java`, `FirebreakAuthentication.java`, `ApiErrorAuthenticationEntryPoint.java`, `ApiErrorAccessDeniedHandler.java`, `InternalNetworkMatcher.java`
- Modify: `application.yml` (`firebreak.security.internal-cidrs`, session timeout)
- Test: `APP/src/test/java/com/firebreak/app/security/ApiKeyAuthenticationFilterTest.java` (unit, stub `ApiKeyAuthenticator`), `SecurityChainTest.java` (MockMvc, stubs), `SecurityChainIntegrationTest.java` (real `admin`, extends `PostgresIntegrationTest`)

**Interfaces:**
- `record FirebreakAuthentication(OrgId orgId, Actor actor, AuthMethod method)` as the Spring `Authentication` principal; `enum AuthMethod { SESSION, ONE_TIME_LINK, API_KEY }`.
- `ApiKeyAuthenticationFilter`: parses `Authorization: Bearer <key>` (exactly two tokens, non-empty), calls `ApiKeyAuthenticator.authenticate`, on hit sets `FirebreakAuthentication(orgId, IntegrationActor("api-key:"+apiKeyId), API_KEY)`.
- `SessionPrincipalAdapter`: the only place that reads the session set by `admin` `/auth/login` and `/auth/login-link/{token}` and turns it into `FirebreakAuthentication`; rechecks the user is still active on every request (AUTH-033).
- Filter chain rules: `permitAll`: `/actuator/health/**`, `/auth/**` (admin's own endpoints; see ambiguity A), `/error`; `/actuator/metrics`, `/actuator/prometheus` only from `InternalNetworkMatcher` (else 403); everything under `/api/v1/**` authenticated; CSRF cookie repository for session auth, ignored when `method == API_KEY`; headers: HSTS, `X-Content-Type-Options: nosniff`, frame deny, CSP.
- **Precedence decision (G1):** if an `Authorization` header is present it alone decides; invalid bearer -> 401, never falls back to the cookie.

- [ ] **Step 1: Failing unit tests** (`ApiKeyAuthenticationFilterTest`): valid key -> context `orgA` + actor `api-key:<id>` (AUTH-003); `Bearer` empty, `Basic xyz`, `Bearer a b` -> 401 `ApiError` (AUTH-021); unknown and revoked key (both `Optional.empty()`) -> identical 401 body and status (AUTH-022/023; assert same body, do not assert timing in unit tests); both cookie session (orgA) and bearer (orgB) -> principal is orgB only, never mixed (AUTH-040).
- [ ] **Step 2: Failing MockMvc tests** (`SecurityChainTest`): no credentials on `/api/v1/incidents` -> 401 with `ApiError` body (AUTH-020, AC 4; `/api/v1/stream` too, STR-010); session POST without CSRF -> 403 `ApiError` (AUTH-032); with CSRF -> 2xx (AUTH-009); bearer POST without CSRF -> 2xx (AUTH-010); every response carries the four security headers (AUTH-047); `/actuator/health` unauthenticated 200 (AUTH-042); `/actuator/metrics` from `203.0.113.5` -> 403, from `10.0.0.1` -> 200 (AUTH-043); a one-time-link session reading the incident list gets 200 with Viewer view (AUTH-005), and a state change on an incident it holds no grant for -> 403 `ApiError` (AUTH-027, AC 10; the 403 comes from `incident.api`, app only maps).
- [ ] **Step 3:** Implement filter, entry point, access-denied handler, `SecurityConfig`. Run -> PASS.
- [ ] **Step 4: Integration tests** (real `admin`, once `admin` ships login and API keys; mark `@Disabled` with the reason until then): password + TOTP Admin session works (AUTH-001); Responder without TOTP (AUTH-002); one-time-link session acts in `I1` (AUTH-004); wrong password / wrong TOTP / password-only Admin -> 401 with no session (AUTH-024/025/026); link reuse rejected (AUTH-028); user deactivated mid-session -> 401 (AUTH-033); expired session -> 401 `ApiError` (AUTH-034); API key of `orgB` on `orgA` incident -> 404 (AUTH-041).
- [ ] **Step 5:** `backend\mvnw.cmd -pl firebreak-app test`.

### Task 7: `RequestContext` implementation (decision K2)  **[needs common]**

Traces: spec §4, NFR-07, NFR-08; TC-APP-CTX-001..004, 010, 011, 020, 021.

**Files:**
- Create: `APP/src/main/java/com/firebreak/app/security/SecurityRequestContext.java`
- Test: `APP/src/test/java/com/firebreak/app/security/SecurityRequestContextTest.java`, `RequestContextEchoIntegrationTest.java`

**Interfaces:**
- `@Component class SecurityRequestContext implements RequestContext` — `OrgId orgId()` and `Actor actor()` read from `SecurityContextHolder`'s `FirebreakAuthentication`. Outside an authenticated request it throws `IllegalStateException("No request context")` (never null). It is the only `RequestContext` implementation (Task 1 rule).

- [ ] **Step 1: Failing unit tests:** session user -> `orgId`/`UserActor` match (CTX-001); API-key authentication -> `IntegrationActor("api-key:<id>")` (CTX-002); one-time-link -> provisional user actor (CTX-003); no authentication, called on a plain thread -> `IllegalStateException`, not null org (CTX-010).
- [ ] **Step 2:** `contextDoesNotLeakBetweenConcurrentRequests` (CTX-020): MockMvc, two users, 1,000 interleaved requests on a thread pool to a test-only echo endpoint; each response equals its own caller.
- [ ] **Step 3:** Implement. Run -> PASS. Task 1 `singleRequestContextImplementation` now has exactly one hit.
- [ ] **Step 4 (CTX-004, CTX-021):** integration cases enabled once an area module publishes `AuditEvent`/uses `@ApplicationModuleListener`: audit event carries non-null actor for each auth method; async listener's actor equals the event's actor, not a stale thread-local (Gap G4: actor travels on the event, `RequestContext` is never read in listeners).
- [ ] **Step 5:** `backend\mvnw.cmd -pl firebreak-app test`.

### Task 8: Stream core: `PushBroker`, topics, in-memory broker, SSE endpoint, access filter  **[needs common, incident.api]**

Traces: NFR-03, NFR-05, NFR-08, FR-DEC-07; spec §6, §7, AC 6; decision K1 seam; TC-APP-STR-001..006, 010..014, 020..025, TC-APP-FAN-020, 022; event-contract table in test.md §3.

**Files:**
- Create under `APP/src/main/java/com/firebreak/app/stream/`: `PushMessage.java`, `Topic.java`, `PushBroker.java`, `InMemoryPushBroker.java`, `SubscriptionRegistry.java`, `StreamAccessFilter.java`, `StreamController.java`, `ClientVisibleEventRelay.java`, `StreamHeartbeat.java`
- Test: `APP/src/test/java/com/firebreak/app/stream/TopicTest.java`, `StreamAccessFilterTest.java`, `StreamControllerTest.java`, `ClientVisibleEventRelayTest.java`, `StreamIntegrationTest.java`

**Interfaces:**
- `record Topic(Kind kind, UUID id)` with `Kind { INCIDENT, ORG }`; `static Topic parse(String)` accepts `incident:{uuid}` / `org:{uuid}`, throws `ValidationException` otherwise; `String wire()`.
- `record PushMessage(UUID eventId, Topic topic, OrgId orgId, String eventType, String payloadRef)` (ids and a reference only, never the full event; Ambiguity D/F).
- `interface PushBroker { void publish(PushMessage m); void subscribe(Consumer<PushMessage> localDelivery); }` — `InMemoryPushBroker` delivers synchronously to listeners on the same JVM; used in tests and as seam proof (FAN-022).
- `GET /api/v1/stream?topics=incident:{id},org:{id}` (SSE, `text/event-stream`), subscribe set fixed per connection; SSE `id:` = `eventId`; heartbeat comment every 15 s (STR-026).
- `StreamAccessFilter.boolean mayReceive(FirebreakAuthentication, PushMessage)`: cross-org -> false; ORG topic -> own org only and, for messages whose source incident is restricted, `IncidentAccess.canView` must be true (STR-012); INCIDENT topic -> `canView` re-checked **per message** (STR-020/021/022). API-key actors: Ambiguity B.
- `ClientVisibleEventRelay`: `@ApplicationModuleListener` on client-visible events only (marker per ambiguity D); builds a `PushMessage` and calls `PushBroker.publish`; dedupes by `eventId` per subscriber via a bounded cache (test.md §3 redelivery row, Assumption). `AuditEvent` and `SeatlessParticipationRecorded` are never relayed.

- [ ] **Step 1: Failing unit tests**
  - `TopicTest`: parse valid `incident:<uuid>` / `org:<uuid>`; reject `incident:`, `foo:1`, `incident:not-a-uuid`, 300-char string.
  - `StreamAccessFilterTest` (stub `IncidentAccess`): own-org standard incident -> true; restricted non-member -> false (STR-011); restricted member -> true (STR-004); org topic + restricted source incident non-member -> false (STR-012); `orgA` user on `org:orgB`/`incident:I3` -> false (STR-013); access revoked between two messages -> second false (STR-020); visibility toggles RESTRICTED->STANDARD true (STR-021) and back false (STR-022).
  - `ClientVisibleEventRelayTest`: marked event -> one `publish`; unmarked -> none (STR-005); `AuditEvent` -> none; redelivered same `eventId` -> delivered once (Gap G6 assumption).
- [ ] **Step 2: Failing controller tests** (`MockMvc` async + `InMemoryPushBroker`): unauthenticated -> 401 (STR-010); subscribing `incident:I1` receives the event published for it (STR-001); `org:orgA` receives org message (STR-002); API key client streams (STR-003); malformed `topics` -> 400 `ApiError`; unauthorised topic subscription is accepted but silent (no error confirming existence, STR-011/013); expired session closes the emitter (STR-024); heartbeat emitted when idle.
- [ ] **Step 3: Failing integration tests** (`StreamIntegrationTest`, real DB, after-commit semantics): message pushed only after commit and carries the event id (STR-006); rolled-back transaction -> no message (STR-014); burst of 1,000 events on one incident delivered in commit order with none dropped (STR-025); same node publishes and listens -> exactly once (FAN-020, via `InMemoryPushBroker` here; repeated in Task 9 for Postgres); stream tests run unchanged against a test-double broker (FAN-022).
- [ ] **Step 4:** Implement with `SseEmitter` (one per connection, per-connection bounded queue; slow consumers are dropped, not blocked). Last-Event-ID (STR-023, Gap G6): decision, **no server replay in MVP**; on reconnect the server sends an initial `resync` event so the client refetches. Document in `StreamController` Javadoc.
- [ ] **Step 5:** `backend\mvnw.cmd -pl firebreak-app test`.

### Task 9: PostgreSQL LISTEN/NOTIFY `PushBroker` (decision K1)  **[needs Task 4, Task 8]**

Traces: NFR-01, NFR-03, NFR-05; spec §7 "Multi-node fan-out", AC 6 and 8; TC-APP-FAN-001, 002, 010, 011, 020, 021; TC-APP-STR-014 (after commit).

**Files:**
- Create under `APP/src/main/java/com/firebreak/app/stream/`: `PostgresPushBroker.java`, `NotifyPayload.java`, `NotifyListenerLoop.java`
- Modify: `application.yml` (`firebreak.stream.broker: postgres` default; `in-memory` for tests), `ClientVisibleEventRelay` (publish after commit)
- Test: `NotifyPayloadTest.java` (unit), `PostgresPushBrokerIntegrationTest.java` (two app contexts, one Testcontainers DB)

**Interfaces:**
- Channel `firebreak_push`. `NotifyPayload.encode(PushMessage, String nodeId): String` -> compact JSON `{n:nodeId, e:eventId, t:"incident:<uuid>", o:orgUuid, k:eventType, r:payloadRef}`; `decode(String)`. Hard cap: encoded size < 7,900 bytes UTF-8 (below PostgreSQL's 8,000-byte NOTIFY limit); oversize `payloadRef` is rejected with `IllegalArgumentException`.
- `PostgresPushBroker implements PushBroker`: `publish` runs `SELECT pg_notify('firebreak_push', ?)` on the committing connection (so NOTIFY fires only on commit, STR-014); a dedicated non-pooled connection runs `LISTEN` on a daemon thread; messages whose `n` equals this node's id are ignored because local delivery already happened (FAN-020). Every node applies `StreamAccessFilter` itself before pushing to its browsers (FAN-002).
- `NotifyListenerLoop`: on connection loss, reconnect with backoff (1 s -> 30 s cap), increment Micrometer counter `firebreak.push.listen.reconnects` and log a gap warning (FAN-011, NFR-12; Gap G6: clients refetch via the `resync` event).

- [ ] **Step 1: Failing unit tests (`NotifyPayloadTest`):** payload for a message with a 50 KB `payloadRef` is rejected, never truncated silently (FAN-010); payload built from max-length ids and a ref sized to 7,899 bytes is accepted and round-trips (FAN-021); payload contains no event body field.
- [ ] **Step 2: Failing integration tests** (two `ApplicationContext`s, same DB, browser stub = SSE client on node B): event committed on A reaches the B subscriber in <= 2 s (FAN-001); non-member on B does not receive restricted `I2` (FAN-002); publisher node delivers exactly once (FAN-020); killing the LISTEN backend (`pg_terminate_backend`) -> reconnects, next event delivered, reconnect counter incremented (FAN-011).
- [ ] **Step 3:** Implement `PostgresPushBroker`, loop, payload. Run -> PASS.
- [ ] **Step 4:** Ensure Task 1 rule `modulesDoNotKnowThePushBroker` still passes. `backend\mvnw.cmd -pl firebreak-app verify`.

### Task 10: Frontend composition rule F6 and shared stream client

Traces: spec §8, AC 11, decision F6; TC-APP-FE-001..004. Frontend only; backend interfaces untouched.

**Files:**
- Modify: `frontend/apps/web/src/areas.tsx`, `frontend/apps/web/src/App.tsx` (routes), `frontend/apps/web/package.json` (add `vitest`, `@testing-library/react`, `jsdom`, `test` script)
- Create: `frontend/apps/web/src/areas.test.tsx`, `frontend/packages/shared/src/stream.ts` (+ `index.ts` export), `frontend/packages/shared/src/stream.test.ts`

**Interfaces:**
- `areas` lists only org-level areas: incidents, people, catalog, comms, status page, reporting, admin, integrations (plus pir if kept as org-level; Ambiguity H). Context, timeline and actions become tabs on the incident page, routed as `/incidents/:id/context|timeline|actions` (existing `features/context|timeline|actions` pages are reused as tab content).
- `@firebreak/shared`: `openStream(topics: string[], onMessage: (m: StreamMessage) => void, opts?): StreamHandle` over `EventSource('/api/v1/stream?topics=...')`; handles `resync` by calling an `onResync` callback.

- [ ] **Step 1: Failing tests:** `areas.test.tsx` — no entry whose `path` is `context`, `timeline` or `actions` (FE-002, AC 11); entries include incidents, catalog, reporting, status page, admin (FE-001); route `/incidents/abc/timeline` renders the incident page with the Timeline tab selected (FE-003). `stream.test.ts` — `@firebreak/shared` exports `openStream`; a grep-style test fails if `new EventSource` appears under `apps/web/src/features` (FE-004).
- [ ] **Step 2:** Run `npm --prefix frontend/apps/web test` -> FAIL on current `areas.tsx`.
- [ ] **Step 3:** Implement the nav change, tab routing and `openStream`. Run -> PASS; `npm --prefix frontend run build` succeeds.

### Task 11: NFR and security harness (after modules are wired)

Traces: NFR-02, NFR-03, NFR-05, NFR-06, NFR-07, NFR-08; AC 7 and 8; TC-APP-NFR-001..010, TC-APP-STR-026. Not part of `mvnw verify`; run in CI/staging.

**Files:**
- Create: `APP/src/test/nfr/k6/stream-500-viewers.js`, `stream-two-nodes.js`, `authz-sweep.js`, `brute-force.js`; `APP/src/test/nfr/README` is NOT created (put run commands in the script header comments).

**Interfaces:** Each script exits non-zero when its pass criterion fails.

- [ ] **Step 1:** `stream-500-viewers.js`: 500 SSE viewers on one incident, 1 event/s for 10 min; fail if p95 commit-to-browser >= 2 s or any message lost (NFR-002, AC 7).
- [ ] **Step 2:** `stream-two-nodes.js`: same, viewers split across two nodes, writes on node A; fail if p95 on node B >= 2 s (NFR-003, AC 8).
- [ ] **Step 3:** `authz-sweep.js`: iterate every `/api/v1/**` route from the OpenAPI/route list: no auth -> 401, wrong org -> 404, restricted non-member -> 404 (NFR-008). `brute-force.js`: 100 failed logins -> throttled per `admin` policy (NFR-010, Gap G2).
- [ ] **Step 4:** Record the remaining manual/ops items in the script headers, not as code: Toxiproxy degraded-mode run (NFR-005), region failover (NFR-006), OWASP ZAP baseline + dependency check (NFR-007), TLS < 1.2 refusal at the edge (AUTH-048), audit coverage sweep (NFR-009), proxy buffering (STR-026).

---

## Deferred (not planned in detail)

- **v1, §7.1 / FR-ADM-03:** SSO session authenticates (TC-APP-AUTH-006); break-glass login for Admin/Responder, Viewer refusal, no-TOTP refusal, 403 for every role with `breakGlassEnabled=false`, audit + admin notice (AUTH-007/008/029/030/031/046; AC 9; decision B2). Add a `FirebreakAuthentication` flag `breakGlass` and test cases then; blocked on Gap G3.
- **Later:** Redis `PushBroker` (K1); EU/US residency profiles (NFR-08).

## Open questions / spec ambiguities found

- A. Spec §4 says `RequestContext` uses "`admin.api` lookups", but admin's spec only defines `ApiKeyAuthenticator`; the API that turns a session or one-time-link token into org, actor and "user still active" is undefined. Also unclear whether admin's `/auth/**` is served at `/auth/**` or `/api/v1/auth/**` (admin spec lists it unprefixed; common §3.6 says `/api/v1`).
- B. `IncidentAccess.canView(IncidentId, UserId)` takes a `UserId`, but API-key callers are `IntegrationActor`. How stream and REST access apply to API keys (role from the key, no per-user membership?) is unspecified.
- C. test.md HLT-003 wants connector groups "DOWN separately" while the aggregate stays UP; the `connector-*` naming and the DEGRADED-wrapping mechanism in Task 3 are this plan's choice, to be agreed with `integrations`.
- D. "Client-visible" marking (common §3.6, event catalog "app push") has no defined mechanism (marker interface vs. annotation vs. registry), and NOTIFY's "payload reference" needs an event store the spec does not define (Modulith event publication registry arrives only with persistence). Needs a common-side decision before Task 8/9 finish; org-topic events also need a way to learn whether the source incident is restricted.
- E. Where Flyway migrations live (one `db/migration` in app vs. per-module folders) and who owns the first schema is unspecified; Task 4 assumes `classpath:db/migration` aggregated across jars.
- F. Gap G1 (cookie vs bearer precedence), G5 (415/405/406), G6 (resume/dedupe) are resolved here by assumption (bearer wins; standard Spring codes; no replay plus `resync`). G2-G4 stay with `admin`/event design.
- G. Spec §9 lists "Spring Security" and ArchUnit but the app POM has neither declared (ArchUnit currently arrives transitively via Modulith test starter).
- H. F6 lists which areas are org-level (incidents, catalog, reports, status page, admin) but not where people, comms, pir, integrations go.
