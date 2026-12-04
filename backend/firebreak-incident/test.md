# firebreak-incident — Test Plan

**Module:** `firebreak-incident` (`com.firebreak.incident`) **Source:** specs.md (module), requirement.md v0.3 **Status:** Draft **Date:** 2026-12-03

---

## 1. Scope and approach

### 1.1 Under test

- `Incident` aggregate (§3.1): attributes, invariants 1–5, per-org `number`, `falseAlarm`, `closedWithoutPir`, `reopenCount`, `externalLinks`, optimistic locking.
- Declaration from web, Slack and API (`IncidentDeclarationService.declare`, FR-DEC-01) and the `IncidentDeclared` payload that drives FR-DEC-04 side effects.
- State machine §3.6: every allowed row, every rejected pair, re-open from `RESOLVED` and from `POST_INCIDENT_REVIEW` (L1), "Resolved — false alarm" (C3), "Close without PIR" and `pirRequired` (C5, L4), `pir`-only entry points `startReview` / `close`.
- Details, severity, affected services (FR-CTX-01 services part), visibility (FR-DEC-07, B7), key-timestamp correction (FR-DOC-04, §3.7).
- `IncidentAccess` (`canView` / `canEdit` / `requireView` / `requireEdit`), `IncidentMember` and every source, break-glass join (B6), seatless `PAGED` edit rights (FR-ADM-06), 404-not-403 for invisible incidents (NFR-08), cross-org isolation.
- `Alert` entity and `TriageService.ingest` rules 1–3; triage items from alerts and from "Report a problem" (C2); promote / merge / dismiss; "all alerts resolved" (C1); service pick at promotion (D4).
- `AlertSeverityMapping` and `suggestedSeverityId` (C4, v1).
- Org config: `SeverityDefinition` (incl. `pirRequired`), `IncidentType`, seeding on `OrganisationCreated`.
- Query services (`get`, `findByNumber`, `list`), `findSimilarOpen` (v1), `IncidentLinkService`, `AlertQueryService`, `IncidentBulkQuery` (v1), `AuditVisibilityFilter` SPI implementation.
- REST API §7, `ApiError` bodies, events published §5 and consumed §6, `AuditEvent` on every write (NFR-07).
- Frontend `features/incident/` (§8) at E2E/UI level.

### 1.2 Out of scope (tested only at the contract boundary)

- Alert webhook endpoints, vendor payload parsing, applying `catalog` alert match rules to fill `IngestAlert.serviceIds`, Slack `/incident declare` parsing and Slack user mapping (`integrations`). Here `integrations` is a test caller of the `api`.
- Slack channel / video bridge creation, paging, IC assignment (`integrations`, `people`): only that `IncidentDeclared` / `IncidentMember*` / `IncidentVisibilityChanged` carry the right data, and that their failure never rolls back incident writes.
- PIR document lifecycle (`pir`), TTx computation and `acknowledgedAt` (`timeline`, decision C7), MTTx exclusion of false alarms (`reporting`), impact summary storage (`context`): only the fields this module supplies.
- Push relay to browsers (`app`): only which events are marked Push (§5) and the end-to-end latency NFR.
- Seat counting and billing (`admin`); TLS, KMS, data residency (platform).

### 1.3 Test levels

| Level | Meaning in this plan | Tooling (indicative) |
|-------|----------------------|----------------------|
| Unit | Domain logic in isolation: state machine guard table, invariants, timestamp ordering, `IncidentAccess` decision table, suggested-severity resolver, `pirRequired` rule | JUnit 5, fixed `java.time.Clock` |
| Integration | Module services with persistence, Spring Modulith event publication (after commit), listeners, stubs for `admin.api` / `catalog.api` | `@ApplicationModuleTest`, `Scenario` / `PublishedEvents`, Testcontainers PostgreSQL |
| API | REST §7: role checks, `IncidentAccess`, status codes, `ApiError {code, message, details[], traceId}`, `version` handling | MockMvc / RestAssured |
| Contract | Shape and firing rules of published events; consumed `OrganisationCreated`; `api` calls made by `integrations`, `people`, `pir` | Event record assertions, consumer-driven contract tests |
| E2E/UI | `IncidentListPage`, `DeclareIncidentDialog`, `IncidentShell`, `IncidentHeader`, `MembersDialog`, `BreakGlassDialog`, `KeyTimestampsCard`, `ReportProblemDialog`, `TriageInboxPage`, settings components | Playwright, axe-core |
| NFR | Latency, scale, security, resilience/degraded mode, audit, accessibility | k6/Gatling, OWASP ZAP, axe, ArchUnit |

### 1.4 Test ID scheme

`TC-INC-<AREA>-NNN`. Within an area: 001–019 positive, 020–039 negative, 040+ edge.

| Area | Covers |
|------|--------|
| DEC | Declaration (FR-DEC-01, FR-DEC-04 payload, invariants 1–2, 4) |
| LC | Lifecycle state machine §3.6 (non re-open rows), optimistic locking |
| REO | Re-open (from `RESOLVED`, from `POST_INCIDENT_REVIEW`, L1) and "Resolved — false alarm" (C3) |
| CWP | `pirRequired`, `isPirRequired`, "Close without PIR" (C5, L4) |
| UPD | Title/type, severity change, affected services, visibility (B7) |
| TS | Key timestamps set automatically and corrected (FR-DOC-04, §3.7, invariant 4) |
| ACC | `IncidentAccess`, restricted visibility leakage on every read path, cross-org (NFR-08, FR-ADM-04, FR-ADM-06) |
| MEM | `IncidentMember`, invite / remove, `PAGED` / `ROLE_ASSIGNED` from `people` |
| BG | Break-glass join (B6) |
| ALR | Alert ingest rules 1–3, `AlertQueryService` (FR-DEC-02, FR-CTX-03 data) |
| TRI | "Report a problem" (C2), triage inbox list / detail, `allAlertsResolved` (C1) |
| PRO | Promote (§3.6, D4, C4) |
| MRG | Merge |
| DIS | Dismiss |
| MAP | Alert severity mapping and suggested severity (C4) [v1] |
| SEV | Severity definitions config (FR-DEC-03, FR-ADM-01, C5) |
| TYP | Incident types config (FR-DEC-06, FR-ADM-01) |
| SEED | Seeding on `OrganisationCreated` |
| QRY | Query / list / by-number |
| DUP | Duplicate detection (FR-DEC-05) [v1] |
| LNK | `IncidentLinkService` external links |
| BLK | `IncidentBulkQuery` (H4) [v1] |
| AUD | `AuditEvent` and `AuditVisibilityFilter` |
| UI | Frontend §8 |
| EVT | Event contract tests (§3 of this plan) |
| NFR | Non-functional tests (§4 of this plan) |

### 1.5 Test data and fixtures

| Fixture | Description |
|---------|-------------|
| Clock | Injected fixed `Clock`, default `2026-12-03T10:00:00Z`; tests advance it explicitly. No `Instant.now()` (common §2). |
| Orgs | `OrgA` (Free plan, 5 responder seats), `OrgB` (Paid plan). `OrgC` created during seeding tests. |
| Users (OrgA) | `adminA` (Admin), `admin2A` (Admin, never a member of restricted fixtures), `respA`, `resp2A` (Responder), `viewA` (Viewer), `pagedV` (Viewer, added as `PAGED` where stated), `roleV` (Viewer, added as `ROLE_ASSIGNED` where stated), `provU` (provisional Viewer created from email when paged, decision A7, no seat), `resp6A` (6th Responder on Free plan, over seat limit). |
| Users (OrgB) | `adminB` (Admin), `respB` (Responder). |
| API keys | `keyA` (OrgA API key, no seat, decision A3). |
| Severities (OrgA) | Seeded `SEV1` critical rank 1 `pirRequired=true`, `SEV2` major rank 2 `true`, `SEV3` moderate rank 3 `false`, `SEV4` minor rank 4 `false`; `SEVX` custom archived. OrgB has its own seeded set. |
| Types (OrgA) | Seeded Outage, Security (`defaultVisibility=RESTRICTED`), Data loss, Degraded performance; `TypeArch` archived; `Outage.defaultSeverityId=SEV2` where stated. |
| Services | `svc1`, `svc2` in OrgA catalog; `svcB` in OrgB; `svcGhost` unknown id; `catalog.api` stub. |
| Incidents (OrgA) | `I-std`: STANDARD, `INVESTIGATING`, SEV2, declared by `respA` at 09:00, `INC-7`. `I-res`: RESTRICTED, `INVESTIGATING`, SEV1, members `respA` (DECLARER), `viewA` (INVITED), `INC-8`. `I-closed`: `CLOSED` SEV3. `I-declined`: `DECLINED` triage item. |
| Triage items (OrgA) | `T-alert`: `DETECTED`, `triageOrigin=ALERT`, alert `a1` (GRAFANA, fingerprint `fp-1`, FIRING, `firstSeenAt=09:58`, labels `severity=critical`, services `{svc1}`). `T-report`: `DETECTED`, `triageOrigin=REPORT`, `reportedBy=viewA`, `detectedAt=09:45`, no services. |
| Stubs | `admin.api` (org role, user exists in org), `catalog.api` (service exists, names), failing/slow listener standing in for `integrations` and `people`, `pir` caller of `startReview` / `close` / `isPirRequired`. |
| Event capture | Spring Modulith `PublishedEvents` for domain events and `AuditEvent`; push relay spy in `app` for NFR tests. |

Conventions in expected results: "409" = `ConflictException` → HTTP 409 with `ApiError`; "400" = `ValidationException`; "403" = `ForbiddenException`; "404" = `NotFoundException`. "No events" means no domain event and no `AuditEvent`. "Assumption:" marks an expected result that is a reasonable reading of the spec, not stated by it (see §7).

---

## 2. Test cases

### 2.1 Declaration (DEC)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-DEC-001 | Responder declares with only title and severity | OrgA last number 7; `respA`; clock 10:00Z | POST `/incidents` `{title:"Checkout 500s", severityId:SEV2}` | 201; `state=DECLARED`; `number=8`; `detectedAt=declaredAt=10:00Z`; `declaredBy=respA`; `declarationSource=WEB`; `visibility=STANDARD`; `typeId=null`; `affectedServiceIds=[]`; `reopenCount=0`; `falseAlarm=false`; member `respA` source `DECLARER`; exactly one `IncidentDeclared` with every §5 field; `AuditEvent` CREATED | API | §12 Decl-1; FR-DEC-01; §3.6 row 1 |
| TC-INC-DEC-002 | Admin declares with every optional field | `adminA` | POST `{title, severityId:SEV1, typeId:Outage, affectedServiceIds:[svc1,svc2], visibility:STANDARD, detectedAt:09:40Z, impactSummary:"EU checkout down"}` | 201; all values stored; `detectedAt=09:40Z`, `declaredAt=10:00Z`; `IncidentDeclared` has `typeId`, `affectedServiceIds`, `impactSummary`, `detectedAt=09:40Z`, `declaredAt=10:00Z` | API | FR-DEC-01; §4 `DeclareIncident`; §5 |
| TC-INC-DEC-003 | Numbers are sequential per org | OrgA last number 8 | Declare twice | Numbers 9 then 10; responses show them; `GET /incidents/by-number/10` resolves | Integration | §3.1 `number` |
| TC-INC-DEC-004 | Number sequence is independent per org | OrgA at 10; OrgB has none | `adminB` declares in OrgB | OrgB incident gets its own first number (Assumption: 1); OrgA's next is still 11 | Integration | §3.1; §10 index `(orgId, number)` |
| TC-INC-DEC-005 | Type "Security" without visibility gives `RESTRICTED` | Seeded Security type | POST `{title, severityId:SEV2, typeId:Security}` | 201; `visibility=RESTRICTED`; `IncidentDeclared.visibility=RESTRICTED`; `respA` (DECLARER) can GET it; `admin2A` gets 404 | API | §12 Decl-5; FR-DEC-07; §3.4 |
| TC-INC-DEC-006 | Type with STANDARD default and no visibility gives `STANDARD` | Outage type | POST with `typeId:Outage` | `visibility=STANDARD` | Unit | §3.1 `visibility` |
| TC-INC-DEC-007 | No type, explicit `RESTRICTED` | — | POST `{title, severityId:SEV3, visibility:RESTRICTED}` | `visibility=RESTRICTED`; only `respA` can view | API | FR-DEC-07 |
| TC-INC-DEC-008 | Declare from Slack via `integrations` | `integrations` stub mapped Slack user to `respA` | `declare(cmd{source:SLACK, declaredBy:respA, ...})` | `DECLARED`; `declarationSource=SLACK`; `IncidentDeclared.source=SLACK`, `declaredBy=respA`; actor recorded on events | Integration | FR-DEC-01; §13 assumptions |
| TC-INC-DEC-009 | Declare from public API | Caller authenticated for API use as `respA` | POST `/incidents` | 201; `declarationSource=API` (Assumption: API auth channel distinguishes API from WEB; see §7) | API | FR-DEC-01; common §3.6 |
| TC-INC-DEC-010 | `IncidentDeclared` carries rank and empty alert list for manual declaration | — | Declare SEV3 | `severityRank=3`; `alertIds=[]`; `number` and `title` match response | Contract | §5 |
| TC-INC-DEC-011 | Declarer can immediately view and edit a restricted incident | — | Declare RESTRICTED; GET; PATCH title | 200 both; `canView`/`canEdit` true for declarer | API | §3.2; §3.6 row 1 |
| TC-INC-DEC-012 | Response does not wait for side effects | `integrations` and `people` listeners each sleep 10 s | POST `/incidents` | 201 in < 1 s; listeners run after commit | Integration | §10 FR-DEC-01 row; NFR-01/02 |
| TC-INC-DEC-013 | Incident page data available right after declaration | — | Declare, then GET `/incidents/{id}` | 200 with `number`, `title`, severity, state, `externalLinks=[]` (links appear later via `IncidentLinkService`) | API | FR-DEC-04 (incident page) |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-DEC-020 | Viewer without a page cannot declare | `viewA` | POST valid body | 403 `ApiError {code, message, details, traceId}`; no incident row; no number consumed; no events | API | §12 Decl-2; §7 |
| TC-INC-DEC-021 | Viewer who is `PAGED` on another incident still cannot declare | `pagedV` is PAGED member of `I-std` | POST valid body | 403 (Assumption: PAGED edit rights are per incident, not org-wide) | API | §3.2; FR-ADM-06 |
| TC-INC-DEC-022 | Provisional paged user cannot declare | `provU` | POST valid body | 403 | API | decision A7; §7 |
| TC-INC-DEC-023 | Missing title | `respA` | `{severityId:SEV2}` | 400; `details` names `title`; no events | API | §3.1 `title` |
| TC-INC-DEC-024 | Empty or whitespace-only title | — | `title:""`; `title:"   "` | 400 both (Assumption: blank counts as empty) | API | §3.1 |
| TC-INC-DEC-025 | Title of 201 chars | — | 201 × "a" | 400 | API | §3.1 |
| TC-INC-DEC-026 | Missing severity | — | `{title}` | 400 | API | FR-DEC-01; invariant 1 |
| TC-INC-DEC-027 | Archived severity | `SEVX` archived | `severityId:SEVX` | 400; nothing persisted | API | §12 Decl-3; invariant 2 |
| TC-INC-DEC-028 | Severity of another org | OrgB's SEV1 id | POST as `respA` | 400 (Assumption: invalid reference, not 404) ; nothing persisted | API | invariant 2 |
| TC-INC-DEC-029 | Unknown severity id | random UUID | POST | 400 | API | invariant 2 |
| TC-INC-DEC-030 | Archived type | `TypeArch` | POST with `typeId:TypeArch` | 400 | API | invariant 2 |
| TC-INC-DEC-031 | Type of another org | OrgB type id | POST | 400 | API | invariant 2 |
| TC-INC-DEC-032 | Unknown or foreign service | — | `affectedServiceIds:[svcGhost]`; `[svcB]` | 400; `details` lists the bad ids | API | §3.1 `affectedServiceIds`; FR-CTX-01 |
| TC-INC-DEC-033 | `detectedAt` in the future | clock 10:00Z | `detectedAt:10:05Z` | 400 | API | invariant 4 |
| TC-INC-DEC-034 | Invalid visibility value | — | `visibility:"SECRET"` | 400 | API | §3.1 |
| TC-INC-DEC-035 | Malformed ids or JSON | — | `severityId:"abc"`; truncated JSON body | 400 `ApiError`; no stack trace or class names in `message` | API | common §3.6 |
| TC-INC-DEC-036 | `declaredBy` not a user of the org | `integrations` passes a UserId from OrgB | `declare(...)` | `ValidationException` (Assumption); nothing persisted | Integration | §6 `admin.api` user exists |
| TC-INC-DEC-037 | Severity omitted although type has a default severity | `Outage.defaultSeverityId=SEV2` | `{title, typeId:Outage}` | 400 — the default only pre-selects in the form (Assumption) | API | §3.4 `defaultSeverityId` |
| TC-INC-DEC-038 | Unauthenticated request | No session, no key | POST `/incidents` | 401 (Assumption: no `FirebreakException` for it, see §7); no events | API | common §3.6 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-DEC-040 | Title length boundaries | — | Title of 1 char; of exactly 200 chars | 201 both | API | §3.1 |
| TC-INC-DEC-041 | Unicode title at the limit | — | 200 chars incl. emoji (surrogate pairs), RTL text, combining marks | Stored and returned byte-identical; Assumption on counting unit (see §7) | API | §3.1 |
| TC-INC-DEC-042 | HTML / script in title | — | `title:"<img src=x onerror=alert(1)>"` | Stored as text; JSON-escaped in response; UI renders literal text (no script runs) | API / E2E | NFR-06 |
| TC-INC-DEC-043 | `detectedAt` equal to now | clock 10:00:00.000Z | `detectedAt:10:00:00.000Z` | 201; `detectedAt=declaredAt` | Unit | invariant 4 |
| TC-INC-DEC-044 | `detectedAt` with a non-UTC offset | — | `"2026-12-03T15:20:00+05:30"` | Stored as `09:50:00Z`; response in ISO-8601 UTC | API | common §3.6 |
| TC-INC-DEC-045 | `detectedAt` far in the past across a DST change | clock 2026-12-03 | `detectedAt:2026-10-25T00:30:00Z` | 201; ordering invariant holds | Unit | invariant 4 |
| TC-INC-DEC-046 | Duplicate service ids in request | — | `[svc1, svc1]` | Stored once; `IncidentDeclared.affectedServiceIds=[svc1]` | Unit | §3.1 `Set` |
| TC-INC-DEC-047 | Empty service list | — | `affectedServiceIds:[]` | 201; empty set | API | FR-DEC-01 |
| TC-INC-DEC-048 | Concurrent declarations | — | 20 parallel POSTs in OrgA | 20 incidents; all numbers distinct and consecutive (Assumption: no gaps, see §7) | Integration | §3.1 `number` |
| TC-INC-DEC-049 | Explicit `STANDARD` on Security type | — | `{typeId:Security, visibility:STANDARD}` | `STANDARD` (Assumption: explicit value overrides type default) | API | §3.1 `visibility` |
| TC-INC-DEC-050 | Double submit of the same body | — | POST same body twice | Two incidents (no idempotency key in spec; see §7) | API | FR-DEC-01 |
| TC-INC-DEC-051 | Free-plan org over its seat limit | OrgA Free; `resp6A` is a 6th Responder | POST as `resp6A` | 201 — incident checks org role only; billing never blocks | API | req §11.1; FR-ADM-06 |
| TC-INC-DEC-052 | Slack down at declaration | `integrations` listener throws on `IncidentDeclared` | POST from web | 201 in < 1 s; incident committed; event publication stays incomplete in the registry for retry; no rollback | Integration | §12 Decl-4; NFR-01/02; common §3.3 |
| TC-INC-DEC-053 | Declaration with many services | 1,000 services in OrgA catalog | POST with all 1,000 | 201; p95 < 1 s; event lists all 1,000 | NFR | NFR-05 |
| TC-INC-DEC-054 | Type with default severity pre-fills only in UI | `Outage.defaultSeverityId=SEV2` | API declare with `typeId:Outage, severityId:SEV4` | `severityId=SEV4` (explicit value kept) | API | §3.4 |

