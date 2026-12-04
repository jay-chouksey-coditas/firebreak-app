# firebreak-app — Test Plan

**Module:** `firebreak-app` (`com.firebreak`) — application assembly
**Source:** `backend/firebreak-app/specs.md`, `backend/firebreak-common/specs.md` §3, `requirement.md` v0.3
**Status:** Draft
**Date:** 2026-12-03

---

## 1. Scope and approach

**Under test**

- Application assembly and startup (`FirebreakApplication`, profiles, config).
- Security filter chain: local login session (password + TOTP), one-time sign-in link session (provisional paged users), API key, SSO session [v1], break-glass local login on SSO-enforced orgs [v1].
- `RequestContext` implementation (resolves `OrgId` and `Actor`).
- `FirebreakException` → HTTP mapping and `ApiError` body (`code`, `message`, `details[]`, `traceId`).
- Single UTC `Clock` bean.
- Real-time stream (`GET /api/v1/stream`, SSE first) with per-subscriber `IncidentAccess.canView` filtering and multi-node fan-out via PostgreSQL `LISTEN/NOTIFY` behind `PushBroker` (decision K1).
- Actuator health (liveness/readiness, per-connector health groups), metrics and Prometheus endpoints.
- Architecture tests: `ModuleStructureTest` (Spring Modulith + ArchUnit), allowed-dependency matrix (common §3.2), event-type rules (common §3.3).
- Frontend composition rule (decision F6): incident-scoped areas are tabs, not top-level nav.

**Out of scope**

- Product behaviour of the area modules (each has its own `test.md`). Here they are exercised only through the cross-cutting contracts (auth, errors, stream relay).
- Infrastructure choices (region pair, DNS, CDN) — verified by ops runbooks, not by this suite.

**Test levels**

| Level | Tooling | Used for |
|-------|---------|----------|
| Unit | JUnit 5 | `RequestContext` resolution logic, exception mapper, NOTIFY payload builder |
| Architecture | Spring Modulith `ApplicationModules.verify()`, ArchUnit | Module boundaries, dependency matrix, event rules |
| Integration | `@SpringBootTest` + Testcontainers PostgreSQL | Security chain, Flyway, stream, LISTEN/NOTIFY, health groups |
| API | MockMvc / RestAssured | Status codes and `ApiError` bodies |
| E2E/UI | Playwright / Vitest on `areas.tsx` | Navigation rule F6, stream client |
| NFR | Gatling or k6, chaos (Toxiproxy) | Latency, 500 viewers, multi-node, degraded mode |

**Test ID scheme:** `TC-APP-<AREA>-NNN`. Areas: `BOOT`, `AUTH`, `CTX`, `ERR`, `CLK`, `STR`, `FAN`, `HLT`, `ARCH`, `FE`.

**Fixtures**

- Orgs: `orgA` (Free, local login), `orgB` (Paid, SSO-enforced, `breakGlassEnabled=false`), `orgC` (Paid, SSO-enforced, `breakGlassEnabled=true`).
- Users per org: Admin (TOTP enrolled), Responder (with and without TOTP), Viewer, provisional paged user (one-time link, grant on incident `I1` only), deactivated user.
- API keys: valid, revoked, expired (if expiry is supported by `admin`), key of another org.
- Incidents: `I1` STANDARD, `I2` RESTRICTED with members {Responder}, `I3` in `orgB`.
- Stubbed `admin.api` (`ApiKeyAuthenticator`, user/org lookups) and `incident.api.IncidentAccess` for unit tests; real modules for integration tests.
- Fixed `Clock` for deterministic timestamps; two app nodes sharing one PostgreSQL for fan-out tests.
- Connector stubs (Slack, PagerDuty, Jira, …) that can be switched to "unreachable".

---

## 2. Test cases

