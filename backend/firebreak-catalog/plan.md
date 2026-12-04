# firebreak-catalog Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the service catalog (services, owning team, tier, on-call reference, dependencies, runbook links, alert match rules, YAML/JSON import) behind `com.firebreak.catalog.api`, MVP first, then the v1 additions.

**Architecture:** One Spring Modulith module. `api` holds the interfaces, records and events other modules use; `internal` holds the aggregate, JPA persistence, services, REST controllers and the YAML parser. Writes are transactional, org-scoped, optimistic-locked (`version`), and publish a domain event plus an `AuditEvent` after commit. Graph traversal is a single in-memory BFS (visited set, depth limit) shared by `ResponderSuggestions` and, in v1, `DependencyGraphQuery`.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0, Spring Web, Spring Data JPA, PostgreSQL + Flyway, SnakeYAML (safe loader), JUnit 5, AssertJ, Testcontainers (PostgreSQL), MockMvc, ArchUnit. Base package `com.firebreak.catalog`.

**Spec:** `backend/firebreak-catalog/specs.md` (module spec), `backend/firebreak-catalog/test.md` (test cases, IDs `TC-CAT-*`), `requirement.md` (FR-PPL-05, FR-ADM-02, FR-CTX-05, FR-ACT-07, NFR-02..08, NFR-11), `docs/open-questions.md` (B5, D3, D4, H3, J1, J2), `backend/firebreak-common/specs.md` (cross-module contracts).

## Global Constraints

- Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0; module package root `com.firebreak.catalog`; Maven parent `firebreak-parent`.
- Only `com.firebreak.catalog.api` (and `api.events`, `api.spi`) is public; `internal` is private. The root package holds only `package-info.java` (enforced by `ModuleStructureTest`).
- Catalog may depend only on `firebreak-common` and `admin.api` (specs §9); it consumes only `admin` events (specs §6). `integrations` depends on catalog, never the reverse.
- Every `api` method takes `OrgId` first; writes also take `Actor`. Every query is filtered by `orgId`; cross-org ids are "not found" (404 / empty result).
- `key`: `^[a-z0-9][a-z0-9-]{0,62}$`, unique per org, immutable. `name`: 1-100 chars, unique per org case-insensitively. `tier`: `TIER_1`..`TIER_4` or null. `externalServiceId`: 1-200 chars. Rule `labelKey` 1-100, `labelValue` 1-200 chars, case-sensitive.
- Limits per service: 100 dependencies, 20 runbook links, 20 alert match rules. Runbook `title` 1-200, `url` absolute `http`/`https` only, <= 2,048 chars; (v1) steps 0-50, each <= 500 chars.
- Cycles in the dependency graph are allowed (I5); no self-edge; no duplicate edge; new edges only to ACTIVE services (I4). "A depends on B" => B is upstream of A.
- No hard delete (NFR-11). Stale `version` => `ConflictException` (409). Validation => `ValidationException` (422). Missing/cross-org => `NotFoundException` (404). Forbidden => 403.
- Time only from injected `java.time.Clock`. Catalog stores no status-page component field anywhere (I7).
- Import: <= 1,000 services, <= 5 MB, all-or-nothing, safe YAML (no custom tags, alias cap, no multi-document), `dryRun` publishes nothing, re-import of identical content publishes nothing.
- Perf targets (1,000 services, 10,000 edges): list/search p95 < 300 ms; graph depth 3 p95 < 200 ms; `contactsFor` p95 < 100 ms; 1,000-service import < 30 s. No external calls on `find` / `contactsFor`.

## Review Focus

Inputs the spec implies but its acceptance criteria do not pin; each has a test in the owning task.

1. Name with leading/trailing whitespace or Unicode case variants (`"  Checkout API "`, `STRASSE` vs `Straße`) must not slip past the uniqueness rule (Task 4; TC-CAT-SVC-040/041).
2. `prune=true` with an empty or near-empty file archives the whole catalog; the dry run must show it and the import must still be atomic (Task 13; TC-CAT-IMP-040/052, G28).
3. Import item whose key belongs to an ARCHIVED service, and a key rename combined with prune (name clash ordering) must give a defined result, never a half-applied import (Task 13; TC-CAT-IMP-042/044).
4. A service whose owning team was archived (`ownerMissing`) must stay readable, exportable in suggestions, and re-assignable; saving it unchanged is not blocked by a stale team (Task 5, Task 11; TC-CAT-UPD-043/044, TEAM-041).
5. Duplicate ids in `dependsOn` (request, UUID in upper-case hex, YAML `[b, b]`) must yield exactly one edge, never two or a 500 (Task 7, Task 13; TC-CAT-DEP-041/046, IMP-051).

---

## Current status

| Area | State |
|------|-------|
| `backend/firebreak-catalog/pom.xml` | Exists (scaffold). Depends on `firebreak-common` and `spring-modulith-api` only. |
| `com.firebreak.catalog`, `.api` (`@NamedInterface("api")`), `.internal` | Exist as `package-info.java` only. No classes, no tests, no resources, no `src/test`. |
| `backend/pom.xml`, `firebreak-app` (`FirebreakApplication`, `ModuleStructureTest`, `HealthEndpointTest`) | Exist; catalog already registered in modules and `dependencyManagement`. |
| `firebreak-common` | Only `DomainEvent { Instant occurredAt(); }`. **Missing** (needed by catalog): `OrgId`, `TeamId`, `ServiceId`, `UserId`, `Actor`, `AuditEvent`, `RequestContext`, `FirebreakException` hierarchy, `ApiError`, `DomainEvent.eventId()/orgId()`. |
| `firebreak-admin` | `package-info.java` only. **Missing**: `admin.api.Directory`, `AccessPolicy`, `TeamArchived`. |
| `firebreak-app` | **Missing**: exception to HTTP mapping, PostgreSQL/Flyway/datasource config, security (all deferred by the scaffold: "no database yet"). |
| Catalog git history | `7c3a425 first commit`, `a1b22c4 added test files and specs`. No catalog code. |

Everything below is remaining work. Task 1 is a prerequisite that belongs to other modules; it is the smallest set of contracts catalog needs and should be skipped (or reduced) if those modules have delivered them by the time this plan is executed.

## Planning decisions (resolving test.md gaps; override only with the spec owner)

