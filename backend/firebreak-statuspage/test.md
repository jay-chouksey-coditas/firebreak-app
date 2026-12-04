# firebreak-statuspage — Test Plan

**Module:** `firebreak-statuspage` (`com.firebreak.statuspage`) + public static app `frontend/apps/status-page/` + authoring UI `frontend/apps/web/src/features/statuspage/`
**Source:** specs.md (module), requirement.md v0.3, firebreak-common/specs.md, docs/open-questions.md
**Status:** Draft
**Date:** 2026-12-03

---

## 1. Scope and approach

### 1.1 Under test

- Domain: `StatusPage`, `Component`, `PublicIncident`, `PublicUpdate`, `StatusPageSubscriber`, `SuppressionEntry`, `ScheduledMaintenance` [v1] and their invariants (spec §3.1).
- State machines: `ComponentState` (§3.2), `PublicUpdateState` (§3.3), subscriber states (§3.4), `MaintenanceState` [v1] (§3.5); overall page status aggregation (§3.1).
- Suggested component state computed on read (§3.2, FR-COM-04a).
- Java `api` services (§4.1): `StatusPageService`, `ComponentService`, `ComponentSuggestionQuery`, `PublicUpdateService`, `PublicUpdateBulkQuery` [v1], `PublicIncidentQuery`, `MaintenanceService` [v1], `SubscriberDeliveryFeedback`; internal `SubscriberService`, `SnapshotPublisher`, `SnapshotBuilder`.
- SPI usage (§4.2) against fakes: `StaticSiteStore`, `SiteHosting`, `StatusEmailSender`, `StatusSmsSender` [v1], `StatusWebhookSender` [v1], `SignupQueue` [v1].
- Static publishing pipeline (§4.3) and files/caching per site.
- Events published (§5) and consumed (§6); REST API authenticated (§7.1) and public (§7.2).
- Public app routes/behaviour (§8.2), authoring UI (§8.1), accessibility (§8.3), NFRs (§10), plan gating (§11, requirement §11.1).

### 1.2 Out of scope

- Internal status updates, templates content, cadence reminders, approval rule evaluation (self-approval, approver lists), stakeholder subscriptions — owned by `comms`; only the statuspage side of the contract is tested.
- Outbound incident webhooks (`integrations`); actual email/SMS/HTTP delivery, object storage, CDN, DNS, TLS issuance — covered via SPI fakes here and by `integrations`/infra tests.
- Uptime bars, component groups, multiple languages (not in requirements, spec §1).
- AI-drafted updates (FR-COM-09, Later).

### 1.3 Test levels

| Level | What | Tooling (indicative) |
|-------|------|----------------------|
| Unit | Aggregation, suggestion mapping, validators (slug, body, contrast, E.164, URL), token hashing, state machines, coalescing, backoff | JUnit 5, fixed `Clock` |
| Integration | Module with DB, Spring Modulith event registry, SPI fakes, scheduler/jobs | Spring Modulith `@ApplicationModuleTest`, Testcontainers |
| API | REST §7.1/§7.2: status codes, `ApiError`, RBAC, `IncidentAccess`, rate limits, CORS | MockMvc / RestAssured |
| Contract (events) | Published event shape/fields/flags; consumed event reactions; idempotency/redelivery | Modulith `Scenario`, JSON schema checks |
| E2E/UI | Public app (all routes) on a CDN-like static host; authoring UI and `IncidentStatusPagePanel`; axe a11y | Playwright + axe-core |
| NFR | Availability design, CDN independence, latency, load, security | k6, synthetic probe, ZAP, manual review |

### 1.4 Test ID scheme

`TC-SP-<AREA>-NNN`. Areas: `PAGE` (page lifecycle/settings), `COMP` (components ↔ services), `STATE` (manual state + overall status), `SUGG` (suggested state), `DRAFT` (public update drafts), `PUB` (publish, public incident, corrections), `APPR` (approval [v1]), `SNAP` (static pipeline), `SITE` (public app), `SUB` (email subscription lifecycle), `FDBK` (delivery feedback + retention E8), `NOTIF` (notification fan-out), `CHAN` (RSS/webhook/SMS [v1]), `EDGE` (edge sign-up queue [v1]), `DOM` (custom domain/branding/plan [v1]), `MNT` (maintenance [v1]), `RET` (retention policy), `SEC` (RBAC, restricted incidents, injection, audit), `EVT` (event contracts, §3), `NFR` (§4).

### 1.5 Conventions and assumed HTTP mapping

- Exceptions map per common §2: `ValidationException` → 400, `ForbiddenException` → 403, `NotFoundException` → 404, `ConflictException` → 409, all as `ApiError {code, message, details[], traceId}`. *Assumption:* this mapping (done by `firebreak-app`) is not spelled out in common; the only codes named by the spec are `PLAN_REQUIRED` (403), `TOKEN_EXPIRED` (410), `SMS_COUNTRY_NOT_SUPPORTED` (400). Other `code` values are asserted only as "non-empty", see Gaps.
- Rate-limit rejections are assumed to be 429 (spec §7.2 says rate-limited, limits in config, status not named).
- "No event" = no matching event in the Modulith publication registry within the test window. "No email" = fake `StatusEmailSender` outbox empty for that address.
- "CDN" = `FakeStaticSiteStore` (records `put`/`delete`/`purge` calls in order) for Integration; a real static host + CDN emulator for E2E.

### 1.6 Test data / fixtures

| Fixture | Content |
|---------|---------|
| `ORG-F`, `ORG-P` | Org on Free plan; org on Paid plan (entitlements: custom domain, branding, approvals; `maxStatusPages` = 1 on both) |
| Users | `ADM` (Admin), `RSP` (Responder), `VWR` (Viewer), `RSP-X` (Responder, not a member of `INC-R`), `IC1` (Responder, current IC of `INC-1`), `APR` (comms approver), API key with Admin role |
| `PAGE-1` | `ORG-P` page, name "Acme Status", slug `acme-status`, `siteKey` `SK1`, default `severityStateMapping` |
| Services | `S-API`, `S-WEB`, `S-DB`, `S-OLD` (to be archived) |
| Components | `C-API` {S-API}, `C-WEB` {S-WEB, S-API}, `C-DB` {S-DB}, `C-EMPTY` {} — all `OPERATIONAL` |
| Incidents | `INC-1` rank 1 on S-API (Investigating); `INC-2` rank 2 on S-WEB; `INC-3` rank 3 on S-API; `INC-4` rank 4 on S-DB; `INC-R` restricted, rank 1 on S-DB, `RSP` member, `RSP-X` not; internal title "DB primary failover – customer X", responders named |
| Templates | `TPL-EXT-INV` comms external-customer template for INVESTIGATING with known body text |
| Subscribers | `sub-a@example.com` CONFIRMED all components; `sub-b@example.com` CONFIRMED {C-API}; `sub-p@example.com` PENDING; `sub-x@example.com` EXPIRED |
| Clock | Fixed `Clock` 2026-12-03T10:00:00Z, advanceable |
| SPI fakes | `FakeStaticSiteStore` (fail-N-times switch), `FakeSiteHosting` (scriptable `DomainStatus`), `FakeStatusEmailSender` (outbox, fail switch), `FakeSmsSender`, `FakeWebhookSender`, `FakeSignupQueue` |
| Hostile payloads | `<script>alert(1)</script>`, `<img src=x onerror=alert(1)>`, `[x](javascript:alert(1))`, `"><svg onload=alert(1)>`, SVG logo with embedded `<script>` |

---

## 2. Test cases

### 2.1 Status page lifecycle and settings (PAGE)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-PAGE-001 | Admin on Free creates the org's page | `ORG-F`, no page, `ADM` | `POST /status-pages {name:"Acme Status", subdomainSlug:"acme-status"}` | 201; body has id, name, slug, `siteKey` (opaque, non-empty); `SiteHosting.bindSubdomain(SK, "acme-status")` called; `AuditEvent` CREATED; `SnapshotRequested` recorded and first snapshot published | API | §3.1, §7.1, AC1, A5, §11.1 |
| TC-SP-PAGE-002 | Admin on Paid creates the org's page | `ORG-P`, no page | `POST /status-pages` valid | 201 as PAGE-001 | API | §7.1, A5 |
| TC-SP-PAGE-003 | Get org's page | `PAGE-1`, `VWR` | `GET /status-pages` | 200; exactly one page returned | API | §7.1, A5 |
| TC-SP-PAGE-004 | Get when no page exists | `ORG-F` no page, `VWR` | `GET /status-pages` | 200 with empty result (no page); authoring overview shows setup checklist | API/UI | §7.1, §8.1 |
| TC-SP-PAGE-005 | Rename page | `PAGE-1`, `ADM` | `PATCH /status-pages/{id} {name:"Acme Cloud Status"}` | 200; name updated; `AuditEvent` UPDATED (before/after); snapshot republished; `summary.json` page name updated | API/Int | §7.1, §4.3 step 1 |
| TC-SP-PAGE-006 | Change slug | `PAGE-1`, `ADM` | `PATCH {subdomainSlug:"acme-cloud"}` | 200; `bindSubdomain(SK1,"acme-cloud")` called; full republish triggered (all files) | API/Int | §4.3 "Full republish", §4.2 |
| TC-SP-PAGE-007 | Change severity→state mapping | `PAGE-1` | `PATCH {severityStateMapping:{1:PARTIAL_OUTAGE,2:DEGRADED_PERFORMANCE,3:DEGRADED_PERFORMANCE}}` | 200; subsequent suggestions use the new mapping (see SUGG-010) | API | §3.1, §3.2 step 2 |
| TC-SP-PAGE-008 | Slug at min length 3 | no page | slug `abc` | 201 | Unit/API | §3.1 |
| TC-SP-PAGE-009 | Slug at max length 40 | no page | slug of 40 chars `[a-z0-9-]` | 201 | Unit/API | §3.1 |
| TC-SP-PAGE-010 | Slug with digits and hyphen | no page | slug `acme-2-status` | 201 | Unit | §3.1 |
| TC-SP-PAGE-011 | Publishing status view | `PAGE-1` published v5 | `GET /status-pages/{id}/publishing` as `VWR` | 200; lastPublishedVersion=5, lastPublishStatus, last error (null), public URL(s) incl. subdomain URL | API | §7.1 |
| TC-SP-PAGE-012 | Admin forces republish | `PAGE-1` | `POST /status-pages/{id}/publishing/republish` | 2xx; full republish (assets, index, summary, incidents, history); new version; `StatusPageSnapshotPublished` | API/Int | §7.1, §4.3 |
| TC-SP-PAGE-013 | `findForOrg` service call | `PAGE-1` | `StatusPageService.findForOrg(ORG-P)` | `Optional` with page view; empty for org without page | Unit | §4.1 |
| TC-SP-PAGE-014 | API key with Admin role creates page | `ORG-F` no page | `POST /status-pages` via API key | 201 (session or API key accepted) | API | §7.1, common §3.6 |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-PAGE-020 | Second page on Free | `ORG-F` has a page | `POST /status-pages` | 409 `ApiError`; no second row; no `bindSubdomain` | API | AC1, A5 |
| TC-SP-PAGE-021 | Second page on Paid | `PAGE-1` exists | `POST /status-pages` | 409; still one page | API | AC1, A5, §9 `maxStatusPages`=1 |
| TC-SP-PAGE-022 | Slug too short | no page | slug `ab` | 400 `ValidationException`, details name `subdomainSlug`; nothing created | Unit/API | §3.1 |
| TC-SP-PAGE-023 | Slug too long | no page | 41 chars | 400 | Unit/API | §3.1 |
| TC-SP-PAGE-024 | Slug with uppercase | no page | `Acme` | 400 | Unit | §3.1 `[a-z0-9-]` |
| TC-SP-PAGE-025 | Slug with illegal chars | no page | `acme_status`, `acme.status`, `acme status`, `açme` | 400 each | Unit | §3.1 |
| TC-SP-PAGE-026 | Slug taken by another org | `ORG-F` has slug `acme-status` | `ORG-P` creates with `acme-status` | 409; nothing created | API | §3.1 "unique across Firebreak" |
| TC-SP-PAGE-027 | PATCH slug to taken value | two orgs | PATCH slug to other org's slug | 409; slug unchanged; no rebind | API | §3.1 |
| TC-SP-PAGE-028 | Responder cannot create/patch page | `RSP` | `POST`/`PATCH /status-pages` | 403; no change; no audit of change | API | §7.1 Min role Admin |
| TC-SP-PAGE-029 | Viewer cannot republish | `VWR` | `POST …/publishing/republish` | 403; no snapshot | API | §7.1 |
| TC-SP-PAGE-030 | Missing name | no page | `{subdomainSlug:"acme"}` | 400 | API | §4.1 create(name, slug) |
| TC-SP-PAGE-031 | Unauthenticated access to authenticated API | none | `GET /status-pages` without session/key | 401 (Assumption: common auth) | API | common §3.6 |
| TC-SP-PAGE-032 | Cross-org page id | `ADM` of `ORG-F` | `PATCH /status-pages/{PAGE-1 id}` | 404 (no existence leak, Assumption) ; no change | API | §4.1 RBAC |
| TC-SP-PAGE-033 | Mapping with unknown state value | `PAGE-1` | `severityStateMapping:{1:"BROKEN"}` | 400 | API | §3.1 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-PAGE-040 | Concurrent create by two admins | `ORG-F` no page | 2 parallel `POST /status-pages` | Exactly one 201, one 409; one row; one `bindSubdomain` | Int | A5 |
| TC-SP-PAGE-041 | Concurrent claim of same slug by two orgs | two orgs | parallel creates, same slug | One 201, one 409 (DB unique constraint) | Int | §3.1 |
| TC-SP-PAGE-042 | Slug leading/trailing hyphen | no page | `-acme`, `acme-` | Assumption: accepted per regex; flagged as gap (DNS label rules) | Unit | §3.1, Gap G-03 |
| TC-SP-PAGE-043 | Old slug after slug change | `PAGE-1` slug changed | request old subdomain | Assumption: old host no longer serves page (`unbind`); see Gap G-04 | E2E | §4.2 |
| TC-SP-PAGE-044 | `siteKey` stable across slug change | `PAGE-1` | change slug | `siteKey` unchanged; CDN path `/{siteKey}/…` unchanged | Int | §3.1, §4.3 |
| TC-SP-PAGE-045 | Mapping missing a rank | mapping lacks rank 2 | incident rank 2 on component | Assumption: falls back to default rule for that rank; gap G-05 | Unit | §3.2 |
| TC-SP-PAGE-046 | Mapping for rank beyond configured severities (rank 5) | org with 5 severities | rank 5 incident | Default rule rank ≥3 → `DEGRADED_PERFORMANCE` | Unit | §3.2 step 2 |
| TC-SP-PAGE-047 | Patch with no change | `PAGE-1` | PATCH same name | 200; Assumption: no new snapshot version (no content change) | Int | §4.3 step 1 |

