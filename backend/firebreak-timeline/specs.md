# firebreak-timeline — Module Spec

**Module:** `firebreak-timeline` (`com.firebreak.timeline`)
**Source:** `requirement.md` v0.3, `backend/firebreak-common/specs.md` (cross-module contracts), `README.md`
**Status:** Draft

Upstream event names used below match the owning modules' specs (`incident`, `people`, `context`, `comms`, `statuspage`, `actions`); the owner's spec is the source of truth (common §3.8).

---

## 1. Purpose and scope

The timeline is the single, ordered record of what happened during an incident, captured as the work happens (§1 problem 5, G5). It is the main input to the PIR (FR-DOC-05) and to later AI summaries (FR-CTX-09, FR-DOC-09, FR-COM-09).

**In scope**

- `TimelineEntry` storage, ordering, paging and filtering.
- Automatic entries from every `IncidentEvent` published by other modules (FR-DOC-01).
- Pinned chat messages, handed in by `integrations` (FR-DOC-02).
- Manual entries, including back-dated ones (FR-DOC-02).
- Editing and annotating entries, with originals kept in the audit log (FR-DOC-03, NFR-07).
- Key timestamps and the computed TTA / TTM / TTR per incident (FR-DOC-04).
- Read API for `pir` and `reporting`; publishing timeline events for real-time push (NFR-03).

**Out of scope**

- Writing incident state, severity or lifecycle timestamps (owned by `incident`).
- Talking to Slack or any chat tool (owned by `integrations`, common §3.4).
- Mirroring timeline entries into the incident's Slack channel. Not built (decision G1): the channel already shows its own messages, and key changes reach Slack through `integrations`' own listeners.
- The WebSocket/SSE transport (owned by `firebreak-app`, common §3.6).
- The audit log store (owned by `admin`); timeline only publishes `AuditEvent`s.
- MTTx trends across incidents (FR-RPT-02, owned by `reporting`), PIR documents (`pir`), AI summaries (`context`, `comms`, `pir`).

---

## 2. Requirements covered

| ID | Summary | Pri | Phase |
|----|---------|-----|-------|
| FR-DOC-01 | Automatic timeline of state, severity, role changes, pages, updates, actions, evidence, alert events, with timestamp and actor | M | MVP |
| FR-DOC-02 | Pin chat messages (emoji reaction / message action); manual entries incl. back-dated | M | MVP |
| FR-DOC-03 | Edit/annotate entries; originals retained in audit log | M | MVP |
| FR-DOC-04 | Key timestamps detected / declared / acknowledged / mitigated / resolved; TTA, TTM, TTR | M | MVP |
| FR-COM-08 | Every update recorded on the timeline with author and audience | M | MVP |
| FR-CTX-06 | Attached evidence is added to the timeline | M | MVP |
| FR-DEC-07, NFR-08 | Restricted incidents: timeline visible only to members, enforced at API level | M | MVP |
| FR-DOC-05 | Supplies timeline + metrics to the PIR pre-fill | M | MVP |
| FR-ACT-03 | Actions linked to timeline events | S | v1 |
| FR-RPT-02 | Supplies per-incident TTA/TTM/TTR to `reporting` for MTTx trends | S | v1 |
| FR-CTX-09, FR-DOC-09, FR-COM-09 | Timeline as input to AI catch-up, AI PIR, AI update drafts | C | Later |

---

## 3. Domain model

### 3.1 `TimelineEntry` (aggregate)