- G1/G3/G4: `ValidationException` => 422; PUT dependencies / runbooks => 204; oversize body => 413; wrong content type => 415.
- G5: `key` required on create. G6: unknown fields ignored in REST bodies, rejected (422 on `<index>`/field) in import. G7: names trimmed; uniqueness compares `name.strip().toLowerCase(Locale.ROOT)`; unique among ACTIVE services only (G8), key unique among all.
- G10: missing `If-Match` => 428; value accepted with or without quotes. G11: no-op writes publish nothing, no audit, no version bump. G13: one `version` per aggregate, bumped by any write (update, dependencies, runbooks, archive, restore, `ownerMissing` change).
- G12: writes to an ARCHIVED service other than `restore` => 409. G16: archive of archived / restore of active => idempotent 204, no event.
- G14: `size > 200` => 422; sort by `name` (case-insensitive) then `id`; `q` matches name or key, case-insensitive, literal. G18: a full-replace PUT may keep an existing edge to a now-archived service; only newly added edges are checked (I4).
- G19: `depth`/`dependencyDepth` out of range => `ValidationException`; MVP accepts `contactsFor` 0..1 and no graph endpoint; archived focus returns the focus node only; `truncated=true` iff nodes exist beyond the depth limit. G20: relation precedence AFFECTED > UPSTREAM > DOWNSTREAM.
- G22: runbook link ids kept when a replacement entry carries an existing id; `steps` rejected (422) before v1. G23: label strings stored exactly (no trimming).
- G25/G26: import rejects duplicate keys; de-duplicates `dependsOn`; `dependsOn` to an archived service or one pruned in the same import => error. G27: dry run with errors returns 200 + `errors`; real run returns 422. G28: no safeguard beyond dry run (documented). G29: import of an archived key => error (`ImportChange` has no RESTORE kind); archives from `prune` are applied before name checks. G30: `owningTeam` tries `TeamId` first, then name. G37: `ImportError.index` is 0-based.
- G9/G33/G34: `ownerMissing` cleared when the team is reassigned to a valid one; saving a service still pointing at an archived team is 422 unless the team is changed; `TeamArchived` flags archived services silently; system-driven changes use `SystemActor("catalog")`; archive/restore audit `action=UPDATED` with `status` in before/after.
- Spec name drift: `RunbookLinkView` (events) and `RunbookLink` (API) are the same record `RunbookLink(RunbookLinkId id, String title, String url, int position, List<String> steps)`.
- Persistence is Spring Data JPA + Flyway (spec fixes none; scaffold says "PostgreSQL + Flyway with the first real feature"; test.md assumes Testcontainers PostgreSQL). `AccessPolicy` signature is not in the spec; this plan assumes `boolean allows(OrgId, Actor, Permission)` with `Permission.MANAGE_CATALOG` and `Permission.EDIT_OWNED_SERVICE_LINKS`.

## File structure

```
src/main/java/com/firebreak/catalog/api/         ServiceCatalog, CatalogAdmin, CatalogImport, ResponderSuggestions,
                                                 (v1) DependencyGraphQuery, CatalogExport; records/enums for views and drafts
src/main/java/com/firebreak/catalog/api/events/  ServiceCreated, ServiceUpdated, ServiceArchived, ServiceRestored,
                                                 ServiceDependenciesChanged, RunbookLinksChanged, ServiceCatalogImported
src/main/java/com/firebreak/catalog/api/spi/     (v1) OnCallReferenceValidator, OnCallReferenceCheck
src/main/java/com/firebreak/catalog/internal/    domain (ServiceEntity, rules), persistence (repositories), service (CatalogService...),
                                                 graph (GraphTraversal), imports (YAML parser, ImportService), web (controllers), listeners
src/main/resources/db/migration/                 V1__catalog.sql
src/test/java/com/firebreak/catalog/             mirrors the above; CatalogTestApplication (test-only @SpringBootApplication)
```

---

### Task 1: Prerequisite contracts and module wiring

Traces: specs §4, §9; test.md §1.5 (doubles); scaffold plan (module rules).

**Files:**
- Modify: `backend/firebreak-catalog/pom.xml` (add `firebreak-admin`, `spring-boot-starter-web`, `spring-boot-starter-data-jpa`, `flyway-core` + `flyway-database-postgresql`, `postgresql`, `snakeyaml`; test: `spring-boot-starter-test`, `spring-modulith-starter-test`, `spring-boot-testcontainers`, `org.testcontainers:postgresql`, `archunit-junit5`)
- Modify (only if absent, owned by other modules): `backend/firebreak-common/src/main/java/com/firebreak/common/*` and `backend/firebreak-admin/src/main/java/com/firebreak/admin/api/*`
- Create: `backend/firebreak-catalog/src/test/java/com/firebreak/catalog/CatalogTestApplication.java`, `src/test/resources/application-test.yml`

**Interfaces:**
- Consumes: nothing.
- Produces (common): `record OrgId(UUID value)`, `TeamId`, `ServiceId`, `UserId` (same shape); `sealed interface Actor` with `UserActor(UserId)`, `SystemActor(String component)`, `IntegrationActor(String source)`; `DomainEvent` extended with `UUID eventId()` and `OrgId orgId()`; `record AuditEvent(OrgId orgId, Actor actor, String entityType, String entityId, AuditAction action, String before, String after, Instant occurredAt) implements DomainEvent`; `ValidationException(String field, String message)`, `ConflictException`, `ForbiddenException`, `NotFoundException`.
- Produces (admin.api): `interface Directory { Optional<TeamRef> team(OrgId, TeamId); Optional<TeamRef> findTeamByName(OrgId, String); Set<TeamId> teamsOf(OrgId, UserId); }` where `record TeamRef(TeamId id, String name, boolean archived)`; `interface AccessPolicy { boolean allows(OrgId, Actor, Permission); }`; `enum Permission { MANAGE_CATALOG, EDIT_OWNED_SERVICE_LINKS }`; `record TeamArchived(UUID eventId, OrgId orgId, TeamId teamId, Instant occurredAt) implements DomainEvent`.

- [ ] **Step 1: Confirm what exists.** Run `grep -r "record OrgId\|interface Directory" backend --include=*.java`. Keep only the items still missing.
- [ ] **Step 2: Write a failing smoke test** `CatalogWiringTest` (`@ApplicationModuleTest` in `CatalogTestApplication`, PostgreSQL Testcontainer, `Directory`/`AccessPolicy` as `@MockitoBean`) asserting the context starts and Flyway reports zero migrations applied.
- [ ] **Step 3: Run** `cd backend && ./mvnw -pl firebreak-catalog -am test -Dtest=CatalogWiringTest` — expect FAIL (compile errors / missing beans).
- [ ] **Step 4: Add the missing types, pom dependencies, and `CatalogTestApplication` (`@SpringBootApplication`, test sources only, so the root package stays clear of main types).** Note the pom adds `firebreak-admin`; this is the one deviation from the scaffold rule "feature modules depend only on common" and is required by specs §9. Update `ModuleStructureTest` expectations only if Modulith rejects it.
- [ ] **Step 5: Run** `./mvnw -pl firebreak-app -am verify` — expect PASS (existing `ModuleStructureTest`, `HealthEndpointTest` still green).
- [ ] **Step 6: Commit** `git add backend && git commit -m "chore(catalog): wire dependencies and shared contracts"`.

### Task 2: Value rules (validation, no I/O)

Traces: specs §3.1, I6, I9; FR-PPL-05, NFR-06; TC-CAT-SVC-003/005/007/008/011/026/027/028/031/032/050, RUN-006/020..026/040..043, AMR-005/006/008/020..022/040/041.

**Files:**
- Create: `api/{Tier,OnCallTool,OnCallReference,AlertMatchRule,RunbookLinkId,RunbookLink,RunbookLinkDraft,ServiceDraft,ServiceStatus}.java`; `internal/domain/{ServiceRules,RunbookUrlPolicy}.java`
- Test: `internal/domain/ServiceRulesTest.java`, `RunbookUrlPolicyTest.java`

