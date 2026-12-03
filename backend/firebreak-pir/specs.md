# firebreak-pir — Module Spec

**Module:** `firebreak-pir` (`com.firebreak.pir`)
**Source:** `requirement.md` v0.3, `backend/firebreak-common/specs.md` (cross-module contracts), `README.md`
**Status:** Draft

---

## 1. Purpose and scope

`pir` owns the Post-Incident Review (PIR): the document written after an incident is resolved so the organisation learns from it (G5), and the searchable archive of past incidents (FR-DOC-10). For incidents whose severity needs a PIR, publishing the PIR is what moves the incident to **Closed** (requirement §4). Other incidents are closed by `incident`'s "Close without PIR" (decision C5, §3.8).

**In scope**

- `PostIncidentReview` entity (requirement §8): incident, document body, contributing factors, status, reviewers, published at.
- PIR templates and per-severity PIR policy (due period, review required) — org config lives with the module that uses it (common §3.1).
- Generating a PIR from a template, pre-filled from `incident`, `context`, `timeline`, `people`, `actions` (FR-DOC-05).
- Editing, collaborative editing, comments, contributing-factor tagging, review/approval workflow (FR-DOC-06).
- Due dates and owner reminders (FR-DOC-07); exports (FR-DOC-08); AI-drafted narrative (FR-DOC-09).
- Blameless nudges (FR-DOC-11, D6).
- Incident archive search (FR-DOC-10).
- Asking `incident` to move the incident to *Post-Incident Review* and *Closed*.

**Out of scope**

| Concern | Owner |
|---------|-------|
| Incident states, severities, the Closed transition itself, the per-severity "PIR required" setting and "Close without PIR" | `incident` |
| Timeline entries, key timestamps, TTA/TTM/TTR computation (FR-DOC-04) | `timeline` |
| Follow-up actions, their sync with Jira, overdue reminders (FR-ACT-05/06) | `actions` |
| Similar past incidents shown during an incident (FR-CTX-08) | `context` (pir supplies the data by implementing `context.api.spi.PastIncidentSource`, §4.3) |
| Delivery of email/Slack reminders, Confluence/Google Docs API calls | `integrations` (via SPI) |
| Recurring-factor and PIR-SLA dashboards (FR-RPT-04, §10) | `reporting` (from pir events) |

---

## 2. Requirements covered

| ID | Summary | Pri | Phase |
|----|---------|-----|-------|
| FR-DOC-05 | PIR generated from a configurable template, pre-filled with summary, impact, timeline, participants, metrics, follow-up actions | M | MVP |
| FR-DOC-10 | Searchable incident archive (service, severity, tag, date, text) | M | MVP |
| FR-ADM-01 | Configure templates (PIR templates part) | M | MVP |
| FR-DOC-06 | Collaborative editing, comments, contributing-factor tagging, review/approval workflow | S | v1 |
| FR-DOC-07 | PIR due within a configurable period per severity; owners reminded | S | v1 |
| FR-DOC-08 | Export to Markdown / PDF / Confluence / Google Docs (plus Notion, listed under Docs in §6) | S | v1 |
| FR-DOC-11 | Blameless guidance; flag org user names in cause / contributing-factor fields; never block publish (D6) | S | v1 |
| FR-CTX-08 | Supply past-incident + PIR data for "similar past incidents" (owned by `context`) | S | v1 |
| FR-DOC-09 | AI-drafted PIR narrative, clearly marked as draft | C | Later |
| FR-RPT-04 | Publish contributing-factor tags so `reporting` can find recurring causes | C | Later (data from v1) |
| §4 | Incident lifecycle: Resolved → Post-Incident Review → Closed (= PIR published) | — | MVP |
| §10 | "SEV1/2 incidents with PIR published within SLA ≥ 90%" — pir emits `dueAt` and `publishedAt` | — | v1 |

---

## 3. Domain model

### 3.1 Entities

**PostIncidentReview** (aggregate root)

| Attribute | Type | Notes |
|-----------|------|-------|
| `id` | `PirId` (UUID) | |
| `orgId` | `OrgId` | |
| `incidentId` | `IncidentId` | Unique: one PIR per incident. |
| `templateId`, `templateVersion` | `PirTemplateId`, int | Template used at generation; later template edits do not change existing PIRs. |
| `status` | `PirStatus` | See §3.3. |
| `ownerId` | `UserId` | Person reminded (FR-DOC-07). Design decision: defaults to the incident's IC from `people.api` — IC already owns the incident. |
| `sections` | ordered list of `PirSection` | The document body. |
| `tags` | set of `String` | PIR-level tags, searchable in the archive (FR-DOC-10). |
| `contributingFactors` | list of `ContributingFactor` | v1 (FR-DOC-06). |
| `reviewers` | list of `PirReviewer` | v1 (FR-DOC-06). |
| `metrics` | `PirMetrics` | Snapshot of TTA/TTM/TTR and key timestamps from `timeline.api`. |
| `dueAt` | `Instant?` | From policy (v1, FR-DOC-07). Null when the severity has no due period. |
| `publishedAt`, `publishedBy` | `Instant?`, `UserId?` | |
| `version` | long | Optimistic lock for the whole PIR (status, owner, reviewers). |
| `createdAt`, `createdBy` | | |

