# firebreak-context — Module Spec

**Module:** `firebreak-context` (`com.firebreak.context`)
**Product area:** §5.3 "Understand what's broken"
**Source:** `requirement.md` v0.3, `backend/firebreak-common/specs.md` (cross-module contracts), `README.md`
**Status:** Draft

Rules from common/specs.md §3 (ownership, dependencies, events, SPI, access, REST) apply and are not repeated here.

---

## 1. Purpose and scope

Give responders, newcomers and stakeholders one shared, current picture of what is broken (G2, SME persona "fast onboarding").

**In scope (owned here, per common §3.1)**

| Concept | Notes |
|---------|-------|
| Impact summary | Plain-language impact text, affected customers, affected regions (FR-CTX-01). |
| Current-state summary | "What we know / what we're doing", versioned, pinned at top of the incident page (FR-CTX-02). |
| Linked-alert display | Read view over alerts owned by `incident` (FR-CTX-03). Context stores no alert data. |
| Recent changes | Snapshot of deploys / flag / config changes fetched through the `ChangeSource` SPI (FR-CTX-04). |
| Dependency view | Read view over `catalog` graph with affected services highlighted (FR-CTX-05). |
| Evidence | Graphs, log snippets and log files, screenshots, links, PDF/CSV/JSON files; manual PII redaction (FR-CTX-06, NFR-08). |
| Hypotheses | Statement + open / confirmed / ruled out (FR-CTX-07). |
| Similar past incidents | Ranked list with resolution, fetched through the `PastIncidentSource` SPI implemented by `pir` (FR-CTX-08). |
| AI catch-up summary | Phase 3 (FR-CTX-09). |

**Out of scope (owned elsewhere)**

| Concept | Owner | How context uses it |
|---------|-------|---------------------|
| Incident, affected services, severity, state, key lifecycle timestamps, Alert | `incident` | Read via `incident.api`. Editing affected services goes to `incident`'s API. |
| Next update time / cadence | `comms` | Not stored or read by context. See §4.4 decision. |
| Timeline entries for evidence | `timeline` | Timeline records context's events (FR-DOC-01). |
| Slack pinned message | `integrations` | Integrations reacts to `CurrentStateUpdated`. |
| Incident archive, PIRs, past-incident matching | `pir` | Reached through `context.api.spi.PastIncidentSource`, implemented by `pir` (context may not depend on `pir`). |
| Service → repo / ArgoCD app / flag project mapping, connector credentials | `integrations` | Hidden behind `ChangeSource`. |

---

## 2. Requirements covered

| ID | Summary | Pri | Phase |
|----|---------|-----|-------|
| FR-CTX-01 | Affected services (read), affected customers/regions, plain-language impact summary | M | MVP |
| FR-CTX-02 | Pinned "Current State" summary (know / doing / next update) on page and channel | M | MVP |
| FR-CTX-03 | Linked alerts with firing/resolved state and source dashboard link | M | MVP |
| FR-CTX-06 | Attach evidence (graphs, logs, screenshots, links); added to timeline | M | MVP |
| FR-CTX-04 | Recent changes for affected services in window before incident | S | v1 |
| FR-CTX-05 | Dependency view, affected service + upstream/downstream | S | v1 |
| FR-CTX-07 | Hypothesis tracking (open / confirmed / ruled out) | S | v1 |
| FR-CTX-08 | Similar past incidents with resolution and PIR | S | v1 |
| FR-CTX-09 | AI catch-up summary from timeline and channel messages | C | Later |
| NFR-03 | Page load < 2 s p95; updates pushed to viewers < 2 s | — | All |
| NFR-08 | Access enforced at API for restricted incidents; PII in attachments can be redacted | — | MVP |

Supports: FR-DOC-01 (events feed timeline), FR-DOC-05 (PIR pre-fill reads impact), FR-ACT-03 (actions link to `HypothesisId`), NFR-07 (audit events).

---

## 3. Domain model

All entities carry `orgId` and `incidentId`. Ids not in common live in `context.api`: `EvidenceId`, `HypothesisId`, `RecentChangeId`.

### 3.1 ImpactSummary (one per incident)

| Attribute | Type | Rule |
|-----------|------|------|
| `incidentId` | IncidentId | PK |
| `summary` | text | ≤ 2,000 chars, plain language; may be empty at declaration |
| `affectedCustomers` | list<string> | ≤ 50 entries, each ≤ 100 chars, unique (case-insensitive) |
| `affectedRegions` | list<string> | ≤ 30 entries, each ≤ 64 chars, unique |
| `version` | long | +1 on each change; optimistic lock |
| `updatedBy`, `updatedAt` | Actor, Instant | |