| Attribute | Type | Notes |
|-----------|------|-------|
| `id` | `TimelineEntryId` (UUID, in `timeline.api`) | |
| `orgId`, `incidentId` | `OrgId`, `IncidentId` | From common. |
| `sequence` | `long` | Per-incident, strictly increasing, assigned at insert. Tie-breaker and push cursor. |
| `type` | `TimelineEntryType` | `STATE_CHANGE, SEVERITY_CHANGE, ROLE_CHANGE, PAGE, UPDATE, ACTION, NOTE, EVIDENCE, ALERT, PINNED_MESSAGE, OTHER` (§8 data model + FR-DOC-01/02). |
| `origin` | `AUTOMATIC \| MANUAL \| PINNED` | How the entry was created. |
| `occurredAt` | `Instant` | When it happened. Automatic: the source event's `occurredAt()`. Pinned: the chat message's post time. Manual: user-given (back-datable), default now. |
| `recordedAt` | `Instant` | When timeline stored it. Never changes. |
| `actor` | `Actor` (common) | Who did it: `UserActor`, `SystemActor` or `IntegrationActor`. |
| `title` | `String` ≤ 200 | One-line human summary, generated for automatic entries. |
| `body` | `String` ≤ 10,000, nullable | Free text (manual note, pinned message text, update body excerpt). |
| `payload` | JSON ≤ 16 KB | Type-specific structured data (§3.3). Never edited. |
| `sourceEvent` | `String`, nullable | Fully qualified class name of the upstream event (automatic only). |
| `dedupeKey` | `String`, nullable | Automatic: hash of source event; pinned: `source:channel:messageId`. Unique per incident. |
| `backdated` | `boolean` | True when origin is MANUAL and `occurredAt < recordedAt − 60 s`. |
| `relatedActionIds` | `Set<ActionId>` | Links to actions (FR-ACT-03, v1). Timeline is the only owner of this link; each id is checked through `actions.api` to exist in the same incident. |
| `annotations` | `List<Annotation>` | `id, author (UserId), text ≤ 2,000, createdAt, editedAt`. |
| `retracted` | `boolean` + `retractedBy`, `retractedAt`, `reason` | Soft removal; manual and pinned entries only. |
| `editedAt`, `editedBy`, `version` | | `version` for optimistic locking. |

**Invariants**

| # | Rule |
|---|------|
| T1 | Display order is `occurredAt ASC, sequence ASC`. A back-dated entry is inserted in place, not appended. |
| T2 | `recordedAt`, `sequence`, `origin`, `type`, `actor`, `sourceEvent` and `payload` never change after insert. **One exception — redaction (NFR-08):** on `EvidenceRedacted` with mode `REMOVED`, the EVIDENCE entry's `label`, `url` and generated `title` are replaced with "Redacted evidence" and `redacted=true` is set in the payload. Mode `PARTIAL` changes nothing, because timeline never holds evidence content. |
| T3 | Editable fields: `title`, `body` (all origins); `occurredAt` (MANUAL only). Automatic and pinned `occurredAt` mirror the source fact and cannot be changed. |
| T4 | Every create, edit, annotation and retraction publishes an `AuditEvent` with before/after JSON, so original values are kept (FR-DOC-03, NFR-07). A redaction publishes an `AuditEvent` with who, when, `evidenceId` and reason only — never the removed values, or the audit log would keep the PII. *Design decision:* privacy redaction overrides "originals retained" for that one field set; this matches context's rule (context spec §3.6). |
| T5 | Automatic entries cannot be retracted; they record facts owned by other modules. |
| T6 | Manual `occurredAt` must be ≤ now + 1 min (no future entries). No lower bound; entries before `detectedAt` are allowed (e.g. the deploy that caused it). |
| T7 | `(incidentId, dedupeKey)` is unique: a redelivered event or a repeated pin creates no duplicate (Spring Modulith may redeliver, common §3.3). |
| T8 | Manual entries are always type `NOTE`. Users cannot hand-create `STATE_CHANGE` etc. (those come from the owning module). |

**Design decision:** keep `occurredAt` and `recordedAt` separate — the PIR needs true event order, while auditors need to see that an entry was added later.

### 3.2 `KeyTimestamps` (one per incident)

| Attribute | Source | Notes |
|-----------|--------|-------|
| `detectedAt` | `incident` (raw, read via `incident.api`) | Alert/triage time; equals `declaredAt` for manual declarations. |
| `declaredAt` | `incident` | |
| `acknowledgedAt` | derived by timeline | The first human acknowledgement (decision C7). **Manual declaration:** `declaredAt` (the declaration itself counts). **Alert-promoted incident:** the earlier of the first `PageAcknowledged` and `declaredAt` when a `UserActor` promoted the triage item. A promotion by a `SystemActor` does not count; then only a page ack sets it. |
| `mitigatedAt` | `incident` | |
| `resolvedAt` | `incident` | Cleared by incident on re-open (§4). |
| `tta`, `ttm`, `ttr` | computed by timeline | `acknowledgedAt − detectedAt`, `mitigatedAt − detectedAt`, `resolvedAt − detectedAt`. `null` while the end point is missing. |
| `updatedAt` | | |