**Interfaces:**
- Produces: `enum Tier { TIER_1, TIER_2, TIER_3, TIER_4 }`; `enum OnCallTool { PAGERDUTY, OPSGENIE, GRAFANA_ONCALL }`; `record OnCallReference(OnCallTool tool, String externalServiceId, String escalationPolicyId)`; `record AlertMatchRule(String labelKey, String labelValue)`; `record RunbookLinkDraft(RunbookLinkId id, String title, String url, List<String> steps)`; `record ServiceDraft(String key, String name, TeamId owningTeamId, Tier tier, OnCallReference onCallRef, List<AlertMatchRule> alertMatchRules)`; `enum ServiceStatus { ACTIVE, ARCHIVED }`.
- `ServiceRules`: `static String normalizeName(String)` (strip), `static String nameFold(String)` (`strip().toLowerCase(Locale.ROOT)`), `static void validateDraft(ServiceDraft d, boolean creating)`, `static void validateRules(List<AlertMatchRule>)`, `static void validateRunbooks(List<RunbookLinkDraft>)`; throw `ValidationException(field, msg)`. `RunbookUrlPolicy.validate(String url)` parses with `java.net.URI` after stripping/decoding control chars, allow-lists `http`/`https` case-insensitively, requires a host.

- [ ] **Step 1: Write failing tests** with the spec's exact values: keys `a`, `0`, `a-b-c`, 63-char accepted; `Checkout`, `-abc`, `abc_def`, `a b`, `""`, 64-char, `café`, `abc/def` => `ValidationException` on `key`; name 1 and 100 chars ok, `""` and 101 fail; tiers via `Tier.valueOf` mapping rejects `TIER_0`, `TIER_5`, `tier_1`, `1`, `""` (field `tier`); `externalServiceId` 1/200 ok, 0/201/missing fail (field `onCallRef.externalServiceId`); 21 rules and duplicate `(service, checkout-api)` fail, `service=checkout`/`Service=checkout`/`service=Checkout` all accepted, `service=checkout` and `service=checkout ` accepted; URLs `javascript:alert(1)`, `ftp://files/x`, `data:`, `file:///etc/passwd`, `mailto:a@b`, `vbscript:x`, `JavaScript:x`, ` javascript:x`, `java\tscript:x`, `%6Aavascript:x`, `/wiki/x`, `wiki.example.com/x`, `//wiki/x`, `https://` all fail; `HTTPS://WIKI.EXAMPLE.COM/X` and a 2,048-char URL pass, 2,049 fails; 21 runbook links fail; `steps` non-empty fails (MVP).
- [ ] **Step 2: Run** `./mvnw -pl firebreak-catalog -am test -Dtest='ServiceRulesTest,RunbookUrlPolicyTest'` — expect FAIL.
- [ ] **Step 3: Implement the records and the two classes above.** Plain Java, no Spring.
- [ ] **Step 4: Re-run the same command** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): service value rules and URL policy`.

### Task 3: Persistence and tenant scoping

Traces: specs §3.1, I1, I3, I6, I8, §10 NFR-08; TC-CAT-SVC-042/043/044/045, ORG-043, DEP-005.

**Files:**
- Create: `src/main/resources/db/migration/V1__catalog.sql`; `internal/persistence/{ServiceEntity,ServiceDependencyEntity,RunbookLinkEntity,AlertMatchRuleEntity,ServiceRepository}.java`
- Test: `internal/persistence/ServiceRepositoryIT.java`

**Interfaces:**
- Produces: tables `catalog_service` (id, org_id, key, name, name_fold, owning_team_id, tier, oncall_tool, oncall_external_id, oncall_policy_id, status, owner_missing, version, created_at, updated_at), `catalog_dependency(service_id, depends_on_id)`, `catalog_runbook`, `catalog_alert_rule`. Constraints: unique `(org_id, key)`; partial unique `(org_id, name_fold) WHERE status = 'ACTIVE'`; unique dependency pair; `@Version` on `version`. `ServiceRepository extends JpaRepository<ServiceEntity, UUID>` with every finder taking `orgId` (`findByOrgIdAndId`, `findByOrgIdAndKey`, `findAllByOrgIdAndIdIn`, `existsActiveName(orgId, nameFold, excludeId)`, `findByOrgIdAndOwningTeamId`, `findAllByOrgIdAndOwningTeamId`).

- [ ] **Step 1: Write failing IT**: two orgs both save key `checkout-api` / name `Checkout API` (ok); same org duplicate key => `DataIntegrityViolationException`; same org name `checkout api` while the first is ACTIVE => violation, but allowed once the first is ARCHIVED; `findByOrgIdAndId(orgA, idOfOrgB)` is empty; two threads saving the same entity version => one `OptimisticLockingFailureException`.
- [ ] **Step 2: Run** `./mvnw -pl firebreak-catalog -am test -Dtest=ServiceRepositoryIT` — expect FAIL.
- [ ] **Step 3: Write the migration and entities** (child collections `@ElementCollection`/`@OneToMany` with orphan removal; `runbook.position` column, `steps` column nullable for v1).
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): schema and repositories`.

### Task 4: Authorization and create

Traces: FR-ADM-02, I2, I10, AC1-3, AC5; TC-CAT-SVC-001/002/004/006/009/012/020..025/029/030/040/041/044/045/046, AUTH-001/005/020..023/046, AUD-001, AUD-007, EVT-001/002.

**Files:**
- Create: `api/{CatalogAdmin,ServiceView}.java`, `api/events/ServiceCreated.java`; `internal/service/{CatalogAuthorization,CatalogAdminService,ServiceMapper}.java`
- Test: `internal/service/CatalogAdminCreateTest.java` (module test with `Directory`/`AccessPolicy` stubs, fixed `Clock`, `PublishedEvents`)

**Interfaces:**
- Consumes: Task 2 rules, Task 3 repository, Task 1 `Directory`/`AccessPolicy`.
- Produces: `CatalogAdmin` exactly as specs §4 (`create`, `update`, `archive`, `restore`, `setDependencies`, `setRunbooks`; only `create` implemented here, others `UnsupportedOperationException` until their tasks). `record ServiceView(ServiceId id, OrgId orgId, String key, String name, TeamId owningTeamId, Tier tier, OnCallReference onCallRef, ServiceStatus status, boolean ownerMissing, long version, Instant createdAt, Instant updatedAt, Set<ServiceId> dependsOn, List<RunbookLink> runbooks, List<AlertMatchRule> alertMatchRules, List<String> warnings)`. `record ServiceCreated(UUID eventId, OrgId orgId, Actor actor, Instant occurredAt, ServiceId serviceId, String key, String name, TeamId owningTeamId, Tier tier) implements DomainEvent`. `CatalogAuthorization`: `requireAdmin(org, actor)`, `requireLinkEditor(org, actor, ServiceEntity)` (Admin, or `EDIT_OWNED_SERVICE_LINKS` and `Directory.teamsOf` contains owning team; membership read per call, no cache).