### 2.2 Lifecycle state machine (LC)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-LC-001 | `DECLARED → INVESTIGATING` by Responder | Incident `DECLARED` v1, SEV2, STANDARD | POST `/incidents/{id}/transitions` `{to:INVESTIGATING, version:1}` | 200; `state=INVESTIGATING`; `version=2`; `IncidentStateChanged{from:DECLARED, to:INVESTIGATING, reopened:false, severityId:SEV2, visibility:STANDARD, falseAlarm:false, pirRequired:true, closedWithoutPir:false}`; `AuditEvent` before/after | API | §3.6 active→active; §5 |
| TC-INC-LC-002 | Forward moves among active states | Incident in each active state | `DECLARED→IDENTIFIED`, `INVESTIGATING→IDENTIFIED`, `IDENTIFIED→MITIGATED`, `DECLARED→MITIGATED` | 200 each; one event each | API | §3.6 |
| TC-INC-LC-003 | Backward move `IDENTIFIED → INVESTIGATING` | `IDENTIFIED` | `{to:INVESTIGATING}` | 200; event `from:IDENTIFIED, to:INVESTIGATING, reopened:false` | API | §3.6 design decision |
| TC-INC-LC-004 | Backward move to `DECLARED` | `INVESTIGATING` | `{to:DECLARED}` | 200 (active → active, literal reading); `number`, `declaredAt` unchanged (see §7) | API | §3.6 |
| TC-INC-LC-005 | `MITIGATED` sets `mitigatedAt` when null | `IDENTIFIED`, `mitigatedAt=null`; clock 11:00Z | `{to:MITIGATED}` | `mitigatedAt=11:00Z` | Unit | §3.6 "Sets mitigatedAt if null" |
| TC-INC-LC-006 | Second `MITIGATED` does not overwrite | `mitigatedAt=11:00Z`; moved back to `INVESTIGATING` at 11:10 | At 11:20 `{to:MITIGATED}` | `mitigatedAt` stays 11:00Z | Unit | §3.6 |
| TC-INC-LC-007 | `INVESTIGATING → RESOLVED` sets `mitigatedAt = resolvedAt` | `INVESTIGATING`, `mitigatedAt=null`; clock 12:00Z | `{to:RESOLVED}` | `resolvedAt=12:00Z`; `mitigatedAt=12:00Z` | API | §12 LC-2; §3.6 |
| TC-INC-LC-008 | `MITIGATED → RESOLVED` keeps `mitigatedAt` | `mitigatedAt=11:00Z` | At 12:00 `{to:RESOLVED}` | `mitigatedAt=11:00Z`; `resolvedAt=12:00Z` | Unit | §3.6 |
| TC-INC-LC-009 | `DECLARED → RESOLVED` directly | `DECLARED` | `{to:RESOLVED}` | 200; both `mitigatedAt` and `resolvedAt` = now | API | §3.6 active→RESOLVED |
| TC-INC-LC-010 | Admin can transition | `adminA`, STANDARD incident | `{to:IDENTIFIED}` | 200 | API | §3.2 `canEdit` |
| TC-INC-LC-011 | `PAGED` Viewer can transition | `pagedV` PAGED member of `I-std` | `{to:IDENTIFIED}` | 200 | API | §12 Acc-2; FR-ADM-06 |
| TC-INC-LC-012 | `pir` starts review | `RESOLVED` SEV1 | `IncidentLifecycleService.startReview(id)` | `state=POST_INCIDENT_REVIEW`; `IncidentStateChanged{from:RESOLVED, to:POST_INCIDENT_REVIEW}`; `AuditEvent` | Integration | §3.6; §4 |
| TC-INC-LC-013 | `pir` closes after publish | `POST_INCIDENT_REVIEW`; clock 15:00Z | `close(id)` | `state=CLOSED`; `closedAt=15:00Z`; `closedWithoutPir=false`; `IncidentStateChanged{to:CLOSED, closedWithoutPir:false}` | Integration | §12 LC-7; §3.6 |
| TC-INC-LC-014 | `pir` may start a review for a non-required incident | `RESOLVED` SEV3 | `startReview(id)` | `POST_INCIDENT_REVIEW` | Integration | §3.6 PIR rule |
| TC-INC-LC-015 | Each allowed §3.6 row succeeds for its listed actor | Parameterised over every row (declare, ingest, report, promote, dismiss, merge, active↔active, →MITIGATED, →RESOLVED, re-open ×2, startReview, close, closeWithoutPir) | Run each with its actor | Success with the documented effect for each row | Integration | §12 LC-1 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-LC-020 | Every other from/to pair returns 409 | Parameterised over all 9 × 9 `IncidentState` pairs minus allowed rows | REST transition (and api `transition`) | 409; `state` and `version` unchanged; no events | API | §12 LC-1; §3.6 "anything else" |
| TC-INC-LC-021 | Same-state transition | `INVESTIGATING` | `{to:INVESTIGATING}` | 409 ("any **other** active") | API | §3.6 |
| TC-INC-LC-022 | REST transition to `POST_INCIDENT_REVIEW` | `RESOLVED` | `{to:POST_INCIDENT_REVIEW}` | 409 | API | §3.6; §7 |
| TC-INC-LC-023 | REST transition to `CLOSED` | `RESOLVED` SEV3 | `{to:CLOSED}` | 409 (must use close-without-pir) | API | §12 LC-7 |
| TC-INC-LC-024 | `RESOLVED → DECLARED` | `RESOLVED` | `{to:DECLARED, reason:"x"}` | 409 | API | §3.6 |
| TC-INC-LC-025 | Re-open from review to anything but `INVESTIGATING` | `POST_INCIDENT_REVIEW` | `{to:IDENTIFIED}`, `{to:MITIGATED}`, `{to:RESOLVED}` with reason | 409 each | API | §3.6 L1 |
| TC-INC-LC-026 | Any transition from `CLOSED` | `I-closed` | Every target | 409 | API | invariant 3 |
| TC-INC-LC-027 | Any transition from `DECLINED` | `I-declined` | Every target | 409 | API | invariant 3 |
| TC-INC-LC-028 | REST transition to `DETECTED` or `DECLINED` | Active incident | `{to:DETECTED}`; `{to:DECLINED}` | 409 | API | §3.6 |
| TC-INC-LC-029 | `startReview` when not `RESOLVED` | `INVESTIGATING`; `CLOSED` | `startReview(id)` | `ConflictException`; no events | Integration | §4 |
| TC-INC-LC-030 | `close` when not in review | `RESOLVED` | `close(id)` | `ConflictException`; `closedAt` stays null | Integration | §4 |
| TC-INC-LC-031 | Viewer (not paged) transitions a standard incident | `viewA`, `I-std` | `{to:IDENTIFIED}` | 403 (can view, cannot edit) | API | §3.2 |
| TC-INC-LC-032 | Non-member Admin transitions a restricted incident | `admin2A`, `I-res` | `{to:IDENTIFIED}` | 404 | API | §3.2 404-not-403 |
| TC-INC-LC-033 | Stale `version` | Current v3 | `{to:IDENTIFIED, version:2}` | 409; no change | API | invariant 5 |
| TC-INC-LC-034 | Missing `version` | — | `{to:IDENTIFIED}` | 400 (Assumption) | API | §7 "Writes send version" |
| TC-INC-LC-035 | Unknown target value | — | `{to:"FIXED"}` | 400 | API | §3.6 |
| TC-INC-LC-036 | `startReview` / `close` are not exposed over REST | — | POST `/incidents/{id}/start-review`, `/incidents/{id}/close` | 404/405; state unchanged | API | §4 rationale; §7 |
| TC-INC-LC-037 | Transition on another org's incident | `adminB` | POST transition on `I-std` id | 404 | API | NFR-08 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-LC-040 | Two users change state with the same `version` | `respA`, `resp2A` both read v4 | Both POST transitions in parallel | One 200 (v5); the other 409; exactly one `IncidentStateChanged` | Integration | §12 LC-6; invariant 5 |
| TC-INC-LC-041 | Reason optional on normal transitions | `INVESTIGATING` | `{to:IDENTIFIED}` without reason | 200; event `reason=null` (Assumption: only re-open requires it) | API | §3.6 |
| TC-INC-LC-042 | Very long reason | — | 10,000-char reason | Spec gives no limit; record actual behaviour (see §7) | API | §3.6 |
| TC-INC-LC-043 | Mitigate and resolve at the same instant | Clock frozen | `{to:MITIGATED}` then `{to:RESOLVED}` | `mitigatedAt == resolvedAt` accepted (≤) | Unit | invariant 4 |
| TC-INC-LC-044 | REST transition on a triage item | `T-alert` | `{to:DECLARED}` | 409 (Assumption: promote is the only way out of `DETECTED`, see §7) | API | §3.6 |
| TC-INC-LC-045 | INVITED Viewer member of restricted incident | `viewA` INVITED on `I-res` | `{to:IDENTIFIED}` | 403 (can view, cannot edit) | API | §3.2 table |
| TC-INC-LC-046 | Event carries current severity and visibility | Severity changed to SEV1 and visibility to RESTRICTED before the transition | `{to:IDENTIFIED}` | `IncidentStateChanged.severityId=SEV1`, `visibility=RESTRICTED` | Contract | §5 |
| TC-INC-LC-047 | `MITIGATED → INVESTIGATING` keeps or clears `mitigatedAt` | `mitigatedAt=11:00Z` | `{to:INVESTIGATING}` | Spec silent; record behaviour (see §7) | Unit | §3.6 |
| TC-INC-LC-048 | Transition on archived severity incident | Incident's severity archived after declaration | `{to:RESOLVED}` | 200; severity kept (invariant 2 applies only "at the time they are set") | Integration | invariant 2 |

### 2.3 Re-open and "Resolved — false alarm" (REO)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-REO-001 | Re-open `RESOLVED → INVESTIGATING` with reason | `RESOLVED`; `mitigatedAt=11:00Z`, `resolvedAt=12:00Z`, `reopenCount=0` | `{to:INVESTIGATING, reason:"errors back", version}` | 200; `resolvedAt=null`; `mitigatedAt=null`; `reopenCount=1`; `IncidentStateChanged{reopened:true, reason:"errors back"}`; `AuditEvent.before` holds old timestamps | API | §12 LC-3; §3.6 |
| TC-INC-REO-002 | Re-open `RESOLVED → IDENTIFIED` | As above | `{to:IDENTIFIED, reason}` | `resolvedAt` and `mitigatedAt` cleared; `reopenCount=1` | API | §3.6 |
| TC-INC-REO-003 | Re-open `RESOLVED → MITIGATED` keeps `mitigatedAt` | As above | `{to:MITIGATED, reason}` | `resolvedAt=null`; `mitigatedAt=11:00Z`; `reopenCount=1` | Unit | §3.6 "unless target is MITIGATED" |
| TC-INC-REO-004 | Re-open during review (L1) | `POST_INCIDENT_REVIEW`, PIR draft exists in `pir` stub | `{to:INVESTIGATING, reason}` | `state=INVESTIGATING`; `reopenCount+1`; `resolvedAt`, `mitigatedAt` cleared; `IncidentStateChanged{from:POST_INCIDENT_REVIEW, reopened:true}`; incident makes no call to `pir` (draft untouched) | Integration | §12 LC-4; L1 |
| TC-INC-REO-005 | Several re-opens | — | resolve → re-open, three times | `reopenCount=3`; three events with `reopened:true` | Integration | §3.1 `reopenCount` |
| TC-INC-REO-006 | Resolve again after re-open | Re-opened to `INVESTIGATING` | At 13:00 `{to:RESOLVED}` | `resolvedAt=13:00Z`; `mitigatedAt=13:00Z` (null before) | Unit | §3.6 |
| TC-INC-REO-007 | Resolve with false-alarm flag | `INVESTIGATING` SEV2 | `{to:RESOLVED, falseAlarm:true}` | `falseAlarm=true`; `IncidentStateChanged{falseAlarm:true, pirRequired:false}` | API | §12 LC-8; C3; L4 |
| TC-INC-REO-008 | Re-open clears false alarm | `RESOLVED`, `falseAlarm=true` | `{to:INVESTIGATING, reason}` | `falseAlarm=false`; event `falseAlarm:false` | API | §12 LC-8 |
| TC-INC-REO-009 | Resolve without flag | `INVESTIGATING` | `{to:RESOLVED}` | `falseAlarm=false` | Unit | C3 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-REO-020 | Re-open without reason | `RESOLVED` | `{to:INVESTIGATING}` | 400; state, `reopenCount` unchanged; no events | API | §12 LC-3 |
| TC-INC-REO-021 | Re-open with blank reason | `RESOLVED` | `reason:"   "` | 400 (Assumption) | API | §3.6 |
| TC-INC-REO-022 | Re-open from review without reason | `POST_INCIDENT_REVIEW` | `{to:INVESTIGATING}` | 400 | API | §3.6 L1 |
| TC-INC-REO-023 | `falseAlarm=true` with a non-`RESOLVED` target | Active | `{to:MITIGATED, falseAlarm:true}`; `{to:INVESTIGATING, falseAlarm:true}` | 400 each | API | §12 LC-8; §4 |
| TC-INC-REO-024 | `falseAlarm=true` on a re-open | `RESOLVED` | `{to:INVESTIGATING, reason, falseAlarm:true}` | 400 | API | §4 `transition` |
| TC-INC-REO-025 | Re-open from `CLOSED` | `I-closed` | `{to:INVESTIGATING, reason}` | 409 | API | invariant 3 |
| TC-INC-REO-026 | Viewer re-opens | `viewA` | re-open with reason | 403 | API | §3.6 `canEdit` |
| TC-INC-REO-027 | Re-open with stale version | — | old version | 409 | API | invariant 5 |
| TC-INC-REO-028 | `falseAlarm` on the api with `to=MITIGATED` | — | `transition(id, MITIGATED, null, true, v)` | `ValidationException` | Unit | §4 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-REO-040 | `falseAlarm:false` sent with a non-resolve target | Active | `{to:IDENTIFIED, falseAlarm:false}` | 200 (Assumption: only `true` is invalid; see §7) | API | C3 |
| TC-INC-REO-041 | False alarm re-opened then resolved normally | SEV1 resolved as false alarm, re-opened | `{to:RESOLVED}` | `falseAlarm=false`; `pirRequired:true` in event | Contract | C3; C5 |
| TC-INC-REO-042 | Re-open after timestamps were corrected | `resolvedAt` corrected to 11:50Z | Re-open | `resolvedAt=null`; corrected value kept in `AuditEvent.before` | Integration | §3.6 "Earlier values stay in audit" |
| TC-INC-REO-043 | Review → re-open → resolve again | Re-opened from review, SEV1 | `{to:RESOLVED}` | `IncidentStateChanged{to:RESOLVED, pirRequired:true, reopened:false}`; `pir` must not create a second PIR (boundary; see §7) | Contract | L1; C5 |
| TC-INC-REO-044 | Re-open at the same instant as resolve | Clock frozen | resolve then re-open | Both succeed; `reopenCount=1` | Unit | §3.6 |
| TC-INC-REO-045 | Re-open of restricted incident by INVITED Responder member | `respA` member of `I-res` (resolved) | Re-open with reason | 200 | API | §3.2 |