**Design decision — who owns what:** `incident` owns the raw lifecycle timestamps (common §3.1); timeline **reads** them from `incident.api` on every lifecycle event and never re-derives them, so there is one truth for state times. Timeline **owns** `acknowledgedAt` and the three durations because acknowledgement comes from `people` (pages), and `incident` may not depend on `people` (common §3.2); timeline is the only allowed module that sees both.

**Design decision:** durations are measured from `detectedAt`, because §10 and the glossary treat MTTA/MTTM/MTTR as the whole response time, starting before declaration.

**Decision C7:** a human declaring or promoting a triage item counts as acknowledgement, since many pages are acknowledged in the on-call tool outside Firebreak (D2) and would otherwise leave TTA empty.

Declined incidents, and incidents whose latest resolution is flagged false alarm (decision C3, `falseAlarm` on `IncidentStateChanged` to Resolved), keep their timestamps but are flagged `excludedFromMetrics = true`. Re-opening clears the flag; the next resolution sets it again from its own `falseAlarm` value.

### 3.3 Payload shapes (per type)

| Type | Payload fields |
|------|----------------|
| STATE_CHANGE | `fromState`, `toState`, `reason?`, `falseAlarm` (bool, only on a change to Resolved; decision C3) |
| SEVERITY_CHANGE | `fromSeverity`, `toSeverity`, `reason?` |
| ROLE_CHANGE | `role`, `fromUserId?`, `toUserId`, `handoverNote?` |
| PAGE | `pageId`, `target` (user/team/service id), `channel`, `status` (SENT/ACKNOWLEDGED), `acknowledgedBy?` |
| UPDATE | `updateId`, `audience` (INTERNAL / EXTERNAL), `author`, `excerpt` (≤ 500 chars) — FR-COM-08 |
| ACTION | `actionId`, `kind` (LIVE/FOLLOW_UP), `actionTitle`, `fromStatus?`, `toStatus`, `ownerId?` |
| EVIDENCE | `evidenceId`, `kind` (graph/log/screenshot/link), `label`, `url` (link only, never file content), `redacted` (bool) |
| ALERT | `alertId`, `source`, `alertTitle`, `state` (FIRING/RESOLVED), `dashboardUrl?` |
| PINNED_MESSAGE | `source` (slack), `channelId`, `messageId`, `permalink`, `authorUserId?`, `authorDisplayName` |
| NOTE | auto: `subject` (hypothesis / current-state / update-overdue / component-state), ids, new values (update-overdue: `dueAt`); manual: empty |
| OTHER | `eventType`, `raw` (event serialised to JSON) |

---

## 4. Module API (`com.firebreak.timeline.api`)

```java
// Commands (web, public API, integrations). Actor taken from RequestContext unless given.
public interface TimelineService {
  TimelineEntryView addManualEntry(IncidentId id, AddManualEntry cmd);       // title, body, occurredAt?
  TimelineEntryView pinMessage(PinMessage cmd);                              // called by integrations
  void unpinMessage(UnpinMessage cmd);                                       // reaction removed -> retract
  TimelineEntryView editEntry(IncidentId id, TimelineEntryId e, EditEntry cmd, long expectedVersion);
  AnnotationView annotate(IncidentId id, TimelineEntryId e, String text);
  void retractEntry(IncidentId id, TimelineEntryId e, String reason);
  void linkAction(IncidentId id, TimelineEntryId e, ActionId action);        // v1, FR-ACT-03
  void unlinkAction(IncidentId id, TimelineEntryId e, ActionId action);      // v1, FR-ACT-03
}

// Reads for pir, reporting, app. In-process callers enforce their own access checks.
public interface TimelineQueries {
  TimelinePage list(IncidentId id, TimelineFilter filter, PageRequest page); // cursor paging
  List<TimelineEntryView> listAll(IncidentId id, TimelineFilter filter);     // full ordered list, for PIR
  Optional<TimelineEntryView> get(IncidentId id, TimelineEntryId e);
  List<TimelineEntryView> linkedTo(IncidentId id, ActionId action);         // v1, FR-ACT-03
}

public interface KeyTimestampQueries {
  KeyTimestamps get(IncidentId id);
  List<KeyTimestamps> findResolvedBetween(OrgId org, Instant from, Instant to); // reporting, FR-RPT-02
  KeyTimestampPage page(OrgId org, Optional<String> cursor, int size);          // v1, bulk read for reporting rebuild (decision H4)
}
```

