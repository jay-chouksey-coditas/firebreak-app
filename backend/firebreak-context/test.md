# firebreak-context — Test Plan

**Module:** `firebreak-context` (`com.firebreak.context`) **Source:** specs.md (module), requirement.md v0.3 **Status:** Draft **Date:** 2026-12-03

Secondary sources: `backend/firebreak-common/specs.md` (ApiError, exceptions, events, `RequestContext`, ids, access, event and SPI catalogs), `docs/open-questions.md` (decisions F1–F6, B6, B7, C3, K1–K3, G2, L1).

---

## 1. Scope and approach

### 1.1 Under test

| Area | Spec | Phase |
|------|------|-------|
| Impact summary: summary text, affected customers, affected regions (affected services are read from `incident`) | §3.1, §4.1 `ImpactService`, §7 `/impact` | MVP |
| Current-state summary: versioned, append-only revisions, history, optimistic lock; no "next update time" in context | §3.2, §4.4, §7 `/current-state` | MVP |
| Linked-alert read view (`LinkedAlertView`) | §3.7, §7 `/linked-alerts` | MVP |
| `/context` page-load aggregate and its per-incident cache | §7, §10 NFR-03/NFR-05 | MVP |
| Evidence: kinds `GRAPH`, `LOG_SNIPPET`, `SCREENSHOT`, `LINK`, `FILE`; 25 MB limit; content-based type checks; `BlobStore`; streamed download | §3.3, §4.3, §7 `/evidence` | MVP |
| Manual redaction `PARTIAL` / `REMOVED`, purge of originals, audit without content | §3.6, §7 `/redactions` | MVP |
| Access control (`IncidentAccess.canView/canEdit`, Viewer, paged seatless user, restricted incidents, cross-org) | §4.1, §7, §10 NFR-08, common §3.5 | MVP |
| Hypotheses and their status machine | §3.4, §7 `/hypotheses` | v1 |
| Recent changes snapshot, `ChangeFetch`, `ChangeSource` SPI, refresh rate limit | §3.5, §4.2, §7 `/recent-changes` | v1 |
| Dependency graph view | §3.7, §7 `/dependency-graph` | v1 |
| Similar past incidents via `PastIncidentSource` | §3.7, §4.2, §4.5, §7 `/similar-incidents` | v1 |
| `ContextSnapshotService`, `HypothesisService.find` (cross-module readers) | §4.1 | MVP / v1 |
| Lifecycle: records on `IncidentDeclared`, read-only after Closed except redaction, re-open, retention purge | §3.9, §6 | MVP |
| AI catch-up summary and its SPIs | §3.8, §4.2, §7 `/catch-up-summary` | Later |
| Frontend panels inside the incident page (F6) | §8 | MVP / v1 / Later |
| Module boundaries (`ModuleStructureTest`) | §9, AC 20 | MVP |
| Events published / consumed, audit events | §5, §6 | All |

### 1.2 Out of scope

- Incident, affected-service editing, alerts and `IncidentAccess` internals (`incident` module) — used through fakes/real `incident.api` only.
- Cadence / next-update storage (`comms`), Slack pin rendering internals (`integrations`), timeline entry rendering (`timeline`), PIR archive search internals (`pir`) — covered only where context's contract with them is asserted.
- Concrete `ChangeSource` connectors (GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly) — owned by `integrations`.
- Automatic PII detection (deferred, F3); direct-upstream toggle for recent changes (F1, candidate); per-region buckets (F5, candidate).
- `apps/status-page` (context data is internal, FR-COM-07) — only a negative check is included.

### 1.3 Test levels

| Level | Meaning in this plan | Tooling (indicative) |
|-------|----------------------|----------------------|
| Unit | Domain rules, validators, status machine, type sniffing, redaction range logic; fixed `Clock` | JUnit 5, AssertJ |
| Integration | Module with Spring context: services + persistence + local-disk `BlobStore` + fake SPIs + event capture | Spring Modulith `@ApplicationModuleTest`, `Scenario`, Testcontainers (PostgreSQL) |
| API | REST through `firebreak-app` (exception → `ApiError` mapping, auth, headers) | MockMvc / RestAssured |
| Contract | Event record shape and semantics for published and consumed events; SPI contract against `pir` / `integrations` / `timeline` implementations | Spring Modulith `PublishedEvents`, consumer-driven tests |
| E2E/UI | Web app incident page, Context tab, live push, mobile, accessibility | Playwright, axe-core |
| NFR | Latency, load, security headers, storage encryption, retention | k6/Gatling, ZAP, storage inspection |

### 1.4 Conventions

- **Test ID:** `TC-CTX-<AREA>-NNN`. Areas: `IMP` impact, `CS` current state, `ALR` linked alerts, `AGG` `/context` aggregate, `EVD` evidence attach/download, `RED` redaction, `ACC` access control, `HYP` hypotheses, `CHG` recent changes, `DEP` dependency graph, `SIM` similar incidents, `SNAP` snapshot / cross-module readers, `LIFE` lifecycle and consumed events, `CUP` catch-up summary, `UI` frontend, `ARCH` module structure, `EVT` event contracts (§3), `NFR` non-functional (§4).
- All REST paths are relative to `/api/v1/incidents/{incidentId}`.
- **"Assumption:"** marks an expected result the spec does not state; each has a matching entry in §7.
- Create endpoints (`POST /evidence`, `POST /hypotheses`) — the spec does not name the success status; tests expect **201** (Assumption, §7 G-01). Any 2xx with the created body is acceptable until fixed.
- "No event" means: no context event and no `AuditEvent` captured within the test transaction and after commit.
- Error rows expect an `ApiError` body (`code`, `message`, `details[]`, `traceId`) mapped by `app`: `ValidationException` → 400, `ForbiddenException` → 403, `NotFoundException` → 404, `ConflictException` → 409.
- Phase tags in Ref: **[v1]**, **[Later]**; no tag = MVP.

### 1.5 Test data / fixtures

| Fixture | Description |
|---------|-------------|
| Clock | Fixed `Clock` at `T0 = 2026-12-03T10:00:00Z`, advanceable. |
| Orgs | `O1` (main), `O2` (other tenant). |
| Users (O1) | `U-admin` (Admin), `U-resp` (Responder), `U-resp2` (Responder), `U-view` (Viewer), `U-paged` (Viewer, no seat, paged into `I1` and `I2`), `U-out` (Responder, not member of `I2`). |
| Users (O2) | `U-o2` (Admin of O2). |
| Services (O1 catalog) | `S1`, `S2` affected; `S3` upstream of `S1`; `S4` downstream of `S1`; `S5` upstream of `S3` (2 hops); `S6` upstream of `S5` (3 hops); `S7` 4 hops; `SA`↔`SB` cycle; `SX` archived. |
| Incidents (O1) | `I1` normal, Investigating, affected `S1,S2`, detected `T0-1h`, declared `T0-50m`; `I2` restricted, members `U-resp`, `U-view`, paged `U-paged`; `I3` Closed (PIR published); `I4` normal, no detected time, declared `T0-2h`; `I5` normal, no alerts, no affected services. |
| Incident (O2) | `I9` normal. |
| Alerts (from `incident.api` fake) | `A1` FIRING with `sourceUrl`; `A2` RESOLVED; `A3` no `sourceUrl`; fingerprints `fp-1`, `fp-2`. |
| ChangeSource fakes | `FakeGithub` (`github`), `FakeArgo` (`argocd`), each with configurable records, delay, exception, `isConfigured` flag; call recorder. |
| PastIncidentSource | `FakePastIncidentSource` (call recorder) and the real `pir` implementation with seeded archive: `P1` (shares `S1` + `fp-1`, Resolved 2 months ago), `P2` (title words only), `P3` restricted (member `U-resp` only), `P4` 13 months old, `P5` in `O2`, `P6` still Investigating. |
| Files | `png_1k.png`, `png_25MiB_exact.png`, `png_25MiB_plus1.png`, `file_26MB.png`, `jpeg.jpg`, `anim.gif`, `img.webp`, `app.log` (UTF-8), `app_with_nul.log`, `latin1.log` (invalid UTF-8), `bom.log`, `doc.pdf`, `fake.pdf` (no `%PDF-`), `data.csv`, `data.json`, `bad.json`, `empty.png` / `empty.json` / `empty.txt` (0 bytes), `tool.exe` (`MZ`), `pic.svg`, `page.html`, `arch.zip`, `notes.docx`, `polyglot.png` (PNG + HTML tail), `js.pdf` (PDF with JavaScript), `nested.json` (10,000 levels), `formula.csv` (`=HYPERLINK(...)`). |
| Infrastructure | PostgreSQL (Testcontainers), local-disk `BlobStore` adapter plus a spy/faulty variant, event capture (`PublishedEvents`), audit capture, app push relay probe (WebSocket/SSE client). |
| PII marker | Snippet text `user jane.doe@example.com card 4111111111111111` used to grep DB, blob store, audit log, events and application logs after redaction. |

---

## 2. Test cases

### 2.1 Impact summary (IMP) — FR-CTX-01

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-IMP-001 | Empty impact after declaration | `IncidentDeclared` for `I1` without `impactSummary` consumed | `GET /impact` as `U-view` | 200; `summary` = "", `affectedCustomers` = [], `affectedRegions` = [], initial `version` (value per G-02), `updatedAt` set | Integration | §3.1, §3.9, §6 |
| TC-CTX-IMP-002 | Impact seeded from declaration | `IncidentDeclared` carries `impactSummary` = "Checkout failing for EU users" | `GET /impact` | 200; `summary` equals the seeded text; customers/regions empty | Integration | §6 `IncidentDeclared` |
| TC-CTX-IMP-003 | Responder updates summary, customers, regions | `I1`, impact at version v | `PUT /impact` as `U-resp` {summary "Payments down", affectedCustomers ["Acme","Globex"], affectedRegions ["eu-west-1"], expectedVersion v} | 200; body has new values, `version` = v+1, `updatedBy` = `U-resp`, `updatedAt` = T0; one `ImpactSummaryUpdated` (summary, customers, regions, version v+1); one `AuditEvent` UPDATED with before/after | API | §3.1, §5, NFR-07, FR-CTX-01 |
| TC-CTX-IMP-004 | Admin updates impact | `I1` | `PUT /impact` as `U-admin` with current version | 200; version +1; event published | API | §7 Edit access |
| TC-CTX-IMP-005 | Paged seatless user updates impact | `U-paged` paged into `I1`, no seat | `PUT /impact` as `U-paged` | 200; `updatedBy` = `U-paged`; event published | API | AC 11, FR-ADM-06 |
| TC-CTX-IMP-006 | Viewer reads impact | `I1` | `GET /impact` as `U-view` | 200 with current values | API | §7 View access |
| TC-CTX-IMP-007 | Summary may be cleared | `I1` with non-empty summary | `PUT /impact` summary "" | 200; summary ""; version +1 | API | §3.1 "may be empty" |
| TC-CTX-IMP-008 | Summary at max length | `I1` | `PUT /impact` summary of exactly 2,000 chars | 200; stored unchanged (2,000 chars) | Unit | §3.1 ≤ 2,000 |
| TC-CTX-IMP-009 | 50 customers, each 100 chars | `I1` | 50 unique customers of 100 chars each | 200; all 50 stored in order | Unit | §3.1 ≤ 50, ≤ 100 |
| TC-CTX-IMP-010 | 30 regions, each 64 chars | `I1` | 30 unique regions of 64 chars each | 200; all 30 stored | Unit | §3.1 ≤ 30, ≤ 64 |
| TC-CTX-IMP-011 | Second viewer sees change without reload | Two browsers on `I1` (`U-resp` editing, `U-view` watching) | `U-resp` saves impact in `ImpactCard` | `U-view`'s `ImpactCard` shows new text and chips within 2 s, no reload | E2E/UI | AC 1, NFR-03 |
| TC-CTX-IMP-012 | Update from Slack via integrations | `integrations` calls `ImpactService.update` with `IntegrationActor("slack")` on behalf of `U-resp` | Service call | Update stored; event `actor` is the `IntegrationActor`; audit actor same | Integration | §4.1 last line |
| TC-CTX-IMP-013 | Customer/region autocomplete from org history | `O1` used "Acme" and "eu-west-1" on `I3` | Type "Ac" in `ImpactCard` customer chip input | Suggestion "Acme" shown; no suggestion from `O2` values. Assumption: suggestion endpoint/shape TBD (G-03) | E2E/UI | §3.1 design decision |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-IMP-014 | Summary over limit | `I1` version v | `PUT /impact` summary 2,001 chars | 400 `ApiError` (details name `summary`); version stays v; no event, no audit | API | §3.1 |
| TC-CTX-IMP-015 | Too many customers | `I1` | 51 customers | 400; nothing stored; no event | API | §3.1 ≤ 50 |
| TC-CTX-IMP-016 | Customer entry too long | `I1` | One customer of 101 chars | 400; details point at the entry index | API | §3.1 ≤ 100 chars |
| TC-CTX-IMP-017 | Duplicate customers differing in case | `I1` | customers ["Acme","ACME"] | 400 (unique, case-insensitive); no event | Unit | §3.1 |
| TC-CTX-IMP-018 | Too many regions | `I1` | 31 regions | 400; no event | API | §3.1 ≤ 30 |
| TC-CTX-IMP-019 | Region entry too long | `I1` | One region of 65 chars | 400 | Unit | §3.1 ≤ 64 |
| TC-CTX-IMP-020 | Duplicate regions | `I1` | regions ["eu-west-1","eu-west-1"] | 400 | Unit | §3.1 unique |
| TC-CTX-IMP-021 | Stale expectedVersion | `I1` at version v+1 (another user saved) | `PUT /impact` with expectedVersion v | 409 `ConflictException`; stored values unchanged; no event, no audit | API | §3.1 optimistic lock, §7 |
| TC-CTX-IMP-022 | expectedVersion missing | `I1` | `PUT /impact` without expectedVersion | Assumption: 400 (field required for optimistic lock) (G-02) | API | §7 body |
| TC-CTX-IMP-023 | Viewer cannot update | `I1` | `PUT /impact` as `U-view` | 403 `ForbiddenException`; no event | API | AC 11 |
| TC-CTX-IMP-024 | Non-member on restricted incident | `I2` restricted | `GET /impact` and `PUT /impact` as `U-out` | 404 on both; no event | API | AC 12, NFR-08 |
| TC-CTX-IMP-025 | Cross-org access | `U-o2` authenticated in `O2` | `GET /impact` for `I1` | 404 (no existence leak) | API | common §3.5, NFR-08 |
| TC-CTX-IMP-026 | Unknown incident | — | `GET /impact` for random UUID | 404 `ApiError` | API | §4.1 `NotFoundException` |
| TC-CTX-IMP-027 | Update after Closed | `I3` Closed | `PUT /impact` as `U-resp` with current version | 409; no change; no event | API | AC 19, §3.9 |
| TC-CTX-IMP-028 | Malformed body | `I1` | `PUT /impact` with invalid JSON / wrong types (customers as string) | 400 `ApiError`; no event | API | common §3.6 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-IMP-029 | Concurrent edits, same version | `I1` at version v | `U-resp` and `U-resp2` send `PUT /impact` with expectedVersion v in parallel | Exactly one 200 (version v+1), the other 409; exactly one `ImpactSummaryUpdated` | Integration | §3.1 optimistic lock |
| TC-CTX-IMP-030 | Unicode counted as characters | `I1` | Customer "株式会社テスト😀" padded to 100 chars incl. emoji; summary of 2,000 mixed CJK/emoji chars | 200; stored byte-exact; limit counted in characters (unit of count per G-04) | Unit | §3.1 |
| TC-CTX-IMP-031 | XSS payload stored as text | `I1` | summary `<script>alert(1)</script>`, customer `<img src=x onerror=alert(1)>` | 200; returned verbatim as JSON string; `ImpactCard` renders it as text, no script runs | API + E2E/UI | NFR-06 OWASP |
| TC-CTX-IMP-032 | Blank customer entry | `I1` | customers ["Acme","  "] | Assumption: 400 (blank tag not meaningful) (G-05) | Unit | §3.1 |
| TC-CTX-IMP-033 | Regions differing only in case | `I1` | regions ["EU","eu"] | Behaviour recorded; spec says "unique" without case rule (G-05). Assumption: accepted as distinct | Unit | §3.1 |
| TC-CTX-IMP-034 | No-op update | `I1` version v | `PUT /impact` with identical values and expectedVersion v | Assumption: 200, version v+1, event published (spec: "+1 on each change") (G-06) | Integration | §3.1 |
| TC-CTX-IMP-035 | Null lists | `I1` | affectedCustomers `null`, affectedRegions omitted | Assumption: 400 for null; omitted treated as empty list is NOT assumed (G-05) | API | §3.1 |
| TC-CTX-IMP-036 | Order of tags preserved | `I1` | customers ["Zeta","Acme"] | GET returns ["Zeta","Acme"] in the sent order | Integration | §3.1 list |
| TC-CTX-IMP-037 | Per-incident isolation | `I1`, `I4` | Update `I1` impact | `I4` impact and version unchanged; event `incidentId` = `I1` | Integration | §3 all entities carry incidentId |