### 2.4 PIR rule and "Close without PIR" (CWP)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-CWP-001 | Close a `RESOLVED` SEV3 without PIR | SEV3 `pirRequired=false`; clock 13:00Z | POST `/incidents/{id}/close-without-pir` `{note:"minor blip", version}` | 200; `state=CLOSED`; `closedAt=13:00Z`; `closedWithoutPir=true`; `IncidentStateChanged{from:RESOLVED, to:CLOSED, pirRequired:false, closedWithoutPir:true}`; `AuditEvent` | API | §12 LC-9; C5 |
| TC-INC-CWP-002 | Close a `RESOLVED` SEV4 without note | SEV4 | `{version}` | 200; `CLOSED` | API | §7 `note?` |
| TC-INC-CWP-003 | Close a SEV1 false alarm without PIR | SEV1 resolved with `falseAlarm=true` | close-without-pir | 200; `CLOSED`; `closedWithoutPir=true` | API | §12 LC-11; C3; L4 |
| TC-INC-CWP-004 | `isPirRequired` truth table | SEV1 not FA; SEV1 FA; SEV2; SEV3; SEV4 | `isPirRequired(id)` | true; false; true; false; false | Unit | §3.6 PIR rule; L4 |
| TC-INC-CWP-005 | Admin turns PIR on for SEV3 | Admin PUT SEV3 `pirRequired:true`; `RESOLVED` SEV3 incident | `isPirRequired`; close-without-pir | true; 409 | Integration | C5 "current severity" |
| TC-INC-CWP-006 | Admin turns PIR off for SEV1 | SEV1 `pirRequired:false` | close-without-pir on `RESOLVED` SEV1 | 200 | Integration | C5 |
| TC-INC-CWP-007 | Severity lowered after resolve | `RESOLVED` SEV1 → PUT severity SEV3 | close-without-pir | 200 | API | C5 "current severity" |
| TC-INC-CWP-008 | `pirRequired` in `RESOLVED` event | SEV1 / SEV3 incidents | Resolve each | Events `pirRequired:true` / `false` | Contract | §5; §13 `pir` assumption |
| TC-INC-CWP-009 | Defaults and per-severity change | New org | GET severities; Admin PUT SEV2 `pirRequired:false` | SEV1, SEV2 true, SEV3, SEV4 false; after PUT SEV2 false; `SeverityDefinitionsChanged{change:UPDATED}` | API | §12 LC-12 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-CWP-020 | PIR-required incident | `RESOLVED` SEV1, not FA | close-without-pir | 409; stays `RESOLVED`; no events | API | §12 LC-10 |
| TC-INC-CWP-021 | Not `RESOLVED` | `INVESTIGATING` SEV3 | close-without-pir | 409 | API | §7 |
| TC-INC-CWP-022 | In review, non-required | `POST_INCIDENT_REVIEW` SEV3 | close-without-pir | 409 (only `pir` closes from review) | API | §3.6 PIR rule |
| TC-INC-CWP-023 | Already closed | `I-closed` | close-without-pir | 409 | API | invariant 3 |
| TC-INC-CWP-024 | Viewer / non-member | `viewA` on standard; `admin2A` on restricted | close-without-pir | 403; 404 | API | §3.2 |
| TC-INC-CWP-025 | Stale version | — | old version | 409 | API | invariant 5 |
| TC-INC-CWP-026 | Severity raised after resolve | `RESOLVED` SEV3 → PUT severity SEV1 | close-without-pir | 409 | API | C5 |
| TC-INC-CWP-027 | Closed through `pir` only path also for SEV1 | `RESOLVED` SEV1 | `startReview`, then `close` | `CLOSED`; `closedWithoutPir=false` | Integration | §12 LC-10 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-CWP-040 | Race between `pir.startReview` and user close | `RESOLVED` SEV3 | Parallel `startReview` and close-without-pir | Exactly one succeeds; the other gets 409/`ConflictException` | Integration | invariant 5 |
| TC-INC-CWP-041 | Close without PIR after a review was re-opened | Review → re-open (L1) → resolve, SEV3 | close-without-pir | 200 per §3.6 (state is `RESOLVED`); draft PIR left orphaned — see §7 | API | L1; C5 |
| TC-INC-CWP-042 | Severity archived after use | Incident SEV3, SEV3 archived | close-without-pir | Uses archived SEV3's `pirRequired=false` → 200 | Integration | C5 |
| TC-INC-CWP-043 | Very long note | — | note of 100,000 chars | Spec gives no limit; record behaviour (see §7) | API | §7 |
| TC-INC-CWP-044 | `isPirRequired` on a triage item | `T-alert` (no severity) | `isPirRequired` | Spec silent; Assumption false (see §7) | Unit | §4 |
| TC-INC-CWP-045 | `pirRequired` toggled between resolve and close | SEV3 resolved (event `pirRequired:false`), then Admin sets SEV3 true | close-without-pir | 409 — rule uses current definition at close time | Integration | §3.6 PIR rule |

### 2.5 Details, severity, affected services, visibility (UPD)

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-UPD-001 | Edit title | `I-std` v5 | PATCH `/incidents/{id}` `{title:"Checkout 500s in EU", version:5}` | 200; v6; `IncidentDetailsUpdated{title, typeId}` (new values); `AuditEvent` before/after | API | §4 `updateDetails`; §5 |
| TC-INC-UPD-002 | Change type | — | PATCH `{typeId:DataLoss, version}` | 200; event has new `typeId` | API | §5 |
| TC-INC-UPD-003 | Clear type | Incident with type | PATCH `{typeId:null, version}` | 200; `typeId=null` (Assumption: type is optional) | API | §3.1 `typeId?` |
| TC-INC-UPD-004 | Change severity with reason | SEV2 incident | PUT `/incidents/{id}/severity` `{severityId:SEV1, reason:"spreading", version}` | 200; `IncidentSeverityChanged{fromSeverityId:SEV2, toSeverityId:SEV1, fromRank:2, toRank:1, reason}`; `AuditEvent` | API | §4; §5 |
| TC-INC-UPD-005 | Replace affected services | `{svc1}` | PUT `/incidents/{id}/affected-services` `{serviceIds:[svc2], version}` | 200; `AffectedServicesChanged{added:[svc2], removed:[svc1], current:[svc2]}`; incident triggers no page itself (C6) | API | FR-CTX-01; C6 |
| TC-INC-UPD-006 | Add a service | `{svc1}` | PUT `[svc1, svc2]` | `added:[svc2], removed:[], current:[svc1,svc2]` | Unit | §5 |
| TC-INC-UPD-007 | Make standard incident restricted | `I-std` members: `respA` | PUT `/incidents/{id}/visibility` `{visibility:RESTRICTED, version}` by `respA` | 200; `IncidentVisibilityChanged{from:STANDARD, to:RESTRICTED}`; `viewA` now 404 on GET | API | FR-DEC-07; §5 |
| TC-INC-UPD-008 | Make restricted incident standard (B7) | `I-res`; member `respA` | PUT `{visibility:STANDARD}` | 200; member list unchanged; `viewA`, `admin2A` and any org user can GET; `IncidentVisibilityChanged{from:RESTRICTED, to:STANDARD}` | API | §12 Acc-4; B7 |
| TC-INC-UPD-009 | Severity change on a `RESOLVED` incident | `RESOLVED` SEV3 | PUT severity SEV2 | 200 (not terminal) | API | invariant 3 |
| TC-INC-UPD-010 | PAGED Viewer edits title | `pagedV` PAGED on `I-std` | PATCH title | 200 | API | FR-ADM-06 |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-UPD-020 | PATCH title on `CLOSED` | `I-closed` | PATCH `{title, version}` | 409; no events | API | §12 LC-5; invariant 3 |
| TC-INC-UPD-021 | PATCH on `DECLINED` | `I-declined` | PATCH title / type | 409 | API | invariant 3 |
| TC-INC-UPD-022 | Severity, services, type on terminal incidents | `I-closed`, `I-declined` | PUT severity; PUT affected-services; PATCH type | 409 each | API | invariant 3 |
| TC-INC-UPD-023 | Title validation on PATCH | — | `title:""`; 201 chars | 400 | API | §3.1 |
| TC-INC-UPD-024 | Archived type / archived severity | — | PATCH `typeId:TypeArch`; PUT `severityId:SEVX` | 400 each | API | invariant 2 |
| TC-INC-UPD-025 | Foreign org references | — | PUT `severityId` of OrgB; PUT `serviceIds:[svcB]`; PATCH OrgB type | 400 each | API | invariant 2; §3.1 |
| TC-INC-UPD-026 | Unknown service | — | PUT `[svcGhost]` | 400 | API | §3.1 |
| TC-INC-UPD-027 | Viewer (not paged) on any edit endpoint | `viewA`, `I-std` | PATCH; PUT severity; PUT services; PUT visibility | 403 each | API | §7 "Edit" |
| TC-INC-UPD-028 | Non-member on restricted incident | `admin2A`, `I-res` | Same four endpoints | 404 each | API | NFR-08 |
| TC-INC-UPD-029 | Stale version on each edit endpoint | — | Same four endpoints with old version | 409 each | API | invariant 5 |
| TC-INC-UPD-030 | Read-only fields in PATCH body | — | PATCH `{state:"CLOSED", number:1, orgId:OrgB, declaredAt:..., version}` | Not applied (Assumption: 400 on unknown/read-only fields, see §7); state/number unchanged | API | NFR-06 |
| TC-INC-UPD-031 | Invalid visibility value | — | PUT `{visibility:"PUBLIC"}` | 400 | API | §3.1 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-UPD-040 | Severity set to its current value | SEV2 | PUT `SEV2` | Spec silent (no-op vs event); record behaviour (see §7) | API | §4 |
| TC-INC-UPD-041 | Services set to same set | `{svc1}` | PUT `[svc1]` | Spec silent; Assumption: no `AffectedServicesChanged` with empty diff | API | §5 |
| TC-INC-UPD-042 | Visibility set to its current value | STANDARD | PUT STANDARD | Spec silent; record behaviour | API | §5 |
| TC-INC-UPD-043 | Non-member restricts an incident | `resp2A` not a member of `I-std` | `resp2A` PUT `RESTRICTED` | 200; `resp2A` then gets 404 on GET (actor not auto-added — see §7) | API | §3.2 |
| TC-INC-UPD-044 | Change type to Security on a standard incident | STANDARD | PATCH `typeId:Security` | `visibility` unchanged (Assumption: type default applies only at declaration) | API | §3.1 `visibility` |
| TC-INC-UPD-045 | Visibility change on `CLOSED` incident | `I-closed` | PUT RESTRICTED | Not in invariant 3 read-only list; record behaviour (see §7) | API | invariant 3 |
| TC-INC-UPD-046 | Concurrent edits on different fields with same version | v7 | PATCH title and PUT severity in parallel, both v7 | One succeeds; other 409 (single aggregate version) | Integration | invariant 5 |
| TC-INC-UPD-047 | Empty service set | `{svc1, svc2}` | PUT `[]` | 200; `removed:[svc1,svc2], current:[]` | API | §3.1 |
| TC-INC-UPD-048 | 1,000 services on one incident | 1,000 services in catalog | PUT all | 200; event `current` has 1,000 ids; within latency budget | NFR | NFR-05 |
| TC-INC-UPD-049 | Service archived in catalog after it was added | `svc2` archived | PUT `[svc1, svc2]` again | Spec silent on archived services (see §7); record behaviour | Integration | §3.1 |
| TC-INC-UPD-050 | Severity change without reason | — | PUT `{severityId:SEV1, version}` | Spec silent on whether `reason` is required; record behaviour (see §7) | API | §7 |
| TC-INC-UPD-051 | Restricted → standard keeps channel link | `I-res` with private `CHAT_CHANNEL` link | PUT STANDARD then GET | `CHAT_CHANNEL` link unchanged (channel stays private, B7); UI note shown (UI-017) | API | B7 |

### 2.6 Key timestamps (TS)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-TS-001 | Timestamps set automatically through a full lifecycle | Clock steps 10:00, 10:20, 11:00, 12:00, 15:00 | Declare; INVESTIGATING; MITIGATED; RESOLVED; startReview; close | `detectedAt=declaredAt=10:00`, `mitigatedAt=11:00`, `resolvedAt=12:00`, `closedAt=15:00` | Integration | FR-DOC-04; §3.7 |
| TC-INC-TS-002 | Correct `detectedAt` earlier | `declaredAt=detectedAt=10:00Z` | PATCH `/incidents/{id}/timestamps` `{detectedAt:09:30Z, version}` | 200; `KeyTimestampsCorrected{field:detectedAt, oldValue:10:00Z, newValue:09:30Z}`; `AuditEvent` with old value | API | §12 TS-2; §3.7 |
| TC-INC-TS-003 | Correct `mitigatedAt` within range | `declaredAt=10:00`, `mitigatedAt=11:00`, `resolvedAt=12:00` | `{mitigatedAt:10:45Z}` | 200; event field `mitigatedAt` | API | §3.7 |
| TC-INC-TS-004 | Correct `resolvedAt` | `RESOLVED` | `{resolvedAt:11:50Z}` | 200; event field `resolvedAt` | API | §3.7 |
| TC-INC-TS-005 | Correct several fields in one call | — | `{detectedAt, mitigatedAt}` | 200; one `KeyTimestampsCorrected` per changed field (Assumption: event has one `field`) | Integration | §5 |
| TC-INC-TS-006 | Correction is not pushed | — | Valid correction | `KeyTimestampsCorrected` published, not relayed by push (Push = no) | Contract | §5 |
| TC-INC-TS-007 | PAGED Viewer can correct | `pagedV` PAGED | Valid correction | 200 | API | §3.7 `canEdit` |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-TS-020 | `mitigatedAt` before `declaredAt` | `declaredAt=10:00Z` | `{mitigatedAt:09:55Z}` | 400; no events | API | §12 TS-1; invariant 4 |
| TC-INC-TS-021 | `detectedAt` after `declaredAt` | — | `{detectedAt:10:05Z}` | 400 | API | invariant 4 |
| TC-INC-TS-022 | `resolvedAt` before `mitigatedAt` | `mitigatedAt=11:00Z` | `{resolvedAt:10:59Z}` | 400 | API | invariant 4 |
| TC-INC-TS-023 | Any value in the future | clock 13:00Z | `{resolvedAt:13:01Z}` | 400 | API | invariant 4 |
| TC-INC-TS-024 | Non-correctable fields | — | `{declaredAt:...}`; `{closedAt:...}` | 400 (only detected/mitigated/resolved are correctable) | API | §3.7; §7 |
| TC-INC-TS-025 | Correction on terminal incident | `I-closed`; `I-declined` | Valid-looking correction | 409 | API | invariant 3 |
| TC-INC-TS-026 | Access | `viewA` standard; `admin2A` restricted | Correction | 403; 404 | API | §3.2 |
| TC-INC-TS-027 | Stale version | — | old version | 409 | API | invariant 5 |
| TC-INC-TS-028 | Correct a null timestamp | Active incident, `resolvedAt=null` | `{resolvedAt:11:00Z}` | Spec silent; Assumption 400 (cannot "correct" an unset fact; see §7) | API | §3.7 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-TS-040 | Equality boundaries | `declaredAt=10:00Z` | `{detectedAt:10:00Z}`; `{mitigatedAt:10:00Z}` | 200 both (≤) | Unit | invariant 4 |
| TC-INC-TS-041 | Now vs now + 1 ms | clock 13:00:00.000Z | `resolvedAt` = 13:00:00.000Z; then 13:00:00.001Z | 200; 400 | Unit | invariant 4 |
| TC-INC-TS-042 | Offsets and DST | — | `{detectedAt:"2026-10-25T01:30:00+01:00"}`; zone-less `"2026-10-25T01:30:00"` | First stored as 00:30Z; second 400 (Assumption: instants must carry an offset) | API | common §3.6 |
| TC-INC-TS-043 | Correction to the same value | — | `{detectedAt:<current>}` | Spec silent; Assumption: no event | API | §3.7 |
| TC-INC-TS-044 | Correct `detectedAt` on a triage item | `T-alert` | PATCH timestamps | Spec silent; record behaviour (see §7) | API | §3.7 |
| TC-INC-TS-045 | Alert-promoted incident `detectedAt` moved later | Promoted from alert first seen 09:58 | `{detectedAt:09:59Z}` (≤ `declaredAt`) | 200 (within invariant 4) | API | §3.7 |
| TC-INC-TS-046 | Correction "with reason" | UI sends reason | PATCH with `reason` | API/event have no reason field; see §7 | API | §8 `KeyTimestampsCard` |

