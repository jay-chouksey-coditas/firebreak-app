# firebreak-context Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement `firebreak-context` (requirement §5.3, FR-CTX-01..08): impact summary, versioned current-state summary, linked-alert view, evidence with manual redaction, the `/context` aggregate, then (v1) hypotheses, recent changes, dependency graph and similar past incidents. The Phase 3 AI catch-up summary (FR-CTX-09, `CUP-*`) is **not** planned here.

**Architecture:** Domain rules (validation, optimistic versioning, status machine, type sniffing, range redaction) are plain Java in `com.firebreak.context.internal`. Services in `com.firebreak.context.api` are thin, check access first, then call internal code, then publish one event plus one `AuditEvent` after commit. Everything the module needs from other modules (`incident`, `catalog`, `admin`) is reached through small **ports in `context.internal`** that are faked in tests and bound to the real `*.api` types when those exist (see Current status). Storage is behind repository ports and a `BlobStore` port with an in-memory/local-disk adapter.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0 (`@ApplicationModuleListener`, `PublishedEvents`/`Scenario`), JUnit 5, AssertJ, Mockito. Package root `com.firebreak.context`; `api` public, `internal` private. No persistence dependency until Task 15.

**Spec:** `backend/firebreak-context/specs.md`; tests `backend/firebreak-context/test.md`; shared contracts `backend/firebreak-common/specs.md` §2, §3; decisions `docs/open-questions.md` (F1-F6, B6, B7, C3, G2, K2); scaffold `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`.

## Current status

| Item | State |
|------|-------|
| Maven module `firebreak-context` (pom: `firebreak-common`, `spring-modulith-api`), listed in parent `<modules>` and `dependencyManagement`, dep of `firebreak-app` | done |
| `package-info.java` for `com.firebreak.context` (`@ApplicationModule`), `.api` (`@NamedInterface("api")`), `.internal` | done |
| `ModuleStructureTest` and `HealthEndpointTest` in `firebreak-app` | done (scaffold) |
| `firebreak-common`: only `DomainEvent { Instant occurredAt(); }` | **missing**: `IncidentEvent`, `Actor`, `AuditEvent`, `RequestContext`, `OrgId/UserId/ServiceId/IncidentId`, exceptions, `ApiError`, `eventId()/orgId()` on `DomainEvent` |
| `incident.api` (`IncidentAccess`, incident details, `AlertQueryService`, `IncidentDeclared`/`AffectedServicesChanged`/`IncidentStateChanged`), `catalog.api` graph, `admin.api` roles, `RetentionPolicyChanged` | **missing** (empty packages) |
| Any context production or test class, tests dir, spring/test dependencies in the context pom, persistence, REST, frontend | **missing** |

Consequences for this plan:
- **Prerequisite P1:** the `common` plan must land the types listed above before Task 1 compiles. If it has not, stop and escalate; do not re-declare them in context.
- **Prerequisite P2 (soft):** `incident.api` / `catalog.api` / `admin.api` do not exist. Context code talks only to ports (`IncidentGateway`, `CatalogGateway`, `RoleGateway`) with test fakes. Binding adapters to the real `api` types, the Maven dependencies on `firebreak-incident/-catalog/-admin`, and the thin `@ApplicationModuleListener` classes are done in Task 14, and are the only work that waits for those modules.
- Frontend (`TC-CTX-UI-*`, AC 21) and `apps/status-page` are out of scope for this plan; they need their own plan.

## Global Constraints

- Context may depend only on `common`, `admin`, `catalog`, `incident` (`api` packages only; common §3.2, AC 20). Never on `comms`, `people`, `timeline`, `pir`, `integrations`; "next update time" is never stored or read (specs §4.4, `CS-007`).
- No `Instant.now()` / `LocalDateTime.now()`: inject `java.time.Clock` (`ARCH-006`). Tests use a fixed `Clock` at `2026-12-03T10:00:00Z`.
- Every service method: access check **first** (`NotFoundException` when not viewable or cross-org, `ForbiddenException` when viewable but not editable), then validation, then state guard (Closed gives `ConflictException` except redaction), then write, then events. Failure paths publish nothing (`EVT-011`).
- Events live in `context.api.events` as records implementing `IncidentEvent`; each successful write also publishes one `AuditEvent`. Evidence audit/events carry metadata and `sha256` only, never content (`RED-014`).
- Events are published for consumption after commit only (`EVT-012`).
- No pre-signed or storage URLs in any response or event (`EVD-062`).
- No commits (user did not ask). Each task ends with `backend\mvnw.cmd -pl firebreak-context -am verify` green; Task 16 runs the full reactor.
- **Adopted resolutions** for gaps in test.md §7 (so tests assert one behaviour; revisit if the spec owner decides otherwise): G-01 create returns 201, redaction 200; G-02 first `ImpactSummary.version` = 0, missing `expectedVersion` gives 400; G-04 limits count Unicode code points; G-05 trim, reject blank/null tags, case-insensitive uniqueness for customers and regions; G-06 no-op impact PUT still bumps version and publishes; G-07 first current-state update uses `expectedVersion` 0, history of none is `[]`; G-08 unknown body fields ignored; G-13 GRAPH needs url or blob (at least one); G-14 25 MiB and 64 KiB measured in bytes; G-15 reject 0-byte files, accept UTF-8 BOM, cap JSON depth at 100; G-16 duplicates allowed; G-17 reject `capturedAt` more than 5 min in the future; G-19 `PARTIAL` not allowed on LINK/URL-only GRAPH, ranges not allowed on images; G-20 half-open code-point ranges, overlaps merged, invalid ranges 400; G-21 re-redacting a REMOVED item gives 410, `reason` required; G-27 same-state hypothesis transition gives 409; G-29 `TIMED_OUT` is shown as failed; G-30 refresh rate limit gives 429, manual refresh only, Closed gives 409; G-36 `RecentChangesRefreshed.timelineVisible()` returns false; G-39 `SystemActor` callers bypass membership and are audited; G-40 state checked inside the write transaction; G-12 cache also evicted on alert events.

