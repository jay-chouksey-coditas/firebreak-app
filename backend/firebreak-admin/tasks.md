# firebreak-admin — Tasks

Purpose: tenancy, users and teams, org RBAC, seats and plan rules, API keys, local login with TOTP, immutable audit store, retention, paged-participation grants (MVP); SSO/SCIM, seat management, anonymisation (v1).

Sources: `requirement.md` (v0.3, §5.8, §11.1), `specs.md` (§2 requirements, §11 phasing), `plan.md` (18 tasks), `test.md` (`TC-ADM-*`). Test commands use `backend/mvnw.cmd -f backend/pom.xml -pl firebreak-admin -am ...`. Tag legend: [MVP], [v1].

## Status snapshot

Exists:
- [x] `pom.xml` (deps `firebreak-common`, `spring-modulith-api` only), registered in `backend/pom.xml` and `firebreak-app`.
- [x] Packages `com.firebreak.admin`, `.api` (`@NamedInterface("api")`), `.internal`: `package-info.java` only.
- [x] `firebreak-app`: `FirebreakApplication`, `application.yml`, health test, `ModuleStructureTest`; no datasource.
- [x] `specs.md`, `test.md` drafted.

Missing: everything else. No admin tests, persistence, REST, security, events, SPIs or domain code. `firebreak-common` has only `DomainEvent { occurredAt() }` (no ids, `Actor`, `AuditEvent`, `RequestContext`, exceptions, `ApiError`). Frontend admin feature not started.

## Prerequisites / cross-module dependencies