- `PinMessage(orgId, incidentId, source, channelId, messageId, permalink, text, postedAt, author: UserId|displayName, pinnedBy: Actor)`. `integrations` maps channel → incident and Slack user → `UserId` before calling.
- `TimelineFilter`: `types`, `origins`, `from`, `to`, `includeRetracted` (default false), `includeOther` (default false), `changedSince`.
- **SPIs declared:** none. Timeline needs no external system.
- **SPIs implemented:** `context.api.spi.TimelineDigestSource` (`String digest(IncidentId, Instant upTo)`) for AI catch-up (FR-CTX-09, Later). Comms needs no timeline SPI: its `UpdateDraftAssistant` is implemented by `integrations`, which reads `TimelineQueries` directly.

---

## 5. Events published (`com.firebreak.timeline.api.events`)

All implement `IncidentEvent` (common §3.3). Every one is also marked **pushed** to viewers via the `firebreak-app` relay (NFR-03).

| Event | Fields (besides `orgId, incidentId, actor, occurredAt`) | Consumers |
|-------|------------------------------------------------------|-----------|
| `TimelineEntryAdded` | `entryId, sequence, type, origin, entryOccurredAt, title, backdated` | app relay |
| `TimelineEntryEdited` | `entryId, version, changedFields` | app relay |
| `TimelineEntryAnnotated` | `entryId, annotationId` | app relay |
| `TimelineEntryRetracted` | `entryId, reason` | app relay |
| `KeyTimestampsUpdated` | `detectedAt, declaredAt, acknowledgedAt, mitigatedAt, resolvedAt, tta, ttm, ttr, excludedFromMetrics` | app relay, pir, reporting |

Plus one `AuditEvent` (common) per change, `entityType = "TimelineEntry"` or `"KeyTimestamps"`.

**Rule:** every timeline event returns `timelineVisible() = false` (common `IncidentEvent`, decision G2), so timeline never records itself (no loop). No module-name ignore list is kept.

---

## 6. Events consumed

### 6.1 Generic recording

One `@ApplicationModuleListener` on `IncidentEvent`. It first skips any event whose `timelineVisible()` is `false` (decision G2): no entry, no unmapped-event counter. Owners use this for events that are not incident history, e.g. PIR editing events (`PirSectionEdited`, `PirCommentAdded`, `PirStatusChanged`, `ContributingFactorsChanged`), comms reminders (`UpdateReminderSent`, decision E5) and timeline's own events. For every other event, a registry of internal `EntryMapper<E>` beans turns each known event class into an entry; anything else falls to the **unknown-event rule**.