### 2.2 Current-state summary (CS) — FR-CTX-02

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-CS-001 | No current state yet | `I1` just declared | `GET /current-state`; `CurrentStateService.current(I1)` | 204 no body; `Optional.empty()` | API | §7, §3.9 |
| TC-CTX-CS-002 | First update creates version 1 | No revisions | `PUT /current-state` as `U-resp` {whatWeKnow "DB primary down", whatWeAreDoing "Failing over", expectedVersion per G-07} | 200; `version` = 1, `author` = `U-resp`, `createdAt` = T0; one `CurrentStateUpdated` (version 1); one `AuditEvent` CREATED | API | §3.2, §5 |
| TC-CTX-CS-003 | Every update is a new revision; history newest first | Version 1 exists | `PUT` with expectedVersion 1 (new texts), then `GET /current-state/history` | `PUT` 200 version 2; history = [v2, v1]; v1 fields, author and createdAt byte-identical to before | API | AC 3, §3.2 |
| TC-CTX-CS-004 | Only "what we know" | Version n | whatWeKnow "X", whatWeAreDoing "" | 200; version n+1 | Unit | §3.2 at least one non-blank |
| TC-CTX-CS-005 | Only "what we're doing" | Version n | whatWeKnow "", whatWeAreDoing "Rolling back" | 200; version n+1 | Unit | §3.2 |
| TC-CTX-CS-006 | Both fields at max length | Version n | Each field 4,000 chars | 200; stored unchanged | Unit | §3.2 ≤ 4,000 |
| TC-CTX-CS-007 | No next-update field anywhere in context API | Version ≥ 1 | `GET /current-state`, `GET /current-state/history`, `GET /context`, `CurrentStateView` JSON schema | No field named like `nextUpdate*`, `nextDueAt`, `cadence*`; context makes no call to comms | API + Contract | AC 5, §4.4 |
| TC-CTX-CS-008 | Viewer reads current and history | Version 2 | `GET /current-state`, `GET /current-state/history` as `U-view` | 200 / 200 | API | §7 View |
| TC-CTX-CS-009 | Paged seatless user updates | `U-paged` on `I1` | `PUT /current-state` | 200; `author` = `U-paged` | API | AC 11, FR-ADM-06 |
| TC-CTX-CS-010 | Update from Slack | `integrations` calls `CurrentStateService.update` with `IntegrationActor` | Service call | Revision `author` = the `IntegrationActor`; event actor same | Integration | §4.1 |
| TC-CTX-CS-011 | Slack pin renderable from events | Test listener in `integrations` subscribed to `CurrentStateUpdated` and `UpdateCadenceChanged` | Publish update (v3), then comms publishes `UpdateCadenceChanged` (nextDueAt T0+30m) | Listener renders pin text containing v3 know/doing and "next update T0+30m" using only the two events' fields | Contract | AC 4, §4.4 |
| TC-CTX-CS-012 | Versions contiguous | No revisions | 20 sequential updates with correct expectedVersion | Versions 1..20, no gaps, no duplicates (DB PK) | Integration | §3.2 "no gaps" |
| TC-CTX-CS-013 | Current is the highest version | 3 revisions | `GET /current-state` | Returns version 3 content | Integration | §3.2 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-CS-014 | Stale expectedVersion | Current version 2 | `PUT /current-state` expectedVersion 1 | 409 `ConflictException`; no revision 3; history unchanged; no `CurrentStateUpdated`; no audit | API | AC 2, §3.2 |
| TC-CTX-CS-015 | expectedVersion ahead of current | Current version 2 | expectedVersion 5 | 409; no revision | API | §3.2 mismatch |
| TC-CTX-CS-016 | Both fields empty | Version n | whatWeKnow "", whatWeAreDoing "" | 400 `ValidationException`; no revision; no event | API | §3.2 |
| TC-CTX-CS-017 | Both fields whitespace only | Version n | "   " and "\n\t" | 400 (blank = whitespace only) | Unit | §3.2 non-blank |
| TC-CTX-CS-018 | whatWeKnow too long | Version n | 4,001 chars | 400; no revision | Unit | §3.2 |
| TC-CTX-CS-019 | whatWeAreDoing too long | Version n | 4,001 chars | 400; no revision | Unit | §3.2 |
| TC-CTX-CS-020 | Viewer cannot update | `I1` | `PUT /current-state` as `U-view` | 403; no event | API | AC 11 |
| TC-CTX-CS-021 | Non-member on restricted incident | `I2` | `GET /current-state`, `PUT /current-state`, `GET /current-state/history` as `U-out` | 404 on all three | API | AC 12 |
| TC-CTX-CS-022 | Update after Closed | `I3` Closed | `PUT /current-state` with correct version | 409; no revision; no event | API | AC 19 |
| TC-CTX-CS-023 | Old revisions cannot be changed | Version 2 | `PUT`/`PATCH`/`DELETE /current-state/history/1` | 404 or 405 (no such route); v1 unchanged | API | §3.2 append-only |
| TC-CTX-CS-024 | Client tries to set next update time | Version n | Body includes `nextUpdateAt` | Assumption: unknown field ignored, not persisted, not echoed (G-08); revision created | API | §4.4 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-CS-025 | Concurrent updates, same expectedVersion | Version 4 | Two responders `PUT` with expectedVersion 4 in parallel | One 200 (version 5), one 409; exactly one revision 5, no version 6; one event | Integration | §3.2 |
| TC-CTX-CS-026 | History with no revisions | No revisions | `GET /current-state/history` | Assumption: 200 [] (G-07) | API | §7 |
| TC-CTX-CS-027 | Unicode and XSS text | Version n | Emoji/CJK/RTL text; `<script>` in whatWeKnow | 200; stored verbatim; `CurrentStatePanel` shows text, no script runs | API + E2E/UI | NFR-06 |
| TC-CTX-CS-028 | Numbering continues after re-open | `I3` Closed with v3; re-opened via `IncidentStateChanged` | `PUT` expectedVersion 3 | 200 version 4; history keeps v1..v3 | Integration | §3.9, §6 |
| TC-CTX-CS-029 | Same timestamp revisions | Fixed clock, two updates at T0 | `GET /current-state/history` | Ordered by version desc (v2 before v1) regardless of equal `createdAt` | Integration | §7 newest first |
| TC-CTX-CS-030 | expectedVersion for first update | No revisions | Try expectedVersion 0, null, 1 | Exactly one convention accepted, the others 409/400; documented (G-07) | API | §3.2 |

### 2.3 Linked alerts (ALR) — FR-CTX-03

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-ALR-001 | List linked alerts with state and dashboard | `I1` has `A1` (FIRING) and `A2` (RESOLVED) in `incident.api` | `GET /linked-alerts` | 200; two `LinkedAlertView`s with `alertId`, `source`, `title`, `state` FIRING/RESOLVED, `firstFiredAt`, `resolvedAt`, `dashboardUrl` = incident's `sourceUrl` | API | AC 6, §3.7 |
| TC-CTX-ALR-002 | resolvedAt only for resolved | Same | Inspect items | `A2.resolvedAt` set; `A1.resolvedAt` null | Unit | §3.7 |
| TC-CTX-ALR-003 | Incident without alerts | `I5` | `GET /linked-alerts` | 200 [] | API | §7 |
| TC-CTX-ALR-004 | Viewer reads alerts | `I1` | `GET /linked-alerts` as `U-view` | 200 | API | §7 View |
| TC-CTX-ALR-005 | State is read live from incident | `A1` FIRING; then `AlertStateChanged` → RESOLVED in incident fake | `GET /linked-alerts` again | `A1` now RESOLVED with `resolvedAt`; no context write occurred | Integration | §6 last para, §3.7 |
| TC-CTX-ALR-006 | Context stores no alert data | After ALR-001..005 | Inspect context schema/tables | No table/column holding alert ids, titles, states or URLs | Integration | §1 "Context stores no alert data" |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-ALR-007 | Restricted non-member | `I2` with alerts | `GET /linked-alerts` as `U-out` | 404; `AlertQueryService` not called for data (access check first) | API | AC 12 |
| TC-CTX-ALR-008 | Cross-org | `U-o2` | `GET /linked-alerts` for `I1` | 404 | API | NFR-08 |
| TC-CTX-ALR-009 | Unknown incident | — | `GET /linked-alerts` random id | 404 | API | §4.1 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-ALR-010 | Alert resolved before it was linked | `A2` resolved at T0-30m, linked at T0-10m (out-of-order delivery) | `GET /linked-alerts` | `A2` RESOLVED, `resolvedAt` T0-30m; no error | Integration | §3.7 |
| TC-CTX-ALR-011 | Alert unlinked / moved to another incident | `A1` moved from `I1` to `I4` in incident | `GET` on `I1` and `I4` | `A1` absent on `I1`, present on `I4` | Integration | §3.7 |
| TC-CTX-ALR-012 | Alert without sourceUrl | `A3` | `GET /linked-alerts`; open `LinkedAlertsList` | `dashboardUrl` null; UI shows no "Open dashboard" link | API + E2E/UI | §3.7, §8 |
| TC-CTX-ALR-013 | Unsafe dashboard URL scheme | Incident fake returns `sourceUrl` = `javascript:alert(1)` | Render `LinkedAlertsList` | Assumption: link not rendered as clickable (only http/https) (G-09) | E2E/UI | NFR-06 |
| TC-CTX-ALR-014 | Many alerts | `I1` with 200 linked alerts | `GET /linked-alerts` | 200 with all 200 (no pagination specified; G-10) | API | §7 |
| TC-CTX-ALR-015 | Flapping alert | `A1` FIRING → RESOLVED → FIRING | `GET /linked-alerts` | Reflects incident's current state (FIRING); `resolvedAt` per incident.api value | Integration | FR-CTX-03 "current state" |

