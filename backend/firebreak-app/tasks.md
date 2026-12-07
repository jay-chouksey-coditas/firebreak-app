# firebreak-app — Tasks

Application assembly: Clock, health/metrics, PostgreSQL + Flyway, `/api/v1` error mapping, security chain, `RequestContext`, SSE stream with `LISTEN/NOTIFY` fan-out, architecture tests, F6 frontend nav rule. No product features.

Sources: `requirement.md` (NFR-01/02/03/05/06/07/08/12, §6 Public API, FR-DEC-07), `backend/firebreak-app/specs.md`, `backend/firebreak-app/plan.md`, `backend/firebreak-app/test.md` (TC-APP-*).

## Status snapshot

Exists (scaffold): `pom.xml` (web, actuator, all 12 modules, test starters), `FirebreakApplication`, `application.yml` (health only exposed), `HealthEndpointTest` (no DB), `ModuleStructureTest` (verify, areas are modules, no root-package types).

Missing: Spring Security, JDBC/Flyway/PostgreSQL/Testcontainers/Prometheus; `Clock` bean; error mapping; security chain; `RequestContext` impl; stream and `PushBroker`; health groups; profiles; extra ArchUnit rules; frontend F6 nav fix (`areas.tsx` still lists context/timeline/actions), Vitest, stream client; NFR harness.

## Prerequisites / cross-module dependencies

- `firebreak-common` (see `firebreak-common/tasks.md`): ids, `Actor`, `RequestContext`, exceptions, `ApiError`, `IncidentEvent`, `AuditEvent`, `DomainEvent.eventId()/orgId()`. Needed by APP-T05..T09. Until then use test stubs in app test tree; never create them in app.
- `admin.api.ApiKeyAuthenticator` (T06); admin session / one-time-link principal resolution and user-active check (undefined, ambiguity A) (T06).
- `incident.api.IncidentAccess.canView(IncidentId, UserId)` (T08, T09).
- Client-visible event marker (undefined, ambiguity D) (T08).
- Provides to others: `Clock` bean, `ApiError` mapping, `RequestContext` implementation, `connector-<name>` health-indicator naming contract for `integrations`, stream endpoint and `@firebreak/shared` stream client. No other module may depend on `com.firebreak.app..`.

## Tasks

- [x] **APP-T01 Architecture rules (ArchUnit)** [MVP]
  - Requirements: NFR-08 boundary rules, spec §12 AC1-2.
  - Depends on: none (rules use `allowEmptyShould(true)`).
  - Deliverables: `ArchitectureRulesTest` with allowed-dependency matrix, events implement `DomainEvent`/`IncidentEvent` (K3 exemption), no wall clock, no product controllers in app, nothing depends on `app..`, single `RequestContext` implementor.
  - Tests: TC-APP-ARCH-002, 003, 014, 020, 021; CLK-002; FAN-003; CTX-011.
  - Done when: `backend\mvnw.cmd -pl firebreak-app -am test -Dtest=ArchitectureRulesTest` passes and each rule is shown to bite with a throwaway violation; `backend\mvnw.cmd verify` green.
  - Done: Built on common's rules plus `AppRules` (fixtures under `archfixtures/app`). Test class is `ArchitectureRulesTest`. `EventRules` has one documented exception: the stream relay uses a plain `@TransactionalEventListener(fallbackExecution = true)` on purpose.

- [x] **APP-T02 UTC Clock bean** [MVP]
  - Requirements: common §3 Clock convention.
  - Depends on: none.
  - Deliverables: `app/config/ClockConfig` (`Clock.systemUTC()`); `ClockConfigTest` incl. JSON `Z` output under non-UTC JVM zone (Jackson props if needed).
  - Tests: TC-APP-CLK-001, CLK-003.
  - Done when: `mvnw -pl firebreak-app test` passes.
  - Done: Existing `ClockConfig` verified and extended with `ClockConfigTest`.