## Review Focus

1. Redaction really purges (DB row, blob store, audit, events, logs) and Closed does not block it → Task 7 (`RED-001`, `RED-014`, `RED-037`, `RED-012`).
2. Restricted-incident existence never leaks: 404 identical to unknown incident on every endpoint, cache never bypasses access → Tasks 2, 8, 9 (`ACC-009`, `ACC-014`, `AGG-007`).
3. Evidence type checks use content, not header or extension; size enforced while streaming → Task 5 (`EVD-024..033`, `EVD-043`).
4. Optimistic lock races return exactly one winner and no gaps in current-state versions → Tasks 3, 4 (`IMP-029`, `CS-012`, `CS-025`).
5. Context never touches comms/cadence and never calls an SPI from `/context` or `GET /recent-changes` → Tasks 8, 12, 16 (`CS-007`, `AGG-004`, `CHG-012`, `ARCH-002`).
6. Ports vs real `incident.api`: the adapter task must not leak `incident.internal` → Task 14.

---

### Task 1: Module wiring, ports and public id/event types

**Traces:** AC 20; `ARCH-003`, `ARCH-004` (shape part), `ARCH-005` (location part); specs §3, §4.2, §5.

**Files:**
- Modify: `backend/firebreak-context/pom.xml` (add `spring-boot-starter`, `spring-modulith-events-api`; test: `spring-boot-starter-test`, `spring-modulith-starter-test`)
- Create: `src/main/java/com/firebreak/context/api/{EvidenceId,HypothesisId,RecentChangeId}.java`
- Create: `src/main/java/com/firebreak/context/internal/port/{IncidentGateway,CatalogGateway,RoleGateway}.java`, `.../internal/ContextConfig.java` (Clock bean fallback if app has none)
- Test: `src/test/java/com/firebreak/context/IdTypesTest.java`, `.../testsupport/{FakeIncidentGateway,FixedClockSupport}.java`

**Interfaces:**
- Consumes: common ids, `IncidentEvent`, `Actor`, `RequestContext`, exceptions (P1).
- Produces: `record EvidenceId(UUID value)`, `HypothesisId`, `RecentChangeId` (non-null, JSON as plain UUID string); `IncidentGateway` with `IncidentView view(IncidentId)` (state, orgId, affectedServices, detectedAt, declaredAt), `boolean canView(Actor, IncidentId)`, `boolean canEdit(Actor, IncidentId)`, `List<AlertRef> alerts(IncidentId)`, `Set<String> fingerprints(IncidentId)`; `CatalogGateway.graph(Set<ServiceId>, int depth)`; `RoleGateway` only if needed for names.

- [ ] **Step 1:** Write `IdTypesTest` (null rejected, UUID string round trip) and make it fail (types absent).
- [ ] **Step 2:** Add the three id records; run test green.
- [ ] **Step 3:** Add ports and `FakeIncidentGateway` (configurable visibility for `U-resp`, `U-view`, `U-paged`, `U-out`, cross-org, state Closed). Fixtures follow test.md §1.5.
- [ ] **Step 4:** `mvnw -pl firebreak-context -am verify`; confirm `ModuleStructureTest` in app still passes.

### Task 2: Access and lifecycle guard

**Traces:** NFR-08, FR-ADM-06, FR-DEC-07; specs §3.9, §4.1, §7 access column; `ACC-007`, `ACC-014`, `ACC-017`, `ACC-018`, `LIFE-002` (guard part), `LIFE-004`, `LIFE-012`, `LIFE-014`, `LIFE-015`.

**Files:**
- Create: `internal/ContextAccess.java` (`void requireView(IncidentId)`, `void requireEdit(IncidentId)`, `void requireWritable(IncidentId)`, `void requireWritableOrRedaction`)
- Test: `internal/ContextAccessTest.java`

**Interfaces:** `requireView` throws `NotFoundException` when the gateway says not viewable (same message as unknown incident); `requireEdit` throws `ForbiddenException` for a viewer who cannot edit; `requireWritable` throws `ConflictException` when state is Closed (read from the gateway at call time, not cached). Redaction uses `requireEdit` only.

- [ ] **Step 1:** Tests: non-member of restricted gives `NotFoundException` equal in code/message to unknown id; cross-org gives `NotFoundException`; `U-view` edit gives `ForbiddenException`; `U-paged` edit allowed; revoked paged user gives `ForbiddenException`; Closed gives `ConflictException` for `requireWritable`, passes for redaction path; Resolved, Post-Incident Review, false-alarm Resolved all writable.
- [ ] **Step 2:** Implement against `IncidentGateway`; green.

### Task 3: Impact summary (FR-CTX-01)

**Traces:** FR-CTX-01; specs §3.1, §4.1 `ImpactService`; `IMP-001..010`, `014..021`, `023..030`, `032..037`; AC 1 (service part), 11.