### 2.4 `/context` aggregate (AGG) — NFR-03, NFR-05

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-AGG-001 | One call returns page data | `I1` with impact, current state v2, alerts `A1`,`A2`, 3 evidence, 2 hypotheses | `GET /context` | 200; impact, current state v2, linked alerts, counts (evidence, hypotheses, … per G-11) | API | §7 `/context` |
| TC-CTX-AGG-002 | Aggregate before any current state | `I1` new | `GET /context` | 200; current state absent/null; impact present | API | §7 |
| TC-CTX-AGG-003 | Viewer reads aggregate | `I1` | `GET /context` as `U-view` | 200 | API | §7 View |
| TC-CTX-AGG-004 | Local data only | Spy on `ChangeSource`, `PastIncidentSource`, catalog graph, comms | `GET /context` | Zero calls to any SPI, catalog graph or comms | Integration | §10 NFR-03 |
| TC-CTX-AGG-005 | Cache evicted on impact change | `GET /context` warmed | `PUT /impact`; `GET /context` | Second GET returns new impact and version | Integration | §10 NFR-05 |
| TC-CTX-AGG-006 | Cache evicted on every context event | Warm cache | For each event in §5 trigger the write, then GET | Each GET reflects the write (current state, evidence count, hypothesis count, …) | Integration | §10 NFR-05 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-AGG-007 | Warm cache does not bypass access | `U-resp` (member) warmed cache for `I2` | `GET /context` on `I2` as `U-out` | 404 | API | AC 12, NFR-08 |
| TC-CTX-AGG-008 | Cross-org | `U-o2` | `GET /context` for `I1` | 404 | API | NFR-08 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-AGG-009 | Cache is per incident | `I1`, `I4` both cached | Update `I1` | `I4` cache entry still served (no eviction), `I1` refreshed | Integration | §10 NFR-05 |
| TC-CTX-AGG-010 | Incident made restricted while cached | `I1` cached, `U-out` could view | `IncidentVisibilityChanged` → restricted (members exclude `U-out`); `GET /context` as `U-out` | 404 immediately | Integration | NFR-08 |
| TC-CTX-AGG-011 | Alert state change visible in aggregate | Cache warm with `A1` FIRING | `AlertStateChanged` → RESOLVED; `GET /context` | Assumption: `A1` RESOLVED (eviction trigger for alert changes unspecified, G-12) | Integration | §10, §6 |
| TC-CTX-AGG-012 | Counts after REMOVED redaction | 3 evidence, one REMOVED | `GET /context` | Count rule (tombstone counted or not) per G-11 | API | §7 |
| TC-CTX-AGG-013 | Aggregate has no next-update field | Any | `GET /context` | No `nextUpdate*` field | API | AC 5 |

### 2.5 Evidence attach and download (EVD) — FR-CTX-06, decision F4, NFR-06, NFR-08

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-EVD-001 | Attach LINK | `I1` | `POST /evidence` JSON {kind LINK, title "Grafana panel", url `https://grafana.example/d/abc`} as `U-resp` | 201 (Assumption G-01); `EvidenceView` kind LINK, url, `attachedBy` `U-resp`, `attachedAt` T0, redaction NONE; one `EvidenceAttached` (evidenceId, kind LINK, title, url, capturedAt); one `AuditEvent` CREATED (metadata only) | API | §3.3, §5, §7 |
| TC-CTX-EVD-002 | Attach pasted LOG_SNIPPET | `I1` | JSON {kind LOG_SNIPPET, title "NPE trace", textBody 10 KB UTF-8} | 201; `textBody` stored inline, no blob; event url null; audit holds no textBody | API | §3.3, §5 |
| TC-CTX-EVD-003 | Attach SCREENSHOT (PNG) | `I1` | multipart: kind SCREENSHOT, title, file `png_1k.png` | 201; blob with `contentType` image/png, `sizeBytes` 1024, `sha256` of the file | API | §3.3, §7 |
| TC-CTX-EVD-004 | Attach GRAPH image with dashboard link | `I1` | multipart: kind GRAPH, title, url `https://grafana/...`, file `img.webp`, capturedAt T0-40m | 201; blob and url both stored; `capturedAt` T0-40m | API | §3.3 GRAPH optional url + blob |
| TC-CTX-EVD-005 | Attach GRAPH as link only | `I1` | JSON {kind GRAPH, title, url} (no blob) | Assumption: 201 (both url and blob optional for GRAPH; G-13) | API | §3.3 |
| TC-CTX-EVD-006 | Upload `.log` file as LOG_SNIPPET | `I1` | multipart kind LOG_SNIPPET, `app.log` (UTF-8, 2 MB) | 201; blob stored, `textBody` null | API | AC 8, §3.3 |
| TC-CTX-EVD-007 | Upload PDF as FILE | `I1` | multipart kind FILE, `doc.pdf` (starts `%PDF-`) | 201; kind FILE, contentType application/pdf | API | AC 8, F4 |
| TC-CTX-EVD-008 | Upload CSV as FILE | `I1` | `data.csv` (valid UTF-8, no NUL) | 201; kind FILE | API | AC 8, F4 |
| TC-CTX-EVD-009 | Upload JSON as FILE | `I1` | `data.json` (parses) | 201; kind FILE | API | AC 8, F4 |
| TC-CTX-EVD-010 | JPEG, GIF, WEBP as SCREENSHOT | `I1` | Parametrized: `jpeg.jpg`, `anim.gif`, `img.webp` | 201 each; contentType from magic bytes | API | §3.3 images |
| TC-CTX-EVD-011 | PNG and JPEG as GRAPH | `I1` | Parametrized kind GRAPH with `png_1k.png`, `jpeg.jpg` | 201 each | API | §3.3 images → GRAPH |
| TC-CTX-EVD-012 | File exactly 25 MB | `I1` | `png_25MiB_exact.png` (size = limit per G-14) | 201; `sizeBytes` = limit | API | AC 8, F4 boundary |
| TC-CTX-EVD-013 | Timeline entry per kind | `timeline` module running | Attach LINK, LOG_SNIPPET, SCREENSHOT, GRAPH | Four `EvidenceAttached` events; timeline shows four entries with actor `U-resp` and timestamps | Integration (cross-module) | AC 7, FR-DOC-01 |
| TC-CTX-EVD-014 | Blob storage key and metadata | `I1` | Attach `png_1k.png` | BlobStore key = `{orgId}/{incidentId}/{evidenceId}/{uuid}`; stored bytes sha256 equals metadata `sha256` | Integration | §4.3 |
| TC-CTX-EVD-015 | capturedAt before attachedAt | `I1` | LOG_SNIPPET with capturedAt T0-3h | 201; capturedAt T0-3h, attachedAt T0 | Unit | §3.3 |
| TC-CTX-EVD-016 | List evidence returns metadata only | 4 items of different kinds | `GET /evidence` | 200; per item id, kind, title, caption, url, contentType, sizeBytes, sha256, capturedAt, attachedBy/At, redaction; no `textBody`, no blob bytes | API | §7 "metadata only" |
| TC-CTX-EVD-017 | Get one evidence item | EVD-001 item | `GET /evidence/{id}` | 200 with same metadata as in list | API | §7 |
| TC-CTX-EVD-018 | Download image inline | EVD-003 item | `GET /evidence/{id}/content` | 200; bytes identical; `Content-Type: image/png`; `Content-Disposition: inline`; `X-Content-Type-Options: nosniff` | API | §4.3 Safety |
| TC-CTX-EVD-019 | Download non-image as attachment | PDF, CSV, JSON, .log items | `GET …/content` each | 200; bytes identical; `Content-Disposition: attachment; filename=…`; `nosniff` | API | §4.3 |
| TC-CTX-EVD-020 | Download pasted snippet | EVD-002 item | `GET …/content` | 200; body equals textBody; served as attachment, `nosniff` | API | §7 "streams blob or text" |
| TC-CTX-EVD-021 | Viewer can download | EVD-003 item | `GET …/content` as `U-view` | 200 | API | §7 View |
| TC-CTX-EVD-022 | Title and caption at max length | `I1` | title 200 chars, caption 2,000 chars | 201; stored unchanged | Unit | §3.3 |
| TC-CTX-EVD-023 | Paged seatless user attaches | `U-paged` | `POST /evidence` LINK | 201; `attachedBy` `U-paged` | API | AC 11 |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-EVD-024 | 26 MB upload rejected | `I1` | `file_26MB.png` kind SCREENSHOT | 400 `ApiError`; no evidence row; no blob left in BlobStore; no event; no audit | API | AC 8, F4 |
| TC-CTX-EVD-025 | One byte over limit, aborted while streaming | `I1` | `png_25MiB_plus1.png` | 400; server stops reading at limit+1 (does not buffer whole body); no blob, no row | Integration | §4.3 "checked while streaming" |
| TC-CTX-EVD-026 | Executable rejected | `I1` | `tool.exe` (MZ) as FILE, and renamed `tool.png` as SCREENSHOT | 400 both | API | AC 8 |
| TC-CTX-EVD-027 | PDF without magic bytes | `I1` | `fake.pdf` (text content, `.pdf` name, `application/pdf` header) as FILE | 400 | API | AC 8, §4.3 `%PDF-` |
| TC-CTX-EVD-028 | Invalid JSON | `I1` | `bad.json` as FILE | 400 | API | AC 8, §4.3 JSON must parse |
| TC-CTX-EVD-029 | Image extension with non-image content | `I1` | Text renamed `shot.png` with header image/png | 400 (magic bytes check) | API | §4.3 |
| TC-CTX-EVD-030 | Text with NUL bytes | `I1` | `app_with_nul.log` as LOG_SNIPPET; CSV with NUL as FILE | 400 both | Unit | §4.3 no NUL |
| TC-CTX-EVD-031 | Invalid UTF-8 text / CSV | `I1` | `latin1.log`; Latin-1 CSV with 0xE9 | 400 both | Unit | §4.3 valid UTF-8 |
| TC-CTX-EVD-032 | SVG rejected | `I1` | `pic.svg` as SCREENSHOT / GRAPH | 400 (not an allowed image type) | API | §3.3 allowed list, NFR-06 |
| TC-CTX-EVD-033 | Other disallowed types | `I1` | Parametrized `page.html`, `arch.zip`, `notes.docx`, MP4, TIFF | 400 each | API | §3.3 "Anything else is rejected" |
| TC-CTX-EVD-034 | LINK without url | `I1` | {kind LINK, title} | 400 (details `url`) | Unit | §3.3 url required for LINK |
| TC-CTX-EVD-035 | Non-http(s) URL | `I1` | url `javascript:alert(1)`, `file:///etc/passwd`, `ftp://x`, `data:text/html,…` for LINK and GRAPH | 400 each | Unit | §3.3 http/https only |
| TC-CTX-EVD-036 | Title missing, blank or too long | `I1` | title absent / "  " / 201 chars | 400 each | Unit | §3.3 title required ≤ 200 |
| TC-CTX-EVD-037 | Caption too long | `I1` | caption 2,001 chars | 400 | Unit | §3.3 |
| TC-CTX-EVD-038 | Pasted snippet over 64 KB | `I1` | textBody of 64 KB + 1 byte | 400 | Unit | §3.3 ≤ 64 KB |
| TC-CTX-EVD-039 | LOG_SNIPPET with text and file | `I1` | multipart with textBody field and `app.log` | 400 | Unit | §3.3 invariant "not both" |
| TC-CTX-EVD-040 | SCREENSHOT / FILE without blob | `I1` | JSON {kind SCREENSHOT, title}; {kind FILE, title} | 400 each | Unit | §3.3 blob required |
| TC-CTX-EVD-041 | Kind does not match file type | `I1` | PDF as SCREENSHOT; PNG as FILE; PNG as LOG_SNIPPET; JSON as SCREENSHOT | 400 each | API | §3.3 type → kind table |
| TC-CTX-EVD-042 | Field not allowed for kind | `I1` | SCREENSHOT with textBody; LINK with file; FILE with url | 400 each | Unit | §3.3 "exactly the fields required by kind" |
| TC-CTX-EVD-043 | Spoofed Content-Type header | `I1` | Part header `image/png`, bytes are `doc.pdf`, kind SCREENSHOT | 400 (content wins over header) | API | §4.3 "checked by content" |
| TC-CTX-EVD-044 | Viewer cannot attach | `I1` | `POST /evidence` as `U-view` (JSON and multipart) | 403; no blob written | API | AC 11 |
| TC-CTX-EVD-045 | Restricted non-member | `I2` with evidence `E2` | `POST /evidence`, `GET /evidence`, `GET /evidence/E2`, `GET /evidence/E2/content` as `U-out` | 404 on all four | API | AC 12 |
| TC-CTX-EVD-046 | Attach after Closed | `I3` | `POST /evidence` LINK | 409; no row; no event | API | AC 19 |
| TC-CTX-EVD-047 | Evidence id mismatches | `E1` belongs to `I1`; `E9` in `O2` | `GET /evidence/E1` under `I4`; `GET /evidence/E9` under `I1`; random id | 404 each | API | §4.1 NotFound, NFR-08 |
| TC-CTX-EVD-048 | Unknown kind | `I1` | kind `VIDEO` | 400 | Unit | §3.3 enum |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-EVD-049 | Zero-byte files | `I1` | `empty.png` SCREENSHOT; `empty.json` FILE; `empty.txt` LOG_SNIPPET | PNG 400 (no magic); JSON 400 (does not parse); text: behaviour undefined (G-15) | API | §4.3 |
| TC-CTX-EVD-050 | 64 KB boundary | `I1` | textBody exactly 64 KB; 64 KB + 1 | Exact accepted; +1 rejected; unit (KB vs KiB, bytes vs chars) per G-14 | Unit | §3.3 |
| TC-CTX-EVD-051 | UTF-8 BOM text | `I1` | `bom.log` | Accepted as valid UTF-8 (BOM handling per G-15) | Unit | §4.3 |
| TC-CTX-EVD-052 | Pathological JSON | `I1` | `nested.json` (10,000 levels) and a 25 MB JSON | Never 500 / no stack overflow; Assumption: either 201 or 400 with `ApiError` (G-15) | Integration | §4.3, NFR-06 |
| TC-CTX-EVD-053 | Unicode and CRLF in filename | `I1` | Filename `résumé 報告.pdf`, and `a\r\nSet-Cookie: x=1.pdf` | Upload 201; download `Content-Disposition` uses safe RFC 5987 encoding; no injected header | API | §4.3, NFR-06 |
| TC-CTX-EVD-054 | XSS in title/caption | `I1` | title `<img src=x onerror=alert(1)>` | 201; stored verbatim; `EvidenceList` renders as text | API + E2E/UI | NFR-06 |
| TC-CTX-EVD-055 | Same file twice | `I1` | Upload `png_1k.png` twice | Assumption: two evidence items, same sha256, distinct blob keys, two events (no dedupe specified, G-16) | Integration | §3.3 |
| TC-CTX-EVD-056 | Client aborts mid-upload | `I1` | Close connection after 10 MB | No evidence row; no orphan blob after cleanup; no event | Integration | §4.3 |
| TC-CTX-EVD-057 | BlobStore write fails | Faulty BlobStore throws on `put` | Attach screenshot | 5xx `ApiError` with traceId; no row; no event; no audit | Integration | §4.3 |
| TC-CTX-EVD-058 | Concurrent uploads | `I1` | 10 parallel 5 MB uploads | 10 items, 10 distinct keys, 10 events; all sha256 match | Integration | §4.3 |
| TC-CTX-EVD-059 | capturedAt in the future | `I1` | capturedAt T0+1d | Behaviour unspecified (G-17); Assumption: 400 | Unit | §3.3 |
| TC-CTX-EVD-060 | Polyglot image | `I1` | `polyglot.png` (valid PNG magic + HTML tail) | 201; served `image/png` inline with `nosniff`; browser does not execute HTML | API | §4.3 nosniff |
| TC-CTX-EVD-061 | PDF with JavaScript | `I1` | `js.pdf` | 201; served as attachment only (never inline) | API | §4.3 |
| TC-CTX-EVD-062 | No direct storage URL leaked | Items of every kind | Scan all JSON responses and events | No BlobStore host, bucket key, pre-signed query (`X-Amz-Signature` etc.) anywhere | API + Contract | §4.3 Download, NFR-08 |
| TC-CTX-EVD-063 | Animated GIF | `I1` | `anim.gif` SCREENSHOT | 201 | API | §3.3 |
| TC-CTX-EVD-064 | CSV formula content | `I1` | `formula.csv` | 201; stored verbatim; downloaded as attachment (neutralising formulas not specified, G-18) | API | §4.3 |
| TC-CTX-EVD-065 | GRAPH with neither url nor image | `I1` | {kind GRAPH, title} | Behaviour unspecified (G-13); Assumption: 400 | Unit | §3.3 |
| TC-CTX-EVD-066 | `.txt` log file | `I1` | UTF-8 `notes.txt` kind LOG_SNIPPET | 201 | API | §3.3 `.txt` |