**PirSection**

| Attribute | Notes |
|-----------|-------|
| `key`, `title` | From template, e.g. `summary`, "Summary". |
| `kind` | `SectionKind` (see §3.4). |
| `markdown` | Section text (CommonMark). |
| `causeField` | true if the section holds cause text; checked by blameless nudges (FR-DOC-11). |
| `prefilledAt`, `editedSincePrefill` | Used to decide if a refresh may overwrite. |
| `aiDraft` | true while the text is an unreviewed AI draft (FR-DOC-09). |
| `version` | Optimistic lock per section, so two people editing different sections never conflict. |

**ContributingFactor** (v1): `id`, `description` (markdown, always a cause field), `tags` (set of `String`), `createdBy`, `createdAt`.

**PirReviewer** (v1): `userId`, `decision` (`PENDING` / `APPROVED` / `CHANGES_REQUESTED`), `note`, `decidedAt`.

**PirComment** (v1): `id`, `pirId`, `sectionKey?`, `quotedText?`, `parentId?` (one level of replies), `authorId`, `body`, `createdAt`, `resolvedAt?`, `resolvedBy?`.

**PirRevision**: `pirId`, `revision`, `sections` snapshot, `editedBy`, `editedAt`, `reason` (`EDIT` / `AMENDMENT`). Supports NFR-07 before/after and amendments after publish.

**PirTemplate**: `id`, `orgId`, `name`, `isDefault`, `version`, `sections[]` (`key`, `title`, `kind`, `guidance`, `causeField`, `defaultBody`), `archived`.

**PirPolicy** (one per severity, v1): `orgId`, `severityKey` (from `incident.api`), `autoCreate` (bool), `dueBusinessDays` (int?, e.g. 5 for SEV1/2), `reviewRequired` (bool), `reminderBusinessDaysBefore` (int, default 1), `templateId?`. Whether a severity *needs* a PIR is not stored here: it is `pirRequired` on the severity definition in `incident` (decision C5, §3.8), read through `SeverityService.list`. Defaults: `autoCreate = true` and `dueBusinessDays = 5` for PIR-required severities; `autoCreate = false` and no due period for the rest.

**PirTag** (org vocabulary): `orgId`, `name`, `createdBy`. Shared by PIR tags and contributing-factor tags.

**ArchiveEntry** (read model, not owned data): `incidentId`, `orgId`, `title`, `type`, `severityKey`, `state`, `serviceIds`, `restricted`, `declaredAt`, `resolvedAt`, `closedAt`, `impactSummary`, `pirId?`, `pirStatus?`, `tags` (PIR + factor tags), `searchVector` (`tsvector`). Built from `incident`/`context`/own events (§6).

### 3.2 Invariants

1. One PIR per incident. Generation is allowed only when the incident is **Resolved** (or already in Post-Incident Review) — metrics need a resolved timestamp (FR-DOC-04).
2. Section keys are unique within a PIR and match the template version used.
3. Only `PUBLISHED` sets `publishedAt`; it is never cleared.
4. Blameless warnings never block any transition (FR-DOC-11, D6).
5. A PIR on a restricted incident is visible only to users for whom `IncidentAccess.canView` is true (FR-DEC-07, NFR-08). This also applies to archive results.
6. Tag names are trimmed, lower-case, 1–40 characters (Design decision: stable values for archive filters and FR-RPT-04 grouping).
7. A section with `aiDraft = true` must be accepted or edited by a person before publish (Design decision: guarantees the "human review" in FR-DOC-09).
8. `submitForReview` needs at least one reviewer; the PIR owner cannot be their own only reviewer (Design decision: a review by the author is not a review).
9. An external export (Confluence, Google Docs, Notion) of a PIR on a restricted incident is allowed only for org Admins and incident members, and only after they confirm a warning that access control leaves Firebreak (decision B8, §3.9).
10. Once an incident is Closed without a PIR (decision C5), no PIR can be generated for it.

### 3.3 PIR status machine

```
           submitForReview            all reviewers APPROVED
  DRAFT ─────────────────► IN_REVIEW ───────────────────────► APPROVED ──publish──► PUBLISHED
    ▲                         │                                  │
    └──── any reviewer CHANGES_REQUESTED / withdraw ◄────────────┘ (edit after approval)
    │
    └──────────── publish (only when policy.reviewRequired = false) ──────────────► PUBLISHED
```