**Files:**
- Create: `api/ImpactService.java`, `api/ImpactSummaryView.java`, `api/UpdateImpact.java`, `api/events/ImpactSummaryUpdated.java`
- Create: `internal/ImpactSummary.java` (validation), `internal/ImpactRepository.java` (+ `InMemoryImpactRepository`), `internal/DefaultImpactService.java`
- Test: `internal/ImpactSummaryTest.java`, `internal/DefaultImpactServiceTest.java`

**Interfaces:**
- `ImpactSummaryView get(IncidentId)`; `ImpactSummaryView update(IncidentId, UpdateImpact)`; `record UpdateImpact(String summary, List<String> affectedCustomers, List<String> affectedRegions, Long expectedVersion)`.
- `record ImpactSummaryUpdated(UUID eventId, OrgId orgId, IncidentId incidentId, Actor actor, Instant occurredAt, String summary, List<String> affectedCustomers, List<String> affectedRegions, long version) implements IncidentEvent`.

- [ ] **Step 1: failing unit tests** `ImpactSummaryTest`: summary 2,000 ok / 2,001 rejected; 50 customers of 100 chars ok / 51 or 101-char entry rejected; 30 regions of 64 chars ok / 31 or 65 rejected; `["Acme","ACME"]` and `["eu-west-1","eu-west-1"]` rejected; blank and null lists rejected; order preserved; Unicode counted as code points.
- [ ] **Step 2:** Implement the value type; green.
- [ ] **Step 3: failing service tests** `DefaultImpactServiceTest`: empty impact at version 0 after declaration seeding (`IMP-001`); update returns `version+1`, `updatedBy`, `updatedAt = T0`, publishes one `ImpactSummaryUpdated` and one `AuditEvent` UPDATED with before/after (`IMP-003`); stale `expectedVersion` gives `ConflictException` with no event (`IMP-021`); missing `expectedVersion` gives `ValidationException`; Viewer `ForbiddenException`; Closed `ConflictException`; clearing summary ok; parallel updates with the same version yield exactly one winner (`IMP-029`, use `ExecutorService` + latch); `IntegrationActor` appears as event actor (`IMP-012`); per-incident isolation (`IMP-037`).
- [ ] **Step 4:** Implement service (guard order from Global Constraints) with a lock/CAS in the repository port; green.

### Task 4: Current-state summary (FR-CTX-02)

**Traces:** FR-CTX-02; specs §3.2, §4.1, §4.4; `CS-001..006`, `008..013`, `014..019`, `022..026`, `028..030`; AC 2, 3, 4, 5, 11.

**Files:**
- Create: `api/CurrentStateService.java`, `api/CurrentStateView.java`, `api/UpdateCurrentState.java`, `api/events/CurrentStateUpdated.java`
- Create: `internal/CurrentStateRevision.java`, `internal/CurrentStateRepository.java` (+ in-memory), `internal/DefaultCurrentStateService.java`
- Test: `internal/DefaultCurrentStateServiceTest.java`, `api/NoCadenceFieldsTest.java`

**Interfaces:**
- `Optional<CurrentStateView> current(IncidentId)`; `CurrentStateView update(IncidentId, UpdateCurrentState)`; `List<CurrentStateView> history(IncidentId)` (newest first); `record UpdateCurrentState(String whatWeKnow, String whatWeAreDoing, Long expectedVersion)`.
- `record CurrentStateUpdated(..., String whatWeKnow, String whatWeAreDoing, long version) implements IncidentEvent`.

- [ ] **Step 1: failing tests:** first update with `expectedVersion` 0 gives version 1 and one event plus audit CREATED; second update with 1 gives version 2, history `[v2, v1]`, v1 byte-identical; either field alone ok, both blank/whitespace gives `ValidationException`; 4,000 chars ok / 4,001 rejected; stale and ahead `expectedVersion` give `ConflictException`, no revision, no event; 20 sequential updates give versions 1..20 without gaps; parallel same-version updates give one winner; after Closed then re-open numbering continues (`CS-028`); history ordered by version desc even with equal `createdAt`; `current` empty when none; no `append`-mutating methods exist on the repository for old versions (`CS-023` reflected in no REST route, Task 9).
- [ ] **Step 2:** `NoCadenceFieldsTest` reflects over `CurrentStateView`, `CurrentStateUpdated`, `UpdateCurrentState`: no component named like `nextUpdate*`, `nextDueAt`, `cadence*` (`CS-007`, `EVT-002`).
- [ ] **Step 3:** Implement; green.

### Task 5: Evidence rules, content sniffing and `BlobStore`

**Traces:** FR-CTX-06, decision F4, NFR-06; specs §3.3, §4.3; `EVD-003..012`, `022`, `024..043`, `048..052`, `059`, `060`, `065`, `066`; AC 8.

**Files:**
- Create: `api/EvidenceKind.java` (`GRAPH, LOG_SNIPPET, SCREENSHOT, LINK, FILE`)
- Create: `internal/EvidenceRules.java` (field-per-kind invariants, title/caption/url/`textBody` limits, http/https only), `internal/ContentSniffer.java`, `internal/BlobStore.java` (`put(key, InputStream, long maxBytes)`, `open(key)`, `delete(key)`), `internal/LocalDiskBlobStore.java`, `internal/CountingLimitedStream.java`
- Test: `internal/EvidenceRulesTest.java`, `internal/ContentSnifferTest.java`, `internal/LocalDiskBlobStoreTest.java` (fixtures generated in-test; no binary files committed)