### 2.1 Application boot and configuration

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-BOOT-001 | Context starts with all modules | Testcontainers PostgreSQL | Start `FirebreakApplication` | Context loads; every area module's beans present; no errors in log | Integration | §1, §9 |
| TC-APP-BOOT-002 | Flyway migrations run on start | Empty DB | Start app | All migrations applied in order; `flyway_schema_history` has no failed rows | Integration | §11 MVP |
| TC-APP-BOOT-003 | Startup with every third-party unreachable | All connector stubs down | Start app | App starts; readiness UP | Integration | §10, NFR-02 |
| TC-APP-BOOT-004 | Profiles load region-specific config | `SPRING_PROFILES_ACTIVE=region-a` | Start app | Region config values applied; no secrets read from `application.yml` | Integration | NFR-01, NFR-06 |
| TC-APP-BOOT-005 | API served under `/api/v1` | App running | `GET /api/v1/<any module resource>` with valid key | Route resolves under `/api/v1` | API | §1 |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-BOOT-010 | No secrets in `application.yml` | Repo checkout | Scan `application*.yml` for keys/passwords/tokens | None found; secrets come from env/KMS | Unit (static) | NFR-06 |
| TC-APP-BOOT-011 | Failed migration stops startup | Migration with SQL error | Start app | Startup fails fast with clear error; no partial readiness UP | Integration | §11 |
| TC-APP-BOOT-012 | Unversioned API path not served | App running | `GET /api/incidents` (no `v1`) | 404 `ApiError` | API | §1 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-BOOT-020 | Connector becomes reachable after start | Slack down at start, up later | Start app, then bring Slack up | No restart needed; Slack health group turns UP | Integration | NFR-02 |
| TC-APP-BOOT-021 | Two nodes start against same DB | Two nodes, fresh DB | Start both concurrently | Migrations applied exactly once (Flyway lock); both nodes UP | Integration | NFR-01 |