### 2.6 Redaction (RED) — NFR-08, decision F3

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-RED-001 | PARTIAL redaction of pasted snippet | Snippet with PII marker at chars [5,25) and [31,47) | `POST /evidence/{id}/redactions` {mode PARTIAL, ranges [[5,25],[31,47]], reason "PII"} as `U-resp` | 200; `/content` shows `[REDACTED]` at both ranges, rest unchanged; DB row, BlobStore, audit log, events contain no original marker; `redaction` PARTIAL, `redactedBy` `U-resp`, `redactedAt` T0, `reason` "PII"; one `EvidenceRedacted` (mode PARTIAL, reason) | Integration | AC 9, §3.6 |
| TC-CTX-RED-002 | PARTIAL on uploaded `.log` file | `app.log` item with PII | PARTIAL with ranges | Blob replaced by redacted copy; old blob key deleted from BlobStore; `sha256`/`sizeBytes` updated; `/content` shows `[REDACTED]` | Integration | §3.6 LOG_SNIPPET file |
| TC-CTX-RED-003 | PARTIAL on CSV | `data.csv` item | PARTIAL ranges | As RED-002; result still valid UTF-8 | Integration | §3.6 FILE CSV |
| TC-CTX-RED-004 | PARTIAL on JSON | `data.json` item, range inside a string value | PARTIAL range | Blob replaced; original deleted; result parses | Integration | §3.6 FILE JSON |
| TC-CTX-RED-005 | PARTIAL on SCREENSHOT with masked image | `png_1k.png` item | multipart {mode PARTIAL, reason, masked file `masked.png`} | Original blob deleted; new blob type-checked and served; sha256 = masked file | Integration | §3.6 SCREENSHOT |
| TC-CTX-RED-006 | PARTIAL on GRAPH image | GRAPH with `img.webp` | Masked webp | As RED-005; url kept | Integration | §3.6 GRAPH image |
| TC-CTX-RED-007 | PARTIAL on PDF | `doc.pdf` item | Redacted PDF copy (valid `%PDF-`) | Original deleted; new served as attachment | Integration | §3.6 FILE PDF |
| TC-CTX-RED-008 | REMOVED on screenshot | Screenshot item | {mode REMOVED, reason "customer data"} | 200; blob gone from BlobStore; item becomes tombstone: title "Redacted evidence", who, when, reason; `/content` → 410; `EvidenceRedacted` mode REMOVED | Integration | AC 10, §3.6 |
| TC-CTX-RED-009 | REMOVED on LINK | LINK item | REMOVED | url and original title deleted; tombstone; `/content` 410 | Integration | §3.6 any kind |
| TC-CTX-RED-010 | REMOVED on pasted snippet | Snippet item | REMOVED | textBody overwritten (no original in DB); `/content` 410 | Integration | §3.6 |
| TC-CTX-RED-011 | REMOVED on FILE | CSV item | REMOVED | Blob deleted; tombstone | Integration | §3.6 |
| TC-CTX-RED-012 | Redaction allowed after Closed | `I3` Closed with snippet | PARTIAL and REMOVED on two items | 200 both; events published | API | AC 19, §3.9 |
| TC-CTX-RED-013 | Paged seatless user redacts | `U-paged` on `I1` | PARTIAL | 200; `redactedBy` `U-paged` | API | AC 11 |
| TC-CTX-RED-014 | Audit has metadata and sha256 only | After RED-001 and RED-008 | Inspect `AuditEvent` before/after | Contains evidenceId, kind, title (pre-removal), sizeBytes, sha256, redaction fields; never textBody, blob bytes or masked content | Integration | §3.6, §5, NFR-07 |
| TC-CTX-RED-015 | Timeline honours REMOVED | `timeline` running; LINK attached then REMOVED | Read timeline entry | Copied title/url scrubbed; PARTIAL leaves entry unchanged | Integration (cross-module) | §5 `EvidenceRedacted`, timeline T2 |
| TC-CTX-RED-016 | Redaction fields visible | After RED-001 | `GET /evidence/{id}` | `redaction` PARTIAL with `redactedBy`, `redactedAt`, `reason` | API | §3.3 |
| TC-CTX-RED-017 | Metadata kept on PARTIAL | After RED-001 | Compare item | title, caption, attachedBy, attachedAt, capturedAt unchanged | Integration | §3.6 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-RED-018 | Viewer cannot redact | `I1` | `POST …/redactions` as `U-view` | 403; content unchanged | API | AC 11 |
| TC-CTX-RED-019 | Restricted non-member | `I2` | `POST …/redactions` as `U-out` | 404 | API | AC 12 |
| TC-CTX-RED-020 | PARTIAL on LINK | LINK item | {mode PARTIAL, ranges} | Assumption: 400 (only REMOVED applies to LINK, §3.6 table) (G-19) | API | §3.6 |
| TC-CTX-RED-021 | PARTIAL image without masked file | Screenshot | {mode PARTIAL, reason} | 400; original kept | API | §3.6 |
| TC-CTX-RED-022 | Masked file fails type check | Screenshot | masked file `tool.exe`; masked `fake.pdf` for PDF item | 400; original kept | API | §3.6 "type-checked again" |
| TC-CTX-RED-023 | Masked file over 25 MB | Screenshot | `file_26MB.png` | 400; original kept | API | F4 |
| TC-CTX-RED-024 | Missing or unknown mode | Snippet | mode absent; mode `HIDE`; mode `NONE` | 400 each | Unit | §3.3 enum, §7 |
| TC-CTX-RED-025 | Invalid ranges | Snippet length 100 | ranges [[90,120]], [[-1,5]], [[10,5]], [] | Assumption: 400 each, nothing changed (G-20) | Unit | §3.6 |
| TC-CTX-RED-026 | Ranges on image item | Screenshot | {mode PARTIAL, ranges [[0,10]]} | Assumption: 400 (images need masked file) (G-19) | API | §3.6 |
| TC-CTX-RED-027 | Redact a REMOVED item again | Tombstone item | PARTIAL or REMOVED | Assumption: 410 Gone or 409 (G-21); tombstone unchanged; no event | API | §3.6 |
| TC-CTX-RED-028 | 410 does not leak to non-members | REMOVED item in `I2` | `GET …/content` as `U-out` | 404 (not 410) | API | AC 12 |
| TC-CTX-RED-029 | Reason missing | Snippet | PARTIAL without reason | Assumption: 400 (reason shown on tombstone; G-21) | API | §3.3, §7 body |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-RED-030 | Overlapping ranges | Snippet | ranges [[5,20],[10,30]] | Behaviour unspecified (G-20); Assumption: merged into one `[REDACTED]`, no original char left in 5..30 | Unit | §3.6 |
| TC-CTX-RED-031 | Range covering start, end, whole text | Snippet | [[0,5]]; [[len-5,len]]; [[0,len]] | 200; `[REDACTED]` placements correct; full range gives only `[REDACTED]` | Unit | §3.6 |
| TC-CTX-RED-032 | Multibyte characters at range edges | Snippet with emoji and CJK | Range ending inside a surrogate pair / multibyte sequence | Result is valid UTF-8; index unit per G-20 | Unit | §3.6 |
| TC-CTX-RED-033 | JSON broken by redaction | `data.json` | Range spanning a `":` token | Behaviour unspecified (G-22); test records whether rejected or stored invalid | Integration | §3.6 |
| TC-CTX-RED-034 | Second PARTIAL redaction | Item already PARTIAL | Another PARTIAL range | Assumption: 200; previous redacted copy also purged; one more event | Integration | §3.6 |
| TC-CTX-RED-035 | Download racing redaction | Large `.log` | Start `GET …/content` and redaction concurrently | After redaction commits, no new request serves original bytes; in-flight stream behaviour documented | Integration | §3.6 purge |
| TC-CTX-RED-036 | BlobStore delete fails | Faulty BlobStore throws on `delete` | REMOVED | Must not report a purge that did not happen: Assumption 5xx or retried purge job; original never served after a 200 (G-23) | Integration | §3.6, §4.3 |
| TC-CTX-RED-037 | No original in application logs | Debug logging on | RED-001 | App logs contain no PII marker | Integration | §3.6, NFR-08 |
| TC-CTX-RED-038 | Reason contains PII | Snippet | reason "remove jane.doe@example.com" | Stored and published in `EvidenceRedacted`; flagged as G-24 | Contract | §5 |
| TC-CTX-RED-039 | sha256 of short PII text | Snippet "4111111111111111" | REMOVED | Audit keeps sha256 of original (per spec); hash-guessing risk recorded (G-24) | Integration | §3.6 |
| TC-CTX-RED-040 | Masked image of a different type | PNG screenshot | Masked file is JPEG | Behaviour unspecified (G-19); Assumption: accepted if an allowed image type; contentType updated | API | §3.6 |

### 2.7 Access control (ACC) — NFR-08, FR-DEC-07, FR-ADM-06, common §3.5

Write endpoints (W): `PUT /impact`, `PUT /current-state`, `POST /evidence`, `POST /evidence/{id}/redactions`, `POST /hypotheses`, `POST /hypotheses/{id}/status`, `POST /recent-changes/refresh`. Read endpoints (R): every GET in spec §7 plus `POST /catch-up-summary` (View).

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-ACC-001 | Paged seatless user can call every W | `U-paged` paged into `I1`, no seat | Call each W with valid input | 2xx each | API | AC 11, FR-ADM-06 |
| TC-CTX-ACC-002 | Responder writes on normal incident without membership | `I1` not restricted; `U-resp2` not a participant | Call each W | 2xx each | API | §7 Edit |
| TC-CTX-ACC-003 | Restricted member Viewer reads | `U-view` member of `I2` | Each R | 200/204 each | API | §7 View |
| TC-CTX-ACC-004 | Admin break-glass into restricted | `U-admin` not member of `I2` | GET `/context` (404); break-glass add via incident (B6); GET again | 404 then 200 | Integration | B6, AC 12 |
| TC-CTX-ACC-005 | Restricted made normal | `I2` → normal (B7) | `GET /context` as `U-out` | 200 | Integration | B7 |
| TC-CTX-ACC-006 | API key on public API | API key of `O1` | Each R via API key | 200; same payloads as web | API | §7 last line, req §6 REST API |
| TC-CTX-ACC-007 | Java services enforce access | `RequestContext` of `U-out` on `I2`; of `U-view` on `I1` | Call `ImpactService.get`, `EvidenceService.openContent`, `HypothesisService.list`, `ContextSnapshotService.snapshot`; `U-view` calls `ImpactService.update` | `NotFoundException` for `U-out`; `ForbiddenException` for `U-view` update | Integration | §4.1, §10 NFR-08 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-ACC-008 | Viewer 403 on every W | `U-view`, `I1` | Call each W | 403 `ApiError` each; no state change, no event | API | AC 11 |
| TC-CTX-ACC-009 | Non-member 404 on every endpoint of restricted incident | `U-out`, `I2` with data of every type | Every R and W including `/evidence/{id}/content` | 404 each; same body as unknown incident | API | AC 12 |
| TC-CTX-ACC-010 | Cross-org 404 everywhere | `U-o2` | Every R and W on `I1` | 404 each | API | NFR-08 |
| TC-CTX-ACC-011 | Unauthenticated | No session, no key | Any endpoint | Assumption: 401 `ApiError` (app) (G-25) | API | common §3.6 |
| TC-CTX-ACC-012 | API key write permission | API key | Each W | Behaviour unspecified (G-25); record outcome | API | §7 |
| TC-CTX-ACC-013 | Viewer member of restricted cannot write | `U-view` member of `I2` | Each W | 403 | API | §7 Edit |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-ACC-014 | No existence leak | `I2` restricted; random UUID | Compare 404 bodies for `I2` (as `U-out`) and random id | Same `code`/`message` shape; no hint of existence | API | NFR-08 |
| TC-CTX-ACC-015 | ApiError shape | Trigger 400, 403, 404, 409, 410 | Inspect bodies | Each has `code`, `message`, `details[]`, `traceId` | API | common §2 `ApiError` |
| TC-CTX-ACC-016 | Pushed events respect access | `U-out` subscribed to push stream | Writes on `I2` | Assumption: `U-out` receives no `I2` context events (relay by app) (G-26) | Integration | §10, NFR-08 |
| TC-CTX-ACC-017 | Visibility change mid-session | `U-out` viewing `I1` | `I1` made restricted; `U-out` GETs evidence content | 404 at once (no cached grant) | Integration | NFR-08 |
| TC-CTX-ACC-018 | Paged user access revoked | `U-paged` access removed in incident | `PUT /current-state` as `U-paged` | 403 per `IncidentAccess.canEdit` | Integration | §7 Edit |