| From | Action | To | Who | Guard |
|------|--------|----|-----|-------|
| — | generate | `DRAFT` | Responder, or auto on resolve | Invariant 1 |
| `DRAFT` | submitForReview(reviewers) | `IN_REVIEW` | Owner or Responder editor | v1; invariant 8 |
| `IN_REVIEW` | review = APPROVED (last pending) | `APPROVED` | Assigned reviewer | All reviewers approved |
| `IN_REVIEW` | review = CHANGES_REQUESTED | `DRAFT` | Assigned reviewer | Other decisions reset to PENDING |
| `IN_REVIEW` | withdraw | `DRAFT` | Owner | |
| `APPROVED` | edit a section | `DRAFT` | Editor | Design decision: approval covers the text that was approved; client warns first |
| `APPROVED` | publish | `PUBLISHED` | Owner or Admin | Invariant 7 |
| `DRAFT` | publish | `PUBLISHED` | Owner or Admin | Only if `reviewRequired = false` (always true in MVP); invariant 7 |
| `PUBLISHED` | amend | `PUBLISHED` | Owner or Admin | Saved as `PirRevision(AMENDMENT)`, audited; incident stays Closed |

Design decision: `PUBLISHED` is terminal. Corrections are amendments, so the incident never has to leave Closed (requirement §4 has no transition out of Closed).

### 3.4 Template format and pre-fill

A template is an ordered list of sections. Each section has a `kind` that decides its pre-fill source. Stored as JSON; `defaultBody` and `guidance` are Markdown.

| `SectionKind` | Pre-filled from (at generation) | Source module |
|---------------|-------------------------------|---------------|
| `SUMMARY` | Title, type, severity, declared/resolved times, last current-state summary | `incident.api`, `context.api` |
| `IMPACT` | Impact summary, affected customers/regions, affected services (names) | `context.api`, `incident.api`, `catalog.api` |
| `TIMELINE` | Timeline entries incl. pinned messages and manual entries | `timeline.api` |
| `PARTICIPANTS` | Participants, roles held, joined/left times | `people.api` |
| `METRICS` | Detected/declared/acknowledged/mitigated/resolved; TTA, TTM, TTR | `timeline.api` |
| `FOLLOW_UP_ACTIONS` | Follow-up actions: title, owner, priority, due, status, tracker link | `actions.api` |
| `CONTRIBUTING_FACTORS` | Renders the structured factor list (v1) | own data |
| `FREE_TEXT` | `defaultBody` (e.g. "What went well", "Root cause") | template |

- Pre-fill is a **snapshot** rendered to Markdown. Design decision: a PIR is a record of what was known at review time; a live view would change after publish.
- Exception: `FOLLOW_UP_ACTIONS` also shows live status from `actions.api` when viewed in the app, because follow-ups stay open after Closed (§4). Exports snapshot the status at export time.
- "Refresh section" re-runs pre-fill. If `editedSincePrefill`, the caller must pass `force = true`.
- New follow-up actions created from the PIR editor are created through `actions.api` (actions owns them).
- Firebreak seeds one default template per org with sections: Summary, Impact, Timeline, Metrics, Participants, Contributing factors, What went well, What went wrong, Follow-up actions. Blameless guidance text (FR-DOC-11) is the `guidance` of cause sections.

### 3.5 Blameless nudges (FR-DOC-11, D6)

- Checked fields: sections with `causeField = true` and every `ContributingFactor.description`.
- Names come from `admin.api` (`Directory`): display name and first+last name of every active org user; cached per org, refreshed on change.
- Match: case-insensitive, whole-word, accent-insensitive. Design decision: single first names alone are not matched in v1 to avoid false positives (e.g. "Will", "Mark") — see §13.
- Output: `BlamelessWarning(fieldRef, matchedText, offset, userId)`. Returned on every save and by a check endpoint; shown inline. Never stored as a blocker; publish proceeds regardless.

### 3.6 Due dates and reminders (FR-DOC-07)

- `dueAt` = incident `resolvedAt` + `dueBusinessDays` business days (Mon–Fri) in the org time zone from `admin.api`. Set when the PIR is created; recomputed if severity changes before publish.
- If no PIR exists yet but policy has a due period, a `PendingPir` row tracks the due date from resolution so the clock starts at resolve, not at generation.
- A scheduled job (every 15 min) sends: one "due soon" reminder `reminderBusinessDaysBefore` before `dueAt`, then "overdue" once at `dueAt` and once per business day after, until published. Sent via `PirReminderSender` SPI; each also publishes `PirDueSoon` / `PirOverdue`.

### 3.7 Archive search (FR-DOC-10)