### 2.7 Access control and visibility leakage (ACC)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-ACC-001 | `canView` on STANDARD for every org role | `I-std` | `canView` for `adminA`, `respA`, `viewA`, `provU` | true for all | Unit | §3.2 table |
| TC-INC-ACC-002 | `canEdit` on STANDARD | `I-std`; `pagedV`, `provU` PAGED | `canEdit` for Admin, Responder, Viewer, PAGED Viewer, PAGED provisional | true, true, false, true, true | Unit | §3.2; FR-ADM-06 |
| TC-INC-ACC-003 | RESTRICTED decision table | `I-res` members: `respA` DECLARER, `viewA` INVITED, `pagedV` PAGED, `roleV` ROLE_ASSIGNED, `adminA` BREAK_GLASS | `canView` / `canEdit` for each and for `admin2A` | Members view true; edit true for `respA`, `pagedV`, `adminA`; false for `viewA`, `roleV`; `admin2A` false/false | Unit | §3.2 |
| TC-INC-ACC-004 | `requireView` / `requireEdit` exceptions | — | Call for non-viewer; viewer without edit | `NotFoundException`; `ForbiddenException` | Unit | §4 `IncidentAccess` |
| TC-INC-ACC-005 | Member Viewer reads restricted incident on every read path | `viewA` INVITED on `I-res` | GET by id, by-number, alerts, members, list | 200 / present | API | FR-DEC-07 |
| TC-INC-ACC-006 | ROLE_ASSIGNED Viewer can view but not edit | `roleV` ROLE_ASSIGNED on `I-std` | Transition | 403 (`canEdit` honours only `PAGED`) | API | §3.2 table |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-ACC-020 | Non-member Admin, detail-style reads | `admin2A`, `I-res` (`INC-8`) | GET `/incidents/{id}`, `/incidents/by-number/8`, `/incidents/{id}/alerts`, `/incidents/{id}/members` | 404 each | API | §12 Acc-1; NFR-08 |
| TC-INC-ACC-021 | Absent from list | `admin2A` | GET `/incidents` (no filter) | `I-res` absent; `totalElements` excludes it | API | §12 Acc-1 |
| TC-INC-ACC-022 | Absent from duplicate results [v1] | `admin2A` | GET `/incidents/similar?title=<I-res title>` | `I-res` absent | API | §12 Acc-1; FR-DEC-05 |
| TC-INC-ACC-023 | Absent from text search | `admin2A` | GET `/incidents?q=<exact I-res title>` | Empty page; total 0 | API | NFR-08 |
| TC-INC-ACC-024 | Absent from every filter | `admin2A` | `state=INVESTIGATING`, `severityId=SEV1`, `typeId`, `serviceId` matching `I-res` | Absent; counts exclude it | API | NFR-08 |
| TC-INC-ACC-025 | Every write endpoint returns 404, not 403 | `admin2A`, `I-res` | PATCH, transitions, close-without-pir, severity, affected-services, visibility, timestamps, POST/DELETE members | 404 each; no events | API | §3.2 design decision |
| TC-INC-ACC-026 | Cross-org on every incident endpoint | `adminB` with OrgA ids | All `/incidents/{id}/...` endpoints | 404 each | API | NFR-08 |
| TC-INC-ACC-027 | Cross-org by-number | OrgA and OrgB both have an `INC-7` | `adminB` GET `/incidents/by-number/7` | Returns OrgB's incident only | API | §3.1 per-org |
| TC-INC-ACC-028 | Cross-org triage | `adminB` | GET `/triage/{T-alert}`; promote / merge / dismiss on it | 404 each | API | NFR-08 |
| TC-INC-ACC-029 | Viewer write on standard incident gets 403 not 404 | `viewA`, `I-std` | PATCH title | 403 | API | §3.2 |
| TC-INC-ACC-030 | Admin is not an implicit member | `adminA` never added to restricted `I-res2` | GET | 404 | API | §3.2 design decision |
| TC-INC-ACC-031 | Removed member loses access at once | `viewA` removed from `I-res` | GET right after DELETE | 404 | API | FR-DEC-07 |
| TC-INC-ACC-032 | `IncidentAccess` for a user of another org | — | `canView(I-std, adminB)`; `canEdit(...)` | false; false | Unit | NFR-08 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-ACC-040 | 404 for hidden vs nonexistent is indistinguishable | — | GET `I-res` as `admin2A`; GET random UUID | Same status, `code`, `message`, `details` (only `traceId` differs); comparable latency | API | §3.2; NFR-08 |
| TC-INC-ACC-041 | Pagination does not leak | 3 restricted among 25 incidents, page size 10 | `admin2A` pages through | Totals, page count and cursors computed after filtering | API | NFR-08 |
| TC-INC-ACC-042 | Restricted → standard appears for everyone | B7 applied | `viewA` lists | Present | API | B7 |
| TC-INC-ACC-043 | Standard → restricted stops live push to non-members | `viewA` has incident page open | Member sets RESTRICTED; then changes state | `viewA` receives no further events for it (app relay must check `IncidentAccess`; see §7) | E2E | NFR-08; NFR-03 |
| TC-INC-ACC-044 | Provisional user scope | `provU` PAGED on `I-std` only | `provU` transitions another standard incident | 403 (view as Viewer, no edit) | API | A7; FR-ADM-06 |
| TC-INC-ACC-045 | Deactivated member | `viewA` member of `I-res`, then deactivated in `admin` | Any request as `viewA` | Rejected by auth; member row kept (see §7) | Integration | §3.2 |
| TC-INC-ACC-046 | Every module's incident endpoints call `IncidentAccess` | All feature modules | Per-module test: restricted incident, non-member → 404 on each incident-scoped endpoint; ArchUnit rule that incident-scoped controllers use `IncidentAccess` | Passes for every module | Integration | §12 Acc-5; common §3.5 |
| TC-INC-ACC-047 | API key access to a restricted incident | `keyA` | GET `I-res` | Spec silent on API-key identity vs membership (see §7); must not return data without a membership rule | API | NFR-08 |
| TC-INC-ACC-048 | PAGED Viewer on restricted incident | `pagedV` PAGED on `I-res` | Transition | 200 | API | §3.2; FR-ADM-06 |

### 2.8 Membership (MEM)

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-MEM-001 | List members | `I-res` | GET `/incidents/{id}/members` as `respA` | 200; each item has `userId`, `source`, `addedBy`, `addedAt`, `reason` (null unless BREAK_GLASS) | API | §3.2; §7 |
| TC-INC-MEM-002 | Invite a member | `I-res`; `resp2A` not member | POST `/incidents/{id}/members` `{userId:resp2A}` by `respA` | 2xx; `source=INVITED`, `addedBy=respA`; `IncidentMemberAdded{userId:resp2A, source:INVITED, reason:null}`; `AuditEvent`; `resp2A` can GET | API | FR-DEC-07; §5 |
| TC-INC-MEM-003 | `people` adds a paged user | `I-std`; `provU` | `addMember(I-std, provU, PAGED)` | Member `PAGED`; event; `canEdit=true` | Integration | §13 `people` assumption; FR-ADM-06 |
| TC-INC-MEM-004 | `people` adds a role holder | — | `addMember(id, roleV, ROLE_ASSIGNED)` | Member `ROLE_ASSIGNED`; event | Integration | §3.2 |
| TC-INC-MEM-005 | Remove a member | `I-res` with 3 members | DELETE `/incidents/{id}/members/{viewA}` | 2xx; `IncidentMemberRemoved{userId:viewA, source:INVITED}`; `AuditEvent`; `viewA` gets 404 | API | §5; §7 |
| TC-INC-MEM-006 | Members recorded for standard incidents | Declare STANDARD | GET members | Declarer present with `DECLARER` | API | §3.2 "all incidents" |
| TC-INC-MEM-007 | Membership changes on terminal incidents | `CLOSED` restricted incident | Invite; remove | Both succeed (archive access) | API | invariant 3 |
| TC-INC-MEM-008 | Remove last member of a standard incident | STANDARD, one member | DELETE it | 2xx | API | §7 (rule only for restricted) |
| TC-INC-MEM-009 | Removing PAGED member removes edit right | `pagedV` PAGED on `I-std` | DELETE, then transition as `pagedV` | 403 | API | §3.2 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-MEM-020 | Remove last member of a restricted incident | `I-res` with only `respA` | DELETE `respA` | Rejected (Assumption: 409; see §7); member kept; no events | API | §7 DELETE row |
| TC-INC-MEM-021 | Invite by Viewer / non-member | `viewA` on `I-std`; `admin2A` on `I-res` | POST members | 403; 404 | API | §7 "Edit" |
| TC-INC-MEM-022 | Invite user outside the org | — | `{userId: respB}`; random UUID | 400 (Assumption; `admin.api` user-exists check) | API | §6 |
| TC-INC-MEM-023 | Remove a non-member | — | DELETE random user | 404 (Assumption) | API | §7 |
| TC-INC-MEM-024 | Malformed userId | — | `{userId:"x"}` | 400 | API | common §3.6 |
| TC-INC-MEM-025 | `addMember` with `BREAK_GLASS` | — | `addMember(id, adminA, BREAK_GLASS)` | Rejected (Assumption: BREAK_GLASS only via `breakGlassJoin` with reason) | Unit | §3.2 `reason` required |
| TC-INC-MEM-026 | GET members on hidden incident | `admin2A`, `I-res` | GET members | 404 | API | §12 Acc-1 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-MEM-040 | Invite an existing member | `viewA` already INVITED | POST `{userId:viewA}` | No duplicate row; idempotent vs 409 unspecified (see §7) | API | §3.2 unique pair |
| TC-INC-MEM-041 | INVITED Viewer later paged | `viewA` INVITED on `I-res` | `people` calls `addMember(I-res, viewA, PAGED)`; then `viewA` transitions | Must end with edit rights (FR-ADM-06); how `source` is updated is unspecified (see §7) | Integration | §3.2; FR-ADM-06 |
| TC-INC-MEM-042 | Concurrent add of the same user | — | Two parallel `addMember` | One row; at most one `IncidentMemberAdded` | Integration | §3.2 unique pair |
| TC-INC-MEM-043 | Self-removal | `viewA` (INVITED Viewer) and `respA` on `I-res` with 3 members | Each DELETEs self | `viewA` 403 (no Edit); `respA` 2xx, then 404 on GET | API | §7 |
| TC-INC-MEM-044 | Remove the declarer | `respA` DECLARER, others present | DELETE `respA` | 2xx (no rule protects the declarer) | API | §3.2 |
| TC-INC-MEM-045 | Large member list | 500 members | GET members | 200, complete list, within latency budget | NFR | NFR-05 |
| TC-INC-MEM-046 | Member events for standard incidents | `I-std` | Invite `viewA` | `IncidentMemberAdded` still published | Contract | §3.2; §5 |

### 2.9 Break-glass join (BG)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-BG-001 | Admin break-glass joins a restricted incident | `admin2A` not member of `I-res` (`INC-8`) | POST `/incidents/by-number/8/break-glass` `{reason:"All members on leave; legal hold"}` | 2xx; member `source=BREAK_GLASS`, `reason` stored; `AuditEvent` with the reason; `IncidentMemberAdded{userId:admin2A, source:BREAK_GLASS, reason}`; then GET 200 and transition 200 | API | §12 Acc-3; B6 |
| TC-INC-BG-002 | Reason length boundaries | — | Reason of exactly 10 and exactly 500 chars | 2xx both | API | §3.2 "10–500 chars" |
| TC-INC-BG-003 | Member list marks the break-glass member | After BG-001 | GET members | Entry `source=BREAK_GLASS` with `reason` | API | B6 |
| TC-INC-BG-004 | Break-glass when the only member is deactivated | `I-res` whose only member is deactivated | Admin break-glass | 2xx | API | B6 "every member has left" |
| TC-INC-BG-005 | Break-glass on a closed restricted incident | `CLOSED` RESTRICTED | Admin break-glass | 2xx (Assumption: membership can change on terminal incidents) | API | invariant 3 |
| TC-INC-BG-006 | api entry point | `admin2A` in `RequestContext` | `breakGlassJoin(8, reason)` | Returns `IncidentMemberView` with `BREAK_GLASS` | Integration | §4 |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-BG-020 | No reason | `admin2A` | `{}` | 400; not a member; no events | API | §12 Acc-3 |
| TC-INC-BG-021 | Reason too short / too long | — | 9 chars; 501 chars | 400 each | API | §3.2 |
| TC-INC-BG-022 | Whitespace-only reason | — | 12 spaces | 400 (Assumption: trimmed length) | API | §3.2 |
| TC-INC-BG-023 | Responder | `resp2A` not member | Valid reason | 404 | API | §12 Acc-3; B6 |
| TC-INC-BG-024 | Viewer | `viewA` | Valid reason | 404 | API | B6 |
| TC-INC-BG-025 | Unknown number | `admin2A` | `/by-number/99999/break-glass` | 404 | API | §7 |
| TC-INC-BG-026 | Standard incident | `admin2A`, `INC-7` (`I-std`) | Valid reason | 404; no member row | API | §7 |
| TC-INC-BG-027 | Other org's admin with OrgA's number | `adminB`, number 8 | Valid reason | Never joins OrgA's incident (404, or acts on OrgB's own `INC-8` only) | API | NFR-08 |
| TC-INC-BG-028 | `INC-` prefix in path | — | `/by-number/INC-8/break-glass` | 400 (Assumption: path is numeric; UI strips prefix) | API | §7 |
| TC-INC-BG-029 | Non-admin via api | `respA` | `breakGlassJoin(8, reason)` | `NotFoundException` | Unit | §4 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-BG-040 | Admin already a member | `adminA` INVITED on `I-res` | Break-glass | Spec silent (no-op, 409, or source change); record behaviour (see §7) | API | B6 |
| TC-INC-BG-041 | 404 bodies indistinguishable | — | Responder on `INC-8`; Admin on unknown number; Admin on standard `INC-7` | Same `code`/`message` | API | B6; NFR-08 |
| TC-INC-BG-042 | Two admins at once | `admin2A`, another Admin | Parallel break-glass | Both members; two audit entries; two events | Integration | B6 |
| TC-INC-BG-043 | Break-glass member removed, joins again | After BG-001, `respA` removes `admin2A` | `admin2A` break-glass again | 2xx; new `AuditEvent` and event | API | B6 |
| TC-INC-BG-044 | Break-glass then incident made standard | After BG-001, B7 applied | GET members | `admin2A` still listed as `BREAK_GLASS` (list kept) | API | B7 |