**Interfaces:**
- `ContentSniffer.sniff(byte[] head, InputStream rest)` returns `Detected(contentType, family)` where family is `IMAGE`, `TEXT`, `PDF`, `CSV`, `JSON`; throws `ValidationException` for anything else. Images: PNG/JPEG/GIF/WEBP magic bytes (SVG rejected); PDF `%PDF-`; text/CSV valid UTF-8 without NUL (BOM ok); JSON must parse with depth cap; 0-byte rejected; header and extension ignored.
- Kind/type matrix: images to `SCREENSHOT`/`GRAPH`; text to `LOG_SNIPPET`; PDF/CSV/JSON to `FILE`; anything else 400.
- `BlobStore.put` aborts at `maxBytes + 1` without buffering (25 MiB constant), deletes partial data on failure; key `{orgId}/{incidentId}/{evidenceId}/{uuid}`.

- [ ] **Step 1: failing tests** `EvidenceRulesTest`: LINK needs url; `javascript:`, `file:`, `ftp:`, `data:` urls rejected for LINK and GRAPH; title absent/blank/201 chars rejected, 200 ok; caption 2,000 ok / 2,001 rejected; pasted `textBody` 64 KiB ok / +1 rejected; LOG_SNIPPET with text and blob rejected; SCREENSHOT/FILE without blob rejected; fields not allowed for kind rejected; GRAPH with neither url nor blob rejected; unknown kind rejected; `capturedAt` future beyond skew rejected.
- [ ] **Step 2:** Implement `EvidenceRules`; green.
- [ ] **Step 3: failing tests** `ContentSnifferTest`: PNG/JPEG/GIF/WEBP/PDF/CSV/JSON/`.log`/BOM accepted; `MZ` executable, SVG, HTML, ZIP, DOCX rejected; `fake.pdf` (text, no magic) rejected; `bad.json` rejected; NUL bytes and Latin-1 `0xE9` rejected; polyglot PNG accepted as `image/png`; spoofed declared type ignored; kind mismatch (PDF as SCREENSHOT, PNG as FILE) rejected; 10,000-level JSON does not throw anything but `ValidationException` or succeed within the depth cap.
- [ ] **Step 4:** Implement sniffer; green.
- [ ] **Step 5: failing tests** `LocalDiskBlobStoreTest`: exact 25 MiB ok; 25 MiB + 1 rejected and nothing left on disk, reading stops at limit + 1; `delete` removes the file; sha256 of stored bytes equals computed metadata; failed `put` leaves no orphan.
- [ ] **Step 6:** Implement `BlobStore` port, local-disk adapter and limiting stream; green.

### Task 6: Evidence service (attach, list, download) and events

**Traces:** FR-CTX-06, FR-DOC-01; specs §4.1 `EvidenceService`, §5; `EVD-001..023`, `044`, `046`, `047`, `053..058`, `061..064`; AC 7, 8, 11.

**Files:**
- Create: `api/EvidenceService.java`, `api/EvidenceView.java`, `api/EvidenceContent.java`, `api/AttachLink.java`, `api/AttachSnippet.java`, `api/AttachFile.java`, `api/events/EvidenceAttached.java`
- Create: `internal/Evidence.java`, `internal/EvidenceRepository.java` (+ in-memory), `internal/DefaultEvidenceService.java`
- Test: `internal/DefaultEvidenceServiceTest.java`

**Interfaces:**
- `EvidenceView attachLink(IncidentId, AttachLink)`, `attachSnippet(IncidentId, AttachSnippet)`, `attachFile(IncidentId, AttachFile, InputStream)`, `List<EvidenceView> list(IncidentId)` (metadata only), `EvidenceContent openContent(IncidentId, EvidenceId)`, `Optional`-free `get` via `list` filter or `EvidenceView get(IncidentId, EvidenceId)`. `EvidenceContent(contentType, sizeBytes, filename, boolean inline, InputStream body)`; images inline, everything else attachment.
- `record EvidenceAttached(..., EvidenceId evidenceId, EvidenceKind kind, String title, URI url, Instant capturedAt) implements IncidentEvent` (url only for LINK, null for GRAPH).
- `AuditEvent` payload: id, kind, title, contentType, sizeBytes, sha256, redaction fields; never `textBody` or bytes.

- [ ] **Step 1: failing tests:** each of LINK / pasted LOG_SNIPPET / SCREENSHOT / GRAPH / FILE attach creates one view, one `EvidenceAttached`, one audit CREATED with metadata only; blob key layout and stored sha256 equal metadata; list has no `textBody` or storage key; `openContent` image inline + attachment for PDF/CSV/JSON/log/snippet; duplicates allowed; Viewer `ForbiddenException`; Closed `ConflictException`; foreign or other-incident evidence id `NotFoundException`; faulty `BlobStore.put` gives 5xx-class exception, no row, no event; client abort (stream throws mid-read) leaves no row/blob; filename with CRLF or Unicode produces safe disposition value (`EVD-053`); no response/event field contains a storage key or `X-Amz-` text (`EVD-062`).
- [ ] **Step 2:** Implement (sniff, stream to blob, hash while streaming, then persist metadata and publish after commit); green.

### Task 7: Redaction (NFR-08, F3)

**Traces:** NFR-08, decision F3; specs §3.6; `RED-001..017`, `018..029`, `030..040`; AC 9, 10, 19.

**Files:**
- Create: `api/events/EvidenceRedacted.java`, `api/RedactionMode.java`, `api/Redact.java`
- Create: `internal/RangeRedactor.java`, `internal/RedactionService.java` (called from `DefaultEvidenceService.redact`)
- Modify: `internal/Evidence.java`, `internal/DefaultEvidenceService.java`, `api/EvidenceService.java` (adds `EvidenceView redact(IncidentId, EvidenceId, Redact)`)
- Test: `internal/RangeRedactorTest.java`, `internal/RedactionServiceTest.java`