| Upstream event (assumed) | Owner | Entry type | Title example | Key-timestamp effect |
|--------------------------|-------|------------|---------------|----------------------|
| `IncidentDeclared` | incident | STATE_CHANGE | "Incident declared, SEV2" | refresh detected/declared; may set acknowledged |
| `IncidentStateChanged` | incident | STATE_CHANGE | "Investigating → Mitigated"; on a false-alarm resolution "Mitigated → Resolved (false alarm)" with a *False alarm* badge (decision C3) | refresh mitigated/resolved (re-read incident); set `excludedFromMetrics` from `falseAlarm` |
| `IncidentSeverityChanged` | incident | SEVERITY_CHANGE | "SEV3 → SEV1" | — |
| `KeyTimestampsCorrected` | incident | STATE_CHANGE | "Mitigated time corrected 10:40 → 10:35" | refresh from `incident.api`, recompute |
| `AlertsLinked` | incident | ALERT | "Alert linked: HighErrorRate (Grafana)" | — |
| `AlertStateChanged` | incident | ALERT | "Alert resolved: HighErrorRate" | — |
| `RoleAssigned` | people | ROLE_CHANGE | "Ana is Incident Commander" | — |
| `RoleHandedOver` | people | ROLE_CHANGE | "IC handed over Ana → Raj" (+ note) | — |
| `PageDispatched` | people | PAGE | "Paged payments on-call via PagerDuty" | — |
| `PageAcknowledged` | people | PAGE | "Raj acknowledged page" | may set acknowledged |
| `StatusUpdatePublished` | comms | UPDATE (INTERNAL) | "Internal update posted" | — |
| `UpdateOverdue` | comms | NOTE (auto) | "Stakeholder update overdue (due 10:30)" — shows process gaps for the PIR (decision E5) | — |
| `PublicUpdatePublished` | statuspage | UPDATE (EXTERNAL) | "Status page update: Identified" | — |
| `ComponentStateChanged` (only when `incidentId` is set) | statuspage | NOTE (auto) | "Status page: Checkout → Major outage" | — |
| `ActionCreated` | actions | ACTION | "Action: Roll back v4.2 (owner Raj)" | — |
| `ActionStatusChanged` | actions | ACTION | "Action done: Roll back v4.2" | — |
| `EvidenceAttached` | context | EVIDENCE | "Evidence: p99 latency graph" | — |
| `HypothesisStatusChanged` | context | NOTE (auto, v1) | "Hypothesis ruled out: DB failover" | — |
| `CurrentStateUpdated` | context | NOTE (auto) | "Current state updated" | — |

`ComponentStateChanged` is a `DomainEvent` (not an `IncidentEvent`), so it has its own small listener that ignores events with a null `incidentId`.

**Design decision:** hypothesis and current-state events map to `NOTE` with `origin = AUTOMATIC` rather than adding new types, keeping the type list to the requirement (§8, FR-DOC-01).

### 6.2 Unknown-event rule

| Step | Behaviour |
|------|-----------|
| 1 | Any `IncidentEvent` with no mapper is stored as type `OTHER`, title = humanised class name (e.g. "Participant joined"), payload = event as JSON. |
| 2 | Actor and `occurredAt` come from the `IncidentEvent` contract, so FR-DOC-01 ("timestamp and actor") still holds. |
| 3 | Counter `timeline.unmapped_events{eventType}` and one WARN log per class per start, so missing mappers are noticed. |
| 4 | `OTHER` entries are hidden by default in the UI and API (`includeOther=false`) but always included in `listAll` for PIR when asked. |

**Design decision:** record rather than drop, so FR-DOC-01 "every" is never silently broken by a new upstream event; hide by default so the timeline stays readable.

### 6.3 Processing rules

- Dedupe key = the event's `eventId()` (common §2). Duplicates are ignored (T7).
- On `IncidentDeclared` / `IncidentStateChanged` / `KeyTimestampsCorrected`, timeline reads `incident.api` key timestamps, and on `PageAcknowledged` it updates `acknowledgedAt` (C7 rule, §3.2: keep the earliest human acknowledgement); it then recomputes and, on change, publishes `KeyTimestampsUpdated`.
- Upstream events may arrive out of order (async); T1 ordering fixes display order.

---

## 7. REST API

Base `/api/v1/incidents/{incidentId}`. Every call checks org RBAC (`admin.api`) **and** `IncidentAccess` (`incident.api`); a non-member of a restricted incident gets `404` (no existence leak). "Responder*" = Admin/Responder seat, or a participant paged into the incident without a seat (FR-ADM-06).

| Method | Path | Role | Notes |
|--------|------|------|-------|
| GET | `/timeline` | Viewer + canView | Query: `types`, `origin`, `from`, `to`, `includeOther`, `includeRetracted`, `changedSince`, `actionId` (entries linked to that action, v1), `order=asc\|desc`, `cursor`, `limit` (default 50, max 200). Returns `{items, nextCursor}`. Cursor = `(occurredAt, sequence)`. |
| GET | `/timeline/{entryId}` | Viewer + canView | Includes annotations. |
| GET | `/timeline/{entryId}/history` | Viewer + canView | Original and past values, read from audit store via `admin.api`. |
| POST | `/timeline` | Responder* + canEdit | Manual entry `{title, body?, occurredAt?}`. `201`. `422` if `occurredAt` in the future. |
| PATCH | `/timeline/{entryId}` | Responder* + canEdit | `{title?, body?, occurredAt?}`; header `If-Match: <version>`; `409` on version clash; `422` if field not editable (T3). |
| POST | `/timeline/{entryId}/annotations` | Responder* + canEdit | `{text}`. |
| PATCH | `/timeline/{entryId}/annotations/{annotationId}` | author only | Edit own annotation (audited). |
| DELETE | `/timeline/{entryId}` | Responder* + canEdit | Retract; body `{reason}`. `409` for automatic entries (T5). |
| POST / DELETE | `/timeline/{entryId}/actions/{actionId}` | Responder* + canEdit | Link / unlink action (v1, FR-ACT-03). `404` if the action is not in this incident. Publishes `TimelineEntryEdited` + `AuditEvent`. |
| GET | `/key-timestamps` | Viewer + canView | Timestamps + TTA/TTM/TTR (ISO-8601 durations). |