- `firebreak-common` (Task 1, blocking): `OrgId`, `UserId`, `TeamId`, `IncidentId`, `Actor` (+3 variants), `DomainEvent.eventId()/orgId()`, `AuditEvent`, `IncidentEvent`, `RequestContext`, `ApiError`, exception hierarchy. Skip items common already has.
- `firebreak-app`: HTTP mapping of common exceptions (incl. 401 for `UnauthorizedException`, G-01), datasource config or Testcontainers/exclusion decision for app tests (ambiguity A), relay of events marked `PushedToClients`.
- External: billing provider adapter (`BillingProvider`), email sender (`AuthEmailSender`), `AdminNotifier`, `AuditVisibilityFilter`, real KMS adapter. All are SPIs declared here; implementations live in other modules (`integrations`, `app`). Fakes are used in tests.
- Admin depends only on `common`; never imports other feature modules; no external call on login or access checks (NFR-02).
- Provides to others: `AccessPolicy`, `Entitlements`, `Directory`, `PagedParticipation`, `OrgSettingsQuery`, `SubscriptionSync`, `ApiKeyAuthenticator` (all in `admin.api`); events in `admin.api.events`; SPIs in `admin.api.spi`. Consumed by essentially every other module (catalog needs `Directory`, `AccessPolicy`, `TeamArchived`).
- Consumes: only `AuditEvent` from other modules (admin listens to no other module's events).

## Tasks

- [x] **ADM-T01 Common prerequisites** [MVP]
  - Requirements: enabling for all (common §2; NFR-07 via `AuditEvent`).
  - Depends on: none (modifies `firebreak-common`).
  - Deliverables: ids, `Actor`, `AuditEvent`, `DomainEvent` extension, `RequestContext`, `ApiError`, exceptions (carry `code`), `CommonTypesTest`.
  - Tests: no TC ids (G-01 in test.md §7); 4 unit tests listed in plan.
  - Done when: `mvnw.cmd -f backend/pom.xml verify` green including `ModuleStructureTest`.

- [x] **ADM-T02 Persistence, Flyway baseline and test harness** [MVP]
  - Requirements: NFR-06/07 groundwork; module boundary.
  - Depends on: ADM-T01.
  - Deliverables: pom deps (jdbc, flyway, postgres, Testcontainers, ArchUnit); `V1__admin_baseline.sql`; `api.events` and `api.spi` `package-info`; `PostgresIT`, `MutableClock`, fakes (billing, notifier, email, visibility filter, KMS, TOTP generator); `AdminModuleBoundaryTest`, `FlywayMigrationIT`.
  - Tests: TC-ADM-NFR-025.
  - Done when: `-Dtest=AdminModuleBoundaryTest` passes; full `verify` incl. app health test passes (ambiguity A decided).

- [x] **ADM-T03 Public API surface** [MVP]
  - Requirements: FR-ADM-04, §11.1 (types only).
  - Depends on: ADM-T01.
  - Deliverables: enums (`OrgRole`, `Plan`, `Feature`, 16-value `Capability`, ...), 7 interfaces per specs §4, all §5 events, SPIs, `PushedToClients` marker, `Page`/`PageRequest` in admin.api (ambiguity B).
  - Tests: TC-ADM-RBAC-026, EVT-015/019/020/023/025.
  - Done when: `-Dtest=ApiContractTest` passes.

- [x] **ADM-T04 Permission matrix and entitlement table** [MVP]
  - Requirements: FR-ADM-04, §11.1/D7.
  - Depends on: ADM-T03.
  - Deliverables: `PermissionMatrix` (incl. `pagedSeatless`), `EntitlementTable` (6 paid features, max status pages 1, audit retention 365/unbounded).
  - Tests: TC-ADM-RBAC-001/002/003/017/025, PLAN-010/011/016.
  - Done when: `-Dtest='PermissionMatrixTest,EntitlementTableTest'` passes.

- [x] **ADM-T05 Seat decision rules (pure)** [MVP]
  - Requirements: FR-ADM-06 rules, §11.1/D9 (S2-S4, S9, S11).
  - Depends on: ADM-T03.
  - Deliverables: `SeatPolicy`, `SeatDecision`, `SeatCounts` (`FREE_LIMIT=5`, `isLastAdmin`, `canDowngrade`).
  - Tests: TC-ADM-SEAT-001/002/005/016/017/023/030/031, PLAN-007/013/017.
  - Done when: `-Dtest=SeatPolicyTest` passes.

- [x] **ADM-T06 Audit store (hash chain, pseudonymisation, vault, listener, query)** [MVP]
  - _Done (H2 PG-mode tests): chain/store/listener/pseudonymiser/vault/KMS/query service + `V2__audit.sql`. Per-org lock is a `FOR UPDATE` head row (portable, no advisory lock). Deferred: `GET /api/v1/audit-events` → ADM-T11 (needs AccessPolicy); INSERT/SELECT-only DB role → provisioning (not portable to H2); unknown-org rejection → ADM-T07 (org table)._
  - Requirements: NFR-07, B4, NFR-06.
  - Depends on: ADM-T01..T03.
  - Deliverables: `AuditChain`, `AuditStore`, `AuditListener` (`@ApplicationModuleListener`, dedupe on `eventId`, per-org advisory lock), `Pseudonymiser`, `PersonalDataVault` (+`KmsPort`), `GET /api/v1/audit-events`, `V2__audit.sql` (INSERT/SELECT-only role).
  - Tests: TC-ADM-AUD-001..024, EVT-026..030, NFR-018.
  - Done when: `-Dtest='AuditChainTest,PseudonymiserTest'` plus audit ITs pass; 50-thread append yields one linear chain.

- [x] **ADM-T07 Organisation, sign-up, settings and retention** [MVP]
  - _Done at service level (H2 PG-mode tests): `V3__org.sql`, `OrgService`, `OrgSettingsQueryImpl`, `RetentionService`, `AuditPurger` + `AuditPurgeJob` (checkpoint hash; `AuditService.verify` honours it). Deferred: REST endpoints (`POST /orgs`, `/org*`) and their 401/403/400-unknown-field cases → ADM-T11 (needs AccessPolicy/web layer); creator Admin user + seat in sign-up → ADM-T08; scheduling `AuditPurgeJob.run()` → app module; unknown-org rejection in the audit listener → left out (a throwing listener would be retried forever; needs a policy). Purge removes only a leading run of the chain (stops at the first in-retention entry) to keep it contiguous. Org name max 100 chars (G-05 assumption)._
  - Requirements: NFR-11, FR-ADM-01 (navigation only), G4 (Mon-Fri).
  - Depends on: ADM-T03, T04, T06 (sign-up user part finished in ADM-T08).
  - Deliverables: `OrgService`, `OrgSettingsQueryImpl`, `RetentionService`, `AuditPurgeJob` (checkpoint hash), `POST /orgs`, `GET|PATCH /org`, `GET /org/entitlements`, `GET|PUT /org/retention`, `V3__org.sql`.
  - Tests: TC-ADM-ORG-001..023, RET-001..015.
  - Done when: `-Dtest='OrgServiceIT,OrgApiIT,RetentionIT'` passes; sign-up test is `@Disabled("Task 8")` until ADM-T08.

- [x] **ADM-T08 Users, contact methods, seat lifecycle, last-Admin rule** [MVP]
  - _Done at service level (H2 PG-mode tests): `V4__users_seats.sql`, `UserService` (signUp, invite incl. provisional reuse, acceptInvite, changeRole, deactivate, reactivate, updateProfile, list/get, seats, seatHistory), `ContactMethodValidator`, org-row lock for all seat/last-Admin paths, billing + invite email after the transaction and never blocking. 85 tests incl. concurrent invites, concurrent last-Admin demotion, parallel sign-ups. Deferred: REST (`/users*`, `/me`, `/seats`, 403/401 cases) → ADM-T11; password set on accept-invite and tokenised invite link (`InviteLinks` placeholder) → ADM-T10; `primaryTeamId` validation and team filter → ADM-T09; retrying a failed `requestSeatQuantity` (SEAT-037 "retried") → not done, logged only; `UserSummary.teamIds` empty until T09. Email uniqueness is global and case-insensitive (G-03 assumption). Name max 100 (G-05 assumption). `SeatThresholdReached` fires when a seat-adding change reaches the limit (G-19)._
  - Requirements: FR-ADM-02, FR-ADM-04, FR-ADM-06 (seat enforcement, Viewer to paid role change), §11.1, NFR-05.
  - Depends on: ADM-T03..T07 (completes ADM-T07 sign-up).
  - Deliverables: `UserService` (invite, changeRole, deactivate, reactivate, profile, `acceptInvite`), `ContactMethodValidator` (E.164, no PUSH), `SeatService`, `/users*`, `/me` PATCH, org-row lock for seat paths, `V4__users_seats.sql`; billing seat request after commit, non-blocking.
  - Tests: TC-ADM-USR-* (except 008/012/016/017/030/034/045/048 finished elsewhere), SEAT-001..040 (except 010/014/015/036), EVT-004..009/022.
  - Done when: `-Dtest='ContactMethodValidatorTest,UserServiceIT,UserApiIT,SeatServiceIT,SeatConcurrencyIT'` plus re-enabled sign-up test pass; concurrency tests SEAT-032/033 green.

- [x] **ADM-T09 Teams and Directory API** [MVP]
  - _Done at service level (H2 PG-mode tests): `V5__teams.sql`, `TeamService` (create, update, setMembers, archive), `EscalationContacts`, `DirectoryImpl` (all 11 methods), `UserService.setPrimaryTeam`, batched user loading (fixed queries per 500 users, 5,000-user batch tested). Deviation: the unique-name rule uses an `active_name_key` column (NULL when archived) instead of a partial index, because H2 has no partial indexes; leads and escalation contacts are flags on member rows so "must be members" cannot break. Removing a member drops their lead/contact flags and clears their primary team if it was this team (G-12, G-13); archived teams are read-only (G-14); escalation falls back to leads when no contact is ACTIVE (G-15); search excludes anonymised users (G-16). Deferred: REST (`/teams*`, 403 cases) → ADM-T11; DIR-023/024 re-run after anonymisation exists → ADM-T16 (simulated at row level here)._
  - Requirements: FR-ADM-02, D1, H2, B5.
  - Depends on: ADM-T03, T08.
  - Deliverables: `TeamService` (create, update, setMembers, archive), `EscalationContacts` (contacts, leads, members; ACTIVE only), `DirectoryImpl` (11 methods), `/teams*`, `V5__teams.sql` (partial unique index on `lower(name)`).
  - Tests: TC-ADM-TEAM-001..028, DIR-001..024 (DIR-023/024 in ADM-T16), EVT-010..012, USR-012/030.
  - Done when: `-Dtest='EscalationContactsTest,TeamServiceIT,TeamApiIT,DirectoryIT'` passes.

- [x] **ADM-T10 Local login, sessions, TOTP, password reset** [MVP]
  - _Done (H2 PG-mode tests, real Spring wiring via `AdminTestContext`/`ApiIT`): `V6__auth.sql`, `PasswordHasher` (Argon2id via BouncyCastle `bcprov-jdk18on:1.80`, added to the admin pom because spring-security-crypto 7.2 is not in the offline repo), `TotpService` (+/-1 step, no replay via stored last step, secret as KMS ciphertext), `LoginService` (identical 401 for every identification failure, lockout 5 failures/15 min per credential), `LoginRateLimiter` (in-memory per node, 429 `RATE_LIMITED` via `AdminExceptionAdvice`), DB-backed `SessionService` (valid only while the user is ACTIVE; `UserDeactivated` listener also revokes rows), `AuthTokens` + `PasswordResetService`, `AccountService` (sign-up with password, accept-invite sets password), tokenised `TokenInviteLinks` (replaces the placeholder), `/auth/*` endpoints (`AuthController`) behind a fail-closed `AdminAccessInterceptor` (`@Public` / `@Authenticated` / `@Requires`; session bearer token only, API keys and capability checks come in ADM-T11). Admin without TOTP gets an enrolment-only session (`ENROLMENT_REQUIRED`). Global email uniqueness was already enforced in V4. Deferred: break-glass and SSO login -> ADM-T15; one-time login links -> ADM-T13; the rate limiter is per node (database lockout is the shared backstop); session cookie transport (bearer header only); `POST /orgs` sign-up endpoint -> ADM-T11 (service `AccountService.signUp` is ready). `AuditListenerArchTest` now also allows admin's own events as listener parameters (session end, cache invalidation)._
  - Requirements: NFR-01, NFR-06, B1.
  - Depends on: ADM-T02, T08.
  - Deliverables: `PasswordHasher` (Argon2id), `TotpService` (+/-1 step, no replay), `LoginService`, `SessionService` (DB-backed), `LoginRateLimiter`, `PasswordResetService`, `/auth/*` endpoints, `V6__auth.sql`, unique `lower(email)` across orgs (G-03).
  - Tests: TC-ADM-AUTH-001..009/013..020/026..029/032/033/036/037, NFR-001..003/016; USR-045 finished here.
  - Done when: `-Dtest='TotpServiceTest,LoginRateLimiterTest,LoginServiceIT,AuthApiIT'` passes; login works with all SPIs failing.

- [x] **ADM-T11 AccessPolicy, request authorisation, API keys** [MVP]
  - _Done (H2 PG-mode tests): `V7__api_keys.sql`, `AccessPolicyImpl` + `AccessCache` (5 s TTL plus invalidation on role change/deactivate/reactivate), `GrantLookup` SPI-style hook (implemented by ADM-T13; absent = no grants), single `AdminSecurity.require(Capability)`, `ApiKeyService`/`ApiKeyAuthenticatorImpl` (`fbk_<prefix>_<secret>`, SHA-256 hash only, soft idempotent revoke, no secret in events/audit), REST for org (`POST /orgs` sign-up, `GET|PATCH /org`, entitlements, retention), users (list/filter/cursor, invite, get, patch, role, deactivate/reactivate), `/me`, teams, `/seats`, `/api-keys`, `/audit-events`. `AdminEndpointAuthorisationIT` discovers every handler from the mappings: exactly one access rule each, a fixed PUBLIC allow-list, 401 without credentials, 403 per role vs the matrix, enrolment-only sessions blocked. Decisions: API-key brute-force limiting fails closed (401, not 429); `/audit-events` needs a user (an API key gets 403); `POST /teams` takes name/schedule/leadIds only (members via PUT); `GET /seats` delivered here (T14 adds seatless parts). `/org/entitlements` reads the table until ADM-T12 provides `Entitlements`. Deferred: per-node rate limiter state shared across nodes._
  - Requirements: FR-ADM-04, FR-ADM-05, NFR-03, NFR-06.
  - Depends on: ADM-T04, T08, T10.
  - Deliverables: `AccessPolicyImpl` + per-org `AccessCache` + `GrantLookup`, single `AdminSecurity.require(Capability)`, `ApiKeyService`, `ApiKeyAuthenticatorImpl` (`fbk_<prefix>_<secret>`, hash only), `/api-keys*`, `GET /me`, `V7__api_keys.sql`.
  - Tests: TC-ADM-RBAC-004..027, KEY-001..023, USR-008, SEAT-040.
  - Done when: `-Dtest='AccessPolicyIT,AdminEndpointAuthorisationIT,ApiKeyServiceIT,ApiKeyApiIT'` passes; table-driven 403 test covers every admin endpoint.

- [x] **ADM-T12 Plans, billing, SubscriptionSync** [MVP]
  - _Done (H2 PG-mode tests): `V8__plan.sql` (subscription ref + last applied `effectiveAt`), `SubscriptionSyncImpl` (sole writer, org-row lock, idempotent, older update ignored, `PlanChanged` + audit only on change, PAID needs seats >= 1, FREE stores null), `EntitlementsImpl` + `EntitlementCache` (5 s TTL, cleared by `PlanChanged`), `PlanService` (checkout, portal, downgrade check under the org lock counting pending invites, then `requestPlanChange`), `PlanController` (`POST /org/billing/checkout`, `GET /org/billing/portal`, `PUT /org/plan` 202; all `MANAGE_SEATS_PLAN`), `/org/entitlements` now reads `Entitlements`. Provider failure -> 503 `BILLING_UNAVAILABLE`, plan untouched. `PlanWriterArchTest` proves only `SubscriptionSyncImpl` calls the plan write and no other main SQL assigns plan/seats. Assumptions taken: `PUT /org/plan` accepts FREE only (PAID -> 400, already FREE -> 409 `ALREADY_FREE`). Deferred: PLAN-008/009 SSO config kept across downgrade -> ADM-T15 (SSO does not exist yet; the plan gate itself is tested); the billing webhook endpoint lives in integrations, not admin; PLAN-032 UI push -> frontend. No new SPIs, so `AdminSpiFallbacks` is unchanged._
  - Requirements: §11.1, D7, D9, A1, NFR-04 (non-blocking billing).
  - Depends on: ADM-T04, T05, T07, T08.
  - Deliverables: `EntitlementsImpl`, `SubscriptionSyncImpl` (sole writer of plan/seats, idempotent, ignores older `effectiveAt`), `PlanService` (checkout, portal, downgrade 409 `DOWNGRADE_SEAT_LIMIT`), `EntitlementCache`, `POST /org/billing/checkout`, `GET /org/billing/portal`, `PUT /org/plan` (202), `V8__plan.sql`.
  - Tests: TC-ADM-PLAN-001..032, EVT-003.
  - Done when: `-Dtest='PlanServiceIT,SubscriptionSyncIT,PlanApiIT'` passes; ArchUnit proves no other plan writer.

- [x] **ADM-T13 Paged participation, provisional users, one-time login links** [MVP]
  - _Done (H2 PG-mode tests): `V9__paged_grants.sql`, `PagedParticipationImpl` (+`GrantLookup`; person row locked per decision, so parallel grants are one grant and exactly one "first of the month"; re-opens after ENDED, `end` no-op when absent, DEACTIVATED/ANONYMISED -> 409 `USER_NOT_ELIGIBLE`, other org -> 404, no seat/plan/billing code on the path, proved by `PagedNoSeatCheckArchTest`), `AdminNoticePolicy` (month of `pagedAt` in the org time zone), `UserService.provisionPaged` (idempotent per org + email, case-insensitive, blank name -> email local part, deactivated or foreign-org email -> 409, one login link only on creation), `OneTimeLoginLinkService` (15 min, hash only, invalid at exactly expiry, single use under parallel calls, a new link retires older ones, converted/deactivated people are refused), `LoginLinkController` (`POST /auth/login-link` always 202, `GET /auth/login-link/{token}`; both added to the PUBLIC allow-list in `AdminEndpointAuthorisationIT`). PAGE-024 is a seeded 80-step property test over invites, role changes, deactivations, sync and downgrades. Decisions: the first grant of a month calls `AdminNotifier` once after commit (failure only logged); a new login link replaces older ones (plan.md, not the AUTH-035 assumption that L1 stays valid); the link GET answers 200 `{sessionToken, redirectTo}` instead of a 302 because session transport is bearer-only until the cookie transport exists; repeat provisioning does not resend a link (the person can ask for one). Deferred: retry of failed admin notices, seatless list, seen/digest -> ADM-T14; PAGE-004/010/011/016/020/021/036 are v1 REST. No new SPIs, so `AdminSpiFallbacks` is unchanged._
  - Requirements: FR-ADM-06 (paged rule, MVP per specs §11), §11.1 (never lock out an active incident), A6, A7.
  - Depends on: ADM-T08, T10, T11.
  - Deliverables: `PagedParticipationImpl` (+`GrantLookup`), `AdminNoticePolicy` (month bucket in org time zone), `OneTimeLoginLinkService`, `/auth/login-link*`, `V9__paged_grants.sql`; no seat or plan check on the grant path.
  - Tests: TC-ADM-PAGE-001..040 (except 004/010/011/016/020/021/036), AUTH-010..012/021..026/030/031/034/035/038..040, EVT-014/015.
  - Done when: `-Dtest='AdminNoticePolicyTest,PagedParticipationIT,OneTimeLoginLinkIT'` passes; PAGE-024 property test shows no seat rule closes an open grant.

- [ ] **ADM-T14 Seat management, seatless list, admin notices** [v1]
  - Requirements: FR-ADM-06 (S4, S6, A6).
  - Depends on: ADM-T08, T12, T13.
  - Deliverables: `GET /seats`, `GET /seats/seatless-participation`, `POST .../{grantId}/seen`, `SeatThresholdPublisher`, `AdminDigestJob` (daily, once per person per month via `AdminNotifier`).
  - Tests: TC-ADM-SEAT-010/014/015, PAGE-004/010/011/016/020/021/036/037, EVT-013.
  - Done when: `-Dtest='SeatUsageIT,SeatlessParticipationApiIT,AdminDigestIT'` passes.

- [ ] **ADM-T15 SSO (SAML/OIDC), SCIM, break-glass login** [v1]
  - Requirements: FR-ADM-03, B2, S10, §11.1 (Paid only), NFR-01/06.
  - Depends on: ADM-T08, T10, T12.
  - Deliverables: `SsoConfig`/`SsoService`, SAML ACS + OIDC callback, `JitProvisioner`, `GroupRoleMapper`, `BreakGlassPolicy`, SCIM Users/Groups + token, `GET|PUT /sso`, `V10__sso_scim.sql`, Spring Security SAML2/OAuth2 deps.
  - Tests: TC-ADM-SSO-001..048, EVT-017.
  - Done when: `-Dtest='GroupRoleMapperTest,BreakGlassPolicyTest,SsoSettingsIT,SamlLoginIT,OidcLoginIT,ScimApiIT,BreakGlassIT'` passes; FREE gets 403 `PLAN_REQUIRED`.

- [ ] **ADM-T16 User anonymisation** [v1]
  - Requirements: B4, NFR-06, NFR-07 (retention vs erasure).
  - Depends on: ADM-T06, T08, T09, T10.
  - Deliverables: `AnonymisationService`, `POST /users/{id}/anonymise`, `V11__anonymise.sql`, `UserAnonymised` event; vault rows deleted, hash chain untouched.
  - Tests: TC-ADM-ANON-001..015, USR-034/048, DIR-023/024, AUD-016 re-run, EVT-008.
  - Done when: `-Dtest='AnonymisationIT,AnonymisationConcurrencyIT'` passes.

- [ ] **ADM-T17 Cross-cutting event, security and NFR verification** [MVP + v1]
  - Requirements: NFR-01, NFR-05, NFR-06, NFR-07, specs §5/§10, AC13, AC16.
  - Depends on: all prior tasks.
  - Deliverables: `EventContractTest` (+snapshots), `TenantIsolationSweepIT`, `SecretsHygieneIT`, `NfrPerformanceIT` (`@Tag("perf")`).
  - Tests: TC-ADM-EVT-001..030, NFR-003/005..013/015/018..021/024..027.
  - Done when: full `backend/mvnw.cmd -f backend/pom.xml verify` passes; perf profile `-Pperf` run once and numbers recorded.

- [ ] **ADM-T18 Frontend admin feature (hand-off)** [MVP]
  - Requirements: FR-ADM-01 (UI), NFR-022/023 (phone width, WCAG 2.1 AA).
  - Depends on: ADM-T07..T14 endpoints.
  - Deliverables: write `docs/superpowers/plans/<date>-admin-frontend.md` only; implementation is a separate plan (`frontend/apps/web/src/features/admin/`).
  - Tests: TC-ADM-UI-001..021, RBAC-026 (TS mirror).
  - Done when: frontend plan file exists; no backend work depends on it.

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-ADM-01 | ADM-T07 (settings, nav only), ADM-T18 (UI) |
| FR-ADM-02 | ADM-T08, ADM-T09 |
| FR-ADM-03 | ADM-T15 |
| FR-ADM-04 | ADM-T03, T04, T08, T11 |
| FR-ADM-05 | ADM-T11 |
| FR-ADM-06 | ADM-T05, T08 (enforcement, role upgrade), T13 (paged rule), T14 (seat management) |
| §11.1 / D7 / D9 | ADM-T04, T05, T12, T13 |
| NFR-01 | ADM-T10, T15, T17 |
| NFR-05 | ADM-T08 (search/index), T17 (perf) |
| NFR-06 | ADM-T06, T10, T11, T17 |
| NFR-07 | ADM-T06, T16, T17 |
| NFR-11 | ADM-T07 |

Gaps: none uncovered in specs §2. Weak spots: FR-ADM-01 is only the Admin UI shell, delivered by ADM-T18 (hand-off, no backend task); NFR-05 has no dedicated seeding/index task beyond T8 and the tagged perf test in T17.

## Out of scope / deferred

- Frontend implementation (ADM-T18 produces a plan only).
- Data residency region on Organisation, holiday calendar for working days, "acted: yes/no" on seatless notices (specs §11 Later).
- Real KMS adapter, billing and email provider implementations, `AdminNotifier` transport (outside admin).
- TLS/headers check (NFR-010) is a deployment check, not unit-tested.

## Open items

- A (infrastructure): app tests need Postgres Testcontainers or datasource exclusion; confirm before ADM-T02.
- B (common gaps): `Page`/`PageRequest`, `UnauthorizedException`, extended `DomainEvent`; plan puts `Page` in `admin.api`, confirm not in common.
- C (specs defaults adopted in plan.md): digest cadence (G-50), global login-email uniqueness (G-03), `SystemActor` capabilities (G-18), lockout/rate limit (G-32), link expiry (G-31). Owner may override in the named task and its test.