**Interfaces:**
- `record Redact(RedactionMode mode, List<int[]> ranges, InputStream maskedFile, String reason)`; `RedactionMode { PARTIAL, REMOVED }`.
- `RangeRedactor.apply(String text, List<Range>)` uses half-open code-point ranges, merges overlaps, replaces each merged span with `[REDACTED]`, rejects out-of-bounds/negative/inverted/empty lists.
- `record EvidenceRedacted(..., EvidenceId evidenceId, RedactionMode mode, String reason) implements IncidentEvent`.

- [ ] **Step 1: failing tests** `RangeRedactorTest`: ranges `[5,25)` and `[31,47)` on `user jane.doe@example.com card 4111111111111111` leave no original chars in those spans; overlap merge; start/end/whole-text ranges; surrogate-pair edges stay valid UTF-8; invalid ranges rejected.
- [ ] **Step 2:** Implement; green.
- [ ] **Step 3: failing tests** `RedactionServiceTest` (use PII marker from test.md §1.5): PARTIAL on snippet overwrites stored text (no original in repo, blob store, audit JSON, event JSON, captured log output); PARTIAL on log/CSV/JSON blob replaces blob, deletes old key, updates `sha256`/`sizeBytes`; PARTIAL on image/PDF needs a masked file, type-checked and size-limited, original deleted; REMOVED on every kind deletes blob/text/url, keeps tombstone (title "Redacted evidence", who, when, reason), `/content` raises Gone; PARTIAL on LINK or ranges on image rejected; missing/unknown mode, missing `reason` rejected; REMOVED item re-redacted gives Gone with no event; allowed on Closed; Viewer `ForbiddenException`; non-member `NotFoundException` (also for REMOVED content, never Gone); blob `delete` failure does not report success (item blocked from content until purge retried); metadata (title, caption, attachedBy/At, capturedAt) kept on PARTIAL; one `EvidenceRedacted` per call; audit has metadata and `sha256` only.
- [ ] **Step 2b:** Implement; green. Add Gone as a `ConflictException` subtype or a context-local `EvidenceRemovedException` mapped to 410 in Task 9 (record choice in Task 9 since common has no 410 type).

### Task 8: Linked alerts, `/context` aggregate and snapshot

**Traces:** FR-CTX-03; NFR-03, NFR-05; FR-DOC-05, FR-ACT-03 (reader part), FR-PPL-07/FR-COM-03 readers; `ALR-001..006`, `010..015`; `AGG-001..013`; `SNAP-001..008`, `010`; AC 5, 6.

