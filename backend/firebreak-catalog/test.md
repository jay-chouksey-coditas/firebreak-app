# firebreak-catalog — Test Plan

**Module:** `firebreak-catalog` (`com.firebreak.catalog`)
**Source:** `backend/firebreak-catalog/specs.md` (module), `requirement.md` v0.3, `backend/firebreak-common/specs.md`, `docs/open-questions.md`
**Status:** Draft
**Date:** 2026-12-03

---

## 1. Scope and approach

### 1.1 Under test

- `Service` aggregate: `key`, `name`, `owningTeamId`, `tier`, `onCallRef` (`OnCallReference`), `status`, `ownerMissing`, `version`, `createdAt`/`updatedAt`; children `ServiceDependency`, `RunbookLink` (+ v1 `steps`), `AlertMatchRule`.
- Invariants I1–I10 (spec §3.2) and the `ACTIVE ⇄ ARCHIVED` state machine (§3.3, no hard delete).
- Java API (§4): `ServiceCatalog`, `DependencyGraphQuery` (v1 depth > 1), `ResponderSuggestions`, `CatalogAdmin`, `CatalogImport`, `CatalogExport` (v1), SPI `OnCallReferenceValidator` (v1).
- Events published (§5) and consumed (`TeamArchived`, §6); `AuditEvent` per change (NFR-07).
- REST API under `/api/v1` (§7) including the YAML/JSON import format (§7.1) and v1 export.
- Frontend `frontend/apps/web/src/features/catalog/` (§8).
- NFR targets of §10 (NFR-05 scale: 1,000 active services, 10,000 edges per org).

### 1.2 Out of scope (tested in the owning module)

- Teams/users/roles storage, `AccessPolicy` and `Directory` implementation (`admin`) — stubbed here.
- Who is on call, paging, ranking of suggestions (`people`), `OnCallReferenceValidator` implementation and alert ingestion/matching (`integrations`), affected-service rules (`incident`), dependency view inside an incident (`context`), component ↔ service mapping (`statuspage`), runbook-step actions (`actions`).
- Only the catalog side of these contracts (data returned, events emitted, SPI calls made) is tested here.

### 1.3 Test levels

| Level | Meaning | Tooling (assumed) |
|-------|---------|-------------------|
| Unit | Domain objects, validators, graph traversal, import diff, YAML parser config | JUnit 5, AssertJ, fixed `Clock` |
| Integration | Module slice with persistence and Spring Modulith event registry | `@ApplicationModuleTest`, Testcontainers PostgreSQL, `Scenario`/`PublishedEvents` |
| API | REST through `firebreak-app` security + error mapping, `ApiError` body | MockMvc / RestAssured |
| Contract | Event record shapes and SPI calls consumed/implemented by other modules | Event schema snapshot tests, ArchUnit |
| E2E/UI | Web app flows in a browser | Playwright, axe-core |
| NFR | Performance, security and resilience with measurable thresholds | Gatling/k6, JMH, heap limits |

### 1.4 Conventions

- Test ID: `TC-CAT-<AREA>-NNN`. Areas: `SVC` create, `UPD` update/versioning, `READ` read/search, `AUTH` permissions (I10/B5), `LIFE` archive/restore, `DEP` dependencies, `GRAPH` dependency graph, `SUG` responder suggestions, `RUN` runbooks, `AMR` alert match rules, `OCR` on-call reference and validator, `IMP` import, `YAML` parser safety, `EXP` export, `TEAM` `TeamArchived` reaction, `ORG` tenant isolation, `AUD` audit, `SPC` status-page component exclusion, `ARCH` architecture, `UI` frontend, `EVT` event contracts, `NFR` non-functional.
- Error expectations use the common mapping: `ValidationException` → **422** (as stated by catalog AC2/§7), `ConflictException` → 409, `ForbiddenException` → 403, `NotFoundException` → 404, unauthenticated → 401; body is `ApiError {code, message, details[], traceId}`. Where the spec gives no status, the test says **Assumption:**.
- "No side effects" means: DB state unchanged, no catalog domain event, no `AuditEvent`.
- Phase tags in Ref: unmarked = MVP; `[v1]` = v1; `[Later]` = later.

### 1.5 Test data and fixtures