### 2.8 Hypotheses (HYP) — FR-CTX-07 [v1]

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-HYP-001 | Record hypothesis | `I1` | `POST /hypotheses` {statement "Connection pool exhausted"} as `U-resp` | 201 (G-01); status OPEN, `author` `U-resp`, `createdAt` T0; one `HypothesisRecorded` (hypothesisId, statement); audit CREATED | API | §3.4, §5 [v1] |
| TC-CTX-HYP-002 | OPEN → CONFIRMED with note | OPEN `H1` | `POST /hypotheses/H1/status` {to CONFIRMED, note "pool metrics at 100%"} | 200; status CONFIRMED, statusNote, `statusChangedBy`/`At` set; one `HypothesisStatusChanged` (from OPEN, to CONFIRMED, note) | API | §3.4 [v1] |
| TC-CTX-HYP-003 | OPEN → RULED_OUT with note | OPEN `H1` | {to RULED_OUT, note "DNS fine"} | 200; `HypothesisStatusChanged` published | API | AC 13 [v1] |
| TC-CTX-HYP-004 | CONFIRMED → OPEN with note | CONFIRMED `H1` | {to OPEN, note "new evidence"} | 200; status OPEN; event from CONFIRMED to OPEN | API | §3.4 reopen [v1] |
| TC-CTX-HYP-005 | RULED_OUT → OPEN with note | RULED_OUT `H1` | {to OPEN, note} | 200; event from RULED_OUT to OPEN | API | §3.4 [v1] |
| TC-CTX-HYP-006 | CONFIRMED → OPEN → RULED_OUT | CONFIRMED `H1` | Reopen with note, then rule out with note | 200, 200; two events in order | API | AC 14 [v1] |
| TC-CTX-HYP-007 | Several CONFIRMED allowed | `H1`, `H2` OPEN | Confirm both | Both CONFIRMED | Integration | §3.4 design decision [v1] |
| TC-CTX-HYP-008 | Confirming does not change incident state | `I1` Investigating | Confirm `H1` | Incident state unchanged; no call to incident state API; no `IncidentStateChanged` | Integration | §3.4, req §11.2 [v1] |
| TC-CTX-HYP-009 | Filter by status | `H1` OPEN, `H2` CONFIRMED, `H3` RULED_OUT | `GET /hypotheses?status=OPEN`, `=CONFIRMED`, `=RULED_OUT` | Each returns exactly the matching one | API | §7 [v1] |
| TC-CTX-HYP-010 | List all keeps ruled-out | Same | `GET /hypotheses` | All three, incl. RULED_OUT with its note | API | FR-CTX-07 [v1] |
| TC-CTX-HYP-011 | `find` for actions | `H1` exists | `HypothesisService.find(H1)` as `U-resp` | `Optional` with `H1` | Integration | §4.1, FR-ACT-03 [v1] |
| TC-CTX-HYP-012 | Max lengths | `I1` | statement 500 chars; note 1,000 chars | 201 / 200 | Unit | §3.4 [v1] |
| TC-CTX-HYP-013 | Viewer reads | `I1` | `GET /hypotheses` as `U-view` | 200 | API | §7 View [v1] |
| TC-CTX-HYP-014 | Paged seatless user records | `U-paged` | `POST /hypotheses` | 201 | API | AC 11 [v1] |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-HYP-015 | Rule out without note | OPEN `H1` | {to RULED_OUT} and {to RULED_OUT, note ""} | 400 both; status OPEN; no event | API | AC 13 [v1] |
| TC-CTX-HYP-016 | Confirm without note | OPEN `H1` | {to CONFIRMED} | 400; no event | API | §3.4 [v1] |
| TC-CTX-HYP-017 | Reopen without note | CONFIRMED `H1` | {to OPEN} | 400 | API | §3.4 [v1] |
| TC-CTX-HYP-018 | CONFIRMED → RULED_OUT | CONFIRMED `H1` | {to RULED_OUT, note} | 409; status CONFIRMED; no event | API | AC 14 [v1] |
| TC-CTX-HYP-019 | RULED_OUT → CONFIRMED | RULED_OUT `H1` | {to CONFIRMED, note} | 409 | API | §3.4 table [v1] |
| TC-CTX-HYP-020 | Statement blank or too long | `I1` | statement "" / "   " / 501 chars | 400 each | Unit | §3.4 [v1] |
| TC-CTX-HYP-021 | Note too long | OPEN `H1` | note 1,001 chars | 400 | Unit | §3.4 [v1] |
| TC-CTX-HYP-022 | Statement not editable | `H1` | `PUT`/`PATCH /hypotheses/H1` {statement} | 404/405; statement unchanged | API | §3.4 [v1] |
| TC-CTX-HYP-023 | Invalid status value | `I1` | `GET ?status=MAYBE`; {to MAYBE} | 400 each | API | §3.4 enum [v1] |
| TC-CTX-HYP-024 | Viewer cannot write | `I1` | `POST /hypotheses`, `POST …/status` as `U-view` | 403 each | API | AC 11 [v1] |
| TC-CTX-HYP-025 | Restricted non-member | `I2` | GET, POST, status as `U-out` | 404 each | API | AC 12 [v1] |
| TC-CTX-HYP-026 | Writes after Closed | `I3` with OPEN `H9` | Record; change status | 409 both | API | AC 19 [v1] |
| TC-CTX-HYP-027 | Unknown / foreign hypothesis | `H1` in `I1` | status change on `H1` under `I4`; random id | 404 | API | §4.1 [v1] |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-HYP-028 | Same-state transition | OPEN `H1` | {to OPEN, note} | Not in table (G-27); Assumption: 409 | Unit | §3.4 [v1] |
| TC-CTX-HYP-029 | Whitespace-only note | OPEN `H1` | note "   " | Assumption: 400 (blank counts as missing) | Unit | §3.4 [v1] |
| TC-CTX-HYP-030 | Concurrent confirm and rule-out | OPEN `H1` | Parallel CONFIRMED and RULED_OUT | Exactly one succeeds; the other 409 (from-state changed); one event (no version field specified, G-27) | Integration | §3.4 [v1] |
| TC-CTX-HYP-031 | Duplicate statements | `I1` | Record same statement twice | Assumption: two hypotheses (no uniqueness rule) | Unit | §3.4 [v1] |
| TC-CTX-HYP-032 | Unicode / XSS statement | `I1` | `<script>` + emoji statement | 201; rendered as text in `HypothesisBoard` | API + E2E/UI | NFR-06 [v1] |
| TC-CTX-HYP-033 | `find` respects access | `H2` in restricted `I2` | `find(H2)` as `U-out`; as `U-o2` | Empty `Optional` or `NotFoundException` (never the data) (G-28) | Integration | §4.1, NFR-08 [v1] |
| TC-CTX-HYP-034 | List order | 3 hypotheses | `GET /hypotheses` | Order unspecified (G-28); record behaviour | API | §7 [v1] |

### 2.9 Recent changes (CHG) — FR-CTX-04, decisions F1, F2, NFR-02 [v1]

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-CHG-001 | Fetch on declaration | `FakeGithub`, `FakeArgo` configured; `I1` declared with `S1`,`S2`, detected T0-1h | Consume `IncidentDeclared` | Each source called once with services {S1,S2}, from = T0-25h, to = T0; returned changes stored; `ChangeFetch` with both OK; `RecentChangesRefreshed` (changeCount, failedSources []) | Integration | AC 15, §3.5 [v1] |
| TC-CTX-CHG-002 | Window from declared time without detected time | `I4` (no detected, declared T0-2h) | Declaration fetch | from = T0-26h | Unit | §3.5 [v1] |
| TC-CTX-CHG-003 | Timed-out source | `FakeArgo` delays 15 s | Declaration fetch | Completes after ~10 s; `FakeGithub` changes stored; `FakeArgo` status FAILED/TIMED_OUT with message (see G-29); `failedSources` = ["argocd"] | Integration | AC 15, §4.2 [v1] |
| TC-CTX-CHG-004 | Throwing source | `FakeArgo` throws | Declaration fetch | No exception to caller; status FAILED + message; other source stored | Integration | §4.2, NFR-02 [v1] |
| TC-CTX-CHG-005 | Upstream services not fetched | `S3` upstream of `S1`, not affected | Declaration fetch; source also returns a change for `S3` | `S3` not in requested set; any `S3` change dropped | Integration | AC 15, F1 [v1] |
| TC-CTX-CHG-006 | Re-fetch on affected services change | `I1` fetched for {S1,S2} | `AffectedServicesChanged` → {S1,S4} | Sources called with {S1,S4}; snapshot updated; `RecentChangesRefreshed`; graph refresh pushed | Integration | AC 16, §6 [v1] |
| TC-CTX-CHG-007 | Read stored snapshot | After CHG-001 | `GET /recent-changes` | 200; changes (id, sourceKey, externalId, kind, serviceId, title, author, environment, occurredAt, url) + last `ChangeFetch` (fetchedAt, windowFrom, windowTo, serviceIds, per-source status) | API | §3.5, §7 [v1] |
| TC-CTX-CHG-008 | Refresh extends window | After CHG-001; clock T0+30m | `POST /recent-changes/refresh` as `U-resp` | 200; windowFrom unchanged, windowTo = T0+30m; new changes stored; `RecentChangesRefreshed` | API | §3.5 [v1] |
| TC-CTX-CHG-009 | Unconfigured source skipped | `FakeArgo.isConfigured(O1)` = false | Declaration fetch | `FakeArgo.fetchChanges` never called | Integration | §4.2 [v1] |
| TC-CTX-CHG-010 | No ChangeSource beans | Context without any `ChangeSource` | Declare; `GET /recent-changes` | 200; empty list; page works | Integration | §4.2 "zero or more" [v1] |
| TC-CTX-CHG-011 | All kinds stored | Sources return DEPLOYMENT, FEATURE_FLAG, CONFIG | Fetch | All three stored with kind; `environment` null allowed | Unit | §3.5 [v1] |
| TC-CTX-CHG-012 | GET does not call sources | Spy | `GET /recent-changes` 5 times | Zero source calls | Integration | §3.5 snapshot, NFR-03 [v1] |
| TC-CTX-CHG-013 | Sources run in parallel | Each source delays 8 s | Fetch | Total ≈ 8 s, not 16 s | Integration | §4.2 [v1] |
| TC-CTX-CHG-014 | Viewer reads | `I1` | `GET /recent-changes` as `U-view` | 200 | API | §7 [v1] |
| TC-CTX-CHG-015 | No org setting for window | Admin API | Look for a window setting | None exists; window fixed 24 h | API | F2 [v1] |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-CHG-016 | Refresh rate limit | Refresh at T0 | Second refresh at T0+30s | Rejected (Assumption: 429 `ApiError`, G-30); sources not called; no event | API | §7 1/min [v1] |
| TC-CTX-CHG-017 | Viewer cannot refresh | `I1` | `POST /recent-changes/refresh` as `U-view` | 403 | API | AC 11 [v1] |
| TC-CTX-CHG-018 | Restricted non-member | `I2` | GET and refresh as `U-out` | 404 | API | AC 12 [v1] |
| TC-CTX-CHG-019 | Refresh after Closed | `I3` | refresh | Assumption: 409 (refresh is a write) (G-30) | API | AC 19 [v1] |
| TC-CTX-CHG-020 | Changes outside window dropped | Source returns changes at windowFrom-1s and windowTo+1s | Fetch | Neither stored | Unit | §3.5 [v1] |
| TC-CTX-CHG-021 | Change for unrequested service dropped | Source returns change for `S5` | Fetch for {S1,S2} | Not stored | Unit | §3.5, F1 [v1] |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-CHG-022 | Same change on refresh | `github/abc` stored | Refresh returns `github/abc` again (title changed) | One row (unique incidentId, sourceKey, externalId); update vs keep unspecified (G-31) | Integration | §3.5 [v1] |
| TC-CTX-CHG-023 | Same externalId in two sources | `github/1`, `argocd/1` | Fetch | Two rows | Unit | §3.5 [v1] |
| TC-CTX-CHG-024 | Window boundaries | Changes exactly at windowFrom and windowTo | Fetch | Inclusive/exclusive unspecified (G-31); record | Unit | §3.5 [v1] |
| TC-CTX-CHG-025 | Refresh at exactly 60 s | Refresh at T0 | Refresh at T0+60s | Assumption: allowed (G-30) | API | §7 [v1] |
| TC-CTX-CHG-026 | Rate limit per incident | Refresh `I1` at T0 | Refresh `I4` at T0+5s | `I4` allowed | API | §7 [v1] |
| TC-CTX-CHG-027 | Affected set becomes empty | `I1` | `AffectedServicesChanged` → {} | Unspecified (G-31); Assumption: no source call, empty snapshot, `ChangeFetch` recorded | Integration | §6 [v1] |
| TC-CTX-CHG-028 | Service removed from set | Changes for `S2` stored | `AffectedServicesChanged` → {S1} | Whether `S2` changes are kept unspecified (G-31) | Integration | §6 [v1] |
| TC-CTX-CHG-029 | Redelivered event | Same `AffectedServicesChanged` eventId delivered twice | Consume | One fetch; no duplicate rows | Integration | common §2 eventId [v1] |
| TC-CTX-CHG-030 | Out-of-order service changes | Event v2 {S1,S4} then older v1 {S1} delivered late | Consume | Unspecified (G-32); Assumption: final snapshot uses current set from `incident.api` | Integration | §6 [v1] |
| TC-CTX-CHG-031 | Very large result | Source returns 10,000 changes | Fetch | No cap specified (G-31); stored; `GET` within NFR-03 | Integration | §3.5 [v1] |
| TC-CTX-CHG-032 | Malformed record | Source returns null title, `ftp://` url, null occurredAt | Fetch | Assumption: record skipped, others stored, never 500 (G-31) | Unit | §4.2 [v1] |
| TC-CTX-CHG-033 | Old incident refresh | Detected 3 days ago | Refresh | windowFrom = detected-24h, windowTo = now | Unit | §3.5 [v1] |
| TC-CTX-CHG-034 | All sources fail | Both throw | Fetch, GET | 200; empty changes; both statuses FAILED; `failedSources` both | Integration | NFR-02 [v1] |
| TC-CTX-CHG-035 | Event-driven fetch vs rate limit | `AffectedServicesChanged` at T0 | Manual refresh at T0+10s | Whether automatic fetches count unspecified (G-30) | API | §7 [v1] |
| TC-CTX-CHG-036 | Archived affected service | `SX` archived but affected | Fetch | Passed to sources like others | Integration | §3.5 [v1] |