- [ ] **Step 1: Write failing tests**: admin creates `{key:"checkout-api", name:"Checkout API", owningTeamId:T-PAY}` => view has `status=ACTIVE`, `ownerMissing=false`, `tier=null`, `onCallRef=null`, `createdAt=updatedAt=T0`, one `ServiceCreated` (`tier=null`) and one `AuditEvent(entityType="Service", action=CREATED, before=null)`; missing, other-org, unknown, or archived (T-OLD) team => `ValidationException` on `owningTeamId` with no events; duplicate key, name, `"checkout api"`, `"  Checkout API "` => `ConflictException`; name `"Straße"` then `"STRASSE"`/`"İstanbul"` vs `"istanbul"` follow `Locale.ROOT` folding (assert documented outcome); reuse of an archived service's key => 409, of its name => allowed; Viewer, non-owning Responder and owning-team Responder calling `create` => `ForbiddenException`; demoted Admin => `ForbiddenException`; failed attempts publish no event/audit; concurrent create same key => exactly one succeeds.
- [ ] **Step 2: Run** `./mvnw -pl firebreak-catalog -am test -Dtest=CatalogAdminCreateTest` — expect FAIL.
- [ ] **Step 3: Implement `create`** (`@Transactional`; org from the `org` argument, never from context; map `DataIntegrityViolationException` on the two unique constraints to `ConflictException`; events via `ApplicationEventPublisher` so Modulith publishes after commit; audit JSON via a small mapper of `ServiceView`).
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): create service with authorization, events and audit`.

### Task 5: Update, versioning, `ownerMissing`

Traces: I8, AC4, AC6; TC-CAT-UPD-001..006, 020, 023..026, 040..046; AUTH-023/024; AMR-003/009; EVT-003/012.

**Files:**
- Create: `api/events/ServiceUpdated.java`; `internal/service/ChangeSet.java`
- Modify: `CatalogAdminService.update`
- Test: `internal/service/CatalogAdminUpdateTest.java`

**Interfaces:**
- Consumes: Task 4 types.
- Produces: `record ServiceUpdated(UUID eventId, OrgId orgId, Actor actor, Instant occurredAt, ServiceId serviceId, String name, TeamId owningTeamId, Tier tier, OnCallReference onCallRef, Set<String> changedFields) implements DomainEvent`. `ChangeSet.diff(ServiceEntity before, ServiceDraft after)` returns changed field names from `{name, owningTeamId, tier, onCallRef, alertMatchRules, ownerMissing}` (never `key`).

- [ ] **Step 1: Write failing tests**: update name/tier/onCallRef with the current version => version increases, `createdAt` unchanged, `ServiceUpdated.changedFields == {name, tier, onCallRef}`, audit before/after; `key:"new-key"` ignored and `findByKey(new-key)` empty; tier-only change => `changedFields == {tier}`; clearing tier/onCallRef works; reassigning team updates `findByOwningTeam`; case-only self-rename ok; rename to another service's name (any case) => 409; stale `expectedVersion` => `ConflictException`, nothing changes; unknown id and other-org id => `NotFoundException`; identical draft => no event, no audit, same version; archived service => `ConflictException`; `ownerMissing=true` service updated to a valid team => `ownerMissing=false`, updated while still on the archived team => `ValidationException` on `owningTeamId`; two parallel updates with the same version => one 409; owning-team Responder changing name, tier, team, onCallRef or only `alertMatchRules` => `ForbiddenException`, no event.
- [ ] **Step 2: Run** `-Dtest=CatalogAdminUpdateTest` — expect FAIL.
- [ ] **Step 3: Implement `update`** (admin only; compare `expectedVersion` against entity version before applying, then rely on `@Version` for races).
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): update with optimistic locking and change sets`.

### Task 6: Archive and restore

Traces: §3.3, NFR-11; TC-CAT-LIFE-001..007/020..023/040..046, AUD-003/009, EVT-004/005.

**Files:**
- Create: `api/events/{ServiceArchived,ServiceRestored}.java`
- Modify: `CatalogAdminService.archive/restore`
- Test: `internal/service/CatalogAdminLifecycleTest.java`

**Interfaces:**
- Produces: `record ServiceArchived(UUID eventId, OrgId orgId, Actor actor, Instant occurredAt, ServiceId serviceId) implements DomainEvent`; `ServiceRestored` same shape.

- [ ] **Step 1: Write failing tests**: archive => `ServiceArchived`, audit `UPDATED` with `status` before/after, `ServiceId` and `key` unchanged after restore; archive/restore already in target state => no second event, no error; restore with an ACTIVE service holding the same name (any case) => `ConflictException`, still ARCHIVED, no event; restore when another ARCHIVED service holds the name => succeeds; archive of an `ownerMissing` service keeps the flag; edges survive archive/restore; no delete method exists on `CatalogAdmin` (reflection) and no audit `DELETED` over a full lifecycle; unknown/cross-org id => `NotFoundException`; non-admin => `ForbiddenException`.
- [ ] **Step 2: Run** `-Dtest=CatalogAdminLifecycleTest` — expect FAIL.
- [ ] **Step 3: Implement** (bump `version`; name re-check on restore through `existsActiveName`).
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): archive and restore`.

### Task 7: Dependencies

Traces: FR-PPL-05, I3-I6, AC7, AC8, B5; TC-CAT-DEP-001..008/020..028/040..046, AUTH-002/004/040/041/042/045, AUD-004, EVT-006.

**Files:**
- Create: `api/events/ServiceDependenciesChanged.java`
- Modify: `CatalogAdminService.setDependencies`, `CatalogAdminService.create` (honour `dependsOn` on create via an internal overload used by REST and import)
- Test: `internal/service/CatalogAdminDependenciesTest.java`

**Interfaces:**
- Produces: `record ServiceDependenciesChanged(UUID eventId, OrgId orgId, Actor actor, Instant occurredAt, ServiceId serviceId, Set<ServiceId> added, Set<ServiceId> removed) implements DomainEvent`. Internal `DependencyWriter.replace(ServiceEntity, Set<ServiceId>)` returns the diff and is reused by Task 13.

- [ ] **Step 1: Write failing tests**: set `{S-B,S-C}` on `S-A` => event `added={S-B,S-C}`, `removed={}`; replace with `{S-C,S-X}` => `added={S-X}`, `removed={S-B}`; clear => `removed={S-B,S-C}`; A->B then B->A both succeed; 3-cycle accepted; exactly 100 ok, 101 => `ValidationException`; self id (also upper-case UUID hex) => 422; archived target, unknown id, other-org id => 422 and no partial edges (5 valid + 1 archived adds none); keeping an existing edge to a now-archived service in a full replace is accepted with `added` limited to new ones; duplicate ids in input => one edge; identical set => no event/audit; stale version => 409; owning-team Responder with grant => allowed, event/audit actor is the Responder, `Directory.teamsOf` consulted; Responder outside team, without grant, or after membership removal or service reassignment => `ForbiddenException`; adding an edge to another team's service by an owning-team Responder => allowed.
- [ ] **Step 2: Run** `-Dtest=CatalogAdminDependenciesTest` — expect FAIL.
- [ ] **Step 3: Implement** (all-or-nothing validation before any mutation; `Set<ServiceId>` input normalises duplicates).
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): dependency management`.

### Task 8: Runbook links

Traces: FR-PPL-05, FR-ACT-07 (links), I6, NFR-06, AC11; TC-CAT-RUN-001..005/024/028/044/045, AUTH-003, AUD-005, EVT-007.