### 2.2 Authentication — security filter chain

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-AUTH-001 | Local login with password + TOTP (Admin) | `orgA` Admin with TOTP | `/auth/login` email+password, then TOTP | Session cookie issued; `/api/v1/**` requests succeed | Integration | §7.1, B1 |
| TC-APP-AUTH-002 | Local login without TOTP for non-enrolled Responder | Responder without TOTP | Login with email+password | Session issued, no TOTP step | Integration | §7.1, B1 |
| TC-APP-AUTH-003 | API key authenticates | Valid key for `orgA` | `Authorization: Bearer <key>` on `/api/v1/**` | 2xx; `RequestContext.orgId = orgA`, actor = API key actor | API | §7.1, §6 Public API |
| TC-APP-AUTH-004 | One-time sign-in link session can act in granted incident | Provisional user with grant on `I1` | Open link; act on `I1` (e.g. change state) | Session created; action succeeds | Integration | §7.1, A7 |
| TC-APP-AUTH-005 | One-time link session can view per Viewer role | Provisional user | Read org-level incident list | 200; data visible as a Viewer would see it (restricted incidents excluded) | Integration | §7.1, A7 |
| TC-APP-AUTH-006 | [v1] SSO session authenticates | `orgB` SSO configured | Complete SAML/OIDC flow | Session issued; `/api/v1/**` succeeds | Integration | §7.1, FR-ADM-03 |
| TC-APP-AUTH-007 | [v1] Break-glass login for Admin | `orgC`, Admin with TOTP | Local login password + TOTP | Session issued, marked break-glass; `AuditEvent` written; admins notified | Integration | §7.1, B2, AC |
| TC-APP-AUTH-008 | [v1] Break-glass login for Responder | `orgC`, Responder with TOTP | Local login password + TOTP | Session issued, marked break-glass; audit entry written | Integration | §7.1, B2, AC |
| TC-APP-AUTH-009 | CSRF accepted with valid token on session request | Logged-in session | State-changing POST with valid CSRF token | 2xx | API | NFR-06 |
| TC-APP-AUTH-010 | API key requests exempt from CSRF | Valid key | POST without CSRF token | 2xx | API | NFR-06 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-AUTH-020 | No credentials | — | `GET /api/v1/incidents` without cookie/header | 401 with `ApiError` body | API | AC |
| TC-APP-AUTH-021 | Malformed bearer header | — | `Authorization: Bearer` (empty), `Basic xyz`, `Bearer a b` | 401 `ApiError` each | API | AC |
| TC-APP-AUTH-022 | Revoked API key | Key revoked in `admin` | Call `/api/v1/**` | 401 `ApiError` | API | §7.1 |
| TC-APP-AUTH-023 | Unknown API key | — | Random 64-char key | 401; response time not distinguishable from revoked key | API | NFR-06 |
| TC-APP-AUTH-024 | Wrong password | Admin | Login with wrong password | 401; no session; no hint whether email exists | Integration | B1, NFR-06 |
| TC-APP-AUTH-025 | Wrong TOTP | Admin with TOTP | Correct password, wrong TOTP | 401; no session | Integration | B1 |
| TC-APP-AUTH-026 | Admin cannot skip TOTP | Admin with TOTP | Call `/api/v1/**` after password step only | 401 | Integration | B1 |
| TC-APP-AUTH-027 | One-time link session acts in incident without grant | Provisional user, grant on `I1` only | Change state on another incident | 403 `ApiError` | API | A7, AC |
| TC-APP-AUTH-028 | One-time link reused | Link already used | Open link again | Rejected (401/expired); no new session | Integration | A7 |
| TC-APP-AUTH-029 | [v1] SSO-enforced, break-glass off: local login refused for every role | `orgB` | Local login as Admin, Responder, Viewer | 403 for each | Integration | B2, AC |
| TC-APP-AUTH-030 | [v1] Break-glass on: Viewer refused | `orgC` | Local login as Viewer | 403; no session | Integration | B2, AC |
| TC-APP-AUTH-031 | [v1] Break-glass without TOTP | `orgC`, Responder without TOTP | Password only | Refused; no session | Integration | §7.1, B2 |
| TC-APP-AUTH-032 | Session request without CSRF token | Logged-in session | State-changing POST without token | 403 `ApiError` | API | NFR-06 |
| TC-APP-AUTH-033 | Deactivated user session | User deactivated after login | Next `/api/v1/**` call | 401 | Integration | §7.1 |
| TC-APP-AUTH-034 | Expired session | Session past expiry | Call API | 401 `ApiError` | Integration | §7.1 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-AUTH-040 | Both cookie and bearer present for different orgs | Session `orgA`, key `orgB` | Send both | Deterministic precedence (documented); never a mixed `RequestContext` | API | Gap G1 |
| TC-APP-AUTH-041 | Key of org B used against org A resource id | Key `orgB` | `GET /api/v1/incidents/{I1 of orgA}` | 404 (no cross-tenant existence leak) | API | NFR-08 |
| TC-APP-AUTH-042 | `/actuator/health` needs no auth | — | Unauthenticated GET | 200 health only, no details | API | §7 |
| TC-APP-AUTH-043 | `/actuator/metrics` from public network | External IP | GET | Refused (403/404); allowed from internal network | Integration | §7 |
| TC-APP-AUTH-044 | TOTP code reused in same window | Admin | Login twice with same TOTP code | Second use rejected (Assumption: replay protection) | Integration | B1, Gap G2 |
| TC-APP-AUTH-045 | TOTP clock skew ±1 step | Admin | TOTP from previous 30 s step | Accepted per configured window; ±2 steps rejected (Assumption) | Unit | B1, Gap G2 |
| TC-APP-AUTH-046 | [v1] Break-glass flag toggled off mid-session | `orgC` break-glass session open | Admin sets `breakGlassEnabled=false` | Existing break-glass session behaviour as specified (Gap G3) | Integration | B2 |
| TC-APP-AUTH-047 | Security headers present | — | Any response | HSTS, `X-Content-Type-Options: nosniff`, frame-deny, CSP present | API | NFR-06 |
| TC-APP-AUTH-048 | TLS < 1.2 refused | Edge config | Connect with TLS 1.0/1.1 | Handshake fails | NFR | NFR-06 |

