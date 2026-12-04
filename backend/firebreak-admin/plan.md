# firebreak-admin Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the `admin` module: tenancy, users and teams, org RBAC, seats and plan rules, API keys, local login with TOTP, the immutable audit store, retention policy, paged-participation grants, and (v1) SSO/SCIM, seat management and anonymisation.

**Architecture:** One Spring Modulith module `com.firebreak.admin`. `api` (plus `api.events`, `api.spi`) is the only public surface; everything else lives under `internal.*` (one sub-package per concern, controllers in `internal.web`). Business rules (permission matrix, entitlements, seat decisions, hash chain, pseudonymisation) are pure classes unit-tested with a fixed `Clock`; persistence is PostgreSQL via Flyway and `JdbcClient`, tested with Testcontainers. Other modules and `integrations` reach admin only through `admin.api` and the SPIs admin declares.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0, Spring JDBC + Flyway + PostgreSQL, Testcontainers, JUnit 5, AssertJ, ArchUnit, MockMvc. Maven wrapper in `backend/`.

**Spec:** `backend/firebreak-admin/specs.md` (module), `backend/firebreak-admin/test.md` (case IDs `TC-ADM-*`), `requirement.md` v0.3 (§5.8, §11.1, NFR-01/05/06/07/11), `backend/firebreak-common/specs.md` (§2 shared types, §3.2-3.6), `docs/open-questions.md` (decisions A1-A8, B1-B5, D1, G4, H2, I3, K2, K3).

## Global Constraints

- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0; Maven `groupId` `com.firebreak`, version `0.1.0-SNAPSHOT`.
- Package root `com.firebreak.admin`; `api` public, `internal` private. Events in `api.events`, SPIs in `api.spi` (each with its own `@NamedInterface` `package-info`).
- `firebreak-admin` depends only on `firebreak-common` (specs §9, common §3.2). It never imports `incident`, `people`, `integrations`, etc.; it never calls Slack or any integration on login or access checks (NFR-02).
- Base path `/api/v1`, JSON camelCase, ISO-8601 UTC, errors as `ApiError {code, message, details[], traceId}` (common §3.6). Everything is tenant-scoped; a foreign-org id answers 404.
- Inject `java.time.Clock`; never `Instant.now()` (common §2).
- Every state change publishes a domain event and a common `AuditEvent` with before/after; a rejected command publishes nothing and changes nothing ("nothing changes" = no DB change, event, audit or SPI call, test.md §1.5).
- Secrets (passwords, API keys, SCIM tokens, one-time links) stored only as salted hashes; OIDC client secrets, SAML keys and TOTP secrets only as KMS references (NFR-06).
- Seat rules: S1-S12 of specs §3.3. The paged-participation path (S5) makes no seat or plan check on any plan at any count.
- Working days fixed MON-FRI (G4); `ContactMethod` type PUSH rejected, phones in E.164 (I3); API keys never use a seat (A3); no `OrganisationDeleted` event (specs §13 A5).
- Spring Modulith test must keep passing (`ModuleStructureTest` in `firebreak-app`).

## Decisions adopted for gaps in the specs

test.md §7 lists gaps; this plan adopts each "Suggested resolution" unless stated: emails and team names compare case-insensitively (G-04), trimmed; `PATCH /org` with `workingDays`/`plan`/`purchasedSeats` is a 400 (ORG-012/016); 401 for unauthenticated (G-01: add `UnauthorizedException` handling in `app`); `PUT /org/plan` returns 202 (G-08); invalid transitions (deactivate DEACTIVATED, reactivate ACTIVE, role change on DEACTIVATED) are 409, deactivating INVITED is allowed (G-10); `SeatThresholdReached` fires when a change makes `used == limit` (G-19); `requestSeatQuantity` always gets the current `used` (G-21); `SubscriptionSync` ignores `effectiveAt` older than the last applied (G-23); audit retention default 365, `> 365` on FREE is 403 `PLAN_REQUIRED` (G-47, G-49); password-reset and invite links expire in 60 min (G-31); lockout after 5 failed logins for 15 min (G-32); TOTP ±1 step, no replay (G-34); a link is invalid at exactly `expiresAt` (G-33); a new login link invalidates earlier ones (G-35); provisional user converted becomes `source=MANUAL` and gets an invite (G-36); highest mapped role wins (G-39). Where the owner disagrees, change the one place named in the task and its test.

## Review Focus

1. Two admins act at once at the seat limit (last invite at 4/5, demote the last two Admins) -> exactly one wins, org never exceeds 5 or has zero ACTIVE Admins -> Task 8 concurrency tests (SEAT-032/033).
2. Email in a different case, or with whitespace, creates a duplicate user or fails to find the user a pager just provisioned -> case-insensitive, trimmed everywhere -> Tasks 8, 13 (USR-019/049, PAGE-034/035).
3. A tampered, redelivered or out-of-order `AuditEvent` breaks or forks the hash chain -> dedupe on `eventId`, per-org chain, tamper detected -> Task 6 (AUD-014/017/018/019).
4. Billing provider down or confirming late (out-of-order `SubscriptionSync`) leaves a wrong plan or blocks an admin action -> plan changes only from the provider's confirmation, SPI failures retried and non-blocking -> Tasks 8, 12 (PLAN-027/028, SEAT-037).
5. Month boundary of the "notify admins once per person per month" rule in a non-UTC org, and a paged person who is later seated or deactivated -> bucket in org time zone using `pagedAt`; open grant is never revoked by seat rules -> Tasks 13, 14 (PAGE-025/026/030/033, SEAT-036).

---

## Current status

**Exists (scaffold plan, implemented):**
- [x] `backend/firebreak-admin/pom.xml` (deps: `firebreak-common`, `spring-modulith-api` only); registered in `backend/pom.xml` and `firebreak-app`.
- [x] Packages `com.firebreak.admin` / `.api` (`@NamedInterface("api")`) / `.internal`, each with only a `package-info.java`.
- [x] `firebreak-common`: only `DomainEvent { Instant occurredAt(); }`.
- [x] `firebreak-app`: `FirebreakApplication`, `application.yml`, health test, Modulith structure test; no datasource.
- [x] `specs.md`, `test.md` drafted; git history is two commits (scaffold, specs/tests).

**Missing (everything else):** no test sources in admin; no persistence, REST, security, events, SPIs, domain code; common lacks `OrgId`, `UserId`, `TeamId`, `IncidentId`, `Actor`, `AuditEvent`, `RequestContext`, exceptions, `ApiError`, and `DomainEvent.eventId()/orgId()`; frontend admin feature not started (separate plan, Task 18).

**Phasing:** Tasks 1-13 are MVP (specs §11); Tasks 14-16 are v1; Task 17 verifies across both; Task 18 is the frontend hand-off. Tasks are ordered so each depends only on earlier ones.

---

### Task 1: Common prerequisites (blocking; skip any item common already has)

**Files:**
- Modify: `backend/firebreak-common/src/main/java/com/firebreak/common/DomainEvent.java`
- Create (same package, `com.firebreak.common`): `OrgId`, `UserId`, `TeamId`, `IncidentId`, `Actor`, `IncidentEvent`, `AuditEvent`, `RequestContext`, `ApiError`, `FirebreakException`, `NotFoundException`, `ForbiddenException`, `ConflictException`, `ValidationException`
- Test: `backend/firebreak-common/src/test/java/com/firebreak/common/CommonTypesTest.java`

**Interfaces:**
- Produces (specs from common §2): `record OrgId(UUID value)` (same shape for `UserId`, `TeamId`, `IncidentId`); `DomainEvent { UUID eventId(); OrgId orgId(); Instant occurredAt(); }`; `sealed interface Actor permits UserActor, SystemActor, IntegrationActor` with `UserActor(UserId)`, `SystemActor(String component)`, `IntegrationActor(String source)`; `record AuditEvent(UUID eventId, OrgId orgId, Actor actor, String entityType, String entityId, Action action, String before, String after, Instant occurredAt) implements DomainEvent` with `enum Action {CREATED, UPDATED, DELETED}`; `interface RequestContext { OrgId orgId(); Actor actor(); }`; `record ApiError(String code, String message, List<String> details, String traceId)`; exceptions carry a `String code` (`FirebreakException(String code, String message)`).
- Consumes: nothing.