**Files:**
- Create: `api/events/RunbookLinksChanged.java`
- Modify: `CatalogAdminService.setRunbooks`, `CatalogAdminService.create` (honour runbooks)
- Test: `internal/service/CatalogAdminRunbooksTest.java`

**Interfaces:**
- Produces: `record RunbookLinksChanged(UUID eventId, OrgId orgId, Actor actor, Instant occurredAt, ServiceId serviceId, List<RunbookLink> links) implements DomainEvent`. `RunbookLink.position` is assigned from list order (0-based).

- [ ] **Step 1: Write failing tests**: two links (`https://wiki/a`, `http://wiki/b`) get positions 0,1 and an `id` each, event carries them in order; reversed list reorders; `[]` clears and publishes an event with empty `links`; 20 ok, 21 => 422 and existing links unchanged; resending existing ids keeps those ids; `steps` supplied before v1 => 422; stale version => 409; owning-team Responder allowed (actor in event and audit), non-owner/no-grant => 403; audit has before/after link lists.
- [ ] **Step 2: Run** `-Dtest=CatalogAdminRunbooksTest` — expect FAIL.
- [ ] **Step 3: Implement** (full replace; match by id to preserve `RunbookLinkId`; reuse `ServiceRules.validateRunbooks`).
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): runbook links`.

### Task 9: Read API and alert match rules feed

Traces: §4 `ServiceCatalog`, FR-PPL-03, FR-COM-04, D4, AC8, AC20, AC22, AC23; TC-CAT-READ-001..013/040..048, ORG-001/041/042, AMR-001/002/004/042/043, LIFE-006, SPC-005, ARCH-006.

**Files:**
- Create: `api/{ServiceCatalog,ServiceSummary,ServicePage,ServiceQuery,ServiceAlertMatchRules}.java`; `internal/service/ServiceCatalogService.java`
- Test: `internal/service/ServiceCatalogServiceIT.java`

**Interfaces:**
- Produces: `ServiceCatalog` exactly as specs §4. `record ServiceQuery(String text, TeamId teamId, Tier tier, ServiceStatus status, int page, int size)` (defaults: status ACTIVE, page 0, size 50, max 200 => `ValidationException`); `record ServicePage(List<ServiceSummary> items, long total, int page, int size)`; `record ServiceSummary(ServiceId id, String key, String name, TeamId owningTeamId, Tier tier, ServiceStatus status, boolean ownerMissing)`; `record ServiceAlertMatchRules(ServiceId serviceId, List<AlertMatchRule> rules)`.

- [ ] **Step 1: Write failing tests**: default `search` returns only ACTIVE, size 50; `q=checkout` matches name or key case-insensitively; `q` of `%`, `_`, `\`, `'; drop table--` is literal; filters by team, tier, `status=ARCHIVED`, and their intersection; `findByKey("Checkout-API")` empty; `findAll` keeps archived and silently drops other-org/unknown ids; `isActive` true/false; `size=201`, `0`, `-1` and `page=-1` => `ValidationException`; two pages of 120 services identical in order and 5x200 pages cover 1,000 distinct ids; `alertMatchRules(org)` returns `ServiceAlertMatchRules(S-A,[(service,checkout-api)])`, excludes archived services, reappears after restore, only the caller's org (identical rules in two orgs); calling `find` without a `RequestContext` (async thread) works; two-org fixture returns only own-org data from every method.
- [ ] **Step 2: Run** `-Dtest=ServiceCatalogServiceIT` — expect FAIL.
- [ ] **Step 3: Implement** with `Specification`/derived queries; `ServiceView` is assembled with dependencies, runbooks (ordered by position) and rules.
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): read api and alert match rule feed`.

### Task 10: Graph traversal and responder suggestions

Traces: FR-PPL-05, FR-PPL-03/04, FR-DEC-04, I5, AC9, AC10, NFR-04; TC-CAT-SUG-001..004/006/007/020..022/040..047, GRAPH-001..003/005/007/008/040..042/044/048/049 (traversal level), DEP-007, LIFE-004/043, NFR-005.

**Files:**
- Create: `api/{ResponderSuggestions,ServiceContact,Relation,Direction}.java`; `internal/graph/{GraphTraversal,GraphSnapshot}.java`; `internal/service/ResponderSuggestionsService.java`
- Test: `internal/graph/GraphTraversalTest.java` (pure unit), `internal/service/ResponderSuggestionsIT.java`

**Interfaces:**
- Produces: `enum Direction { UPSTREAM, DOWNSTREAM, BOTH }`; `enum Relation { AFFECTED, UPSTREAM, DOWNSTREAM }`; `record ServiceContact(ServiceId serviceId, String name, Tier tier, Relation relation, int distance, TeamId owningTeamId, Optional<OnCallReference> onCallRef)`; `ResponderSuggestions.contactsFor(OrgId, Set<ServiceId>, int dependencyDepth)` (MVP range 0..1, `ValidationException` otherwise). `GraphTraversal.walk(GraphSnapshot g, Set<ServiceId> focus, Direction d, int depth)` returns nodes with minimal BFS distance, edges between returned nodes only, `truncated`; archived nodes are never entered or traversed through; `GraphSnapshot` is the org's active services and edges loaded in one query.

- [ ] **Step 1: Write failing tests** (unit on chain/cycle/diamond fixtures): `A->B, A->C, B->D, E->A`: UPSTREAM depth 1 from A => nodes {A(0), B(1), C(1)}, edges A->B, A->C; DOWNSTREAM depth 1 => {A, E}; BOTH => {A,B,C,E}; `A<->B` depth 5 BOTH terminates with each node and edge once; 3-cycle gives A(0),B(1),C(2); diamond D once at distance 2 with 4 edges; archived B (A->B->C) leaves only A; isolated service => single node, `truncated=false`; empty focus => empty graph; focus containing a neighbour keeps `focus=true`, distance 0. IT: `contactsFor({A},1)` => A `AFFECTED` 0, B/C `UPSTREAM` 1, E `DOWNSTREAM` 1, each with team and `onCallRef`; service without ref => `Optional.empty()` with owning team; depth 0 => only A; escalation policy id returned; cycle neighbour appears once; affected neighbour is `AFFECTED`; archived neighbour absent; archived affected service returned with no neighbours; cross-org id => empty; empty set => empty list; 100 upstream + 300 downstream => 401 entries; depth -1 or 2 (MVP) => `ValidationException`; run under a profile that fails on any outbound socket.
- [ ] **Step 2: Run** `-Dtest='GraphTraversalTest,ResponderSuggestionsIT'` — expect FAIL.
- [ ] **Step 3: Implement BFS** with a visited map `ServiceId -> distance`; relation chosen AFFECTED > UPSTREAM > DOWNSTREAM; contacts sorted by distance then name for determinism.
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): dependency traversal and responder suggestions`.

### Task 11: `TeamArchived` listener

Traces: §6, AC19, G33, G36; TC-CAT-TEAM-001/002/004/020..022/040..046, EVT-020..022, ARCH (admin events only).

**Files:**
- Create: `internal/listeners/TeamArchivedListener.java`
- Test: `internal/listeners/TeamArchivedListenerIT.java`

**Interfaces:**
- Consumes: `admin.api.TeamArchived(UUID eventId, OrgId orgId, TeamId teamId, Instant occurredAt)`; `ServiceUpdated` (Task 5).
- Produces: `@ApplicationModuleListener void on(TeamArchived e)`.