### 2.3 RequestContext implementation

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-CTX-001 | Session resolves org and actor | Responder session | Call endpoint that echoes context | `OrgId`, `Actor` = that user | Integration | §4, K2 |
| TC-APP-CTX-002 | API key resolves org and key actor | Valid key | Same | `OrgId` of key; `Actor` identifies the key | Integration | §4 |
| TC-APP-CTX-003 | One-time link resolves provisional user | Provisional session | Same | `Actor` = provisional user | Integration | A7 |
| TC-APP-CTX-004 | Every authenticated request has an Actor for audit | Any auth method | Mutating call in any module | Resulting `AuditEvent` carries non-null actor | Integration | NFR-07 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-CTX-010 | Context unavailable outside a request | — | Call `RequestContext` from a non-request thread without context | Clear error, not a null org | Unit | K2, Gap G4 |
| TC-APP-CTX-011 | Only one `RequestContext` implementation | — | ArchUnit: implementations of `RequestContext` | Exactly one, in `com.firebreak` app; none in common/admin | Architecture | K2 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-CTX-020 | Context does not leak between concurrent requests | Two users, parallel requests | 1,000 interleaved calls | Each response reflects its own actor/org | Integration | NFR-08 |
| TC-APP-CTX-021 | Async listener after commit | Event handled by `@ApplicationModuleListener` | Trigger change | Listener's audit actor equals originating actor (carried in event), not a stale thread-local | Integration | NFR-07, Gap G4 |

### 2.4 Error mapping (`ApiError`)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-ERR-001 | `NotFoundException` → 404 | Any module throws it | Call endpoint | 404; body has `code`, `message`, `details[]`, `traceId` | API | §4, AC |
| TC-APP-ERR-002 | `ForbiddenException` → 403 | — | — | 403 `ApiError` | API | §4 |
| TC-APP-ERR-003 | `ConflictException` → 409 | — | — | 409 `ApiError` | API | §4 |
| TC-APP-ERR-004 | `ValidationException` → 400 with field details | Invalid input | — | 400; `details[]` lists offending fields | API | §4 |
| TC-APP-ERR-005 | Mapping works for every module | One endpoint per module that throws `NotFoundException` | Call each | 404 `ApiError` from all 13 area modules | API | AC |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-ERR-010 | Unexpected `RuntimeException` | Endpoint throws NPE | Call | 500 `ApiError` with generic message and `traceId`; no stack trace or class names in body | API | NFR-06 |
| TC-APP-ERR-011 | Malformed JSON body | — | POST `{` | 400 `ApiError` | API | common §3 |
| TC-APP-ERR-012 | Wrong content type | — | POST `text/plain` | 415 `ApiError` (Assumption) | API | Gap G5 |
| TC-APP-ERR-013 | Unknown route | — | `GET /api/v1/nope` | 404 `ApiError` | API | — |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-ERR-020 | `traceId` matches server log | — | Trigger 500 | `traceId` in body appears in log entry | Integration | NFR-12 |
| TC-APP-ERR-021 | Exception message contains secret/PII | Exception message includes token | Trigger | Body message is sanitised; no secret | API | NFR-06 |
| TC-APP-ERR-022 | Restricted incident → 404, not 403 | Non-member | Request `I2` | 404 (existence not leaked) | API | NFR-08 |
| TC-APP-ERR-023 | Unicode in validation detail | Field value with emoji | Invalid input | `details[]` JSON valid UTF-8 | API | — |

### 2.5 Clock

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-CLK-001 | Single UTC `Clock` bean (positive) | — | Inspect context | Exactly one `Clock` bean, zone UTC | Integration | §4 |
| TC-APP-CLK-002 | No `Instant.now()` in module code (negative) | — | ArchUnit: no calls to `Instant.now()`/`LocalDateTime.now()` outside tests | Zero violations | Architecture | common §3 Clock |
| TC-APP-CLK-003 | Server TZ non-UTC (edge) | JVM `-Duser.timezone=Asia/Kolkata` | Create any timestamped record | Stored/returned in ISO-8601 UTC (`Z`) | Integration | common §3 |