Pinning has no public REST endpoint in MVP: Slack pins arrive through `integrations` calling `TimelineService.pinMessage`.

**Real-time push:** the five events in §5 are relayed on topic `incident.{incidentId}.timeline`. On reconnect the client calls `GET /timeline?changedSince=<last seen>` to catch up.

---

## 8. Frontend (`frontend/apps/web/src/features/timeline/`)

| Item | Purpose |
|------|---------|
| `TimelinePanel` | Main component, embedded in the incident page. Ordered list (virtualised), live inserts in correct position (T1), "N new entries" pill if scrolled away. |
| `TimelineEntryCard` | Icon per type, time (local, UTC on hover), actor, title, body; badges: *edited*, *back-dated (added HH:MM)*, *pinned*, *retracted*, *false alarm* (on the resolution entry, C3), *overdue* (on update-overdue notes, E5). |
| `TimelineFilters` | Type chips, origin filter, "show system events" toggle (`OTHER`). |
| `AddEntryForm` | Title, text, optional date-time picker for back-dating with timezone shown. |
| `EditEntryDialog` / `EntryHistoryDrawer` | Edit allowed fields; view original and past values. |
| `AnnotationThread` | Add / edit own annotations. |
| `KeyTimestampsStrip` | Detected → Declared → Acknowledged → Mitigated → Resolved with TTA / TTM / TTR. Tooltip on Acknowledged says what set it (page ack, declaration or promotion, C7). Shows "Excluded from metrics (false alarm)" when flagged. |
| `TimelinePage` | Replaces the placeholder: route `timeline/:incidentId`, full-screen panel (print-friendly for reviews). |
| `useTimeline(incidentId)` / `useKeyTimestamps` | REST load + push subscription + catch-up on reconnect. |

Rules: mobile-responsive (NFR-09); WCAG 2.1 AA, new entries announced via `aria-live="polite"`, full keyboard use (NFR-10). Restricted incidents show no timeline to non-members. Shared DTO types go in `@firebreak/shared`.

---

## 9. Dependencies (from common §3.2)

| Module | Why |
|--------|-----|
| common | Ids, `IncidentEvent`, `Actor`, `AuditEvent`, `RequestContext`, errors. |
| admin | Org RBAC, user display names, audit history read for `/history`. |
| incident | `IncidentAccess` (FR-DEC-07), raw lifecycle timestamps, incident event types. |
| people | Role/page event types; participant check for seatless responders (FR-ADM-06). |
| context | Evidence, hypothesis, current-state event types. |
| comms | `StatusUpdatePublished`, `UpdateOverdue` types. |
| statuspage | `PublicUpdatePublished`, `ComponentStateChanged` types. |
| actions | Action event types, `ActionId` (FR-ACT-03). |

Not depended on: `catalog` (not needed), `integrations` (calls timeline instead, common §3.4). Callers of timeline: `pir`, `reporting`, `integrations`, `app`.

---

## 10. Non-functional requirements