- [ ] **Step 1: Write failing tests**: T-PAY owns S-A, S-B => both `ownerMissing=true`, `owningTeamId` still T-PAY, one `ServiceUpdated` each with `changedFields` containing `ownerMissing`, actor `SystemActor("catalog")`, one audit each; S-C of T-PLAT untouched with no event; event for ORG-B or unknown team => no change, no event; same event redelivered => no second event; archived service of the team flagged without events; team with zero services => nothing; 1,000 services all flagged; DB fault on first attempt => no partial state and publication remains incomplete, retry succeeds; `ownerMissing` visible in `find`.
- [ ] **Step 2: Run** `-Dtest=TeamArchivedListenerIT` — expect FAIL.
- [ ] **Step 3: Implement** one transactional bulk update scoped by `orgId` and `teamId`; publish events only for rows whose flag changed and which are ACTIVE.
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): react to archived teams`.

### Task 12: Safe YAML/JSON parsing

Traces: §7.1 (format, Limits), NFR-06, AC18; TC-CAT-YAML-001/002/020..026/040..044, IMP-024/031/035/053, SPC-004.

**Files:**
- Create: `internal/imports/{ImportDocumentParser,ImportParseException}.java`; `api/{ServiceSpec,ImportRequest,OnCallSpec,RunbookSpec,AlertMatchSpec}.java`
- Test: `internal/imports/ImportDocumentParserTest.java` (+ resource fixtures from test.md §1.5: `valid-small.yaml/.json`, `valid-anchors.yaml`, `evil-*.yaml`, `bad-malformed.yaml`, `bad-types.yaml`, `bad-wrong-kind.yaml`)

**Interfaces:**
- Produces: `record ServiceSpec(String key, String name, String owningTeam, String tier, List<String> dependsOn, OnCallSpec onCall, List<RunbookSpec> runbooks, List<AlertMatchSpec> alertMatch)` (+ `statusPage*` never present); `record ImportRequest(List<ServiceSpec> services, boolean dryRun, boolean prune)`; `ImportDocumentParser.parse(byte[] body, String contentType) -> List<ServiceSpec>` enforcing `apiVersion: firebreak/v1`, `kind: ServiceCatalog`, `services` present, <= 1,000 items, <= 5 MB, single document. Safety: SnakeYAML `LoaderOptions` with `setAllowDuplicateKeys(false)`, `setMaxAliasesForCollections(50)`, `setNestingDepthLimit(50)`, `setCodePointLimit(5 * 1024 * 1024)`, `SafeConstructor` (no global tags), YAML 1.2-style string scalars for `key`, `name` (so `no`/`on`/`1e3` stay strings), UTF-8 with BOM accepted, other charsets rejected. JSON parsed by Jackson with the same envelope and unknown-field rejection.

- [ ] **Step 1: Write failing tests**: valid files parse (YAML equals JSON result); custom tags (`!!java.net.URL`, `!!javax.script.ScriptEngineManager`, `!!python/object`) => `ImportParseException` before any class is loaded; alias bomb rejected < 1 s; 10,000-level nesting rejected without `StackOverflowError`; 5 MB + 1 rejected, exactly 5 MB accepted; multi-document, duplicate mapping key, malformed YAML (message has line/column), malformed JSON, Latin-1 bytes, `tier: 1`/`dependsOn: "x"`/`runbooks: {}`, wrong `kind`/`apiVersion`, missing `services`, 1,001 services => rejected; unknown field `foo` or `statusPageComponent` => rejected.
- [ ] **Step 2: Run** `-Dtest=ImportDocumentParserTest` — expect FAIL.
- [ ] **Step 3: Implement the parser** with the options above; the controller (Task 14) maps `ImportParseException` to 413/415/422 per the planning decisions.
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): safe catalog import parser`.

### Task 13: Import service

Traces: FR-ADM-02, §7.1 rules, I1-I9, AC13-AC17; TC-CAT-IMP-001..018/020..036/040..057, AUTH-026, AUD-008, ORG-021/040/057, EVT-008, NFR-004.

**Files:**
- Create: `api/{CatalogImport,ImportResult,ImportChange,ImportError,ImportWarning}.java`, `api/events/ServiceCatalogImported.java`; `internal/imports/ImportService.java`
- Test: `internal/imports/ImportServiceIT.java`

**Interfaces:**
- Consumes: Tasks 2, 4-8 (shared internal writers: `ServiceRules`, `DependencyWriter`, runbook replace, `ChangeSet`), `Directory.team`/`findTeamByName`, `ImportDocumentParser` output.
- Produces: `CatalogImport.importServices(OrgId, Actor, ImportRequest) -> ImportResult` per specs §4; `record ImportResult(UUID importId, boolean dryRun, List<ImportChange> changes, List<ImportError> errors, List<ImportWarning> warnings, Counts counts)` with `record Counts(int created, int updated, int archived, int unchanged)`; `enum ChangeKind { CREATE, UPDATE, ARCHIVE, UNCHANGED }`; `record ServiceCatalogImported(UUID eventId, OrgId orgId, Actor actor, Instant occurredAt, UUID importId, int created, int updated, int archived, int unchanged) implements DomainEvent`.

Algorithm that the tests do not determine (keep as is): (1) validate every item and collect all errors (0-based index, key, field) without failing fast; (2) build the desired state keyed by `key`; apply `prune` archives to a working copy first, then check name uniqueness and `dependsOn` references (to file keys, then existing ACTIVE keys; archived or pruned target => error); (3) if any error: dry run returns 200-style result with `errors`, real run throws a 422 carrying the same `ImportResult`; (4) otherwise diff against current state (set semantics for `dependsOn`, ordered for runbooks, omitted optionals cleared) to produce changes; (5) dry run returns here; (6) apply in one transaction creating services first, then edges (two-pass), publishing per-service events and audits, then one `ServiceCatalogImported` last, and nothing at all when every change is UNCHANGED.