### 2.2 Components and service mapping (COMP)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-COMP-001 | Create component mapped to one service | `PAGE-1`, `ADM` | `POST …/components {name:"API", description, serviceIds:[S-API]}` | 201; state `OPERATIONAL` (Assumption: default); displayOrder last; `AuditEvent` CREATED; snapshot republished with component in `summary.json` | API/Int | §3.1, §7.1, FR-COM-04 |
| TC-SP-COMP-002 | Component mapped to several services | `PAGE-1` | `serviceIds:[S-WEB,S-API]` | 201; both ids stored | API | §3.1 "vice versa" |
| TC-SP-COMP-003 | One service mapped to several components | `C-API`, `C-WEB` both include S-API | `GET …/components` | Both list S-API; incident on S-API suggests on both | API | §3.1 |
| TC-SP-COMP-004 | Component with no services | `PAGE-1` | create `C-EMPTY` `serviceIds:[]` | 201 (no ≥1 rule for services); suggestion always `OPERATIONAL` | API | §3.1 |
| TC-SP-COMP-005 | Edit name/description/services | `C-API` | `PATCH …/components/{id}` | 200; values updated; audit before/after; republish | API | §7.1 |
| TC-SP-COMP-006 | Reorder components | 4 components | `PUT …/components/order` [C-DB,C-API,C-WEB,C-EMPTY] | 200; list and `summary.json` `order` follow new order | API/Int | §7.1, §4.3 |
| TC-SP-COMP-007 | List with suggestions | `INC-1` open | `GET …/components` as `VWR` | 200; each item has current state + suggested state + `basedOn` incident ids | API | §7.1, §4.1 |
| TC-SP-COMP-008 | Delete component | `C-EMPTY`, `ADM` | `DELETE …/components/{id}` | 204/200; removed from list and next snapshot; audit DELETED | API/Int | §7.1 |
| TC-SP-COMP-009 | Catalog picker lists catalog services | UI | open service mapping picker | Catalog services shown; selected ones saved to `serviceIds` | UI | §8.1, §9 catalog |
| TC-SP-COMP-010 | `ServiceArchived` removes service from every component | S-API in C-API and C-WEB | publish `ServiceArchived(S-API)` | `S-API` removed from both `serviceIds`; components remain with other fields/state unchanged | Contract/Int | §6 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-COMP-020 | Duplicate component name on same page | `C-API` "API" | create "API" | 409/400 (Assumption 409 Conflict); not created | API | §3.1 "Name unique per page" |
| TC-SP-COMP-021 | Rename to existing name | C-API, C-WEB | PATCH C-WEB name "API" | Rejected; name unchanged | API | §3.1 |
| TC-SP-COMP-022 | Unknown service id | `PAGE-1` | `serviceIds:[random UUID]` | 400 (catalog lookup fails); not created | API | §9 catalog |
| TC-SP-COMP-023 | Service of another org | `ORG-F` service id | create on `PAGE-1` | 400/404; no cross-tenant link | API | §4.1 RBAC |
| TC-SP-COMP-024 | Responder cannot create/edit/delete/reorder | `RSP` | POST, PATCH, DELETE, PUT order | 403 each; no change | API | §7.1 Min role Admin |
| TC-SP-COMP-025 | Viewer can list but not create | `VWR` | GET then POST | 200 then 403 | API | §7.1 |
| TC-SP-COMP-026 | Reorder list missing/extra ids | 4 components | order with 3 ids or a foreign id | 400; order unchanged | API | §4.1 reorder |
| TC-SP-COMP-027 | Empty name | `PAGE-1` | `name:""` | 400 | API | §3.1 |
| TC-SP-COMP-028 | Component of another page/org in path | `ORG-F` component id | PATCH under `PAGE-1` | 404 | API | §4.1 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-COMP-040 | Delete component referenced by a published public incident | `C-API` on published PI | DELETE `C-API` | Gap G-06: spec silent; Assumption: 409 or component kept in history; published incident JSON still renders | API | §3.1, Gap |
| TC-SP-COMP-041 | Delete component referenced by a subscriber selection | `sub-b` selects only C-API | DELETE C-API | Gap G-07: spec silent on subscriber with empty selection (violates xor rule); record behaviour | Int | §3.1 |
| TC-SP-COMP-042 | `ServiceArchived` for the only mapped service | C-DB {S-DB} | archive S-DB | C-DB stays with `serviceIds={}`, state unchanged | Contract | §6 |
| TC-SP-COMP-043 | `ServiceArchived` for unmapped service | no component has S-OLD | archive S-OLD | No writes, no audit, no snapshot | Contract | §6 |
| TC-SP-COMP-044 | `ServiceArchived` redelivered | already processed | same eventId again | Idempotent: no change, no duplicate audit | Contract | common §2 eventId |
| TC-SP-COMP-045 | Name case variants | "API" exists | create "api" | Gap G-08: case sensitivity of uniqueness unspecified; record behaviour | Unit | §3.1 |
| TC-SP-COMP-046 | Many services (1,000) on one component | catalog 1,000 services | map all | Created; suggestion query latency acceptable (< NFR-03 2 s page) | Int/NFR | NFR-05 |
| TC-SP-COMP-047 | Duplicate service id in request | | `serviceIds:[S-API,S-API]` | Stored once (set semantics) | Unit | §3.1 "set of" |
| TC-SP-COMP-048 | Concurrent reorder and create | | parallel PUT order + POST | Final order consistent; no lost component; no duplicate displayOrder | Int | §4.1 |

### 2.3 Manual component state and overall status (STATE)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-STATE-001 | Responder sets state with reason and incident | `C-API` OPERATIONAL, `RSP` | `PUT …/components/{id}/state {state:MAJOR_OUTAGE, reason:"API down", incidentId:INC-1}` | 200; state, stateChangedAt=clock, stateChangedBy=RSP; `ComponentStateChanged{from:OPERATIONAL,to:MAJOR_OUTAGE,reason,incidentId:INC-1,componentName,actor}`; `AuditEvent`; snapshot republished | API/Int | §3.1, §3.2, §5, FR-COM-04a |
| TC-SP-STATE-002 | Set state without reason/incident | | `{state:DEGRADED_PERFORMANCE}` | 200; event with `reason` null/empty and `incidentId` null | API | §7.1 reason?, incidentId? |
| TC-SP-STATE-003 | All five states settable | | set each of OPERATIONAL, DEGRADED_PERFORMANCE, PARTIAL_OUTAGE, MAJOR_OUTAGE, UNDER_MAINTENANCE | 200 each | Unit/API | §3.1 `ComponentState`, FR-COM-04a |
| TC-SP-STATE-004 | Any→any transition matrix | | parametrised 5×4 transitions | All allowed by manual action | Unit | §3.2 |
| TC-SP-STATE-005 | Admin may set state | `ADM` | PUT state | 200 | API | §3.2 "Admin or Responder" |
| TC-SP-STATE-006 | Overall status = worst state | C-API MAJOR, C-WEB PARTIAL, C-DB DEGRADED | build snapshot | `summary.json` overall = MAJOR_OUTAGE | Unit | §3.1 |
| TC-SP-STATE-007 | Aggregation order table | | parametrised pairs over all 5 states | Result follows MAJOR > PARTIAL > DEGRADED > UNDER_MAINTENANCE > OPERATIONAL | Unit | §3.1 |
| TC-SP-STATE-008 | Maintenance does not hide outage | C-API UNDER_MAINTENANCE, C-DB DEGRADED | aggregate | DEGRADED_PERFORMANCE | Unit | §3.1 design decision |
| TC-SP-STATE-009 | Maintenance beats operational | C-API UNDER_MAINTENANCE, others OPERATIONAL | aggregate | UNDER_MAINTENANCE | Unit | §3.1 |
| TC-SP-STATE-010 | "Apply" suggestion in UI sets state | suggestion MAJOR_OUTAGE for C-API | click Apply | `PUT state {state:MAJOR_OUTAGE, incidentId:INC-1}` sent; state changes only now | UI/E2E | §8.1, AC2 |
| TC-SP-STATE-011 | State change with incidentId reaches timeline | | STATE-001 | `ComponentStateChanged` with non-null `incidentId` consumed by `timeline` (contract) | Contract | §5 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-STATE-020 | Viewer cannot set state | `VWR` | PUT state | 403; no event; no snapshot | API | §7.1 Min role Responder |
| TC-SP-STATE-021 | Invalid state value | | `{state:"DOWN"}` | 400 | API | §3.1 |
| TC-SP-STATE-022 | Missing state | | `{}` | 400 | API | §7.1 |
| TC-SP-STATE-023 | Unknown incidentId | | `incidentId:` random | 400/404; state unchanged | API | §4.1 setState |
| TC-SP-STATE-024 | incidentId the user cannot view (restricted) | `RSP-X`, `INC-R` | PUT state with `incidentId:INC-R` | Assumption: 403/404 (no restricted link by non-member); see Gap G-09 | API | FR-DEC-07, §4.1 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-STATE-040 | Same-state set | C-API OPERATIONAL | PUT OPERATIONAL | Gap G-10: no-op vs event with from=to unspecified; record | Unit | §3.2 |
| TC-SP-STATE-041 | Page with zero components | page, no components | build snapshot | Overall status OPERATIONAL (Assumption); page renders | Unit/E2E | §3.1 |
| TC-SP-STATE-042 | Two responders set state concurrently | | parallel PUT MAJOR and PARTIAL | Last committed wins; two events, consistent from/to chain; snapshot reflects final state | Int | §3.1, §4.3 step 2 |
| TC-SP-STATE-043 | Reason very long / with HTML | | reason 10 KB with `<script>` | Gap: no max length specified; reason never on public page (not in `summary.json`) | Unit | §4.3 files |
| TC-SP-STATE-044 | State change on restricted incident component | `INC-R` affects C-DB | `RSP` sets C-DB MAJOR with incidentId INC-R | Public `summary.json` shows only component state, no incident data | Int | NFR-08, §4.3 step 3 |

### 2.4 Suggested component state (SUGG)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SUGG-001 | Rank 1 open incident suggests MAJOR_OUTAGE, not applied | `INC-1` open on S-API | `ComponentSuggestionQuery.forPage(PAGE-1)` | C-API and C-WEB: suggested MAJOR_OUTAGE, basedOn [INC-1]; actual state still OPERATIONAL; no `ComponentStateChanged`; no snapshot | Unit/Int | AC2, §3.2, FR-COM-04a |
| TC-SP-SUGG-002 | Rank 2 → PARTIAL_OUTAGE | `INC-2` on S-WEB | forPage | C-WEB suggested PARTIAL_OUTAGE | Unit | §3.2 default |
| TC-SP-SUGG-003 | Rank 3 → DEGRADED_PERFORMANCE | `INC-3` on S-API | forPage | C-API DEGRADED_PERFORMANCE | Unit | §3.2 |
| TC-SP-SUGG-004 | Rank 4 → DEGRADED_PERFORMANCE | `INC-4` on S-DB | forPage | C-DB DEGRADED_PERFORMANCE (rank ≥3) | Unit | §3.2 |
| TC-SP-SUGG-005 | Worst across incidents | `INC-1` (r1) + `INC-3` (r3) on S-API | forPage | C-API MAJOR_OUTAGE; basedOn contains both | Unit | AC3 |
| TC-SP-SUGG-006 | All mitigated → OPERATIONAL | AC3 setup, both moved to Mitigated | forPage | C-API OPERATIONAL; basedOn empty | Int | AC3, §3.2 step 3 |
| TC-SP-SUGG-007 | Resolved incidents ignored | `INC-1` Resolved | forPage | OPERATIONAL | Unit | §3.2 step 3 |
| TC-SP-SUGG-008 | Each open state counts | INC-1 in Declared, then each state up to Identified | forPage | MAJOR_OUTAGE in every open state | Unit | §3.2 step 1 |
| TC-SP-SUGG-009 | `forIncident` limits to components affected by that incident | `INC-2` on S-WEB | `forIncident(INC-2)` | Only C-WEB returned with PARTIAL_OUTAGE | Unit | §4.1 |
| TC-SP-SUGG-010 | Custom mapping used | mapping rank1→PARTIAL_OUTAGE | INC-1 open | C-API PARTIAL_OUTAGE | Unit | §3.1, §3.2 step 2 |
| TC-SP-SUGG-011 | Mapping by rank, not name | org renames SEV1 to "P0" | INC-1 rank 1 | Still MAJOR_OUTAGE | Unit | §3.2 design decision, FR-DEC-03 |
| TC-SP-SUGG-012 | Suggestion reacts to severity change | INC-3 changes to rank 1 | `IncidentSeverityChanged` then re-fetch | Suggestion MAJOR_OUTAGE; no statuspage writes | Int/UI | §6 |
| TC-SP-SUGG-013 | Suggestion reacts to affected services change | INC-2 adds S-DB | `AffectedServicesChanged` | C-DB now suggested PARTIAL_OUTAGE; no writes | Int | §6 |
| TC-SP-SUGG-014 | Maintenance in progress, no incident [v1] | C-DB in IN_PROGRESS maintenance | forPage | C-DB UNDER_MAINTENANCE | Int | §3.2 step 3 [v1] |
| TC-SP-SUGG-015 | Incident beats maintenance in suggestion [v1] | maintenance on C-DB + INC-4 open | forPage | C-DB DEGRADED_PERFORMANCE | Unit | §3.2 step 3 |
| TC-SP-SUGG-016 | Incident panel shows suggestions with one-click apply | INC-1 page | open `IncidentStatusPagePanel` | Suggested states listed; Apply sets the state | UI | §8.1 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SUGG-020 | Restricted incident hidden from non-member | `INC-R` (r1, S-DB) open; `RSP-X` | `GET …/components` as RSP-X | C-DB suggested OPERATIONAL; `basedOn` excludes INC-R; no INC-R id anywhere in response | API | AC4, §3.2 step 4, FR-DEC-07 |
| TC-SP-SUGG-021 | Restricted incident visible to member | `RSP` member of INC-R | same as RSP | C-DB MAJOR_OUTAGE basedOn [INC-R] | API | §3.2 step 4 |
| TC-SP-SUGG-022 | Restricted incident hidden in `forIncident` panel of another incident | INC-R + INC-4 both on S-DB; RSP-X views INC-4 | `GET /incidents/INC-4/status-page` | Suggestion DEGRADED (from INC-4 only) | API | AC4 |
| TC-SP-SUGG-023 | Suggestion never auto-applied on incident events | INC-1 declared | consume `IncidentDeclared` | No `ComponentStateChanged`, no snapshot, no audit | Contract | §6 "No writes", FR-COM-04a |
| TC-SP-SUGG-024 | Suggestion is never persisted | | inspect DB after forPage | No suggested-state column written | Int | §3.2 "computed on read" |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SUGG-040 | Component with no services | C-EMPTY, many incidents | forPage | OPERATIONAL, basedOn empty | Unit | §3.2 |
| TC-SP-SUGG-041 | Incident with no affected services | open incident, no services | forPage | Contributes to no component | Unit | §3.2 step 1 |
| TC-SP-SUGG-042 | Incident on service in two components | INC-1 S-API | forPage | Both C-API and C-WEB MAJOR_OUTAGE | Unit | §3.1 |
| TC-SP-SUGG-043 | Suggestion vs current state equal | C-API already MAJOR, INC-1 open | forPage | suggested = current; UI Apply hidden/disabled (Assumption) | UI | §8.1 |
| TC-SP-SUGG-044 | Incident re-opened | INC-1 Resolved → reopened | forPage | MAJOR_OUTAGE again | Int | §3.2 |
| TC-SP-SUGG-045 | Archived service still affected by open incident | S-API archived while INC-1 open | forPage | No component maps S-API → no suggestion from INC-1 | Int | §6 ServiceArchived |
| TC-SP-SUGG-046 | 50 concurrent open incidents, 1,000 services | NFR-05 data | forPage | Correct worst state; response within 2 s p95 | NFR | NFR-03, NFR-05 |
| TC-SP-SUGG-047 | Incident module unavailable | `incident.api` throws | `GET …/components` | Gap G-11: degraded behaviour unspecified (list without suggestions vs error) | Int | §9 |