### 2.10 Alert ingest (ALR)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-ALR-001 | New firing alert creates alert and triage item | No alert `fp-9` | `ingest{source:GRAFANA, fingerprint:fp-9, state:FIRING, title:"p99 > 2s", labels, serviceIds:{svc1}, firstSeenAt:09:58Z}` | One `Alert` (FIRING, `incidentId` = new item); one `Incident` `DETECTED`, `number=null`, `triageOrigin=ALERT`, title from alert, `affectedServiceIds={svc1}`, `detectedAt=09:58Z`, `severityId=null`; `TriageItemCreated{title, triageOrigin:ALERT, alertId, source:GRAFANA, reportedBy:null, serviceIds, detectedAt}`; actor `IntegrationActor` | Integration | §12 Tri-1; ingest rule 2 |
| TC-INC-ALR-002 | Same fingerprint fires again while item open | After ALR-001; clock 10:05 | Ingest `fp-9` FIRING again | No new alert or item; `lastSeenAt=10:05Z`; `AlertStateChanged{alertId, state:FIRING, sourceUrl, lastSeenAt}` | Integration | §12 Tri-2; rule 1 |
| TC-INC-ALR-003 | Alert resolves | After ALR-001 | Ingest `fp-9` RESOLVED at 10:10 | `Alert.state=RESOLVED`; `resolvedAt=10:10Z`; `AlertStateChanged{state:RESOLVED}`; item stays `DETECTED` | Integration | §12 Tri-3; C1 |
| TC-INC-ALR-004 | Repeat after promotion updates the incident's alert | `T-alert` promoted to `INVESTIGATING` | Ingest `fp-1` FIRING | Same alert updated; no new triage item | Integration | rule 1 |
| TC-INC-ALR-005 | Repeat while `RESOLVED` or in review | Incident with `fp-1` in `RESOLVED` / `POST_INCIDENT_REVIEW` | Ingest `fp-1` FIRING | Existing alert updated (not `CLOSED`/`DECLINED`); no new item | Integration | rule 1 |
| TC-INC-ALR-006 | MVP sources accepted | — | Ingest with `GENERIC_WEBHOOK`, `GRAFANA`, `ALERTMANAGER`, `CLOUDWATCH` | Each creates an item | Integration | D10; §3.5 |
| TC-INC-ALR-007 | v1 sources accepted [v1] | v1 build | Ingest with `DATADOG`, `NEW_RELIC` | Each creates an item | Integration | §11 v1 |
| TC-INC-ALR-008 | Linked alerts read | Incident with 2 alerts | `alertsFor(id)`; GET `/incidents/{id}/alerts` | Both alerts with `state`, `sourceUrl`, `labels`, timestamps | API | §4 `AlertQueryService`; FR-CTX-03 |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-ALR-020 | Resolved alert with unknown fingerprint | — | Ingest `fp-new` RESOLVED | Ignored: no `Alert`, no item, no events | Integration | rule 3 |
| TC-INC-ALR-021 | Resolved alert whose incident is `CLOSED` | `fp-1` incident `CLOSED` | Ingest `fp-1` RESOLVED | Ignored | Integration | rule 3 |
| TC-INC-ALR-022 | v1 source in MVP build | MVP build | Ingest `DATADOG` | Spec silent on rejection (see §7); record behaviour | Integration | D10 |
| TC-INC-ALR-023 | Alerts of hidden incident | `admin2A`, `I-res` | GET `/incidents/{id}/alerts` | 404 | API | §12 Acc-1 |
| TC-INC-ALR-024 | Missing fingerprint or source | — | Ingest without `fingerprint` | `ValidationException` (Assumption) | Integration | §3.5 |
| TC-INC-ALR-025 | No REST webhook here | — | POST `/api/v1/alerts` | 404 — webhooks are owned by `integrations` | API | §7 last line |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-ALR-040 | Same fingerprint after incident `CLOSED` | `fp-1` incident closed | Ingest `fp-1` FIRING | New `Alert` and new triage item | Integration | rule 2 |
| TC-INC-ALR-041 | Same fingerprint after item dismissed | `fp-1` item `DECLINED` | Ingest FIRING | New alert and item | Integration | rule 2 |
| TC-INC-ALR-042 | Same fingerprint, different source | `fp-1` from GRAFANA exists | Ingest `fp-1` from ALERTMANAGER | Separate alert and item | Integration | key `(orgId, source, fingerprint)` |
| TC-INC-ALR-043 | Same fingerprint, different org | OrgA has `fp-1` | Ingest `fp-1` for OrgB | Separate alert/item in OrgB; OrgA untouched | Integration | NFR-08 |
| TC-INC-ALR-044 | No service matched | — | Ingest with `serviceIds={}` | Item with empty services (D4) | Integration | D4 |
| TC-INC-ALR-045 | Duplicate delivery / concurrent identical firing | — | Same new firing alert ingested twice in parallel | Exactly one alert and one item | Integration | §10 NFR-05 index |
| TC-INC-ALR-046 | Out-of-order: resolved arrives before firing | New `fp-x` | RESOLVED then FIRING | First ignored; second creates item in FIRING state | Integration | rules 2–3 |
| TC-INC-ALR-047 | Older `lastSeenAt` arrives after newer | `lastSeenAt=10:05` | Ingest with time 10:01 | Spec silent; record whether `lastSeenAt` goes backwards (see §7) | Integration | rule 1 |
| TC-INC-ALR-048 | Re-fire after resolve on open item | `fp-9` RESOLVED, item open | Ingest FIRING | `state=FIRING`; whether `resolvedAt` clears unspecified (see §7); `allAlertsResolved=false` | Integration | rule 1; C1 |
| TC-INC-ALR-049 | Alert title over 200 chars | — | Title 300 chars | Item title rule unspecified (truncate vs reject; see §7) | Integration | §3.1 |
| TC-INC-ALR-050 | `firstSeenAt` in the future (source clock skew) | clock 10:00 | `firstSeenAt=10:03Z` | Conflicts with invariant 4; record behaviour (see §7) | Integration | invariant 4 |
| TC-INC-ALR-051 | Repeat with unchanged state | FIRING | Ingest FIRING again | `AlertStateChanged` still published (literal rule 1); see §7 on noise | Contract | rule 1 |
| TC-INC-ALR-052 | Large payload, unicode labels | — | 256 KB payload; labels with unicode keys | Stored intact; no size limit stated (see §7) | Integration | §3.5 `payload` |

### 2.11 Report a problem and triage inbox (TRI)

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-TRI-001 | Viewer reports a problem | `viewA`; clock 10:00Z | POST `/triage` `{title:"Can't log in"}` | 201; `DETECTED`; `triageOrigin=REPORT`; `reportedBy=viewA`; `reportText=null`; no alerts; `detectedAt=10:00Z`; `number=null`; `TriageItemCreated{triageOrigin:REPORT, reportedBy:viewA, alertId:null, source:null}` | API | §12 Tri-8; C2 |
| TC-INC-TRI-002 | Report with all optional fields | — | `{title, text:"500 on /login", serviceIds:[svc1], detectedAt:09:30Z}` | Stored; `detectedAt=09:30Z`; `affectedServiceIds={svc1}` | API | C2 |
| TC-INC-TRI-003 | Report by API key | `keyA` | POST `/triage` | 201 (who is `reportedBy` is unspecified; see §7) | API | C2; §7 |
| TC-INC-TRI-004 | Report by Responder, Admin, provisional user | — | POST `/triage` as each | 201 each | API | C2 "any user" |
| TC-INC-TRI-005 | Inbox lists open items | `T-alert`, `T-report` | GET `/triage` as `respA` | Both, each with `triageOrigin`, `allAlertsResolved`, `suggestedSeverityId` | API | §7; C1; C4 |
| TC-INC-TRI-006 | All alerts resolved keeps item open | `T-alert` alert resolved | GET `/triage` | Item still `DETECTED`; `allAlertsResolved=true`; no `TriageItemDeclined` | API | §12 Tri-7; C1 |
| TC-INC-TRI-007 | One alert still firing | — | GET `/triage` | `allAlertsResolved=false` | Unit | C1 |
| TC-INC-TRI-008 | Detail with alerts | — | GET `/triage/{T-alert}` | Item and its alerts | API | §7 |
| TC-INC-TRI-009 | Inbox pagination | 60 items | GET `/triage?page=0&size=25`, pages 1–2 | 25/25/10; no duplicates or gaps | API | NFR-05 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-TRI-020 | Report without title | — | `{text}` | 400 | API | C2 |
| TC-INC-TRI-021 | Title over 200 chars | — | 201 chars | 400 | API | §3.1 |
| TC-INC-TRI-022 | Text over 5,000 chars | — | 5,001 chars | 400 | API | §3.1 `reportText` |
| TC-INC-TRI-023 | Future `detectedAt` | clock 10:00 | `detectedAt:10:01Z` | 400 | API | invariant 4 |
| TC-INC-TRI-024 | Unknown / foreign service | — | `[svcGhost]`; `[svcB]` | 400 | API | §3.1 |
| TC-INC-TRI-025 | Viewer reads the inbox | `viewA` | GET `/triage`; GET `/triage/{id}` | 403 each | API | §7 |
| TC-INC-TRI-026 | Unauthenticated report | — | POST `/triage` | 401 (Assumption) | API | §7 |
| TC-INC-TRI-027 | Detail of a declared incident via triage path | `I-std` | GET `/triage/{I-std}` | Spec silent; Assumption 404 (see §7) | API | §7 |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-TRI-040 | Text exactly 5,000 chars; empty text | — | 5,000 chars; `text:""` | 201; empty text stored as null (Assumption) | API | §3.1 |
| TC-INC-TRI-041 | `allAlertsResolved` for a report with no alerts | `T-report` | GET `/triage` | Unspecified (vacuously true would show a Dismiss hint for every report; see §7) | API | C1 |
| TC-INC-TRI-042 | Inbox excludes non-open items | Promoted, dismissed, merged items exist | GET `/triage` | Only `DETECTED` items | API | §4 `listOpen` |
| TC-INC-TRI-043 | `reportedBy`/`reportText` only for reports | Alert item | Domain check | `reportedBy`, `reportText` null for `triageOrigin=ALERT` | Unit | §3.1 |
| TC-INC-TRI-044 | Report back-dated by days | — | `detectedAt` 3 days ago | 201 | API | C2 |
| TC-INC-TRI-045 | Unicode / HTML in report text | — | `text:"<script>…</script> 日本語"` | Stored verbatim; rendered as text | E2E | NFR-06 |
| TC-INC-TRI-046 | Inbox order | Mixed items | GET `/triage` | Order unspecified (see §7); must be stable across pages | API | NFR-05 |

### 2.12 Promote (PRO)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-PRO-001 | Promote alert item | `T-alert` (`a1` first seen 09:58); `respA`; clock 10:00 | POST `/triage/{id}/promote` `{severityId:SEV2}` | `DECLARED`; next `number`; `declaredAt=10:00Z`; `declaredBy=respA`; `declarationSource=ALERT_TRIAGE`; `detectedAt=09:58Z`; `respA` DECLARER; `IncidentDeclared{source:ALERT_TRIAGE, alertIds:[a1]}`; `AuditEvent` | API | §12 Tri-4; §3.6 |
| TC-INC-PRO-002 | `detectedAt` = earliest of several alerts | Item linked to alerts first seen 09:58 and 09:50 (see §7 on how) | Promote | `detectedAt=09:50Z`; `alertIds` has both | Integration | §3.6 |
| TC-INC-PRO-003 | Promote a report | `T-report` (`detectedAt=09:45`) | Promote `{severityId:SEV3}` | `declarationSource=REPORT_TRIAGE`; `detectedAt=09:45Z`; `IncidentDeclared{source:REPORT_TRIAGE, alertIds:[]}` | API | §12 Tri-8; C2 |
| TC-INC-PRO-004 | Promote with overrides | `T-alert` | `{severityId:SEV1, title:"Payments down", typeId:Outage, visibility:RESTRICTED}` | Values applied; event reflects them; promoter is member | API | §4 `promote` |
| TC-INC-PRO-005 | Item without services, services given | `T-report` (no services) | `{severityId, serviceIds:[svc1]}` | Incident `affectedServiceIds={svc1}` | API | §12 Tri-10; D4 |
| TC-INC-PRO-006 | Item without services, none given | `T-report` | `{severityId}` | Declared with empty services | API | §12 Tri-10; D4 |
| TC-INC-PRO-007 | Security type without visibility | — | `{severityId, typeId:Security}` | `RESTRICTED` (Assumption: same default rule as declare) | API | §3.1 |
| TC-INC-PRO-008 | After promotion | — | GET `/triage`; GET `/incidents`; by-number | Gone from inbox; listed as incident; by-number resolves | API | §4 |
| TC-INC-PRO-009 | Item with all alerts resolved can be promoted | `allAlertsResolved=true` | Promote | Succeeds (human decides, C1) | API | C1 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-PRO-020 | Missing severity although suggested | `T-alert` with `suggestedSeverityId=SEV1` | `{}` | 400; still `DETECTED` | API | §12 Tri-9; C4 |
| TC-INC-PRO-021 | Archived / foreign severity | — | `SEVX`; OrgB severity | 400 | API | invariant 2 |
| TC-INC-PRO-022 | Viewer or PAGED Viewer promotes | `viewA`; `pagedV` | Promote | 403 | API | §7 Admin/Responder |
| TC-INC-PRO-023 | Already promoted | — | Promote again | 409 | API | §3.6 |
| TC-INC-PRO-024 | Declined item | `I-declined` | Promote | 409 | API | invariant 3 |
| TC-INC-PRO-025 | Unknown / cross-org id | — | Random UUID; OrgB item | 404 | API | NFR-08 |
| TC-INC-PRO-026 | Active incident id | `I-std` | Promote | 409 | API | §3.6 |
| TC-INC-PRO-027 | Invalid overrides | — | `title` 201 chars; `serviceIds:[svcGhost]`; `typeId:TypeArch` | 400 each | API | §3.1 |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-PRO-040 | Concurrent promote | `respA`, `resp2A` | Parallel promote | One success; other 409; one `IncidentDeclared` | Integration | invariant 5 |
| TC-INC-PRO-041 | Services given when item already has services | `T-alert` `{svc1}` | `{serviceIds:[svc2]}` | Replace vs merge unspecified (see §7) | API | D4 |
| TC-INC-PRO-042 | Title omitted | — | `{severityId}` | Alert title kept | API | §4 `title?` |
| TC-INC-PRO-043 | Alert keeps firing after promotion | — | Ingest `fp-1` again | Same alert updated on the incident | Integration | rule 1 |

### 2.13 Merge (MRG)

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-MRG-001 | Merge into active incident | `T-alert` (`a1`), `I-std` INVESTIGATING | POST `/triage/{id}/merge` `{targetIncidentId:I-std}` | Item `DECLINED`, `declineReason=MERGED`, `mergedIntoId=I-std`; `a1.incidentId=I-std`; `TriageItemDeclined{reason:MERGED, mergedIntoId, movedAlertIds:[a1]}`; `AlertsLinked{incidentId:I-std, alertIds:[a1]}` (Assumption, see §7); `alertsFor(I-std)` includes `a1` | API | §12 Tri-5 |
| TC-INC-MRG-002 | Each active target state | Targets in `DECLARED`, `INVESTIGATING`, `IDENTIFIED`, `MITIGATED` | Merge | Succeeds for each | API | §3.6 |
| TC-INC-MRG-003 | Merge a report | `T-report` | Merge into `I-std` | `movedAlertIds=[]` | API | C2 |
| TC-INC-MRG-004 | Restricted target, caller is member | `respA` member of `I-res` | Merge into `I-res` | Succeeds | API | §3.6 caller `canEdit` target |
| TC-INC-MRG-005 | Later repeats go to the target | After MRG-001 | Ingest `fp-1` FIRING | Alert on `I-std` updated; no new item | Integration | rule 1 |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-MRG-020 | Target not active | Targets `RESOLVED`, `POST_INCIDENT_REVIEW`, `CLOSED`, `DECLINED`, `DETECTED` | Merge | 409 each; item unchanged; alerts not moved | API | §12 Tri-5 |
| TC-INC-MRG-021 | Restricted target, caller not member | `resp2A`, `I-res` | Merge | 404 (target not viewable) | API | NFR-08 |
| TC-INC-MRG-022 | Viewer | `viewA` | Merge | 403 | API | §7 |
| TC-INC-MRG-023 | Item already declined or promoted | — | Merge | 409 | API | §3.6 |
| TC-INC-MRG-024 | Target in other org | OrgB incident id | Merge | 404 | API | NFR-08 |
| TC-INC-MRG-025 | Merge into itself | — | `targetIncidentId` = item id | 409 (target `DETECTED`, not active) | API | §3.6 |
| TC-INC-MRG-026 | Missing target | — | `{}` | 400 | API | §7 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-MRG-040 | Target resolved concurrently | — | Merge in parallel with target → `RESOLVED` | Either merge first then resolve, or merge 409; never alerts on a non-active target via merge | Integration | invariant 5 |
| TC-INC-MRG-041 | PAGED Viewer with Edit on target | `pagedV` PAGED on `I-std` | Merge | 403 (needs Admin/Responder **and** Edit) | API | §7 |
| TC-INC-MRG-042 | Alerts moved into restricted target | MRG-004 | `admin2A` GET `/incidents/{I-res}/alerts` | 404 | API | NFR-08 |