| Fixture | Content |
|---------|---------|
| Orgs | `ORG-A`, `ORG-B` (ORG-B deliberately reuses ORG-A's service keys and names) |
| Teams (admin stub) | `T-PAY` "payments", `T-PLAT` "platform" (ORG-A, active); `T-OLD` "legacy" (ORG-A, archived); `T-B` "payments" (ORG-B) |
| Users | `U-ADMIN` (Admin, ORG-A); `U-RESP-PAY` (Responder, member of T-PAY, has `EDIT_OWNED_SERVICE_LINKS`); `U-RESP-PLAT` (Responder, member of T-PLAT only); `U-RESP-NOGRANT` (Responder in T-PAY, AccessPolicy denies `EDIT_OWNED_SERVICE_LINKS`); `U-VIEW` (Viewer, ORG-A); `U-ADMIN-B` (Admin, ORG-B); API key `K-ADMIN` (Admin, ORG-A) |
| Services (ORG-A) | `S-A` key `checkout-api` "Checkout API", T-PAY, TIER_1, onCallRef PAGERDUTY/PX1234/PY5678, rule `service=checkout-api`; `S-B` `payments-gateway`, T-PAY, TIER_2; `S-C` `user-db`, T-PLAT, no tier, no onCallRef; `S-D` `old-search`, ARCHIVED; `S-X` isolated service |
| Graph fixtures | chain `g1→g2→…→g10`; cycle `A↔B`; 3-cycle `A→B→C→A`; diamond `A→B, A→C, B→D, C→D`; dense org 1,000 services / 10,000 edges (random seed fixed) |
| Doubles | Fixed `Clock`; stub `admin.api.Directory` / `AccessPolicy`; `FakeOnCallReferenceValidator` (configurable result, delay, exception); event capture; network-blocking test profile (fails on any outbound socket) |
| YAML: valid | `valid-small.yaml` (3 services, forward `dependsOn`, cycle, runbooks, alertMatch, onCall); `valid-small.json` (same as JSON); `valid-1000.yaml` (1,000 services, ~10,000 `dependsOn` edges, < 5 MB); `valid-reordered.yaml` (same as valid-small, shuffled order/comments); `valid-anchors.yaml` (a few YAML anchors under the cap) |
| YAML: invalid | `bad-unknown-team.yaml`; `bad-unknown-dep.yaml`; `bad-multi-errors.yaml` (errors at indexes 0, 4, 7 with different fields); `bad-dup-key.yaml`; `bad-dup-name-case.yaml`; `bad-tier.yaml` (`TIER_5`); `bad-js-url.yaml`; `bad-self-dep.yaml`; `bad-1001.yaml` (1,001 services); `bad-wrong-kind.yaml`; `bad-malformed.yaml`; `bad-types.yaml` (`tier: 1`, `dependsOn: "x"`) |
| YAML: hostile | `evil-custom-tag.yaml` (`!!java.net.URL`, `!!javax.script.ScriptEngineManager`, `!!python/object`); `evil-billion-laughs.yaml` (alias bomb); `evil-5mb-plus-1.yaml` (5 MB + 1 byte); `edge-5mb-exact.yaml`; `evil-deep-nesting.yaml` (10,000 nested levels); `evil-multidoc.yaml`; `evil-latin1.yaml` |

---

## 2. Test cases

### 2.1 Service creation (SVC)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-SVC-001 | Admin creates minimal service | U-ADMIN; T-PAY active | POST `/services` `{key:"checkout-api", name:"Checkout API", owningTeamId:T-PAY}` | 201; body has generated `id`, `status=ACTIVE`, `ownerMissing=false`, `tier=null`, `onCallRef=null`, `version` set, `createdAt=updatedAt=Clock.now`; service appears in GET `/services`; `ServiceCreated{serviceId,key,name,owningTeamId,tier=null,orgId,actor,occurredAt}` + `AuditEvent(entityType=Service, action=CREATED)` published | API | AC1, FR-ADM-02, §3.1 |
| TC-CAT-SVC-002 | Admin creates fully populated service | U-ADMIN | POST with tier TIER_1, onCallRef {PAGERDUTY, PX1234, PY5678}, alertMatchRules [service=checkout-api], dependsOn [S-B], runbooks [1 link] | 201; GET `/services/{id}` returns all values, direct dependency S-B, runbook with `id` and `position`; `ServiceCreated` with `tier=TIER_1` | API | §7 POST, FR-PPL-05, §8 Service |
| TC-CAT-SVC-003 | Each fixed tier accepted | U-ADMIN | Parametrised create with `TIER_1`, `TIER_2`, `TIER_3`, `TIER_4` | 201 each; tier stored exactly | Unit, API | J1, AC24 |
| TC-CAT-SVC-004 | Tier optional | U-ADMIN | Create without `tier` | 201; `tier=null` | API | §3.1 |
| TC-CAT-SVC-005 | Each on-call tool accepted | U-ADMIN | Create with tool `PAGERDUTY`, `OPSGENIE`, `GRAFANA_ONCALL` | 201 each; `onCallRef.tool` stored | Unit, API | §3.1 OnCallReference, D2 |
| TC-CAT-SVC-006 | On-call reference without escalation policy | U-ADMIN | onCallRef `{tool:OPSGENIE, externalServiceId:"og-1"}` | 201; `escalationPolicyId` empty (tool default used by consumers) | API | §3.1, FR-PPL-04 |
| TC-CAT-SVC-007 | Key boundary values accepted | U-ADMIN | keys `a`, `0`, `a-b-c`, `9-lives`, 63-char `[a-z0-9-]` key | 201 each; key stored verbatim | Unit | §3.1 key regex |
| TC-CAT-SVC-008 | Name boundary values accepted | U-ADMIN | names of 1 char and exactly 100 chars | 201 each | Unit | §3.1 name |
| TC-CAT-SVC-009 | Same key and name in another org | Service `checkout-api`/"Checkout API" in ORG-A | U-ADMIN-B creates same key and name in ORG-B | 201; both exist independently | Integration, API | AC3, NFR-08 |
| TC-CAT-SVC-010 | Unicode name | U-ADMIN | name `Zahlungsdienst ü 支付 ✓` | 201; name round-trips byte-exact in GET and event | API | §3.1 |
| TC-CAT-SVC-011 | ExternalServiceId boundaries | U-ADMIN | `externalServiceId` of 1 and 200 chars | 201 each | Unit | §3.1 OnCallReference |
| TC-CAT-SVC-012 | Timestamps from injected Clock | Fixed Clock T0 | Create | `createdAt=updatedAt=T0`; event `occurredAt=T0` | Unit | §3.1 |
| TC-CAT-SVC-013 | Create via public API key | `K-ADMIN` | POST `/services` with API-key auth | 201; event `actor` identifies the API key/its owner | API | common §3.6 |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-SVC-020 | Missing owning team | U-ADMIN | POST without `owningTeamId` | 422 `ValidationException`; `ApiError.details` names `owningTeamId`; no side effects | API | AC2, I2 |
| TC-CAT-SVC-021 | Owning team from another org | U-ADMIN | `owningTeamId=T-B` (ORG-B) | 422 on `owningTeamId`; no side effects; ORG-B team not disclosed in message | API | AC2, I2, NFR-08 |
| TC-CAT-SVC-022 | Owning team unknown to admin | U-ADMIN | random UUID `owningTeamId` | 422 on `owningTeamId`; no side effects | API | AC2, I2 |
| TC-CAT-SVC-023 | Duplicate key in same org | S-A exists | POST key `checkout-api`, new name | 409 `ConflictException`; no side effects | API | AC3, I1 |
| TC-CAT-SVC-024 | Duplicate name, exact | S-A exists | POST new key, name "Checkout API" | 409; no side effects | API | AC3, I1 |
| TC-CAT-SVC-025 | Duplicate name, different case | S-A exists | name "checkout api" and "CHECKOUT API" | 409 each | API | AC3, I1 |
| TC-CAT-SVC-026 | Tier outside fixed set | U-ADMIN | tier `TIER_0`, `TIER_5`, `tier_1`, `1`, `CRITICAL`, `""` | 422 on `tier` each; no side effects | Unit, API | AC24, J1 |
| TC-CAT-SVC-027 | Key violating regex | U-ADMIN | `Checkout` (upper), `-abc`, `abc_def`, `a b`, `""`, 64-char key, `café`, `abc/def` | 422 on `key` each | Unit, API | §3.1 key |
| TC-CAT-SVC-028 | Name length out of range | U-ADMIN | name `""`, 101 chars | 422 on `name` | Unit, API | §3.1 name |
| TC-CAT-SVC-029 | Missing name | U-ADMIN | POST without `name` | 422 on `name` | API | §3.1 |
| TC-CAT-SVC-030 | Missing key | U-ADMIN | POST without `key` | Assumption: 422 on `key` (key is the stable id; spec does not say it can be generated) | API | §3.1 key |
| TC-CAT-SVC-031 | Unknown on-call tool | U-ADMIN | onCallRef.tool `VICTOROPS` | 422 on `onCallRef.tool` | API | §3.1, D2 |
| TC-CAT-SVC-032 | ExternalServiceId out of range | U-ADMIN | `externalServiceId` `""` / 201 chars / missing with tool set | 422 on `onCallRef.externalServiceId` | Unit | §3.1 |
| TC-CAT-SVC-033 | Malformed JSON body | U-ADMIN | truncated JSON | 4xx (Assumption: 400) with `ApiError`; no side effects | API | common §3.6 |
| TC-CAT-SVC-034 | Unauthenticated create | none | POST without session/API key | 401 `ApiError`; no side effects | API | app AC |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-SVC-040 | Whitespace-padded duplicate name | S-A "Checkout API" | name `"  Checkout API "` | Assumption: name trimmed, then 409. Gap G7 | API | I1 |
| TC-CAT-SVC-041 | Unicode case folding for uniqueness | "Straße" exists | create "STRASSE", then "İstanbul" vs "istanbul" | Assumption: locale-independent (Locale.ROOT) comparison, behaviour documented; no locale-dependent result. Gap G7 | Unit | I1 |
| TC-CAT-SVC-042 | Concurrent create, same key | none | two parallel POSTs, key `dup-key`, different names | exactly one 201, other 409; one `ServiceCreated` | Integration | I1 |
| TC-CAT-SVC-043 | Concurrent create, same name different keys | none | two parallel POSTs, name "Race" | exactly one 201, other 409 | Integration | I1 |
| TC-CAT-SVC-044 | Reuse name of an archived service | S-D "Old Search" archived | create new key with name "Old Search" | Assumption: 201 (name uniqueness among ACTIVE only, implied by §3.3 "restore checks I1 again") | API | §3.3, I1 |
| TC-CAT-SVC-045 | Reuse key of an archived service | S-D key `old-search` archived | create key `old-search` | 409 (key unique per org and immutable; archived service keeps it) | API | I1 |
| TC-CAT-SVC-046 | Owning team archived in admin | T-OLD archived | create with `owningTeamId=T-OLD` | Assumption: 422 (I2 "valid in admin"). Gap G9 | API | I2 |
| TC-CAT-SVC-047 | 1,000th / 1,001st service in org | org has 999 / 1,000 services | create one more | 201 both (NFR-05 is a support target, not a cap); no limit enforced | Integration | NFR-05 |
| TC-CAT-SVC-048 | HTML/script in name | U-ADMIN | name `<img src=x onerror=alert(1)>` | 201, stored literally; UI renders escaped text (no script execution) | API, E2E | NFR-06 |
| TC-CAT-SVC-049 | Status-page component field in create body | U-ADMIN | body with extra `statusPageComponent:"web"` | Not stored and not returned; Assumption: unknown field ignored (or 400 if strict) | API | AC12, I7 |
| TC-CAT-SVC-050 | Null vs absent optional fields | U-ADMIN | `tier:null`, `onCallRef:null`, `alertMatchRules:null` | 201; treated as absent/empty | Unit | §3.1 |

### 2.2 Service update and versioning (UPD)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-UPD-001 | Admin updates name, tier, on-call ref | S-A version v | PUT `/services/{S-A}` `If-Match: v` new name/tier/onCallRef | 200; version > v; `updatedAt` advanced, `createdAt` unchanged; `ServiceUpdated{serviceId,name,owningTeamId,tier,onCallRef,changedFields=[name,tier,onCallRef]}`; `AuditEvent(UPDATED)` with before/after | API | §4 update, I8, NFR-07 |
| TC-CAT-UPD-002 | Key in update is ignored | S-A | PUT with `key:"new-key"` and other valid fields | 200; key still `checkout-api`; `by-key/new-key` → 404; `changedFields` excludes `key` | API | AC4, I1 |
| TC-CAT-UPD-003 | Clear optional fields | S-A has tier/onCallRef | PUT with `tier:null`, `onCallRef:null` | 200; both null; `changedFields` contains `tier`, `onCallRef` | API | §3.1 |
| TC-CAT-UPD-004 | Reassign owning team | S-A owned by T-PAY | PUT `owningTeamId=T-PLAT` | 200; `findByOwningTeam(T-PLAT)` contains S-A, T-PAY does not; `ServiceUpdated.changedFields` contains `owningTeamId` | Integration | FR-PPL-05, H3 |
| TC-CAT-UPD-005 | Case-only rename of itself | S-A "Checkout API" | PUT name "checkout API" | 200 (no conflict with itself) | API | I1 |
| TC-CAT-UPD-006 | Update tier only | S-A | PUT changing only tier | `changedFields=[tier]` exactly | Unit | §5 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-UPD-020 | Stale If-Match | S-A at version v+1 | PUT `If-Match: v` | 409 `ConflictException`; GET shows prior values; no side effects | API | AC6, I8 |
| TC-CAT-UPD-021 | Missing If-Match | S-A | PUT without header | Assumption: 428 or 400 `ApiError`; nothing changes. Gap G10 | API | §7 PUT |
| TC-CAT-UPD-022 | Non-numeric If-Match | S-A | `If-Match: abc` | 4xx (Assumption 400); nothing changes | API | §7 |
| TC-CAT-UPD-023 | Rename to another service's name | S-A, S-B | PUT S-B name "CHECKOUT api" | 409; no side effects | API | I1 |
| TC-CAT-UPD-024 | Unknown service id | none | PUT `/services/{random}` | 404 `NotFoundException` | API | app AC |
| TC-CAT-UPD-025 | Other org's service id | ORG-B service | U-ADMIN PUT ORG-B id | 404 (not 403); ORG-B data unchanged | API | NFR-08, AC20 |
| TC-CAT-UPD-026 | Invalid field values on update | S-A | tier `TIER_9` / name 101 chars / unknown team | 422 on the field; nothing changes | API | AC24, AC2 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-UPD-040 | Concurrent updates with the same version | S-A version v | two parallel PUTs `If-Match: v` | one 200, one 409; one `ServiceUpdated`; final state equals the winner's draft | Integration | I8 |
| TC-CAT-UPD-041 | No-op update | S-A | PUT identical draft | Assumption: 200, no `ServiceUpdated`, no `AuditEvent`, version unchanged. Gap G11 | Integration | §5 |
| TC-CAT-UPD-042 | Update an archived service | S-D archived | PUT valid draft | Gap G12: not specified; record actual behaviour (Assumption: allowed, stays ARCHIVED) | API | §3.3 |
| TC-CAT-UPD-043 | Reassign ownerMissing service to active team | S-A ownerMissing=true (T-PAY archived) | PUT `owningTeamId=T-PLAT` | Assumption: 200 and `ownerMissing=false`. Gap G9 | Integration | §6 |
| TC-CAT-UPD-044 | Update ownerMissing service keeping archived team | as above | PUT changing tier only, team unchanged | Gap G9: I2 says team must be valid at write time; Assumption 422 on `owningTeamId` | API | I2, §6 |
| TC-CAT-UPD-045 | ETag quoting | S-A version v | `If-Match: "v"` and `If-Match: v` | Assumption: both accepted consistently. Gap G10 | API | §7 |
| TC-CAT-UPD-046 | Version shared with child setters | S-A version v | PUT dependencies with v → then PUT service with v | Gap G13: if dependency/runbook writes bump `version`, second call 409; record and document | Integration | I8 |

### 2.3 Read and search (READ)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-READ-001 | Default list | 3 active + 1 archived | GET `/services` | 200; only ACTIVE; default size 50; paging metadata present | API | §7 |
| TC-CAT-READ-002 | Text search | S-A, S-B, S-C | GET `?q=checkout` | S-A only; Assumption: matches name and key, case-insensitive | API | §4 search |
| TC-CAT-READ-003 | Filter by team | services of T-PAY and T-PLAT | `?teamId=T-PAY` | only T-PAY services | API | §7 |
| TC-CAT-READ-004 | Filter by tier | mixed tiers | `?tier=TIER_1` | only TIER_1 | API | §7, J1 |
| TC-CAT-READ-005 | Filter archived | S-D archived | `?status=ARCHIVED` | only S-D | API | §3.3 |
| TC-CAT-READ-006 | Lookup by key | S-A | GET `/services/by-key/checkout-api` | 200 S-A with `version` | API | §7 |
| TC-CAT-READ-007 | Detail payload | S-A with deps/runbooks | GET `/services/{S-A}` | direct dependencies, runbooks (ordered), onCallRef, alert match rules, `version`, `ownerMissing` | API | §7 |
| TC-CAT-READ-008 | Batch find keeps archived | S-A, S-D | `findAll(org,{S-A,S-D})` | both returned, S-D with `status=ARCHIVED` | Integration | §4 |
| TC-CAT-READ-009 | findByOwningTeam | T-PAY owns S-A, S-B | `findByOwningTeam(org,T-PAY)` | S-A, S-B summaries | Integration | §4, FR-PPL-03 |
| TC-CAT-READ-010 | isActive | S-A active, S-D archived | `isActive` both | true / false | Integration | §4, §3.3 |
| TC-CAT-READ-011 | Archived still found by id | S-D | GET `/services/{S-D}` and `find` | 200, `status=ARCHIVED` | API | AC8, §3.3 |
| TC-CAT-READ-012 | Viewer reads everything | U-VIEW | GET list, detail, by-key, runbooks, dependency-graph, alert-match-rules | 200 each | API | AC5, §7 |
| TC-CAT-READ-013 | Combined filters | data set | `?q=pay&teamId=T-PAY&tier=TIER_2` | intersection only (S-B) | API | §4 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-READ-020 | Unknown id | none | GET `/services/{random}` | 404 `ApiError` | API | app AC |
| TC-CAT-READ-021 | Unknown key | none | GET `/services/by-key/nope` | 404 | API | §7 |
| TC-CAT-READ-022 | Page size above max | 300 services | `?size=201` | Assumption: 422, or capped to 200 (never more than 200 items). Gap G14 | API | §7 |
| TC-CAT-READ-023 | Invalid paging values | none | `size=0`, `size=-1`, `page=-1`, `size=abc` | 4xx `ApiError` (Assumption 400/422) | API | §7 |
| TC-CAT-READ-024 | Invalid filter values | none | `tier=TIER_9`, `status=DELETED`, `teamId=not-a-uuid` | 4xx `ApiError` | API | J1, §3.3 |
| TC-CAT-READ-025 | Unauthenticated read | none | GET `/services` without auth | 401 `ApiError` | API | app AC |
| TC-CAT-READ-026 | Malformed path id | none | GET `/services/not-a-uuid` | 4xx (400 or 404), no stack trace in `ApiError` | API | NFR-06 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-READ-040 | Max page size and full pagination | 1,000 active services | `size=200`, pages 0–4 | 5 pages × 200; union = 1,000 distinct ids; no duplicates/omissions; total = 1,000 | API | §7, NFR-05 |
| TC-CAT-READ-041 | Empty org | new org | GET `/services` | 200, empty items, total 0 | API | §7 |
| TC-CAT-READ-042 | Wildcard / injection characters in q | data set | `q=%`, `q=_`, `q='; drop table--`, `q=\` | treated literally; 200; no error; no data leak | API | NFR-06 |
| TC-CAT-READ-043 | Case-insensitive and unicode q | "Zahlungsdienst Ü" | `q=zahlungsdienst ü` | found | API | §4 |
| TC-CAT-READ-044 | Page beyond end | 10 services | `page=99` | 200, empty items | API | §7 |
| TC-CAT-READ-045 | Key lookup case | S-A | GET `by-key/Checkout-API` | Assumption: 404 (keys are lowercase, exact match) | API | §3.1 key |
| TC-CAT-READ-046 | Stable ordering | 120 services | page through with size 50 twice | identical order both runs. Gap G14 (sort order unspecified) | API | §7 |
| TC-CAT-READ-047 | findAll with unknown/cross-org ids | S-A, ORG-B id, random id | `findAll(ORG-A,{S-A, ORG-B id, random})` | only S-A returned; no exception. Assumption | Integration | NFR-08 |
| TC-CAT-READ-048 | Archived hidden from search unless asked | S-D "Old Search" archived | `?q=old` (default status) | empty; `?q=old&status=ARCHIVED` → S-D | API | §3.3 |

### 2.4 Permissions (AUTH) — I10, decision B5

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-AUTH-001 | Admin may perform every write | U-ADMIN | POST/PUT service, archive, restore, PUT dependencies, PUT runbooks, import | 2xx each; `AccessPolicy` checked with `MANAGE_CATALOG` | API | I10, B5 |
| TC-CAT-AUTH-002 | Owning-team Responder edits dependencies | U-RESP-PAY; S-A owned by T-PAY | PUT `/services/{S-A}/dependencies` with valid `If-Match` | 2xx; `ServiceDependenciesChanged` with `actor=U-RESP-PAY`; `AuditEvent` actor U-RESP-PAY; `Directory.teamsOf(U-RESP-PAY)` consulted | API | AC5, I10, B5 |
| TC-CAT-AUTH-003 | Owning-team Responder edits runbooks | U-RESP-PAY | PUT `/services/{S-A}/runbooks` | 2xx; `RunbookLinksChanged`; audit | API | AC5, I10 |
| TC-CAT-AUTH-004 | Responder in several teams incl. owner | Responder in T-PLAT and T-PAY | PUT dependencies of S-A | 2xx | API | I10 |
| TC-CAT-AUTH-005 | Java API also enforces I10 | U-RESP-PAY as `Actor` | `CatalogAdmin.setDependencies` / `setRunbooks` | succeed; `create`/`update`/`archive`/`restore` throw `ForbiddenException` | Integration | §4, I10 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-AUTH-020 | Viewer on every write endpoint | U-VIEW | POST `/services`; PUT `/services/{id}`; POST archive; POST restore; PUT dependencies; PUT runbooks; POST import (dryRun true and false) | 403 `ForbiddenException` `ApiError` each; no side effects | API | AC5 |
| TC-CAT-AUTH-021 | Responder outside owning team, every write | U-RESP-PLAT; S-A owned by T-PAY | all write endpoints incl. dependencies and runbooks of S-A | 403 each; no side effects | API | AC5, I10 |
| TC-CAT-AUTH-022 | Owning-team Responder: create | U-RESP-PAY | POST `/services` (owningTeamId=T-PAY) | 403 | API | AC5, B5 |
| TC-CAT-AUTH-023 | Owning-team Responder: update core fields | U-RESP-PAY | PUT `/services/{S-A}` changing name / tier / team / onCallRef (one per case) | 403 each; unchanged | API | AC5, I10 |
| TC-CAT-AUTH-024 | Owning-team Responder: alert match rules | U-RESP-PAY | PUT `/services/{S-A}` changing only `alertMatchRules` | 403; rules unchanged; no `ServiceUpdated` | API | AC5, D4 |
| TC-CAT-AUTH-025 | Owning-team Responder: archive / restore | U-RESP-PAY | POST archive S-A; POST restore S-D (owned by T-PAY) | 403 each | API | AC5 |
| TC-CAT-AUTH-026 | Owning-team Responder: import | U-RESP-PAY | POST import with only T-PAY services, dryRun=true and false | 403 each; nothing written | API | AC5, I10 |
| TC-CAT-AUTH-027 | Responder in team without grant | U-RESP-NOGRANT | PUT dependencies of S-A | 403 (`EDIT_OWNED_SERVICE_LINKS` denied by `AccessPolicy`) | API | I10 |
| TC-CAT-AUTH-028 | Admin of another org | U-ADMIN-B | PUT/archive ORG-A service id | 404 (cross-org treated as not found) | API | NFR-08 |
| TC-CAT-AUTH-029 | Unauthenticated writes | none | every write endpoint | 401 `ApiError` | API | app AC |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-AUTH-040 | Membership removed between calls | U-RESP-PAY succeeds once | remove U-RESP-PAY from T-PAY in admin stub; PUT runbooks again | 403 (membership checked per request, no stale cache). Assumption | Integration | I10 |
| TC-CAT-AUTH-041 | Service reassigned away from Responder's team | S-A moved to T-PLAT | U-RESP-PAY PUT dependencies of S-A | 403; U-RESP-PLAT now allowed | API | I10 |
| TC-CAT-AUTH-042 | Responder adds edge to another team's service | U-RESP-PAY | PUT S-A dependencies adding S-C (T-PLAT) | Assumption: 2xx (edge belongs to source service S-A). Gap G15 | API | I10 |
| TC-CAT-AUTH-043 | Responder edits deps of an archived owned service | S-D owned by T-PAY archived | U-RESP-PAY PUT dependencies | Gap G12 (archived source writes unspecified) | API | §3.3 |
| TC-CAT-AUTH-044 | Responder of archived team on ownerMissing service | T-PAY archived; S-A ownerMissing | former member PUT runbooks | Gap G9: depends on `Directory.teamsOf` returning archived teams; record behaviour | Integration | §6, I10 |
| TC-CAT-AUTH-045 | Responder body sneaks forbidden fields | U-RESP-PAY | PUT `/dependencies` body also containing `name`, `tier` | 2xx for dependencies only; name/tier unchanged | API | I10 |
| TC-CAT-AUTH-046 | Role downgrade mid-session | U-ADMIN demoted to Viewer in admin stub | next POST `/services` | 403 | Integration | I10 |

### 2.5 Archive and restore (LIFE)

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-LIFE-001 | Archive active service | S-B active | POST `/services/{S-B}/archive` | 204; `status=ARCHIVED`; `ServiceArchived{serviceId}`; `AuditEvent` with before/after status | API | §3.3, §5, NFR-07 |
| TC-CAT-LIFE-002 | Archived hidden but retrievable | S-B archived | GET list (default), `ServicePicker` search, `find(S-B)`, `findAll`, `isActive` | not in list/picker; `find` returns it ARCHIVED; `findAll` keeps it; `isActive=false` | API, Integration | AC8, §3.3 |
| TC-CAT-LIFE-003 | Restore archived service | S-B archived, name free | POST `/restore` | 204; `ACTIVE`; `ServiceRestored{serviceId}`; audit | API | §3.3, §5 |
| TC-CAT-LIFE-004 | Edges kept through archive/restore | A→B; archive B; restore B | graph of A before/after | while archived B absent from A's graph; after restore A→B edge visible again without re-adding | Integration | §3.3 |
| TC-CAT-LIFE-005 | No hard delete | S-A | DELETE `/services/{S-A}` | 405 (or 404 for route); S-A unchanged | API | §3.3, NFR-11 |
| TC-CAT-LIFE-006 | Archive removes alert match rules from feed | S-A rules | archive S-A; read `alertMatchRules`; restore; read again | absent while archived; present after restore | Integration | AC22, D4 |
| TC-CAT-LIFE-007 | ServiceId stable across lifecycle | S-B | archive, restore | same `id`, same `key` | Integration | §13 assumptions |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-LIFE-020 | Restore when name taken | S-D "Old Search" archived; new active S-E "Old Search" | POST restore S-D | 409; S-D stays ARCHIVED; no event | API | §3.3, §7 |
| TC-CAT-LIFE-021 | Restore when name taken case-insensitively | active "OLD SEARCH" | POST restore S-D | 409 | API | I1 |
| TC-CAT-LIFE-022 | Archive/restore unknown or cross-org id | none | POST archive/restore random id, ORG-B id | 404 | API | NFR-08 |
| TC-CAT-LIFE-023 | Archived service as new affected service | S-D archived | `isActive(S-D)` as used by `incident` | false (incident rejects); contract test with incident's usage | Contract | §3.3, §13 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-LIFE-040 | Archive already archived | S-D archived | POST archive | Gap G16: Assumption 204 idempotent with no second event (or 409); must not publish duplicate `ServiceArchived` | API | §3.3 |
| TC-CAT-LIFE-041 | Restore already active | S-A active | POST restore | Gap G16: Assumption 204 no event (or 409) | API | §3.3 |
| TC-CAT-LIFE-042 | Restore when name held by another ARCHIVED service | S-D and S-F both "Old Search", both archived | restore S-D | Assumption: 204 (uniqueness among ACTIVE) ; restoring S-F afterwards → 409 | API | I1, §3.3 |
| TC-CAT-LIFE-043 | Archive an upstream service | A→B, C→B | archive B | A and C keep edge rows; graph/suggestions of A and C skip B; Assumption: no `ServiceDependenciesChanged` for A/C | Integration | §3.3, I5 |
| TC-CAT-LIFE-044 | Restore when owning team archived | S-D owned by T-OLD (archived) | restore | Gap G9: Assumption 204 with `ownerMissing=true` | Integration | §6 |
| TC-CAT-LIFE-045 | Archive concurrent with update | S-A version v | archive and PUT `If-Match: v` in parallel | consistent final state; Gap G13 whether archive bumps `version` (then PUT → 409) | Integration | I8 |
| TC-CAT-LIFE-046 | Archive service with ownerMissing | S-A ownerMissing | archive | 204; flag preserved | Integration | §6 |

### 2.6 Dependencies (DEP)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-DEP-001 | Set dependencies | S-A no deps | PUT `/services/{S-A}/dependencies` `{dependsOn:[S-B,S-C]}` `If-Match` | 2xx (Assumption 200/204); GET S-A lists S-B, S-C as direct deps; `ServiceDependenciesChanged{serviceId=S-A, added={S-B,S-C}, removed={}}`; audit | API | FR-PPL-05, §5 |
| TC-CAT-DEP-002 | Replace set, diff in event | S-A → {S-B,S-C} | PUT `{dependsOn:[S-C,S-X]}` | `added={S-X}`, `removed={S-B}` exactly | Integration | §5 |
| TC-CAT-DEP-003 | Clear all dependencies | S-A → {S-B,S-C} | PUT `{dependsOn:[]}` | no deps; `removed={S-B,S-C}`, `added={}` | API | §4 setDependencies |
| TC-CAT-DEP-004 | Cycle A↔B allowed | none | A→B, then B→A | both 2xx | API | AC7, I5 |
| TC-CAT-DEP-005 | Exactly 100 dependencies | 101 active services | PUT 100 ids | 2xx; 100 edges | Integration | I6 |
| TC-CAT-DEP-006 | Dependencies on create | S-B, S-C active | POST `/services` with `dependsOn:[S-B,S-C]` | 201; edges exist. Assumption: `ServiceDependenciesChanged` also published (Gap G17) | API | §7 POST |
| TC-CAT-DEP-007 | Direction semantics | A depends on B | read graph/contacts | B reported as UPSTREAM of A; A as DOWNSTREAM of B | Unit | §3.1, §13 |
| TC-CAT-DEP-008 | Three-node cycle | none | A→B, B→C, C→A | all 2xx | Integration | I5 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-DEP-020 | Self-dependency | S-A | PUT `{dependsOn:[S-A]}` | 422; no side effects | API | AC7, I3 |
| TC-CAT-DEP-021 | Dependency on archived service | S-D archived | PUT S-A `{dependsOn:[S-D]}` | 422; no side effects | API | AC8, I4 |
| TC-CAT-DEP-022 | Dependency on unknown id | none | random UUID | Assumption: 422 on `dependsOn` (or 404); no side effects | API | I3 |
| TC-CAT-DEP-023 | Dependency on other org's service | ORG-B service id | PUT S-A with ORG-B id | rejected as not found (422/404); no edge; no ORG-B data in error | API | I3, NFR-08 |
| TC-CAT-DEP-024 | 101 dependencies | 102 active services | PUT 101 ids | 422; no side effects | API | I6 |
| TC-CAT-DEP-025 | Stale If-Match | S-A version moved | PUT dependencies with old version | 409; unchanged | API | I8, AC6 |
| TC-CAT-DEP-026 | Malformed body | S-A | `dependsOn:"S-B"`, `dependsOn:["not-uuid"]`, missing `dependsOn` | 4xx `ApiError`; unchanged | API | §7 |
| TC-CAT-DEP-027 | Unknown source service | none | PUT `/services/{random}/dependencies` | 404 | API | §7 |
| TC-CAT-DEP-028 | Atomic failure | S-A | PUT 5 valid ids + 1 archived id | 422; none of the 5 edges added | Integration | I4 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-DEP-040 | Keep existing edge to now-archived service | S-A→S-B; archive S-B | PUT S-A `{dependsOn:[S-B,S-C]}` | Assumption: 2xx (I4 restricts *new* edges only); `added={S-C}`. Gap G18 | API | I4 |
| TC-CAT-DEP-041 | Duplicate ids in request | S-A | `{dependsOn:[S-B,S-B]}` | Assumption: de-duplicated to one edge (Set) — never two edges (I3) | Unit | I3 |
| TC-CAT-DEP-042 | Re-send identical set | S-A→{S-B} | PUT `{dependsOn:[S-B]}` | Assumption: 2xx, no event (added/removed empty), no audit. Gap G11 | Integration | §5 |
| TC-CAT-DEP-043 | Long linear chain | 1,000 services | build chain s1→s2→…→s1000 | all accepted | Integration | NFR-05 |
| TC-CAT-DEP-044 | Concurrent dependency edits | S-A version v | two Responders PUT with v | one 2xx, one 409 | Integration | I8 |
| TC-CAT-DEP-045 | setDependencies on archived source | S-D archived | Admin PUT S-D deps | Gap G12 | API | §3.3 |
| TC-CAT-DEP-046 | Dependency on itself via key alias | S-A | id of S-A given in different UUID case (upper-case hex) | 422 self-dependency (UUID normalised) | Unit | I3 |

### 2.7 Dependency graph query (GRAPH) — FR-CTX-05

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-GRAPH-001 | Upstream depth 1 | A→B, A→C, B→D, E→A | `graph({A}, UPSTREAM, 1)` | nodes exactly {A(focus,0), B(1), C(1)}; edges A→B, A→C; no D, no E | Unit, Integration | AC9 |
| TC-CAT-GRAPH-002 | Downstream depth 1 | same | `graph({A}, DOWNSTREAM, 1)` | nodes exactly {A, E(1)}; edge E→A | Unit | AC9 |
| TC-CAT-GRAPH-003 | Both depth 1 | same | `graph({A}, BOTH, 1)` | {A,B,C,E} | Unit | §4 |
| TC-CAT-GRAPH-004 | Depth limit on chain [v1] | chain g1→…→g10 | `graph({g1}, UPSTREAM, 3)` | g1(0), g2(1), g3(2), g4(3); not g5 | Unit | §4, §11 [v1] |
| TC-CAT-GRAPH-005 | GraphNode fields | S-A focus | graph | each node has `serviceId, key, name, tier, owningTeamId, distance, focus`; `focus=true` only for S-A | Unit | §4 |
| TC-CAT-GRAPH-006 | REST defaults | S-A | GET `/services/{S-A}/dependency-graph` with no params | same as `BOTH`, depth 1; 200 `DependencyGraph` JSON `{nodes, edges, truncated}` | API | §7 |
| TC-CAT-GRAPH-007 | Multi-focus | A, X unrelated | `graph({A,X}, BOTH, 1)` | both focus=true distance 0 plus their neighbours | Unit | §4 |
| TC-CAT-GRAPH-008 | Edges only between returned nodes | chain | depth 2 | no edge references a node outside `nodes` | Unit | §4 |
| TC-CAT-GRAPH-009 | Viewer access | U-VIEW | GET dependency-graph | 200 | API | §7 |
| TC-CAT-GRAPH-010 | Depth 5 accepted [v1] | chain of 10 | depth 5 | nodes up to distance 5 | Unit | §4 [v1] |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-GRAPH-020 | Depth out of range | S-A | depth 0, 6, -1, `abc` | Assumption: 422 (or 400 for `abc`). Gap G19 (reject vs clamp) | API | §4 depth 1..5 |
| TC-CAT-GRAPH-021 | Invalid direction | S-A | `direction=SIDEWAYS` | 4xx `ApiError` | API | §4 |
| TC-CAT-GRAPH-022 | Unknown / cross-org focus | none | random id; ORG-B id | 404 | API | NFR-08 |
| TC-CAT-GRAPH-023 | Depth > 1 in MVP | MVP build | depth 3 | Gap G19: MVP phasing lists only direct dependencies; record behaviour (reject or clamp) | API | §11 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-GRAPH-040 | Two-node cycle terminates | A↔B | `graph({A}, BOTH, 5)` | returns; nodes A and B each exactly once; edges A→B and B→A each once | Unit | AC7, I5 |
| TC-CAT-GRAPH-041 | Three-node cycle | A→B→C→A | `graph({A}, UPSTREAM, 5)` | A(0), B(1), C(2) once each; terminates | Unit | I5 |
| TC-CAT-GRAPH-042 | Diamond, shortest distance | A→B, A→C, B→D, C→D | `graph({A}, UPSTREAM, 3)` | D once with distance 2; 4 edges | Unit | §4 |
| TC-CAT-GRAPH-043 | Archived node skipped | A→B→C; B archived | `graph({A}, UPSTREAM, 5)` | only A; B absent; C not reached via B; `find(B)` still returns it | Integration | AC8, §3.3 |
| TC-CAT-GRAPH-044 | Isolated service | S-X | `graph({S-X}, BOTH, 5)` | nodes {S-X}, edges [] , `truncated=false` | Unit | §4 |
| TC-CAT-GRAPH-045 | Archived focus | S-D archived | `graph({S-D}, BOTH, 1)` | Gap G19: Assumption returns focus node only, no neighbours | Unit | §3.3 |
| TC-CAT-GRAPH-046 | Truncation flag | chain of 10 | depth 3 vs depth 5 on chain of 4 | Assumption: `truncated=true` when nodes exist beyond the depth limit, `false` otherwise. Gap G19 | Unit | §4 |
| TC-CAT-GRAPH-047 | Dense graph | 1,000 services / 10,000 edges incl. cycles | depth 5 BOTH from random focus | terminates; no duplicate node ids; distances are minimal (BFS cross-check) | Integration | I5, NFR-05 |
| TC-CAT-GRAPH-048 | Node both upstream and downstream | A↔B | `graph({A}, BOTH, 1)` | B once, distance 1 (relation not part of GraphNode) | Unit | I5 |
| TC-CAT-GRAPH-049 | Focus set contains neighbour | A→B | `graph({A,B}, UPSTREAM, 1)` | B once with `focus=true`, distance 0 | Unit | §4 |
| TC-CAT-GRAPH-050 | Empty focus set | none | `graph({}, BOTH, 1)` | Assumption: empty graph, no error | Unit | §4 |

### 2.8 Responder suggestion data (SUG) — FR-PPL-05

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-SUG-001 | Depth 1 contacts | A→B, A→C, E→A; all with teams | `contactsFor({A}, 1)` | A `AFFECTED` distance 0; B, C `UPSTREAM` distance 1; E `DOWNSTREAM` distance 1; each with `name, tier, owningTeamId, onCallRef` | Integration | AC10, FR-PPL-05 |
| TC-CAT-SUG-002 | Missing on-call reference | S-C no onCallRef, upstream of A | `contactsFor({A},1)` | S-C entry with `onCallRef=Optional.empty()` and `owningTeamId=T-PLAT` (fallback for `people`) | Integration | AC10, FR-PPL-03 |
| TC-CAT-SUG-003 | Depth 0 | as above | `contactsFor({A}, 0)` | only A `AFFECTED` | Unit | §4 |
| TC-CAT-SUG-004 | Escalation reference returned | S-A with escalationPolicyId PY5678 | `contactsFor({S-A},0)` | `onCallRef` includes tool, externalServiceId, escalationPolicyId | Unit | FR-PPL-04, FR-DEC-04 |
| TC-CAT-SUG-005 | Depth 2 [v1] | chain A→B→C | `contactsFor({A}, 2)` | C `UPSTREAM` distance 2 | Unit | §11 [v1] |
| TC-CAT-SUG-006 | Multiple affected | A, X affected | `contactsFor({A,X},1)` | both `AFFECTED`; neighbours of each | Unit | §4 |
| TC-CAT-SUG-007 | Ownership-only data | any | inspect result | no human/user ids, no ranking — only owners and refs | Contract | §4 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-SUG-020 | Depth out of range | S-A | depth -1, 3 | Assumption: `IllegalArgumentException`/`ValidationException`. Gap G19 | Unit | §4 0..2 |
| TC-CAT-SUG-021 | Depth 2 in MVP | MVP build | depth 2 | Gap G19: MVP supports 0–1; record behaviour | Unit | §11 |
| TC-CAT-SUG-022 | Cross-org affected ids | ORG-B id | `contactsFor(ORG-A,{ORG-B id},1)` | empty result; no ORG-B data | Integration | NFR-08 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-SUG-040 | Archived neighbour excluded | A→B, B archived | `contactsFor({A},1)` | no B entry | Integration | AC8 |
| TC-CAT-SUG-041 | Archived affected service | S-D archived | `contactsFor({S-D},1)` | Gap G19: Assumption S-D returned as AFFECTED (it is on the incident) without neighbours | Integration | §3.3 |
| TC-CAT-SUG-042 | Cycle in neighbourhood | A↔B | `contactsFor({A},1)` | B exactly once; relation chosen deterministically (Gap G20: UPSTREAM vs DOWNSTREAM) | Unit | I5 |
| TC-CAT-SUG-043 | Affected service is neighbour of another affected | A→B, both affected | `contactsFor({A,B},1)` | B once with `AFFECTED` (Assumption: AFFECTED wins). Gap G20 | Unit | §4 |
| TC-CAT-SUG-044 | Empty affected set | none | `contactsFor({},1)` | empty list | Unit | §4 |
| TC-CAT-SUG-045 | No external calls | network-blocking profile; validator bean present | `contactsFor`, `find` | succeed; validator and any HTTP client never invoked | Integration | NFR-04 |
| TC-CAT-SUG-046 | Owner-missing service | S-A ownerMissing | `contactsFor({S-A},0)` | returned with retained `owningTeamId` | Integration | §6 |
| TC-CAT-SUG-047 | Large neighbourhood | A with 100 upstream + 300 downstream | `contactsFor({A},1)` | 401 entries, no duplicates | Integration | I6, NFR-05 |

### 2.9 Runbook links (RUN) — FR-PPL-05, FR-ACT-07

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-RUN-001 | Set runbook links | S-A | PUT `/services/{S-A}/runbooks` `[{title,url:https://wiki/a},{title,url:http://wiki/b}]` `If-Match` | 2xx; GET `/runbooks` returns both in order with `id` and `position` 0,1 (or ascending); `RunbookLinksChanged{serviceId, links}`; audit | API | FR-PPL-05, §5 |
| TC-CAT-RUN-002 | Java read API | as above | `ServiceCatalog.runbooks(org,S-A)` | same list and order as REST | Integration | FR-ACT-07 |
| TC-CAT-RUN-003 | Reorder | 3 links | PUT same links reversed | positions reversed; `RunbookLinksChanged` with new order | API | §3.1 position |
| TC-CAT-RUN-004 | Remove all | 3 links | PUT `[]` | no links; event with empty `links` | API | §4 setRunbooks |
| TC-CAT-RUN-005 | Exactly 20 links | S-A | PUT 20 links | 2xx | API | I6 |
| TC-CAT-RUN-006 | Boundary lengths | S-A | title 1 and 200 chars; url exactly 2,048 chars | 2xx | Unit | §3.1 |
| TC-CAT-RUN-007 | Steps [v1] | v1 | link with 0 steps, and with 50 steps each 500 chars | 2xx; steps returned in order by `runbooks()` | Integration | FR-ACT-07 [v1] |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-RUN-020 | `javascript:` URL | S-A | url `javascript:alert(1)` | 422 on the link url; no side effects | API | AC11, NFR-06 |
| TC-CAT-RUN-021 | `ftp:` URL | S-A | `ftp://files/x` | 422 | API | AC11 |
| TC-CAT-RUN-022 | Other schemes | S-A | `data:text/html,...`, `file:///etc/passwd`, `mailto:a@b`, `vbscript:x` | 422 each | Unit | NFR-06 |
| TC-CAT-RUN-023 | Non-absolute URLs | S-A | `/wiki/x`, `wiki.example.com/x`, `//wiki/x`, `https://` (no host) | 422 each | Unit | §3.1 url |
| TC-CAT-RUN-024 | 21st link | S-A | PUT 21 links | 422; existing links unchanged | API | AC11, I6 |
| TC-CAT-RUN-025 | URL too long | S-A | 2,049-char url | 422 | Unit | §3.1 |
| TC-CAT-RUN-026 | Title length | S-A | title `""`, 201 chars, missing | 422 | Unit | §3.1 |
| TC-CAT-RUN-027 | Too many / too long steps [v1] | v1 | 51 steps; one step 501 chars | 422 | Unit | §3.1 [v1] |
| TC-CAT-RUN-028 | Stale If-Match | S-A | PUT runbooks with old version | 409; unchanged | API | I8 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-RUN-040 | Obfuscated script schemes | S-A | `JavaScript:x`, ` javascript:x` (leading space), `java\tscript:x`, `javascript&#58;x`, `%6Aavascript:x` | 422 each (scheme parsed after normalisation, allow-list http/https only) | Unit | NFR-06 |
| TC-CAT-RUN-041 | Upper-case allowed scheme | S-A | `HTTPS://WIKI.EXAMPLE.COM/X` | Assumption: accepted (schemes are case-insensitive per RFC 3986) | Unit | §3.1 |
| TC-CAT-RUN-042 | IDN / unicode host | S-A | `https://wiki.bücher.example/x` | Assumption: accepted and stored as given (or punycode); length check after encoding. Gap G21 | Unit | §3.1 |
| TC-CAT-RUN-043 | Duplicate URLs in one list | S-A | two links same url | Assumption: accepted (no rule) | Unit | §3.1 |
| TC-CAT-RUN-044 | Link id stability on full replace | S-A 2 links | PUT same two links again (with ids) | Gap G22: whether `RunbookLinkId` is preserved; `actions` may reference it | Integration | §3.1 |
| TC-CAT-RUN-045 | Steps sent in MVP | MVP build | link with `steps` | Gap G22: ignored or rejected; record behaviour | API | §11 |
| TC-CAT-RUN-046 | Credentials in URL | S-A | `https://user:pass@wiki/x` | Gap G21: not covered by spec; Assumption accepted but flagged in review | Unit | NFR-06 |
| TC-CAT-RUN-047 | Rendering safety | link title `<b>x</b>` | open ServiceDetailPage | title shown as text; anchor has `rel="noopener noreferrer"` | E2E | NFR-06 |

### 2.10 Alert match rules (AMR) — decision D4

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-AMR-001 | Rule exposed to integrations | S-A rule `service=checkout-api` | `alertMatchRules(org)`; GET `/service-catalog/alert-match-rules` | contains `ServiceAlertMatchRules(S-A, [AlertMatchRule(service, checkout-api)])` | Integration, API | AC22, D4 |
| TC-CAT-AMR-002 | Archived service rules excluded | S-D archived with rules | `alertMatchRules(org)` | no S-D entry | Integration | AC22 |
| TC-CAT-AMR-003 | Rule change event | S-A | PUT changing alertMatchRules only | `ServiceUpdated` with `changedFields` containing `alertMatchRules` | Integration | AC23, D4 |
| TC-CAT-AMR-004 | Same rule on two services | S-A has `service=shared` | add `service=shared` to S-B | 2xx; both returned by `alertMatchRules` | Integration | I9 |
| TC-CAT-AMR-005 | 20 rules | S-A | 20 distinct rules | 2xx | Unit | I6 |
| TC-CAT-AMR-006 | Case-distinct rules | S-A | `service=checkout` and `Service=checkout` and `service=Checkout` | accepted (keys and values compared case-sensitively) | Unit | §3.1, I9 |
| TC-CAT-AMR-007 | Viewer reads rules endpoint | U-VIEW | GET `/service-catalog/alert-match-rules` | 200 | API | §7 |
| TC-CAT-AMR-008 | Boundary lengths | S-A | labelKey 1 and 100 chars; labelValue 1 and 200 chars | 2xx | Unit | §3.1 |
| TC-CAT-AMR-009 | Remove all rules | S-A with rules | PUT `alertMatchRules:[]` | S-A absent from feed or present with empty list (Assumption); `ServiceUpdated` with `alertMatchRules` | Integration | D4 |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-AMR-020 | Duplicate rule on one service | S-A | two rules `service=checkout-api` | 422; no side effects | API | AC22, I9 |
| TC-CAT-AMR-021 | 21st rule | S-A | 21 rules | 422 | API | AC22, I6 |
| TC-CAT-AMR-022 | Lengths out of range | S-A | labelKey `""`/101 chars; labelValue `""`/201 chars | 422 on the rule field | Unit | §3.1 |
| TC-CAT-AMR-023 | Responder edits rules | U-RESP-PAY | see TC-CAT-AUTH-024 | 403 | API | AC5 |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-AMR-040 | Whitespace differences | S-A | rules `service=checkout` and `service=checkout ` | Gap G23: trimming unspecified; Assumption stored exactly, so not duplicates | Unit | I9 |
| TC-CAT-AMR-041 | Unicode labels | S-A | `app=支付` | stored and returned exactly | Unit | §3.1 |
| TC-CAT-AMR-042 | Full org feed size | 1,000 services × 20 rules | `alertMatchRules(org)` | 20,000 rules returned; only ACTIVE services | Integration | NFR-05 |
| TC-CAT-AMR-043 | Restore republishes rules | S-D archived with rules | restore | `ServiceRestored` published; rules back in feed (integrations cache refresh trigger) | Integration | D4, §4 |

### 2.11 On-call reference check (OCR) — decision D3

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-OCR-001 | MVP: no validator bean | no `OnCallReferenceValidator` bean | create with arbitrary onCallRef `PAGERDUTY/DOES-NOT-EXIST` | 201; no warnings; no check performed | Integration | D3, §4 SPI |
| TC-CAT-OCR-002 | VALID [v1] | fake validator → VALID | POST service with onCallRef | 201; `warnings` empty | API | D3 [v1] |
| TC-CAT-OCR-003 | TOOL_NOT_CONNECTED [v1] | fake → TOOL_NOT_CONNECTED | POST | 201; saved; `warnings` has entry for `onCallRef` with validator message | API | D3 [v1] |
| TC-CAT-OCR-004 | UNAVAILABLE [v1] | fake → UNAVAILABLE | POST | 201; warning | API | AC25 [v1] |
| TC-CAT-OCR-005 | Timeout counts as UNAVAILABLE [v1] | fake sleeps 3.5 s | POST | 201 within ~3 s + overhead (< 4 s); warning; service saved | Integration | AC25, §4 3 s, NFR-02 [v1] |
| TC-CAT-OCR-006 | Same check on update [v1] | fake → UNAVAILABLE | PUT `/services/{id}` | 200; warning | API | §7 PUT [v1] |
| TC-CAT-OCR-007 | No onCallRef → no call [v1] | fake with call counter | create without onCallRef | validator invoked 0 times | Unit | D3 [v1] |
| TC-CAT-OCR-008 | Correct arguments [v1] | fake records args | create in ORG-A | `validate(ORG-A, ref)` with the exact ref | Unit | §4 SPI [v1] |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-OCR-020 | NOT_FOUND on create [v1] | fake → NOT_FOUND | POST | 422 with `details` field `onCallRef`; nothing saved; no event | API | AC25 [v1] |
| TC-CAT-OCR-021 | NOT_FOUND on update [v1] | fake → NOT_FOUND | PUT | 422 on `onCallRef`; service unchanged | API | AC25 [v1] |
| TC-CAT-OCR-022 | Validator throws [v1] | fake throws RuntimeException | POST | Assumption: treated as UNAVAILABLE → 201 + warning (catalog must keep working, NFR-02). Gap G24 | Integration | NFR-02 [v1] |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-OCR-040 | Answer just under timeout [v1] | fake answers NOT_FOUND at 2.9 s | POST | 422 (result used) | Integration | §4 [v1] |
| TC-CAT-OCR-041 | Update not touching onCallRef [v1] | fake counter; ref unchanged | PUT changing only tier | Gap G24: whether validator is re-called; if called and NOT_FOUND, an unrelated edit would be blocked | Integration | D3 [v1] |
| TC-CAT-OCR-042 | Import: NOT_FOUND is a warning [v1] | fake → NOT_FOUND | import 2 services with onCall | 200; applied; `ImportResult.warnings` with `index, key, field=onCall, message`; `errors` empty | Integration | AC25, §7.1 [v1] |
| TC-CAT-OCR-043 | Import: UNAVAILABLE/timeout warning [v1] | fake → timeout | import | 200, applied, warnings per item | Integration | AC25 [v1] |
| TC-CAT-OCR-044 | Import of 1,000 refs with slow tool [v1] | fake sleeps 3 s | import valid-1000.yaml with onCall on all | Gap G24: sequential 3 s × 1,000 breaks the 30 s target; record whether checks are parallel/bounded; target remains < 30 s | NFR | NFR-05 [v1] |
| TC-CAT-OCR-045 | MVP broken ref surfaced by people | MVP; bad ref | `people` lookup (contract stub) | catalog returns ref unchanged; warning is `people`'s responsibility | Contract | D3 |

### 2.12 Import (IMP) — FR-ADM-02, §7.1

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-IMP-001 | Import valid YAML | empty org, teams exist | POST `/service-catalog/import?dryRun=false` `application/yaml` valid-small.yaml | 200 `ImportResult{importId, dryRun=false, changes=[CREATE×3], errors=[], counts.created=3}`; services, edges, runbooks, rules, onCall stored; per-service events then exactly one `ServiceCatalogImported` last; `AuditEvent` per created service | API, Integration | FR-ADM-02, §5 |
| TC-CAT-IMP-002 | Import same content as JSON | empty org | `application/json` valid-small.json | identical result to IMP-001 | API | §7 |
| TC-CAT-IMP-003 | Dry run | empty org | `dryRun=true` valid-small.yaml | 200, `dryRun=true`, change list CREATE×3; DB unchanged; no domain events, no `ServiceCatalogImported`, no audit | Integration | AC15 |
| TC-CAT-IMP-004 | Idempotent re-import | IMP-001 done | import same file again (dryRun=false) | all changes `UNCHANGED`; counts.unchanged=3; no events of any kind; no audit; versions unchanged | Integration | AC16 |
| TC-CAT-IMP-005 | Update via import | S-A exists | file with changed `name` for `checkout-api` | change `UPDATE` with `changedFields=[name]`; `ServiceUpdated` | Integration | §7.1 |
| TC-CAT-IMP-006 | Omitted optional fields cleared | S-A has tier, onCall, runbooks, alertMatch, dependsOn | file lists S-A with only key/name/owningTeam | UPDATE; tier, onCallRef, runbooks, rules, deps cleared; `changedFields` lists each | Integration | §7.1 Matching |
| TC-CAT-IMP-007 | owningTeam by name and by TeamId | T-PAY "payments" | one item `owningTeam: payments`, another `owningTeam: <T-PAY uuid>` | both resolve to T-PAY (`Directory.findTeamByName` / `Directory.team`) | Integration | §7.1, §9 |
| TC-CAT-IMP-008 | dependsOn to existing catalog key | S-C `user-db` exists, not in file | item `dependsOn:[user-db]` | edge created to S-C | Integration | §7.1 References |
| TC-CAT-IMP-009 | Forward references | file lists A (depends on B) before B | import | both created with edge A→B (two-pass) | Unit | §7.1 |
| TC-CAT-IMP-010 | Cycle in file | A↔B in file | import | accepted; both edges created | Integration | I5, §7.1 |
| TC-CAT-IMP-011 | Prune archives missing services | S-X active, not in file | `prune=true` | change `ARCHIVE` for S-X; `ServiceArchived`; counts.archived=1 | Integration | AC17 |
| TC-CAT-IMP-012 | Prune false leaves others | S-X active, not in file | `prune=false` | S-X still ACTIVE; not in changes | Integration | AC17 |
| TC-CAT-IMP-013 | Valid 1,000-service file | empty org | valid-1000.yaml | all 1,000 services and edges created in one transaction in < 30 s | Integration, NFR | AC13, NFR-05 |
| TC-CAT-IMP-014 | alertMatch mapping | file `alertMatch: [{label: service, value: checkout-api}]` | import | rule `(service, checkout-api)` stored; full replace of previous rules | Integration | D4, §7.1 |
| TC-CAT-IMP-015 | Mixed change kinds | existing: unchanged U, changed C, missing M; file adds N | `prune=true` | changes U=UNCHANGED, C=UPDATE, N=CREATE, M=ARCHIVE; counts match; `ServiceCatalogImported{created=1,updated=1,archived=1,unchanged=1}` | Integration | §4, §5 |
| TC-CAT-IMP-016 | importId consistency | any non-dry import | compare | `ImportResult.importId` equals `ServiceCatalogImported.importId` | Integration | §5 |
| TC-CAT-IMP-017 | Runbook steps import [v1] | v1 | runbook with `steps` | steps stored in order | Integration | §7.1 [v1] |
| TC-CAT-IMP-018 | Shuffled/commented file is equivalent | IMP-001 done | import valid-reordered.yaml | all `UNCHANGED`, no events | Integration | §7.1 References, AC16 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-IMP-020 | Unknown team | — | bad-unknown-team.yaml (error at index 2) | 422; `errors=[{index:2, key, field:"owningTeam", message}]`; nothing applied; no events | API | AC14 |
| TC-CAT-IMP-021 | Unknown dependsOn key | — | bad-unknown-dep.yaml | 422; error with index, key, field `dependsOn`; nothing applied | API | AC14 |
| TC-CAT-IMP-022 | All errors reported | — | bad-multi-errors.yaml (indexes 0, 4, 7) | 422; three errors each with correct index, key, field; not fail-fast | API | AC14, §7.1 Atomic |
| TC-CAT-IMP-023 | One bad item among 999 good | existing catalog snapshot | 1,000 items, item 500 invalid | 422; DB identical to snapshot; no events; no audit | Integration | AC14, §7.1 Atomic |
| TC-CAT-IMP-024 | Required fields missing | — | items missing `key`, `name`, `owningTeam` | 422 with field per item | Unit | §7.1 |
| TC-CAT-IMP-025 | Field rule violations in file | — | invalid key regex, name 101 chars, `TIER_5`, `javascript:` runbook, 21 runbooks, 101 deps, 21 alert rules, duplicate alertMatch, self-dependency | 422; one error per violation with field | Unit, API | I1–I9, AC11, AC22, AC24 |
| TC-CAT-IMP-026 | Duplicate key within file | — | bad-dup-key.yaml | Assumption: 422 on `key` at the second index. Gap G25 | API | I1 |
| TC-CAT-IMP-027 | Case-duplicate names within file | — | bad-dup-name-case.yaml | 422 on `name` | API | I1 |
| TC-CAT-IMP-028 | Name clash with existing service of other key | S-A "Checkout API" | file item key `checkout-v2`, name "Checkout API", S-A not pruned | 422 (all errors returned, nothing applied). Assumption: reported as error, not 409 | API | I1, §7 |
| TC-CAT-IMP-029 | dependsOn an archived service | S-D archived | `dependsOn:[old-search]` | Assumption: 422 (I4). Gap G26 | API | I4 |
| TC-CAT-IMP-030 | Team of another org | ORG-B team "billing" only exists in ORG-B | `owningTeam: billing` / ORG-B TeamId | 422 on `owningTeam` | API | NFR-08 |
| TC-CAT-IMP-031 | Wrong envelope | — | bad-wrong-kind.yaml (`kind: Foo`, `apiVersion: firebreak/v2`, missing `services`) | Assumption: 422 with field `kind`/`apiVersion`/`services` | API | §7.1 |
| TC-CAT-IMP-032 | Over 1,000 services | — | bad-1001.yaml | 4xx (Assumption 422/413); nothing applied | API | §7.1 Limits, NFR-05 |
| TC-CAT-IMP-033 | Unsupported content type | — | `text/plain` or `application/xml` | Assumption: 415 `ApiError` | API | §7 |
| TC-CAT-IMP-034 | Dry run with errors | — | bad-unknown-team.yaml `dryRun=true` | errors returned with index/key/field; nothing written. Gap G27: status 200 vs 422 | API | §7, AC15 |
| TC-CAT-IMP-035 | Type errors | — | bad-types.yaml (`tier: 1`, `dependsOn: "x"`, `runbooks: {}`) | 422 per field | Unit | §7.1 |
| TC-CAT-IMP-036 | Non-Admin import | U-RESP-PAY / U-VIEW | import | 403 (see AUTH-020/026) | API | AC5 |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-IMP-040 | Empty services list | 10 active services | `services: []` with prune=false and prune=true | prune=false: no changes; prune=true: Gap G28 — would archive all 10; Assumption allowed, dry-run shows 10 ARCHIVE | Integration | §7.1 Prune |
| TC-CAT-IMP-041 | Exactly 1,000 services | — | valid-1000.yaml | accepted | Integration | §7.1 Limits |
| TC-CAT-IMP-042 | Key of archived service in file | S-D archived | item `key: old-search` | Gap G29: restore, update-while-archived or error? ImportChange has no RESTORE kind; record behaviour | Integration | §3.3, §7.1 |
| TC-CAT-IMP-043 | Import overrides manual edit | IMP-001 done; Admin edits S-A name in UI | re-import file | `UPDATE` reverting name; `ServiceUpdated` | Integration | §7.1 Matching |
| TC-CAT-IMP-044 | Key rename in file | S-A `checkout-api` "Checkout API" | file has key `checkout` name "Checkout API", prune=true | Gap G29: new CREATE clashes on name with S-A until S-A archived in the same import; record ordering behaviour (Assumption: archives applied before name check → succeeds) | Integration | I1, §7.1 |
| TC-CAT-IMP-045 | Archived team name | T-OLD "legacy" archived | `owningTeam: legacy` | Assumption: 422 (names unique among non-archived teams). Gap G9 | Integration | §13 |
| TC-CAT-IMP-046 | Team name that looks like a UUID | team named with a UUID string of another team | `owningTeam: <that string>` | Gap G30: resolution order (id vs name) unspecified; record behaviour | Unit | §7.1 |
| TC-CAT-IMP-047 | Concurrent import and manual edit | — | import 1,000 while Admin PUTs S-A | one consistent outcome; no partial import; stale writer gets 409. Assumption | Integration | I8, §7.1 Atomic |
| TC-CAT-IMP-048 | Idempotent with prune | IMP-001 done | same file prune=true | all UNCHANGED; nothing archived; no events | Integration | AC16, AC17 |
| TC-CAT-IMP-049 | dependsOn order differs | IMP-001 done | same file with `dependsOn` reversed | UNCHANGED (set semantics) | Unit | §7.1 |
| TC-CAT-IMP-050 | Runbook order differs | IMP-001 done | runbooks reversed | UPDATE `changedFields=[runbooks]` (order significant) | Unit | §3.1 position |
| TC-CAT-IMP-051 | Duplicate dependsOn entries | — | `dependsOn: [b, b]` | Assumption: one edge (or 422). Gap G25 | Unit | I3 |
| TC-CAT-IMP-052 | Prune archives an upstream of a remaining service | A→B in DB; file lists A with `dependsOn:[b]` but does not list B; prune=true | import | Gap G26: B archived while A's file entry still depends on it; I4 only blocks *new* edges; record behaviour | Integration | I4, AC17 |
| TC-CAT-IMP-053 | Unicode and BOM | — | UTF-8 file with BOM and unicode names | parsed; names exact | Unit | §7.1 |
| TC-CAT-IMP-054 | Audit per change in import | non-dry import 2 CREATE, 1 UPDATE, 1 UNCHANGED | inspect audit | 3 `AuditEvent`s (none for UNCHANGED), actor = importing Admin | Integration | NFR-07 |
| TC-CAT-IMP-055 | Event order | non-dry import | capture events | all per-service events precede the single `ServiceCatalogImported` | Integration | §5 |
| TC-CAT-IMP-056 | Transaction rollback publishes nothing | DB fault injected after 500 inserts | import valid-1000.yaml | 5xx; DB unchanged; no events delivered (after-commit publication) | Integration | §7.1 Atomic, common §3.3 |
| TC-CAT-IMP-057 | Same file in two orgs | ORG-A and ORG-B | import valid-small.yaml into both | independent CREATEs; no cross-org edges | Integration | AC20 |

### 2.13 YAML / payload safety (YAML) — NFR-06

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-YAML-001 | Normal anchors under cap | — | valid-anchors.yaml (few aliases) | parsed and imported | Unit | §7.1 Limits |
| TC-CAT-YAML-002 | File exactly 5 MB | — | edge-5mb-exact.yaml (valid) | accepted | API | §7.1 Limits |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-YAML-020 | Custom / global tags | — | evil-custom-tag.yaml | 4xx before parsing completes; no class instantiated (probe class not loaded, no DNS lookup for `!!java.net.URL`); nothing applied | Unit, API | AC18, NFR-06 |
| TC-CAT-YAML-021 | Alias bomb | — | evil-billion-laughs.yaml | 4xx within 1 s; heap growth < 50 MB | Unit, NFR | AC18 |
| TC-CAT-YAML-022 | Over 5 MB | — | evil-5mb-plus-1.yaml (with and without `Content-Length`, chunked) | 4xx (Assumption 413) before full body is parsed | API | AC18 |
| TC-CAT-YAML-023 | Malformed YAML | — | bad-malformed.yaml | 4xx `ApiError` with line/column; nothing applied | API | §7.1 |
| TC-CAT-YAML-024 | Malformed JSON | — | truncated JSON body | 4xx `ApiError` | API | §7 |
| TC-CAT-YAML-025 | Deep nesting | — | evil-deep-nesting.yaml | 4xx; no `StackOverflowError`; server healthy | Unit | NFR-06 |
| TC-CAT-YAML-026 | Non-UTF-8 input | — | evil-latin1.yaml | 4xx or correct decoding per charset header; never silently corrupted names | API | §7.1 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-YAML-040 | Multi-document stream | — | evil-multidoc.yaml (two `---` docs) | Gap G31: Assumption rejected 4xx | Unit | §7.1 |
| TC-CAT-YAML-041 | Duplicate mapping keys | — | item with `name` twice | Assumption: 422 (no last-wins silently). Gap G31 | Unit | §7.1 |
| TC-CAT-YAML-042 | YAML 1.1 implicit typing | — | `key: no`, `key: on`, `name: 1e3`, `tier: ~` | keys treated as strings or rejected with field error; never coerced to boolean `false`. Gap G31 | Unit | §7.1 |
| TC-CAT-YAML-043 | Unknown fields | — | item with `foo: bar`, `statusPageComponent: web` | Gap G31: ignored or rejected; never stored (see SPC) | Unit | §7.1, AC12 |
| TC-CAT-YAML-044 | Huge single scalar | — | 4.9 MB name string | 422 on `name` (length), no OOM | Unit | NFR-06 |

### 2.14 Export (EXP) — decision J2 [v1]

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-EXP-001 | Export YAML | org with S-A, S-B, S-C, S-D archived | GET `/service-catalog/export?format=yaml` | 200; `apiVersion: firebreak/v1`, `kind: ServiceCatalog`; S-A, S-B, S-C only; `owningTeam` as team name; `dependsOn` as keys | API | J2 [v1] |
| TC-CAT-EXP-002 | Export JSON | same | `format=json` | same schema in JSON | API | J2 [v1] |
| TC-CAT-EXP-003 | Include archived | same | `includeArchived=true` | S-D included. Gap G32: how archived status is represented in the import schema | API | J2 [v1] |
| TC-CAT-EXP-004 | Round trip | populated org | export → import same file | all `UNCHANGED`; no events | Integration | AC26 [v1] |
| TC-CAT-EXP-005 | Viewer may export | U-VIEW | GET export | 200 | API | §7 [v1] |
| TC-CAT-EXP-006 | Runbook steps round trip | v1 steps | export → import | UNCHANGED | Integration | J2, FR-ACT-07 [v1] |
| TC-CAT-EXP-007 | Java API parity | — | `CatalogExport.exportServices(org, YAML, false)` | equals REST body | Integration | §4 [v1] |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-EXP-020 | Unsupported format | — | `format=xml` | 4xx `ApiError` | API | §7 [v1] |
| TC-CAT-EXP-021 | Unauthenticated | — | GET export without auth | 401 | API | app AC |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-EXP-040 | Empty org | — | export | valid document with empty `services` | API | [v1] |
| TC-CAT-EXP-041 | YAML-special characters | name `a: b #c`, `- x`, `'quoted'`, newline | export → import | UNCHANGED (properly quoted) | Integration | AC26 [v1] |
| TC-CAT-EXP-042 | ownerMissing service | owning team archived | export → import | Gap G9/G32: archived team name may not resolve on import → round trip breaks; record behaviour | Integration | §6, AC26 [v1] |
| TC-CAT-EXP-043 | 1,000-service export is re-importable | dense org | export | size ≤ 5 MB and ≤ 1,000 services so import limits hold | NFR | §7.1 Limits [v1] |
| TC-CAT-EXP-044 | Export has no side effects | — | export | no domain events, no audit | Integration | §5 [v1] |
| TC-CAT-EXP-045 | Round trip with includeArchived=true | org with archived | export(includeArchived) → import | Gap G32: archived entries may be restored/updated by import; record | Integration | [v1] |

### 2.15 Team archived in admin (TEAM) — §6

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-TEAM-001 | TeamArchived flags services | T-PAY owns S-A, S-B | deliver `TeamArchived(ORG-A, T-PAY)` | S-A, S-B `ownerMissing=true`; `owningTeamId` still T-PAY; one `ServiceUpdated` per service (Assumption: `changedFields` contains `ownerMissing`); audit per service | Integration | AC19, §6 |
| TC-CAT-TEAM-002 | Other teams untouched | T-PLAT owns S-C | same event | S-C unchanged; no event for S-C | Integration | §6 |
| TC-CAT-TEAM-003 | UI badge | after TEAM-001 | open CatalogPage and ServiceDetailPage of S-A | "Owner missing" badge visible on both | E2E | AC19, §8 |
| TC-CAT-TEAM-004 | Flag visible via API | after TEAM-001 | GET `/services/{S-A}` | `ownerMissing: true` | API | §3.1 |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-TEAM-020 | Event for another org | ORG-B team T-B; ORG-A services | `TeamArchived(ORG-B, T-B)` | no ORG-A service changes | Integration | NFR-08 |
| TC-CAT-TEAM-021 | Unknown team | — | `TeamArchived(ORG-A, random)` | no changes, no events, no error | Integration | §6 |
| TC-CAT-TEAM-022 | Only admin events consumed | — | ArchUnit/Modulith check of catalog listeners | catalog has listeners only for `admin` events | Contract | §6, common §3.2 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-TEAM-040 | Redelivery of same event | TEAM-001 done | deliver the same `TeamArchived` (same `eventId`) again | services unchanged; Assumption: no second `ServiceUpdated`/audit (idempotent on `ownerMissing` already true) | Integration | common §3.3 eventId |
| TC-CAT-TEAM-041 | Team owns archived services | S-D (archived) owned by T-PAY | `TeamArchived(T-PAY)` | Gap G9: Assumption flag set on archived services too, without events | Integration | §6 |
| TC-CAT-TEAM-042 | Team with zero services | T-PLAT owns nothing | `TeamArchived(T-PLAT)` | no events | Integration | §6 |
| TC-CAT-TEAM-043 | Team with 1,000 services | — | `TeamArchived` | all 1,000 flagged; 1,000 `ServiceUpdated` | Integration, NFR | NFR-05 |
| TC-CAT-TEAM-044 | Listener failure and retry | DB fault on first attempt | deliver event | publication stays incomplete in Spring Modulith registry; on retry all services flagged; no partial state (transactional) | Integration | common §3.3 |
| TC-CAT-TEAM-045 | Actor of system-driven change | — | inspect `ServiceUpdated.actor` / audit actor | Gap G33: system actor representation unspecified; must be non-null | Contract | §5, NFR-07 |
| TC-CAT-TEAM-046 | Update in flight during event | Admin PUT S-A at version v while event processed | both | one of them 409 or applied in sequence; `ownerMissing` not lost | Integration | I8 |

### 2.16 Tenant isolation (ORG) — NFR-08

#### 2.16.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-ORG-001 | All reads scoped | ORG-A and ORG-B with identical keys/names, deps, rules | call `find`, `findByKey`, `findAll`, `search`, `findByOwningTeam`, `runbooks`, `isActive`, `alertMatchRules`, `graph`, `contactsFor`, `exportServices` for ORG-A | only ORG-A data in every result | Integration | AC20 |
| TC-CAT-ORG-002 | Same key resolves per org | both orgs `checkout-api` | ORG-A user GET `by-key/checkout-api` | ORG-A's service id | API | AC20 |
| TC-CAT-ORG-003 | Events carry correct orgId | writes in both orgs | capture events | every event's `orgId` equals the writer's org | Contract | §5 |

#### 2.16.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-ORG-020 | Cross-org GET by id | ORG-B id | ORG-A user GET `/services/{id}`, `/runbooks`, `/dependency-graph` | 404 each (not 403) | API | NFR-08 |
| TC-CAT-ORG-021 | Cross-org import reference | `payments-gateway` only in ORG-B | ORG-A import `dependsOn:[payments-gateway]` | 422 unknown key | API | NFR-08 |
| TC-CAT-ORG-022 | Org from request ignored | ORG-A user | send `orgId=ORG-B` in body/query/header | ignored; org from `RequestContext` | API | common RequestContext |

#### 2.16.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-ORG-040 | Prune never crosses orgs | ORG-B active services | ORG-A import `prune=true` with empty-ish file | ORG-B unchanged | Integration | AC20 |
| TC-CAT-ORG-041 | Identical alert rules in two orgs | both have `service=checkout-api` | `alertMatchRules(ORG-A)` | only ORG-A service | Integration | AC20, D4 |
| TC-CAT-ORG-042 | Search leak | ORG-B-only name "Ledger" | ORG-A `?q=ledger` | empty | API | AC20 |
| TC-CAT-ORG-043 | Name uniqueness is per org | ORG-B "Checkout API" | ORG-A restore/rename to "Checkout API" with no ORG-A clash | allowed | API | AC3 |

### 2.17 Audit (AUD) — NFR-07

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-AUD-001 | Create audited | — | create S-A | `AuditEvent{orgId, actor, entityType:"Service", entityId:S-A, action:CREATED, before:null, after:JSON, occurredAt}` | Integration | NFR-07 |
| TC-CAT-AUD-002 | Update audited with before/after | — | update name | action UPDATED; `before.name` old, `after.name` new | Integration | NFR-07 |
| TC-CAT-AUD-003 | Archive/restore audited | — | archive then restore | one audit each; Gap G34: action value (common enum is CREATED/UPDATED/DELETED; Assumption UPDATED with status change) | Integration | NFR-07 |
| TC-CAT-AUD-004 | Dependency change audited | — | PUT dependencies | audit with before/after dependency sets | Integration | NFR-07 |
| TC-CAT-AUD-005 | Runbook change audited | — | PUT runbooks | audit with before/after links | Integration | NFR-07 |
| TC-CAT-AUD-006 | Alert rule change audited | — | change rules | audit with before/after rules | Integration | NFR-07, D4 |
| TC-CAT-AUD-007 | No audit on failure | — | 403, 404, 409, 422 cases | no `AuditEvent` | Integration | NFR-07 |
| TC-CAT-AUD-008 | Import audit granularity | — | see TC-CAT-IMP-054; dry run | one per changed service; none for UNCHANGED; none for dry run | Integration | NFR-07, §10 |
| TC-CAT-AUD-009 | Audit never DELETED | full lifecycle | scan audit events | no `action=DELETED` for Service (no hard delete) | Integration | §3.3, NFR-11 |

### 2.18 Status-page component exclusion (SPC) — I7, AC12

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-SPC-001 | API records have no component field | — | reflection over `ServiceView`, `ServiceSummary`, `ServiceDraft`, `GraphNode`, `ServiceContact`, `ServiceSpec` | no field named like `component`/`statusPage*` | Unit | AC12, I7 |
| TC-CAT-SPC-002 | Events have no component field | — | reflection over all `catalog.api.events` records | none | Contract | AC12 |
| TC-CAT-SPC-003 | REST responses have no component field | — | JSON schema of every GET response | none | API | AC12 |
| TC-CAT-SPC-004 | Import/export schema has no component field | — | import with `statusPageComponent`; export output | not stored; export never contains it | Integration | AC12, §7.1 |
| TC-CAT-SPC-005 | Lookup used by statuspage | S-A active, S-D archived | `ServiceCatalog.find` / `isActive` as statuspage would call to link components | S-A found active; S-D found inactive; ORG-B id not found | Contract | FR-COM-04, §1 |

### 2.19 Architecture and module contracts (ARCH)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-ARCH-001 | Allowed dependencies only | — | `ModuleStructureTest` / ArchUnit | catalog depends only on `common` and `admin.api`; no dependency on `integrations` or others | Contract | §9, common §3.2 |
| TC-CAT-ARCH-002 | Event package and interfaces | — | ArchUnit | all events in `com.firebreak.catalog.api.events`, implement `DomainEvent`, none implement `IncidentEvent` | Contract | §5 |
| TC-CAT-ARCH-003 | SPI location | — | ArchUnit | `OnCallReferenceValidator` in `com.firebreak.catalog.api.spi`; implemented outside catalog | Contract | §4 |
| TC-CAT-ARCH-004 | Not pushed to browsers | — | inspect push markers | no catalog event marked for real-time push | Contract | §5, common §3.6 |
| TC-CAT-ARCH-005 | Explicit OrgId on every API method | — | reflection over `ServiceCatalog`, `DependencyGraphQuery`, `ResponderSuggestions`, `CatalogAdmin`, `CatalogImport`, `CatalogExport` | first parameter is `OrgId`; writes take `Actor` | Unit | §4 |
| TC-CAT-ARCH-006 | Async listener use without request | — | call `ServiceCatalog.find(org,id)` from an `@ApplicationModuleListener` thread (no `RequestContext`) | works | Integration | §4 |

### 2.20 Frontend (UI) — §8

#### 2.20.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-UI-001 | Catalog list | 120 services | open CatalogPage; search; filter team, tier, archived; page | results match API; archived only when filter on; "Owner missing" badge where set | E2E | §8, FR-ADM-02 |
| TC-CAT-UI-002 | Service detail | S-A | open `/catalog/services/{S-A}` | owner, tier, on-call/escalation ref, runbooks, alert match rules, direct upstream and downstream lists | E2E | §8, FR-PPL-05 |
| TC-CAT-UI-003 | Create/edit form (Admin) | U-ADMIN | ServiceForm: team picker from admin API, save | service created; list shows it | E2E | §8 |
| TC-CAT-UI-004 | Alert match rules editor | U-ADMIN | add/remove `label = value` rows; save | persisted; duplicate row shows 422 message | E2E | §8, D4 |
| TC-CAT-UI-005 | Dependency editor | U-RESP-PAY on S-A | search-and-add S-C; save | saved; archived services and S-A itself not offered | E2E | §8, B5 |
| TC-CAT-UI-006 | Runbook editor | U-RESP-PAY | add, reorder, remove; save | order persisted | E2E | §8, B5 |
| TC-CAT-UI-007 | Import dialog | U-ADMIN | paste valid-small.yaml → dry-run diff → Apply | diff table shows CREATE/UPDATE/ARCHIVE/UNCHANGED; Apply imports | E2E | §8, FR-ADM-02 |
| TC-CAT-UI-008 | Import errors shown | U-ADMIN | upload bad-multi-errors.yaml | errors table with index, key, field; Apply disabled | E2E | §8, AC14 |
| TC-CAT-UI-009 | ServicePicker | other feature uses picker | search | archived services not listed | E2E | §8, §3.3 |
| TC-CAT-UI-010 | Steps editor [v1] | v1 | edit runbook steps | saved and shown | E2E | §8 [v1] |
| TC-CAT-UI-011 | Export button [v1] | v1 | download YAML and JSON | files match API export | E2E | §8, J2 [v1] |
| TC-CAT-UI-012 | Dependency graph view [v1] | v1 | open graph view | graph rendered and list alternative available | E2E | §8, FR-CTX-05 [v1] |
| TC-CAT-UI-013 | On-call warnings shown [v1] | fake → UNAVAILABLE | save form | saved; warning shown | E2E | §8, D3 [v1] |
| TC-CAT-UI-014 | Import warnings shown [v1] | fake → NOT_FOUND | import dry run | warnings listed, Apply enabled | E2E | §8, D3 [v1] |

#### 2.20.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-UI-020 | Viewer sees no write controls | U-VIEW | open list and detail | no create, edit, archive, import, dependency or runbook editors | E2E | §8, AC5 |
| TC-CAT-UI-021 | Owning-team Responder sees only link editors | U-RESP-PAY on S-A | open detail | only dependency and runbook editors; no edit/archive/rules/import | E2E | §8, B5 |
| TC-CAT-UI-022 | Other Responder sees no editors | U-RESP-PLAT on S-A | open detail | no write controls | E2E | §8, B5 |
| TC-CAT-UI-023 | Hidden control bypass | U-VIEW | call API directly from browser session | 403 (API enforces) | E2E | §8 |
| TC-CAT-UI-024 | Server validation surfaced | U-ADMIN | runbook url `javascript:x` | field-level error from 422 `ApiError`; nothing saved | E2E | AC11 |

#### 2.20.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CAT-UI-040 | Stale edit conflict | two Admin tabs | save in tab 1 then tab 2 | tab 2 shows conflict (409) message; Assumption: offers reload. Gap G10 | E2E | I8 |
| TC-CAT-UI-041 | Mobile width | 375×812 | list, detail, editors, import dialog | usable, no horizontal scroll | E2E | NFR-09 |
| TC-CAT-UI-042 | Accessibility | — | axe-core on all catalog pages | 0 WCAG 2.1 AA violations; keyboard-only reorder of runbooks possible | E2E | NFR-10 |
| TC-CAT-UI-043 | No status-page app code | — | static check of `apps/status-page/` | no catalog feature imports | Unit | §8 |
| TC-CAT-UI-044 | Shared ids | — | type check | `ServiceId`, `TeamId` imported from `@firebreak/shared` | Unit | §8 |

---

## 3. Event contract tests

### 3.1 Published

Common checks for every event below (TC-CAT-EVT-001): implements `DomainEvent`; non-null unique `eventId` (UUID); `orgId`; `actor`; `occurredAt` from injected `Clock`; not an `IncidentEvent`; delivered only after commit (rolled-back transaction → no event); field names exactly as §5.

| ID | Event | Trigger | Expected payload / assertions | Negative / edge | Ref |
|----|-------|---------|-------------------------------|-----------------|-----|
| TC-CAT-EVT-001 | (all) | any write | common checks above | rolled-back write publishes nothing | §5, common §3.3 |
| TC-CAT-EVT-002 | `ServiceCreated` | create; import CREATE | `serviceId, key, name, owningTeamId, tier` | not published on 4xx; not on dry run | §5, AC1 |
| TC-CAT-EVT-003 | `ServiceUpdated` | update; import UPDATE; `TeamArchived` reaction; rule change | `serviceId, name, owningTeamId, tier, onCallRef, changedFields`; `changedFields` exact (e.g. `[alertMatchRules]`) | not published when nothing changed (Assumption); not for `key` | §5, AC23 |
| TC-CAT-EVT-004 | `ServiceArchived` | archive; import prune | `serviceId` | not on failed restore/archive; once per archive | §5, AC17 |
| TC-CAT-EVT-005 | `ServiceRestored` | restore | `serviceId` | not on 409 name clash | §5 |
| TC-CAT-EVT-006 | `ServiceDependenciesChanged` | setDependencies; import changing deps | `serviceId, added, removed` exact set diff | empty diff → none (Assumption) | §5 |
| TC-CAT-EVT-007 | `RunbookLinksChanged` | setRunbooks; import changing runbooks | `serviceId, links: List<RunbookLinkView>` in display order | — | §5, FR-ACT-07 |
| TC-CAT-EVT-008 | `ServiceCatalogImported` | non-dry import with ≥1 change | `importId, created, updated, archived, unchanged` equal to `ImportResult.counts`; published once, last | not on dry run; not on all-UNCHANGED re-import (AC16 "no events"); not on 422 | §5, AC15, AC16 |
| TC-CAT-EVT-009 | `AuditEvent` | every change | `entityType=Service`, before/after JSON | one per changed service in import | §5, NFR-07 |
| TC-CAT-EVT-010 | Schema snapshot | build | serialized form of each event matches committed snapshot; consumers (incident, people, comms, reporting, statuspage, integrations, context, actions, admin) compile against it | breaking change fails build | common §3.8 |
| TC-CAT-EVT-011 | Integrations cache trigger | rule change, archive, restore | `ServiceUpdated`/`ServiceArchived`/`ServiceRestored` emitted so integrations refreshes `alertMatchRules` | archive of service without rules still emits `ServiceArchived` | §4, D4 |
| TC-CAT-EVT-012 | Reporting snapshot data | owning team change | `ServiceUpdated.owningTeamId` = new team, `changedFields` contains `owningTeamId` (reporting snapshots at incident time) | — | H3 |
| TC-CAT-EVT-013 | Redelivery tolerance | consumer receives event twice | same `eventId` both times so consumers can de-duplicate | — | common §3.3 |

### 3.2 Consumed

| ID | Event | Producer | Assertions | Ref |
|----|-------|----------|------------|-----|
| TC-CAT-EVT-020 | `TeamArchived(orgId, teamId)` | admin | reaction per TC-CAT-TEAM-001..046; listener is `@ApplicationModuleListener` (async, after commit, transactional) | §6 |
| TC-CAT-EVT-021 | Duplicate delivery | admin | idempotent (TC-CAT-TEAM-040) | common §3.3 |
| TC-CAT-EVT-022 | No org-deletion event | — | catalog has no listener for any org-deletion event; data never hard-deleted | §6, A5 |

### 3.3 SPI contract

| ID | SPI | Assertions | Ref |
|----|-----|------------|-----|
| TC-CAT-EVT-030 | `OnCallReferenceValidator` [v1] | called with `(OrgId, OnCallReference)`; 3 s timeout enforced by catalog; result mapping VALID→ok, NOT_FOUND→422 (save) / warning (import), TOOL_NOT_CONNECTED/UNAVAILABLE/timeout→warning; absent bean → skipped | §4, D3 |

---

## 4. Non-functional tests

Data set: one org with 1,000 active services, 10,000 edges (incl. cycles), 20,000 alert rules, plus 50 archived services; second org of equal size for isolation. Warm JVM, PostgreSQL in the reference environment.

| ID | NFR | Scenario | Measurable pass criterion | Ref |
|----|-----|----------|---------------------------|-----|
| TC-CAT-NFR-001 | Scalability / latency | GET `/services` with `q`, `teamId`, `tier` filters, 20 concurrent users, 10 min | p95 < 300 ms | NFR-05, §10, AC21 |
| TC-CAT-NFR-002 | Graph latency [v1] | `graph(random focus, BOTH, 3)` 1,000 calls | p95 < 200 ms | NFR-05, §10, AC21 |
| TC-CAT-NFR-003 | Suggestions latency | `contactsFor(1–5 affected, 1)` 1,000 calls | p95 < 100 ms | NFR-05, NFR-04, AC21 |
| TC-CAT-NFR-004 | Import throughput | valid-1000.yaml (~10,000 edges), non-dry | total < 30 s, single transaction | NFR-05, AC13, AC21 |
| TC-CAT-NFR-005 | No external calls on paging path | network-blocking profile | `find`, `contactsFor` succeed with 0 outbound connections | NFR-04 |
| TC-CAT-NFR-006 | Degraded mode | integrations down / validator always times out [v1] | all catalog reads/writes succeed; saves add ≤ 3 s + 200 ms | NFR-02, D3 |
| TC-CAT-NFR-007 | YAML bomb resource bound | evil-billion-laughs.yaml, evil-deep-nesting.yaml, 10 parallel | each rejected < 1 s; heap delta < 50 MB; app stays healthy | NFR-06, AC18 |
| TC-CAT-NFR-008 | Max request size | 5 MB valid file import | completes < 30 s; peak heap < 512 MB extra | NFR-05, NFR-06 |
| TC-CAT-NFR-009 | Incident page reads | `findAll` of 20 ids + `runbooks` | p95 < 50 ms (Assumption: budget derived from 2 s page load; spec gives no number — Gap G35) | NFR-03 |
| TC-CAT-NFR-010 | Dense-graph safety [v1] | depth 5 BOTH on node in 10,000-edge graph with many cycles | terminates; p95 < 500 ms (Assumption); memory bounded | I5 |
| TC-CAT-NFR-011 | Alert rules feed | `alertMatchRules(org)` with 20,000 rules | Assumption: p95 < 300 ms. Gap G35 | D4 |
| TC-CAT-NFR-012 | Isolation under load | NFR-001 run with both orgs | 0 cross-org records in any response | NFR-08, AC20 |
| TC-CAT-NFR-013 | Accessibility | axe-core + manual screen-reader pass | 0 AA violations; graph list alternative | NFR-10 |
| TC-CAT-NFR-014 | Security scan | OWASP ZAP on catalog endpoints | no high findings (XSS via name/title/url, injection via q) | NFR-06 |
| TC-CAT-NFR-015 | Retention | archive 100 services; run any cleanup jobs | all rows remain; ids resolvable | NFR-11 |

---

## 5. Acceptance criteria traceability

| AC | Summary | Test IDs |
|----|---------|----------|
| 1 | Admin creates; appears in list; `ServiceCreated` + `AuditEvent` | TC-CAT-SVC-001, TC-CAT-AUD-001, TC-CAT-EVT-002 |
| 2 | Missing / other-org / unknown team → 422 | TC-CAT-SVC-020, -021, -022, TC-CAT-UPD-026 |
| 3 | Duplicate key or name (case-insensitive) → 409; other org OK | TC-CAT-SVC-023, -024, -025, -009, TC-CAT-ORG-043 |
| 4 | Key change via update has no effect | TC-CAT-UPD-002 |
| 5 | Viewer / other Responder / owning-team Responder permissions | TC-CAT-AUTH-002, -003, -020, -021, -022, -023, -024, -025, -026, TC-CAT-READ-012, TC-CAT-UI-020..022 |
| 6 | Stale If-Match → 409, nothing changes | TC-CAT-UPD-020, TC-CAT-DEP-025, TC-CAT-RUN-028 |
| 7 | Self-dependency 422; A↔B allowed; graph depth 5 terminates once each | TC-CAT-DEP-020, -004, TC-CAT-GRAPH-040 |
| 8 | Dependency to archived → 422; archived removed from graph and contacts, still found | TC-CAT-DEP-021, TC-CAT-GRAPH-043, TC-CAT-SUG-040, TC-CAT-LIFE-002, TC-CAT-READ-011 |
| 9 | Upstream/downstream depth 1 exact | TC-CAT-GRAPH-001, -002 |
| 10 | `contactsFor` depth 1 with relations, team, ref; empty ref | TC-CAT-SUG-001, -002 |
| 11 | `javascript:`/`ftp:` → 422; 21st link → 422 | TC-CAT-RUN-020, -021, -024, -040 |
| 12 | No status-page component field anywhere | TC-CAT-SPC-001..004, TC-CAT-SVC-049, TC-CAT-YAML-043, TC-CAT-EXP-001 |
| 13 | 1,000-service import < 30 s, one transaction | TC-CAT-IMP-013, TC-CAT-NFR-004 |
| 14 | One bad item → nothing applied, index/key/field of every error | TC-CAT-IMP-020, -021, -022, -023, TC-CAT-UI-008 |
| 15 | Dry run writes nothing, no events | TC-CAT-IMP-003, TC-CAT-EVT-008 |
| 16 | Re-import → all UNCHANGED, no events | TC-CAT-IMP-004, -018, -048 |
| 17 | prune true archives / false leaves | TC-CAT-IMP-011, -012 |
| 18 | Custom tag / alias bomb / > 5 MB → 4xx before parsing completes | TC-CAT-YAML-020, -021, -022, TC-CAT-NFR-007 |
| 19 | `TeamArchived` → `ownerMissing` + UI badge | TC-CAT-TEAM-001, -003, -004 |
| 20 | No cross-org data (shared names/keys) | TC-CAT-ORG-001, -002, -020, -040, -041, -042, TC-CAT-NFR-012 |
| 21 | Performance targets with 1,000 services / 10,000 edges | TC-CAT-NFR-001, -002, -003, -004 |
| 22 | Rules in feed; archived excluded; duplicate → 422; 21st → 422 | TC-CAT-AMR-001, -002, -020, -021 |
| 23 | Rule change → `ServiceUpdated` with `alertMatchRules` | TC-CAT-AMR-003, TC-CAT-EVT-003 |
| 24 | Tier outside TIER_1..TIER_4 → 422 | TC-CAT-SVC-026, TC-CAT-SVC-003 |
| 25 | [v1] NOT_FOUND → 422; UNAVAILABLE/timeout → warning; import warnings only | TC-CAT-OCR-020, -004, -005, -042, -043 |
| 26 | [v1] Export → import round trip UNCHANGED, no events | TC-CAT-EXP-004, -041 |

**Coverage: 26 / 26 acceptance criteria mapped; none uncovered.**

---

## 6. Requirement traceability

| Requirement / decision | Catalog part | Test IDs |
|------------------------|--------------|----------|
| FR-PPL-05 | Owning team, escalation path, runbooks, dependencies; suggestion data | SVC-001/002, UPD-004, DEP-*, RUN-*, SUG-*, UI-002 |
| FR-ADM-02 | Manual entry + API/YAML import | SVC-*, UPD-*, IMP-*, YAML-*, UI-003/007 |
| FR-COM-04 | Service lookup for statuspage | SPC-005, READ-010 |
| FR-PPL-03 | On-call reference with owning-team fallback | SUG-002, READ-009 |
| FR-PPL-04 / FR-DEC-04 | Escalation reference | SVC-006, SUG-004 |
| FR-CTX-05 [v1] | Graph query API | GRAPH-*, UI-012, NFR-002 |
| FR-ACT-07 | Runbook links (MVP), steps (v1) | RUN-001/002/007/027, IMP-017, EXP-006 |
| §8 Service entity | name, owning team, tier, dependencies, runbooks, on-call ref (component held by statuspage) | SVC-002, SPC-* |
| NFR-02 | Works when integrations down | OCR-005/022, NFR-006 |
| NFR-03 | Fast reads for incident page | NFR-009 |
| NFR-04 | No external calls on paging path | SUG-045, NFR-005 |
| NFR-05 | 1,000 services, 10,000 edges | READ-040, DEP-043, GRAPH-047, IMP-013/041, NFR-001..004 |
| NFR-06 | http(s) only, safe YAML, length limits | RUN-020..025/040, YAML-*, SVC-048, NFR-007/014 |
| NFR-07 | Audit of all changes | AUD-*, IMP-054, EVT-009 |
| NFR-08 | Org scoping | ORG-*, UPD-025, DEP-023, NFR-012 |
| NFR-09 / NFR-10 | Mobile, WCAG 2.1 AA | UI-041/042, NFR-013 |
| NFR-11 | No hard delete | LIFE-005, AUD-009, NFR-015 |
| B5 | Admin vs owning-team Responder | AUTH-*, UI-020..022 |
| D2 | Supported on-call tools only | SVC-005, SVC-031 |
| D3 | On-call reference check (MVP none, v1 SPI) | OCR-*, EVT-030, UI-013/014 |
| D4 | Alert match rules | AMR-*, AUTH-024, EVT-011 |
| H3 | Reporting snapshots owning team at incident time (catalog provides current state + events) | UPD-004, EVT-012 |
| J1 | Fixed tiers | SVC-003, SVC-026 |
| J2 [v1] | Export / round trip | EXP-*, UI-011 |
| A5 | No org-deletion event | EVT-022 |

(IDs abbreviated without the `TC-CAT-` prefix.)

---

## 7. Gaps, ambiguities and assumptions

| # | Gap / ambiguity | Affected tests | Proposed resolution |
|---|-----------------|----------------|---------------------|
| G1 | Common spec does not define the exception → HTTP mapping for `ValidationException`; catalog says 422, incident spec uses 400. | all 422 tests | Fix 422 in common/app spec. |
| G2 | `ApiError.code` values for catalog errors are not listed (e.g. `SERVICE_KEY_TAKEN`, `NAME_TAKEN`). | SVC-023..025, LIFE-020 | Define codes so the UI can map them. |
| G3 | Status code for PUT dependencies / runbooks success (200 vs 204) and response body not stated. | DEP-001, RUN-001 | State it in §7. |
| G4 | Status for oversize body / >1,000 services (413 vs 422) and for wrong content type (415) not stated; AC18 only says 4xx. | YAML-022, IMP-032/033 | Specify. |
| G5 | Whether `key` is required on create or can be generated. | SVC-030 | State required. |
| G6 | Unknown JSON/YAML fields (incl. `statusPageComponent`) ignored or rejected. | SVC-049, YAML-043, SPC-004 | Prefer reject in import (strict schema), ignore in REST. |
| G7 | Name normalisation: trimming and Unicode case folding for "case-insensitive" uniqueness. | SVC-040/041 | Trim; compare with Locale.ROOT lower-case or ICU case folding. |
| G8 | Name uniqueness scope (ACTIVE only vs all) is implied by §3.3 but not stated in I1. | SVC-044, LIFE-042 | State "unique among ACTIVE services; key unique among all". |
| G9 | `ownerMissing` lifecycle: cleared on reassignment? may an Admin save a service whose team is archived? does restore/create accept an archived team? are archived services flagged? how does import/export treat archived team names? does `Directory.teamsOf` include archived teams for B5? | SVC-046, UPD-043/044, LIFE-044, TEAM-041, IMP-045, EXP-042, AUTH-044 | Define in §6. |
| G10 | Missing/invalid `If-Match` handling (428 vs 400) and ETag quoting. | UPD-021/045, UI-040 | Specify. |
| G11 | No-op writes (identical update, same dependency set): event/audit/version bump? | UPD-041, DEP-042 | No event, no audit, no version bump. |
| G12 | Writes to an ARCHIVED service (update, setDependencies, setRunbooks) not specified. | UPD-042, DEP-045, AUTH-043 | Decide allow vs 409. |
| G13 | Whether `setDependencies`, `setRunbooks` and `archive`/`restore` bump the shared `version`. | UPD-046, LIFE-045 | Specify one version per aggregate. |
| G14 | Search: fields matched by `q`, sort order, `size>200` reject vs clamp. | READ-002/022/046 | Specify. |
| G15 | Can an owning-team Responder add edges to services owned by other teams? (Assumed yes.) | AUTH-042 | Confirm in B5. |
| G16 | Archive of already-archived / restore of already-active service. | LIFE-040/041 | Idempotent 204, no event. |
| G17 | Does POST `/services` with `dependsOn`/`runbooks` also publish `ServiceDependenciesChanged` / `RunbookLinksChanged`, and does import publish them per service? | DEP-006, IMP-001 | Specify which events `context`/`actions` should rely on. |
| G18 | I4 "new edges" vs keeping an existing edge to a now-archived service in a full-replace PUT. | DEP-040 | Allow kept edges. |
| G19 | Out-of-range `depth` / `dependencyDepth` (reject vs clamp), MVP behaviour for depth > 1, archived focus, and meaning of `truncated`. | GRAPH-020/023/045/046, SUG-020/021/041 | Specify. |
| G20 | `relation` for a service that is both upstream and downstream (cycle) or both affected and neighbour. | SUG-042/043 | AFFECTED > UPSTREAM > DOWNSTREAM precedence. |
| G21 | URL validation detail: IDN hosts, embedded credentials, length measured before/after encoding. | RUN-042/046 | Specify. |
| G22 | `RunbookLinkId` stability across full replace (actions may reference it); MVP handling of `steps`. | RUN-044/045 | Keep ids when matched; reject steps in MVP. |
| G23 | Trimming of alert label keys/values. | AMR-040 | Store exactly; document. |
| G24 | v1 validator: exception handling, re-check on updates that do not change `onCallRef`, and parallelism for imports (1,000 × 3 s timeout vs 30 s target). | OCR-022/041/044 | Treat exceptions as UNAVAILABLE; check only changed refs; bounded parallel checks. |
| G25 | Duplicate keys or duplicate `dependsOn` entries inside one import file. | IMP-026/051 | 422 for duplicate keys; de-duplicate deps. |
| G26 | Import `dependsOn` pointing to an archived service, or to a service the same import prunes. | IMP-029/052 | 422 in both cases. |
| G27 | Dry run with errors: 200 with errors or 422? | IMP-034 | 200 with `errors` for dry run (preview). |
| G28 | `prune=true` with empty/near-empty file archives everything — no safeguard. | IMP-040 | Require confirmation or max-prune ratio. |
| G29 | Import of a key that belongs to an ARCHIVED service (no RESTORE change kind) and key renames combined with prune (ordering of name checks). | IMP-042/044 | Add RESTORE kind or error; apply archives before name checks. |
| G30 | `owningTeam` resolution order when a value is both a UUID string and a team name. | IMP-046 | Try TeamId first, then name. |
| G31 | YAML details: multi-document streams, duplicate mapping keys, YAML 1.1 implicit typing, exact alias cap. | YAML-040..043 | Single document, YAML 1.2 core schema, reject duplicates, cap value (e.g. 50). |
| G32 | Export of archived services (`includeArchived=true`): how status is represented and what re-import does. | EXP-003/045 | Add `status` field to the schema. |
| G33 | Actor for system-triggered changes (`TeamArchived` reaction). | TEAM-045 | Define a system `Actor`. |
| G34 | `AuditEvent.action` value for archive/restore (enum has only CREATED/UPDATED/DELETED). | AUD-003 | UPDATED with status in before/after. |
| G35 | No numeric targets for incident-page reads (NFR-03) or the `alertMatchRules` feed. | NFR-009/011 | Add targets to §10. |
| G36 | Idempotency of `TeamArchived` redelivery not stated (common §3.3 gives `eventId` for de-dup). | TEAM-040 | Idempotent by state; no duplicate events. |
| G37 | No rule on how `ImportError.index` is counted (0- or 1-based). | IMP-020..022 | 0-based, matching array index. |

**Assumptions used in this plan** are marked "Assumption:" in the tables; each links to a gap above.