### 2.6 Real-time stream (`/api/v1/stream`)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-STR-001 | Subscribe to `incident:{id}` via SSE | Responder session, `I1` | `GET /api/v1/stream` subscribe `incident:I1`; change `I1` state | SSE message with the event received | Integration | §7, NFR-03 |
| TC-APP-STR-002 | Subscribe to `org:{id}` | Responder | Subscribe `org:orgA`; declare incident | Org-topic message received | Integration | §7 |
| TC-APP-STR-003 | API-key client can stream | Valid key | Subscribe | Messages received | Integration | §7 |
| TC-APP-STR-004 | Member receives restricted incident events | Responder member of `I2` | Subscribe `incident:I2`; change it | Message received | Integration | FR-DEC-07 |
| TC-APP-STR-005 | Only client-visible events relayed | — | Publish one marked event, one not | Only marked event pushed | Integration | §6, common §3.6 |
| TC-APP-STR-006 | Message sent after commit | — | Change in a transaction | Push happens after commit, carries event id | Integration | K1 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-STR-010 | Unauthenticated stream | — | `GET /api/v1/stream` without auth | 401 | API | §7 |
| TC-APP-STR-011 | Non-member gets nothing for restricted incident | Admin non-member of `I2` | Subscribe `incident:I2`; change `I2` | No message delivered (and no error that confirms existence) | Integration | FR-DEC-07, AC |
| TC-APP-STR-012 | Restricted events not leaked on org topic | Non-member subscribed to `org:orgA` | Change `I2` | No `I2` message on org topic | Integration | FR-DEC-07, NFR-08 |
| TC-APP-STR-013 | Cross-org subscription | `orgA` user | Subscribe `org:orgB` / `incident:I3` | Rejected or silent; zero messages | Integration | NFR-08 |
| TC-APP-STR-014 | Rolled-back transaction | Change fails and rolls back | — | No push message | Integration | K1 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-STR-020 | Access revoked while connected | Member subscribed to `I2` | Remove member, then change `I2` | Subsequent messages not delivered (canView rechecked per message) | Integration | FR-DEC-07 |
| TC-APP-STR-021 | Visibility changed RESTRICTED → STANDARD | Non-member subscribed | Change visibility, then update | Messages delivered after change | Integration | B7 |
| TC-APP-STR-022 | Visibility changed STANDARD → RESTRICTED | Non-member subscribed to `I1` | Restrict `I1`, then update | No further messages | Integration | FR-DEC-07 |
| TC-APP-STR-023 | Client reconnects | Connection dropped | Reconnect with `Last-Event-ID` | Behaviour per design (resume or client refetch) — documented (Gap G6) | Integration | NFR-03 |
| TC-APP-STR-024 | Session expires during stream | Long-lived SSE | Session expires | Stream closed; no further messages | Integration | §7.1 |
| TC-APP-STR-025 | Burst of 1,000 events on one incident | — | Publish burst | All delivered in commit order; none dropped | Integration | NFR-03 |
| TC-APP-STR-026 | Proxy buffering | Behind reverse proxy | Stream | Heartbeats keep connection open; no buffering delay | NFR | §7 design decision |

### 2.7 Multi-node fan-out (`PushBroker`, LISTEN/NOTIFY)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-FAN-001 | Event on node A reaches browser on node B | Two nodes, browser on B | Commit change on A | Browser on B receives message ≤ 2 s | Integration/NFR | K1, AC |
| TC-APP-FAN-002 | Node B applies canView for its own subscribers | Non-member on B | Change `I2` on A | Not delivered on B | Integration | K1, FR-DEC-07 |
| TC-APP-FAN-003 | Modules unaware of broker | — | ArchUnit: no area module references `PushBroker` or LISTEN/NOTIFY | Zero violations | Architecture | K1 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-FAN-010 | NOTIFY payload carries ids only | Large event (e.g. long body) | Publish | NOTIFY payload < 8 KB (topic + event id + payload reference); no full event | Unit | K1 |
| TC-APP-FAN-011 | DB LISTEN connection lost | Kill LISTEN connection on B | Publish on A | B reconnects and resumes; a gap is logged/metric raised (Gap G6) | Integration | K1, NFR-12 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-FAN-020 | Same node publishes and listens | Single node | Publish | Browser receives exactly once (no duplicate from own NOTIFY) | Integration | K1 |
| TC-APP-FAN-021 | Event payload at 8 KB boundary | Payload reference near limit | Publish | Still under limit; delivered | Unit | K1 |
| TC-APP-FAN-022 | Swap `PushBroker` implementation | Test double broker | Run stream tests | Pass unchanged (interface seam works) | Integration | K1 |