- [x] **APP-T03 Actuator health groups, metrics, Prometheus, closed endpoints** [MVP]
  - Requirements: NFR-01, NFR-02, NFR-12.
  - Depends on: APP-T02 (soft); APP-T04 base class once present.
  - Deliverables: `micrometer-registry-prometheus`; `application.yml` exposure (health, metrics, prometheus), liveness/readiness/connectors groups, `show-details: never`; `ConnectorHealthConfig` (wraps `connector-*` as DEGRADED in aggregate, real status in `connectors` group); `HealthGroupsTest`.
  - Tests: TC-APP-HLT-001..004, 010..012, 020, 021; BOOT-003, 020; AUTH-042/043 (exposure part).
  - Done when: `mvnw -pl firebreak-app test` passes: aggregate UP with all connectors DOWN, other actuator endpoints 404.
  - Done: Probes, `readiness = readinessState + db`, `connectors` group wrapped by a `HealthEndpointGroupsPostProcessor` (Boot has no `connector-*` wildcard). Metrics/prometheus restricted to `firebreak.security.internal-cidrs`.

- [x] **APP-T04 PostgreSQL, Flyway, Testcontainers base, profiles** [MVP]
  - Requirements: NFR-01, NFR-06 (no secrets in config); spec §1/§11 DB wiring.
  - Depends on: none.
  - Deliverables: JDBC, Flyway, PostgreSQL, Testcontainers deps; env-var datasource config; `application-region-a.yml`; `db/migration/`; abstract `PostgresIntegrationTest`; `ApplicationBootTest`, `NoSecretsInConfigTest`; `HealthEndpointTest` moved onto the base class; readiness-down-on-DB-stop test (HLT-010).
  - Tests: TC-APP-BOOT-001, 002, 004, 010, 011, 021; HLT-010.
  - Done when: `mvnw -pl firebreak-app verify` passes with Docker running; failed migration stops startup.
  - Done: Deviation: tests use in-process H2 (PostgreSQL mode), not Testcontainers (no Docker, jars not cached). Region profile `region-a`. Failed-migration and shared-migration (two nodes) tests included. Real-PG tests are env-gated (see T09).

- [x] **APP-T05 Error mapping and `/api/v1` conventions** [MVP] [needs common]
  - Requirements: NFR-06, NFR-12; spec §4, AC5.
  - Depends on: common (exceptions, `ApiError`); overlaps CMN-T06.
  - Deliverables: `ApiExceptionHandler` (404/403/409/400/415, unknown route 404, 500 generic), `TraceIdFilter` (MDC + `X-Trace-Id`), `ApiErrorSanitizer`; per-module 404 cases left `@Disabled` until endpoints exist.
  - Tests: TC-APP-ERR-001..005, 010..013, 020..023; BOOT-005, 012.
  - Done when: `mvnw -pl firebreak-app test` passes; no stack trace or class name in any error body.
  - Done: `ApiExceptionHandler` extended (TraceIdFilter, ApiErrorSanitizer, 400 for body validation). Compatible with catalog's `CatalogExceptionAdvice` (422). ERR-005/022 and BOOT-005 `@Disabled` placeholders not added.

- [x] **APP-T06 Security filter chain (API key, local-login session, one-time link)** [MVP] [needs common, admin.api]
  - Requirements: NFR-06, NFR-07, NFR-08, §6 Public API; decisions B1, A7; AC4, AC10.
  - Depends on: APP-T05; common; `admin.api`.
  - Deliverables: `spring-boot-starter-security`; `SecurityConfig`, `ApiKeyAuthenticationFilter`, `SessionPrincipalAdapter`, `FirebreakAuthentication` (`AuthMethod`), 401/403 `ApiError` handlers, `InternalNetworkMatcher`; CSRF for sessions only; security headers; bearer-wins precedence (G1). Integration tests `@Disabled` until `admin` ships login/API keys.
  - Tests: TC-APP-AUTH-001..005, 009, 010, 020..028, 032..034, 040..041, 042, 043, 047; STR-010 (401 part).
  - Done when: `mvnw -pl firebreak-app test` passes (unit + MockMvc chain tests); unauthenticated `/api/v1/**` returns 401 `ApiError`.
  - Done: Bearer-only stateless chain (CSRF off, no cookies); one-time-link sessions are ordinary sessions. Added `admin.api.SessionAuthenticator` + `SessionPrincipal` (impl in admin.internal) so app need not touch admin internals. Public list is guarded by a drift test against admin's `@Public` mappings. Enrolment-only sessions limited to `/api/v1/auth/`.