### 2.5 Public update drafts (DRAFT)

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-DRAFT-001 | Create draft pre-filled from external template | INC-1, `RSP` canEdit, `TPL-EXT-INV` | `POST /incidents/INC-1/status-page/drafts {publicStatus:INVESTIGATING, templateId:TPL-EXT-INV}` | 201; state DRAFT; body = rendered comms template; templateId set; publicIncidentId null; authorId RSP; no CDN write; no `PublicUpdatePublished` | API/Int | AC5, FR-COM-03, §3.1 |
| TC-SP-DRAFT-002 | Create draft without template | | `{publicStatus:INVESTIGATING}` | 201; body from default comms external template for that status or empty (Assumption) | API | §4.1 Optional templateId |
| TC-SP-DRAFT-003 | Edit body, components, status, title (first update) | draft for INC-1, no PI yet | `PATCH …/drafts/{id} {publicTitle, body, componentIds:[C-API], publicStatus:IDENTIFIED}` | 200; values saved; still DRAFT | API | §7.1 |
| TC-SP-DRAFT-004 | Discard draft | draft | `DELETE …/drafts/{id}` | 200/204; state DISCARDED; nothing public; audit | API | §3.3, §7.1 |
| TC-SP-DRAFT-005 | Body at 1 char | | body "x" | 200 | Unit | §3.1 1–5,000 |
| TC-SP-DRAFT-006 | Body at 5,000 chars | | body 5,000 chars | 200 | Unit | §3.1 |
| TC-SP-DRAFT-007 | Live preview renders as customers see it | UI | type Markdown body | Preview shows sanitised limited Markdown rendering identical to public renderer | UI | §8.1 |
| TC-SP-DRAFT-008 | View incident status-page panel data | INC-1, `VWR` canView | `GET /incidents/INC-1/status-page` | 200; public incident (if any), published updates, drafts, suggestions | API | §7.1 |
| TC-SP-DRAFT-009 | Template picker lists only comms external-customer templates | UI | open picker | Only audience=external customer templates offered | UI | FR-COM-03, §8.1 |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-DRAFT-020 | Drafts never in CDN files | draft with unique marker text "DRAFT-MARKER-123" | trigger full republish; scan all files | No file contains marker; no `SnapshotRequested` from draft create/edit | Int/E2E | AC5, §4.3 step 1, FR-COM-07 |
| TC-SP-DRAFT-021 | Viewer cannot create draft | `VWR` | POST drafts | 403 | API | §7.1 Responder + canEdit |
| TC-SP-DRAFT-022 | Responder without canEdit on restricted incident | `RSP-X`, INC-R | POST drafts | 403/404 (Assumption 404 to avoid existence leak, Gap G-09); nothing created | API | FR-DEC-07, NFR-08 |
| TC-SP-DRAFT-023 | Viewer without canView reads panel | `RSP-X`, INC-R | `GET /incidents/INC-R/status-page` | 403/404; no data | API | §7.1 canView |
| TC-SP-DRAFT-024 | Empty body on update | draft | body "" | 400 | Unit/API | §3.1 |
| TC-SP-DRAFT-025 | Body 5,001 chars | | | 400 | Unit/API | §3.1 |
| TC-SP-DRAFT-026 | Invalid publicStatus | | `publicStatus:"DOWN"` | 400 | API | §3.1 |
| TC-SP-DRAFT-027 | Title edit on non-first update | PI already published | PATCH draft `publicTitle` | 400 (Assumption); title unchanged | API | §7.1 "title (first update only)" |
| TC-SP-DRAFT-028 | Discard published update | published update | `DELETE …/drafts/{id}` | 409 (E7); update unchanged | API | §7.1, E7 |
| TC-SP-DRAFT-029 | PATCH published update | published update | PATCH body | 409 (E7); CDN content unchanged | API | AC23, E7 |
| TC-SP-DRAFT-030 | Template from another org / non-external audience | | templateId foreign/internal | 400/404; no draft | API | FR-COM-03 |
| TC-SP-DRAFT-031 | Component from another page in draft | | componentIds foreign | 400 | API | §3.1 |
| TC-SP-DRAFT-032 | Draft id under wrong incident path | draft of INC-1 | PATCH `/incidents/INC-2/…/drafts/{id}` | 404 | API | §7.1 |
| TC-SP-DRAFT-033 | Discard discarded draft | DISCARDED | DELETE again | Assumption: 409 or idempotent 2xx; record (Gap G-12) | API | §3.3 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-DRAFT-040 | Several drafts for one incident | INC-1 | create 2 drafts | Both exist; publishing one leaves the other DRAFT | API | §3.3 |
| TC-SP-DRAFT-041 | Template placeholders referencing internal data | template with incident internal title variable | create draft | Gap G-13: body may include internal title pre-filled; author must edit; preview shows exactly what will publish | Int | §3.1 PublicIncident never exposes internal title |
| TC-SP-DRAFT-042 | Comms template service down | `TemplateService` throws | create draft with templateId | Gap: error vs empty body unspecified | Int | §9 comms |
| TC-SP-DRAFT-043 | Unicode / emoji / RTL body at 5,000 code points | | body counted in chars | Length rule applied consistently (chars, not bytes; Assumption) | Unit | §3.1 |
| TC-SP-DRAFT-044 | Concurrent edit of same draft | 2 responders | parallel PATCH | Last write wins or optimistic-lock 409 (Gap G-14); no corruption | Int | §4.1 |
| TC-SP-DRAFT-045 | Draft for resolved incident | INC-1 Resolved | create draft RESOLVED | 201 (post final update allowed) | API | §6 prompt |