### 2.14 Dismiss (DIS)

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-DIS-001 | Dismiss as false alarm | `T-alert` | POST `/triage/{id}/dismiss` `{reason:FALSE_ALARM, note:"test alert"}` | `DECLINED`; `declineReason=FALSE_ALARM`; `TriageItemDeclined{reason:FALSE_ALARM, mergedIntoId:null, movedAlertIds:[]}`; `AuditEvent` | API | §12 Tri-6 |
| TC-INC-DIS-002 | Dismiss as not an incident without note | `T-report` | `{reason:NOT_AN_INCIDENT}` | `DECLINED`, `NOT_AN_INCIDENT` | API | §7 `note?` |
| TC-INC-DIS-003 | Dismiss after all alerts resolved | `allAlertsResolved=true` | Dismiss | Succeeds (C1 suggested path) | API | C1 |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-DIS-020 | Reason `MERGED` via dismiss | — | `{reason:MERGED}` | 400 | API | §3.6 |
| TC-INC-DIS-021 | Missing / invalid reason | — | `{}`; `{reason:"BORED"}` | 400 | API | §7 |
| TC-INC-DIS-022 | Viewer | `viewA` | Dismiss | 403 | API | §7 |
| TC-INC-DIS-023 | Already declined or promoted | — | Dismiss | 409 | API | §3.6 |
| TC-INC-DIS-024 | Cross-org | `adminB` | Dismiss OrgA item | 404 | API | NFR-08 |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-DIS-040 | Fingerprint fires after dismissal | DIS-001 | Ingest `fp-1` FIRING | New alert and new item (rule 2) | Integration | rule 2 |
| TC-INC-DIS-041 | Dismissed item fields | DIS-001 | Read item | `number=null`, `mergedIntoId=null`, absent from inbox | Unit | §3.1 |
| TC-INC-DIS-042 | Dismiss races promote | — | Parallel dismiss and promote | One wins; other 409 | Integration | invariant 5 |
| TC-INC-DIS-043 | Very long note | — | note 100,000 chars | No limit specified (see §7) | API | §7 |

### 2.15 Alert severity mapping [v1] (MAP)

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-MAP-001 | Seeded mapping | New org | GET `/alert-severity-mapping` | `labelKey=severity`; `critical→SEV1`, `high→SEV2`, `warning→SEV3`, `info→SEV4` | API | §3.3a |
| TC-INC-MAP-002 | Suggested severity from label | Alert `severity=critical` | GET `/triage` | `suggestedSeverityId=SEV1` | API | §12 Tri-9; C4 |
| TC-INC-MAP-003 | Case-insensitive match | Labels `CRITICAL`, `Critical` | GET `/triage` | SEV1 both | Unit | §3.3a |
| TC-INC-MAP-004 | Most severe across linked alerts | Item with alerts `warning` and `high` | Resolve suggestion | SEV2 (lowest rank) | Unit | §3.3a |
| TC-INC-MAP-005 | No match | `severity=debug` or label missing | GET `/triage` | `suggestedSeverityId=null` | Unit | §3.3a |
| TC-INC-MAP-006 | Entry to archived severity ignored | `info→SEV4`, SEV4 archived | Alert `severity=info` | `null` | Unit | §3.3a |
| TC-INC-MAP-007 | Custom label key | PUT `labelKey:"priority"`, `P1→SEV1` | Alert `priority=P1` | SEV1 | Integration | §3.3a |
| TC-INC-MAP-008 | Admin updates mapping | `adminA` | PUT mapping | 200; `AuditEvent` before/after | API | §4; NFR-07 |
| TC-INC-MAP-009 | Responder reads mapping | `respA` | GET | 200 | API | §7 |
| TC-INC-MAP-010 | Reports get no suggestion | `T-report` | GET `/triage` | `suggestedSeverityId=null` | Unit | §3.3a |
| TC-INC-MAP-011 | Rank reorder changes suggestion | Alerts map to SEV2 and SEV3; swap ranks | GET `/triage` | Suggests the one now ranked more severe | Integration | §3.3a "lowest rank" |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-MAP-020 | Responder writes / Viewer reads | `respA` PUT; `viewA` GET | — | 403 each | API | §7 |
| TC-INC-MAP-021 | Duplicate label values | — | `High→SEV2`, `high→SEV1` | 400 (each value at most once, case-insensitive) | API | §3.3a |
| TC-INC-MAP-022 | Unknown / foreign severity | — | Entry with OrgB SEV1 | 400 | API | §3.3a |
| TC-INC-MAP-023 | Suggestion never auto-applied | Suggested SEV1 | Promote without severity | 400 (see PRO-020) | API | C4 |
| TC-INC-MAP-024 | Empty label key | — | `labelKey:""` | 400 (Assumption) | API | §3.3a |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-MAP-040 | PUT entry pointing to archived severity | — | `x→SEVX` | Accept-and-ignore vs 400 unspecified (see §7) | API | §3.3a |
| TC-INC-MAP-041 | Whitespace in label value | Alert `severity="critical "` | Suggest | Trim rule unspecified (see §7) | Unit | §3.3a |
| TC-INC-MAP-042 | Empty entries list | PUT `entries:[]` | GET `/triage` | All suggestions null | API | §3.3a |
| TC-INC-MAP-043 | MVP build | MVP | GET `/triage` | Whether `suggestedSeverityId` is present in MVP unspecified (C4 is v1; see §7) | API | §11 |

### 2.16 Severity definitions (SEV)

#### 2.16.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-SEV-001 | List active severities | `viewA`; `SEVX` archived | GET `/severities` | SEV1–SEV4 only, ordered by `rank`, each with `key`, `name`, `definition`, `examples`, `pirRequired` | API | §12 Cfg-3; FR-DEC-03 |
| TC-INC-SEV-002 | Create severity | `adminA` | POST `/severities` `{key:"SEV5", name:"Info", rank:5, definition, examples:[...], pirRequired:false}` | 201; `SeverityDefinitionsChanged{severityId, change:CREATED}`; `AuditEvent` | API | FR-ADM-01 |
| TC-INC-SEV-003 | Update definition and examples | — | PUT `/severities/{SEV3}` | 200; `change:UPDATED`; GET shows new text | API | FR-DEC-03 |
| TC-INC-SEV-004 | Toggle `pirRequired` | — | PUT SEV3 `pirRequired:true` | 200; `UPDATED`; `isPirRequired` follows (CWP-005) | API | §12 LC-12; C5 |
| TC-INC-SEV-005 | Archive | Unused SEV4 or used SEV4 | POST `/severities/{id}/archive` | 200; `change:ARCHIVED`; absent from GET; cannot be chosen; existing incidents keep it | API | §3.3 |
| TC-INC-SEV-006 | Reorder | — | PUT `/severities/order` `[SEV2, SEV1, SEV3, SEV4]` | Ranks 1–4 follow list; `change:REORDERED`; GET order changes | API | §4 `reorder` |
| TC-INC-SEV-007 | Include archived via api | — | `list(true)` | Includes `SEVX` | Integration | §4 |

#### 2.16.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-SEV-020 | Archive the last active severity | Only SEV1 active | Archive SEV1 | 409; still active | API | §12 Cfg-2; §3.3 |
| TC-INC-SEV-021 | Delete a used severity | SEV2 used | DELETE `/severities/{SEV2}` | No delete route (404/405); severity remains | API | §12 Cfg-2 |
| TC-INC-SEV-022 | Non-admin writes | `respA`, `viewA` | POST, PUT, archive, reorder | 403 each; no events | API | §7 Admin |
| TC-INC-SEV-023 | Duplicate key | SEV1 exists | POST `key:"SEV1"` | Rejected (Assumption: 409) | API | §3.3 unique key |
| TC-INC-SEV-024 | Duplicate rank | — | POST `rank:1` | Rejected; rank rules on create unspecified (see §7) | API | §3.3 unique rank |
| TC-INC-SEV-025 | Bad reorder list | — | Missing an id; extra id; duplicate id; OrgB id | 400 each | API | §4 |
| TC-INC-SEV-026 | Other org's severity | `adminB` | PUT OrgA SEV1 | 404 | API | NFR-08 |

#### 2.16.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-SEV-040 | Reorder does not touch incidents | Incidents with SEV1/SEV2 | Reorder | No `IncidentSeverityChanged`; `severityId` unchanged | Integration | §5 |
| TC-INC-SEV-041 | Concurrent archive of last two | SEV1, SEV2 active only | Two admins archive one each in parallel | At least one stays active; one 409 | Integration | §3.3 |
| TC-INC-SEV-042 | Un-archive | `SEVX` | — | No endpoint specified (see §7) | API | §7 |
| TC-INC-SEV-043 | Empty examples | — | Create with `examples:[]` | Accepted (Assumption) | API | §3.3 |
| TC-INC-SEV-044 | Archive severity used as type default / in mapping | `Outage.defaultSeverityId=SEV4` | Archive SEV4 | Mapping entry ignored (MAP-006); type default behaviour unspecified (see §7) | Integration | §3.3a; §3.4 |

### 2.17 Incident types (TYP)

#### 2.17.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-TYP-001 | List active types | `viewA` | GET `/incident-types` | Active types with `name`, `description`, `defaultSeverityId`, `defaultVisibility`; `TypeArch` absent | API | FR-DEC-06 |
| TC-INC-TYP-002 | Create | `adminA` | POST `{name:"Vendor outage", defaultVisibility:STANDARD}` | 201; `IncidentTypesChanged{typeId, change:CREATED}`; `AuditEvent` | API | FR-ADM-01 |
| TC-INC-TYP-003 | Update | — | PUT default severity / visibility | 200; `UPDATED`; only future declarations affected | API | §3.4 |
| TC-INC-TYP-004 | Archive | Type used by incidents | POST `/incident-types/{id}/archive` | 200; `ARCHIVED`; not selectable; incidents keep `typeId` | API | §3.4 |

#### 2.17.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-TYP-020 | Non-admin writes | `respA`, `viewA` | POST/PUT/archive | 403 each | API | §7 |
| TC-INC-TYP-021 | Duplicate name | "Outage" exists | POST "Outage" | Rejected (Assumption: 409) | API | §3.4 |
| TC-INC-TYP-022 | Bad default severity | — | `defaultSeverityId:SEVX` / OrgB severity | 400 (Assumption) | API | invariant 2 |
| TC-INC-TYP-023 | Missing name | — | `{}` | 400 | API | §3.4 |

#### 2.17.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-TYP-040 | Archive every type | — | Archive all | Allowed (no minimum); declare without type still works | API | §3.4 |
| TC-INC-TYP-041 | Name differing only by case | "Outage" exists | POST "outage" | Case rule unspecified (see §7) | API | §3.4 |
| TC-INC-TYP-042 | Changing default visibility | Security → STANDARD default | Existing Security incidents | Visibility unchanged | Integration | §3.4 |

### 2.18 Seeding on `OrganisationCreated` (SEED)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-SEED-001 | Severities seeded | — | Publish `OrganisationCreated(OrgC)` | SEV1 critical r1 PIR, SEV2 major r2 PIR, SEV3 moderate r3, SEV4 minor r4; all active | Integration | §12 Cfg-1; §12 LC-12; §6 |
| TC-INC-SEED-002 | Types seeded | — | Same | Outage, Security (`RESTRICTED`), Data loss, Degraded performance (`STANDARD`) | Integration | §12 Cfg-1; §3.4 |
| TC-INC-SEED-003 | Mapping seeded | — | Same | `labelKey=severity`; four entries to OrgC's own SEV ids | Integration | §3.3a |
| TC-INC-SEED-004 | Redelivery is idempotent | OrgC seeded | Redeliver same event (same `eventId`) | No duplicates; still 4 severities, 4 types, 1 mapping | Contract | common §2 `eventId` |
| TC-INC-SEED-005 | Isolation | OrgA customised | Seed OrgC | OrgA unchanged | Integration | NFR-08 |
| TC-INC-SEED-006 | Failure mid-seed | DB error after severities | Seed | Assumption: all-or-nothing and retried by publication registry (see §7) | Integration | common §3.3 |
| TC-INC-SEED-007 | Request before seeding finishes | Org exists, listener not yet run | GET `/severities` | Behaviour unspecified (see §7) | Integration | §6 |

### 2.19 Query, list, by-number (QRY)

#### 2.19.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-QRY-001 | Detail | `I-std` | GET `/incidents/{id}` | `IncidentView` with `number`, title, severity, state, visibility, services, timestamps, `falseAlarm`, `closedWithoutPir`, `reopenCount`, `externalLinks`, `version` | API | §4; §7 |
| TC-INC-QRY-002 | By number | `INC-7` | GET `/incidents/by-number/7` | Same view as by id | API | §7 |
| TC-INC-QRY-003 | Filter by state | Mixed states | `?state=INVESTIGATING` | Only that state | API | §7 |
| TC-INC-QRY-004 | Filter by severity, type, service | — | `?severityId`, `?typeId`, `?serviceId` | Matching only | API | §7 |
| TC-INC-QRY-005 | Text search | — | `?q=checkout` | Incidents whose title matches | API | §7 |
| TC-INC-QRY-006 | Combined filters | — | `?state&severityId&serviceId&q` | Intersection (AND) | API | §7 |
| TC-INC-QRY-007 | Pagination | 120 incidents | Pages of 50 | 50/50/20; stable, no duplicates | API | NFR-05 |

#### 2.19.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-QRY-020 | Unknown number | — | `/by-number/99999` | 404 | API | §4 `Optional` |
| TC-INC-QRY-021 | Bad number | — | `/by-number/abc`, `/-1`, `/0` | 400 for non-numeric; 404 for 0/-1 (Assumption) | API | §7 |
| TC-INC-QRY-022 | Invalid filter value | — | `?state=FOO`; `?severityId=xyz` | 400 | API | §7 |
| TC-INC-QRY-023 | Unknown / malformed id | — | Random UUID; `not-a-uuid` | 404; 400 | API | common §3.6 |

#### 2.19.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-QRY-040 | Triage/declined items in list | `T-alert`, `I-declined` | GET `/incidents` | Inclusion unspecified (see §7) | API | §7 |
| TC-INC-QRY-041 | Special characters in `q` | — | `q=%`, `q=_`, `q=' OR 1=1--`, regex chars | Literal match; 200; no error or over-match | API | NFR-06 |
| TC-INC-QRY-042 | Empty result | — | Filter matching nothing | 200 empty page | API | §7 |
| TC-INC-QRY-043 | Page beyond last | — | `page=999` | 200 empty | API | NFR-05 |
| TC-INC-QRY-044 | Default sort | — | GET `/incidents` | Unspecified at API (UI: active first, then recent; see §7) | API | §8 |
| TC-INC-QRY-045 | Number 0 | — | `/by-number/0` | 404 | API | §3.1 |

### 2.20 Duplicate detection [v1] (DUP)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-DUP-001 | Similar title | Active "Checkout errors EU" | GET `/incidents/similar?title=checkout errors` | Returned as `DuplicateCandidate` | API | FR-DEC-05 |
| TC-INC-DUP-002 | Overlapping services | Active incident on `svc1` | `?serviceIds=svc1` | Returned; catalog service names used for matching | API | FR-DEC-05; §6 |
| TC-INC-DUP-003 | Only active incidents | Similar incidents in `DETECTED`, `RESOLVED`, `CLOSED`, `DECLINED`, review | Query | None returned | API | §3.6 "open" |
| TC-INC-DUP-004 | Restricted filtering | `I-res` similar | As `admin2A`; as `respA` | Absent; present | API | §12 Acc-1 |
| TC-INC-DUP-005 | Viewer | `viewA` | Query | 403 | API | §7 |
| TC-INC-DUP-006 | Cross-org | OrgB similar incident | OrgA query | Absent | API | NFR-08 |
| TC-INC-DUP-007 | No parameters | — | `/incidents/similar` | Unspecified (see §7) | API | §7 |
| TC-INC-DUP-008 | Similarity threshold and "Join instead" | — | — | Algorithm and join semantics unspecified (see §7) | E2E | FR-DEC-05 |