- Design decision: **PostgreSQL full-text search** (`tsvector` + GIN index, `websearch_to_tsquery`, `english` config) on `ArchiveEntry`. Rationale: PostgreSQL is already the planned store (README); NFR-05 volumes do not need a separate search engine.
- Text indexed with weights: A = incident title, B = PIR summary + tags, C = impact summary + contributing factors, D = other PIR sections.
- Filters: `serviceId[]`, `severityKey[]`, `tag[]`, `from`/`to` (on `declaredAt`), `state[]`, `hasPir`. Sort: relevance (when `q`), else `declaredAt desc`.
- Archive contents: Design decision: incidents in Resolved, Post-Incident Review and Closed by default; Declined/False alarm only when `state` filter asks for it.
- Draft PIR text is searchable only by Responders/Admins; Viewers search only published PIR text (matches §7 visibility).

---

## 4. Module API

### 4.1 Java services (`com.firebreak.pir.api`)

```java
public interface PirService {
  PirView generate(IncidentId incidentId, Optional<PirTemplateId> templateId);   // DRAFT; calls incident to enter PIR state
  Optional<PirView> findByIncident(IncidentId incidentId);
  PirView updateSection(PirId id, String sectionKey, String markdown, long expectedSectionVersion);
  PirView refreshSection(PirId id, String sectionKey, boolean force);
  PirView acceptAiDraft(PirId id, String sectionKey);
  PirView setTags(PirId id, Set<String> tags, long expectedVersion);
  PirView setOwner(PirId id, UserId owner, long expectedVersion);
  ContributingFactorView addFactor(PirId id, String description, Set<String> tags);
  ContributingFactorView updateFactor(PirId id, ContributingFactorId fid, String description, Set<String> tags);
  void removeFactor(PirId id, ContributingFactorId fid);
  PirView submitForReview(PirId id, List<UserId> reviewers, long expectedVersion);
  PirView recordReview(PirId id, ReviewDecision decision, String note);
  PirView withdrawReview(PirId id);
  PirView publish(PirId id, long expectedVersion);                                // calls incident to close
  PirView amend(PirId id, String sectionKey, String markdown, String reason);
}

public interface PirCommentService {            // v1
  PirCommentView add(PirId id, Optional<String> sectionKey, Optional<String> quotedText, Optional<PirCommentId> parent, String body);
  void resolve(PirId id, PirCommentId commentId);
  List<PirCommentView> list(PirId id, boolean includeResolved);
}

public interface PirQuery {                      // for reporting, integrations, context SPI impl
  Optional<PirSummary> byIncident(IncidentId incidentId);
  Page<PirSummary> list(PirFilter filter, PageRequest page);    // status, ownerId, overdue, severity
}

public interface ArchiveSearch {
  Page<ArchiveHit> search(ArchiveQuery query, PageRequest page);
}

public interface BlamelessCheck { List<BlamelessWarning> check(PirId id); }

public interface PirExportService {              // v1
  ExportFile exportFile(PirId id, FileFormat format);            // MARKDOWN, PDF
  ExternalExport exportExternal(PirId id, DocTarget target);     // CONFLUENCE, GOOGLE_DOCS, NOTION
}

public interface PirTemplateService { /* list, get, create, update (new version), archive, setDefault */ }
public interface PirPolicyService   { List<PirPolicy> list(); PirPolicy upsert(PirPolicy policy); }
public interface PirTagService      { List<String> list(); void create(String name); void rename(String from, String to); }
```

Value types in `api`: `PirId`, `PirTemplateId`, `ContributingFactorId`, `PirCommentId`, `PirStatus`, `SectionKind`, `ReviewDecision`, `PirView`, `PirSummary`, `PirMetrics`, `ArchiveQuery`, `ArchiveHit`, `BlamelessWarning`, `FileFormat`, `DocTarget`.

### 4.2 SPIs declared (`com.firebreak.pir.api.spi`, implemented by `integrations`, common §3.4)

```java
public interface PirDocExporter {                // FR-DOC-08, v1
  DocTarget target();                            // CONFLUENCE, GOOGLE_DOCS or NOTION
  ExternalDocRef export(OrgId org, PirExportDocument doc, Optional<ExternalDocRef> previous); // create or update the same page
}

public interface PirReminderSender {             // FR-DOC-07, v1
  void send(OrgId org, UserId recipient, PirReminder reminder);  // kind DUE_SOON / OVERDUE, incident title, dueAt, link
}

public interface PirNarrativeDrafter {           // FR-DOC-09, Later
  NarrativeDraft draft(OrgId org, IncidentId incident, List<TimelineEntryRef> timeline); // implementation may read channel history itself
}
```

`PirExportDocument` is the PIR already rendered to Markdown plus title and metadata; implementations convert to their target format. When no implementation is present for a target, the export option is hidden.