- [x] **APP-T07 `RequestContext` implementation (K2)** [MVP] [needs common]
  - Requirements: NFR-07, NFR-08; AC (single implementation).
  - Depends on: APP-T06, common `RequestContext`, APP-T01.
  - Deliverables: `security/SecurityRequestContext` (reads `FirebreakAuthentication`; `IllegalStateException` outside a request); unit and 1,000-request concurrency tests; async/audit integration cases enabled when a module publishes `AuditEvent`.
  - Tests: TC-APP-CTX-001..004, 010, 011, 020, 021.
  - Done when: `mvnw -pl firebreak-app test` passes; APP-T01 single-implementor rule has exactly one hit.
  - Done: `SecurityRequestContext` is the single `RequestContext` implementor; 1000-request concurrency test. API-key access to incidents is left to the future incident adapter.

- [x] **APP-T08 Stream core: `PushBroker`, topics, in-memory broker, SSE endpoint, access filter** [MVP] [needs common, incident.api]
  - Requirements: NFR-03, NFR-05, NFR-08, FR-DEC-07; spec §6, §7; K1 seam.
  - Depends on: APP-T04, APP-T06; common `IncidentEvent`; `incident.api.IncidentAccess`; client-visible marker decision.
  - Deliverables: `stream/` `Topic`, `PushMessage`, `PushBroker`, `InMemoryPushBroker`, `SubscriptionRegistry`, `StreamAccessFilter` (per-message `canView`), `StreamController` (`GET /api/v1/stream`, heartbeat, resync on reconnect, no replay), `ClientVisibleEventRelay` (dedupe by `eventId`; never `AuditEvent`/`SeatlessParticipationRecorded`).
  - Tests: TC-APP-STR-001..006, 010..014, 020..025; FAN-020, 022.
  - Done when: `mvnw -pl firebreak-app test` passes; restricted-incident events never reach non-members; rolled-back tx pushes nothing.
  - Done: SSE via `SseEmitter`, per-message access filter, heartbeat + credential re-check each heartbeat (revocation cut-off within one interval), `resync` on connect, no replay. Marker is `admin.api.events.PushedToClients`. `incident.api.IncidentAccess` does not exist yet, so app owns the `IncidentVisibility` port with a fail-closed default; swap in the adapter when incident ships.

- [x] **APP-T09 PostgreSQL LISTEN/NOTIFY `PushBroker` (K1)** [MVP]
  - Requirements: NFR-01, NFR-03, NFR-05; spec §7 multi-node fan-out; AC6, AC8.
  - Depends on: APP-T04, APP-T08.
  - Deliverables: `PostgresPushBroker` (`pg_notify` on committing connection, channel `firebreak_push`), `NotifyPayload` (< 7,900 bytes, ids only), `NotifyListenerLoop` (backoff reconnect, `firebreak.push.listen.reconnects` counter); `firebreak.stream.broker` config; two-context integration test.
  - Tests: TC-APP-FAN-001, 002, 010, 011, 020, 021; STR-014.
  - Done when: `mvnw -pl firebreak-app verify` passes: event on node A reaches node B in <= 2 s, publisher node delivers once, `modulesDoNotKnowThePushBroker` still green.
  - Done: `PostgresPushBroker` (pg_notify `firebreak_push`, dedicated LISTEN connection, backoff, counter `firebreak.push.listen.reconnects`, gap -> resync). Payload 7,900-byte limit rejects rather than truncates. Real-PG integration test runs only when `FIREBREAK_TEST_PG_URL` is set (passed locally on PG 17); skipped in the default build. Tests use `firebreak.stream.broker=in-memory`.