### 2.6 Publish, public incident and corrections (PUB)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-PUB-001 | First publish creates exactly one public incident | draft INVESTIGATING, title, C-API; no approval | `POST …/drafts/{id}/publish {}` | 200 `PUBLISHED`; one `PublicIncident` (new public id ≠ IncidentId), publicStatus INVESTIGATING, componentIds [C-API], firstPublishedAt set; update publishedAt set, publicIncidentId set | API/Int | AC6, §3.3 |
| TC-SP-PUB-002 | `PublicUpdatePublished` fields | PUB-001 | inspect event | orgId, incidentId, pageId, publicIncidentId, updateId, publicStatus, body, componentIds, authorId, approvedBy null, approvalBypassed false, audience `EXTERNAL_PUBLIC`, firstUpdate true, actor, occurredAt | Contract | AC6, §5 |
| TC-SP-PUB-003 | Timeline shows publish | PUB-001 | read timeline for INC-1 | Entry with author, audience EXTERNAL_PUBLIC, time | E2E/Contract | AC6, FR-COM-08 |
| TC-SP-PUB-004 | Second publish reuses public incident | PI exists | publish IDENTIFIED update | Same PublicIncident; publicStatus IDENTIFIED; firstUpdate false; still one PI | Int | AC6, §3.1 at most one |
| TC-SP-PUB-005 | Update components on PI from update | PI {C-API} | publish with [C-API,C-WEB] | PI.componentIds = [C-API,C-WEB] | Int | §3.3 |
| TC-SP-PUB-006 | Resolve sets resolvedAt | PI open | publish RESOLVED | publicStatus RESOLVED; resolvedAt = clock; moves from active to history in next snapshot | Int | §3.3, §4.3 files |
| TC-SP-PUB-007 | Re-open after resolve | PI RESOLVED | publish INVESTIGATING | resolvedAt cleared (Assumption); PI active again in summary | Int | §3.3 "re-opens" |
| TC-SP-PUB-008 | Publish triggers snapshot | | PUB-001 | `SnapshotRequested`; `summary.json` active incidents include title/status/components/latest update; `data/incidents/{publicIncidentId}.json` has update | Int | AC7, §4.3 |
| TC-SP-PUB-009 | Post a correction | published update U1 | UI "Post a correction" | New DRAFT pre-filled with U1 status, components, body; U1 unchanged | UI/API | AC23, §3.3, E7 |
| TC-SP-PUB-010 | Publish correction | correction draft U2 | publish | Two updates in incident JSON; U1 text byte-identical to before | Int/E2E | AC23, E7 |
| TC-SP-PUB-011 | Correction may keep same status | U1 IDENTIFIED | publish U2 IDENTIFIED | 200; PI status unchanged | API | §3.3 |
| TC-SP-PUB-012 | `actions` auto-completes checklist item | checklist "post external update" | PUB-001 | `actions` consumes `PublicUpdatePublished`; item completed | Contract | §5 |
| TC-SP-PUB-013 | `PublicIncidentQuery.findByIncident` | PI with 2 updates | call | View with both published updates; no drafts | Unit | §4.1 |
| TC-SP-PUB-014 | Resolved prompt on incident resolve | PI non-resolved; INC-1 resolved | consume `IncidentStateChanged(Resolved)` | Panel flags "post a resolved update"; no auto-publish | Contract/UI | §6, §8.1 |
| TC-SP-PUB-015 | Publish on Free with no approval | `ORG-F` | publish | 200 PUBLISHED (approval not allowed on Free) | API | §3.3, §11.1 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-PUB-020 | Publish with zero components | draft componentIds [] | publish | 400; stays DRAFT; no PI; no event | API | §3.1 PI ≥1 component |
| TC-SP-PUB-021 | First publish without public title | first draft, no publicTitle | publish | 400 (Assumption: title required for PI); no PI | API | §3.1 publicTitle |
| TC-SP-PUB-022 | Publish already-published update | U1 PUBLISHED | publish again | 409; no second event; no second email | API | §3.3, E7 |
| TC-SP-PUB-023 | Publish discarded draft | DISCARDED | publish | 409 | API | §3.3 |
| TC-SP-PUB-024 | Publish without canEdit | `RSP-X` on INC-R | publish | 403/404; nothing public | API | NFR-08, FR-DEC-07 |
| TC-SP-PUB-025 | Viewer publish | `VWR` | publish | 403 | API | §7.1 |
| TC-SP-PUB-026 | No method edits published update | Java API | reflection/ArchUnit on `PublicUpdateService` | `updateDraft`/`discard` reject PUBLISHED (ConflictException); no other mutator | Unit | §4.1, E7 |
| TC-SP-PUB-027 | No public incident created automatically | INC-1 declared, component states set | wait/ consume incident events | No PublicIncident row, no incident JSON on CDN | Int | §3.1 "never automatically" |
| TC-SP-PUB-028 | Internal data never in public files | INC-R with internal title "DB primary failover – customer X", severity name "SEV1", responders | publish via member `RSP` | `summary.json`, `incidents/*.json`, `index.html`, history: no internal title, no `IncidentId` UUID, no severity name/rank, no responder names, no authorId | Int/E2E | AC7, §3.1, §4.3 step 3, NFR-08 |
| TC-SP-PUB-029 | Bypass reason on Free / approval off | approval not required | publish `{bypassReason:"x"}` | Gap G-15: unspecified (ignore vs 400); record | API | §7.1 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-PUB-040 | Double-click publish (concurrent) | one draft | 2 parallel publish calls | Exactly one PUBLISHED; one event; one notification batch; other 409 | Int | §3.3 |
| TC-SP-PUB-041 | Two drafts published concurrently as first update | 2 drafts, no PI | parallel publish | Exactly one PublicIncident (unique (page, incident)); both updates attached; exactly one event with firstUpdate=true | Int | §3.1 at most one, AC6 |
| TC-SP-PUB-042 | Publish after incident Resolved without public RESOLVED | INC-1 Resolved | publish INVESTIGATING | Allowed; PI reflects published status (author's choice) | API | §3.3 |
| TC-SP-PUB-043 | Publish removes component from PI | PI {C-API,C-WEB} | publish [C-WEB] | PI componentIds [C-WEB]; component states unchanged (states are separate) | Int | §3.3 |
| TC-SP-PUB-044 | Markdown limited subset | body with headings, tables, images, raw HTML | publish | Only allowed Markdown rendered; others escaped/removed at build time | Unit | §3.1, NFR-06 |
| TC-SP-PUB-045 | Publish while snapshot upload failing | store failing | publish | 200 PUBLISHED (DB commit); snapshot retries; see SNAP | Int | §4.3 step 5 |
| TC-SP-PUB-046 | Many updates (500) on one PI | | publish 500 | Incident JSON contains all, newest first in UI | Int/E2E | §8.2 |
| TC-SP-PUB-047 | Restricted incident published by member | `RSP` on INC-R | publish | Allowed (explicit publish by canEdit); only public fields appear | Int | NFR-08 §10 |

### 2.7 Approval step and SEV1 bypass [v1] (APPR)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-APPR-001 | Publish with approval on returns 202 | `ORG-P`, comms external approval enabled | publish draft | 202 `PENDING_APPROVAL`; `ApprovalService.requestApproval` called; `approvalRef` stored; `PublicUpdateSubmittedForApproval{orgId,incidentId,updateId,approvalRef,authorId,actor,occurredAt}`; no PI; no CDN change; no email | API/Int | AC15, FR-COM-05, §3.3 |
| TC-SP-APPR-002 | Approved → published | APPR-001 | consume `ApprovalDecided(APPROVED, subjectType "statuspage.public-update")`; `isApproved(subject, content)` true | Update PUBLISHED; approvedBy = decidedBy; `PublicUpdatePublished.approvedBy` set; PI created; snapshot; notifications | Contract/Int | AC15, §6 |
| TC-SP-APPR-003 | Rejected → back to draft with comment | APPR-001 | `ApprovalDecided(REJECTED, comment:"fix tone")` | State DRAFT; reviewer comment visible in panel; nothing public | Contract/UI | AC15, §3.3, §6 |
| TC-SP-APPR-004 | Cancelled → back to draft | APPR-001 | `ApprovalCancelled` | State DRAFT | Contract | §6 |
| TC-SP-APPR-005 | SEV1 IC bypass from draft | INC-1 rank 1, IC1, approval on | publish `{bypassReason:"Customer-facing outage"}` as IC1 | Statuspage requests approval (none pending) then `ApprovalService.bypass(requestId, reason)`; on `ApprovalDecided(BYPASSED)` → 200 PUBLISHED; `approvalBypassed=true` in entity and event | API/Contract | AC25, E3, §3.3 |
| TC-SP-APPR-006 | SEV1 IC bypass on PENDING_APPROVAL update | pending update | publish with bypassReason as IC1 | No second approval request; `bypass(existing requestId)`; published with approvalBypassed=true | API | §3.3, §7.1 |
| TC-SP-APPR-007 | UI bypass button only for IC on SEV1 | IC1 on INC-1 | open panel | "Publish now (bypass approval)" visible with required reason; hidden for others/SEV2 | UI | §8.1 |
| TC-SP-APPR-008 | Timeline records submission | APPR-001 | timeline | `PublicUpdateSubmittedForApproval` recorded | Contract | §13 #12 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-APPR-020 | Nothing public until approved | APPR-001 | scan CDN files, outbox | No update content, no email, no PI | Int/E2E | AC15 |
| TC-SP-APPR-021 | Non-IC bypass | INC-1, `RSP` not IC | publish with bypassReason | 403; update stays unpublished (DRAFT or PENDING_APPROVAL) | API | AC25, E3 |
| TC-SP-APPR-022 | SEV2 bypass by IC | INC-2 rank 2, its IC | publish with bypassReason | 403; unpublished | API | AC25 |
| TC-SP-APPR-023 | Bypass with empty reason | IC1 | `bypassReason:""` | 400 (reason required, §8.1) — Assumption on code | API | §8.1 |
| TC-SP-APPR-024 | Approval on but Free plan | `ORG-F` with comms approval flag | publish | 200 PUBLISHED directly (plan does not allow) | API | §3.3, §11.1 |
| TC-SP-APPR-025 | Content hash mismatch | approved decision arrives but `isApproved(subject, content)` false | consume | Not published; stays PENDING_APPROVAL (Assumption) ; no event | Contract | §6 |
| TC-SP-APPR-026 | Decision for other subjectType | `ApprovalDecided` subjectType "comms.update" | consume | Ignored | Contract | §6 |
| TC-SP-APPR-027 | Discard pending update | PENDING_APPROVAL | DELETE draft | 409 (discard drafts only) — Assumption | API | §4.1 discard drafts only |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-APPR-040 | Duplicate `ApprovalDecided(APPROVED)` | already published | redeliver | No second publish/event/email | Contract | common eventId |
| TC-SP-APPR-041 | `ApprovalCancelled` after APPROVED (out of order) | published | consume cancel | Stays PUBLISHED (E7 final) | Contract | §3.3, E7 |
| TC-SP-APPR-042 | Decision for discarded/unknown update | | consume APPROVED | No-op, logged | Contract | §6 |
| TC-SP-APPR-043 | Edit while PENDING_APPROVAL | pending | PATCH body | Gap G-16: unspecified; if allowed, content-hash check must block publish of unapproved text | API | §6 isApproved |
| TC-SP-APPR-044 | IC changes during pending | IC1 handed over to RSP | IC1 tries bypass | 403 (comms checks *current* IC) | Contract | §3.3 |
| TC-SP-APPR-045 | Plan downgrade while update pending | pending update; PlanChanged Paid→Free | — | Gap G-17: pending updates' fate unspecified | Int | §6 PlanChanged |
| TC-SP-APPR-046 | Severity drops from SEV1 before bypass decision | INC-1 → rank 2 | IC1 bypass | 403 from comms | Contract | E3 |

### 2.8 Static publishing pipeline (SNAP)

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SNAP-001 | Triggers record `SnapshotRequested` | `PAGE-1` | parametrised: component state change, publish, maintenance change [v1], page settings, branding [v1], `PlanChanged` | Each commits one `SnapshotRequested(pageId)` in the Modulith registry | Int | §4.3 step 1 |
| TC-SP-SNAP-002 | Coalescing within 2 s | | 5 state changes within 1.5 s | One build; one new version; content = newest committed data | Int | §4.3 step 2 |
| TC-SP-SNAP-003 | Requests > 2 s apart | | 2 changes 3 s apart | Two builds; versions n+1, n+2 | Int | §4.3 step 2 |
| TC-SP-SNAP-004 | Version strictly increasing | | many snapshots | `version` monotonic per page; `summary.json.version` equals `lastPublishedVersion` | Unit/Int | §4.3 |
| TC-SP-SNAP-005 | Upload order | PI published | capture `StaticSiteStore.put` order | detail files (`data/incidents/*`) → history → `data/summary.json` → `index.html`, then `purge` of changed paths | Int | §4.3 step 4 |
| TC-SP-SNAP-006 | Success confirmation | | snapshot succeeds | `lastPublishedVersion` stored; `StatusPageSnapshotPublished{orgId,pageId,version,publishedAt}`; pushed to admin UI | Int/Contract | §4.3 step 5, §5 |
| TC-SP-SNAP-007 | `summary.json` content | 4 components, 1 active PI | build | version, generatedAt, page name, branding, overall status, components(publicId,name,description,state,order), active incidents(title,status,components,latest update) | Unit | §4.3 files |
| TC-SP-SNAP-008 | Incident detail file | PI with 3 updates | build | `data/incidents/{publicIncidentId}.json` contains all 3 published updates | Unit | §4.3 files |
| TC-SP-SNAP-009 | History files | resolved PIs in Oct and Nov 2026 | build | `data/history/index.json` lists 2026-10, 2026-11; `{yyyy-mm}.json` contain incidents (and completed maintenance [v1]) for the month | Unit | §4.3 files |
| TC-SP-SNAP-010 | Cache-Control per file | | inspect `SiteFile.cacheControl` | assets `max-age=31536000, immutable`; index `max-age=60, stale-if-error=604800`; summary & incidents `max-age=30, stale-while-revalidate=30, stale-if-error=604800`; history `max-age=300`; feeds [v1] `max-age=60` | Unit | §4.3 files |
| TC-SP-SNAP-011 | `index.html` noscript summary | | build | `<noscript>` contains overall status, components, active incidents; inline branding | Unit/E2E | §4.3, §8.2 |
| TC-SP-SNAP-012 | Full republish triggers | | app release, branding change, slug change, domain change, admin Republish | All files incl. `assets/*` put | Int | §4.3 |
| TC-SP-SNAP-013 | Notifications after confirmed snapshot | publish, store OK | | Emails sent only after `StatusPageSnapshotPublished` for the version containing the update; email links resolve (200) | Int/E2E | §4.3 step 6 |
| TC-SP-SNAP-014 | Publish-to-visible ≤ 60 s p95 | E2E env | 100 publishes; poll CDN summary/incident file | p95 ≤ 60 s | NFR/E2E | AC7, §4.3 |
| TC-SP-SNAP-015 | Survives restart | | kill app after commit, before build; restart | Pending `SnapshotRequested` replayed; snapshot built | Int | §4.3 step 1 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SNAP-020 | Drafts and pending updates never trigger | | create/edit draft; submit for approval | No `SnapshotRequested` | Int | §4.3 step 1, AC5 |
| TC-SP-SNAP-021 | Upload fails once then succeeds | store fails 1× | publish | Retry after ~2 s; success; no Failed event | Int | §4.3 step 5 |
| TC-SP-SNAP-022 | 3 failures | store fails always | publish | Backoff 2 s → … ≤ 5 min cap; after 3rd failure `StatusPageSnapshotFailed{version,attempts:3,errorSummary}`; admin UI shows error; `lastPublishedVersion` unchanged | Int/UI | AC9, §4.3 step 5 |
| TC-SP-SNAP-023 | Previous snapshot stays live on failure | v5 live; v6 fails | GET CDN summary | Still v5; no partial v6 (summary not updated if detail put failed) | Int/E2E | AC9, §4.3 step 4 |
| TC-SP-SNAP-024 | Summary never points at missing file | inject failure on history put | | summary/index not uploaded for that version | Int | §4.3 step 4 |
| TC-SP-SNAP-025 | Builder reads only published data | drafts, pending, discarded updates exist | build | Only PUBLISHED updates appear | Unit | §4.3 step 3 |
| TC-SP-SNAP-026 | Fallback notify after 2 min when publishing still fails | store failing | publish; advance clock 2 min | Notifications sent anyway (once) | Int | §4.3 step 6 |
| TC-SP-SNAP-027 | Purge failure | `purge` throws | | Gap G-18: retry/failed semantics for purge unspecified | Int | §4.2 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SNAP-040 | Out-of-order completion | builds v6, v7 overlap | v7 finishes before v6 | CDN never regresses to v6 after v7 (Assumption: serialised per page) | Int | §4.3 step 2 |
| TC-SP-SNAP-041 | Backoff cap | store failing long | observe delays | Delays grow from 2 s and never exceed 5 min; Gap G-19: whether retries continue after 3rd failure | Unit | §4.3 step 5 |
| TC-SP-SNAP-042 | Fallback and then snapshot succeeds | fallback sent at 2 min, upload succeeds at 3 min | | No second notification (idempotencyKey) | Int | §4.3 step 6, §4.2 |
| TC-SP-SNAP-043 | Month boundary history | PI resolved 2026-11-30T23:59:59Z, another 2026-12-01T00:00:00Z | build | Placed in 2026-11 and 2026-12 respectively (UTC, Assumption) | Unit | §4.3 |
| TC-SP-SNAP-044 | Removed incident detail file | retention removes PI | build | `StaticSiteStore.delete` of its path + purge | Int | §4.2, §6 RetentionPolicyChanged |
| TC-SP-SNAP-045 | Assets copied on first publish | new page | first snapshot | `assets/*` (hashed names) put | Int | §4.3 |
| TC-SP-SNAP-046 | Cache invalidation of changed paths only | state change only | | purge includes summary.json, index.html; not unchanged incident files | Int | §4.3 step 4 |
| TC-SP-SNAP-047 | Very large page (100 components, 1,000 history incidents) | | build | Completes; files valid JSON; within 60 s target | NFR | §4.3 |

### 2.9 Public static app (SITE)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SITE-001 | Home route | snapshot with PI | open `https://acme-status.<status-apex>/#/` | Overall banner, components with state (icon + text), active incidents with latest update, Subscribe button, "Last updated" from `generatedAt` | E2E | §8.2 |
| TC-SP-SITE-002 | Incident route | PI with 3 updates | `#/incidents/{publicIncidentId}` | Title, affected components, updates newest first with status and time | E2E | §8.2 |
| TC-SP-SITE-003 | History route | history Oct/Nov | `#/history` and `#/history?month=2026-10` | Past incidents (and maintenance [v1]) by month | E2E | §8.2, FR-COM-04 |
| TC-SP-SITE-004 | Auto-refresh every 60 s | | change state; wait | `summary.json` refetched each 60 s; UI updated | E2E | §8.2 |
| TC-SP-SITE-005 | Local time with UTC available | browser TZ Asia/Kolkata | view update times | Shown in local time (UTC+05:30); UTC value available (toggle/tooltip) | E2E | §8.2 |
| TC-SP-SITE-006 | No JavaScript | JS disabled | load `index.html` | `<noscript>` shows current overall status, components, active incidents | E2E | §8.2 |
| TC-SP-SITE-007 | Hash routes need no CDN rewrites | | deep-link reload on each route | All load from `index.html`; relative `base: './'` asset paths resolve under `/{siteKey}/` | E2E | §8.2 |
| TC-SP-SITE-008 | Page loads with Firebreak app/API stopped | stop app + API | load all routes | Last published state, incidents and history render | E2E | AC8, NFR-08a |
| TC-SP-SITE-009 | Served on subdomain | | GET subdomain | 200 with TLS | E2E | §4.3, FR-COM-04c |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SITE-020 | Refresh failure keeps last data | CDN returns 503 for summary | wait 60 s | Last good data shown with "Could not refresh — information may be out of date" | E2E | §8.2 |
| TC-SP-SITE-021 | Unknown incident id | | `#/incidents/does-not-exist` | Friendly not-found message; no crash | E2E | §8.2 (Assumption) |
| TC-SP-SITE-022 | Invalid history month | | `#/history?month=2026-13`, `abc` | Graceful message / default month (Assumption) | E2E | §8.2 |
| TC-SP-SITE-023 | No main-app read path | | HAR capture of page load + refresh | Only CDN requests; no request to app/API host (except subscription endpoints on user action) | E2E | §4.3 principle, §7.2 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SITE-040 | DST transition times | browser TZ Europe/Berlin; updates around 2026-10-25 02:00–03:00 | view | Correct local times; ordering by UTC instant | E2E | §8.2 |
| TC-SP-SITE-041 | Refresh recovers | failure then success | | Stale warning disappears | E2E | §8.2 |
| TC-SP-SITE-042 | Empty states | no incidents, no history | load | "All systems operational"-style banner; empty history message | E2E | §8.2 |
| TC-SP-SITE-043 | Summary version older than cached | CDN serves stale summary | | UI does not regress to older `version` (Assumption) | E2E | §4.3 |
| TC-SP-SITE-044 | Very long titles/bodies | 5,000-char body | render | Wraps; no horizontal scroll at 320 px | E2E | §8.3 |

### 2.10 Email subscription lifecycle (SUB)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SUB-001 | Sign up all components | new address | `POST /public/status-pages/SK1/subscriptions {channel:EMAIL,address:"new@example.com",allComponents:true,componentIds:[]}` | 202; PENDING row; confirmTokenHash (SHA-256) + expiresAt = now+7 d; exactly one confirmation email; no notifications | API/Int | AC10, FR-COM-04b |
| TC-SP-SUB-002 | Sign up selected components | | `allComponents:false, componentIds:[C-API]` | 202; PENDING with [C-API] | API | FR-COM-04b |
| TC-SP-SUB-003 | Confirm within 7 days | PENDING | `POST …/subscriptions/confirm {token}` at day 6 | 200; CONFIRMED; confirmedAt; manageTokenHash set; audit (masked) | API | AC10, §3.4 |
| TC-SP-SUB-004 | Confirm page reads token from fragment | email link `…/#/confirm#token=…` | open | Page posts token in body; success shown; token absent from request URL and CDN logs | E2E | §7.2 |
| TC-SP-SUB-005 | One-click unsubscribe POST (RFC 8058) | CONFIRMED | `POST …/subscriptions/unsubscribe?token=…` body `List-Unsubscribe=One-Click` | 200; row deleted; `SuppressionEntry(reason USER)`; audit masked | API | AC13, E8 |
| TC-SP-SUB-006 | Unsubscribe via page | | `#/unsubscribe#token=…` | 200 result shown | E2E | §8.2 |
| TC-SP-SUB-007 | Unsubscribe idempotent | already unsubscribed | repeat POST | 200; no change; no error | API | AC13 |
| TC-SP-SUB-008 | Manage: read selection | CONFIRMED | `GET …/subscriptions/me` with `X-Subscription-Token` | 200; allComponents/componentIds | API | §7.2 |
| TC-SP-SUB-009 | Manage: change selection | | `PUT …/subscriptions/me {allComponents:false,componentIds:[C-DB]}` | 200; stored; later notifications follow new selection | API | §7.2 |
| TC-SP-SUB-010 | Re-signup PENDING re-sends confirmation | PENDING | sign up again | 202; new confirmation email; Assumption: new token (old invalid) | API | §3.4 |
| TC-SP-SUB-011 | Re-signup EXPIRED | EXPIRED | sign up | 202; new PENDING cycle; confirmation sent | API | §3.4 |
| TC-SP-SUB-012 | Re-signup after unsubscribe | suppressed address | sign up | 202; confirmation sent despite suppression (person asked); confirm removes suppression entry | API | §3.4, E8 |
| TC-SP-SUB-013 | Admin lists subscribers | | `GET …/subscribers?channel=EMAIL&state=CONFIRMED&q=sub-` | 200 paged; counts per state (PENDING/CONFIRMED/EXPIRED) + suppressed count | API | §7.1 |
| TC-SP-SUB-014 | Admin removes subscriber | CONFIRMED | `DELETE …/subscribers/{id}` | Row deleted; SuppressionEntry reason ADMIN; audit masked | API | §7.1, E8 |
| TC-SP-SUB-015 | Subscribers free and unlimited on Free | `ORG-F` | 10,000 sign-ups | All accepted (subject to rate limits) | Int | §11.1 |
| TC-SP-SUB-016 | Subscriber UI | `/status-page/subscribers` | | Counts by state/channel, suppressed count, search, remove | UI | §8.1 |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SUB-020 | Confirmed address signs up again | CONFIRMED | sign up same address | 202 identical body/headers/timing; no email sent | API | AC11, §3.4 |
| TC-SP-SUB-021 | Confirm after 7 days | PENDING, clock +7 d +1 s | confirm | 410 `TOKEN_EXPIRED`; not confirmed | API | AC10 |
| TC-SP-SUB-022 | Unconfirmed gets no notifications | `sub-p` PENDING | publish update affecting all | No email to sub-p | Int | AC10, §3.4 |
| TC-SP-SUB-023 | Expired gets no notifications | `sub-x` EXPIRED | publish | No email | Int | §3.4 |
| TC-SP-SUB-024 | Both allComponents and componentIds | | `allComponents:true, componentIds:[C-API]` | Assumption: 400 for invalid body (xor) — note: must not enable enumeration | API | §3.1 xor |
| TC-SP-SUB-025 | Neither allComponents nor componentIds | | `allComponents:false, componentIds:[]` | 400 | API | §3.1 |
| TC-SP-SUB-026 | Invalid email | | `address:"not-an-email"` | 400 (Assumption) | API | §3.1 |
| TC-SP-SUB-027 | SMS/WEBHOOK channel in MVP | MVP build | `channel:SMS` | 400 (email only, D8) | API | D8 |
| TC-SP-SUB-028 | Tampered confirm token | | flip one char | Rejected (Assumption 404/410 with generic error); no state change | API | NFR-06 |
| TC-SP-SUB-029 | Random/garbage manage token | | `X-Subscription-Token: abc` | 401/404 (Assumption); no data | API | §7.2 |
| TC-SP-SUB-030 | Viewer/Responder lists subscribers | `RSP` | GET subscribers | 403 | API | §7.1 Admin |
| TC-SP-SUB-031 | Unknown siteKey | | POST subscriptions to `/public/status-pages/nope/…` | Assumption 404 — Gap G-20: may leak which keys exist; harmless since siteKey is public | API | §7.2 |
| TC-SP-SUB-032 | Rate limit per IP | | > configured N sign-ups/min from one IP | 429 (Assumption) ; no extra emails | API | §7.2 |
| TC-SP-SUB-033 | Rate limit per address | | repeated sign-ups for same address from many IPs | Limited; confirmation emails capped | API | §7.2 |
| TC-SP-SUB-034 | CORS from foreign origin | | preflight from `https://evil.example` | No `Access-Control-Allow-Origin` for it; browser blocks | API | §7.2 |
| TC-SP-SUB-035 | Component ids of another page | | componentIds from ORG-F page | 400 | API | §3.1 |
| TC-SP-SUB-036 | MVP: API down | API stopped | open `#/subscribe`, submit | Form shows "Subscriptions are temporarily unavailable. Please try again later."; rest of page works | E2E | AC14, E6 |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SUB-040 | Address case variants | `Sub-A@Example.com` CONFIRMED as `sub-a@example.com` | sign up `SUB-A@EXAMPLE.COM` | Treated as same address after normalisation (Assumption); 202 no email; Gap G-21 on normalisation rules | Unit/API | §3.1 normalised |
| TC-SP-SUB-041 | Whitespace around address | | `"  new@example.com "` | Trimmed (Assumption) | Unit | §3.1 |
| TC-SP-SUB-042 | Enumeration by response | CONFIRMED vs new vs PENDING vs suppressed | compare status, body, headers, latency | Indistinguishable (always 202; timing within tolerance) | API/Sec | §7.2, §3.4 |
| TC-SP-SUB-043 | Confirm token reuse | CONFIRMED | POST confirm with same token | Gap G-22: unspecified (200 idempotent vs 410); must not re-create or leak | API | §3.4 |
| TC-SP-SUB-044 | Confirm at exactly 7 d | expiresAt == now | confirm | Boundary per "≤7 days": accepted (Assumption) | Unit | §3.4 |
| TC-SP-SUB-045 | Old token after re-send | PENDING, re-signup issued new token | confirm with old token | Gap: old token validity unspecified | API | §3.4 |
| TC-SP-SUB-046 | Unsubscribe with expired/unknown token | | POST unsubscribe random token | 200 (idempotent, no enumeration) — Assumption | API | §7.2 |
| TC-SP-SUB-047 | Concurrent sign-ups same address | | 2 parallel POSTs | One row (unique page,channel,address); ≤1 or 2 confirmations; both 202 | Int | §3.1 |
| TC-SP-SUB-048 | Tokens stored only as hashes | | inspect DB | No plaintext token; SHA-256 hashes; token 256-bit random | Int/Sec | §3.1, NFR-06 |
| TC-SP-SUB-049 | Tokens in fragment only | | confirm/unsubscribe/manage links in emails | Fragment form `#token=`; except RFC 8058 POST URL uses `?token=` | Unit | §7.2 |
| TC-SP-SUB-050 | Manage: change to invalid selection | | `PUT me {allComponents:false,componentIds:[]}` | 400 | API | §3.1 xor |
| TC-SP-SUB-051 | Same address on two orgs' pages | | sign up on SK1 and SK2 | Independent rows; suppression per page | Int | §3.1 unique per page |
| TC-SP-SUB-052 | Unicode / IDN email | | `user@exämple.com` | Gap: validation rules unspecified | Unit | §3.1 |
| TC-SP-SUB-053 | Email provider down at sign-up | `StatusEmailSender` throws | sign up | Still 202; confirmation retried (Assumption); Gap G-23 | Int | §4.2 |

### 2.11 Delivery feedback and subscriber retention (FDBK)

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-FDBK-001 | Hard bounce unsubscribes | `sub-a` CONFIRMED | `recordFeedback(id, HARD_BOUNCE, t, "m1")` | Row deleted; SuppressionEntry reason HARD_BOUNCE; next publish sends nothing to sub-a; audit masked | Int | AC21, §3.4 |
| TC-SP-FDBK-002 | Complaint unsubscribes | | `COMPLAINT` | Row deleted; reason COMPLAINT | Int | AC21 |
| TC-SP-FDBK-003 | Three soft bounces in a row | | SOFT_BOUNCE ×3 (m1,m2,m3) | After 3rd: row deleted; reason HARD_BOUNCE | Int | AC22 |
| TC-SP-FDBK-004 | Delivered resets soft count | | SOFT, SOFT, DELIVERED, SOFT, SOFT | Still CONFIRMED; softBounceCount = 2 | Int | AC22 |
| TC-SP-FDBK-005 | Soft bounce increments | | SOFT ×1 | softBounceCount = 1 | Unit | §3.4 |
| TC-SP-FDBK-006 | No plaintext after unsubscribe | | unsubscribe by user | DB contains only HMAC-SHA-256 `addressHash` (server key); no plain address in any statuspage table | Int | AC24, E8 |
| TC-SP-FDBK-007 | EXPIRED deleted after 30 days | token expired at T | daily job at T+30 d | Row deleted | Int | AC24, E8 |
| TC-SP-FDBK-008 | Outgoing emails carry SubscriberId metadata | | send notification | Provider metadata includes SubscriberId | Int | §4.1 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-FDBK-020 | Repeated feedback idempotent | FDBK-001 done | same `providerMessageId` again | No change, no extra audit | Int | AC21, §4.1 |
| TC-SP-FDBK-021 | Same soft bounce twice | | SOFT m1, SOFT m1 | Count = 1 | Int | §4.1 idempotent |
| TC-SP-FDBK-022 | Nothing sent to suppressed address | suppressed | publish updates | No email | Int | E8 |
| TC-SP-FDBK-023 | EXPIRED not deleted at 29 days | | job at T+29 d | Row kept | Int | E8 |
| TC-SP-FDBK-024 | Suppression has no plain address | | inspect SuppressionEntry | pageId, channel, addressHash, reason, suppressedAt only | Unit | §3.1 |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-FDBK-040 | Feedback for already deleted subscriber | row deleted | HARD_BOUNCE for that id | No error; no-op (Assumption) ; Gap G-24 | Int | §4.1 |
| TC-SP-FDBK-041 | Feedback out of order | DELIVERED(t2) arrives before SOFT(t1) | | Gap G-25: "in a row" by arrival or by `at`; record | Int | §3.4 |
| TC-SP-FDBK-042 | Duplicate suppression entry | already suppressed (USER), then HARD_BOUNCE | | Unique (page,channel,addressHash) kept; Assumption: reason unchanged | Int | §3.1 |
| TC-SP-FDBK-043 | Hard bounce on PENDING confirmation email | PENDING | HARD_BOUNCE | Row deleted, suppressed (Assumption) | Int | §3.4 |
| TC-SP-FDBK-044 | PENDING → EXPIRED transition | PENDING past expiresAt | daily job / read | State EXPIRED (Gap G-26: mechanism unspecified) | Int | §3.4 |
| TC-SP-FDBK-045 | HMAC key rotation | rotate server key | re-signup suppressed address | Gap: suppression lookup across keys unspecified | Int | §3.1 |

### 2.12 Notification fan-out (NOTIF)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-NOTIF-001 | Selected-component subscriber gets matching incident | `sub-b` {C-API} | publish update with [C-API] | sub-b receives email | Int | AC12 |
| TC-SP-NOTIF-002 | Selected-component subscriber skips others | `sub-b` {C-API} | publish update [C-DB] | No email to sub-b | Int | AC12 |
| TC-SP-NOTIF-003 | All-components subscriber gets all | `sub-a` | publish [C-DB] | sub-a receives | Int | AC12 |
| TC-SP-NOTIF-004 | List-Unsubscribe headers | | any notification | `List-Unsubscribe` (URL) and `List-Unsubscribe-Post: List-Unsubscribe=One-Click`; `StatusEmail.listUnsubscribeUrl/PostUrl` set | Int | AC13, RFC 8058 |
| TC-SP-NOTIF-005 | Email format | | | HTML + plain-text alternative; semantic HTML; links to incident page resolve | Int | §8.3 |
| TC-SP-NOTIF-006 | Idempotency key per (update, subscriber) | | retry send | Same `idempotencyKey`; provider dedupes | Unit | §4.2 |
| TC-SP-NOTIF-007 | Async batched fan-out | 10,000 subscribers | publish | Publish returns without waiting; all receive in batches | Int/NFR | NFR-05 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-NOTIF-020 | No email for component state change alone | | manual state change without update | Gap G-27: FR-COM-04b says "new incidents and updates"; Assumption: no email | Int | FR-COM-04b |
| TC-SP-NOTIF-021 | No email for drafts/pending | | create draft, submit for approval | No email | Int | §3.3 |
| TC-SP-NOTIF-022 | Email provider down | sender throws | publish | Gap G-23: retry policy unspecified; Assumption: retried with same idempotency key; no duplicate on recovery | Int | §4.2 |
| TC-SP-NOTIF-023 | No email content beyond public data | | inspect email | No internal title, IncidentId, severity, responders | Int | §3.1 |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-NOTIF-040 | Update adds component mid-incident | PI [C-DB]; sub-b {C-API} | publish update [C-DB,C-API] | Gap G-28: match on update vs PI components; Assumption: sub-b gets this update | Int | AC12 |
| TC-SP-NOTIF-041 | Subscriber unsubscribes during fan-out | | unsubscribe between batches | Not sent after deletion (best effort) | Int | §3.4 |
| TC-SP-NOTIF-042 | Subscriber in multiple matching components | {C-API,C-WEB} | update [C-API,C-WEB] | Exactly one email | Int | AC12 |
| TC-SP-NOTIF-043 | Correction update notifies | | publish correction | Subscribers notified like any update (Assumption) | Int | E7 |

### 2.13 RSS/Atom, webhook and SMS subscribers [v1] (CHAN)

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-CHAN-001 | Atom/RSS feeds generated and valid | 60 updates + maintenance notices | build | `feed.atom` and `feed.rss` pass W3C feed validation; contain last 50 public updates and maintenance notices, newest first; `max-age=60` | Unit/E2E | AC17, FR-COM-04e |
| TC-SP-CHAN-002 | Feed links on subscribe page | | `#/subscribe` | Links to RSS and Atom | E2E | §8.2 |
| TC-SP-CHAN-003 | Webhook sign-up verified by 2xx | | sign up `channel:WEBHOOK, address:"https://hooks.example/x"` | 202; verification POST sent; on 2xx → CONFIRMED | Int | §3.4, AC17 |
| TC-SP-CHAN-004 | Webhook notification signed JSON | CONFIRMED webhook | publish | `StatusWebhookSender.post(url, json, signingSecretRef, idempotencyKey)`; JSON public fields only; signature verifiable | Contract | AC17, NFR-06 |
| TC-SP-CHAN-005 | SMS sign-up confirms by 6-digit code | allow-listed country number | sign up E.164; `POST …/subscriptions/sms/verify {subscriberId, code}` | SMS with 6-digit code; correct code → CONFIRMED | API | AC17, §3.4 |
| TC-SP-CHAN-006 | SMS notification | CONFIRMED SMS | publish | `StatusSmsSender.send(e164, text, idempotencyKey)` | Int | FR-COM-04e |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-CHAN-020 | SMS country not allowed | number outside allow-list | sign up SMS | 400 `SMS_COUNTRY_NOT_SUPPORTED`; no SMS | API | AC27, E9 |
| TC-SP-CHAN-021 | Wrong SMS code | | verify with wrong code | Rejected; stays PENDING (Gap G-29: attempts limit unspecified) | API | §3.4 |
| TC-SP-CHAN-022 | Webhook verification non-2xx | URL returns 500/timeout | sign up | Stays PENDING; no notifications | Int | §3.4 |
| TC-SP-CHAN-023 | Webhook URL not https | | `http://…` | 400 | API | §3.1 https URL |
| TC-SP-CHAN-024 | Webhook URL to internal network (SSRF) | | `https://169.254.169.254/`, `https://localhost` | Rejected (Assumption, NFR-06 OWASP); Gap G-30 | API/Sec | NFR-06 |
| TC-SP-CHAN-025 | Non-E.164 phone | | `0123 456` | 400 | API | §3.1 |
| TC-SP-CHAN-026 | Drafts not in feeds | | draft exists | Not in feeds | Unit | §4.3 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-CHAN-040 | Feed with exactly 50 / 51 items | | build | 50 items max | Unit | §4.3 |
| TC-SP-CHAN-041 | XML special chars in body | body with `& < > ]]>` | build feed | Escaped; feed still valid | Unit | AC17 |
| TC-SP-CHAN-042 | Same phone on two channels/pages | | sign up | Unique per (page, channel, address) | Int | §3.1 |
| TC-SP-CHAN-043 | SMS code reuse after confirm | | verify again | Rejected / no-op (Assumption) | API | §3.4 |

### 2.14 Edge sign-up queue when API is down [v1] (EDGE)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-EDGE-001 | Sign-up queued while API down | API stopped; edge function live | submit sign-up | 202 (same as normal); item in durable queue | E2E | AC26, E6 |
| TC-SP-EDGE-002 | Drain after recovery | EDGE-001 | start API; worker polls `SignupQueue.poll` | Each item processed like normal sign-up (rate limits, suppression check, double opt-in); confirmation email sent; `ack(queueMessageId)` | Int | AC26, §4.3 |
| TC-SP-EDGE-003 | Confirm/unsubscribe/manage not queued | API down | confirm via page | Error shown; not queued | E2E | §4.3 E6 |
| TC-SP-EDGE-004 | Queued item for CONFIRMED address | | drain | No email (same as SUB-020) | Int | AC11 |
| TC-SP-EDGE-005 | Worker crash before ack | | kill after processing, before ack | Item redelivered; no duplicate PENDING row; at most one extra confirmation (Assumption, Gap G-31) | Int | §4.2 |
| TC-SP-EDGE-006 | Queued item exceeds rate limit | many queued for same address | drain | Rate limit applied; excess dropped and acked | Int | §4.3 |
| TC-SP-EDGE-007 | Queued item for unknown siteKey | page deleted | drain | Acked and discarded (Assumption) | Int | §4.2 |
| TC-SP-EDGE-008 | Normal path when API up | API up | sign up | Edge forwards to API; no queue write | E2E | §4.3 |

### 2.15 Custom domain, branding and plan gating [v1] (DOM)

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-DOM-001 | Set custom domain | `ORG-P` | `PUT …/custom-domain {hostname:"status.example.com"}` | 200; `SiteHosting.requestCustomDomain` called; DNS records returned; DomainStatus PENDING_VERIFICATION | API | FR-COM-04c |
| TC-SP-DOM-002 | Check domain becomes ACTIVE | DNS set | `GET …/custom-domain` | `checkCustomDomain` → ACTIVE; TLS issued by CDN; page served on hostname with valid certificate | API/E2E | §4.2, NFR-06 |
| TC-SP-DOM-003 | Remove custom domain | ACTIVE | `DELETE …/custom-domain` | `unbind(SK1, host)`; full republish; subdomain still works | API | §7.1 |
| TC-SP-DOM-004 | Upload PNG logo ≤ 512 KB | | `PUT …/logo` 500 KB PNG | 200; logo in `summary.json` branding and index; full republish | API | §7.1, FR-COM-04c |
| TC-SP-DOM-005 | Upload SVG logo | | sanitised SVG | 200 | API | §7.1 |
| TC-SP-DOM-006 | Set brand colours passing contrast | | `PATCH {primaryColour, accentColour}` with ≥4.5:1 text / ≥3:1 UI | 200; preview shows colours; republish | API/UI | §3.1, §8.3 |
| TC-SP-DOM-007 | Settings UI shows DNS instructions, status and contrast check | | open settings | Shown | UI | §8.1 |
| TC-SP-DOM-008 | Downgrade to Free | ACTIVE domain + branding | consume `PlanChanged(Paid→Free)` | `SiteHosting.unbind` custom host; republish without branding; subdomain works; domain/branding data kept | Contract/E2E | AC18, §6 |
| TC-SP-DOM-009 | Re-upgrade restores | after DOM-008 | `PlanChanged(Free→Paid)` | Branding republished (plan change triggers snapshot); Gap G-32 whether custom domain auto re-binds | Contract | §6, §4.3 |
| TC-SP-DOM-010 | Free settings shows upsell | `ORG-F` | open settings | Plan upsell; domain/branding controls disabled | UI | §8.1 |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-DOM-020 | Custom domain on Free | `ORG-F` | PUT/GET/DELETE custom-domain | 403 `PLAN_REQUIRED` each; no SiteHosting call | API | AC1, §11.1 |
| TC-SP-DOM-021 | Logo on Free | `ORG-F` | PUT logo | 403 `PLAN_REQUIRED` | API | AC1 |
| TC-SP-DOM-022 | Branding colours on Free | `ORG-F` | PATCH colours | 403 `PLAN_REQUIRED` (Assumption; spec lists only domain/logo in AC1) | API | §3.1, §11.1 |
| TC-SP-DOM-023 | Logo > 512 KB | | 512 KB + 1 byte | 400; not stored | API | §7.1 |
| TC-SP-DOM-024 | Logo wrong type | | JPEG, GIF, PNG renamed `.svg` | 400 (content-type sniffed) | API | §7.1 |
| TC-SP-DOM-025 | SVG with script | hostile SVG | upload | Rejected or sanitised; no script in published asset | API/Sec | NFR-06 |
| TC-SP-DOM-026 | Low-contrast colours | | `#777777` on white text | 400; previous colours kept | Unit/API | §3.1, §8.3 |
| TC-SP-DOM-027 | Invalid colour format | | `"red"`, `#12345` | 400 | Unit | §3.1 |
| TC-SP-DOM-028 | Domain verification FAILED | DNS wrong | GET custom-domain | Status FAILED shown with DNS instructions; site not served on hostname | API/UI | §4.2 |
| TC-SP-DOM-029 | Responder sets domain | `RSP` | PUT custom-domain | 403 | API | §7.1 Admin |
| TC-SP-DOM-030 | Invalid hostname | | `"http://x"`, `"*.example.com"`, `"example"` | 400 (Assumption) | API | §7.1 |
| TC-SP-DOM-031 | Branding not published after downgrade | after DOM-008 | fetch summary/index | No logo, colours default | E2E | AC18, §3.1 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-DOM-040 | Hostname claimed by another org | | PUT same hostname | Gap G-33: uniqueness unspecified | API | §3.1 |
| TC-SP-DOM-041 | Hostname under Firebreak status apex or main-app domain | | `x.<status-apex>` | Gap: should be rejected | API | §4.3 |
| TC-SP-DOM-042 | Change hostname while PENDING_VERIFICATION | | PUT new hostname | Old setup unbound; new records returned | API | §4.2 |
| TC-SP-DOM-043 | TLS certificate expiry/renewal | ACTIVE | simulate renewal | Continuous TLS (TLS 1.2+); probe alerts on expiry | NFR | NFR-06 |
| TC-SP-DOM-044 | Contrast exactly 4.5:1 / 3:1 | | boundary colours | Accepted; 4.49:1 rejected | Unit | §8.3 |
| TC-SP-DOM-045 | Logo exactly 512 KB | | 524,288 bytes | Accepted | Unit | §7.1 |
| TC-SP-DOM-046 | PlanChanged redelivered | | same eventId | Idempotent: one unbind, one republish | Contract | common §2 |

### 2.16 Scheduled maintenance [v1] (MNT)

#### 2.16.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-MNT-001 | Schedule maintenance | `RSP` | `POST …/maintenances {title, body, componentIds:[C-DB], scheduledStart, scheduledEnd, autoSetComponentState:true}` | 201; SCHEDULED; `MaintenanceScheduled` event; audit; summary shows upcoming maintenance | API/Contract | FR-COM-04d, §3.5 |
| TC-SP-MNT-002 | Start with auto-state | MNT-001 | clock reaches start | IN_PROGRESS; C-DB UNDER_MAINTENANCE; `MaintenanceStateChanged`; `ComponentStateChanged` (actor System); snapshot | Int | AC16 |
| TC-SP-MNT-003 | End with auto-state | IN_PROGRESS | clock reaches end | COMPLETED; C-DB OPERATIONAL; appears in history month | Int | AC16 |
| TC-SP-MNT-004 | Manual change during window not overridden | IN_PROGRESS; RSP sets C-DB MAJOR_OUTAGE | end | C-DB stays MAJOR_OUTAGE | Int | AC16 |
| TC-SP-MNT-005 | Without auto-state | `autoSetComponentState:false` | start/end | States unchanged; maintenance shown active then completed | Int | §3.5 |
| TC-SP-MNT-006 | Cancel scheduled | SCHEDULED | `POST …/{id}/cancel` | CANCELLED; event; removed from upcoming | API | §3.5 |
| TC-SP-MNT-007 | Cancel in progress | IN_PROGRESS | cancel | CANCELLED (Gap G-34: auto-state reset on cancel unspecified) | API | §3.5 |
| TC-SP-MNT-008 | Complete early | IN_PROGRESS | `POST …/{id}/complete` | COMPLETED; auto-state reset to OPERATIONAL | API | §3.5 |
| TC-SP-MNT-009 | Post maintenance note | IN_PROGRESS | `POST …/{id}/updates {body}` | Update (time, body) added; published | API | §3.5 |
| TC-SP-MNT-010 | Edit scheduled maintenance | SCHEDULED | `PATCH …/{id}` new times | Updated; scheduler uses new times | API | §7.1 |
| TC-SP-MNT-011 | Viewer lists maintenances | `VWR` | GET | 200 | API | §7.1 |

#### 2.16.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-MNT-020 | start == end / start > end | | schedule | 400 | Unit/API | §3.1 start < end |
| TC-SP-MNT-021 | No components | | `componentIds:[]` | 400 | API | §3.1 ≥1 |
| TC-SP-MNT-022 | Viewer schedules | `VWR` | POST | 403 | API | §7.1 Responder |
| TC-SP-MNT-023 | Cancel completed | COMPLETED | cancel | 409 | API | §3.5 |
| TC-SP-MNT-024 | Complete scheduled (not started) | SCHEDULED | complete | 409 (Assumption: end early only from IN_PROGRESS) | API | §3.5 |
| TC-SP-MNT-025 | Maintenance in MVP build | MVP | POST maintenances | 404 / feature off | API | §11 |

#### 2.16.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-MNT-040 | Start time in the past | | schedule with start < now < end | Gap: immediate IN_PROGRESS vs 400 unspecified | API | §3.5 |
| TC-SP-MNT-041 | Overlapping maintenances on same component | M1 08–10, M2 09–11 auto-state | M1 ends at 10 | Gap G-35: C-DB reset to OPERATIONAL while M2 active? record | Int | §3.5 |
| TC-SP-MNT-042 | Scheduler missed tick (app down at start) | app down at start | app restarts | Transition applied on recovery (Assumption) | Int | §3.5 |
| TC-SP-MNT-043 | Incident during maintenance | IN_PROGRESS + INC-4 on S-DB | forPage | Suggestion DEGRADED; overall status reflects worst actual state | Unit | §3.1, §3.2 |
| TC-SP-MNT-044 | Time zones in schedule form | author TZ America/New_York | schedule | Stored UTC; public page shows viewer local + UTC | E2E | §8.2 |
| TC-SP-MNT-045 | Duplicate scheduler fire | | start fired twice | One transition, one event | Int | §3.5 |

### 2.17 Retention (RET)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-RET-001 | Default: public incidents kept indefinitely | no policy | 3 years of history | All months present | Int | NFR-11 |
| TC-SP-RET-002 | Retention policy applied | policy 1 year | `RetentionPolicyChanged` | Public incidents/history older than 1 year removed; files deleted + purged; republish | Contract/Int | §6, NFR-11 |
| TC-SP-RET-003 | Redelivered `RetentionPolicyChanged` | | same event twice | Idempotent | Contract | common §2 |
| TC-SP-RET-004 | Policy lengthened | 1 y → indefinite | | Already deleted data not restored (Assumption) | Int | §6 |

### 2.18 Security, access control, injection and audit (SEC)

#### 2.18.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SEC-001 | Role matrix | ADM/RSP/VWR | parametrised over every §7.1 endpoint | Allowed exactly at "Min role" and above; otherwise 403 | API | §7.1, common §3.5 |
| TC-SP-SEC-002 | Every write emits AuditEvent | | parametrised over all writes (page, component, state, draft, publish, discard, subscriber sign-up/confirm/unsubscribe/remove, feedback, maintenance, domain, logo) | One `AuditEvent` each with before/after | Int | AC20, NFR-07 |
| TC-SP-SEC-003 | Address masked in audit | | subscriber writes | `j***@example.com` style; no full address in before/after | Int | AC20, §5 |
| TC-SP-SEC-004 | Markdown sanitised at build time | body with hostile payloads | publish; load page | Rendered as text or removed; no script execution; `javascript:` links stripped | Unit/E2E | NFR-06 |
| TC-SP-SEC-005 | Component name/description and page name escaped | hostile payloads in names | publish; load page + noscript + email | No execution, escaped in HTML/JSON/email | E2E | NFR-06 |
| TC-SP-SEC-006 | `PublicUpdateBulkQuery` system-only [v1] | | call as user context | Rejected; system caller (`reporting` rebuild) succeeds, returns first public update per incident | Unit | §4.1, H4 |
| TC-SP-SEC-007 | Public endpoints need no auth | | POST subscriptions without session | 202 | API | §7.2 |
| TC-SP-SEC-008 | TLS on all hosts | subdomain + custom | TLS scan | TLS 1.2+ only | NFR | NFR-06 |

#### 2.18.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SEC-020 | Cross-tenant access on every endpoint | user of ORG-F | ids of ORG-P | 404/403; no data | API | common §3.5 |
| TC-SP-SEC-021 | Restricted incident not leaked by suggestions, panel, components list | `RSP-X` | all reads | INC-R never referenced | API | AC4, NFR-08 |
| TC-SP-SEC-022 | Session token not usable on public API to read subscribers | | GET via public path | Not available | API | §7.2 |
| TC-SP-SEC-023 | No public read API on main app | | probe `/api/v1/public/status-pages/{siteKey}` GET summary | 404/405 | API | §7.2 design decision |
| TC-SP-SEC-024 | Manage token cannot access other subscriber | token of sub-a | `PUT me` attempting sub-b id in body | Only sub-a affected | API | §7.2 |

#### 2.18.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-SP-SEC-040 | Billing seatless responder | paged user without seat, canEdit on incident | create/publish draft | Gap G-36: FR-ADM-06 vs "Min role Responder" | API | common §3.5 |
| TC-SP-SEC-041 | Public ids unguessable | | inspect publicIncidentId, siteKey | Random UUID/opaque, unrelated to IncidentId/orgId | Unit | §3.1 |
| TC-SP-SEC-042 | Error responses carry no internals | | trigger 400/404/500 on public API | `ApiError` with traceId; no stack trace | API | common §2 |
| TC-SP-SEC-043 | Token not logged | | confirm/unsubscribe flows | App logs and CDN logs free of raw tokens | Int | §7.2, NFR-06 |

---

## 3. Event contract tests (published + consumed)

### 3.1 Published (`com.firebreak.statuspage.api.events`)

| ID | Event | Check | Expected | Level | Ref |
|----|-------|-------|----------|-------|-----|
| TC-SP-EVT-001 | `ComponentStateChanged` | Schema | Fields orgId, pageId, componentId, componentName, from, to, reason, `@Nullable incidentId`, actor, occurredAt + `eventId`; implements `DomainEvent` (not `IncidentEvent`); pushed to web viewers | Contract | §5, common §2 |
| TC-SP-EVT-002 | `ComponentStateChanged` | Timeline consumption | Recorded by `timeline` only when `incidentId` non-null | Contract | §5, §13 #12 |
| TC-SP-EVT-003 | `PublicUpdatePublished` | Schema | All §5 fields; `audience = EXTERNAL_PUBLIC`; `firstUpdate` true only on first publish per public incident; `approvedBy` null when no approval; `approvalBypassed` [v1]; implements `IncidentEvent` (timelineVisible true); pushed | Contract | §5, AC6 |
| TC-SP-EVT-004 | `PublicUpdatePublished` | Downstream semantics | `comms` cadence not reset (E1); not counted as "first stakeholder update" (E10); `reporting` reads `firstUpdate=true` as own metric; `actions` completes checklist item | Contract | §5, E1, E10 |
| TC-SP-EVT-005 | `PublicUpdateSubmittedForApproval` [v1] | Schema | orgId, incidentId, updateId, approvalRef, authorId, actor, occurredAt; `IncidentEvent`; pushed | Contract | §5 |
| TC-SP-EVT-006 | `MaintenanceScheduled` [v1] | Schema | orgId, pageId, maintenanceId, title, componentIds, scheduledStart, scheduledEnd, actor, occurredAt; `DomainEvent`; not pushed | Contract | §5 |
| TC-SP-EVT-007 | `MaintenanceStateChanged` [v1] | Schema | orgId, pageId, maintenanceId, from, to, actor, occurredAt; not pushed | Contract | §5 |
| TC-SP-EVT-008 | `StatusPageSnapshotPublished` | Schema | orgId, pageId, version, publishedAt; pushed to admin UI | Contract | §5 |
| TC-SP-EVT-009 | `StatusPageSnapshotFailed` | Schema | orgId, pageId, version, attempts, errorSummary, occurredAt; pushed; errorSummary has no secrets | Contract | §5 |
| TC-SP-EVT-010 | `AuditEvent` | Every state change | entityType/entityId/action/before/after; addresses masked | Contract | §5, AC20 |
| TC-SP-EVT-011 | All events | Tenant + id | Every event has unique `eventId` and correct `orgId` | Contract | common §2 |
| TC-SP-EVT-012 | Negative: no event for drafts | Draft create/edit/discard | No `PublicUpdatePublished`; audit only | Contract | §3.3 |
| TC-SP-EVT-013 | `SnapshotRequested` internal | Not in `api.events` | Not consumable by other modules (ArchUnit / Modulith verify) | Contract | §4.3 |
| TC-SP-EVT-014 | Module dependencies | Modulith verify | statuspage depends only on common, admin, catalog, incident, comms; `pir` does not depend on statuspage; no dependency on integrations | Unit | §9, common §3.2 |

### 3.2 Consumed

| ID | Event (from) | Input | Expected | Level | Ref |
|----|--------------|-------|----------|-------|-----|
| TC-SP-EVT-020 | `IncidentDeclared`, `IncidentSeverityChanged`, `AffectedServicesChanged` (incident) | each | No writes, no snapshot; UI re-fetches suggestions | Contract | §6 |
| TC-SP-EVT-021 | `IncidentStateChanged` → Resolved (incident) | PI non-resolved | Flag "post a resolved update"; no auto-publish | Contract | §6 |
| TC-SP-EVT-022 | `IncidentStateChanged` → Resolved | no PI / PI already RESOLVED | No flag | Contract | §6 |
| TC-SP-EVT-023 | `ServiceArchived` (catalog) | see COMP-010/042/043/044 | Service removed from all components; components stay | Contract | §6 |
| TC-SP-EVT-024 | `ApprovalDecided` (comms) [v1] | APPROVED / BYPASSED / REJECTED, subjectType `statuspage.public-update` | See APPR-002/005/003; `isApproved` checked before publish | Contract | §6 |
| TC-SP-EVT-025 | `ApprovalCancelled` (comms) [v1] | pending update | DRAFT | Contract | §6 |
| TC-SP-EVT-026 | `PlanChanged` (admin) | downgrade / upgrade / seat-only change | Downgrade: unbind + republish (DOM-008); seat-only change with same plan: no unbind (Assumption) | Contract | §6 |
| TC-SP-EVT-027 | `RetentionPolicyChanged` (admin) | | See RET-002 | Contract | §6, NFR-11 |
| TC-SP-EVT-028 | Redelivery of any consumed event | same `eventId` twice | Idempotent (no double write/audit/snapshot) | Contract | common §2, §3.3 |
| TC-SP-EVT-029 | Out-of-order consumption | `IncidentSeverityChanged` arrives before `IncidentDeclared` | No error (no writes; suggestions computed on read from `incident.api`) | Contract | §3.2 |
| TC-SP-EVT-030 | Event for org with no status page | `ServiceArchived` / `PlanChanged` in org without page | No-op, no error | Contract | §6 |
| TC-SP-EVT-031 | Listener failure retried | listener throws once | Modulith registry re-delivers; eventual success | Int | common §3.3 |

---

## 4. Non-functional tests

| ID | Title | Method | Pass criterion | Ref |
|----|-------|--------|----------------|-----|
| TC-SP-NFR-001 | 99.99% monthly availability (design) | Architecture review: read path = CDN + object store only; multi-PoP CDN; stale-if-error 7 d | Review sign-off; no main-app/API dependency on read path | NFR-08a, §4.3, §10 |
| TC-SP-NFR-002 | 99.99% monthly availability (measured) | External synthetic probe of each status host (subdomain + custom domain [v1]) at ≤1 min interval for a month | Uptime ≥ 99.99% (≤ 4.38 min downtime/month); probe alerting independent of Firebreak paging | NFR-08a, NFR-12, §10 |
| TC-SP-NFR-003 | CDN independence: app + API + DB down | Stop all Firebreak services; load every public route, incl. cold cache from other PoP | All routes render last snapshot; only subscription form shows unavailable message (MVP) | AC8, AC14, NFR-08a |
| TC-SP-NFR-004 | Origin object store down | Block origin store; request cached files after max-age | Served stale (stale-if-error 604800 s) up to 7 days | §10, §4.3 |
| TC-SP-NFR-005 | Separate failure domains | DNS/NS lookup of status apex vs main-app apex | Different apex domain and DNS provider | NFR-01, §4.3 |
| TC-SP-NFR-006 | 500+ concurrent public viewers | k6: 1,000 VUs polling summary every 60 s + page loads | 0 requests reach app/API; CDN error rate < 0.1%; p95 TTFB < 500 ms (Assumption: no spec number) | NFR-05, §10 |
| TC-SP-NFR-007 | Publish-to-visible latency | 100 publishes, poll CDN | p95 ≤ 60 s | AC7, §4.3, NFR-03 |
| TC-SP-NFR-008 | Authoring push latency | Publish / state change; measure push receipt in second browser | < 2 s p95 for `ComponentStateChanged`, `PublicUpdatePublished`, `StatusPageSnapshot*` | NFR-03 |
| TC-SP-NFR-009 | Subscriber fan-out | 50,000 confirmed subscribers, publish | Async, batched; publish API latency unaffected (< 2 s); Gap G-37: no delivery-time target | NFR-05 |
| TC-SP-NFR-010 | axe on public routes | axe-core on `#/`, `#/incidents/{id}`, `#/history`, `#/subscribe`, `#/confirm`, `#/unsubscribe`, `#/manage`, `<noscript>` view; light + dark | 0 WCAG 2.1 AA violations | AC19, NFR-10 |
| TC-SP-NFR-011 | axe on authoring UI | `/status-page/*` routes and `IncidentStatusPagePanel` | 0 violations | AC19 |
| TC-SP-NFR-012 | Status without colour | Grayscale render + DOM check | Every component/incident status has icon + text label | AC19, §8.3 |
| TC-SP-NFR-013 | Keyboard and structure | Manual + automated: tab order, skip link, visible focus, landmarks, one `h1`, heading order, `lang` | All pass | §8.3 |
| TC-SP-NFR-014 | Live region | Change overall status, then change only an incident body | Polite `aria-live` announces only overall-status change | §8.3 |
| TC-SP-NFR-015 | Reduced motion | `prefers-reduced-motion: reduce` | No animations/transitions | §8.3 |
| TC-SP-NFR-016 | Reflow and zoom | 320 px width; 200% zoom | No loss of content/function; no horizontal scroll | §8.3, NFR-09 |
| TC-SP-NFR-017 | Accessible forms | Subscribe/manage forms with invalid input | Labelled fields; errors via `aria-describedby`; no CAPTCHA-only gate | §8.3 |
| TC-SP-NFR-018 | Accessible emails | Inspect confirmation + notification emails | Plain-text part, semantic HTML, contrast ≥ 4.5:1 | §8.3 |
| TC-SP-NFR-019 | Default theme contrast | Contrast audit light + dark | AA met | §8.3 |
| TC-SP-NFR-020 | Token strength | Generate 10^5 tokens | 256-bit random (CSPRNG), no collisions; stored hashed only | NFR-06, §10 |
| TC-SP-NFR-021 | DAST on public app + public API | OWASP ZAP baseline + active scan | No High/Medium findings (XSS, injection, CORS misconfig, open redirect) | NFR-06 |
| TC-SP-NFR-022 | Webhook signing [v1] | Verify signature with secret; tamper payload | Valid verifies; tampered fails | NFR-06, AC17 |
| TC-SP-NFR-023 | Authoring availability | Inherited from main app SLO | 99.95% monthly (main-app monitoring) | NFR-01, §10 |
| TC-SP-NFR-024 | Public API abuse | Load sign-up endpoint 10× configured limit | Rate-limited; no email flood; app healthy | §7.2 |

---

## 5. Acceptance criteria traceability

| AC | Summary | Test IDs |
|----|---------|----------|
| AC1 | Free: one page on subdomain; second create 409 (also Paid); custom domain/logo 403 `PLAN_REQUIRED` | PAGE-001, PAGE-020, PAGE-021, PAGE-040, DOM-020, DOM-021 |
| AC2 | Rank-1 incident → suggested MAJOR_OUTAGE; not applied until user applies | SUGG-001, SUGG-023, STATE-010 |
| AC3 | Rank 1 + rank 3 → MAJOR_OUTAGE; both Mitigated → OPERATIONAL | SUGG-005, SUGG-006 |
| AC4 | Restricted incident absent from suggestions for non-members | SUGG-020, SUGG-022, SEC-021 |
| AC5 | Draft pre-filled from comms; drafts never in CDN | DRAFT-001, DRAFT-020, SNAP-020 |
| AC6 | First publish creates exactly one PI; event with author + `EXTERNAL_PUBLIC`; timeline | PUB-001, PUB-002, PUB-003, PUB-004, PUB-041, EVT-003 |
| AC7 | CDN files contain update ≤ 60 s p95; no internal data | PUB-008, PUB-028, SNAP-014, NFR-007 |
| AC8 | App/API stopped → page shows last state, incidents, history | SITE-008, NFR-003 |
| AC9 | Upload failure: previous snapshot live, retries, admin error after 3 | SNAP-021, SNAP-022, SNAP-023 |
| AC10 | One confirmation email; no notification until confirmed; link expires 7 d (410) | SUB-001, SUB-003, SUB-021, SUB-022, SUB-044 |
| AC11 | Confirmed address re-signup → same 202, nothing sent | SUB-020, SUB-042, EDGE-004 |
| AC12 | Component-A subscriber only gets A; all-components gets all | NOTIF-001, NOTIF-002, NOTIF-003, NOTIF-042 |
| AC13 | List-Unsubscribe + Post headers; one POST unsubscribes; idempotent | NOTIF-004, SUB-005, SUB-007 |
| AC14 | MVP API down → form unavailable message, rest works | SUB-036, NFR-003 |
| AC15 | [v1] Approval on Paid → 202; nothing public until approved; rejection returns draft with comment | APPR-001, APPR-002, APPR-003, APPR-020 |
| AC16 | [v1] Auto-state maintenance start/end, unless changed manually | MNT-002, MNT-003, MNT-004 |
| AC17 | [v1] Feeds validate; webhooks signed JSON; SMS confirm by code | CHAN-001, CHAN-003, CHAN-004, CHAN-005, NFR-022 |
| AC18 | [v1] Downgrade: custom domain stops, branding removed, subdomain works | DOM-008, DOM-031 |
| AC19 | axe: no AA violations on public routes + authoring panel; status readable without colour | NFR-010, NFR-011, NFR-012 |
| AC20 | Every write → AuditEvent; addresses masked | SEC-002, SEC-003, EVT-010 |
| AC21 | Hard bounce/complaint → row deleted, suppression with reason, no more email; repeat no-op | FDBK-001, FDBK-002, FDBK-020, FDBK-022 |
| AC22 | 3 soft bounces unsubscribe; delivery resets | FDBK-003, FDBK-004 |
| AC23 | PATCH/DELETE published → 409; correction new draft; first unchanged on CDN | DRAFT-028, DRAFT-029, PUB-009, PUB-010 |
| AC24 | After unsubscribe only hashed suppression; EXPIRED deleted after 30 d | FDBK-006, FDBK-007, FDBK-023 |
| AC25 | [v1] SEV1 IC bypass → 200, `approvalBypassed=true`, comms records; non-IC/SEV2 → 403 | APPR-005, APPR-006, APPR-021, APPR-022 |
| AC26 | [v1] API down: edge sign-up 202 queued; confirmation after recovery | EDGE-001, EDGE-002 |
| AC27 | [v1] SMS outside allow-list → 400 `SMS_COUNTRY_NOT_SUPPORTED` | CHAN-020 |

**Coverage: 27 / 27 acceptance criteria mapped (IDs above omit the `TC-SP-` prefix).**

---

## 6. Requirement traceability

| Requirement / decision | Test IDs (prefix `TC-SP-`) |
|------------------------|----------------------------|
| FR-COM-04 (page, components↔services, incidents, history, publish from incident) | PAGE-001, COMP-001…010, PUB-001…015, SITE-001…003, SNAP-009 |
| FR-COM-04a (manual states; suggestion from services + severity, never auto-applied) | STATE-001…011, SUGG-001…047 |
| FR-COM-04b (email, double opt-in, one-click unsubscribe, all/selected) | SUB-001…053, NOTIF-001…043, FDBK-001…045 |
| FR-COM-04c [v1] (custom domain, branding, paid) | DOM-001…046 |
| FR-COM-04d [v1] (scheduled maintenance) | MNT-001…045, SUGG-014, SUGG-015 |
| FR-COM-04e [v1] (RSS/Atom, webhook, SMS) | CHAN-001…043 |
| FR-COM-03 (external templates) | DRAFT-001, DRAFT-009, DRAFT-030, DRAFT-041 |
| FR-COM-05 [v1] (approval) | APPR-001…046 |
| FR-COM-07 (separate audiences) | DRAFT-020, PUB-028, EVT-004 |
| FR-COM-08 (timestamped, on timeline with author/audience) | PUB-002, PUB-003, EVT-003 |
| FR-COM-09 [Later] | Not tested (out of scope) |
| FR-DEC-03 (configurable severities → rank mapping) | SUGG-010, SUGG-011, PAGE-007, PAGE-045, PAGE-046 |
| FR-DEC-07 / NFR-08 (restricted incidents) | SUGG-020…022, DRAFT-022, DRAFT-023, PUB-024, PUB-028, PUB-047, STATE-024, STATE-044, SEC-021 |
| NFR-01 (separate failure domains, authoring 99.95%) | NFR-005, NFR-023 |
| NFR-03 (push < 2 s; publish ≤ 60 s) | NFR-007, NFR-008, SNAP-014 |
| NFR-05 (scale) | NFR-006, NFR-009, COMP-046, SUGG-046, NOTIF-007 |
| NFR-06 (security) | SUB-048, SEC-004, SEC-005, DOM-025, CHAN-024, NFR-020…022 |
| NFR-07 (audit) | SEC-002, SEC-003, EVT-010 |
| NFR-08a (static/CDN, 99.99%) | SNAP-001…047, SITE-008, NFR-001…004 |
| NFR-09 (mobile/responsive) | NFR-016, SITE-044 |
| NFR-10 (WCAG 2.1 AA) | NFR-010…019, DOM-006, DOM-026, DOM-044 |
| NFR-11 (retention) | RET-001…004, FDBK-007 |
| NFR-12 (independent monitoring) | NFR-002 |
| §11.1 plans (Free: one subdomain page, unlimited subscribers; Paid: domain, branding, approvals) | PAGE-001, PAGE-020, PAGE-021, SUB-015, DOM-020…022, APPR-024, PUB-015 |
| D3 (status page MVP; domain/maintenance/approvals Phase 2) | MNT-025, phase tags throughout |
| D8 (email only in MVP) | SUB-027, CHAN-* [v1] |
| A5 (one page per org, every plan) | PAGE-020, PAGE-021, PAGE-040, PAGE-003 |
| E1 (public update does not reset cadence) | EVT-004 |
| E3 (approval rules, SEV1 IC bypass) | APPR-005, APPR-006, APPR-021, APPR-022, APPR-044, APPR-046 |
| E6 (sign-up while API down) | SUB-036, EDGE-001…008 |
| E7 (published immutable; correction) | DRAFT-028, DRAFT-029, PUB-009…011, PUB-022, PUB-026, APPR-041 |
| E8 (retention: expired 30 d, hashed suppression) | SUB-012, SUB-014, FDBK-006, FDBK-007, FDBK-023, FDBK-024 |
| E9 (SMS country allow-list) | CHAN-020 |
| E10 (public update not first stakeholder update) | EVT-004 |
| H4 (bulk-read API for reporting rebuild) | SEC-006 |
| Spec §13 #8 (statuspage owns component↔service mapping) | COMP-001…010, EVT-014 |

---

## 7. Gaps, ambiguities and assumptions

| # | Topic | Gap / ambiguity | Assumption used in tests | Tests |
|---|-------|-----------------|--------------------------|-------|
| G-01 | Error codes | Only `PLAN_REQUIRED`, `TOKEN_EXPIRED`, `SMS_COUNTRY_NOT_SUPPORTED` named; exception→HTTP mapping lives in `firebreak-app` and is not written down | 400/403/404/409 per exception class; `code` asserted non-empty | all negatives |
| G-02 | Rate limits | Status code and limits for public endpoints not specified ("limits in config") | 429 | SUB-032, SUB-033, NFR-024 |
| G-03 | Slug rules | Regex allows leading/trailing/double hyphens and reserved words (`www`, `api`) invalid as DNS labels | Record behaviour | PAGE-042 |
| G-04 | Slug change | Whether old subdomain is unbound/redirected | Old host unbound | PAGE-043 |
| G-05 | Mapping completeness | Behaviour when `severityStateMapping` lacks a rank | Fall back to default rule | PAGE-045 |
| G-06 | Component delete | Deleting a component referenced by published incidents/history/maintenance | Blocked or kept in history | COMP-040 |
| G-07 | Component delete vs subscribers | Subscriber left with empty selection breaks xor invariant | Record | COMP-041 |
| G-08 | Name uniqueness case | Case sensitivity of component name uniqueness | Record | COMP-045 |
| G-09 | Restricted existence leak | 403 vs 404 when a non-member references a restricted incident | 404 preferred | STATE-024, DRAFT-022 |
| G-10 | Same-state set | Event/audit when from == to | Record | STATE-040 |
| G-11 | `incident.api` unavailable | Component list behaviour without suggestions | Record | SUGG-047 |
| G-12 | Discard twice | Idempotent vs 409 | Record | DRAFT-033 |
| G-13 | Template variables | Comms external templates could pre-fill internal data (title) into body | Author edits; preview is WYSIWYG | DRAFT-041 |
| G-14 | Draft concurrency | Optimistic locking not specified | Record | DRAFT-044 |
| G-15 | `bypassReason` when approval not required | Ignored vs 400 | Record | PUB-029 |
| G-16 | Editing PENDING_APPROVAL | Not specified whether allowed | Content hash protects | APPR-043 |
| G-17 | Plan downgrade with pending approvals | Pending updates' fate unspecified | Record | APPR-045 |
| G-18 | CDN purge failure | Retry/failure semantics for `purge` | Record | SNAP-027 |
| G-19 | Retries after 3rd failure | "after 3 failures publish Failed" — unclear if retries stop or continue to 5 min cap | Record | SNAP-041 |
| G-20 | Unknown siteKey on public API | Response not specified | 404 | SUB-031 |
| G-21 | Email normalisation | Case folding, trimming, plus-addressing, IDN rules for uniqueness/HMAC unspecified | Lower-case + trim | SUB-040, SUB-041, SUB-052 |
| G-22 | Confirm token reuse / tampering | Response for reused or invalid (not expired) token not specified; only 410 for expired | Generic error, no state change | SUB-028, SUB-043, SUB-045 |
| G-23 | Email provider down | Retry policy for confirmation/notification sends not specified | Retried with same idempotency key | SUB-053, NOTIF-022 |
| G-24 | Feedback for deleted subscriber | Not specified | No-op | FDBK-040 |
| G-25 | Soft bounce ordering | "3 in a row" by arrival vs `at` timestamp | Record | FDBK-041 |
| G-26 | PENDING → EXPIRED | Mechanism (job vs lazy) not specified | Daily job | FDBK-044 |
| G-27 | Notification triggers | Whether component state changes without an update, maintenance notices [v1], and corrections notify email subscribers | Only published updates notify | NOTIF-020, NOTIF-043 |
| G-28 | Component matching | Per-component filter uses update's componentIds or public incident's | Update's componentIds | NOTIF-040 |
| G-29 | SMS code | Code expiry and attempt limits | Record | CHAN-021 |
| G-30 | Webhook SSRF | No rule against private/internal targets | Should be rejected | CHAN-024 |
| G-31 | Queue redelivery | Exactly-once vs at-least-once processing of `SignupQueue` | At-least-once, idempotent row | EDGE-005 |
| G-32 | Re-upgrade | Whether custom domain re-binds automatically after Free→Paid | Record | DOM-009 |
| G-33 | Hostname uniqueness | Same custom hostname across orgs | Should be rejected | DOM-040 |
| G-34 | Cancel in progress | Auto-state reset on cancel of IN_PROGRESS maintenance | Same as end | MNT-007 |
| G-35 | Overlapping maintenances | Auto-state reset while another window active | Record | MNT-041 |
| G-36 | Seatless responders | FR-ADM-06 (billing never blocks) vs "Min role Responder" for public updates | Record | SEC-040 |
| G-37 | Fan-out SLO | No delivery-time target for subscriber notifications | None set | NFR-009 |
| G-38 | Branding colours on Free | AC1 names only custom domain and logo returning `PLAN_REQUIRED` | Colours also 403 | DOM-022 |
| G-39 | Default component state | Initial state on create not stated | OPERATIONAL | COMP-001 |
| G-40 | Time zone of history months | `yyyy-mm` bucketing in UTC vs page/org time zone | UTC | SNAP-043 |
| G-41 | Body length unit | 5,000 "chars": UTF-16 units vs code points vs grapheme clusters | Code points | DRAFT-043 |
| G-42 | `reason` field limits | No max length for component state reason | Record | STATE-043 |
| G-43 | Re-open semantics | Whether `resolvedAt` is cleared on re-open | Cleared | PUB-007 |