Design decision: customers and regions are free-text tags (with autocomplete from values used before in the org) — requirement §8 has no Customer or Region entity, so we do not add one.

### 3.2 CurrentStateRevision (append-only, many per incident)

| Attribute | Type | Rule |
|-----------|------|------|
| `incidentId`, `version` | IncidentId, long | PK; version starts at 1, no gaps |
| `whatWeKnow` | text | ≤ 4,000 chars |
| `whatWeAreDoing` | text | ≤ 4,000 chars |
| `author`, `createdAt` | Actor, Instant | |

- The "current" summary is the highest version. Old revisions are never changed (history for PIR and newcomers).
- An update must send `expectedVersion`; mismatch → `409 ConflictException` (two responders editing at once).
- At least one of the two fields must be non-blank.
- "Next update time" is **not** an attribute here (see §4.4).

### 3.3 Evidence

| Attribute | Type | Rule |
|-----------|------|------|
| `id` | EvidenceId | |
| `kind` | enum `GRAPH`, `LOG_SNIPPET`, `SCREENSHOT`, `LINK`, `FILE` | the four kinds named in FR-CTX-06, plus `FILE` for uploaded PDF, CSV and JSON documents (decision F4) |
| `title` | string | required, ≤ 200 chars |
| `caption` | text | optional, ≤ 2,000 chars |
| `url` | string | required for `LINK`; optional for `GRAPH` (dashboard link); `http`/`https` only |
| `textBody` | text | `LOG_SNIPPET` pasted text, ≤ 64 KB, stored inline |
| `blob` | `blobKey`, `contentType`, `sizeBytes`, `sha256` | required for `SCREENSHOT` and `FILE`; optional for `GRAPH` (image); for `LOG_SNIPPET`, an uploaded text/log file instead of `textBody` |
| `capturedAt` | Instant | optional: when the graph/log is from (may be before `attachedAt`) |
| `attachedBy`, `attachedAt` | Actor, Instant | |
| `redaction` | enum `NONE`, `PARTIAL`, `REMOVED` + `redactedBy`, `redactedAt`, `reason` | see §3.6 |

Invariants: exactly the fields required by `kind` are present; `LOG_SNIPPET` has `textBody` or a blob, not both.

**Upload limits (decision F4):** each file ≤ 25 MB. Allowed types, checked by content (§4.3), and the kind each goes to:

| Type | Kind |
|------|------|
| Images: `png`, `jpeg`, `gif`, `webp` | `SCREENSHOT` or `GRAPH` |
| Plain text / logs (`.txt`, `.log`, UTF-8 text) | `LOG_SNIPPET` |
| `PDF`, `CSV`, `JSON` | `FILE` |

Anything else is rejected with 400.

### 3.4 Hypothesis

| Attribute | Type | Rule |
|-----------|------|------|
| `id` | HypothesisId | |
| `statement` | string | required, ≤ 500 chars; not editable after creation (record a new one instead) |
| `status` | enum `OPEN`, `CONFIRMED`, `RULED_OUT` | starts `OPEN` |
| `statusNote` | text | ≤ 1,000 chars; required when moving to `CONFIRMED` or `RULED_OUT` |
| `author`, `createdAt` | Actor, Instant | |
| `statusChangedBy`, `statusChangedAt` | Actor, Instant | |

**Status machine (FR-CTX-07)**

```
   CONFIRMED ◄── confirm(note) ── OPEN ── ruleOut(note) ──► RULED_OUT
       └──────── reopen(note) ──►  ▲  ◄── reopen(note) ────────┘
```

| From | To | Allowed |
|------|----|---------|
| OPEN | CONFIRMED, RULED_OUT | yes, note required |
| CONFIRMED, RULED_OUT | OPEN | yes, note required (new evidence) |
| CONFIRMED ↔ RULED_OUT | — | no; reopen first (keeps a clear trail) |

Design decision: the note is required so newcomers see *why* a path was ruled out — the point of FR-CTX-07. More than one hypothesis may be `CONFIRMED` (several causes). Confirming does not change incident state; the UI may suggest "move to Identified" (§4 lifecycle) but the human decides (§11.2 "human judgement drives the response").

### 3.5 RecentChange (snapshot) and ChangeFetch