### 2.10 Dependency graph (DEP) — FR-CTX-05 [v1]

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-DEP-001 | Depth 1 graph | `I1` affected `S1`,`S2`; `S3` up, `S4` down of `S1` | `GET /dependency-graph?depth=1` | Nodes `S1`,`S2` (affected true), `S3`,`S4` (false) with name, tier; edges S3→S1, S1→S4 (direction per catalog); no `S5` | API | AC 17 [v1] |
| TC-CTX-DEP-002 | Default depth | Same | `GET /dependency-graph` | Same as depth=1 | API | §4.1 default 1 [v1] |
| TC-CTX-DEP-003 | Depth 2 | Same | depth=2 | Adds `S5` | API | §4.1 [v1] |
| TC-CTX-DEP-004 | Depth 3 | Same | depth=3 | Adds `S6`; never `S7` | API | §4.1 [v1] |
| TC-CTX-DEP-005 | Affected services change | `I1` | `AffectedServicesChanged` → {S4} | Graph refresh pushed; next GET flags only `S4` | Integration | §6 [v1] |
| TC-CTX-DEP-006 | No affected services | `I5` | GET | Assumption: 200 empty nodes/edges | API | §3.7 [v1] |
| TC-CTX-DEP-007 | Viewer reads | `I1` | GET as `U-view` | 200 | API | §7 [v1] |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-DEP-008 | Depth out of range | `I1` | depth=0, 4, -1, abc | 400 each | API | §4.1 1..3 [v1] |
| TC-CTX-DEP-009 | Restricted non-member | `I2` | GET as `U-out` | 404; catalog not queried | API | AC 12 [v1] |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-DEP-010 | Dependency cycle | `SA`↔`SB`, `SA` affected | depth=3 | Terminates; each node once; each edge once | Unit | §3.7 [v1] |
| TC-CTX-DEP-011 | Self-loop | `S1`→`S1` in catalog | depth=1 | One node `S1`; behaviour of self-edge recorded | Unit | §3.7 [v1] |
| TC-CTX-DEP-012 | Shared neighbour | `S3` depends on both `S1` and `S2` | depth=1 | `S3` once | Unit | §3.7 [v1] |
| TC-CTX-DEP-013 | Neighbour also affected | `S2` downstream of `S1`, both affected | depth=1 | `S2` affected true | Unit | §3.7 [v1] |
| TC-CTX-DEP-014 | Archived service in graph | `SX` neighbour, archived | depth=1 | Unspecified (G-33); record (shown/hidden/marked) | Integration | §3.7 [v1] |
| TC-CTX-DEP-015 | Affected service unknown to catalog | Deleted from catalog | GET | Unspecified (G-33); never 500 | Integration | §3.7 [v1] |
| TC-CTX-DEP-016 | Catalog dependency change | `ServiceDependenciesChanged` adds `S8`→`S1` | GET | `S8` appears (computed view) | Integration | §3.7, common §3.8 [v1] |
| TC-CTX-DEP-017 | Closed incident | `I3` | GET | 200 (reads allowed) | API | §3.9 [v1] |
| TC-CTX-DEP-018 | Mixed direction paths | Upstream-of-downstream at depth 2 | depth=2 | Whether only pure upstream/downstream chains are followed unspecified (G-33) | Unit | §3.7 [v1] |

### 2.11 Similar past incidents (SIM) — FR-CTX-08 [v1]

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-SIM-001 | SPI receives inputs | `FakePastIncidentSource`; `I1` services {S1,S2}, fingerprints {fp-1,fp-2} | `GET /similar-incidents` as `U-view` | `findSimilar(O1, I1, {S1,S2}, {fp-1,fp-2}, I1.title, U-view, 5)` | Integration | AC 18, §4.5 [v1] |
| TC-CTX-SIM-002 | Ranking with pir implementation | Real `pir` impl; `P1` (service + fingerprint), `P2` (title only) | GET | `P1` before `P2`; `P1` score > `P2` score | Integration | AC 18, §4.5 [v1] |
| TC-CTX-SIM-003 | Default limit | 8 matches | GET (no limit) | 5 results | API | §4.1 [v1] |
| TC-CTX-SIM-004 | Limit 10 | 12 matches | `?limit=10` | 10 results | API | §4.1 [v1] |
| TC-CTX-SIM-005 | Resolution composition | `P1` has CONFIRMED hypothesis, last current state, PIR | GET | `resolution` = confirmed hypotheses + last "what we're doing" + PIR summary; `pirLink` set | Integration | §4.5 [v1] |
| TC-CTX-SIM-006 | No implementation | No `PastIncidentSource` bean | GET | 200 [] | Integration | §4.5 [v1] |
| TC-CTX-SIM-007 | No PIR | Match without PIR | GET | `pirLink` null | Unit | §3.7 [v1] |
| TC-CTX-SIM-008 | View fields | Any match | GET | incidentId, title, severity, resolvedAt, score, matchReasons, resolution, pirLink | API | §3.7 [v1] |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-SIM-009 | Limit over 10 | `I1` | `?limit=11` | Assumption: 400 (G-34) | API | §4.1 [v1] |
| TC-CTX-SIM-010 | Limit zero/negative | `I1` | `?limit=0`, `-1`, `x` | 400 | API | §4.1 [v1] |
| TC-CTX-SIM-011 | Restricted current incident | `I2` | GET as `U-out` | 404; SPI not called | API | AC 12 [v1] |
| TC-CTX-SIM-012 | Restricted past incident hidden | `P3` restricted, member `U-resp` | GET as `U-view` and as `U-resp` | `P3` absent for `U-view`, present for `U-resp` | Integration | AC 18, NFR-08 [v1] |
| TC-CTX-SIM-013 | Other org never returned | `P5` in O2 matches | GET | `P5` absent | Integration | §4.5 [v1] |
| TC-CTX-SIM-014 | Older than 12 months excluded | `P4` 13 months | GET | absent | Integration | F2 [v1] |
| TC-CTX-SIM-015 | Only Resolved / PIR / Closed | `P6` Investigating | GET | absent | Integration | §4.5 [v1] |
| TC-CTX-SIM-016 | Score 0 excluded | Archive incident sharing nothing | GET | absent | Unit | §4.5 [v1] |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-SIM-017 | 12-month boundary | Resolved exactly 12 months ago | GET | Inclusive/exclusive unspecified (G-34) | Unit | F2 [v1] |
| TC-CTX-SIM-018 | Score ties | Two with equal score | GET | Tie order unspecified (G-34); stable across calls | Unit | §4.5 [v1] |
| TC-CTX-SIM-019 | Current incident not returned | `I1` was resolved then re-opened | GET | `I1` not in list | Integration | §4.5 [v1] |
| TC-CTX-SIM-020 | Resolution with no context data | Past incident without hypotheses/state | GET | `resolution` = PIR summary only (or empty) | Unit | §4.5 [v1] |
| TC-CTX-SIM-021 | SPI throws | Fake throws | GET | Unspecified (G-34); Assumption: 200 [] | Integration | NFR-02 [v1] |
| TC-CTX-SIM-022 | No fingerprints | Manual incident `I4` | GET | Empty fingerprint set passed | Integration | §4.5 [v1] |
| TC-CTX-SIM-023 | Only CONFIRMED hypotheses in resolution | Past incident with OPEN and RULED_OUT too | GET | Only CONFIRMED statements in resolution | Unit | §4.5 [v1] |
| TC-CTX-SIM-024 | No org lookback setting; UI age filter | — | Admin API; `SimilarIncidentsList` filter | No setting; UI filter inside 12 months | E2E/UI | F2 [v1] |
| TC-CTX-SIM-025 | REMOVED evidence in past incident not exposed | Past incident with REMOVED evidence | GET | No evidence content or original title in resolution | Integration | NFR-08 [v1] |

### 2.12 Snapshot and cross-module readers (SNAP) — FR-DOC-05, FR-ACT-03, FR-PPL-07

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-SNAP-001 | Snapshot content | `I1` with impact, state v3, hypotheses, evidence, recent changes | `ContextSnapshotService.snapshot(I1)` | Contains impact, current state v3, hypotheses with status/notes, evidence metadata, recent changes | Integration | §4.1, FR-DOC-05 |
| TC-CTX-SNAP-002 | Evidence metadata only | Snippet and file evidence | snapshot | No `textBody`, no blob bytes, no storage keys | Integration | §4.1, NFR-08 |
| TC-CTX-SNAP-003 | Tombstone after REMOVED | One item REMOVED | snapshot | Item shows "Redacted evidence", no original title/url | Integration | §3.6 |
| TC-CTX-SNAP-004 | Closed incident | `I3` | snapshot | Returned (read allowed) | Integration | §3.9 |
| TC-CTX-SNAP-005 | No current state yet | `I5` | snapshot | Current state empty/absent; no error | Integration | §4.1 |
| TC-CTX-SNAP-006 | comms/people read current state | comms template `{{currentState}}`, people handover | `CurrentStateService.current` | Latest revision returned; no write | Integration | §13 assumptions, FR-COM-03, FR-PPL-07 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-SNAP-007 | Access enforced | `RequestContext` `U-out` | `snapshot(I2)` | `NotFoundException` | Integration | §4.1 |
| TC-CTX-SNAP-008 | Cross-org | `RequestContext` `U-o2` | `snapshot(I1)` | `NotFoundException` | Integration | NFR-08 |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-SNAP-009 | SystemActor caller | pir pre-fill runs as `SystemActor("pir")` on restricted `I2` | `snapshot(I2)` | Access rule for system actors unspecified (G-39); record | Integration | §4.1 |
| TC-CTX-SNAP-010 | Snapshot consistency | Concurrent write during snapshot | snapshot | Consistent (single transaction) view; no half-applied revision | Integration | §4.1 |

### 2.13 Lifecycle and consumed events (LIFE) — §3.9, §6, NFR-11

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-LIFE-001 | Records created on declaration | — | Publish `IncidentDeclared` for new `I6` | Empty `ImpactSummary` row; no current-state revision; recent-changes fetch started (v1) | Integration | §3.9, §6 |
| TC-CTX-LIFE-002 | Closed makes context read-only | `I1` writable | `IncidentStateChanged` → Closed; call every W except redaction; every R | Every W 409 (no event); every R 200/204; redaction 200 | API | AC 19, §3.9 |
| TC-CTX-LIFE-003 | Re-open makes writable | `I3` Closed | `IncidentStateChanged` re-open | `PUT /current-state` 200 | Integration | §6 |
| TC-CTX-LIFE-004 | Other states stay writable | `I1` | Move through Identified, Mitigated, Resolved, Post-Incident Review; write each time | 2xx in each state | Integration | §3.9 |
| TC-CTX-LIFE-005 | Retention purge | Org retention 90 days; `I7` closed 100 days ago with blobs; `I1` recent | `RetentionPolicyChanged` → purge job | `I7` context rows and blobs deleted; `I1` untouched | Integration | §6, NFR-11 |
| TC-CTX-LIFE-006 | Default retention keeps all | Indefinite retention | Run purge job | Nothing purged | Integration | NFR-11 |
| TC-CTX-LIFE-007 | Purged incident data gone | After LIFE-005 | GET `/context`, `/evidence/{id}/content` for `I7` | 404; blob keys absent | Integration | §4.3 Retention |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-LIFE-008 | No incident delete handling | — | Search listeners | No listener for any incident-delete event (none exists) | Contract | §6, common §3.8 |
| TC-CTX-LIFE-009 | No listeners on forbidden modules | — | ArchUnit: listener parameter types | No `@ApplicationModuleListener` for events of comms, people, timeline, pir, integrations | Unit | §6 last para |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-LIFE-010 | Redelivered `IncidentDeclared` | Same eventId twice | Consume | One `ImpactSummary`; one fetch; no error | Integration | common §2 eventId |
| TC-CTX-LIFE-011 | Seeded summary over 2,000 chars | `IncidentDeclared.impactSummary` 2,500 chars | Consume | Unspecified (G-37); must not drop the event silently; record | Integration | §6 |
| TC-CTX-LIFE-012 | Out-of-order state events | Closed delivered, then late older Investigating | Consume | Unspecified (G-32); Assumption: read-only follows `incident.api` current state | Integration | §6 |
| TC-CTX-LIFE-013 | Event before declaration processed | `AffectedServicesChanged` arrives before `IncidentDeclared` consumed | Consume | Unspecified (G-32); no lost records after both processed | Integration | §6 |
| TC-CTX-LIFE-014 | Write racing close | `PUT /current-state` in flight when Closed is committed | Both | Unspecified (G-40); record whether write lands after Closed | Integration | §3.9 |
| TC-CTX-LIFE-015 | Resolved as false alarm | `I1` resolved with false-alarm flag (C3) | Write | Writable until Closed | Integration | §3.9, C3 |
| TC-CTX-LIFE-016 | Events listed in common catalog for context | `ServiceDependenciesChanged`, `AlertsLinked`, `AlertStateChanged`, `TriageItemDeclined` | Publish each | Context spec lists no reaction (G-35); assert no error and no state change | Contract | common §3.8 |
| TC-CTX-LIFE-017 | Purge job re-run | Purge already done | Run again | Idempotent; no error | Integration | NFR-11 |