### 4.3 SPI implemented by pir

- `context.api.spi.PastIncidentSource` (declared by `context`, v1) — pir implements `findSimilar(...)` in `pir.internal` from `ArchiveEntry` + published PIRs to feed FR-CTX-08: same org, Resolved / PIR / Closed, last 12 months, filtered by `IncidentAccess.canView(viewer)`; returns score, match reasons, PIR summary and link.

### 4.4 Calls made into other modules' `api`

| Module | Call | Why |
|--------|------|-----|
| `incident` | `IncidentQueryService.get`, `IncidentAccess.canView/canEdit`, `SeverityService.list`, `IncidentLifecycleService.startReview(id)`, `IncidentLifecycleService.close(id)` | Data, access, lifecycle (§4) |
| `context` | `ImpactService.get`, `CurrentStateService.current` (or `ContextSnapshotService.snapshot`) | SUMMARY / IMPACT pre-fill |
| `timeline` | `TimelineQueries.listAll(incidentId, filter)`, `KeyTimestampQueries.get(incidentId)` | TIMELINE / METRICS pre-fill (metrics are owned by timeline, common §3.1) |
| `people` | `ParticipantService.list(incidentId)`, `RoleAssignmentService.history(incidentId)`, `RoleAssignmentService.holderOf(incidentId, "IC")` | PARTICIPANTS pre-fill, default owner |
| `actions` | `ActionQuery.list(incidentId, kind=FOLLOW_UP)`, `ActionService.createFollowUp(...)` | FOLLOW_UP_ACTIONS |
| `catalog` | `ServiceCatalog.findAll(org, ids)` | Service names in pre-fill and archive filters |
| `admin` | `Directory`, `OrgSettingsQuery.settings()` (time zone, working days), `AccessPolicy.roleOf` | Blameless names, business days, RBAC |

---

## 5. Events published (`com.firebreak.pir.api.events`)

All implement `IncidentEvent` (`orgId`, `incidentId`, `actor`, `occurredAt`) plus the fields below. Every change also publishes a common `AuditEvent` (NFR-07).

| Event | Extra fields | Timeline? | Pushed to clients |
|-------|--------------|-----------|-------------------|
| `PirCreated` | `pirId`, `templateId`, `ownerId`, `dueAt?` | Yes | Yes |
| `PirOwnerChanged` | `pirId`, `fromOwner`, `toOwner` | Yes | Yes |
| `PirSectionEdited` | `pirId`, `sectionKey`, `sectionVersion`, `editorId` | No | Yes (v1 co-editing) |
| `PirCommentAdded` | `pirId`, `commentId`, `sectionKey?`, `authorId` | No | Yes |
| `PirSubmittedForReview` | `pirId`, `reviewerIds` | Yes | Yes |
| `PirReviewRecorded` | `pirId`, `reviewerId`, `decision` | Yes | Yes |
| `PirStatusChanged` | `pirId`, `from`, `to` | No (specific events cover it) | Yes |
| `PirPublished` | `pirId`, `severityKey`, `serviceIds`, `tags`, `factorTags`, `dueAt?`, `publishedAt`, `withinDue?` | Yes | Yes |
| `PirAmended` | `pirId`, `sectionKey`, `reason` | Yes | Yes |
| `PirDueSoon` | `pirId?`, `ownerId?`, `dueAt` | No | No |
| `PirOverdue` | `pirId?`, `ownerId?`, `dueAt`, `businessDaysOverdue` | No | No |
| `PirExported` | `pirId`, `format` or `target`, `externalUrl?` | No | No |
| `ContributingFactorsChanged` | `pirId`, `factorTags` | No | Yes |

`PirPublished` carries what `reporting` needs for the §10 SLA metric and FR-RPT-04 without calling back.

---

## 6. Events consumed

| Event (from) | Action |
|--------------|--------|
| `IncidentDeclared` (incident) | Create `ArchiveEntry`. |
| `IncidentStateChanged` → Resolved (incident) | Set `resolvedAt`; start due clock (`PendingPir`) if policy has a due period; if `policy.autoCreate`, generate the PIR as `SystemActor("pir")`. |
| `IncidentStateChanged` → Closed / Declined / reopened (incident) | Update archive state; on reopen, stop the due clock (restart on next resolve). |
| `IncidentSeverityChanged` (incident) | Update archive; recompute `dueAt` if not published. |
| `IncidentDetailsUpdated` (title, type) (incident) | Update archive. |
| `AffectedServicesChanged` (incident) | Update archive `serviceIds`. |
| `IncidentVisibilityChanged` (incident) | Update `restricted` flag on archive entry. |
| `ImpactSummaryUpdated` (context) | Update archive text so incidents without a PIR are still text-searchable. |
| `KeyTimestampsUpdated` (timeline) | If the PIR is not published, mark the METRICS section as stale and offer "Refresh" (pre-fill stays a snapshot). |
| `UserCreated` / `UserUpdated` / `UserDeactivated` (admin) | Refresh blameless name cache. |
| `RetentionPolicyChanged` (admin) | Apply org retention to PIRs and archive entries (NFR-11). |