| Entity | Attributes | Rule |
|--------|-----------|------|
| `RecentChange` | `id`, `sourceKey` (e.g. `github`), `externalId`, `kind` (`DEPLOYMENT`, `FEATURE_FLAG`, `CONFIG`), `serviceId`, `title`, `author` (string), `environment` (optional), `occurredAt`, `url` | unique on (`incidentId`, `sourceKey`, `externalId`); only for affected services, not their upstream services (decision F1); `occurredAt` inside the fetch window |
| `ChangeFetch` | `fetchedAt`, `windowFrom`, `windowTo`, `serviceIds`, per-source status (`OK`, `FAILED`, `TIMED_OUT`, + message) | latest one shown in UI as "last checked" |

Design decision: changes are **pulled and stored as a snapshot** on declaration and when affected services change, not fetched on page load — keeps the page under 2 s (NFR-03), keeps working if a CI tool is down (NFR-02), and keeps the data stable for the PIR.
Design decision: default window = 24 h before the incident's detected time (declared time if no detected time) up to now; the "Refresh" call extends `windowTo` to now.
Decision F2: the 24 h window is a fixed default, not an org setting. The UI can filter the stored changes (time range inside the window, service, kind).
Decision F1: only affected services are covered (FR-CTX-04). A toggle for direct upstream services may be added later.

### 3.6 Redaction (NFR-08)

| Kind | Redaction options |
|------|-------------------|
| `LOG_SNIPPET` | `PARTIAL`: replace given character ranges with `[REDACTED]` |
| `LOG_SNIPPET` file, `FILE` CSV / JSON | `PARTIAL`: replace given character ranges with `[REDACTED]`; the blob is replaced by the redacted copy |
| `SCREENSHOT`, `GRAPH` image, `FILE` PDF | `PARTIAL`: replace the blob with a masked or redacted copy made by the user (images masked in the browser), uploaded with the request and type-checked again |
| any kind | `REMOVED`: delete text/blob/url, keep a tombstone (title "Redacted evidence", who, when, reason) |

Decision F3: redaction is manual only. Automatic PII detection in attachments is deferred to a later phase.

Invariants: the original text or blob is **purged** (blob deleted from storage, text overwritten), not hidden. Redaction is allowed in any incident state, including Closed. Audit events for evidence store only metadata and `sha256`, never the content (otherwise the audit log would keep the PII).

### 3.7 Computed views (not stored)

| View | Built from |
|------|-----------|
| `LinkedAlertView` (alertId, source, title, state FIRING/RESOLVED, firstFiredAt, resolvedAt, dashboardUrl) | `incident.api` alerts for the incident |
| `DependencyGraphView` (nodes: serviceId, name, tier, affected flag; edges: from, to) | `catalog.api` graph + `incident.api` affected services |
| `SimilarIncidentView` (incidentId, title, severity, resolvedAt, score, matchReasons, resolution, pirLink?) | `PastIncidentSource` (implemented by `pir`) + context's own data (§4.5) |

### 3.8 CatchUpSummary (Phase 3)

`id`, `text` (≤ 3,000 chars), `basedOnUpTo` (Instant), `requestedBy`, `generatedAt`, `aiGenerated = true`. Shown with an "AI-generated, may be wrong" label (same spirit as FR-DOC-09).

### 3.9 Lifecycle rules

- Context records (empty `ImpactSummary`, no current-state revision yet) are created on `IncidentDeclared`.
- When the incident is **Closed** (PIR published) context data is read-only, except redaction. Design decision: the reviewed record should not drift after publication; privacy fixes must still be possible.

---

## 4. Module API

### 4.1 Java services (`com.firebreak.context.api`)

Actor and org come from `RequestContext`. Every method checks `IncidentAccess` (§3.5 of common) and throws `ForbiddenException` / `NotFoundException`.