### 2.8 Health, metrics and readiness

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-HLT-001 | Liveness UP | App running | `GET /actuator/health/liveness` | 200 UP | Integration | §7 |
| TC-APP-HLT-002 | Readiness UP with DB up | — | `GET /actuator/health/readiness` | 200 UP | Integration | §7, NFR-01 |
| TC-APP-HLT-003 | Health UP with all connectors disconnected | All connector stubs down | `GET /actuator/health` | UP; connector groups show DOWN separately | Integration | NFR-02, AC |
| TC-APP-HLT-004 | Prometheus metrics exposed internally | Internal network | `GET /actuator/prometheus` | 200, text format with JVM/HTTP metrics | Integration | NFR-12 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-HLT-010 | Readiness DOWN when DB down | Stop PostgreSQL | Readiness probe | DOWN (so LB fails over) | Integration | NFR-01 |
| TC-APP-HLT-011 | Health details not public | Unauthenticated | `GET /actuator/health` | No component details, versions or hostnames | API | NFR-06 |
| TC-APP-HLT-012 | Other actuator endpoints closed | — | `/actuator/env`, `/actuator/beans`, `/actuator/heapdump` | 404/403 | API | NFR-06 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-HLT-020 | One connector flapping | Slack stub alternates up/down | Poll health | Overall stays UP; only Slack group changes | Integration | NFR-02 |
| TC-APP-HLT-021 | Monitoring independent of own paging | Disable Firebreak paging pipeline | Scrape metrics / health | Still available for external monitor | Integration | NFR-12 |

### 2.9 Architecture rules

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-ARCH-001 | `ModuleStructureTest` passes on clean tree | — | `mvnw verify` | Test passes | Architecture | AC |
| TC-APP-ARCH-002 | Allowed dependency matrix enforced | — | ArchUnit rule built from common §3.2 table | Every module depends only on allowed modules' `api` | Architecture | AC, common §3.2 |
| TC-APP-ARCH-003 | Events implement `DomainEvent`; incident events implement `IncidentEvent` | — | ArchUnit | Pass, with only `SeatlessParticipationRecorded` exempt | Architecture | common §3.3, K3 |

#### 2.9.2 Negative (mutation tests — each introduced on a throwaway branch)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-ARCH-010 | Use of another module's `internal` | Add `people` → `incident.internal` import | `mvnw verify` | Build fails naming the violation | Architecture | AC |
| TC-APP-ARCH-011 | Class in module root package | Add `com.firebreak.people.Foo` | `mvnw verify` | Build fails | Architecture | AC |
| TC-APP-ARCH-012 | Module cycle | Make `catalog` use `people.api` | `mvnw verify` | Build fails (cycle or disallowed dependency) | Architecture | AC |
| TC-APP-ARCH-013 | Dependency not in matrix | `admin` uses `catalog.api` | `mvnw verify` | Build fails | Architecture | AC, common §3.2 |
| TC-APP-ARCH-014 | Product logic in app | Add a `@RestController` for a product resource in `com.firebreak` | ArchUnit rule | Fails (app owns no product features) | Architecture | §1 Out of scope |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-ARCH-020 | Single-module build skips structure test | `mvnw -pl firebreak-people verify` | — | Documented: test not run; CI must run full `verify` | Architecture | README |
| TC-APP-ARCH-021 | `reporting` depends on `integrations` | Add dependency | `mvnw verify` | Fails (reporting may depend on all except integrations and app) | Architecture | common §3.2 |