### 2.21 External links (LNK)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-LNK-001 | Set chat channel | `I-std` | `setLink(id, CHAT_CHANNEL, https://slack/..., "#inc-7")` | `IncidentView.externalLinks` has it | Integration | FR-DEC-04; §3.1 |
| TC-INC-LNK-002 | Set video bridge | — | `setLink(VIDEO_BRIDGE, ...)` | Both links present | Integration | FR-DEC-04 |
| TC-INC-LNK-003 | At most one per kind | CHAT_CHANNEL set | Set CHAT_CHANNEL again (new private channel, L3) | Replaced; one CHAT_CHANNEL | Integration | §3.1 |
| TC-INC-LNK-004 | Remove | — | `removeLink(VIDEO_BRIDGE)` | Gone | Integration | §4 |
| TC-INC-LNK-005 | Remove absent kind | — | `removeLink` when none | No-op (Assumption) | Integration | §4 |
| TC-INC-LNK-006 | Dangerous URL | — | `javascript:alert(1)` | Rejected (Assumption, NFR-06) | Integration | NFR-06 |
| TC-INC-LNK-007 | Links on closed incident | `I-closed` | setLink | Allowed (not in invariant 3 list; Assumption) | Integration | invariant 3 |
| TC-INC-LNK-008 | No REST write | — | POST/PUT `/incidents/{id}/links` | 404/405 | API | §7 |
| TC-INC-LNK-009 | Restricted incident by integration actor | `I-res` | setLink as `IntegrationActor` | Must succeed; how `IncidentAccess` treats system actors is unspecified (see §7) | Integration | §4 |
| TC-INC-LNK-010 | Link change visibility on page | Page open | setLink | No event defined for links (see §7) | E2E | §5 |

### 2.22 Bulk query [v1] (BLK)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-BLK-001 | All incidents incl. restricted | OrgA 30 incidents incl. 3 restricted | Page through with `size=10` | All 30, each with `visibility` | Integration | H4 |
| TC-INC-BLK-002 | Stable order with concurrent inserts | — | Insert incidents between pages | No duplicates or skips of pre-existing rows | Integration | H4 |
| TC-INC-BLK-003 | Org scoping | OrgB data | `page(OrgA, ...)` | Only OrgA | Integration | NFR-08 |
| TC-INC-BLK-004 | System callers only | `UserActor` context | `page(...)` | Rejected (`ForbiddenException`, Assumption) | Integration | §4 |
| TC-INC-BLK-005 | Not exposed over REST | — | Probe likely routes | 404 | API | §4 |
| TC-INC-BLK-006 | Size boundaries | — | `size=0`, `1`, very large | Limits unspecified (see §7) | Integration | §4 |

### 2.23 Audit (AUD)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-AUD-001 | Every write publishes an `AuditEvent` | Parameterised: declare, transition, closeWithoutPir, startReview, close, changeSeverity, updateDetails, setAffectedServices, setVisibility, correctTimestamps, add/removeMember, breakGlassJoin, report, ingest, promote, merge, dismiss, severity/type/mapping writes, setLink/removeLink | Perform each | One `AuditEvent` with `orgId`, `actor`, `entityType`, `entityId`, `action`, `before`, `after`, `occurredAt` | Integration | NFR-07; §5 |
| TC-INC-AUD-002 | Correct actor type | Web, Slack, alert, `pir` | Perform writes | `UserActor`; Slack declares record the mapped user; ingest `IntegrationActor` | Integration | common §2 `Actor` |
| TC-INC-AUD-003 | Failed writes are not audited | 400 / 403 / 404 / 409 cases | Perform | No `AuditEvent` | Integration | NFR-07 |
| TC-INC-AUD-004 | Hidden from non-member admins | `I-res` audit entries | `AuditVisibilityFilter` for `admin2A` | Entries about `I-res` hidden | Integration | §4 SPI; NFR-08 |
| TC-INC-AUD-005 | Visible to member admins | `adminA` member | Filter | Entries shown | Integration | §4 SPI |
| TC-INC-AUD-006 | Visible after break-glass | BG-001 | Filter for `admin2A` | Shown | Integration | B6 |
| TC-INC-AUD-007 | After restricted → standard | B7 applied | Filter for non-member admin | Unspecified for historical entries (see §7) | Integration | B7 |
| TC-INC-AUD-008 | Config audit visible to all admins | Severity change | Filter | Shown (not incident-scoped) | Integration | NFR-07 |

### 2.24 Frontend (UI)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INC-UI-001 | List page order and lock icon | Active, resolved, restricted incidents | Open `/incidents` | Active first then recent; lock icon on restricted rows the user can see | E2E | §8 |
| TC-INC-UI-002 | List filters | — | Use state/severity/type/service/text filters | Rows and URL query reflect filters | E2E | §8 |
| TC-INC-UI-003 | Live list updates | Two browsers | Declare in one | Appears in the other within 2 s without reload | E2E | NFR-03 |
| TC-INC-UI-004 | Declare dialog required fields | — | Open from header; submit empty | Errors on title and severity only; no other field required | E2E | FR-DEC-01 |
| TC-INC-UI-005 | Severity picker shows definition and examples | — | Focus each option | Definition and examples visible | E2E | FR-DEC-03 |
| TC-INC-UI-006 | Type pre-fills severity and visibility | Security default RESTRICTED, Outage default SEV2 | Choose type | Severity pre-selected; "Private" toggle on for Security; both editable | E2E | §8 |
| TC-INC-UI-007 | Optional fields | — | Set services, Private, detected time, impact summary | Sent in POST body | E2E | §8 |
| TC-INC-UI-008 | Keyboard-only declaration | — | Tab/Enter only | Incident declared; visible focus throughout | E2E | NFR-10 |
| TC-INC-UI-009 | Phone-width declaration | 375 × 812 | Declare | No horizontal scroll; all controls reachable | E2E | NFR-09 |
| TC-INC-UI-010 | Declare in < 30 s | 5 first-time users | Timed task | Median and max < 30 s | E2E | FR-DEC-01; NFR-09 |
| TC-INC-UI-011 | Duplicate panel [v1] | Similar active incident | Type title | `DuplicatePanel` lists it with **Join instead** | E2E | FR-DEC-05 |
| TC-INC-UI-012 | Incident tabs routes | — | Open `/incidents/:id/context`, `/timeline`, `/actions`, `/pir` | Incident page with that tab selected | E2E | §12 Page-1; F6 |
| TC-INC-UI-013 | No top-level nav items | — | Inspect main nav | No Context, Timeline or Actions item | E2E | §12 Page-1; F6 |
| TC-INC-UI-014 | Header content | — | Open incident | `INC-n`, inline-editable title, `SeverityBadge`, visibility lock, services chips | E2E | §8 |
| TC-INC-UI-015 | State picker options | Each state | Open `StatePicker` | Only allowed next states; re-open asks for reason; "Resolved — false alarm" only as a resolve option | E2E | §8; C3 |
| TC-INC-UI-016 | Close without PIR button | `RESOLVED` SEV3; `RESOLVED` SEV1; SEV1 false alarm | View header | Shown, hidden, shown | E2E | C5 |
| TC-INC-UI-017 | Private channel note after B7 | Restricted made standard | View header | Note that the Slack channel stays private | E2E | B7 |
| TC-INC-UI-018 | Members dialog | Restricted incident | Open dialog; invite; remove | List updates; break-glass members marked | E2E | B6 |
| TC-INC-UI-019 | Break-glass dialog | Admin vs Responder | Open admin settings | Admin only; enter `INC-n` and reason; warning that join is audited and members are told | E2E | B6 |
| TC-INC-UI-020 | Key timestamps card | — | View; correct mitigated to before declared | Shows five timestamps; validation error shown from 400 | E2E | §8; invariant 4 |
| TC-INC-UI-021 | Report a problem | Viewer | Open from header; submit | Triage item created; confirmation shown | E2E | C2 |
| TC-INC-UI-022 | Triage inbox content | Alert and report items | Open `/triage` | Origin, alert state, source link, "all alerts resolved" badge with Dismiss hint | E2E | C1 |
| TC-INC-UI-023 | Promote dialog suggestion [v1] | Suggested SEV1 | Open Promote | Pre-filled, marked "suggested"; nothing declared until click | E2E | C4 |
| TC-INC-UI-024 | Service picker highlighted | Item with no services | Open Promote | Service picker shown and highlighted; promotion possible without picking | E2E | D4 |
| TC-INC-UI-025 | Merge and Dismiss | — | Merge via incident search; Dismiss with reason | Item leaves inbox | E2E | §8 |
| TC-INC-UI-026 | Settings | Admin vs Responder | Open severity/type/mapping settings | Admin edits incl. "needs a PIR" switch; others cannot | E2E | FR-ADM-01; C5 |
| TC-INC-UI-027 | Shared badges exported | — | Import `SeverityBadge`, `StateBadge` from feature `index.ts` | Compile and render | Unit | §8 |
| TC-INC-UI-028 | Stale version in UI | Two tabs | Edit in both | Second shows conflict message (handling unspecified; see §7) | E2E | invariant 5 |
| TC-INC-UI-029 | Deep link to hidden incident | `admin2A` | Open `/incidents/<I-res id>` | Same not-found page as unknown id | E2E | NFR-08 |
| TC-INC-UI-030 | Accessibility scan | — | axe on declare dialog, triage inbox, incident header | 0 serious/critical violations | E2E | NFR-10 |

---

## 3. Event contract tests

### 3.1 Published

| ID | Event | Must fire when | Fields asserted | Must NOT fire when | Push | Ref |
|----|-------|----------------|-----------------|--------------------|------|-----|
| TC-INC-EVT-001 | `IncidentDeclared` | declare; promote | `orgId, incidentId, actor, occurredAt, eventId, number, title, severityId, severityRank, typeId, visibility, affectedServiceIds, declaredBy, source, alertIds, impactSummary, detectedAt, declaredAt` | Any rejected declare/promote; report; ingest | yes | §5; §12 Decl-1 |
| TC-INC-EVT-002 | `TriageItemCreated` | ingest rule 2; report | `title, triageOrigin, alertId?, source?, reportedBy?, serviceIds, detectedAt`; `alertId/source` only for ALERT, `reportedBy` only for REPORT | Ingest rule 1 or 3 | yes | §5; C2 |
| TC-INC-EVT-003 | `TriageItemDeclined` | merge; dismiss | `reason, mergedIntoId?` (MERGED only), `movedAlertIds` | Rejected merge/dismiss; C1 all alerts resolved | yes | §5; C1 |
| TC-INC-EVT-004 | `IncidentStateChanged` | Every transition incl. re-open, startReview, close, closeWithoutPir | `from, to, reason, reopened, severityId, visibility, falseAlarm, pirRequired, closedWithoutPir` | 409/400 transitions; promote (uses `IncidentDeclared`) (Assumption) | yes | §5; C3; C5 |
| TC-INC-EVT-005 | `IncidentSeverityChanged` | changeSeverity | `fromSeverityId, toSeverityId, fromRank, toRank, reason` | Severity reorder; same value (see §7) | yes | §5 |
| TC-INC-EVT-006 | `IncidentDetailsUpdated` | updateDetails | `title, typeId` (new values) | Rejected PATCH | yes | §5 |
| TC-INC-EVT-007 | `AffectedServicesChanged` | setAffectedServices | `added, removed, current` | Empty diff (Assumption) | yes | §5; C6 |
| TC-INC-EVT-008 | `IncidentVisibilityChanged` | setVisibility | `from, to` | Same value (see §7) | yes | §5; B7 |
| TC-INC-EVT-009 | `IncidentMemberAdded` | invite, `addMember`, break-glass, declare (DECLARER — Assumption, see §7) | `userId, source, reason?` (reason only for BREAK_GLASS) | Duplicate add | yes | §5; B6 |
| TC-INC-EVT-010 | `IncidentMemberRemoved` | removeMember | `userId, source` | Rejected last-member removal | yes | §5 |
| TC-INC-EVT-011 | `AlertsLinked` | Alerts linked to an incident (at least merge; see §7) | `alertIds` | — | yes | §5 |
| TC-INC-EVT-012 | `AlertStateChanged` | ingest rule 1 | `alertId, state, sourceUrl, lastSeenAt` | Rule 2 (new alert), rule 3 | yes | §5; FR-CTX-03 |
| TC-INC-EVT-013 | `KeyTimestampsCorrected` | correctTimestamps per changed field | `field, oldValue, newValue` | Automatic timestamps set by transitions; rejected corrections | no | §5; §3.7 |
| TC-INC-EVT-014 | `SeverityDefinitionsChanged` | Severity create/update/archive/reorder | `severityId, change` | Failed writes | no | §5 |
| TC-INC-EVT-015 | `IncidentTypesChanged` | Type create/update/archive | `typeId, change` | Failed writes | no | §5 |
| TC-INC-EVT-016 | `AuditEvent` | Every successful write | See AUD-001 | Failed writes | n/a | NFR-07 |
| TC-INC-EVT-017 | Envelope rules | All above | Incident events implement `IncidentEvent` with `timelineVisible()=true`; config events implement `DomainEvent` only; unique `eventId`; `orgId` set (ArchUnit) | — | — | common §2, §8 |
| TC-INC-EVT-018 | After-commit delivery | Write that rolls back | No events delivered to listeners; on commit, listeners run async | — | — | common §3.3 |
| TC-INC-EVT-019 | Push flags | All events | `app` relays every event marked "yes" and none marked "no" | — | — | §5 |
| TC-INC-EVT-020 | Ids, not aggregates | All events | No embedded `Incident` entity; only ids and changed values | — | — | common §3.3 |
| TC-INC-EVT-021 | Listener failure isolation | `integrations` listener throws | Incident write committed; other listeners still receive event; publication retried | — | — | NFR-02 |

### 3.2 Consumed

| ID | Event | Handler behaviour | Redelivery | Unknown / out-of-order | Ref |
|----|-------|-------------------|------------|------------------------|-----|
| TC-INC-EVT-030 | `OrganisationCreated` | Seeds SEV1–SEV4, four types, default mapping (SEED-001..003) | Idempotent (SEED-004) | Extra unknown fields ignored; request before seeding unspecified (SEED-007) | §6 |
| TC-INC-EVT-031 | `OrganisationCreated` for org with existing config | Org already has severities | No overwrite of customised config (Assumption) | — | §6 |
| TC-INC-EVT-032 | Service catalog events | `ServiceArchived` / `ServiceRestored` / `ServiceCreated` | common §3.8 lists incident as consumer; incident spec §6 does not (see §7) | — | common §3.8 |
| TC-INC-EVT-033 | `RetentionPolicyChanged` | Retention applied to incidents, alerts, members | Owner of behaviour unspecified in this spec (see §7) | — | NFR-11 |

### 3.3 Inbound api contracts

| ID | Caller | Contract | Expected | Ref |
|----|--------|----------|----------|-----|
| TC-INC-EVT-040 | `integrations` | `declare(source=SLACK/API)`, `ingest`, `setLink/removeLink` | Accepted with `IntegrationActor`/mapped user; validation as DEC/ALR | §6 |
| TC-INC-EVT-041 | `people` | `addMember(PAGED / ROLE_ASSIGNED)` | Member added; event | §13 |
| TC-INC-EVT-042 | `pir` | `startReview`, `close`, `isPirRequired` | As LC-012/013, CWP-004 | §13 |
| TC-INC-EVT-043 | every module | `IncidentAccess`, `IncidentQueryService` | As ACC | common §3.5 |

---

## 4. Non-functional tests