| Service | Methods (brief) |
|---------|-----------------|
| `ImpactService` | `ImpactSummaryView get(IncidentId)`; `ImpactSummaryView update(IncidentId, UpdateImpact cmd)` — cmd: summary, customers, regions, expectedVersion |
| `CurrentStateService` | `Optional<CurrentStateView> current(IncidentId)`; `CurrentStateView update(IncidentId, UpdateCurrentState cmd)` — whatWeKnow, whatWeAreDoing, expectedVersion; `List<CurrentStateView> history(IncidentId)` |
| `LinkedAlertService` | `List<LinkedAlertView> list(IncidentId)` |
| `EvidenceService` | `EvidenceView attachLink(IncidentId, AttachLink)`; `EvidenceView attachSnippet(IncidentId, AttachSnippet)`; `EvidenceView attachFile(IncidentId, AttachFile, InputStream)`; `List<EvidenceView> list(IncidentId)`; `EvidenceContent openContent(IncidentId, EvidenceId)`; `EvidenceView redact(IncidentId, EvidenceId, Redact cmd)` |
| `HypothesisService` | `HypothesisView record(IncidentId, String statement)`; `HypothesisView changeStatus(IncidentId, HypothesisId, HypothesisStatus to, String note)`; `List<HypothesisView> list(IncidentId, Optional<HypothesisStatus>)`; `Optional<HypothesisView> find(HypothesisId)` |
| `RecentChangeService` | `RecentChangesView list(IncidentId)`; `RecentChangesView refresh(IncidentId)` |
| `DependencyViewService` | `DependencyGraphView graph(IncidentId, int depth)` — depth 1..3, default 1 |
| `SimilarIncidentService` | `List<SimilarIncidentView> find(IncidentId, int limit)` — limit ≤ 10, default 5 |
| `ContextSnapshotService` | `ContextSnapshot snapshot(IncidentId)` — impact, current state, hypotheses, evidence metadata, recent changes. For `pir` (FR-DOC-05), `actions`, `timeline`, `reporting`. |
| `CatchUpService` (Phase 3) | `CatchUpSummaryView generate(IncidentId)`; `Optional<CatchUpSummaryView> latest(IncidentId)` |

`integrations` calls the same services for inbound actions (e.g. a Slack command) with an `IntegrationActor`.

### 4.2 SPIs declared (`com.firebreak.context.api.spi`) — implemented by `integrations`

```java
public interface ChangeSource {
    String sourceKey();                               // "github", "gitlab", "argocd", "jenkins", "launchdarkly"
    boolean isConfigured(OrgId org);
    List<ChangeRecord> fetchChanges(OrgId org, Set<ServiceId> services, Instant from, Instant to);
}
public record ChangeRecord(String externalId, ChangeKind kind, ServiceId serviceId, String title,
                           String author, String environment, Instant occurredAt, URI url) {}
```

- Zero or more `ChangeSource` beans; context calls every configured one in parallel with a 10 s timeout each. A failing source is recorded in `ChangeFetch`, never fails the request (NFR-02).
- The source resolves `ServiceId` → repo / pipeline / app / flag project itself, from its connector config (owned by `integrations`, common §3.1).

v1 SPI for similar past incidents (FR-CTX-08) — implemented by `pir` (allowed: pir depends on context), which holds the incident archive and published PIRs:

```java
public interface PastIncidentSource {
    List<PastIncidentMatch> findSimilar(OrgId org, IncidentId current, Set<ServiceId> services,
                                        Set<String> alertFingerprints, String title, UserId viewer, int limit);
}
public record PastIncidentMatch(IncidentId incidentId, String title, String severityKey, Instant resolvedAt,
                                double score, List<String> matchReasons, String pirSummary, URI pirLink) {}
```

Phase 3 SPIs (FR-CTX-09):

| SPI | Method | Implemented by |
|-----|--------|----------------|
| `TimelineDigestSource` | `String digest(IncidentId, Instant upTo)` | `timeline` (allowed: timeline depends on context) |
| `ChannelHistorySource` | `List<ChannelMessage> messages(IncidentId, Instant from, Instant to)` | `integrations` (Slack) |
| `SummaryGenerator` | `String summarise(CatchUpInput)` | `integrations` (LLM provider) |

### 4.3 Attachment storage

| Item | Approach |
|------|----------|
| Metadata | PostgreSQL table `evidence` (Flyway, when persistence lands — README). |
| Blobs | S3-compatible object storage behind an internal port `context.internal.BlobStore` (`put`, `open`, `delete`); local-disk adapter for dev/tests. Key = `{orgId}/{incidentId}/{evidenceId}/{uuid}`. |
| Region | Decision F5: one bucket in the app's own region in MVP. When data residency arrives, buckets per region; the key layout already allows it. |
| Encryption | Server-side encryption with KMS-managed keys; TLS in transit (NFR-06). |
| Download | Streamed through `GET …/evidence/{id}/content` after the access check. No public or pre-signed URLs. Design decision: keeps restricted-incident access at the API (NFR-08). |
| Safety | Size ≤ 25 MB, checked while streaming. Content type checked by content, not just header: magic bytes for images and PDF (`%PDF-`); valid UTF-8 with no NUL bytes for text, logs and CSV; JSON must parse (F4). Served with `Content-Disposition` (images inline, everything else as attachment) and `X-Content-Type-Options: nosniff` (NFR-06 OWASP). |
| Retention | Follows incident data retention (NFR-11); purged blobs are deleted at once. |