- [ ] **Step 1: Write failing tests** for every IMP row above using the fixtures: small import creates 3 services with edges, runbooks, rules, onCall, `counts.created=3`, one `AuditEvent` per service, `ServiceCatalogImported` last and its `importId` equals the result's; JSON gives the identical result; dry run writes and publishes nothing; second run is all `UNCHANGED` with no events/audit/version change (also shuffled/commented file, reversed `dependsOn`, `prune=true`); runbook order reversed => `UPDATE` with `changedFields=[runbooks]`; omitted optionals cleared; `owningTeam` as name and as `TeamId` (id tried first); `dependsOn` to existing key, forward references, cycle; prune archives missing, `prune=false` leaves them, `services: []` with prune dry-run lists every ARCHIVE; mixed kinds => `{created=1,updated=1,archived=1,unchanged=1}`; errors (unknown team at index 2, unknown dep, errors at 0/4/7 all reported, one bad item among 1,000 leaves DB and event log untouched, missing required fields, rule violations, duplicate key/case-duplicate names in file, name clash with a non-pruned existing service, archived or pruned `dependsOn` target, other-org team and key, archived team name, key of an archived service, duplicate `dependsOn` entries become one edge); key rename plus prune succeeds with archives first; fault after 500 inserts rolls back and publishes nothing; same file into two orgs independent; non-admin => `ForbiddenException`; 1,000 services/10,000 edges in one transaction in < 30 s.
- [ ] **Step 2: Run** `-Dtest=ImportServiceIT` — expect FAIL.
- [ ] **Step 3: Implement `ImportService`** following the algorithm; actor on every event/audit is the importing Admin; services processed in file order, bulk-load existing org state once (no per-item queries).
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): atomic catalog import with dry run and prune`.

### Task 14: REST API

Traces: specs §7; AC1-AC6, AC11, AC14, AC18; TC-CAT-SVC-033/034/049, UPD-021/022/045, READ-020..026, AUTH-020/021/027..029, DEP-025..027, RUN-028, IMP-032..034/036, YAML-022, ORG-020/022, LIFE-005, SPC-003.

**Files:**
- Create: `internal/web/{ServiceController,CatalogImportController,ServiceRequests,CatalogExceptionAdvice}.java`
- Test: `internal/web/ServiceControllerTest.java`, `CatalogImportControllerTest.java` (MockMvc, services real, `RequestContext` stub)

**Interfaces:**
- Consumes: all `api` interfaces; `RequestContext` (org and actor only from it).
- Produces: endpoints of specs §7 for MVP (everything except `dependency-graph` and `export`): `GET /services`, `GET /services/{id}`, `GET /services/by-key/{key}`, `POST /services` (201; body also accepts `dependsOn`, `runbooks`), `PUT /services/{id}` (`If-Match`), `POST /services/{id}/archive|restore` (204), `PUT /services/{id}/dependencies` and `/runbooks` (204, `If-Match`), `GET /services/{id}/runbooks`, `GET /service-catalog/alert-match-rules`, `POST /service-catalog/import?dryRun=&prune=` (`application/yaml` or `application/json`). Error bodies are `ApiError`; exception-to-status mapping lives in `firebreak-app` (not built yet), so the controller advice here maps only catalog-specific cases (`ImportParseException` 413/415/422, missing `If-Match` 428, import errors 422 with `ImportResult`) and the test installs the common mapping.

- [ ] **Step 1: Write failing tests**: statuses and bodies for create 201 (generated `id`, `version`), duplicate key 409, missing owning team 422 with `details` naming `owningTeamId`, missing key 422, malformed JSON 4xx; `PUT` stale `If-Match` 409, missing 428, `abc` 4xx, quoted/unquoted accepted; Viewer GET everything 200 and 403 on every write endpoint including import (dry run too); non-owning Responder 403 everywhere; owning-team Responder 204 on dependencies/runbooks and 403 on create/update/archive/restore/import, body fields beyond `dependsOn` ignored; cross-org id 404 on every path; `orgId` in body/query/header ignored; `DELETE /services/{id}` => 405; list paging errors (`size=201`, `size=abc`) 4xx; `GET /services/not-a-uuid` 4xx without stack trace; import oversize 413, `text/plain` 415, 1,001 services 4xx, dry run with errors 200 + `errors`, real run with errors 422 and nothing applied; unauthenticated => 401 (via test security stub); no JSON field named like `component`/`statusPage*` in any response.
- [ ] **Step 2: Run** `-Dtest='ServiceControllerTest,CatalogImportControllerTest'` — expect FAIL.
- [ ] **Step 3: Implement the controllers** as thin adapters (no logic beyond header parsing and DTO mapping).
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): REST endpoints`.

### Task 15: Contract, architecture and performance tests (MVP)

Traces: §5, §9, §10, I7; AC12, AC20, AC21; TC-CAT-ARCH-001..006, SPC-001..004, EVT-010..013, ORG-003, NFR-001/003/004/005/007/009/011/012/015.

**Files:**
- Create: `src/test/java/com/firebreak/catalog/{CatalogArchitectureTest,EventContractTest,CatalogPerformanceIT}.java`, `src/test/resources/event-snapshots/*.json`

- [ ] **Step 1: Write the tests**: ArchUnit — catalog classes depend only on `common`, `admin.api` and itself; events in `api.events` implement `DomainEvent`, not `IncidentEvent`, and none are push-marked; every public method of `ServiceCatalog`, `ResponderSuggestions`, `CatalogAdmin`, `CatalogImport` has `OrgId` first and writes have `Actor`; no field/record component named like `component` or `statusPage*` across `api`, `api.events`, REST DTOs; each event serialises to a committed snapshot and carries a stable `eventId`; two-org fixture shows every event's `orgId` equals the writer's. Performance (tagged `perf`, excluded from default build): 1,000 services / 10,000 edges / 20,000 rules — search p95 < 300 ms, `contactsFor` p95 < 100 ms, import < 30 s, `alertMatchRules` p95 < 300 ms, `findAll(20)` + `runbooks` p95 < 50 ms, hostile YAML x10 in parallel < 1 s each with heap delta < 50 MB; 100 archived rows survive any cleanup.
- [ ] **Step 2: Run** `./mvnw -pl firebreak-catalog -am test -Dtest='CatalogArchitectureTest,EventContractTest'` then `-Dgroups=perf -Dtest=CatalogPerformanceIT` — expect FAIL where snapshots are missing or targets unmet.
- [ ] **Step 3: Fix any real violation found** (typically an index in `V1__catalog.sql` or an N+1 query); generate snapshots once and review them.
- [ ] **Step 4: Run** `./mvnw -pl firebreak-app -am verify` — expect PASS including `ModuleStructureTest`.
- [ ] **Step 5: Commit** `test(catalog): architecture, event contracts and performance`.

---

## v1 tasks (after MVP is merged)

### Task 16: Dependency graph query and `contactsFor` depth 2

Traces: FR-CTX-05, §4, §7, §11; TC-CAT-GRAPH-004/006/009/010/020..023/043/045..047/050, SUG-005, DEP-043, NFR-002/010.

**Files:**
- Create: `api/{DependencyGraphQuery,DependencyGraph,GraphNode,GraphEdge}.java`; `internal/service/DependencyGraphService.java`; REST method in `ServiceController`
- Modify: `ResponderSuggestionsService` (range 0..2)
- Test: `internal/service/DependencyGraphServiceIT.java`, controller test additions

**Interfaces:**
- Produces: `DependencyGraph graph(OrgId, Set<ServiceId> focus, Direction, int depth)`, depth 1..5; `record DependencyGraph(List<GraphNode> nodes, List<GraphEdge> edges, boolean truncated)`; `record GraphNode(ServiceId serviceId, String key, String name, Tier tier, TeamId owningTeamId, int distance, boolean focus)`; `record GraphEdge(ServiceId from, ServiceId dependsOn)`; `GET /services/{id}/dependency-graph?direction=BOTH&depth=1` (Viewer).