- [ ] **Step 1: Write failing test `CommonTypesTest`:** `ids_wrap_uuid_and_are_equal_by_value`; `audit_event_is_a_domain_event_with_event_id_and_org`; `actor_variants_are_exhaustive_in_a_switch`; `exceptions_expose_code` (`new ConflictException("LAST_ADMIN","x").code()` equals `"LAST_ADMIN"`).
- [ ] **Step 2: Run** `backend/mvnw.cmd -f backend/pom.xml -pl firebreak-common test` - expect compile FAIL.
- [ ] **Step 3: Implement** the types above. Keep `DomainEvent` additions source-compatible by updating any existing implementor in the repo (grep first).
- [ ] **Step 4: Run** `backend/mvnw.cmd -f backend/pom.xml verify` - expect PASS, Modulith structure test still green.
- [ ] **Step 5: Commit** `feat(common): shared ids, Actor, AuditEvent, exceptions`.

Traces: common §2; admin specs §9; test.md G-01.

---

### Task 2: Persistence, Flyway baseline and test harness

**Files:**
- Modify: `backend/firebreak-admin/pom.xml` (add `spring-boot-starter-jdbc`, `flyway-core`, `flyway-database-postgresql`, `postgresql`, `spring-modulith-starter-jdbc` or events registry, test: `spring-boot-starter-test`, `spring-boot-testcontainers`, `testcontainers-postgresql`, `archunit-junit5`)
- Modify: `backend/firebreak-app/pom.xml` and its tests only as needed so `HealthEndpointTest` still passes (see ambiguity A)
- Create: `src/main/resources/db/migration/admin/V1__admin_baseline.sql` (tables for all §3.1 entities are added by later tasks' own migrations; V1 creates only `admin_schema_marker`)
- Create: `internal/web/AdminApiExceptionHandler.java` is **not** here (app maps exceptions); create test support `src/test/java/com/firebreak/admin/support/{PostgresIT.java, MutableClock.java, FakeBillingProvider.java, FakeAdminNotifier.java, FakeAuthEmailSender.java, FakeAuditVisibilityFilter.java, FakeKms.java, TotpTestGenerator.java}`
- Create: `src/main/java/com/firebreak/admin/api/events/package-info.java`, `api/spi/package-info.java` (`@NamedInterface("events")`, `@NamedInterface("spi")`)
- Test: `src/test/java/com/firebreak/admin/AdminModuleBoundaryTest.java`

**Interfaces:**
- Produces: `PostgresIT` (abstract base: Testcontainers `PostgreSQLContainer` with `@ServiceConnection`, Flyway location `classpath:db/migration/admin`); `MutableClock extends Clock` with `advance(Duration)`; fakes record calls and can be set to throw (fixtures per test.md §1.6).
- Consumes: Task 1 types.

- [ ] **Step 1: Write failing `AdminModuleBoundaryTest` (TC-ADM-NFR-025):** ArchUnit: classes in `com.firebreak.admin..` depend only on `java..`, `org.springframework..`, `com.firebreak.common..`, third-party libs; nothing in `com.firebreak.(incident|people|catalog|...|integrations)..`; classes in `internal..` are not referenced from `api..`.
- [ ] **Step 2: Run** `backend/mvnw.cmd -f backend/pom.xml -pl firebreak-admin -am test -Dtest=AdminModuleBoundaryTest` - FAIL (no ArchUnit dep).
- [ ] **Step 3: Add the dependencies and harness classes;** write a `FlywayMigrationIT extends PostgresIT` asserting migrations apply on an empty database.
- [ ] **Step 4: Run** `backend/mvnw.cmd -f backend/pom.xml verify` - PASS including the app health test (decide per ambiguity A: app tests either start the Postgres container or exclude `DataSourceAutoConfiguration`).
- [ ] **Step 5: Commit** `build(admin): persistence and test harness`.

Traces: NFR-025, specs §9, scaffold plan "no datasource" constraint (relaxed here for admin only).

---

### Task 3: Public API surface (types, interfaces, events, SPIs)

**Files:**
- Create in `com.firebreak.admin.api`: `ApiKeyId`, `OrgRole`, `Plan`, `Feature`, `Capability`, `ContactMethodType`, `ExternalIdType`, `UserSummary`, `TeamSummary`, `OnCallScheduleRef`, `OrgSettings`, `RetentionPolicy`, `GrantResult`, `ApiKeyPrincipal`, `AccessPolicy`, `Entitlements`, `Directory`, `PagedParticipation`, `OrgSettingsQuery`, `SubscriptionSync`, `ApiKeyAuthenticator`, `ContactMethod`, `UserStatus`, `UserSource`
- Create in `api.events`: every event of specs §5 as a record (past tense), each `implements DomainEvent`
- Create in `api.spi`: `AdminNotifier`, `AuthEmailSender`, `BillingProvider`, `AuditVisibilityFilter`, `AdminNotice`, `AuditEntryRef`
- Test: `src/test/java/com/firebreak/admin/api/ApiContractTest.java`

**Interfaces:**
- Produces, exactly as specs §4: the seven interfaces (`AccessPolicy.roleOf/can/require/canActInIncident`; `Entitlements.planOf/has/require/maxStatusPages`; `Directory` with 11 methods incl. `escalationContacts`; `PagedParticipation.grantPagedParticipation/endPagedParticipation/provisionPagedUser`; `OrgSettingsQuery.settings/retention`; `SubscriptionSync.applySubscription(OrgId, Plan, Integer, String, Instant)`; `ApiKeyAuthenticator.authenticate(String): Optional<ApiKeyPrincipal>`), `Page<T>`/`PageRequest` are admin-api records (common has none; flag ambiguity B). Enums: `OrgRole{ADMIN,RESPONDER,VIEWER}`, `Plan{FREE,PAID}`, `Capability` = the 16 rows of specs §3.5, `Feature{SSO_SCIM, STATUS_PAGE_CUSTOM_DOMAIN, STATUS_PAGE_BRANDING, EXTERNAL_MESSAGE_APPROVALS, REPORTING_DASHBOARDS, EXTENDED_AUDIT_RETENTION}`, `ContactMethodType{EMAIL,PHONE_SMS,PHONE_VOICE,SLACK}`, `GrantResult{GRANTED,ALREADY_GRANTED,NOT_NEEDED}`.
- Events: `SeatlessParticipationRecorded(orgId, userId, incidentId, grantedAt, adminNotified)` does **not** implement `IncidentEvent` (K3).
- Consumes: Task 1.

- [ ] **Step 1: Write failing `ApiContractTest`:** `capability_enum_has_16_values_named_as_matrix` (TC-RBAC-026); `no_admin_event_implements_incident_event` and `seatless_participation_recorded_is_plain_domain_event` (TC-EVT-015/019); `no_organisation_deleted_event_exists` (TC-EVT-023); `every_event_has_event_id_and_org_id` (TC-EVT-020); `api_types_do_not_expose_internal` (ArchUnit).
- [ ] **Step 2: Run** `... -Dtest=ApiContractTest` - FAIL.
- [ ] **Step 3: Create the types.** Records and interfaces only, no behaviour. Mark pushed events (`PlanChanged`, `UserDeactivated`, `UserReactivated`, `OrgRoleChanged`, `SeatThresholdReached`, `SeatlessParticipationRecorded`) with a small `api.events.PushedToClients` marker interface so the app relay can filter (TC-EVT-025).
- [ ] **Step 4: Run** the test and `verify` - PASS.
- [ ] **Step 5: Commit** `feat(admin): public api, events and SPIs`.

Traces: specs §4, §5, §3.5; TC-ADM-RBAC-026, EVT-015/019/020/023/025.

---

### Task 4: Permission matrix and entitlement table (pure rules)

**Files:**
- Create: `internal/access/PermissionMatrix.java`, `internal/plan/EntitlementTable.java`
- Test: `internal/access/PermissionMatrixTest.java`, `internal/plan/EntitlementTableTest.java`

**Interfaces:**
- Produces: `PermissionMatrix.allowed(OrgRole role, Capability cap): boolean`; `PermissionMatrix.pagedSeatless(Capability cap): boolean` (true only for `VIEW_INCIDENTS`, `SUBSCRIBE`, `ACT_IN_INCIDENT`, `VIEW_REPORTS`, own-profile); `EntitlementTable.has(Plan, Feature): boolean`; `EntitlementTable.maxStatusPages(Plan): int` (1 both); `EntitlementTable.maxAuditRetentionDays(Plan): int` (365 FREE, `Integer.MAX_VALUE` PAID).
- Consumes: Task 3 enums.

- [ ] **Step 1: Write failing tests.** `admin_has_all_16_capabilities` (RBAC-001); `responder_has_exactly_VIEW_INCIDENTS_SUBSCRIBE_DECLARE_INCIDENT_ACT_IN_INCIDENT_EDIT_PIR_VIEW_REPORTS_EDIT_OWNED_SERVICE_LINKS` (RBAC-002/017); `viewer_has_exactly_VIEW_INCIDENTS_SUBSCRIBE_VIEW_REPORTS` (RBAC-003); `seatless_paged_column` (RBAC-025); `free_has_no_paid_feature_paid_has_all` (PLAN-010); `max_status_pages_is_1_on_both_plans` (PLAN-011); `core_features_not_modelled_as_gated` (PLAN-016, `Feature.values()` has exactly the 6 paid ones).
- [ ] **Step 2: Run** `... -Dtest='PermissionMatrixTest,EntitlementTableTest'` - FAIL.
- [ ] **Step 3: Implement** as `EnumMap`/`EnumSet` tables mirroring specs §3.4/§3.5 (one source of truth each).
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(admin): permission matrix and entitlements`.

Traces: FR-ADM-04; specs §3.4, §3.5; TC-ADM-RBAC-001/002/003/017/025, PLAN-010/011/016.

---

### Task 5: Seat decision rules (pure)

**Files:**
- Create: `internal/seat/SeatPolicy.java`, `SeatDecision.java`, `SeatCounts.java`
- Test: `internal/seat/SeatPolicyTest.java`

**Interfaces:**
- Produces: `record SeatCounts(int admins, int responders)` with `used()`; `enum SeatDecision {ALLOW, REJECT_FREE_LIMIT, WARN_PURCHASED}`; `SeatPolicy.evaluate(Plan plan, Integer purchasedSeats, SeatCounts current, int additionalPaidSeats): SeatDecision` (additional is 0 for swaps Admin<->Responder, 1 for invite/Viewer->paid/reactivate); `SeatPolicy.canDowngrade(SeatCounts): boolean` (`used <= 5`); `SeatPolicy.FREE_LIMIT = 5`; `SeatPolicy.isLastAdmin(long activeAdmins): boolean`.
- Consumes: Task 3 enums.

- [ ] **Step 1: Write failing tests.** `free_at_4_plus_1_allows_and_at_5_plus_1_rejects` (SEAT-002/017); `swap_admin_responder_at_5_allows` (SEAT-016); `free_over_limit_swap_allows_but_new_seat_rejects` (SEAT-030/031); `paid_at_N_returns_warning` (SEAT-023); `paid_within_purchased_allows` (SEAT-005); `paid_1_seat_valid` (PLAN-013); `downgrade_ok_at_5_not_at_6` (PLAN-007/017); property test `seats_used_counts_only_active_and_invited_paid_roles` (SEAT-001).
- [ ] **Step 2: Run** `... -Dtest=SeatPolicyTest` - FAIL.
- [ ] **Step 3: Implement** straight from S2-S4, S9, S11; no I/O.
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(admin): seat policy`.

Traces: S2, S3, S4, S9, S11; FR-ADM-06, §11.1, D9; TC-ADM-SEAT-001/002/005/016/017/023/030/031, PLAN-007/013/017.

---

### Task 6: Audit store (hash chain, pseudonymisation, vault, listener, query)

**Files:**
- Create: `internal/audit/{AuditChain.java, AuditStore.java, AuditListener.java, Pseudonymiser.java, PersonalDataVault.java, AuditService.java}`, `internal/web/AuditController.java`, migration `V2__audit.sql`
- Test: `internal/audit/AuditChainTest.java` (unit), `PseudonymiserTest.java` (unit), `AuditStoreIT.java`, `AuditApiIT.java`, `AuditConcurrencyIT.java`

**Interfaces:**
- Produces: `AuditChain.hash(String prevHash, AuditRecordFields fields): String` (SHA-256 over canonical JSON; first entry's `prevHash` is `"GENESIS"` or the retention checkpoint); `AuditChain.verify(List<AuditEntry>): VerifyResult`; `Pseudonymiser.pseudonymise(OrgId, String json): String` (replaces `name`, `email`, `contactMethods` values of User payloads with vault tokens); `AuditService.append(AuditEvent)` called by `@ApplicationModuleListener AuditListener.on(AuditEvent)`; `AuditService.page(OrgId, UserId viewer, AuditQuery, Cursor): Page<AuditEntryView>` filtered by `Optional<AuditVisibilityFilter>`; `GET /api/v1/audit-events?entityType&entityId&actorId&action&from&to&cursor` (Admin, `VIEW_AUDIT_LOG`, newest first). DB role is INSERT/SELECT only on `audit_entry` (migration grants; revoke UPDATE/DELETE) except a dedicated purge function used by Task 7.
- Consumes: Tasks 1-3.

- [ ] **Step 1: Write failing tests.** Unit: `chain_verifies_for_100_entries` (AUD-003); `altered_before_json_fails_verify_at_that_index` (AUD-014); `chains_are_per_org` (AUD-004); `pseudonymiser_replaces_name_email_contacts_with_tokens` (AUD-005/016). IT: `foreign_module_audit_event_is_stored_with_actor_entity_before_after` (AUD-001, EVT-026); `redelivered_event_id_stored_once` (AUD-017, EVT-027); `out_of_order_delivery_chains_by_recordedAt_and_lists_by_occurredAt` (AUD-018, EVT-028; G-45); `concurrent_appends_keep_one_linear_chain` (AUD-019, 50 threads); `app_db_role_cannot_update_or_delete` (AUD-011, NFR-018); `no_update_or_delete_endpoint` (AUD-010); `restricted_entries_hidden_by_filter` and `no_filter_bean_shows_all_to_admins` (AUD-006/007); `non_admin_403` (AUD-012); `foreign_org_isolated` (AUD-013); `invalid_filter_400` and `from_to_inclusive_boundaries` (AUD-015/023); `unknown_org_audit_event_is_rejected_and_logged` (EVT-029, G-44); `admin_listens_to_no_other_module_event` (EVT-030, ArchUnit on `@ApplicationModuleListener` parameter types).
- [ ] **Step 2: Run** `... -Dtest='AuditChainTest,PseudonymiserTest'` then the ITs - FAIL.
- [ ] **Step 3: Implement.** Append under a per-org advisory lock (`pg_advisory_xact_lock(hashtext(orgId))`) so concurrent appends serialise; vault values encrypted via a `KmsPort` (internal interface, `FakeKms` in tests, real KMS adapter lives outside this plan). The query uses keyset pagination on `(occurredAt desc, id desc)`; indexes `(org_id, occurred_at)` and `(org_id, entity_type, entity_id)` (NFR-009).
- [ ] **Step 4: Run** all audit tests - PASS.
- [ ] **Step 5: Commit** `feat(admin): audit store with hash chain`.

Traces: FR-ADM audit, NFR-07, NFR-08, B4; specs §3.1 AuditEntry/PersonalDataVault, §6, §7 `/audit-events`; AC13; TC-ADM-AUD-001..024, EVT-026..030, NFR-018.

---

### Task 7: Organisation, sign-up, settings and retention policy

**Files:**
- Create: `internal/org/{Organisation.java, OrgService.java, OrgRepository.java, OrgSettingsQueryImpl.java}`, `internal/retention/{RetentionService.java, AuditPurgeJob.java}`, `internal/web/{OrgController.java, RetentionController.java, MeController.java}` (GET `/me` capabilities added in Task 11), migration `V3__org.sql`
- Test: `internal/org/OrgServiceIT.java`, `OrgApiIT.java`, `internal/retention/RetentionIT.java`

**Interfaces:**
- Produces: `OrgService.signUp(SignUpCommand(orgName, creatorName, email, rawPassword)): OrgId` (creates FREE org, ACTIVE Admin, one ADMIN seat, publishes `OrganisationCreated` + `UserCreated`, audits) - uses user/seat repositories from Task 8 via a small package-private `UserRepository`; so create `V3__org.sql` with `organisation`, `retention_policy` and let Task 8 add `app_user`/`seat`. Sign-up therefore lands its user part in Task 8 (Step 2 of Task 8 wires `signUp` to create the Admin; Task 7 tests that depend on it are marked and finished there). `OrgSettings(String name, ZoneId timezone, Set<DayOfWeek> workingDays, Plan plan)`; `RetentionService.update(OrgId, RetentionPolicy): void`; `AuditPurgeJob.run()` deletes entries strictly older than `auditRetentionDays` and stores a checkpoint hash (G-48).
- REST: `POST /orgs`, `GET|PATCH /org`, `GET /org/entitlements`, `GET|PUT /org/retention`.
- Consumes: Tasks 3, 4, 6.

- [ ] **Step 1: Write failing tests.** `new_org_defaults_indefinite_and_365_audit` (RET-001, AC15); `patch_name_publishes_settings_changed_and_audit` (ORG-005); `patch_timezone_returns_in_settings` (ORG-006); `settings_always_mon_fri` (ORG-007, AC29); `blank_name_400_no_events` (ORG-010/011); `patch_workingDays_plan_or_seats_is_400` (ORG-012/016); `invalid_timezone_400` (ORG-015); `responder_and_viewer_patch_403` (ORG-013/014); `get_org_member_and_apikey` (ORG-003/004); `entitlements_free_all_false_paid_all_true` (ORG-008/009); `cross_org_isolated` (ORG-021); `unauthenticated_401` (ORG-017); `unicode_name_roundtrip` (ORG-018); `no_change_patch_no_event` (ORG-020); `audit_below_365_rejected_above_365_free_403_PLAN_REQUIRED_above_365_paid_ok` (RET-003/004/007/008/015); `incident_retention_set_N_days_and_back_to_INDEFINITE` (RET-002/006/010); `retention_change_publishes_RetentionPolicyChanged` (RET-002, EVT-018); `purge_deletes_only_strictly_older_and_keeps_checkpoint_so_chain_verifies` (RET-005/011/012); `admin_purges_only_audit` (RET-013); `non_admin_retention_403` (RET-009); `no_region_attribute` (ORG-023); `sign_up_creates_free_org_admin_one_seat` (ORG-001/002, AC1, written here, green after Task 8).
- [ ] **Step 2: Run** `... -Dtest='OrgServiceIT,OrgApiIT,RetentionIT'` - FAIL.
- [ ] **Step 3: Implement** with `JdbcClient`; org name max length 200 (adopted for G-05); timezone via `ZoneId.of`. Retention `FREE` effective audit retention is `min(stored, 365)` (G-25).
- [ ] **Step 4: Run** - PASS (sign-up test deferred to Task 8, marked `@Disabled("Task 8")` then re-enabled there).
- [ ] **Step 5: Commit** `feat(admin): organisation, settings, retention`.

Traces: FR-ADM-01 (nav only), NFR-11, G4; specs §3.1 Organisation/RetentionPolicy, §7; AC1, AC14, AC15, AC29; TC-ADM-ORG-001..023, RET-001..015.

---

### Task 8: Users, contact methods, seats lifecycle and last-Admin rule

**Files:**
- Create: `internal/user/{User.java, UserService.java, UserRepository.java, ContactMethodValidator.java, UserDirectoryQueries.java}`, `internal/seat/{Seat.java, SeatService.java, SeatRepository.java}`, `internal/web/{UserController.java, SeatController.java}`, migration `V4__users_seats.sql`
- Modify: `OrgService.signUp` (Task 7) to create Admin + seat
- Test: `internal/user/ContactMethodValidatorTest.java` (unit), `UserServiceIT.java`, `UserApiIT.java`, `SeatServiceIT.java`, `SeatConcurrencyIT.java`

**Interfaces:**
- Produces: `UserService.invite(OrgId, Actor, InviteCommand(name,email,orgRole,boolean acknowledgeSeatWarning)): UserId`; `changeRole(OrgId, Actor, UserId, OrgRole, boolean ack)`; `deactivate(OrgId, Actor, UserId)`; `reactivate(OrgId, Actor, UserId, boolean ack)`; `updateProfile(OrgId, Actor, UserId, ProfilePatch)`; `selfUpdate(OrgId, UserId, SelfPatch)`; `acceptInvite(token, rawPassword)` (token from `AuthEmailSender.sendInvite`; endpoint `POST /auth/invite/accept`, G-02). `ContactMethodValidator.validate(List<ContactMethod>)` (E.164 `^\+[1-9]\d{1,14}$`, PUSH rejected, one primary per type). All mutating seat paths run in one transaction that locks the org row (`select ... for update`) before calling `SeatPolicy.evaluate` and `isLastAdmin`; reject with `ConflictException` codes `SEAT_LIMIT_FREE`, `SEAT_WARNING_PURCHASED`, `LAST_ADMIN`. On acknowledged purchased overrun call `BillingProvider.requestSeatQuantity(org, used)` after commit, retried, never failing the request (NFR-02). REST per specs §7 `/users*`, `/me` PATCH.
- Consumes: Tasks 3-7; fakes from Task 2.

- [ ] **Step 1: Write failing tests (unit then IT/API).** Unit `ContactMethodValidatorTest`: accepts `+14155550123`, `+919812345678`; rejects `(415) 555-0123`, `004415550123`, `+0123`, 16-digit; rejects `PUSH`; rejects two primary EMAIL (USR-013/015/027/028/029). IT/API: `invite_within_limit_creates_invited_user_seat_and_sends_invite` (USR-001); `viewer_invite_no_seat` (USR-002); `accept_invite_activates_seat_unchanged` (USR-003); `free_5_of_5_blocks_invite_role_reactivate_with_409_SEAT_LIMIT_FREE_and_nothing_changes` (SEAT-017..020, AC2); `pending_invite_counts` (SEAT-021, AC3); `ack_does_not_bypass_free_limit` (SEAT-022); `paid_at_N_without_ack_409_SEAT_WARNING_PURCHASED_with_ack_applies_and_requests_N_plus_1_purchased_stays_N` (SEAT-006/007/008/023/024, AC4); `demote_and_deactivate_release_seat_immediately` (SEAT-004, USR-010); `last_admin_deactivate_or_demote_409_LAST_ADMIN_incl_invited_admin_not_counting` (SEAT-025/026/027, AC9); `billing_failure_does_not_block_change` (SEAT-037); `api_keys_never_count` (SEAT-040, written in Task 11); `concurrent_invites_at_4_of_5_one_wins` (SEAT-032); `concurrent_demotion_of_last_two_admins_one_wins` (SEAT-033); duplicates: `duplicate_email_same_case_insensitive_409` (USR-018/019), `email_trimmed` (USR-049); validation 400s (USR-020/021/022); permissions 403 (USR-023/024/025/026); cross-org 404 (USR-031/032/033); anonymised/deleted rules (USR-034/035); invalid transitions per decisions list (USR-042/043, SEAT-029/038); pagination `GET /users` 50 default, filters, tampered or foreign cursor 400, stable cursor (USR-004/005/039/040/041); `deactivation_ends_sessions` via pushed `UserDeactivated` (USR-045, finished in Task 10); `events_and_audit_for_each_change` (EVT-004..009, EVT-022). `OrgRoleChanged` carries actor and is pushed.
- [ ] **Step 2: Run** `... -Dtest='ContactMethodValidatorTest,UserServiceIT,UserApiIT,SeatServiceIT,SeatConcurrencyIT'` - FAIL.
- [ ] **Step 3: Implement.** Seat row per user (history kept); `Seat.type == orgRole` invariant enforced in `SeatService` only; user search uses `lower(email)`/`lower(name)` with a trigram or prefix index and parameter binding; cursor is an opaque signed token embedding `orgId`. `UserCreated` etc. carry personal fields per specs §5; the audit payload goes through `Pseudonymiser`.
- [ ] **Step 4: Run** all above plus the Task 7 sign-up test (re-enable) - PASS.
- [ ] **Step 5: Commit** `feat(admin): users, seats lifecycle, last-admin rule`.

Traces: FR-ADM-02/04/06, §11.1; S1-S4, S7-S9, S12 (conversion); specs §3.1 User/Seat/ContactMethod, §3.2, §7 users; AC2-4, AC9, AC24, AC30; TC-ADM-USR-*, SEAT-001..040 (except 010/014/015), EVT-004..009.

---

### Task 9: Teams and Directory API

**Files:**
- Create: `internal/team/{Team.java, TeamService.java, TeamRepository.java}`, `internal/directory/DirectoryImpl.java`, `internal/web/TeamController.java`, migration `V5__teams.sql`
- Test: `internal/directory/EscalationContactsTest.java` (unit), `TeamServiceIT.java`, `TeamApiIT.java`, `DirectoryIT.java`

**Interfaces:**
- Produces: `TeamService.create(OrgId, Actor, CreateTeam(name, onCallScheduleRef?, memberIds?, leadIds?, escalationContactIds?)): TeamId` (G-12: `memberIds` accepted on create); `update`, `setMembers(OrgId, Actor, TeamId, List<UserId>)`, `archive`. `EscalationContacts.resolve(TeamSummary, Map<UserId,UserStatus>): List<UserId>` pure (D1: contacts else leads else members, ACTIVE only; contacts present but none active falls through, G-15). `DirectoryImpl implements Directory` (11 methods; everything org-scoped; `search` excludes ANONYMISED, G-16; `users(org, ids)` one query). REST `/teams*` per specs §7.
- Consumes: Tasks 3, 8.

- [ ] **Step 1: Write failing tests.** Unit: `contacts_when_set` / `leads_fallback` / `members_fallback` / `only_active_members` / `contacts_all_deactivated_falls_back_to_leads` / `empty_team_empty_list` (DIR-010/011/012/017/018/019, AC28). IT/API: create and rename with duplicate name 409 case-insensitive among non-archived (TEAM-009/022), archived name reusable (TEAM-006), lead/contact must be members (TEAM-010/011/012), removing a lead drops it from leads/contacts (TEAM-018), removing member clears that user's `primaryTeamId` (TEAM-023, G-13), `PUT members` diff in `TeamMembershipChanged` with no event when unchanged (TEAM-003/019/020/021), archive publishes `TeamArchived`, archived team read-only 409 and repeat archive no-op (TEAM-005/024/028), each provider ref accepted and unknown provider 400 (TEAM-002/015), no DELETE (TEAM-017), concurrent same-name create (TEAM-025), 5,000-member `PUT` (TEAM-027), `primaryTeamId` must be in the user's teams (USR-012/030, finished here). Directory: `findTeamByName` ignores archived (DIR-014), foreign ids invisible (DIR-013/015), unknown team `NotFoundException` (DIR-016), empty collection no query (DIR-020), batch of 5,000 bounded queries (DIR-021), email case-insensitive (DIR-022), `externalId` SLACK lookup (DIR-004), `search` by name for PIR (DIR-005).
- [ ] **Step 2: Run** `... -Dtest='EscalationContactsTest,TeamServiceIT,TeamApiIT,DirectoryIT'` - FAIL.
- [ ] **Step 3: Implement.** Team writes lock the team row; unique index on `(org_id, lower(name)) where not archived`.
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(admin): teams and directory`.

Traces: FR-ADM-02, D1, H2, A3 (specs §13), B5; specs §3.1 Team, §4 Directory, §7 teams; AC27-28; TC-ADM-TEAM-001..028, DIR-001..024, EVT-010..012.

---

### Task 10: Local login, sessions, TOTP, password reset

**Files:**
- Create: `internal/auth/{PasswordHasher.java, TotpService.java, LoginService.java, SessionService.java, LoginRateLimiter.java, PasswordResetService.java, LocalCredential.java}`, `internal/web/AuthController.java`, migration `V6__auth.sql`
- Test: `internal/auth/TotpServiceTest.java`, `LoginRateLimiterTest.java` (unit), `LoginServiceIT.java`, `AuthApiIT.java`

**Interfaces:**
- Produces: `LoginService.login(OrgLookup, email, password, Optional<String> totp): LoginResult` (`SESSION`, `TOTP_REQUIRED`, `ENROLMENT_REQUIRED`); `TotpService.enrol(UserId): EnrolmentInfo`, `verify(UserId, code): boolean` (±1 step, no replay via last-used step); `SessionService.create/invalidate/invalidateAll(UserId)` (sessions end within 2 s of `UserDeactivated`); `PasswordResetService.request(email)` (always 202), `confirm(token, newPassword)`; endpoints `/auth/login`, `/auth/logout`, `/auth/totp/enroll`, `/auth/totp/verify`, `DELETE /auth/totp`, `/auth/password-reset[/confirm]`, `/auth/invite/accept`. Password hashing: Argon2id (Spring Security crypto); tokens: 32 random bytes, stored as SHA-256 hash. Lockout 5 failures/15 min, rate limit per IP+email.
- Consumes: Tasks 2, 8; `AuthEmailSender` fake.

- [ ] **Step 1: Write failing tests.** Unit: `totp_accepts_current_and_adjacent_step_rejects_two_steps_and_replay` (AUTH-032, G-34); `lockout_after_5_and_clears_after_15_min_or_reset` (AUTH-029/033, MutableClock). IT/API: `responder_and_viewer_without_totp_password_only` (AUTH-001/002); `responder_with_totp_must_give_code` (AUTH-003); `admin_password_plus_totp` (AUTH-004); `admin_without_totp_session_only_allows_enrolment_until_enrolled` (AUTH-005, RBAC-023, AC21); `admin_wrong_or_missing_totp_denied` (AUTH-016); `admin_cannot_remove_totp_403` (AUTH-017) and non-admin can (AUTH-007); `logout_ends_session` (AUTH-008); reset flow + bad token + unknown email same response (AUTH-009/015/027/037); wrong password and unknown email identical responses (AUTH-014/015); deactivated, anonymised, invited, provisional cannot password-login (AUTH-018/019/020/021); email case-insensitive login (AUTH-036); rate limit 429 (AUTH-028, KEY side in Task 11); `login_works_with_all_spis_failing` (AUTH-013, NFR-001); no external call on login (NFR-003, NFR-001).
- [ ] **Step 2: Run** `... -Dtest='TotpServiceTest,LoginRateLimiterTest,LoginServiceIT,AuthApiIT'` - FAIL.
- [ ] **Step 3: Implement.** TOTP secret held via `KmsPort` reference (`FakeKms` in tests); session store is DB-backed (no external dependency, NFR-01); the global-email-uniqueness question (G-03) is resolved by making login email unique across orgs: add a unique index on `lower(email)` and make sign-up/invite return 409 for an email in another org (ORG-022, USR-036).
- [ ] **Step 4: Run** all auth tests plus the deferred `deactivation_ends_sessions` (USR-045) - PASS.
- [ ] **Step 5: Commit** `feat(admin): local login, TOTP, password reset`.

Traces: B1, NFR-01, NFR-06; specs §3.1 LocalCredential, §7.1 auth rows, §10 NFR-01/06; AC21; TC-ADM-AUTH-001..009/013..020/026..029/032/033/036/037, NFR-001..003, 016.

---

### Task 11: AccessPolicy, request authorisation and API keys

**Files:**
- Create: `internal/access/{AccessPolicyImpl.java, AccessCache.java, GrantLookup.java}`, `internal/apikey/{ApiKey.java, ApiKeyService.java, ApiKeyAuthenticatorImpl.java}`, `internal/web/{ApiKeyController.java}`, extend `MeController` (`GET /me` capabilities), migration `V7__api_keys.sql`
- Test: `internal/access/AccessPolicyIT.java`, `AdminEndpointAuthorisationIT.java`, `internal/apikey/ApiKeyServiceIT.java`, `ApiKeyApiIT.java`

**Interfaces:**
- Produces: `AccessPolicyImpl implements AccessPolicy`: resolves role for `UserActor` (ACTIVE only), `IntegrationActor("api-key:<id>")` (role of the key, valid key only), and `SystemActor` (defined as: all capabilities except none; G-18 - adopt "no org capabilities, `can` is false" and flag); `canActInIncident` = role has `ACT_IN_INCIDENT` or an OPEN `PagedParticipationGrant` (lookup interface `GrantLookup.hasOpenGrant(OrgId, UserId, IncidentId)`, implemented in Task 13). Per-org in-memory cache invalidated by admin's own events (`OrgRoleChanged`, `UserDeactivated`, `UserReactivated`, `PlanChanged`, grant changes). `ApiKeyService.create(OrgId, Actor, CreateKey(name, role, Instant expiresAt?)): CreatedKey(ApiKeyId, String rawSecret)` (format `fbk_<8 prefix>_<secret>`, shown once; `expiresAt` in the past -> 400, G-37); `revoke`; `ApiKeyAuthenticatorImpl.authenticate(raw): Optional<ApiKeyPrincipal(OrgId, ApiKeyId, OrgRole)>` (lookup by prefix then constant-time hash compare; updates `lastUsedAt`; rate-limited).
- Consumes: Tasks 4, 8, 10.

- [ ] **Step 1: Write failing tests.** `can_and_roleOf_per_role_from_matrix` (RBAC-004/005/012/013/014/018); `apikey_actor_resolves_role_from_key` (RBAC-008/020, KEY-006); `deactivated_user_has_no_capabilities` (RBAC-019); `canActInIncident_ignores_incident_restriction` (RBAC-010); `cache_invalidated_on_role_change_immediately` (RBAC-021, NFR-027); `responder_and_viewer_403_on_every_admin_endpoint` using the exhaustive endpoint list of RBAC-015 (RBAC-015/016, AC10); `admin_role_key_may_call_admin_endpoints_actor_is_apikey` (RBAC-024, G-17 adopted: allowed); `GET /me` returns the role's capability set (USR-008, RBAC-011). Keys: `create_returns_secret_once_list_never` (KEY-001/002, AC12); `authenticate_valid_and_actor_is_IntegrationActor` (KEY-003/004); `revoke_soft_then_auth_fails_and_revoke_twice_is_idempotent` (KEY-005/009/018); `expired_fails_and_boundary_is_exclusive` (KEY-010/017); `unknown_or_malformed_returns_empty_and_401` (KEY-011); `non_admin_cannot_manage` (KEY-012); payload validation, foreign key 404, org scoping, prefix collision, unicode/duplicate names (KEY-013..015/019/023); `secret_not_in_logs_or_db_plain` (KEY-020, NFR-011/013); rate limit (KEY-021); `keys_never_use_seats` (KEY-007, SEAT-040, AC24); `creator_deactivated_key_still_works` (KEY-022; G-38 adopted: keys persist); events `ApiKeyCreated/Revoked` carry no secret (KEY, EVT-016).
- [ ] **Step 2: Run** `... -Dtest='AccessPolicyIT,AdminEndpointAuthorisationIT,ApiKeyServiceIT,ApiKeyApiIT'` - FAIL.
- [ ] **Step 3: Implement.** Authorisation is checked in a single `AdminSecurity.require(Capability)` call used by every controller (so the RBAC-015 test is table-driven over controller mappings, failing on any unguarded endpoint).
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(admin): access policy and API keys`.

Traces: FR-ADM-04, FR-ADM-05, NFR-03, NFR-06; specs §3.5, §4 AccessPolicy/ApiKeyAuthenticator, §7 api-keys, §10; AC10, AC12, AC24; TC-ADM-RBAC-004..027, KEY-001..023, USR-008.

---

### Task 12: Plans, billing and `SubscriptionSync`

**Files:**
- Create: `internal/plan/{PlanService.java, SubscriptionSyncImpl.java, EntitlementsImpl.java, EntitlementCache.java}`, `internal/web/PlanController.java`, migration `V8__plan.sql` (billing refs, `last_applied_effective_at`)
- Test: `internal/plan/PlanServiceIT.java`, `SubscriptionSyncIT.java`, `PlanApiIT.java`

**Interfaces:**
- Produces: `EntitlementsImpl implements Entitlements` (`require` throws `ForbiddenException("PLAN_REQUIRED", ...)`); `SubscriptionSyncImpl.applySubscription(OrgId, Plan, Integer purchasedSeats, String subscriptionRef, Instant effectiveAt)` - the only writer of `plan`/`purchasedSeats`; idempotent; ignores `effectiveAt` older than last applied; publishes `PlanChanged(orgId, oldPlan, newPlan, purchasedSeats)` only on change; PAID requires `purchasedSeats >= 1`, FREE stores null; if provider ends subscription with > 5 used -> FREE, no demotions, S3 blocks new paid seats. `PlanService.checkout(OrgId, Actor, Plan, int seats): URI`; `portal(OrgId): URI`; `requestDowngrade(OrgId, Actor)`: 409 `DOWNGRADE_SEAT_LIMIT` when used > 5 else `BillingProvider.requestPlanChange(org, FREE)`, plan changes only after `applySubscription`. REST `POST /org/billing/checkout`, `GET /org/billing/portal`, `PUT /org/plan` (202).
- Consumes: Tasks 4, 5, 7, 8; `FakeBillingProvider`.

- [ ] **Step 1: Write failing tests.** `checkout_returns_provider_url_plan_unchanged` (PLAN-001, A1); seats 1 ok, 0/negative/missing 400, plan FREE 400 (PLAN-002/020/021); `portal_url` (PLAN-003); `confirmation_upgrades_free_to_paid_and_publishes_PlanChanged_pushed` (PLAN-004/032, AC4); `applySubscription_twice_same_payload_one_event` (PLAN-005); `seat_count_change_only_publishes_PlanChanged` (PLAN-006, SEAT-009); `downgrade_with_5_used_asks_provider_and_stays_PAID_until_confirmed` (PLAN-007, AC22, 202); `downgrade_with_6_used_or_pending_invites_409_nothing_changes` (PLAN-017/018); `downgrade_confirmed_keeps_sso_config_and_entitlement_false` (PLAN-008, AC22) and `re_upgrade_turns_features_back_on` (PLAN-009); `paid_with_1_seat_ok_maxStatusPages_1` (PLAN-013, PLAN-011, AC23); `subscription_ended_with_6_used_moves_to_FREE_no_demotion_blocks_new_seats` (PLAN-014, SEAT-030); `PUT_plan_PAID_rejected` (PLAN-022); `null_or_zero_seats_on_PAID_rejected` (PLAN-023); `no_other_code_writes_plan_or_seats` (PLAN-024, ArchUnit on repository method); already-FREE `PUT` -> 409 (PLAN-025); `provider_down_on_checkout_503_style_error_no_state_change` and `billing_outage_never_changes_plan` (PLAN-026/027, NFR-004); `out_of_order_update_ignored` (PLAN-028); `entitlement_cache_invalidated_on_PlanChanged_across_nodes` (PLAN-029); `provider_lowering_seats_below_used_keeps_users_and_notifies_admins` (PLAN-030); `downgrade_keeps_extended_audit_value_but_applies_365` (PLAN-031); `require_throws_PLAN_REQUIRED_on_free_passes_on_paid` (PLAN-015/019); `planOf` (PLAN-012); non-admin 403 for billing endpoints (RBAC-015).
- [ ] **Step 2: Run** `... -Dtest='PlanServiceIT,SubscriptionSyncIT,PlanApiIT'` - FAIL.
- [ ] **Step 3: Implement.** `SubscriptionSyncImpl` locks the org row; SPI calls after commit via the Modulith event registry or a retrying `@TransactionalEventListener` (NFR-004).
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(admin): plans, billing and entitlements`.

Traces: §11.1, D7, D9, A1, A2, A4, A5; S11; specs §3.4, §4 Entitlements/SubscriptionSync, §7 billing; AC4, AC22, AC23; TC-ADM-PLAN-001..032, EVT-003.

---

### Task 13: Paged participation, provisional users and one-time login links

**Files:**
- Create: `internal/paged/{PagedParticipationImpl.java, PagedGrant.java, PagedGrantRepository.java, AdminNoticePolicy.java}`, `internal/auth/{OneTimeLoginLinkService.java}`, `internal/web/{LoginLinkController.java}`, migration `V9__paged_grants.sql`
- Test: `internal/paged/AdminNoticePolicyTest.java` (unit), `PagedParticipationIT.java`, `internal/auth/OneTimeLoginLinkIT.java`

**Interfaces:**
- Produces: `PagedParticipationImpl implements PagedParticipation` and `GrantLookup` (Task 11): `grantPagedParticipation` idempotent per (user, incident), re-opens after ENDED (G-27), returns `NOT_NEEDED` for ADMIN/RESPONDER, rejects DEACTIVATED/ANONYMISED users with `ConflictException` (G-28), makes **no** seat/plan call; `endPagedParticipation` no-op when absent. `AdminNoticePolicy.shouldNotify(boolean firstGrantThisMonth)`; month bucket = calendar month of `pagedAt` in the org time zone (G-26). Publishes `SeatlessParticipationRecorded` once per new grant with `adminNotified` true only for the first grant of that user in the month. `provisionPagedUser(org, email, displayName, incident)` idempotent per (org, lower(email)): returns existing user or creates ACTIVE VIEWER `PAGED_PROVISIONAL` with no seat and sends one link via `AuthEmailSender.sendLoginLink`; blank name falls back to email local part (G-29); DEACTIVATED user's email -> `ConflictException` (G-28). `OneTimeLoginLinkService.issue(OrgId, UserId, Optional<IncidentId>)`: 15-min expiry, single use, hash only, issuing a new link invalidates earlier ones. Endpoints `POST /auth/login-link` (always 202), `GET /auth/login-link/{token}` (redirect to incident).
- Consumes: Tasks 8, 10, 11, `AuthEmailSender` fake.

- [ ] **Step 1: Write failing tests.** Unit: `notify_only_for_first_grant_in_month`; `month_boundary_in_Asia_Kolkata` (PAGE-025: pagedAt 2026-12-31T19:00Z is January in `ORG_TZ`); `same_org_month_different_utc_month` (PAGE-026). IT: `viewer_acts_only_in_paged_incident_on_free_5_of_5` (PAGE-001, AC5); `grant_event_once_and_repeat_ALREADY_GRANTED` (PAGE-002/003, AC6); `responder_and_admin_NOT_NEEDED_records_nothing` (PAGE-007/008, AC7); `second_incident_same_month_listed_not_notified_next_month_notified` (PAGE-005/006, AC6); `end_participation_stops_acting_and_regrant_reopens` (PAGE-009/023/031/032); `no_seat_or_plan_rule_closes_open_grant` property over random role changes, deactivation of others, downgrade (PAGE-024, SEAT-036, AC8); `paid_over_purchased_no_seat_check` (PAGE-017/038); `viewer_upgraded_while_grant_open_keeps_grant_usable` (PAGE-030); `concurrent_same_grant_one_row` and `concurrent_first_grants_exactly_one_notified` (PAGE-027/028); `notifier_failure_does_not_block_grant` (PAGE-037); `grant_for_foreign_org_user_not_found` (PAGE-019); `provision_unknown_email_creates_one_viewer_and_one_link_second_call_same_user` (PAGE-012/013, AC25); `provision_existing_user_returns_it_no_link` (PAGE-014); `email_case_and_concurrent_provision` (PAGE-034/035); invalid email, blank name, deactivated (PAGE-022/039/040). Links: `link_works_once_expires_15_min_exclusive_boundary` (AUTH-011/012/024/025/030/031, AC25); tampered/random token 401 (AUTH-026); `login_link_endpoint_202_for_unknown_and_non_provisional_emails_sends_only_to_provisional` (AUTH-010/022/023); concurrent use of one link, one wins (AUTH-034); new link invalidates previous (AUTH-035); token stored hashed (AUTH-039); `provisional_scope_after_link_sign_in_only_granted_incidents` (AUTH-040, PAGE-015/018); converted provisional gets invite and `source=MANUAL` (USR-016/017, AUTH-038); link allowed when SSO enforced (SSO-046, finished in Task 15).
- [ ] **Step 2: Run** `... -Dtest='AdminNoticePolicyTest,PagedParticipationIT,OneTimeLoginLinkIT'` - FAIL.
- [ ] **Step 3: Implement.** Concurrency via unique index `(org_id, user_id, incident_id)` + `insert ... on conflict do nothing` and a per-(user, month) notice row `unique (org_id, user_id, month)` to decide `adminNotified` atomically.
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(admin): paged participation, provisional users, login links`.

Traces: FR-ADM-06 (paged rule from MVP), §11.1, A6, A7, S5-S7, S12; specs §3.1 PagedParticipationGrant/OneTimeLoginLink, §4 PagedParticipation, §7.1; AC5-8, AC25; TC-ADM-PAGE-001..040 (except 004/010/011/016/020/021/036), AUTH-010..012/021..026/030/031/034/035/038/039/040, EVT-014/015.

---

### Task 14: [v1] Seat management, seatless list and admin notices

**Files:**
- Create: `internal/seat/{SeatUsageQuery.java, SeatThresholdPublisher.java}`, `internal/paged/{SeatlessParticipationQuery.java, AdminDigestJob.java}`, extend `SeatController`
- Test: `internal/seat/SeatUsageIT.java`, `internal/paged/SeatlessParticipationApiIT.java`, `AdminDigestIT.java`

**Interfaces:**
- Produces: `GET /seats` -> `{plan, used, limit, purchased, byRole}` + seat list (FREE `limit=5`, `purchased=null`); `GET /seats/seatless-participation?status=NEW&cursor=` and `POST .../{grantId}/seen` (Admin only; foreign/unknown id 404); `SeatThresholdReached(orgId, used, limit, kind)` published when a change brings `used == limit` (G-19); `AdminDigestJob.run()` sends `AdminNotifier.notifyAdmins(org, AdminNotice)` once per seatless person per month, daily cadence (G-50: ambiguity C) plus push via `SeatlessParticipationRecorded` where `adminNotified`; seat warnings, SCIM role fallbacks use the same notifier (retried, non-blocking).
- Consumes: Tasks 8, 12, 13.

- [ ] **Step 1: Write failing tests.** `seats_shape_free_and_paid` (SEAT-010); `threshold_event_at_free_5_and_purchased_limit_pushed_to_admins` (SEAT-014/015, EVT-013); `seatless_list_paged_isolated_every_paged_person_counted` (PAGE-004/016/036); `mark_seen_and_foreign_grant_404` (PAGE-010/021); `responder_403_on_seatless_list` (PAGE-020); `digest_once_per_person_per_month_even_across_incidents` (PAGE-011, S6); `notifier_down_retried_never_blocks` (NFR-004).
- [ ] **Step 2: Run** `... -Dtest='SeatUsageIT,SeatlessParticipationApiIT,AdminDigestIT'` - FAIL.
- [ ] **Step 3: Implement** reading existing tables; the digest job is `@Scheduled` with `Clock`, idempotent via a `notified_at` column.
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(admin): seat management and seatless notices`.

Traces: FR-ADM-06 [v1]; S4, S6, A6; specs §7 seats, §11 v1; TC-ADM-SEAT-010/014/015, PAGE-004/010/011/016/020/021/036/037, EVT-013.

---

### Task 15: [v1] SSO (SAML/OIDC), SCIM and break-glass login

**Files:**
- Create: `internal/sso/{SsoConfig.java, SsoService.java, SamlAcsHandler.java, OidcCallbackHandler.java, JitProvisioner.java, GroupRoleMapper.java, BreakGlassPolicy.java}`, `internal/scim/{ScimTokenService.java, ScimUserResource.java, ScimGroupResource.java, ScimController.java}`, `internal/web/SsoController.java`, migration `V10__sso_scim.sql`; add `spring-security-saml2-service-provider` and `spring-security-oauth2-client` (or `spring-security-oauth2-jose`) to the admin pom
- Test: `internal/sso/GroupRoleMapperTest.java`, `BreakGlassPolicyTest.java` (unit), `SsoSettingsIT.java`, `SamlLoginIT.java`, `OidcLoginIT.java`, `ScimApiIT.java`, `BreakGlassIT.java`

**Interfaces:**
- Produces: `GroupRoleMapper.map(Collection<String> groups, Map<String,OrgRole> mappings): OrgRole` (highest wins, default VIEWER, G-39); `BreakGlassPolicy.allows(SsoConfig, OrgRole): boolean` (enforced && enabled && role in {ADMIN, RESPONDER}; Viewer never; after downgrade to FREE SSO is not enforced, G-42); `JitProvisioner.provision(OrgId, ExternalIdentity)` applies S10: if the mapped role would break S3/S4 -> VIEWER + `AdminNotifier` seat warning; SCIM: `GET|POST /scim/v2/Users`, `GET|PUT|PATCH|DELETE /scim/v2/Users/{id}` (DELETE and `active=false` -> deactivate, never hard delete, S9 enforced and admins notified when it hits the last Admin, G-41), `/Groups` -> Teams (DELETE archives), discovery endpoints, bearer SCIM token (hash, one per org, `POST /sso/scim-token` creates/rotates, returned once). `GET|PUT /sso` (Admin, `Entitlements.require(SSO_SCIM)`), `GET /auth/sso/{orgSlug}/start` (adds `slug` to Organisation, G-06), `GET /auth/saml/{orgId}/metadata`, `POST /auth/saml/{orgId}/acs`, `GET /auth/oidc/{orgId}/callback`. Break-glass: `/auth/login` (Task 10) consults `BreakGlassPolicy`; each use writes an `AuditEvent` and calls `AdminNotifier`. Publishes `SsoSettingsChanged`.
- Consumes: Tasks 8, 10, 12; SAML IdP / OIDC simulators.

- [ ] **Step 1: Write failing tests.** Unit: mapping table (SSO-008/009/038), `BreakGlassPolicy` matrix (SSO-017/018/023/024). IT: `save_saml_on_paid_secret_is_kms_ref_breakGlass_default_false` (SSO-001/002/003); `sp_metadata_and_start_redirect` (SSO-004/005); valid SAML/OIDC sign-in, invite activation (SSO-006/007/010); JIT mapped role, default Viewer, off + unknown user, over-seat-limit Viewer (SSO-008/009/030/037, S10); SAML hardening: bad signature, replay, wrong audience/expired, skew <= 60 s (SSO-026/027/028/047, NFR-017); OIDC bad state/issuer (SSO-029); SCIM create/deactivate/groups/discovery/bad token/org scoping/malformed/never hard-deletes/DELETE twice/existing email linked/over-limit Viewer/last-Admin (SSO-011..016/020/021/032..036/039..041, AC17/18); FREE returns 403 `PLAN_REQUIRED` for `PUT /sso`, `/scim/v2/*`, scim-token (SSO-019/020/021, AC11); Responder 403 (SSO-022); `enforced_without_breakglass_blocks_local_login` and viewer never (SSO-023/024, AC19); break-glass needs TOTP and each use audited + notified, notifier down still logs in (SSO-025/042/043); downgraded org not enforced (SSO-044); SCIM group change alters role (SSO-045); provisional link under enforced SSO allowed (SSO-046); `sso_session_length_not_extended` (SSO-048).
- [ ] **Step 2: Run** `... -Dtest='GroupRoleMapperTest,BreakGlassPolicyTest,SsoSettingsIT,SamlLoginIT,OidcLoginIT,ScimApiIT,BreakGlassIT'` - FAIL.
- [ ] **Step 3: Implement** via Spring Security SAML2/OIDC components configured per org from `SsoConfig`; SCIM payload validation strict (RFC 7644 error schema).
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(admin): SSO, SCIM, break-glass`.

Traces: FR-ADM-03 [v1]; B2, S10, §11.1 (Paid only); specs §3.1 SsoConfig/ScimToken, §7, §7.1, §10 NFR-01/06; AC11, AC17-19; TC-ADM-SSO-001..048, EVT-017.

---

### Task 16: [v1] User anonymisation

**Files:**
- Create: `internal/user/AnonymisationService.java`, extend `UserController` (`POST /users/{id}/anonymise`), migration `V11__anonymise.sql` (`org.anonymised_counter`)
- Test: `internal/user/AnonymisationIT.java`, `AnonymisationConcurrencyIT.java`

**Interfaces:**
- Produces: `AnonymisationService.anonymise(OrgId, Actor, UserId): void` - only DEACTIVATED (else 409 `USER_NOT_DEACTIVATED`); name `"Former user #N"` (per-org counter, taken under org row lock), email and contact methods deleted, external ids and credentials removed, `PersonalDataVault` rows for the user deleted, user removed from team leads/contacts (G-46), `primaryTeamId` cleared; publishes `UserAnonymised(orgId, userId, displayName)`; audit entry of the anonymisation itself uses pseudonyms; email becomes reusable.
- Consumes: Tasks 6, 8, 9, 10.

- [ ] **Step 1: Write failing tests.** `anonymise_deactivated_renames_clears_email_contacts_and_publishes` (ANON-001, AC26); `old_audit_entries_still_verify_but_show_pseudonyms` (ANON-002, AC26); `counter_is_per_org` (ANON-003); `references_survive_user_id_remains` (ANON-004); `email_reusable_after` (ANON-005); `active_or_invited_409_USER_NOT_DEACTIVATED` (ANON-006/007); `already_anonymised_409` (ANON-008); non-admin 403 and foreign user 404 (ANON-009/010); `concurrent_two_users_get_distinct_numbers` and `concurrent_same_user_once` (ANON-011/012); `own_audit_entry_has_no_plain_personal_data` (ANON-013); `team_lead_removed` (ANON-014); allowed on FREE and PAID (ANON-015); Directory lookups empty after (DIR-023/024); `status=ANONYMISED` filter (USR-048); AUD-016 re-run over the whole table.
- [ ] **Step 2: Run** `... -Dtest='AnonymisationIT,AnonymisationConcurrencyIT'` - FAIL.
- [ ] **Step 3: Implement** in one transaction; vault deletion makes tokens unresolvable without touching the hash chain.
- [ ] **Step 4: Run** - PASS.
- [ ] **Step 5: Commit** `feat(admin): user anonymisation`.

Traces: B4, FR-ADM-06 area, NFR-06; specs §3.2 anonymisation, §7, AC26; TC-ADM-ANON-001..015, USR-034/048, DIR-023/024, EVT-008.

---

### Task 17: Cross-cutting event, security and non-functional verification

**Files:**
- Create: `src/test/java/com/firebreak/admin/EventContractTest.java`, `TenantIsolationSweepIT.java`, `SecretsHygieneIT.java`, `NfrPerformanceIT.java` (tagged `@Tag("perf")`, excluded from default `verify`), `src/test/resources/event-shapes/*.json`
- Modify: production code only to fix what these tests find
- Test: as above

**Interfaces:**
- Consumes: all prior tasks. Produces nothing new.

- [ ] **Step 1: Write failing/guard tests.** `event_shapes_match_snapshots_and_carry_event_id_org_and_ids_only` (EVT-001..018/024); `rejected_or_rolled_back_command_emits_no_event` over each 409/400 path (EVT-021); `every_state_change_has_matching_audit_event` (EVT-022); `push_relay_marker_only_on_pushed_events` (EVT-025); `idor_sweep_every_id_endpoint_with_foreign_org_id_is_404` generated from controller mappings (NFR-015); `cached_access_consistent_across_two_app_instances` (NFR-027); `no_instant_now_in_main_sources` (NFR-026, ArchUnit/grep); `secrets_never_in_logs_responses_or_tables` (NFR-011/012/013, KEY-020); `tls_and_headers` documented as deployment check, not unit-tested (NFR-010); perf (tagged): `users_search_p95_under_500ms_with_5000_users` (NFR-007, AC16), `access_check_p95_under_5ms_cached` (NFR-005), `batch_directory_5000_bounded_queries` (NFR-008), `audit_chain_verify_one_year` (NFR-019), index presence (NFR-009).
- [ ] **Step 2: Run** `backend/mvnw.cmd -f backend/pom.xml -pl firebreak-admin -am verify` - triage failures.
- [ ] **Step 3: Fix** root causes in the owning task's package; no test weakening.
- [ ] **Step 4: Run** full `backend/mvnw.cmd -f backend/pom.xml verify` (all modules, Modulith test) - PASS; run perf profile `-Pperf` once and record numbers.
- [ ] **Step 5: Commit** `test(admin): event, tenancy, security and performance suites`.

Traces: specs §5, §10, §12 AC13/AC16; TC-ADM-EVT-001..030, NFR-003/005..013/015/018..021/024..027.

---

### Task 18: Frontend admin feature (hand-off; separate plan)

Specs §8 lives in `frontend/apps/web/src/features/admin/` and `packages/shared`; it is not backend and should be planned and reviewed on its own once Tasks 7-14 expose their endpoints. It covers `AdminLayout` with hosted-route `adminRoutes`, the pages listed in specs §8, `useAccess`, `useEntitlements`, `PaidFeatureGate`, `UpgradePrompt`, `RoleBadge`, shared types (`OrgRole`, `Plan`, `Feature`, `Capability` mirrored from Task 3), login pages, phone width and WCAG 2.1 AA. Cases: TC-ADM-UI-001..021, NFR-022/023, RBAC-026 (TS mirror). Nothing in this module's backend work depends on it.

- [ ] Write `docs/superpowers/plans/<date>-admin-frontend.md` (do not implement within this plan).

---

## Self-review (run at plan time)

- **Spec coverage:** specs §3.1 entities map to Tasks 6-13, 15; §3.3 S1-S12 to Tasks 5, 8, 12-15; §3.4 to 4, 12; §3.5 to 4, 11; §4 interfaces/SPIs to 3, 9, 11-13; §5 events to 3 and 17; §7 REST to 7-16; §7.1 auth to 10, 13, 15; §8 to 18; §10 NFRs to 17; AC1-30 each land in a task trace above (AC16 in 17). Every `TC-ADM-*` area is claimed by a task except UI (Task 18).
- **Type consistency:** `SeatPolicy.evaluate`, `SeatDecision`, `GrantLookup.hasOpenGrant`, `KmsPort`, `AdminSecurity.require` are defined once (Tasks 5, 11, 6, 11) and reused by name.
- **Proportion:** tasks give signatures, key rules and test names with case IDs; bodies are left to the implementer.

## Spec ambiguities that need an owner decision

- **A (infrastructure):** the scaffold forbids any datasource, but admin needs PostgreSQL; the app's health test and Modulith test must either start a Testcontainers database or exclude datasource autoconfiguration. The plan assumes the former; confirm before Task 2.
- **B (common gaps):** common lacks `Page`/`PageRequest`, `UnauthorizedException`, the extended `DomainEvent`, and all ids/`Actor`/`AuditEvent`; the plan puts them in Task 1 and `Page`/`PageRequest` in admin.api (confirm they should not live in common).
- **C (specs):** the admin-notice digest cadence (G-50), the login-email global uniqueness (G-03), `SystemActor` capabilities (G-18), lockout/rate-limit numbers (G-32) and link expiries (G-31) are unspecified; this plan fixes defaults listed in "Decisions adopted for gaps".