Design decision: object storage is plain infrastructure, not an external product integration, so it stays inside context rather than an SPI.

### 4.4 "Next update time" (FR-CTX-02 vs FR-COM-02)

Design decision: **context does not store or read the next update time.** `comms` owns cadence (FR-COM-02) and context may not depend on `comms` (common §3.2).

| Surface | How "next update" appears |
|---------|---------------------------|
| Incident page | Frontend composes: `CurrentStatePanel` shows context's know/doing plus `nextUpdateDueAt` from comms' REST API, refreshed by comms' pushed event. |
| Slack pinned message | `integrations` (may depend on both) keeps one pinned message and re-renders it on `context.CurrentStateUpdated` **and** on comms' `UpdateCadenceChanged`. |

Rationale: one source of truth for cadence; no copy that can go stale.

### 4.5 Similar past incidents (FR-CTX-08)

- Context gathers the current incident's affected services (`incident.api`) and alert fingerprints (`AlertQueryService`) and calls `PastIncidentSource.findSimilar`. `pir` searches its archive: same org, state Resolved / PIR / Closed, viewer can view (restricted ones skipped silently — NFR-08). Decision F2: fixed 12-month lookback, not an org setting; the UI can filter the results by age.
- Score (computed by the implementation, proposed): shared affected services (weight 3 each), shared alert fingerprints (weight 2 each), title word overlap (weight 1). Top N by score, score > 0.
- `resolution` = confirmed hypotheses + last current-state "what we're doing" text of that incident (both owned here), plus the PIR summary and link returned by `pir`.
- No implementation present (e.g. before v1) → empty list.

---

## 5. Events published (`com.firebreak.context.api.events`)

All implement `IncidentEvent` (orgId, incidentId, actor, occurredAt). Every change also publishes a common `AuditEvent` (evidence: metadata + sha256 only).

| Event | Extra fields | Pushed to viewers (NFR-03) | Main consumers |
|-------|--------------|:-:|----------------|
| `ImpactSummaryUpdated` | summary, affectedCustomers, affectedRegions, version | yes | timeline, integrations, pir (archive text) |
| `CurrentStateUpdated` | whatWeKnow, whatWeAreDoing, version | yes | integrations (Slack pin), timeline |
| `EvidenceAttached` | evidenceId, kind (incl. `FILE`), title, url (LINK only), capturedAt | yes | timeline (FR-CTX-06, FR-DOC-01) |
| `EvidenceRedacted` | evidenceId, mode (PARTIAL/REMOVED), reason | yes | timeline (on `REMOVED`, scrubs its copied label/url/title; `PARTIAL` needs no change — timeline spec T2) |
| `HypothesisRecorded` | hypothesisId, statement | yes | timeline |
| `HypothesisStatusChanged` | hypothesisId, from, to, note | yes | timeline (actions and pir read hypotheses via `HypothesisService` / `ContextSnapshotService`) |
| `RecentChangesRefreshed` | changeCount, failedSources | yes | — (UI refresh only; timeline should not add an entry) |
| `CatchUpSummaryGenerated` (Phase 3) | summaryId, basedOnUpTo | yes | — |

---

## 6. Events consumed

Event names below are the expected `incident.api.events` records; final names come from the incident spec.

| Event (from `incident`) | Reaction |
|-------------------------|----------|
| `IncidentDeclared` | Create `ImpactSummary` (seeded with `impactSummary` if given); start recent-changes fetch (v1). |
| `AffectedServicesChanged` | Re-fetch recent changes for the new service set (v1); push graph refresh. |
| `IncidentStateChanged` | On Closed → mark context read-only (except redaction). On re-open → writable again. |
| `RetentionPolicyChanged` (admin) | Re-evaluate the purge job: context data and blobs of incidents past the org's retention are purged (NFR-11). Incident has no delete event. |

Context consumes no events from `comms`, `people`, `timeline`, `pir` or `integrations` (not allowed dependencies); `timeline` and `pir` reach it only by implementing its SPIs. Alert state changes are pushed to clients directly from `incident`'s events by `app`; context re-reads on request.

---

## 7. REST API