### 2.14 AI catch-up summary (CUP) — FR-CTX-09 [Later]

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-CUP-001 | Generate summary | Fakes for `TimelineDigestSource`, `ChannelHistorySource`, `SummaryGenerator` | `POST /catch-up-summary` as `U-resp` | 200/201; text ≤ 3,000 chars, `basedOnUpTo` = T0, `requestedBy`, `generatedAt`, `aiGenerated` true; `digest(I1, T0)` called; `CatchUpSummaryGenerated` (summaryId, basedOnUpTo) | Integration | §3.8, §4.2 [Later] |
| TC-CTX-CUP-002 | Viewer may generate | `U-view` | POST | Success | API | §7 View/View [Later] |
| TC-CTX-CUP-003 | Latest summary | Two generated | `GET /catch-up-summary` | Most recent one | API | §4.1 [Later] |
| TC-CTX-CUP-004 | UI label | Summary exists | Open `CatchUpSummaryCard` | "AI-generated, may be wrong" label and timestamp | E2E/UI | §3.8, §8 [Later] |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-CUP-005 | Restricted non-member | `I2` | GET, POST as `U-out` | 404; generator not called | API | AC 12 [Later] |
| TC-CTX-CUP-006 | Generator fails | `SummaryGenerator` throws | POST | Unspecified (G-38); `ApiError`, no summary stored, no event | Integration | NFR-02 [Later] |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-CUP-007 | None yet | No summary | GET | `Optional.empty`; REST status unspecified (G-38), Assumption 204 | API | §4.1 [Later] |
| TC-CTX-CUP-008 | Generator returns > 3,000 chars | Fake returns 4,000 | POST | Unspecified (G-38): truncate or reject | Unit | §3.8 [Later] |
| TC-CTX-CUP-009 | Closed incident | `I3` | POST | Unspecified whether allowed (G-38) | API | §3.9 [Later] |
| TC-CTX-CUP-010 | Channel history window | — | POST | `messages(I1, from, T0)`; `from` value unspecified (G-38) | Integration | §4.2 [Later] |

### 2.15 Frontend (UI) — §8, F6, NFR-09, NFR-10

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-UI-001 | Current State pinned with next update | comms returns `nextDueAt` T0+30m | Open incident page | `CurrentStatePanel` at top shows know/doing, last edited by/at and "next update due T0+30m" fetched from comms `GET /incidents/{id}/cadence` | E2E/UI | AC 5, FR-CTX-02, §4.4 |
| TC-CTX-UI-002 | Next update refreshes on comms event | Page open | comms pushes `UpdateCadenceChanged` | Due time updates without reload | E2E/UI | §4.4 |
| TC-CTX-UI-003 | Conflict message | Two editors | Second saves stale version | Conflict message shown; their text not lost; latest version loaded | E2E/UI | §8, AC 2 |
| TC-CTX-UI-004 | Affected services edited via incident | `ImpactCard` | Add service | Network call goes to incident's API, not context | E2E/UI | §1, §8 |
| TC-CTX-UI-005 | Linked alerts list | `A1`, `A2` | Open page | Title, source, FIRING/RESOLVED badge with text, duration, "Open dashboard" link | E2E/UI | §8, FR-CTX-03 |
| TC-CTX-UI-006 | Attach dialog shows limits | — | Open `AttachEvidenceDialog` | 25 MB and allowed types shown before upload; 26 MB file blocked client-side with message | E2E/UI | §8, F4 |
| TC-CTX-UI-007 | Drag-drop and paste screenshot | — | Drop PNG; paste image from clipboard | Evidence created; appears in `EvidenceList` | E2E/UI | §8 |
| TC-CTX-UI-008 | Evidence list rendering | All kinds | Open list | Thumbnails, collapsed monospace snippets, links, file chips (PDF/CSV/JSON/log) with download; tombstones shown | E2E/UI | §8 |
| TC-CTX-UI-009 | Redaction dialog | Snippet, image, PDF | Select text range; draw boxes on image; upload redacted PDF; remove | Each submits correct request; list updates | E2E/UI | §8, F3 |
| TC-CTX-UI-010 | Hypothesis board | Mixed statuses | Open board | Grouped Open/Confirmed/Ruled out; notes shown; ruled-out visible | E2E/UI | §8 [v1] |
| TC-CTX-UI-011 | Recent changes feed | Stored changes, one failed source | Open feed | Newest first, by service, kind icon, "last checked", failed-source warning; filters time (inside 24 h), service, kind | E2E/UI | §8, F2 [v1] |
| TC-CTX-UI-012 | Dependency graph view | `I1` | Open; change depth selector | Affected highlighted; depth 1..3; list fallback for screen readers | E2E/UI | §8 [v1] |
| TC-CTX-UI-013 | Similar incidents list | Matches | Open | Title, severity, match reasons, resolution, PIR link; age filter | E2E/UI | §8 [v1] |
| TC-CTX-UI-014 | No top-level Context nav; Context tab route | — | Inspect nav; open `incidents/:incidentId/context` | No "Context" nav item in `areas.tsx`; route shows Context tab of incident page | E2E/UI | AC 21, F6 |
| TC-CTX-UI-015 | Live updates | Two browsers | Each §5 event type triggered in one | Other refetches affected panel < 2 s | E2E/UI | §8, NFR-03 |
| TC-CTX-UI-016 | Mobile | 375×812 viewport | Update current state; attach screenshot from phone | Both succeed, no horizontal scroll | E2E/UI | NFR-09 |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-UI-017 | Viewer sees no edit controls | `U-view` | Open page | No edit / attach / redact / status buttons (or disabled) | E2E/UI | §7 |
| TC-CTX-UI-018 | Status page has no context data | Public status page | Inspect | No impact text, current state, evidence | E2E/UI | §8, FR-COM-07 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-UI-019 | Accessibility | All panels/dialogs | axe-core scan; keyboard-only use of dialogs | No WCAG 2.1 AA violations; status not by colour alone; dialogs keyboard-usable | E2E/UI | NFR-10 |
| TC-CTX-UI-020 | XSS rendering | XSS payloads in all text fields | Render page | Text shown literally; no script runs | E2E/UI | NFR-06 |
| TC-CTX-UI-021 | Comms unavailable | comms cadence API returns 500 | Open page | Current state still shown; next-update area degrades gracefully (Assumption) | E2E/UI | NFR-02 |

### 2.16 Module structure (ARCH) — §9, AC 20

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-ARCH-001 | Allowed dependencies only | Build | Run `ModuleStructureTest` | Passes; context uses only `common`, `admin`, `catalog`, `incident` `api` packages | Unit | AC 20, common §3.2 |
| TC-CTX-ARCH-002 | No comms/pir/integrations/timeline/people dependency | Build | ArchUnit + Maven deps | No reference; next update not read from comms | Unit | §4.4, §9 |
| TC-CTX-ARCH-003 | Context ids | — | `EvidenceId`, `HypothesisId`, `RecentChangeId` | In `context.api`; reject null; JSON as plain UUID string | Unit | §3, common §8 |
| TC-CTX-ARCH-004 | Event package and type | — | ArchUnit | All §5 events in `context.api.events`, records, implement `IncidentEvent` | Unit | §5, common §3.3 |
| TC-CTX-ARCH-005 | SPI and internal ports | — | ArchUnit | `ChangeSource`, `PastIncidentSource`, Phase 3 SPIs in `context.api.spi`; `BlobStore` in `context.internal`, not exported | Unit | §4.2, §4.3 |
| TC-CTX-ARCH-006 | Clock usage | — | ArchUnit | No `Instant.now()` / `LocalDateTime.now()` in context | Unit | common §2 Clock |

---

## 3. Event contract tests (published + consumed)

### 3.1 Published

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-EVT-001 | `ImpactSummaryUpdated` | Valid `PUT /impact` | Capture | Exactly one; orgId, incidentId, actor, occurredAt, eventId + summary, affectedCustomers, affectedRegions, version; pushed | Contract | §5 |
| TC-CTX-EVT-002 | `CurrentStateUpdated` | Valid `PUT /current-state` | Capture | Exactly one per update; whatWeKnow, whatWeAreDoing, new version; no next-update field; pushed | Contract | AC 4, §5 |
| TC-CTX-EVT-003 | `EvidenceAttached` | Attach each kind incl. FILE | Capture | evidenceId, kind, title, url (LINK only; null for GRAPH with url), capturedAt; no content; pushed | Contract | §5, AC 7 |
| TC-CTX-EVT-004 | `EvidenceRedacted` | PARTIAL and REMOVED | Capture | evidenceId, mode, reason; no content; pushed | Contract | §5 |
| TC-CTX-EVT-005 | `HypothesisRecorded` | Record | Capture | hypothesisId, statement; pushed | Contract | §5 [v1] |
| TC-CTX-EVT-006 | `HypothesisStatusChanged` | Each allowed transition | Capture | hypothesisId, from, to, note; pushed | Contract | §5, AC 13 [v1] |
| TC-CTX-EVT-007 | `RecentChangesRefreshed` | Declaration fetch, refresh, services change | Capture | changeCount, failedSources; pushed; timeline adds no entry (Assumption: `timelineVisible()` false, G-36) | Contract | §5, common §3.8 [v1] |
| TC-CTX-EVT-008 | `CatchUpSummaryGenerated` | Generate | Capture | summaryId, basedOnUpTo; pushed | Contract | §5 [Later] |
| TC-CTX-EVT-009 | Envelope | Any event | Inspect | `eventId` unique UUID per event; orgId; incidentId; actor (User/System/Integration); occurredAt = injected Clock | Contract | common §2 |
| TC-CTX-EVT-010 | Audit per change | Every successful write | Capture | One `AuditEvent` with entityType, entityId, action, before/after; evidence: metadata + sha256 only | Contract | §5, NFR-07 |
| TC-CTX-EVT-011 | No event on failure | 400/403/404/409/410 cases from §2 | Capture | No context event, no `AuditEvent` | Contract | §5 |
| TC-CTX-EVT-012 | After commit only | Force rollback after write | Capture listeners | Nothing delivered | Integration | common §3.3 |
| TC-CTX-EVT-013 | App relays pushed events | WebSocket/SSE client | Each write | Client receives each §5 event for viewable incident | Integration | §5, common §3.6 |
| TC-CTX-EVT-014 | timeline consumer contract | timeline listener | EvidenceAttached then REMOVED; RecentChangesRefreshed | Entry with metadata only; scrubbed on REMOVED; no entry for refresh | Contract | §13 timeline |
| TC-CTX-EVT-015 | JSON round trip | All event records | Serialise/deserialise | Lossless; ids as UUID strings; ISO-8601 UTC | Contract | common §3.6, §9 |

### 3.2 Consumed

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-EVT-016 | `IncidentDeclared` | — | Publish with/without impactSummary | ImpactSummary created (seeded); fetch started (v1) | Contract | §6 |
| TC-CTX-EVT-017 | `AffectedServicesChanged` | `I1` | Publish | Re-fetch with new set; graph refresh push | Contract | §6 [v1] |
| TC-CTX-EVT-018 | `IncidentStateChanged` | `I1` | Closed, then re-open | Read-only, then writable | Contract | §6 |
| TC-CTX-EVT-019 | `RetentionPolicyChanged` | Admin | Publish | Purge job re-evaluated | Contract | §6, NFR-11 |
| TC-CTX-EVT-020 | Duplicate delivery | Any consumed event | Deliver twice same eventId | Single effect | Contract | common §2 |
| TC-CTX-EVT-021 | Listener failure retried | Listener throws once | Deliver | Assumption: redelivered by publication registry; effect applied once | Integration | common §3.3 |

---