Event names match the owning specs (common §3.8). A rebuild job can regenerate `ArchiveEntry` from `incident.api` and `context.api`.

---

## 7. REST API

Base `/api/v1` (common §3.6). Roles: **V** = Viewer, **R** = Responder, **A** = Admin. Every incident-scoped call also checks `IncidentAccess` (restricted incidents). People paged into the incident can act as R without a seat (FR-ADM-06).

| Method | Path | Role | Notes |
|--------|------|------|-------|
| GET | `/incidents/{id}/pir` | V (published only), R | PIR with sections, tags, factors, reviewers, metrics, `blamelessWarnings` |
| POST | `/incidents/{id}/pir` | R | Generate; body `{templateId?}`; 409 if one exists or incident not Resolved |
| PUT | `/incidents/{id}/pir/sections/{key}` | R | `{markdown}`, `If-Match: <sectionVersion>`; 409 on conflict; returns warnings |
| POST | `/incidents/{id}/pir/sections/{key}/refresh` | R | `{force}` |
| POST | `/incidents/{id}/pir/sections/{key}/accept-ai-draft` | R | Later |
| PUT | `/incidents/{id}/pir/tags` | R | `{tags[]}` |
| PUT | `/incidents/{id}/pir/owner` | R | `{userId}` |
| POST | `/incidents/{id}/pir/contributing-factors` | R | v1 |
| PUT / DELETE | `/incidents/{id}/pir/contributing-factors/{fid}` | R | v1 |
| GET / POST | `/incidents/{id}/pir/comments` | R | v1 |
| POST | `/incidents/{id}/pir/comments/{cid}/resolve` | R | v1 |
| POST | `/incidents/{id}/pir/review` | R (owner/editor) | v1; `{reviewerIds[]}` → IN_REVIEW |
| POST | `/incidents/{id}/pir/review/decision` | R (assigned reviewer) | v1; `{decision, note}` |
| POST | `/incidents/{id}/pir/review/withdraw` | R (owner) | v1 |
| POST | `/incidents/{id}/pir/publish` | R (owner) or A | `If-Match: <version>`; closes incident |
| POST | `/incidents/{id}/pir/amendments` | R (owner) or A | `{sectionKey, markdown, reason}` |
| GET | `/incidents/{id}/pir/revisions` | R | |
| GET | `/incidents/{id}/pir/blameless-check` | R | v1 |
| GET | `/incidents/{id}/pir/export?format=markdown\|pdf` | V (published), R | v1; file download |
| POST | `/incidents/{id}/pir/exports` | R | v1; `{target: CONFLUENCE\|GOOGLE_DOCS}` → `{externalUrl}` |
| POST | `/incidents/{id}/pir/ai-draft` | R | Later; `{sectionKey}` |
| GET | `/pirs?status=&ownerId=&overdue=&severity=` | R | Review queue / "my PIRs" |
| GET | `/archive/incidents?q=&serviceId=&severity=&tag=&from=&to=&state=&hasPir=&page=&size=` | V | FR-DOC-10 |
| GET / POST | `/pir/templates` | GET R, POST A | |
| GET / PUT / DELETE | `/pir/templates/{tid}` | GET R, PUT/DELETE A | DELETE archives |
| GET / PUT | `/pir/policies` | GET R, PUT A | v1; list of per-severity policies |
| GET / POST | `/pir/tags` | GET V, POST R | Org tag vocabulary |
| PUT | `/pir/tags/{name}` | A | Rename / merge |

Viewer note — Design decision: Viewers (stakeholders) read published PIRs only; drafts may contain unreviewed or sensitive text.

---

## 8. Frontend (`frontend/apps/web/src/features/pir/`)

| Route | Page | Content |
|-------|------|---------|
| `/reviews` | `PirPage` (replaces placeholder) | Tabs: "My PIRs", "Awaiting my review", "Overdue" (v1), from `GET /pirs` |
| `/reviews/archive` | `ArchiveSearchPage` | Search box, `ArchiveFilters` (service, severity, tag, date range, state), `ArchiveResultList` with highlights, pagination; filters kept in the URL |
| `/incidents/:id/pir` | `PirEditorPage` | Full PIR editor; "Generate PIR" button with template picker when none exists |
| Admin settings (rendered by admin area) | `PirTemplatesSettings`, `PirPolicySettings`, `PirTagsSettings` | Template section editor; per-severity due days / review required / auto-create |

Editor components:

| Component | Purpose |
|-----------|---------|
| `PirHeader` | Title, `PirStatusBadge`, `DueDateBadge` (due soon / overdue), owner picker, primary action (Submit / Approve / Publish) |
| `SectionEditor` | Markdown editor + preview per section; shows template `guidance`; "Refresh from incident" button |
| `PresenceIndicator` | v1: who is viewing/editing which section (from pushed `PirSectionEdited`) |
| `ContributingFactorsPanel` | v1: add/edit factors with `TagPicker` |
| `BlamelessWarnings` | v1: inline highlight + side list; text "Warning only — you can still publish"; icon + text, not colour alone (NFR-10) |
| `CommentsSidebar` | v1: threaded comments anchored to a section, resolve |
| `ReviewPanel` | v1: reviewers, decisions, notes |
| `MetricsCard`, `FollowUpActionsList` | Metrics snapshot; live follow-up statuses, "Add follow-up action" |
| `ExportMenu` | v1: Markdown, PDF, and Confluence / Google Docs when connected |
| `AiDraftBanner` | Later: "AI draft — review before publishing" on each AI section, with Accept |
| `PublishDialog` | Confirms publish, states that it closes the incident, lists open blameless warnings (non-blocking) |

Mobile-responsive (NFR-09); read view of a published PIR works on phone.

---

## 9. Dependencies (common §3.2)

| Module | Why |
|--------|-----|
| `common` | Ids, `IncidentEvent`, `AuditEvent`, `RequestContext`, errors |
| `admin` | RBAC, user names for blameless nudges, org time zone |
| `catalog` | Service names for pre-fill and archive filters |
| `incident` | Incident data, access checks, severities, PIR/Closed transitions, archive events |
| `people` | Participants and IC for pre-fill and default owner |
| `context` | Impact and current-state summary; `PastIncidentSource` SPI to implement |
| `actions` | Follow-up actions list and creation |
| `timeline` | Timeline entries, key timestamps, TTA/TTM/TTR |

Not depended on: `comms`, `statuspage`, `reporting`, `integrations`, `app`. `integrations` depends on pir to implement its SPIs.

---

## 10. Non-functional requirements

| NFR | How pir meets it |
|-----|------------------|
| NFR-02 Degraded mode | Editing, publishing and archive work with no integration up. External export and reminder failures are retried and shown to the user; they never block publish. |
| NFR-03 Latency | Section edits and comments reach other viewers < 2 s (pushed events). Design decision: archive search p95 < 2 s, matching the incident-page target. |
| NFR-05 Scale | Archive indexed with GIN; per-section locking keeps many editors on one PIR conflict-free across sections. |
| NFR-06 Security | Exports go through `integrations`, which holds credentials in KMS; pir stores no external credentials. |
| NFR-07 Audit | `AuditEvent` with before/after for every change; `PirRevision` history; amendments after publish recorded. |
| NFR-08 Privacy | Restricted-incident checks on every endpoint and in archive results. |
| NFR-09 / NFR-10 | Responsive editor; WCAG 2.1 AA; warnings use text + icon. |
| NFR-11 Retention | PIRs, revisions and comments retained indefinitely unless the org retention policy removes the incident. |

---

## 11. Phasing (requirement §9)

| Phase | Delivered |
|-------|-----------|
| **MVP** | Default + admin-configurable templates; generate with full pre-fill; single-editor editing with per-section optimistic locking; PIR tags; `DRAFT → PUBLISHED`; publish closes incident; owner; revisions; archive search (PostgreSQL FTS); events `PirCreated`, `PirSectionEdited`, `PirPublished`, `PirAmended`, `PirOwnerChanged`. |
| **v1** | Live co-editing (presence + pushed section updates), comments, contributing factors + tagging, review workflow (`IN_REVIEW`, `APPROVED`), per-severity policy, due dates and reminders, Markdown/PDF/Confluence/Google Docs exports, blameless nudges, `PastIncidentSource` for FR-CTX-08. |
| **Later** | AI-drafted narrative (FR-DOC-09) via `PirNarrativeDrafter`; data for recurring-cause analysis (FR-RPT-04) is already in `PirPublished`. |

---

## 12. Acceptance criteria

**Generation and pre-fill (MVP)**
1. Generating a PIR for a Resolved incident creates one `DRAFT` with all template sections; a second generate returns 409.
2. Generating for an incident not yet Resolved returns 409.
3. Pre-filled sections contain: impact summary and affected service names; every timeline entry (incl. pinned and back-dated) in time order; every participant with roles; TTA/TTM/TTR equal to `timeline.api` values; every follow-up action with owner and status.
4. Generating moves the incident to Post-Incident Review via `incident.api`.
5. Refreshing an edited section without `force` returns 409; with `force` it overwrites.
6. Editing a template after generation does not change existing PIRs.