### 2.10 Frontend composition (decision F6)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-APP-FE-001 | Top-level nav has org-level areas only (positive) | Built web app | Read `areas.tsx` / render nav | Incidents, catalog, reports, status page, admin present | E2E | F6 |
| TC-APP-FE-002 | No top-level context/timeline/actions (negative) | — | Unit test on `areas.tsx` | No entry for context, timeline or actions | Unit | F6, AC |
| TC-APP-FE-003 | Deep link to incident tab (edge) | — | Open `/incidents/:id/timeline` | Incident page with Timeline tab selected | E2E | F6 |
| TC-APP-FE-004 | Shared stream client in `@firebreak/shared` | — | Inspect package | Stream client exported from `@firebreak/shared`, not duplicated per feature | Unit | §8 |

---

## 3. Event contract tests

`firebreak-app` publishes no events and consumes every client-visible `IncidentEvent` only to relay it.

| Event | Direction | Assertion | Ref |
|-------|-----------|-----------|-----|
| Any `IncidentEvent` marked client-visible | Consumed | Relayed on `incident:{incidentId}` only to subscribers where `IncidentAccess.canView` is true at send time | §6 |
| Org-level client-visible events | Consumed | Relayed on `org:{orgId}` to that org only | §7 |
| Events not marked client-visible | Consumed | Never relayed | §6 |
| Redelivered event (same id) | Consumed | Pushed at most once per subscriber (dedupe by event id) — Assumption | Gap G6 |
| `AuditEvent` | Not relayed | Never pushed to browsers | NFR-07 |
| `SeatlessParticipationRecorded` | Not relayed | Not an `IncidentEvent`; never on incident topic | K3 |

---

## 4. Non-functional tests

| ID | Area | Test | Pass criterion | Ref |
|----|------|------|----------------|-----|
| TC-APP-NFR-001 | Latency | Incident page API calls under nominal load | p95 < 2 s end-to-end page load | NFR-03 |
| TC-APP-NFR-002 | Push latency | 500 concurrent SSE viewers on one incident, 1 event/s for 10 min | p95 commit-to-browser < 2 s; 0 lost messages | NFR-03, NFR-05, AC |
| TC-APP-NFR-003 | Multi-node push | Same as 002 with viewers split across 2 nodes, writes on node A | p95 < 2 s on node B | K1, AC |
| TC-APP-NFR-004 | Scale | 50 concurrent incidents, 5,000 users org | No error rate > 0.1%; p95 API < 500 ms (Assumption target) | NFR-05 |
| TC-APP-NFR-005 | Degraded mode | Cut all third-party connectors (Toxiproxy) during load | Declare, update, actions, timeline APIs keep working; health UP | NFR-02 |
| TC-APP-NFR-006 | Failover | Kill active region node | Readiness DOWN; passive takes over; clients reconnect stream | NFR-01 |
| TC-APP-NFR-007 | Security scan | OWASP ZAP baseline + dependency check | No High findings | NFR-06 |
| TC-APP-NFR-008 | Authz sweep | For every `/api/v1/**` endpoint: no auth, wrong org, non-member of restricted incident | 401 / 404 / 404 respectively | NFR-08 |
| TC-APP-NFR-009 | Audit coverage | Every mutating endpoint | Produces `AuditEvent` with actor, before/after | NFR-07 |
| TC-APP-NFR-010 | Brute force | 100 failed logins on one account | Rate-limited/locked per `admin` policy; 429 or equivalent (Assumption) | NFR-06, Gap G2 |

---

## 5. Acceptance criteria traceability