| ID | Title | Setup | Measure / pass criteria | Level | Ref |
|----|-------|-------|--------------------------|-------|-----|
| TC-INC-NFR-001 | Incident detail latency | 50 active incidents, 1,000 services, 500 concurrent viewers on one incident | `GET /incidents/{id}` p95 < 300 ms server time | NFR | NFR-03; NFR-05 |
| TC-INC-NFR-002 | Declare latency | Slow (10 s) listeners | `POST /incidents` p95 < 1 s | NFR | FR-DEC-01; §10 |
| TC-INC-NFR-003 | Push latency | 2 clients | Every Push=yes event reaches viewers < 2 s p95 | NFR | NFR-03 |
| TC-INC-NFR-004 | Concurrent active incidents | 50 active incidents with mixed writes | No errors other than genuine 409s; no deadlocks | NFR | NFR-05 |
| TC-INC-NFR-005 | Indexes | Seeded large dataset | Query plans use `(orgId, state)`, `(orgId, number)`, `(orgId, source, fingerprint)` | Integration | NFR-05 |
| TC-INC-NFR-006 | Paginated lists and inbox | 10,000 incidents, 5,000 triage items | All list endpoints paginated; p95 < 300 ms per page (Assumption target) | NFR | NFR-05 |
| TC-INC-NFR-007 | Alert storm | 1,000 repeats/min of one fingerprint plus 100 distinct | One item per fingerprint; no lost updates (throughput target unspecified, see §7) | NFR | §3.5 |
| TC-INC-NFR-008 | Authorisation matrix | Every endpoint × {Admin, Responder, Viewer, PAGED Viewer, provisional, non-member, other org, API key, anonymous} | Matches §7 roles and §3.2 rules; 404 where not viewable | API | NFR-08; FR-ADM-04 |
| TC-INC-NFR-009 | IDOR / cross-tenant scan | Two orgs | Swapping any id across orgs never returns or changes data | API | NFR-08 |
| TC-INC-NFR-010 | Injection | `q`, titles, labels, notes | No SQL/JSON injection; ZAP active scan clean | NFR | NFR-06 |
| TC-INC-NFR-011 | Stored XSS | Title, reportText, link label, reasons | Rendered as text everywhere | E2E | NFR-06 |
| TC-INC-NFR-012 | Mass assignment | Extra fields in every write body | Read-only fields never changed | API | NFR-06 |
| TC-INC-NFR-013 | Error hygiene | Force 400/403/404/409/500 | `ApiError {code, message, details, traceId}`; no stack traces or SQL | API | common §3.6 |
| TC-INC-NFR-014 | Degraded mode | Slack, video and paging integrations down | Declare, transitions, triage, report work from web; side effects retried after recovery | NFR | NFR-01/02 |
| TC-INC-NFR-015 | Audit completeness | Scripted full lifecycle | Audit entry for every change with before/after; entries immutable | Integration | NFR-07 |
| TC-INC-NFR-016 | Retention default | — | Incidents, alerts, members kept with no expiry by default | Integration | NFR-11 |
| TC-INC-NFR-017 | Accessibility | Declare dialog, triage inbox, header, members, break-glass dialog | WCAG 2.1 AA: axe 0 serious/critical; keyboard reachable; lock icon has accessible name; contrast ≥ 4.5:1 | E2E | NFR-10 |
| TC-INC-NFR-018 | Mobile | 375 px wide | Declare and triage usable, no horizontal scroll | E2E | NFR-09 |
| TC-INC-NFR-019 | Clock discipline | Codebase | ArchUnit: no `Instant.now()` in incident module | Unit | common §2 |
| TC-INC-NFR-020 | Module dependencies | Codebase | Depends only on common, admin, catalog (`ModuleStructureTest`) | Unit | §9; common §3.2 |

---

## 5. Acceptance criteria traceability

| # | Acceptance criterion (spec §12) | Test IDs |
|---|----------------------------------|----------|
| Decl-1 | Responder POST with title+severity → `DECLARED`, next `INC-n`, `detectedAt=declaredAt`, declarer member, `IncidentDeclared` | DEC-001, DEC-003, DEC-010, EVT-001 |
| Decl-2 | Viewer without page → 403 | DEC-020, DEC-021, DEC-022 |
| Decl-3 | Archived severity → 400 | DEC-027 |
| Decl-4 | Slack down → created, < 1 s | DEC-012, DEC-052, NFR-002, NFR-014 |
| Decl-5 | Type Security, no visibility → `RESTRICTED` | DEC-005 |
| LC-1 | Every §3.6 row allowed for actor; others 409 | LC-015, LC-020, LC-021..028 |
| LC-2 | `INVESTIGATING → RESOLVED` → `mitigatedAt=resolvedAt` | LC-007, LC-009 |
| LC-3 | Re-open without reason 400; with reason clears `resolvedAt`, `reopenCount=1`, `reopened=true` | REO-001, REO-020 |
| LC-4 | Re-open from review → `INVESTIGATING`, count++, `reopened`, draft PIR unchanged | REO-004, REO-022 |
| LC-5 | `CLOSED` PATCH title → 409 | UPD-020 |
| LC-6 | Same `version` → second 409 | LC-040, LC-033 |
| LC-7 | REST to `CLOSED` 409; `pir` close sets `closedAt` | LC-023, LC-013 |
| LC-8 | False alarm stored, in event, cleared on re-open; other targets 400 | REO-007, REO-008, REO-023, REO-024 |
| LC-9 | SEV3 close without PIR | CWP-001 |
| LC-10 | SEV1 not FA → 409; closes only via `pir` | CWP-020, CWP-027 |
| LC-11 | SEV1 false alarm → closes | CWP-003 |
| LC-12 | New org `pirRequired` SEV1–2 only; Admin can change | CWP-009, SEED-001, SEV-004 |
| Tri-1 | New firing alert → one `Alert`, one `DETECTED` item, `number=null`, `TriageItemCreated` | ALR-001 |
| Tri-2 | Same fingerprint again → no new item, `lastSeenAt` updates | ALR-002, ALR-045 |
| Tri-3 | Resolve → `RESOLVED`, `AlertStateChanged` | ALR-003 |
| Tri-4 | Promote → `DECLARED`, number, earliest `firstSeenAt`, `IncidentDeclared(ALERT_TRIAGE, alertIds)` | PRO-001, PRO-002 |
| Tri-5 | Merge moves alerts, `DECLINED/MERGED`, `mergedIntoId`; 409 if target not active | MRG-001, MRG-020 |
| Tri-6 | Dismiss → `DECLINED` with reason | DIS-001, DIS-002 |
| Tri-7 | All alerts resolved → stays `DETECTED`, `allAlertsResolved=true` | TRI-006, ALR-003 |
| Tri-8 | Viewer report → `REPORT` item, `TriageItemCreated`; promote → `REPORT_TRIAGE` | TRI-001, PRO-003 |
| Tri-9 | Mapping critical → SEV1 suggested; promotion still needs severity | MAP-002, PRO-020, MAP-023 |
| Tri-10 | No-services item promoted with/without `serviceIds` | PRO-005, PRO-006 |
| Acc-1 | Non-member Admin 404 on detail/alerts/members/by-number; absent from list and duplicates | ACC-020, ACC-021, ACC-022, ACC-023, ACC-024, MEM-026, ALR-023 |
| Acc-2 | PAGED Viewer changes state | LC-011, ACC-002, ACC-048 |
| Acc-3 | Break-glass with reason → member, audit, event; no reason 400; Responder 404 | BG-001, BG-020, BG-023 |
| Acc-4 | Restricted → standard by member; everyone views; event | UPD-008, ACC-042 |
| Acc-5 | Every module's endpoints call `IncidentAccess` | ACC-046 |
| Cfg-1 | New org has SEV1–SEV4 and four types | SEED-001, SEED-002 |
| Cfg-2 | Archive last active → 409; used severity not deletable | SEV-020, SEV-021 |
| Cfg-3 | `GET /severities` returns definition, examples, ordered by rank | SEV-001 |
| TS-1 | `mitigatedAt` 09:55 before `declaredAt` 10:00 → 400 | TS-020 |
| TS-2 | Valid correction → `KeyTimestampsCorrected` and `AuditEvent` with old value | TS-002 |
| Page-1 | Tab routes show incident page; no Context/Timeline/Actions nav | UI-012, UI-013 |

All 38 acceptance criteria are covered. (Test IDs above omit the `TC-INC-` prefix.)

---

## 6. Requirement traceability

| Requirement | Test IDs (prefix `TC-INC-` omitted) |
|-------------|--------------------------------------|
| FR-DEC-01 | DEC-001..054, UI-004, UI-010, NFR-002 |
| FR-DEC-02 | ALR-*, TRI-005..046, PRO-*, MRG-*, DIS-* |
| FR-DEC-03 | SEV-001..006, UI-005, SEED-001 |
| FR-DEC-04 | DEC-012, DEC-013, EVT-001, LNK-001..004 |
| FR-DEC-05 [v1] | DUP-001..008, ACC-022, UI-011 |
| FR-DEC-06 | TYP-*, DEC-005, DEC-006, SEED-002 |
| FR-DEC-07 | DEC-005, DEC-007, UPD-007, ACC-*, MEM-*, BG-* |
| FR-ADM-01 | SEV-*, TYP-*, MAP-008, UI-026 |
| FR-ADM-04 | ACC-001..048, NFR-008 |
| FR-ADM-06 | LC-011, ACC-002, ACC-044, ACC-048, MEM-003, MEM-041, DEC-051 |
| FR-CTX-01 (services) | DEC-002, DEC-032, UPD-005..006, UPD-047..049, PRO-005 |
| FR-CTX-03 (data) | ALR-008, EVT-012 |
| FR-DOC-04 | TS-*, LC-005..009, REO-001..003 |
| NFR-01 / NFR-02 | DEC-052, EVT-021, NFR-014 |
| NFR-03 | NFR-001, NFR-003, UI-003 |
| NFR-05 | NFR-004..007, DEC-053, UPD-048, TRI-009, QRY-007 |
| NFR-06 | DEC-042, QRY-041, NFR-010..013 |
| NFR-07 | AUD-*, NFR-015, TS-002, BG-001 |
| NFR-08 | ACC-*, BG-041, AUD-004, NFR-008, NFR-009 |
| NFR-09 / NFR-10 | UI-008, UI-009, UI-030, NFR-017, NFR-018 |
| NFR-11 | NFR-016, EVT-033 |
| Decisions B6, B7, C1–C7, D4, D10, F6, H4, L1, L4, A7 | BG-*; UPD-008, UI-017; TRI-006; TRI-001; REO-007; MAP-*; CWP-*; UPD-005; TS-* (C7 via DEC-008/PRO-001 fields); PRO-005; ALR-006; UI-012; BLK-*; REO-004; CWP-003; DEC-022, ACC-044 |

---

## 7. Gaps, ambiguities and assumptions

1. **Member `source` is single-valued but edit rights depend on it.** `(incidentId, userId)` is unique with one `source`; if an INVITED or ROLE_ASSIGNED Viewer is later PAGED, does `source` change to PAGED? Otherwise FR-ADM-06 fails for them (MEM-041). Also: is adding an existing member idempotent or 409 (MEM-040, BG-040)?
2. **Break-glass "when every member has left" contradicts "cannot remove last member of a restricted incident".** Clarify how a restricted incident ends up with no usable members (deactivated/anonymised users?) and whether deactivated members count toward "last member" (BG-004, ACC-045). The error code for the blocked removal is also unstated (assumed 409, MEM-020).
3. **Restricting an incident does not add the actor.** A non-member Responder/Admin who sets `RESTRICTED` locks themself out (UPD-043). Should the actor be auto-added, or should the call be refused?
4. **API key identity.** `declaredBy`/`reportedBy` are `UserId`, but API keys are not users (A3). What role does a key have for `POST /incidents`, who is recorded as declarer/reporter, and can a key ever see restricted incidents (DEC-009, TRI-003, ACC-047)? How `declarationSource=API` is distinguished from `WEB` is also unstated.
5. **Multiple alerts on one triage item.** Rule 1 reuses the same alert and merge targets must be active, so a `DETECTED` item seems to have exactly one alert. Yet promotion uses the "earliest linked alert" and C4 uses "any linked alert" (PRO-002, MAP-004). Also `allAlertsResolved` for REPORT items with no alerts is undefined (TRI-041).
6. **Transition endpoint on triage items.** Is `POST /incidents/{id}/transitions` with `to=DECLARED/DECLINED` on a `DETECTED` item 409, or routed to promote/dismiss (LC-044)? And is `active → DECLARED` really allowed (LC-004)?
7. **Backward moves and `mitigatedAt`.** `MITIGATED → INVESTIGATING` does not say whether `mitigatedAt` is cleared (LC-047).
8. **Alert ingest details.** On re-fire after resolve, is `resolvedAt` cleared? May `lastSeenAt` go backwards on out-of-order delivery? Is `AlertStateChanged` published when nothing changed? How are alert titles over 200 chars, `firstSeenAt` in the future (vs invariant 4), payload size limits and v1 sources in an MVP build handled (ALR-022, ALR-047..052)?
9. **`AlertsLinked` trigger is not defined.** It is assumed to fire on merge for the target (MRG-001).
10. **Missing validation limits.** No max length for transition/severity-change reasons, close note, dismiss note, severity key/name/definition, type name, link label. It is not stated whether title length is counted in UTF-16 units or code points, or whether `reason` is required on a severity change (LC-042, UPD-050, CWP-043, DIS-043).
11. **No-op writes.** Setting the same severity, services, visibility or timestamp value: is there an event or audit entry (UPD-040..042, TS-043)?
12. **Timestamp correction.** Can a null timestamp be "corrected" (set)? The UI says "correct with reason", but neither `KeyTimestamps` nor `KeyTimestampsCorrected` carries a reason. Is it one event per field? Can a triage item's `detectedAt` be corrected (TS-028, TS-044, TS-046)?
13. **Visibility on terminal incidents.** Invariant 3 does not list visibility, so can a `CLOSED` incident be restricted or unrestricted (UPD-045)? Explicit visibility is assumed to override the type default (DEC-049), and a later type change is assumed not to re-derive visibility (UPD-044).
14. **PIR after L1 re-open.** After re-opening from review and resolving again, `IncidentStateChanged.pirRequired=true` fires again. How does `pir` avoid a second PIR? Can a non-required incident with an existing draft be closed without PIR (REO-043, CWP-041)? `isPirRequired` for items without a severity is also undefined (CWP-044).
15. **List semantics.** Does `GET /incidents` include `DETECTED`/`DECLINED` items? What are the default sort, the fields and case rules for `q`, and the page size limits? Inbox ordering is also undefined (QRY-040, QRY-044, TRI-046).
16. **Response codes.** Only `POST /triage` is specified as 201. Success codes and bodies for declare, merge, dismiss, break-glass and member endpoints are not given. 401 is not in the common exception hierarchy (DEC-038).
17. **Number sequence.** The starting value is not given, and gaps after rolled-back/concurrent declarations or promotions are not addressed (DEC-004, DEC-048, PRO-040).
18. **Catalog events.** Common §3.8 lists `incident` as a consumer of `ServiceCreated/Updated/Archived/Restored`, but this spec §6 consumes only `OrganisationCreated`. The behaviour for archived services in validation and on existing incidents is undefined (UPD-049, EVT-032). `RetentionPolicyChanged` handling (NFR-11) is also missing (EVT-033).
19. **Push filtering for restricted incidents.** `app` must check `IncidentAccess` per viewer, but most events do not carry `visibility`. It is not stated who filters, especially right after `STANDARD → RESTRICTED` (ACC-043).
20. **External links.** There is no event for `setLink`/`removeLink` (how does the open page update?), no URL validation rule, and no rule for how `IncidentAccess` treats system/integration actors on restricted incidents (LNK-006, LNK-009, LNK-010).
21. **Alert severity mapping.** Can a PUT include entries for archived severities? Are values trimmed? Is `suggestedSeverityId` present (null) in MVP while C4 is v1 (MAP-040, MAP-041, MAP-043)?
22. **Config details.** How is `rank` assigned on create (unique rank)? There is no un-archive endpoint. Is type-name uniqueness case-insensitive? What happens to a type whose `defaultSeverityId` gets archived (SEV-024, SEV-042, SEV-044, TYP-041)? How does REST expose `includeArchived`?
23. **Duplicate detection [v1].** The similarity algorithm and threshold, the behaviour with no parameters, and what "Join instead" does (add as member? which source?) are not specified (DUP-007, DUP-008).
24. **Idempotency.** There is no idempotency key for declare/report through the API or for Slack retries, so double submits create duplicates (DEC-050).
25. **Audit visibility after B7.** Do historical audit entries become visible to all admins once a restricted incident is made standard (AUD-007)?
26. **Seeding.** Atomicity and retry of `OrganisationCreated` seeding are not stated, nor is behaviour for requests that arrive before seeding completes (SEED-006, SEED-007).
27. **Wording of AC Decl-2.** "Viewer without a page" could imply that a Viewer *with* a page may declare. This plan assumes that PAGED rights are per incident and never allow declaring (DEC-021).
28. **`GET /triage/{id}`** for non-triage or already-declined ids: is it 404 or the item (TRI-027)?
29. **`IncidentBulkQuery` [v1].** Page size limits are not given, and the error when a user actor calls it is not specified (BLK-004, BLK-006).
30. **Assumptions** used for expected results: invalid references → 400 rather than 404; unknown or read-only body fields → 400; blank strings count as empty; uniqueness violations → 409; explicit visibility beats the type default; links can still be changed on closed incidents.