**Files:**
- Create: `api/LinkedAlertService.java`, `api/LinkedAlertView.java`, `api/ContextSnapshotService.java`, `api/ContextSnapshot.java`, `api/ContextAggregate.java`, `api/ContextQueryService.java`
- Create: `internal/DefaultLinkedAlertService.java`, `internal/DefaultContextSnapshotService.java`, `internal/DefaultContextQueryService.java`, `internal/ContextCache.java` (per-incident, evicted by this module's events and by alert events)
- Test: `internal/LinkedAlertServiceTest.java`, `internal/ContextQueryServiceTest.java`, `internal/ContextSnapshotServiceTest.java`

**Interfaces:**
- `LinkedAlertView(alertId, source, title, state FIRING|RESOLVED, firstFiredAt, resolvedAt, dashboardUrl)`; `List<LinkedAlertView> list(IncidentId)` reads live from `IncidentGateway.alerts`, stores nothing.
- `ContextAggregate(impact, Optional<CurrentStateView>, alerts, counts)` where counts = `evidence` (tombstones counted, G-11) and `hypotheses` (0 until Task 12); one call, local data only.
- `ContextSnapshot` = impact, current state, hypotheses, evidence metadata (tombstones show "Redacted evidence"), recent changes; never `textBody`, bytes or storage keys.

- [ ] **Step 1: failing tests:** alert mapping and null `resolvedAt` for firing; no alerts gives `[]`; state change in the gateway visible on next call; moved alert disappears; null `sourceUrl` passes through as null; 200 alerts returned; restricted non-member gets `NotFoundException` before the gateway is asked for alerts; context schema (repository classes) holds no alert fields (reflection check, `ALR-006`).
- [ ] **Step 2:** Aggregate tests: contains impact + state + alerts + counts; absent state ok; uses no SPI/catalog/comms (spy proves zero calls); cache evicted on every context event type and on alert change; cache is per incident; access check precedes cache read (`AGG-007`); visibility change takes effect at once; no `nextUpdate*` field.
- [ ] **Step 3:** Snapshot tests: content per `SNAP-001`; no content leakage; tombstone shown; Closed readable; none-yet state ok; non-member and cross-org `NotFoundException`; `SystemActor` allowed (G-39); consistent under concurrent write.
- [ ] **Step 4:** Implement; green.

### Task 9: REST controllers and error mapping

**Traces:** specs §7 (all MVP rows); FR-ADM-06; `ACC-001..003`, `006`, `008..015`; MVP `*-API` cases for `IMP`, `CS`, `ALR`, `AGG`, `EVD`, `RED`; `EVD-016..020` header assertions; AC 1-12 (HTTP part); `CS-023` (no routes for old revisions).

**Files:**
- Modify: `backend/firebreak-context/pom.xml` (add `spring-boot-starter-web` compile scope; no new Modulith dependency)
- Create: `internal/web/{ContextController,ImpactController,CurrentStateController,LinkedAlertController,EvidenceController}.java` (package-private)
- Test: `internal/web/*ControllerTest.java` (`MockMvc` standalone with a test `@ControllerAdvice`; app-level `ApiError` mapping is owned by `firebreak-app`)

**Interfaces:** Base `/api/v1/incidents/{incidentId}`. Routes: `GET /context`, `GET|PUT /impact`, `GET|PUT /current-state` (204 when none), `GET /current-state/history`, `GET /linked-alerts`, `GET|POST /evidence` (JSON or multipart), `GET /evidence/{id}`, `GET /evidence/{id}/content`, `POST /evidence/{id}/redactions` (200; JSON for text, multipart for masked file). Exceptions map to 400/403/404/409; removed evidence content gives 410. Content responses set `X-Content-Type-Options: nosniff`, `Content-Disposition` inline only for images.

- [ ] **Step 1: failing tests** for: 204 on `/current-state` before first update; PUT with stale version 409; 201 with body on POST evidence; 400 for 26 MB (multipart limit set to 25 MiB + small slack so the service message wins); headers on content responses; 410 for removed item for members and 404 for non-members; unknown body fields ignored (`CS-024`); malformed JSON 400; `PUT/PATCH/DELETE /current-state/history/1` give 404 or 405; error body has `code, message, details[], traceId` (`ACC-015`), identical shape for restricted-incident 404 and unknown-id 404.
- [ ] **Step 2:** Implement controllers (thin, no logic); green.
- [ ] **Step 3:** Record in this task's checkbox notes whether `firebreak-app` already maps `ForbiddenException`/`ConflictException`/410; if not, raise it as a dependency on the `app` plan (do not edit `firebreak-app` here).

### Task 10: Lifecycle consumers and retention purge

**Traces:** specs §3.9, §6; NFR-11; `LIFE-001..007`, `010`, `011`, `013`, `016`, `017`; `EVT-016`, `EVT-018..021` (handler part).

**Files:**
- Create: `internal/ContextLifecycle.java` (plain handler methods: `onDeclared(IncidentId, OrgId, String seededImpact)`, `onStateChanged`, `onAffectedServicesChanged` stub until Task 13), `internal/RetentionPurgeJob.java`
- Test: `internal/ContextLifecycleTest.java`, `internal/RetentionPurgeJobTest.java`

**Interfaces:** `onDeclared` creates the empty (or seeded, truncated-is-not-allowed: seed over 2,000 chars throws and is logged, G-37) `ImpactSummary` and is idempotent per `eventId`; `onStateChanged` needs no stored flag because Task 2 reads live state (Closed/re-open behaviour is therefore verified through `ContextAccess`). `RetentionPurgeJob.run(OrgId, Duration retention)` deletes context rows and blobs of incidents closed longer ago than the retention period; indefinite retention purges nothing; re-run is idempotent.

- [ ] **Step 1: failing tests:** declaration creates empty/seeded impact, no current-state revision; redelivery same `eventId` creates one record; early `AffectedServicesChanged` before declaration loses nothing; write allowed in every non-Closed state, 409 after Closed, 200 after re-open (G-41: follow `IncidentGateway` state, whatever transitions it allows); purge removes `I7` rows and blob keys, leaves recent `I1`; `/context` for purged incident gives `NotFoundException`; second run is a no-op; ignored catalog events (`AlertStateChanged`, etc.) cause no change.
- [ ] **Step 2:** Implement handlers and job; green. The Spring listener wrappers come in Task 14.

### Task 11: Event, audit and module-structure contract tests (MVP)

**Traces:** `EVT-001..004`, `009..012`, `015`; `ARCH-001..006`; `LIFE-009`; AC 20.

**Files:**
- Test: `src/test/java/com/firebreak/context/ContextEventContractTest.java`, `ContextArchitectureTest.java` (ArchUnit or Modulith rules; add `archunit-junit5` test dependency if not already available)
- Modify: `backend/firebreak-app/src/test/.../ModuleStructureTest.java` only if it needs an assertion naming context's allowed dependencies (otherwise untouched)

- [ ] **Step 1: failing tests:** each MVP event published exactly once per successful write with unique `eventId`, org, incident, actor, injected-clock time; no event and no audit on 400/403/404/409/410 paths (parameterised over earlier tasks' failure cases); rollback after write delivers nothing; JSON round trip of every event (UUID strings, ISO-8601 UTC); ArchUnit: events are records in `context.api.events` implementing `IncidentEvent`; `BlobStore` not in `api`; no `now()` calls; no dependency on comms/people/timeline/pir/integrations; listener parameter types never come from forbidden modules; no field named `nextUpdate*` anywhere.
- [ ] **Step 2:** Fix any gap in production code (not in tests); green. `mvnw -pl firebreak-app -am verify` shows `ModuleStructureTest` green.

---

## v1 (Phase 2) tasks

### Task 12: Hypotheses (FR-CTX-07)

**Traces:** FR-CTX-07, FR-ACT-03; specs §3.4, §4.1, §5, §7; `HYP-001..034`; AC 13, 14.

**Files:**
- Create: `api/{HypothesisService,HypothesisView,HypothesisStatus}.java`, `api/events/{HypothesisRecorded,HypothesisStatusChanged}.java`
- Create: `internal/{Hypothesis,HypothesisRepository,DefaultHypothesisService}.java`, `internal/web/HypothesisController.java`
- Modify: `internal/DefaultContextQueryService.java` (hypothesis count), `DefaultContextSnapshotService.java`
- Test: `internal/HypothesisStatusMachineTest.java`, `internal/DefaultHypothesisServiceTest.java`, `internal/web/HypothesisControllerTest.java`

**Interfaces:** `HypothesisView record(IncidentId)`, `HypothesisView record(IncidentId, String statement)`, `changeStatus(IncidentId, HypothesisId, HypothesisStatus to, String note)`, `list(IncidentId, Optional<HypothesisStatus>)`, `Optional<HypothesisView> find(HypothesisId)` (access via the owning incident, empty when not viewable, G-28). Transitions: `OPEN` to `CONFIRMED`/`RULED_OUT`, `CONFIRMED`/`RULED_OUT` to `OPEN`, each with non-blank note; same-state and CONFIRMED to RULED_OUT (and reverse) give `ConflictException`. Statement 1..500, note 1,000, statement not editable (no PUT route). Events: `HypothesisRecorded(hypothesisId, statement)`, `HypothesisStatusChanged(hypothesisId, from, to, note)`.

- [ ] **Step 1: failing tests:** full transition table; confirm/rule-out/reopen without note (blank, whitespace) 400; confirm 409 for illegal moves; several CONFIRMED allowed; confirming never touches the incident gateway; filter by status, bad value 400; list keeps RULED_OUT with note ordered by `createdAt`; statement/note limits; duplicates allowed; Viewer 403, non-member 404, Closed 409, foreign/unknown id 404; concurrent confirm vs rule-out gives one winner; `find` respects access; XSS text stored verbatim.
- [ ] **Step 2:** Implement; green (including `/context` count and snapshot now returning hypotheses).

### Task 13: Recent changes and `ChangeSource` SPI (FR-CTX-04)

**Traces:** FR-CTX-04, F1, F2, NFR-02, NFR-03; specs §3.5, §4.2, §6, §7; `CHG-001..036`, `AGG-004`; AC 15, 16.

**Files:**
- Create: `api/spi/ChangeSource.java`, `api/spi/ChangeRecord.java`, `api/spi/ChangeKind.java`
- Create: `api/{RecentChangeService,RecentChangesView}.java`, `api/events/RecentChangesRefreshed.java` (`timelineVisible()` returns false)
- Create: `internal/{RecentChange,ChangeFetch,RecentChangeRepository,ChangeFetcher,DefaultRecentChangeService,RefreshRateLimiter}.java`, `internal/web/RecentChangeController.java`
- Modify: `internal/ContextLifecycle.java` (`onDeclared` / `onAffectedServicesChanged` trigger a fetch)
- Test: `internal/ChangeFetcherTest.java`, `internal/DefaultRecentChangeServiceTest.java`, `internal/web/RecentChangeControllerTest.java`

**Interfaces:**
- `ChangeSource { String sourceKey(); boolean isConfigured(OrgId); List<ChangeRecord> fetchChanges(OrgId, Set<ServiceId>, Instant from, Instant to); }` exactly as specs §4.2; `ChangeRecord(externalId, kind, serviceId, title, author, environment, occurredAt, url)`.
- `RecentChangesView list(IncidentId)`, `refresh(IncidentId)`; window = detected (or declared) minus 24 h up to now; refresh keeps `windowFrom`, moves `windowTo` to now; configured sources called in parallel with 10 s timeout (injected so tests do not wait 10 s); failure or timeout recorded per source (`FAILED`/`TIMED_OUT`, shown as failed), never thrown; unique key (`incidentId`, `sourceKey`, `externalId`); records outside the window, for unrequested services, or malformed (null title/`occurredAt`, non-http url) dropped; refresh limited to once per minute per incident (429).
- `RecentChangesRefreshed(changeCount, List<String> failedSources)`.

- [ ] **Step 1: failing tests:** the declaration scenario of `CHG-001` (window T0-25h..T0, both sources once with `{S1,S2}`, stored, event); window from declared time (`I4`); throwing and timing-out source with the other stored; upstream-only change dropped and not requested; re-fetch for new service set; refresh extends window; unconfigured source never called; zero sources gives empty list and works; GET never calls sources; parallelism (two 8 s sources ~8 s, using a fake scheduler/clock); rate limit at 30 s rejected, at 60 s allowed, per incident, 10 parallel refreshes run once; Viewer 403, non-member 404, Closed 409; duplicate key keeps one row; 10,000 changes stored; all sources failing returns 200 with failed statuses; redelivered `AffectedServicesChanged` fetches once.
- [ ] **Step 2:** Implement; green. `GET /context` still makes zero SPI calls (`AGG-004` re-run).

### Task 14: Bind to real upstream modules (adapters, deps, listeners)

**Traces:** specs §6, §9; common §3.2, §3.3; `LIFE-009`, `EVT-016..021`, `ARCH-001`, `ARCH-002`; AC 20. **Blocked until `incident.api`, `catalog.api`, `admin.api` expose the types in specs §13 (P2).**

**Files:**
- Modify: `backend/firebreak-context/pom.xml` (add `firebreak-admin`, `firebreak-catalog`, `firebreak-incident`)
- Create: `internal/adapter/{IncidentApiGateway,CatalogApiGateway,RoleApiGateway}.java`, `internal/ContextEventListeners.java` (`@ApplicationModuleListener` for `IncidentDeclared`, `AffectedServicesChanged`, `IncidentStateChanged`, `RetentionPolicyChanged`; each delegates to `ContextLifecycle`)
- Test: `internal/adapter/*AdapterTest.java`, `ContextEventListenersTest.java` (`Scenario`), plus `ModuleStructureTest` run

- [ ] **Step 1:** If any needed upstream type is absent, stop and list the exact missing signatures for the owning plan.
- [ ] **Step 2: failing tests:** each port method delegates to the matching `incident.api` / `catalog.api` / `admin.api` call; listeners apply the effect once for a duplicated `eventId`, retry after a one-time failure, and exist only for the four allowed events; only `*.api` packages imported (`ModuleStructureTest.verify()`), no cycle.
- [ ] **Step 3:** Implement adapters and listeners; swap the Spring bean binding from fakes to adapters (fakes stay under `src/test`); green.

### Task 15: Dependency graph and similar incidents (FR-CTX-05, FR-CTX-08)

**Traces:** FR-CTX-05, FR-CTX-08, F2; specs §3.7, §4.1, §4.2, §4.5, §7; `DEP-001..018`, `SIM-001..025`, `NFR-012`; AC 17, 18.

**Files:**
- Create: `api/{DependencyViewService,DependencyGraphView,SimilarIncidentService,SimilarIncidentView}.java`, `api/spi/{PastIncidentSource,PastIncidentMatch}.java`
- Create: `internal/{DefaultDependencyViewService,GraphBuilder,DefaultSimilarIncidentService}.java`, `internal/web/{DependencyGraphController,SimilarIncidentController}.java`
- Test: `internal/GraphBuilderTest.java`, `internal/DefaultSimilarIncidentServiceTest.java`, controller tests

**Interfaces:**
- `DependencyGraphView graph(IncidentId, int depth)` (1..3, default 1, else 400): nodes (`serviceId`, name, tier, affected flag), edges (`from`, `to`); each node and edge once; terminates on cycles and self-loops; neighbour that is also affected is flagged; empty affected set gives an empty graph; unknown/archived services never cause a 500.
- `List<SimilarIncidentView> find(IncidentId, int limit)` (1..10, default 5, over 10 gives 400): calls `PastIncidentSource.findSimilar(org, incident, services, fingerprints, title, viewer, limit)` exactly as specs §4.2 with services and fingerprints from the gateway; builds `resolution` from confirmed hypotheses plus last "what we're doing" (context data) plus `pirSummary`; excludes the current incident; no bean gives `[]`; SPI failure gives `[]` (G-34); never exposes REMOVED evidence content.
- `PastIncidentMatch(incidentId, title, severityKey, resolvedAt, score, matchReasons, pirSummary, pirLink)`.

- [ ] **Step 1: failing tests:** graph depth 1/2/3 on the test.md service topology (`S1..S7`, `SA`↔`SB`), default depth, depth 0/4/-1/abc rejected, shared neighbour once, non-member 404 with catalog not queried; similar: SPI inputs asserted (`SIM-001`), default limit 5 of 8, limit 10 of 12, limit 11 / 0 / x rejected, resolution composition and CONFIRMED-only filter, no PIR gives null link, no-fingerprints incident passes empty set, restricted current incident 404 with SPI not called, SPI throws gives 200 `[]`.
- [ ] **Step 2:** Implement (ranking, lookback and restricted filtering are the `pir` implementation's job; context only contract-tests them with a fake, `SIM-002/012/014/015` are verified in the `pir` plan against the real implementation); green.

### Task 16: Final verification

**Traces:** AC 20; `ARCH-001..006`; NFR-02, NFR-03 (server side), NFR-05.

- [ ] **Step 1:** `backend\mvnw.cmd verify` from `backend/`: expect `BUILD SUCCESS`, `ModuleStructureTest` green (context depends on `common`, `admin`, `catalog`, `incident` only).
- [ ] **Step 2:** Add and run a small timing test for `GET /context` against the in-memory repos (50 evidence, 20 revisions, 30 alerts): p95 well under 300 ms is a smoke check only; the real `NFR-001/004` load tests need Postgres and run in the performance plan.
- [ ] **Step 3:** Confirm no `target/`-only or temporary probe classes remain; report any test.md case in the Traces lines that was intentionally left to other plans (UI, `pir` ranking, Postgres, real S3/KMS: `NFR-007`).

---

## Task 17 (gated, only when persistence is chosen): PostgreSQL + Flyway adapters

**Traces:** specs §4.3 (`evidence` table), §3.2 PK (`incidentId`, `version`), NFR-05, NFR-11; `CS-012` (PK), `ALR-006`, `IMP-029`, `CS-025`, `EVD-058` under real concurrency.

**Files:** pom (Spring Data JPA or JDBC, Flyway, Testcontainers PostgreSQL), `src/main/resources/db/migration/context/V1__context.sql`, `internal/jpa/*Repository` adapters, integration tests re-running Tasks 3, 4, 6, 7, 10, 13 repository contracts against Postgres via a shared abstract contract test.

- [ ] **Step 1:** Extract each in-memory repository's behaviour into an abstract contract test (written during Tasks 3 to 13) and run it against the Postgres adapters.
- [ ] **Step 2:** Add S3-compatible `BlobStore` adapter with SSE-KMS (separate step, needs infra decision; local-disk remains for dev/tests).

Deferred, not planned: FR-CTX-09 catch-up summary and its SPIs (`CUP-*`, Later phase), automatic PII detection (F3), direct-upstream toggle (F1), per-region buckets (F5), frontend panels (`UI-*`).