Base `/api/v1/incidents/{incidentId}`. **View** = can view incident (any org role incl. Viewer; restricted → members only). **Edit** = Responder or Admin, or anyone paged into the incident (FR-ADM-06), and member if restricted — i.e. `IncidentAccess.canEdit`.

| Method | Path | Access | Notes |
|--------|------|--------|-------|
| GET | `/context` | View | Aggregate for page load: impact, current state, linked alerts, counts. One call (NFR-03). |
| GET | `/impact` | View | |
| PUT | `/impact` | Edit | body: summary, affectedCustomers, affectedRegions, expectedVersion; 409 on stale version |
| GET | `/current-state` | View | 204 if none yet |
| PUT | `/current-state` | Edit | body: whatWeKnow, whatWeAreDoing, expectedVersion |
| GET | `/current-state/history` | View | newest first |
| GET | `/linked-alerts` | View | |
| GET | `/evidence` | View | metadata only |
| POST | `/evidence` | Edit | JSON for LINK / pasted LOG_SNIPPET; `multipart/form-data` for SCREENSHOT, GRAPH image, LOG_SNIPPET file and FILE (PDF, CSV, JSON). 400 if > 25 MB or not an allowed type (F4) |
| GET | `/evidence/{evidenceId}` | View | |
| GET | `/evidence/{evidenceId}/content` | View | streams blob or text; 410 if REMOVED |
| POST | `/evidence/{evidenceId}/redactions` | Edit | body: mode, ranges[] or masked file, reason |
| GET | `/hypotheses?status=` | View | |
| POST | `/hypotheses` | Edit | body: statement |
| POST | `/hypotheses/{hypothesisId}/status` | Edit | body: to, note; 409 on illegal transition |
| GET | `/recent-changes` | View | v1; includes last `ChangeFetch` |
| POST | `/recent-changes/refresh` | Edit | v1; rate-limited to 1 per minute per incident |
| GET | `/dependency-graph?depth=1` | View | v1 |
| GET | `/similar-incidents?limit=5` | View | v1 |
| GET / POST | `/catch-up-summary` | View / View | Phase 3; POST generates (any viewer may ask for a catch-up) |

Errors use `ApiError`. Same endpoints serve the public API with API keys (§6 "REST API for all core objects").

---

## 8. Frontend (`frontend/apps/web/src/features/context/`)

Decision F6: context is shown **inside the incident page**, not as a separate area. There is no top-level "Context" nav item; its entry is removed from `areas.tsx`. The feature exports panels; the incident page lays them out with `CurrentStatePanel` pinned at the top (FR-CTX-02). `ContextPage` becomes the "Context" tab on the incident page (`incidents/:incidentId/context`) holding the larger views. Timeline and actions follow the same pattern (their own specs).