- [ ] **Step 1: Write failing tests**: chain `g1->...->g10` UPSTREAM depth 3 from g1 => g1(0)..g4(3), not g5; depth 5 accepted; `GraphNode` fields and `focus` only on the focus node; REST defaults equal BOTH/1; depth 0, 6, -1, `abc` and bad direction => 4xx; unknown/cross-org focus => 404; archived focus => focus node only; `truncated` true on chain of 10 depth 3, false on chain of 4; dense 10,000-edge graph depth 5 terminates, distances equal an independent BFS; `contactsFor({A->B->C}, 2)` returns C `UPSTREAM` distance 2, depth 3 => `ValidationException`.
- [ ] **Step 2: Run** `-Dtest=DependencyGraphServiceIT` — expect FAIL.
- [ ] **Step 3: Implement** by delegating to `GraphTraversal` (Task 10) and mapping nodes; widen the depth range.
- [ ] **Step 4: Re-run, plus** `-Dgroups=perf` graph p95 < 200 ms at depth 3 — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): dependency graph query`.

### Task 17: Runbook steps

Traces: FR-ACT-07, §3.1 steps; TC-CAT-RUN-007/027/045, IMP-017, EXP-006 (storage half).

**Files:** Modify `ServiceRules.validateRunbooks` (accept steps), `RunbookLinkEntity` (steps column via `V2__runbook_steps.sql`), `ImportService` mapping. Test: `ServiceRulesTest`, `CatalogAdminRunbooksTest`, `ImportServiceIT` additions.

**Interfaces:** `RunbookLink.steps` returned in order by `ServiceCatalog.runbooks`; `RunbookLinkDraft.steps` and `RunbookSpec.steps` accepted.

- [ ] **Step 1: Write failing tests**: link with 0 and with 50 steps of 500 chars accepted and returned in order; 51 steps or a 501-char step => 422; import with `steps` stores them; the MVP "steps rejected" test is replaced.
- [ ] **Step 2: Run** `-Dtest='ServiceRulesTest,CatalogAdminRunbooksTest,ImportServiceIT'` — expect FAIL.
- [ ] **Step 3: Implement** the validation, migration and mapping.
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): runbook steps`.

### Task 18: On-call reference check (`OnCallReferenceValidator` SPI)

Traces: D3, AC25, NFR-02; TC-CAT-OCR-001..008/020..022/040..045, EVT-030, ARCH-003, NFR-006.

**Files:**
- Create: `api/spi/{OnCallReferenceValidator,OnCallReferenceCheck}.java`; `internal/service/OnCallReferenceChecker.java`
- Modify: `CatalogAdminService.create/update`, `ImportService`, `ServiceView.warnings` usage, REST bodies
- Test: `internal/service/OnCallReferenceCheckerTest.java`, `CatalogAdminCreateTest`/`ImportServiceIT` additions, `FakeOnCallReferenceValidator`

**Interfaces:**
- Produces: `interface OnCallReferenceValidator { OnCallReferenceCheck validate(OrgId org, OnCallReference ref); }`; `record OnCallReferenceCheck(Result result, String message)` with `enum Result { VALID, NOT_FOUND, TOOL_NOT_CONNECTED, UNAVAILABLE }`. `OnCallReferenceChecker.check(OrgId, OnCallReference) -> OnCallReferenceCheck` runs the SPI with a 3 s timeout (timeout or exception => `UNAVAILABLE`); optional bean (absent => skipped, no warnings).

- [ ] **Step 1: Write failing tests**: no bean => create succeeds, no warnings; `VALID` => no warnings; `TOOL_NOT_CONNECTED`/`UNAVAILABLE` => saved with a warning on `onCallRef`; fake sleeping 3.5 s => saved within < 4 s with a warning; fake answering `NOT_FOUND` at 2.9 s => 422 on `onCallRef`, nothing saved, no event; validator throwing => warning; same on update; update that leaves `onCallRef` unchanged does not call the validator (planning decision, G24); no ref => 0 calls; called with `(org, exactRef)`; import: `NOT_FOUND`/timeout become `ImportWarning(index, key, "onCall", message)` and the import applies; import checks run with bounded parallelism (e.g. 16 threads) so 1,000 refs at 3 s each finish < 30 s.
- [ ] **Step 2: Run** `-Dtest='OnCallReferenceCheckerTest,CatalogAdminCreateTest,ImportServiceIT'` — expect FAIL.
- [ ] **Step 3: Implement** with an executor and `Future.get(3, SECONDS)`; only changed refs are checked on update/import.
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): on-call reference validation spi`.

### Task 19: Export

Traces: J2, AC26, §7.1; TC-CAT-EXP-001..007/020/021/040..045, SPC-004, ORG-001.

**Files:**
- Create: `api/{CatalogExport,ExportFormat}.java`; `internal/imports/CatalogExporter.java`; `GET /service-catalog/export` in `CatalogImportController`
- Test: `internal/imports/CatalogExporterIT.java`

**Interfaces:**
- Produces: `String exportServices(OrgId, ExportFormat format /*YAML|JSON*/, boolean includeArchived)` writing the §7.1 schema: `owningTeam` as team name, `dependsOn` as keys, `status` field added for archived entries (planning decision, G32). Read-only: no events, no audit.

- [ ] **Step 1: Write failing tests**: YAML export has `apiVersion: firebreak/v1`, `kind: ServiceCatalog`, ACTIVE services only, team names, dependency keys; JSON same schema; `includeArchived=true` adds archived with `status`; export then `importServices` => all `UNCHANGED`, no events (also with runbook steps and names like `a: b #c`, `- x`, `'quoted'`, multi-line); empty org => valid empty `services`; Viewer allowed, unauthenticated 401, `format=xml` 4xx; 1,000-service export <= 5 MB and re-importable; Java and REST output identical; no `component` field.
- [ ] **Step 2: Run** `-Dtest=CatalogExporterIT` — expect FAIL.
- [ ] **Step 3: Implement** with the same SnakeYAML dumper options (block style, safe representer).
- [ ] **Step 4: Re-run** — expect PASS.
- [ ] **Step 5: Commit** `feat(catalog): yaml/json export`.

---

## Out of this plan

- Frontend (`frontend/apps/web/src/features/catalog/`, specs §8, `TC-CAT-UI-*`): separate plan; it depends on the REST contract finished in Task 14 (and 16/19 for v1 views).
- Security/session handling, exception-to-HTTP mapping and datasource config in `firebreak-app`; `admin` and `common` beyond Task 1's minimum contracts.
- Implementations of `OnCallReferenceValidator` and alert matching (`integrations`), on-call resolution and ranking (`people`).
- ZAP scan and axe-core runs (`TC-CAT-NFR-013/014`) belong to the CI pipeline, not this module's unit build.

## Self-review

- **Spec coverage:** specs §3 (Tasks 2-8, 11), §4 (Tasks 4-10, 13, 16, 18, 19), §5 events (4-8, 11, 13), §6 (11), §7 REST (14, 16, 19), §7.1 import/export (12, 13, 19), §9 dependencies (1, 15), §10 NFRs (10, 15, 16, 18), AC1-AC26 each map to a task above; frontend §8 is explicitly deferred.
- **Type consistency:** `RunbookLink` is used for both API and events; `ServiceDraft.alertMatchRules` is `List<AlertMatchRule>`; `Direction`/`Relation` are defined in Task 10 and reused in Task 16; `ServiceView.warnings` is introduced in Task 4 and filled in Task 18.
- **Proportion:** about 20 tasks for a spec with 26 acceptance criteria and roughly 900 test cases; test names reference `test.md` IDs instead of repeating them, and only the import algorithm carries prose detail.