| # | Acceptance criterion (spec §12) | Test IDs |
|---|----------------------------------|----------|
| 1 | `mvnw verify` runs `ModuleStructureTest`; fails on boundary violation, root-package class, cycle | TC-APP-ARCH-001, 010, 011, 012 |
| 2 | ArchUnit rule checks each module depends only on allowed modules | TC-APP-ARCH-002, 013, 021 |
| 3 | `/actuator/health` UP with every third-party connector disconnected | TC-APP-HLT-003, TC-APP-BOOT-003, TC-APP-HLT-020 |
| 4 | No valid session/API key on `/api/v1/**` → 401 with `ApiError` | TC-APP-AUTH-020, 021, 022, 023 |
| 5 | `NotFoundException` in any module → 404 with `ApiError` | TC-APP-ERR-001, 005 |
| 6 | User who cannot view a restricted incident gets no stream messages for it | TC-APP-STR-011, 012, 020, 022, TC-APP-FAN-002 |
| 7 | Incident event reaches browser ≤ 2 s p95 with 500 viewers | TC-APP-NFR-002 |
| 8 | Two nodes: event on A reaches browser on B via LISTEN/NOTIFY within 2 s (K1) | TC-APP-FAN-001, TC-APP-NFR-003 |
| 9 | SSO-enforced, break-glass off → 403 all roles; on → Admin/Responder OK with password+TOTP, Viewer 403, each success audited (B2) | TC-APP-AUTH-029, 007, 008, 030, 031 |
| 10 | One-time link session → 403 acting in incident without grant (A7) | TC-APP-AUTH-027, 004 |
| 11 | `areas.tsx` has no top-level context/timeline/actions (F6) | TC-APP-FE-002, 001, 003 |

All 11 acceptance criteria covered.

## 6. Requirement traceability

| Requirement | Test IDs |
|-------------|----------|
| NFR-01 Availability | TC-APP-BOOT-004, 021, TC-APP-HLT-002, 010, TC-APP-NFR-006 |
| NFR-02 Degraded mode | TC-APP-BOOT-003, 020, TC-APP-HLT-003, 020, TC-APP-NFR-005 |
| NFR-03 Latency / push | TC-APP-STR-001, 025, TC-APP-NFR-001, 002 |
| NFR-05 Scalability | TC-APP-NFR-002, 004 |
| NFR-06 Security | TC-APP-AUTH-009, 010, 023, 032, 047, 048, TC-APP-ERR-010, 021, TC-APP-HLT-011, 012, TC-APP-NFR-007, 010 |
| NFR-07 Audit | TC-APP-CTX-004, 021, TC-APP-AUTH-007, TC-APP-NFR-009 |
| NFR-08 API-level access | TC-APP-AUTH-041, TC-APP-ERR-022, TC-APP-STR-011–013, TC-APP-NFR-008 |
| NFR-12 Self-monitoring | TC-APP-HLT-004, 021, TC-APP-ERR-020 |
| FR-DEC-07 Restricted incidents | TC-APP-STR-004, 011, 012, 020–022 |
| FR-ADM-03 SSO [v1] | TC-APP-AUTH-006, 007, 008, 029–031 |
| FR-ADM-06 Seatless participation | TC-APP-AUTH-004, 027 |
| §6 Public API | TC-APP-AUTH-003, TC-APP-BOOT-005 |

## 7. Gaps, ambiguities and assumptions

- **G1** Precedence when a request carries both a session cookie and an API key (possibly for different orgs) is not specified.
- **G2** TOTP window, code replay protection and login rate limiting/lockout are not specified here (may live in `admin`).
- **G3** Whether open break-glass sessions are ended when an Admin turns `breakGlassEnabled` off is not specified.
- **G4** How `RequestContext` is available to async `@ApplicationModuleListener` handlers (actor carried on the event vs. thread-local) is not specified.
- **G5** Status codes for 415/405/406 are not listed in the exception mapping; assumed standard Spring codes with an `ApiError` body.
- **G6** Stream resume semantics (`Last-Event-ID`, missed messages after a LISTEN reconnect, dedupe on redelivery) are not specified; clients may need to refetch.
- **Assumption:** "internal network only" for metrics is enforced by network policy or a filter; the test checks both public denial and internal access.