- [~] **APP-T10 Frontend composition rule F6 and shared stream client** [MVP]
  - Requirements: decision F6; spec §8, AC11; NFR-03 (client side).
  - Depends on: none (stream client coordinates with APP-T08 wire format).
  - Deliverables: `areas.tsx` with org-level areas only; `/incidents/:id/context|timeline|actions` tab routes; `openStream` in `@firebreak/shared/src/stream.ts` (`resync` callback); Vitest + Testing Library setup; `areas.test.tsx`, `stream.test.ts`.
  - Tests: TC-APP-FE-001..004.
  - Done when: `npm --prefix frontend/apps/web test` and `npm --prefix frontend run build` pass.
  - Partial: org-level nav + incident tabs (`areaNav.ts`, `IncidentTabs.tsx`, `/incidents/:id/timeline|context|actions`), shared `openStream` (fetch-based SSE since EventSource cannot send Authorization; reconnect, resync, dedupe, 401 stops) with `node --test` tests, and an FE-004 scan. Deferred: Vitest/Testing-Library render tests (installing them was denied in this session; add `vitest`, `jsdom`, `@testing-library/react` then port the FE-003 render check).

- [ ] **APP-T11 NFR and security harness** [later: CI/staging, not part of `mvnw verify`]
  - Requirements: NFR-02, 03, 05, 06, 07, 08; AC7, AC8.
  - Depends on: APP-T08, APP-T09 and wired modules.
  - Deliverables: k6 scripts under `src/test/nfr/k6/` (`stream-500-viewers.js`, `stream-two-nodes.js`, `authz-sweep.js`, `brute-force.js`); manual/ops items (Toxiproxy, failover, ZAP, TLS, audit sweep, proxy buffering) recorded in script headers.
  - Tests: TC-APP-NFR-001..010, STR-026.
  - Done when: each script exits non-zero on failed criterion (p95 < 2 s, no lost messages, authz sweep 401/404).

## Requirement coverage

| Requirement | Tasks |
|---|---|
| NFR-01 (availability, multi-region) | APP-T03, T04, T09 |
| NFR-02 (degraded mode) | APP-T03, T11 |
| NFR-03 (< 2 s updates) | APP-T08, T09, T10, T11 |
| NFR-05 (500 viewers) | APP-T08, T09, T11 |
| NFR-06 (TLS/OWASP/no secrets) | APP-T04, T05, T06, T11 |
| NFR-07 (audit actor) | APP-T06, T07, T11 |
| NFR-08 (API-level access) | APP-T01, T06, T07, T08, T11 |
| NFR-12 (independent monitoring) | APP-T03, T05 |
| §6 Public API (API key auth) | APP-T06 |
| FR-DEC-07 (restricted incidents in stream) | APP-T08, T09 |
| Decisions B1, A7 / K1 / K2 / F6 | T06 / T08, T09 / T07 / T10 |

Gaps: none among specs §2 IDs. Specs §12 AC9 (break-glass, B2) and v1 SSO have no task (deferred). Specs §2 does not list FR-DEC-07 or F6 but plan covers them.

## Out of scope / deferred

- v1: SSO session authentication (AUTH-006); break-glass login for SSO-enforced orgs (AUTH-007/008/029/030/031/046, AC9, B2; blocked on Gap G3).
- Later: Redis `PushBroker` (K1); EU/US data-residency profiles (NFR-08).

## Open items

- A: undefined `admin.api` for session / one-time-link principal and user-active check; `/auth/**` vs `/api/v1/auth/**` prefix.
- B: how `canView(IncidentId, UserId)` applies to API-key (`IntegrationActor`) callers.
- C: `connector-*` DEGRADED-wrapping health design to agree with `integrations`.
- D: no mechanism for "client-visible" event marker or NOTIFY payload reference store; needs a common-side decision before APP-T08/T09 finish.
- E: Flyway migration location/ownership; F: assumptions for G1 (bearer wins), G5, G6 (no replay plus `resync`); G: Spring Security/ArchUnit not yet declared in POM; H: F6 placement of people, comms, pir, integrations.
- Overlap with common plan: ClockConfig (APP-T02 vs CMN-T05), ApiExceptionHandler (APP-T05 vs CMN-T06), dependency matrix rules (APP-T01 vs CMN-T09). Also the matrices differ slightly (APP-T01 omits `common` and `app` rows; admin listed as `{}` vs `{common}`).