## 4. Non-functional tests (measurable)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-CTX-NFR-001 | `/context` server latency | `I1` with 50 evidence, 20 revisions, 30 alerts | 10k requests | p95 < 300 ms server side | NFR | §10 NFR-03 |
| TC-CTX-NFR-002 | Incident page load | Production-like data | Playwright 100 loads | p95 < 2 s | NFR | NFR-03 |
| TC-CTX-NFR-003 | Push latency | 50 subscribed viewers | Writes of each type | p95 write-commit → client receipt < 2 s | NFR | NFR-03 |
| TC-CTX-NFR-004 | 500 viewers on one incident | 500 clients polling `/context` + push | 1 write/5 s for 10 min | p95 still < 300 ms; cache hit ratio high; every write visible < 2 s | NFR | NFR-05 |
| TC-CTX-NFR-005 | Source timeout | One source hangs | Fetch | Completes ≤ 10 s + small overhead | NFR | §4.2 |
| TC-CTX-NFR-006 | Degraded mode | All `ChangeSource`s and `PastIncidentSource` down | Use impact, current state, evidence, hypotheses | All work normally | NFR | NFR-02 |
| TC-CTX-NFR-007 | Encryption at rest | Real S3-compatible store | Upload | Objects stored with SSE-KMS | NFR | §4.3, NFR-06 |
| TC-CTX-NFR-008 | TLS | Deployed env | TLS scan | TLS 1.2+ only | NFR | NFR-06 |
| TC-CTX-NFR-009 | Upload security scan | ZAP / manual | Upload and download endpoints | No OWASP Top 10 findings; nosniff and Content-Disposition present | NFR | NFR-06 |
| TC-CTX-NFR-010 | Streaming memory | 20 concurrent 25 MB uploads | Measure heap | No full-file buffering; heap growth bounded | NFR | §4.3 |
| TC-CTX-NFR-011 | Rate limit under concurrency | — | 10 parallel refreshes on `I1` | Exactly one runs | NFR | §7 [v1] |
| TC-CTX-NFR-012 | Large graph | Catalog of 1,000 services | depth=3 | Assumption: < 1 s (no target set, G-33) | NFR | NFR-05 [v1] |
| TC-CTX-NFR-013 | Retention | Retention policy set | Purge job | Data past retention deleted incl. blobs | NFR | NFR-11 |
| TC-CTX-NFR-014 | Accessibility and mobile | — | See UI-016, UI-019 | Pass | NFR | NFR-09, NFR-10 |

---

## 5. Acceptance criteria traceability

| AC | Summary | Test IDs |
|----|---------|----------|
| 1 | Impact update seen by second viewer < 2 s | IMP-003, IMP-011, UI-015, NFR-003 |
| 2 | Stale `expectedVersion` → 409, no revision | CS-014, CS-015, CS-025, UI-003 |
| 3 | Each update new revision; history newest first, old unchanged | CS-003, CS-012, CS-029 |
| 4 | `CurrentStateUpdated` once per update; Slack pin renderable | CS-002, CS-011, EVT-002 |
| 5 | Next update due from comms; context API has no such field | CS-007, AGG-013, UI-001, UI-002 |
| 6 | Linked alerts with state and dashboard URL | ALR-001, ALR-002, ALR-005 |
| 7 | Attach LINK/LOG_SNIPPET/SCREENSHOT/GRAPH → event + timeline entry | EVD-001..004, EVD-013, EVT-003, EVT-014 |
| 8 | 26 MB → 400; PNG/.log/PDF/CSV/JSON accepted; exe / mismatched content → 400 | EVD-003, EVD-006..009, EVD-012, EVD-024..029 |
| 9 | PARTIAL → `[REDACTED]`; no stored copy of original | RED-001..004, RED-014, RED-037 |
| 10 | REMOVED → blob gone, `/content` 410 | RED-008..011 |
| 11 | Viewer 403 on every write; paged seatless user can write | ACC-001, ACC-008, IMP-005, IMP-023, CS-009, CS-020, EVD-023, EVD-044, RED-013, RED-018, HYP-014, HYP-024, CHG-017 |
| 12 | Non-member 404 on every endpoint of restricted incident incl. content | ACC-009, IMP-024, CS-021, ALR-007, AGG-007, EVD-045, RED-019, RED-028, HYP-025, CHG-018, DEP-009, SIM-011, CUP-005 |
| 13 | OPEN → RULED_OUT without note 400; with note event | HYP-003, HYP-015, EVT-006 |
| 14 | CONFIRMED → RULED_OUT 409; via OPEN succeeds | HYP-006, HYP-018 |
| 15 | Declaration fetch, 24 h window, failed source shown, others stored, upstream not fetched | CHG-001, CHG-003, CHG-004, CHG-005 |
| 16 | Affected services change → re-fetch | CHG-006, EVT-017 |
| 17 | depth=1 graph with direct up/downstream | DEP-001, DEP-002 |
| 18 | Similar: SPI inputs, ranking, restricted never returned | SIM-001, SIM-002, SIM-012 |
| 19 | After Closed writes 409, redaction succeeds | LIFE-002, IMP-027, CS-022, EVD-046, HYP-026, RED-012 |
| 20 | `ModuleStructureTest` passes | ARCH-001, ARCH-002 |
| 21 | No top-level Context nav; Context tab route | UI-014 |

**Coverage: 21 / 21 ACs covered.** (IDs abbreviated: prefix `TC-CTX-`.)

---

## 6. Requirement traceability

| Requirement / decision | Test IDs (prefix `TC-CTX-`) |
|------------------------|-----------------------------|
| FR-CTX-01 impact, customers, regions | IMP-001..037, UI-004 |
| FR-CTX-02 pinned current state | CS-001..030, UI-001..003 |
| FR-CTX-03 linked alerts | ALR-001..015, UI-005 |
| FR-CTX-04 recent changes [v1] | CHG-001..036, UI-011 |
| FR-CTX-05 dependency view [v1] | DEP-001..018, UI-012 |
| FR-CTX-06 evidence + timeline | EVD-001..066, EVT-003, EVT-014, UI-006..008 |
| FR-CTX-07 hypotheses [v1] | HYP-001..034, UI-010 |
| FR-CTX-08 similar incidents [v1] | SIM-001..025, UI-013 |
| FR-CTX-09 catch-up [Later] | CUP-001..010 |
| FR-DOC-01 timeline from events | EVD-013, RED-015, EVT-009, EVT-014 |
| FR-DOC-05 PIR pre-fill | SNAP-001..005 |
| FR-ACT-03 hypothesis links | HYP-011, HYP-033 |
| FR-PPL-07 / FR-COM-03 readers | SNAP-006 |
| FR-ADM-06 paged seatless | ACC-001, IMP-005, CS-009 |
| FR-DEC-07 restricted incidents | ACC-009, ACC-016, SIM-012 |
| FR-COM-07 internal only | UI-018 |
| NFR-02 degraded mode | CHG-003, CHG-004, CHG-034, NFR-006, UI-021 |
| NFR-03 latency/push | AGG-004, CHG-012, NFR-001..003, UI-015 |
| NFR-05 scale | AGG-005, AGG-006, AGG-009, NFR-004 |
| NFR-06 security | EVD-018, EVD-032, EVD-053, EVD-060..062, NFR-007..010 |
| NFR-07 audit | IMP-003, RED-014, EVT-010 |
| NFR-08 access + redaction | ACC-001..018, RED-001..040, EVD-062 |
| NFR-09 / NFR-10 | UI-016, UI-019 |
| NFR-11 retention | LIFE-005..007, LIFE-017, NFR-013 |
| F1 affected only | CHG-005, CHG-021 |
| F2 fixed window / lookback | CHG-015, SIM-014, SIM-024, UI-011 |
| F3 manual redaction | RED-*, UI-009 |
| F4 25 MB + types | EVD-012, EVD-024..033, RED-023, UI-006 |
| F5 app-region bucket | EVD-014, NFR-007 |
| F6 Context tab | UI-014 |
| B6 / B7 | ACC-004, ACC-005 |
| C3 false alarm | LIFE-015 |
| K2 RequestContext | ACC-007 |

---

## 7. Gaps, ambiguities and assumptions

| # | Gap | Tests | Suggested resolution |
|---|-----|-------|----------------------|
| G-01 | Success status of create endpoints (`POST /evidence`, `/hypotheses`, `/redactions`, `/catch-up-summary`) not specified. | EVD-001, HYP-001, CUP-001 | 201 for creates, 200 for redaction. |
| G-02 | Initial `ImpactSummary.version` and behaviour when `expectedVersion` is missing. | IMP-001, IMP-022 | Start at 0; missing → 400. |
| G-03 | Autocomplete endpoint for customers/regions not defined in §7. | IMP-013 | Add `GET /api/v1/context/tags?type=`. |
| G-04 | "chars" unit (code points vs UTF-16 units) for all length limits. | IMP-030, RED-032 | Unicode code points. |
| G-05 | Regions uniqueness case rule; blank / null / whitespace tags; trimming. | IMP-032, IMP-033, IMP-035 | Trim; reject blank; case-insensitive like customers. |
| G-06 | Whether a no-op PUT bumps version / publishes event. | IMP-034 | Skip when unchanged. |
| G-07 | `expectedVersion` for the first current-state update; `history` with none. | CS-002, CS-026, CS-030 | expectedVersion 0; history []. |
| G-08 | Unknown fields (e.g. `nextUpdateAt`) in bodies: ignore or 400. | CS-024 | Ignore. |
| G-09 | Validation of alert `sourceUrl` scheme before rendering. | ALR-013 | Render only http/https. |
| G-10 | No pagination for linked alerts, evidence, history, hypotheses. | ALR-014 | Define limits/pagination. |
| G-11 | `/context` "counts" not defined; whether tombstones count. | AGG-001, AGG-012 | List counts explicitly. |
| G-12 | `/context` cache evicted "on any context event", but it includes alerts owned by incident — stale alert state while cached. | AGG-011 | Also evict on `AlertsLinked` / `AlertStateChanged`. |
| G-13 | GRAPH field rules: url-only, blob-only, neither. | EVD-005, EVD-065 | Require at least one. |
| G-14 | 25 MB / 64 KB: decimal or binary; bytes or chars for textBody. | EVD-012, EVD-050 | 25 MiB, 64 KiB bytes. |
| G-15 | Empty files, UTF-8 BOM, pathological JSON nesting. | EVD-049, EVD-051, EVD-052 | Reject 0-byte; accept BOM; cap JSON depth. |
| G-16 | Duplicate uploads (same sha256) — dedupe or not. | EVD-055 | Allow duplicates. |
| G-17 | `capturedAt` in the future. | EVD-059 | Reject beyond small skew. |
| G-18 | CSV formula injection on download; malware scanning not mentioned at all. | EVD-064 | Decide AV scan; attachment only is current mitigation. |
| G-19 | Redaction applicability per kind: PARTIAL on LINK / URL-only GRAPH; ranges on images; masked file type must match original? | RED-020, RED-026, RED-040 | LINK: REMOVED only; images: masked file of allowed image type. |
| G-20 | Range semantics: half-open?, index unit, overlaps, out-of-bounds, empty list. | RED-025, RED-030, RED-032 | Half-open code-point ranges; merge overlaps; reject invalid. |
| G-21 | Redacting a REMOVED item again; is `reason` required. | RED-027, RED-029 | 410; reason required. |
| G-22 | PARTIAL on JSON may produce invalid JSON. | RED-033 | Allow (redacted copy need not parse) or restrict to string values. |
| G-23 | Failure of BlobStore delete during purge — atomicity with DB. | RED-036 | Mark purge pending, block content, retry. |
| G-24 | `reason` may carry PII into events/audit; sha256 of short PII values is guessable. | RED-038, RED-039 | Warn in UI; consider HMAC instead of raw sha256. |
| G-25 | Unauthenticated status; API-key permissions for writes. | ACC-011, ACC-012 | 401; API keys scoped by admin. |
| G-26 | Push relay filtering per viewer access for restricted incidents (owned by app). | ACC-016 | Confirm in app spec. |
| G-27 | Same-state hypothesis transition; no optimistic lock on hypotheses for concurrent changes. | HYP-028, HYP-030 | 409 for both. |
| G-28 | `HypothesisService.find(HypothesisId)` has no IncidentId — access semantics; list ordering. | HYP-033, HYP-034 | Check access via owning incident; order by createdAt. |
| G-29 | §3.5 has `TIMED_OUT` status but AC 15 says a timed-out source "shows as FAILED". | CHG-003 | Align: TIMED_OUT shown as failed in UI. |
| G-30 | Refresh rate-limit: HTTP status (no exception type in common), 60 s boundary, whether event-driven fetches count, refresh when Closed. | CHG-016, CHG-019, CHG-025, CHG-035 | 429 with Retry-After; only manual refresh counts; 409 on Closed. |
| G-31 | Recent changes: update vs keep on duplicate key, window inclusivity, empty service set, removed services' rows, result cap, malformed records. | CHG-022, CHG-024, CHG-027, CHG-028, CHG-031, CHG-032 | Define. |
| G-32 | Out-of-order / early consumed events (no sequence numbers on incident events). | CHG-030, LIFE-012, LIFE-013 | Re-read current state from `incident.api` on each event. |
| G-33 | Graph: archived/unknown services, direction semantics beyond depth 1, size limit/latency. | DEP-014, DEP-015, DEP-018, NFR-012 | Define. |
| G-34 | Similar: limit > 10 (reject or clamp), lookback boundary, tie order, SPI failure behaviour. | SIM-009, SIM-017, SIM-018, SIM-021 | Clamp? Decide; empty list on failure. |
| G-35 | common §3.8 lists context as consumer of `ServiceDependenciesChanged`, `AlertsLinked`, `AlertStateChanged`, `TriageItemDeclined`; context §6 lists none of these. | LIFE-016 | Reconcile catalog and spec. |
| G-36 | `RecentChangesRefreshed` / `CatchUpSummaryGenerated` must not be on timeline but spec does not say they override `timelineVisible()` to false. | EVT-007 | Override to false. |
| G-37 | Seeded `impactSummary` from declaration exceeding 2,000 chars. | LIFE-011 | Validate at incident declaration. |
| G-38 | Catch-up: GET with none, overflow > 3,000, generator failure, allowed on Closed, cost/rate limit, channel window start. | CUP-006..010 | Define in Phase 3. |
| G-39 | Access rule for `SystemActor` callers (pir pre-fill, purge job). | SNAP-009 | System actors bypass membership, audited. |
| G-40 | Write racing the Closed transition. | LIFE-014 | Check state inside write transaction. |
| G-41 | Re-open from Closed: §4 lifecycle allows re-open only from Resolved (and PIR per L1), but §6 says "On re-open → writable again". | LIFE-003, CS-028 | Confirm which states can re-open. |