| NFR | How timeline meets it |
|-----|----------------------|
| NFR-03 | Source commit → timeline entry → relay → browser < 2 s p95. Listener does one insert + one publish; no remote calls except one `incident.api` read on lifecycle events. `GET /timeline` first page < 300 ms p95 for an incident with 5,000 entries. |
| NFR-05 | Push payload ≤ 4 KB (title + ids, not full body); 500 viewers on one incident fan out from the app relay, not from timeline. 50 concurrent incidents per org. Index on `(incident_id, occurred_at, sequence)`. |
| NFR-07 | `AuditEvent` with before/after on every change; originals never lost (T2, T4). |
| NFR-08, FR-DEC-07 | Access checked on every REST call and by the push relay per subscriber; restricted data never in push payloads to non-members. |
| NFR-02 | Timeline needs no third-party system; manual entries, edits and automatic entries work when Slack is down (pins simply cannot arrive). |
| NFR-01 | Stateless service; data in the main PostgreSQL (multi-region per platform). |
| NFR-11 | Entries kept indefinitely; org retention policy purges by incident (later). |
| NFR-06 | Evidence stored as links only; no file content in timeline. |

---

## 11. Phasing (requirement §9)

| Phase | Scope |
|-------|-------|
| **MVP** | Automatic entries for all MVP events in §6.1 (except hypothesis), incl. update-overdue notes and the false-alarm flag; skip of `timelineVisible() = false` events; unknown-event rule; Slack pins; manual + back-dated entries; edit, annotate, retract, history; key timestamps + TTA/TTM/TTR; real-time push; restricted incidents; `TimelineQueries` / `KeyTimestampQueries` for `pir`. |
| **v1** | `HypothesisStatusChanged` mapping (FR-CTX-07); action links (FR-ACT-03); `findResolvedBetween` for reporting MTTx (FR-RPT-02); `KeyTimestampQueries.page` bulk read for the reporting rebuild job (H4); Microsoft Teams pins via the same `pinMessage` (D1). |
| **Later** | Implement `context.api.spi.TimelineDigestSource` for AI catch-up (FR-CTX-09); AI update drafts (FR-COM-09) and AI PIR (FR-DOC-09) read `TimelineQueries` (via `integrations` / `pir`); retention purge (NFR-11). |

---

## 12. Acceptance criteria

1. Publishing each event in §6.1 creates exactly one entry of the mapped type, with `occurredAt` = event time and the event's actor.
2. Delivering the same event twice creates one entry (T7).
3. A new `IncidentEvent` class with no mapper creates an `OTHER` entry, increments `timeline.unmapped_events`, and is hidden unless `includeOther=true`.
4. Timeline's own events never create timeline entries. Any `IncidentEvent` with `timelineVisible() = false` (e.g. `PirSectionEdited`, `UpdateReminderSent`) creates no entry and does not increment `timeline.unmapped_events` (G2, E5).
5. A manual entry with `occurredAt` 2 h ago appears between the entries around that time, has `backdated=true`, and keeps the real `recordedAt`.
6. A manual entry with `occurredAt` 5 min in the future is rejected with `422`.
7. Editing an entry's title creates an `AuditEvent` whose `before` holds the old title; `/history` returns it.
8. Editing `occurredAt` of an automatic entry returns `422`; retracting an automatic entry returns `409`.
9. Two concurrent edits with the same `If-Match` version: one succeeds, the other gets `409`.
10. `pinMessage` with a Slack message posted at 10:02 and pinned at 10:30 creates a `PINNED_MESSAGE` entry at 10:02; pinning again creates no duplicate; `unpinMessage` retracts it.
11. Incident detected 10:00, declared 10:04 by a user, page acknowledged 10:03, mitigated 10:40, resolved 11:10 → TTA 3 min, TTM 40 min, TTR 70 min.
12. Incident with no page and declared by a user → `acknowledgedAt = declaredAt`. Declared by an alert-driven `SystemActor` with no ack → TTA is `null`. Alert detected 10:00, page acknowledged 10:06, promoted by a user 10:04 → `acknowledgedAt = 10:04` (C7).
13. Re-opening a resolved incident clears `resolvedAt` and `ttr`; resolving again sets them from the new time; each change publishes `KeyTimestampsUpdated`.
14. A non-member calling any timeline endpoint of a restricted incident gets `404`; a member gets data.
15. Load test: 500 subscribed viewers on one incident each receive a new entry < 2 s p95 after the source transaction commits.
16. `GET /timeline` pages through 5,000 entries with stable cursors and no gaps or duplicates while new entries are being added.
17. A seatless participant paged into the incident can add a manual entry (FR-ADM-06).
18. `UpdateOverdue` creates one NOTE entry "Stakeholder update overdue"; `UpdateReminderSent` creates none (E5).
19. Resolving with `falseAlarm = true` creates a STATE_CHANGE entry with payload `falseAlarm = true` and the *False alarm* badge, and `KeyTimestampsUpdated.excludedFromMetrics = true`; re-opening sets it back to `false` (C3).
20. No timeline entry is ever posted to the incident's Slack channel (G1).