| Component | Shows | Phase |
|-----------|-------|-------|
| `CurrentStatePanel` | Know / doing, last edited by/at, **next update due** (from comms hook), edit in place with conflict message on 409 | MVP |
| `ImpactCard` | Impact text, customer and region chips, affected services (from incident, edited via incident's API) | MVP |
| `LinkedAlertsList` | Alert title, source, FIRING/RESOLVED badge, duration, "Open dashboard" link | MVP |
| `EvidenceList` / `AttachEvidenceDialog` | Thumbnails, snippets (monospace, collapsed), links, file chips (PDF/CSV/JSON/log) with download; drag-drop and paste screenshot; shows the 25 MB limit and allowed types before upload (F4) | MVP |
| `RedactEvidenceDialog` | Select text ranges or draw boxes over an image; upload a redacted PDF copy; or remove entirely (manual only, F3) | MVP |
| `HypothesisBoard` | Grouped Open / Confirmed / Ruled out, note shown under each; ruled-out items visible, not hidden | v1 |
| `RecentChangesFeed` | Changes sorted newest first, by service, with kind icon, "last checked" and failed-source warnings; filters for time range (inside the fixed 24 h window), service and kind (F2) | v1 |
| `DependencyGraphView` | Graph, affected services highlighted, depth selector; list fallback for screen readers | v1 |
| `SimilarIncidentsList` | Title, severity, match reasons, resolution, PIR link (all from `/similar-incidents`); age filter inside the fixed 12-month lookback (F2) | v1 |
| `CatchUpSummaryCard` | AI summary with "AI-generated" label and timestamp | Later |

- API client and types in the feature folder; shared ids from `@firebreak/shared`.
- Live updates: subscribe to the pushed events in §5 and refetch the affected panel.
- Mobile-responsive; update current state and attach a screenshot from a phone (NFR-09). WCAG 2.1 AA: status not by colour alone, keyboard-usable dialogs (NFR-10).
- No `apps/status-page` work: context data is internal (FR-COM-07).

---

## 9. Dependencies (common §3.2)

| Module | Why |
|--------|-----|
| `common` | Ids, `IncidentEvent`, `Actor`, `AuditEvent`, `RequestContext`, exceptions, `Clock`. |
| `admin` | Org role (Viewer / Responder / Admin) checks; user display names. |
| `catalog` | Service names, tiers and dependency graph (FR-CTX-05). |
| `incident` | `IncidentAccess`, incident details (affected services, state, timestamps), alerts and fingerprints (FR-CTX-03, FR-CTX-08 input), lifecycle events. |

No other module. `integrations`, `timeline` and `pir` implement context's SPIs, not the other way round. Retention events come from `admin`.

---

## 10. Non-functional requirements

| NFR | How it applies |
|-----|----------------|
| NFR-03 | `/context` aggregate answers from local data only (no external calls) — target p95 < 300 ms server side. All write events in §5 are pushed; viewers see them < 2 s. |
| NFR-08 | Every endpoint and Java method checks `IncidentAccess`; restricted incidents never appear in similar-incident results for non-members; blob content only through the checked endpoint; redaction purges originals. |
| NFR-02 | `ChangeSource` failures are recorded, not thrown; evidence, current state and hypotheses need no third party. |
| NFR-05 | 500 viewers on one incident: aggregate read is cacheable per incident and evicted on any context event. |
| NFR-06 | Blobs encrypted at rest (KMS), TLS, upload type checks. |
| NFR-07 | `AuditEvent` on every change; evidence audit holds no content. |
| NFR-09 / NFR-10 | §8. |
| NFR-11 | Context data follows the org's incident retention policy. |

---

## 11. Phasing (requirement §9)

| Phase | Scope |
|-------|-------|
| **MVP** | ImpactSummary (FR-CTX-01), current-state summary + history (FR-CTX-02), linked alerts (FR-CTX-03), evidence of all kinds incl. `FILE` uploads up to 25 MB + manual redaction (FR-CTX-06, NFR-08, F3, F4), blobs in the app's region (F5), `/context` aggregate, Context tab on the incident page (F6), events + audit. |
| **v1** | Recent changes + `ChangeSource` SPI (FR-CTX-04), dependency view (FR-CTX-05), hypotheses (FR-CTX-07), similar past incidents via `PastIncidentSource` (FR-CTX-08). |
| **Later** | AI catch-up summary + its SPIs (FR-CTX-09). Candidates, not planned: automatic PII detection in attachments (F3), direct-upstream toggle for recent changes (F1), per-region evidence buckets for data residency (F5). |

---

## 12. Acceptance criteria

**Impact and current state**
1. A Responder updates impact summary, customers and regions; a second viewer sees the change within 2 s without reload.
2. `PUT /current-state` with a stale `expectedVersion` returns 409 and does not create a revision.
3. Each current-state update creates a new revision; `history` returns all of them newest first, old ones unchanged.
4. `CurrentStateUpdated` is published once per update with the new version; a test listener in `integrations` can render the Slack pin from it plus comms' `UpdateCadenceChanged`.
5. The incident page shows "next update due" from comms in the Current State panel; context's own API returns no such field.

**Alerts**
6. `GET /linked-alerts` returns each alert linked to the incident with FIRING or RESOLVED and the dashboard URL from `incident.api`.

**Evidence and privacy**
7. Attaching a LINK, LOG_SNIPPET, SCREENSHOT and GRAPH each publishes `EvidenceAttached`, and timeline shows an entry with actor and timestamp.
8. A 26 MB upload is rejected with 400. A PNG, a `.log` text file, a PDF, a CSV and a JSON file of ≤ 25 MB are accepted (as SCREENSHOT, LOG_SNIPPET, FILE, FILE, FILE). An executable, or a file whose content does not match an allowed type (e.g. a `.pdf` without `%PDF-`, invalid JSON), is rejected with 400 (F4).
9. After `PARTIAL` redaction of a snippet, `/content` returns `[REDACTED]` in the given ranges and no stored copy (DB, blob store, audit log) contains the original text.
10. After `REMOVED` redaction the blob is gone from storage and `/content` returns 410.
11. A Viewer gets 403 on every write endpoint; a paged user without a seat can write (FR-ADM-06).
12. A non-member gets 404 on every endpoint of a restricted incident, including `/evidence/{id}/content`.

**Hypotheses (v1)**
13. Moving OPEN → RULED_OUT without a note returns 400; with a note it publishes `HypothesisStatusChanged`.
14. CONFIRMED → RULED_OUT returns 409; CONFIRMED → OPEN → RULED_OUT succeeds.

**Recent changes, graph, similar (v1)**
15. On declaration with two affected services and two configured sources, changes from the 24 h window are stored; a source that times out shows as FAILED and the others still appear. Changes to an upstream service that is not affected are not fetched (F1).
16. Changing affected services triggers a re-fetch for the new set.
17. `/dependency-graph?depth=1` returns affected services flagged plus their direct upstream and downstream services from catalog.
18. `/similar-incidents` passes services, fingerprints, title and viewer to `PastIncidentSource`; with pir's implementation it ranks a past incident sharing a service and an alert fingerprint above one sharing only title words, and never returns restricted incidents the caller cannot view.

**Lifecycle**
19. After the incident is Closed, writes return 409, but redaction still succeeds.
20. `ModuleStructureTest` passes: context uses only `common`, `admin`, `catalog`, `incident` `api` packages.

**Frontend**
21. The web app has no top-level "Context" nav item; `incidents/:incidentId/context` shows the Context tab on the incident page (F6).

---

## 13. Open questions and assumptions

**Assumptions other modules must honour**

| Module | Assumption |
|--------|------------|
| `incident` | `incident.api` exposes: `IncidentAccess.canView/canEdit` (incl. paged non-seat users); incident details with affected services, state, detected/declared timestamps; alerts per incident (`AlertQueryService`) with state, fingerprint and `sourceUrl`. Publishes `IncidentDeclared`, `AffectedServicesChanged`, `IncidentStateChanged`. Past-incident search is not incident's (see `pir`). |
| `incident` | Incident does **not** store impact summary or current-state summary even though §8 lists them on Incident — common §3.1 gives them to context. |
| `catalog` | `catalog.api` returns upstream/downstream edges for a set of services up to depth 3. |
| `comms` | Exposes the next update due time per incident (`CadenceService.status` → `nextDueAt`, REST `GET /incidents/{id}/cadence`) and publishes `UpdateCadenceChanged` (pushed) when it changes. Comms may read context (common §3.2), not the reverse. |
| `integrations` | Implements `ChangeSource` for GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly; owns service → external resource mapping; keeps the Slack pinned Current State message in sync from `CurrentStateUpdated` + comms' event. |
| `timeline` | Records `EvidenceAttached` with metadata only (no content copy) and honours `EvidenceRedacted`; skips `RecentChangesRefreshed`. Implements `TimelineDigestSource` in Phase 3. |
| `actions` | References hypotheses by `HypothesisId` via `HypothesisService.find` (FR-ACT-03). |
| `pir` | Reads impact, hypotheses and evidence through `ContextSnapshotService` for pre-fill (FR-DOC-05). Implements `PastIncidentSource` from its archive and published PIRs (FR-CTX-08, v1). |
| `people`, `comms` | May read context (common §3.2): people for the shift-handover prefill (FR-PPL-07), comms for `{{impactSummary}}`/`{{currentState}}` placeholders and AI drafting input (FR-COM-03, FR-COM-09). |
| `app` | Relays the events marked "pushed" in §5 to viewers; maps exceptions to `ApiError`. |

**Open questions**

1. Resolved: common §3.2 now lets `comms` depend on `context` (FR-COM-09 drafting, template placeholders).
2. Resolved: common §3.2 now lets `people` depend on `context` (FR-PPL-07 handover reads current state and hypotheses).
3. Resolved (decision F1): recent changes cover affected services only; a direct-upstream toggle may come later (§3.5).
4. Resolved (decision F2): 24 h window and 12-month lookback are fixed defaults with UI filters, not org settings (§3.5, §4.5, §8).
5. Resolved (decision F3): manual redaction only; automatic PII detection deferred to a later phase (§3.6).
6. Resolved (decision F4): 25 MB per file; images, plain text/logs, PDF, CSV, JSON (§3.3, §4.3).
7. Resolved (decision F5): blobs in the app's region in MVP; per-region buckets when data residency arrives (§4.3).
8. Resolved (decision F6): no top-level "Context" nav item; context is a tab on the incident page (§8).
9. Resolved: resolution combines context's confirmed hypotheses and last current state with the PIR summary returned by `PastIncidentSource` (pir).