**Editing and workflow**
7. Two users saving the same section with the same `If-Match` version: first succeeds, second gets 409. Saving different sections never conflicts.
8. (v1) With `reviewRequired = true`, publishing a `DRAFT` returns 409; with all reviewers APPROVED it succeeds.
9. (v1) One CHANGES_REQUESTED returns the PIR to `DRAFT` and resets other decisions.
10. Publishing sets `publishedAt`, publishes `PirPublished`, and the incident becomes Closed in the same transaction; if `incident` refuses, the PIR stays unpublished.
11. Editing a published PIR creates an amendment revision and the incident stays Closed.
12. A Viewer gets 404 for a draft PIR and 200 for a published one; a non-member gets 404 for any PIR on a restricted incident.

**Blameless nudges (v1)**
13. A contributing factor containing an active org user's full name returns a warning with the matched text; publish still succeeds.
14. A name in a non-cause section produces no warning.

**Due dates and reminders (v1)**
15. SEV1 resolved Friday 16:00 with `dueBusinessDays = 5` gets `dueAt` the next Friday 16:00 (org time zone).
16. One DUE_SOON reminder is sent per PIR; OVERDUE is sent at `dueAt` and once per business day after until published; none after publish.
17. `PirPublished.withinDue` is true iff `publishedAt ≤ dueAt`.

**Exports (v1)**
18. Markdown export contains every section in template order; PDF renders the same content.
19. Confluence export with an existing `ExternalDocRef` updates the same page, not a new one; failure returns an error and leaves the PIR unchanged.

**Archive (MVP)**
20. Search by text matches words in incident title, impact summary and published PIR text; filters by service, severity, tag and date combine with AND.
21. Restricted incidents never appear in results for non-members; drafts' text is not matched for Viewers.

**AI draft (Later)**
22. AI-drafted sections show the draft banner; publishing with an unaccepted AI section returns 409 naming the section.

---

## 13. Open questions and assumptions

| # | Item |
|---|------|
| OQ-1 | Resolved: `incident.api.IncidentLifecycleService` exposes `startReview(id)` (Resolved → Post-Incident Review) and `close(id)` (→ Closed); pir calls them on generate and publish. |
| OQ-2 | **Incidents that never get a PIR** (e.g. low severity with `autoCreate = false`): how do they reach Closed? Proposal: `incident` offers "Close without PIR" itself. Needs a decision in the incident spec. |
| OQ-3 | **Reopen while in Post-Incident Review.** §4 allows reopen only from Resolved. If reopen from PIR state is allowed, the draft PIR stays and can be refreshed; `incident` must decide. |
| OQ-4 | Resolved: `context` declares `context.api.spi.PastIncidentSource` and pir implements it (§4.3; context §4.2). |
| OQ-5 | **Timeline noise.** Common §3.3 says every incident event implements `IncidentEvent` so timeline records it. `PirSectionEdited`, `PirCommentAdded`, `PirStatusChanged`, `ContributingFactorsChanged` should not appear on the timeline; timeline needs an opt-out list or marker. |
| OQ-6 | **Live co-editing depth (v1).** This spec uses section-level locking plus pushed updates. True same-paragraph co-editing would need a CRDT (e.g. Yjs) and a WebSocket channel in `app`. Decide if section-level is enough. |
| OQ-7 | **Business-day calendar.** Holidays are not covered; Mon–Fri in org time zone assumed. |
| OQ-8 | **First-name matching** for blameless nudges is off to avoid false positives; confirm with product. |
| OQ-9 | Resolved: `integrations` implements `PirNarrativeDrafter` (FR-DOC-09) and supplies channel history itself (common §3.9). |
| OQ-10 | **Exporting restricted PIRs** to Confluence/Google Docs moves data outside Firebreak access control (NFR-08). Should it be Admin-only or blocked? |
| OQ-11 | Resolved: `DocTarget.NOTION` added in v1 alongside Confluence and Google Docs, because §6 lists Notion as a v1 (S) Docs integration; `integrations` implements it with the same `PirDocExporter` contract. |
| A-1 | Event and API names for `incident`, `context`, `timeline`, `people`, `actions`, `admin` in §4.4 and §6 match those modules' specs (reconciled). |
| A-2 | `integrations` implements `PirDocExporter`, `PirReminderSender`, `PirNarrativeDrafter` and resolves the owner's contact channels via `admin.api`. |
| A-3 | `reporting` computes the §10 PIR-within-SLA metric from `PirCreated` (`dueAt`) and `PirPublished` (`dueAt`, `publishedAt`, `withinDue`); unpublished past-due PIRs count as misses (reporting §3.4), so `PirOverdue` is not needed there. |
| A-4 | `app` relays events marked "Pushed to clients" in §5 to viewers of the PIR (NFR-03). |