---

## 13. Open questions and assumptions

| # | Item | Proposal |
|---|------|----------|
| Q1 | Resolved: timeline implements context's `TimelineDigestSource` (FR-CTX-09, Later). FR-COM-09 drafts go through comms' `UpdateDraftAssistant`, implemented by `integrations`, which reads `TimelineQueries`. `pir` and `reporting` use `TimelineQueries` / `KeyTimestampQueries` directly. | — |
| Q2 | Resolved: timeline owns action links (`relatedActionIds`, validated via `actions.api`); `actions` stores none and its UI reads `GET /timeline?actionId=`. | — |
| Q3 | Resolved: common §2 added `eventId()` to `DomainEvent`; dedupe uses it (§6.3). | — |
| Q4 | Resolved: `incident` lets `canEdit` users correct detected/mitigated/resolved and publishes `KeyTimestampsCorrected`; timeline records it and recomputes TTx. | — |
| Q5 | Resolved (decision C7): TTA = first human acknowledgement; a manual declaration counts; for an alert, the earlier of first page ack or promotion by a user (§3.2). | — |
| Q6 | Resolved (decision G1): timeline entries are not mirrored into the Slack channel (§1 out of scope). | — |
| Q7 | Resolved: redaction is the one allowed payload change (T2); `REMOVED` scrubs label/url/title, `PARTIAL` is a no-op; the audit record holds no removed values (T4). | — |
| A1 | **Assumption for `incident`:** `IncidentStateChanged` to Resolved carries `falseAlarm` (decision C3); publishes `IncidentDeclared`, `IncidentStateChanged`, `IncidentSeverityChanged`, `KeyTimestampsCorrected`, `AlertsLinked`, `AlertStateChanged`; exposes raw key timestamps via its api; sets `mitigatedAt` on first entry to Mitigated (or to Resolved if Mitigated was skipped), `resolvedAt` on the latest entry to Resolved, cleared on re-open; `detectedAt = declaredAt` for manual declarations. |
| A2 | **Assumption for `people`:** `RoleAssigned`, `RoleHandedOver` (with handover note), `PageDispatched`, `PageAcknowledged` (with `ackAt`), all `IncidentEvent`s; `ParticipantService.isActiveParticipant` to check "is participant". Other people events (`PageTriggered`, `PageFailed`, `ParticipantJoined`, …) fall to the unknown-event rule until mappers are added. |
| A3 | **Assumption for `comms` / `statuspage`:** `StatusUpdatePublished` and `PublicUpdatePublished` carry `updateId, audience, author, body excerpt` (FR-COM-08). `UpdateOverdue` carries `dueAt`; `UpdateReminderSent` returns `timelineVisible() = false` (decision E5). |
| A8 | **Assumption for `pir`:** `PirSectionEdited`, `PirCommentAdded`, `PirStatusChanged`, `ContributingFactorsChanged`, `PirDueSoon`, `PirOverdue`, `PirExported` return `timelineVisible() = false` (decision G2). |
| A4 | **Assumption for `actions` / `context`:** `ActionCreated`, `ActionStatusChanged`, `EvidenceAttached`, `HypothesisStatusChanged`, `CurrentStateUpdated` are `IncidentEvent`s carrying the fields in §3.3. |
| A5 | **Assumption for `integrations`:** resolves Slack channel → incident and Slack user → `UserId`, calls `pinMessage` / `unpinMessage` for the pin emoji reaction and the "Pin to timeline" message action, and copies message text at pin time (so the timeline works if Slack is later down, NFR-02). |
| A6 | **Assumption for `app`:** the push relay checks `IncidentAccess.canView` per subscriber at subscribe time and drops subscriptions when membership is removed. |
| A7 | All upstream event names above match the owning modules' specs (reconciled; see common §3.8). |
