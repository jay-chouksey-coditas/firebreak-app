# firebreak-incident — Module Spec

**Module:** `firebreak-incident` (`com.firebreak.incident`)
**Source:** `requirement.md` v0.3, `backend/firebreak-common/specs.md` (cross-module contracts), `README.md`
**Status:** Draft

---

## 1. Purpose and scope

The incident module is the system of record for **what an incident is**: that it exists, who may see it, how bad it is, which state it is in and which services it affects. It also turns incoming alerts into **triage items** that a responder promotes, merges or dismisses. Almost every other module depends on it.

**In scope**

- Declaring incidents from web, Slack and API (FR-DEC-01). Slack and API calls arrive through `integrations`, which calls this module's `api`.
- The lifecycle state machine from requirement §4, including **Declined / False alarm** and **re-open** (§4).
- Severity definitions, configurable per organisation, with definition and examples (FR-DEC-03, FR-ADM-01).
- Incident types and their configuration (FR-DEC-06, FR-ADM-01).
- Private / restricted incidents and their member list; the `IncidentAccess` check every module uses (FR-DEC-07, NFR-08, common §3.5).
- Affected services on the incident (FR-CTX-01, services part only).
- The `Alert` entity, alert grouping by fingerprint, and triage items from alerts and from manual "Report a problem" reports (FR-DEC-02, §4, §8; decision C2).
- Org mapping of alert severity labels to Firebreak severities, used to prefill severity at promotion (decision C4).
- Which severities need a PIR, and "Close without PIR" for the rest (decision C5).
- Duplicate detection at declaration time (FR-DEC-05).
- Key lifecycle timestamps stored on the incident: detected, declared, mitigated, resolved, closed (FR-DOC-04).
- The `IncidentDeclared` event that drives the FR-DEC-04 side effects.

**Out of scope (owner in brackets)**

| Concern | Owner |
|---------|-------|
| Receiving alert webhooks, parsing vendor payloads, Slack `/incident declare` command | `integrations` |
| Creating the Slack channel and video link, paging on-call (FR-DEC-04 side effects) | `integrations`, `people` (react to `IncidentDeclared`) |
| IC assignment, roles, participants, paging, acknowledgements | `people` |
| Impact summary, affected customers/regions, current-state summary, linked-alert display panel | `context` |
| Default roles / checklists / comms templates *per incident type* (the content) | `people` / `actions` / `comms` (keyed by `IncidentTypeId`) |
| Acknowledged timestamp, TTA/TTM/TTR, timeline entries | `timeline` |
| PIR document and the archive search | `pir` |

---

## 2. Requirements covered

| ID | Summary | Pri | Phase | How this module covers it |
|----|---------|-----|-------|---------------------------|
| FR-DEC-01 | Declare from web, Slack, API in < 30 s; only title + severity required | M | MVP | `IncidentDeclarationService.declare`; one-screen form |
| FR-DEC-02 | Alerts create triage items: promote / merge / dismiss | M | MVP | `Alert` entity, `TriageService` |
| FR-DEC-03 | Configurable severities (default SEV1–SEV4) with definition + examples at declaration | M | MVP | `SeverityDefinition`, `SeverityService` |
| FR-DEC-04 | Declaring auto-creates channel, video link, incident page, pages on-call | M | MVP | Incident page here; rest via `IncidentDeclared` payload (§5) |
| FR-DEC-05 | Duplicate detection: show similar open incidents, offer to join | S | v1 | `findSimilarOpen` |
| FR-DEC-06 | Incident types with default roles, checklists, comms templates | S | MVP (entity) / v1 (defaults) | `IncidentType`; defaults held by owning modules |
| FR-DEC-07 | Private / restricted incidents visible only to invited members | M | MVP | `visibility`, `IncidentMember`, `IncidentAccess` |
| FR-ADM-01 | Configure severities and incident types (this module's part) | M | MVP | Admin-only config endpoints |
| FR-CTX-01 | Incident records affected services (services part only) | M | MVP | `affectedServiceIds` |
| FR-DOC-04 | Key timestamps captured automatically (detected, declared, mitigated, resolved) | M | MVP | Set on transitions; `acknowledged` is `timeline`'s (via `people`) |
| FR-ADM-04 | Per-incident restriction on top of org RBAC | M | MVP | `IncidentAccess` |
| FR-ADM-06 | Anyone paged in can act without a seat | S | MVP rule | `canEdit` honours members with source `PAGED` |
| NFR-08 | Restricted incidents enforced at API level | — | MVP | Every read/write goes through `IncidentAccess` |

---

## 3. Domain model

### 3.1 Incident (aggregate root)

A **triage item** is an `Incident` in state `DETECTED` (§13 glossary: "an alert or report not yet confirmed as an incident"; §8 has no separate triage entity).
*Design decision:* one entity for both — rationale: promote becomes a plain state transition and `detectedAt` is kept naturally.

| Attribute | Type | Notes |
|-----------|------|-------|
| `id` | `IncidentId` | common |
| `orgId` | `OrgId` | tenant |
| `number` | `long?` | Per-org sequence, shown as `INC-<n>`. Assigned on entry to `DECLARED`; `null` while `DETECTED`. *Design decision:* short human reference for Slack channel names and conversation. |
| `title` | `String` | Required, 1–200 chars |
| `typeId` | `IncidentTypeId?` | Optional |
| `severityId` | `SeverityId?` | Required once declared; optional while `DETECTED` |
| `state` | `IncidentState` | See §3.6 |
| `visibility` | `STANDARD \| RESTRICTED` | Default from type, else `STANDARD` |
| `affectedServiceIds` | `Set<ServiceId>` | Must exist in `catalog` for this org |
| `declaredBy` | `UserId?` | Person who declared or promoted |
| `declarationSource` | `WEB \| SLACK \| API \| ALERT_TRIAGE \| REPORT_TRIAGE` | For timeline/reporting. `REPORT_TRIAGE` = promoted from a manual report (decision C2). |
| `triageOrigin` | `TriageOrigin?` (`ALERT \| REPORT`) | Set only for items that started as `DETECTED`: from an alert, or from "Report a problem" (decision C2) |
| `reportedBy`, `reportText` | `UserId?`, `String?` (≤ 5,000 chars) | Who filed the report and what they wrote; only when `triageOrigin = REPORT` |
| `declineReason` | `DeclineReason?` (`FALSE_ALARM \| NOT_AN_INCIDENT \| MERGED`) | Only when `DECLINED` |
| `falseAlarm` | `boolean` | Set when a declared incident is resolved as "Resolved — false alarm"; cleared on re-open (decision C3). Reporting leaves these out of MTTx and counts them separately. |
| `closedWithoutPir` | `boolean` | True when closed through "Close without PIR" (decision C5) |
| `mergedIntoId` | `IncidentId?` | Only when `declineReason = MERGED` |
| `detectedAt`, `declaredAt`, `mitigatedAt`, `resolvedAt`, `closedAt` | `Instant?` | Key timestamps (§3.7) |
| `reopenCount` | `int` | Incremented on re-open |
| `externalLinks` | `List<IncidentLink>` (`kind CHAT_CHANNEL \| VIDEO_BRIDGE`, `url`, `label`) | Set by `integrations` through `IncidentLinkService` (FR-DEC-04); at most one per kind. *Design decision:* stored here so the incident page shows the channel and bridge without depending on `integrations`. |
| `version` | `long` | Optimistic locking |
| `createdAt`, `updatedAt` | `Instant` | |

**Invariants**

1. `DECLARED` and later states always have `number`, `severityId`, `declaredBy`, `declaredAt`.
2. `severityId` and `typeId` must refer to **active** definitions of the same org at the time they are set.
3. `CLOSED` and `DECLINED` are terminal: title, severity, type, services and timestamps are read-only. Membership can still change (archive access).
4. Timestamps are ordered: `detectedAt ≤ declaredAt ≤ mitigatedAt ≤ resolvedAt ≤ closedAt` (where set). None in the future.
5. A stale `version` on any write fails with `ConflictException` (409).

### 3.2 IncidentMember (FR-DEC-07, FR-ADM-06)

| Attribute | Type | Notes |
|-----------|------|-------|
| `incidentId`, `userId` | ids | Unique pair |
| `source` | `DECLARER \| INVITED \| PAGED \| ROLE_ASSIGNED \| BREAK_GLASS` | Why they are a member |
| `reason` | `String?` | Required for `BREAK_GLASS` (decision B6) |
| `addedBy` | `Actor` | |
| `addedAt` | `Instant` | |

Members are recorded for **all** incidents. For `RESTRICTED` they decide visibility; for every incident, `PAGED` members get edit rights without a seat.

**Access rules** (implemented by `IncidentAccess`, org role from `admin.api`):

| Check | `STANDARD` incident | `RESTRICTED` incident |
|-------|---------------------|-----------------------|
| `canView` | Any user of the org (Viewer+) | Members only |
| `canEdit` | `canView` and (org role Admin/Responder **or** member with source `PAGED`) | Same, members only |

*Design decision:* Admins are **not** implicit members of restricted incidents — rationale: FR-DEC-07 says "only invited members".
*Design decision:* a user who cannot view an incident gets **404**, not 403 — rationale: does not reveal that a restricted incident exists.

**Break-glass join (decision B6).** An Admin who is not a member can add themself to a restricted incident, for example when every member has left. They give the incident number (`INC-n`) and a reason (required, 10–500 chars). The Admin becomes a member with source `BREAK_GLASS`, and from then on the normal rules apply. Every break-glass join:
- writes an `AuditEvent` with the reason;
- publishes `IncidentMemberAdded` with `source = BREAK_GLASS` and the reason, so current members are told (pushed to the incident page; `integrations` posts it in the private channel);
- shows a "joined by break-glass" mark next to that member in the member list.

Only Admins can do this, and only on `RESTRICTED` incidents (on a `STANDARD` incident they can already view and edit). A non-Admin, or an unknown number, gets 404.

**Restricted → standard (decision B7).** A restricted incident can be made `STANDARD` again by anyone who `canEdit`. The member list is kept. The Slack channel stays private, because Slack cannot make a private channel public; the incident page shows a note saying so.

### 3.3 SeverityDefinition (FR-DEC-03)

| Attribute | Type | Notes |
|-----------|------|-------|
| `id` | `SeverityId` | |
| `orgId` | `OrgId` | |
| `key` | `String` | e.g. `SEV1`; unique per org |
| `name` | `String` | e.g. "Critical" |
| `rank` | `int` | 1 = most severe; unique per org; drives sort order |
| `definition` | `String` | Shown at declaration |
| `examples` | `List<String>` | Shown at declaration |
| `pirRequired` | `boolean` | Incidents of this severity need a PIR before they can close (decision C5). Seeded true for SEV1 and SEV2, false for SEV3 and SEV4. |
| `active` | `boolean` | Archived severities cannot be chosen |

Invariants: at least one active severity per org; a severity used by any incident cannot be deleted, only archived. Seeded per org: SEV1 critical, SEV2 major, SEV3 moderate, SEV4 minor (FR-DEC-03 default). Update cadence per severity is **not** here (`comms`, FR-COM-02).

### 3.3a AlertSeverityMapping (org config, decision C4)

One per org. Maps an alert's own severity label to a Firebreak severity, so promotion can prefill the severity. A person always confirms it; it is never applied without a click.

| Attribute | Type | Notes |
|-----------|------|-------|
| `orgId` | `OrgId` | |
| `labelKey` | `String` | Alert label that holds the severity, default `severity` |
| `entries` | `List<(String labelValue, SeverityId severityId)>` | Values compared case-insensitively; each value at most once |

Seeded on `OrganisationCreated`: `critical → SEV1`, `high → SEV2`, `warning → SEV3`, `info → SEV4`. Entries that point to an archived severity are ignored.
**Suggested severity** for a triage item = the most severe (lowest rank) severity mapped from any linked alert's `labels[labelKey]`; none if nothing matches.

### 3.4 IncidentType (FR-DEC-06)

| Attribute | Type | Notes |
|-----------|------|-------|
| `id` | `IncidentTypeId` | |
| `orgId`, `name`, `description` | | `name` unique per org |
| `defaultSeverityId` | `SeverityId?` | Pre-selects severity in the form |
| `defaultVisibility` | `STANDARD \| RESTRICTED` | e.g. Security → `RESTRICTED` (FR-DEC-07 example) |
| `active` | `boolean` | |

Seeded: Outage, Security (restricted), Data loss, Degraded performance (FR-DEC-06 examples).
*Design decision:* default **roles, checklists and comms templates** for a type are stored by `people`, `actions` and `comms` keyed by `IncidentTypeId` — rationale: common §3.1 gives them ownership, and `incident` may not depend on them (§3.2).

### 3.5 Alert (FR-DEC-02, §8)

| Attribute | Type | Notes |
|-----------|------|-------|
| `id` | `AlertId` | |
| `orgId` | `OrgId` | |
| `source` | `AlertSource` | `GENERIC_WEBHOOK`, `GRAFANA`, `ALERTMANAGER`, `CLOUDWATCH` (MVP, D10); `DATADOG`, `NEW_RELIC` (v1) |
| `fingerprint` | `String` | Set by `integrations`; groups repeats |
| `title`, `description` | `String` | |
| `state` | `FIRING \| RESOLVED` | FR-CTX-03 |
| `sourceUrl` | `URI?` | Link back to dashboard (FR-CTX-03) |
| `labels` | `Map<String,String>` | |
| `payload` | JSON | Raw normalised payload |
| `serviceIds` | `Set<ServiceId>` | Set by `integrations`, which applies the per-service **alert match rules** stored in `catalog` (label key/value, decision D4). May be empty when no rule matched. |
| `incidentId` | `IncidentId` | Triage item or incident it is linked to; always set after ingest |
| `firstSeenAt`, `lastSeenAt`, `resolvedAt` | `Instant` | |

**Ingest rules** (`TriageService.ingest`):

1. Same `(orgId, source, fingerprint)` alert exists and its incident is not `CLOSED`/`DECLINED` → update `state`, `lastSeenAt`, `resolvedAt`; publish `AlertStateChanged`.
2. Else, if firing → new `Alert` and a new triage item (`DETECTED`, `triageOrigin = ALERT`, title from alert, services from alert, `detectedAt = firstSeenAt`); publish `TriageItemCreated`.
3. Else (resolved, unknown) → ignore.

**Triage item rules**

- *All alerts resolved (decision C1).* A triage item is never declined automatically. When every linked alert is `RESOLVED`, the item shows an "all alerts resolved" badge (`TriageItemView.allAlertsResolved = true`) and the inbox suggests **Dismiss**. A human still decides.
- *Report a problem (decision C2).* Any user of the org (Viewer and up) or an API key can file a report from the web or the API. It creates a `DETECTED` item with `triageOrigin = REPORT`, `reportedBy`, title, optional description and services, and `detectedAt` = the report time (or an earlier time the reporter gives). It has no alerts. It then goes through the same promote / merge / dismiss flow; promoting it sets `declarationSource = REPORT_TRIAGE`.
- *No matching service (decision D4).* If a triage item has no services (no alert match rule matched, or a report without services), the promote dialog asks the responder to pick the affected service(s). The API still accepts an empty set, so promotion is never blocked (FR-DEC-01).

### 3.6 State machine (requirement §4)

`IncidentState`: `DETECTED, DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED, RESOLVED, POST_INCIDENT_REVIEW, CLOSED, DECLINED`.
**Active** (also called "open" for duplicate detection and default lists) = `DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED`.

| From | To | Who | Guard / effect |
|------|----|-----|----------------|
| — | `DECLARED` | Admin/Responder (web, Slack, API) | Title + active severity. Sets `number`, `declaredAt`; `detectedAt` = given value or `declaredAt`. Declarer added as member (`DECLARER`). |
| — | `DETECTED` | System (alert ingest) | Ingest rule 2 |
| — | `DETECTED` | Any org user or API key (web, API) | **Report a problem** (decision C2). `triageOrigin = REPORT`. |
| `DETECTED` | `DECLARED` | Admin/Responder | **Promote**. Severity required (prefilled from the alert severity mapping, decision C4). `detectedAt` = earliest linked alert `firstSeenAt`, or the report's `detectedAt`. Responder may set services (decision D4). |
| `DETECTED` | `DECLINED` | Admin/Responder | **Dismiss** (`FALSE_ALARM` / `NOT_AN_INCIDENT`) or **Merge** (`MERGED`; target must be active and caller `canEdit` target; all alerts move to target) |
| any active | any other active | `canEdit` | *Design decision:* forward and backward moves allowed (e.g. Identified → Investigating when the cause is ruled out) — rationale: §4 lists states, not a strict order; every move is on the timeline. |
| active | `MITIGATED` | `canEdit` | Sets `mitigatedAt` if null |
| active | `RESOLVED` | `canEdit` | Sets `resolvedAt`; sets `mitigatedAt = resolvedAt` if null. Optional `falseAlarm = true` = **"Resolved — false alarm"** (decision C3). |
| `RESOLVED` | `INVESTIGATING`, `IDENTIFIED`, `MITIGATED` | `canEdit` | **Re-open** (§4). Reason required. Clears `resolvedAt` (and `mitigatedAt` unless target is `MITIGATED`) and `falseAlarm`; `reopenCount++`. Earlier values stay in timeline/audit. |
| `RESOLVED` | `POST_INCIDENT_REVIEW` | `pir` module (via api) | PIR started |
| `POST_INCIDENT_REVIEW` | `CLOSED` | `pir` module (via api) | PIR published (§4 "Closed = PIR published"); sets `closedAt` |
| `RESOLVED` | `CLOSED` | `canEdit` | **Close without PIR** (decision C5). Allowed only when no PIR is required: the current severity has `pirRequired = false`, or the incident is a false alarm. Sets `closedAt`, `closedWithoutPir = true`. |
| anything else | — | — | Rejected, `ConflictException` (409) |

`POST_INCIDENT_REVIEW` and `CLOSED` cannot be requested through the REST transition endpoint. `pir` calls `startReview` / `close`; people close a no-PIR incident through the separate "Close without PIR" call.

**PIR rule (decision C5).** An incident is *PIR-required* when its current severity has `pirRequired = true` and it is not a false alarm. A PIR-required incident reaches `CLOSED` only through `pir` (PIR published). A non-required incident can be closed without a PIR, or a team can still start a PIR for it; once it is in `POST_INCIDENT_REVIEW`, only `pir` closes it. *Design decision:* a false alarm never requires a PIR — rationale: nothing went wrong to review; this case was not covered by the decision list.

**False alarm (decision C3).** §4 allows `DECLINED` only from `DETECTED`, so a declared incident is never declined. Instead it is resolved with the false-alarm flag. The flag is sent on `IncidentStateChanged`; `reporting` leaves these incidents out of MTTx and counts them on their own.

### 3.7 Key timestamps (FR-DOC-04)

Set automatically by the transitions above. `canEdit` users may **correct** `detectedAt`, `mitigatedAt`, `resolvedAt` (back-dating, as FR-DOC-02 allows for timeline entries) within invariant 4; each correction publishes `KeyTimestampsCorrected` and an `AuditEvent` with the old value (FR-DOC-03, NFR-07).
*Design decision:* allow correction — rationale: TTx metrics (FR-RPT-02) are only useful if the times are accurate. `acknowledgedAt` is not stored here (owned via `people` → `timeline`). Per decision C7, `timeline` treats `declaredAt` as the acknowledgement for a manual declaration, and for an alert the earlier of the first page ack and promotion; incident only supplies `declarationSource`, `declaredAt` and `detectedAt`.

---

## 4. Module API (`com.firebreak.incident.api`)

Actor and org come from `RequestContext` (common). All methods enforce `IncidentAccess` and throw common exceptions.

| Service | Methods (brief) |
|---------|-----------------|
| `IncidentDeclarationService` | `IncidentView declare(DeclareIncident cmd)` — `cmd`: `title, severityId, typeId?, affectedServiceIds?, visibility?, detectedAt?, impactSummary?, declaredBy, source`<br>`List<DuplicateCandidate> findSimilarOpen(String title, Set<ServiceId> services)` (v1) |
| `IncidentLifecycleService` | `IncidentView transition(IncidentId id, IncidentState to, String reason, long version)`<br>`IncidentView changeSeverity(IncidentId, SeverityId, String reason, long version)`<br>`IncidentView updateDetails(IncidentId, String title, IncidentTypeId typeId, long version)`<br>`IncidentView setAffectedServices(IncidentId, Set<ServiceId>, long version)`<br>`IncidentView setVisibility(IncidentId, Visibility, long version)`<br>`IncidentView correctTimestamps(IncidentId, KeyTimestamps, long version)`<br>`IncidentView startReview(IncidentId)` — `RESOLVED → POST_INCIDENT_REVIEW`; called by `pir` on PIR generation<br>`IncidentView close(IncidentId)` — `POST_INCIDENT_REVIEW → CLOSED`, sets `closedAt`; called by `pir` on publish. *Rationale:* explicit pir-only entry points, since `transition` rejects these two targets. |
| `IncidentLinkService` | `void setLink(IncidentId, LinkKind, URI url, String label)`; `void removeLink(IncidentId, LinkKind)` — called by `integrations` for the Slack channel and video bridge (FR-DEC-04); links are returned in `IncidentView` |
| `IncidentQueryService` | `IncidentView get(IncidentId)`; `Optional<IncidentView> findByNumber(long)`; `Page<IncidentSummary> list(IncidentFilter, PageRequest)` — filter by state, severity, type, service, text; restricted ones only for members |
| `IncidentAccess` | `boolean canView(IncidentId, UserId)`; `boolean canEdit(IncidentId, UserId)`; `void requireView(IncidentId)`; `void requireEdit(IncidentId)` |
| `IncidentMembershipService` | `void addMember(IncidentId, UserId, MemberSource)`; `void removeMember(IncidentId, UserId)`; `List<IncidentMemberView> members(IncidentId)` |
| `TriageService` | `AlertView ingest(IngestAlert cmd)` (called by `integrations`)<br>`Page<TriageItemView> listOpen(PageRequest)`<br>`IncidentView promote(IncidentId triageId, SeverityId, String title?, IncidentTypeId?, Visibility?)`<br>`void merge(IncidentId triageId, IncidentId targetId)`<br>`void dismiss(IncidentId triageId, DeclineReason, String note)` |
| `AlertQueryService` | `List<AlertView> alertsFor(IncidentId)` (used by `context` for FR-CTX-03) |
| `SeverityService` | `List<SeverityView> list(boolean includeArchived)`; `create`, `update`, `archive`, `reorder(List<SeverityId>)` — writes Admin only |
| `IncidentTypeService` | `List<IncidentTypeView> list(boolean includeArchived)`; `create`, `update`, `archive` — writes Admin only |

Value types in `api`: `SeverityId`, `IncidentTypeId`, `AlertId`, `IncidentState`, `Visibility`, `DeclineReason`, `DeclarationSource`, `MemberSource`, `AlertSource`, `KeyTimestamps`, `LinkKind`, and the `*View` records.

**SPIs declared:** none. Inbound alerts and Slack commands come in through `integrations` calling the services above (common §3.4).
**SPIs implemented:** `admin.api.spi.AuditVisibilityFilter` (in `incident.internal`) — hides audit entries about restricted incidents from admins who are not members (NFR-08).

---

## 5. Events published (`com.firebreak.incident.api.events`)

All incident events implement `IncidentEvent` (`orgId, incidentId, actor, occurredAt`); config events implement `DomainEvent`. Every write also publishes an `AuditEvent`. **Push** = relayed to web clients by `app` (NFR-03).

| Event | Extra fields | Push | Main consumers |
|-------|--------------|------|----------------|
| `IncidentDeclared` | `number, title, severityId, severityRank, typeId, visibility, affectedServiceIds, declaredBy (UserId), source, alertIds, impactSummary?, detectedAt, declaredAt` | yes | `integrations` (Slack channel — private if `RESTRICTED`, video link), `people` (declarer as IC, FR-PPL-02; page on-call for services, FR-DEC-04; type default roles), `context` (store `impactSummary`, affected-services view), `actions`/`comms` (type defaults, cadence), `timeline`, `statuspage` (suggest state, FR-COM-04a) |
| `TriageItemCreated` | `title, alertId, source, serviceIds, detectedAt` | yes | web triage inbox, `timeline` |
| `TriageItemDeclined` | `reason, mergedIntoId?, movedAlertIds` | yes | `timeline`, `context` (alerts now on target) |
| `IncidentStateChanged` | `from, to, reason, reopened (bool), severityId, visibility` | yes | `comms` (templates, cadence stop on resolve), `statuspage`, `people`, `context`, `actions`, `integrations` (topic, pinned message, webhooks), `timeline`, `pir` (create PIR on `RESOLVED`), `reporting` |
| `IncidentSeverityChanged` | `fromSeverityId, toSeverityId, fromRank, toRank, reason` | yes | `comms` (cadence), `statuspage`, `actions` (severity checklists), `timeline` |
| `IncidentDetailsUpdated` | `title, typeId` (new values) | yes | `integrations` (channel topic), `actions` (type checklists), `pir` (archive), `timeline` |
| `AffectedServicesChanged` | `added, removed, current` | yes | web UI via push (people panel offers paging of new services, people Q6), `context`, `statuspage`, `pir`, `reporting`, `timeline` |
| `IncidentVisibilityChanged` | `from, to` | yes | `integrations` (make channel private), `comms` (stop company-wide posts), `timeline` |
| `IncidentMemberAdded` / `IncidentMemberRemoved` | `userId, source` | yes | `integrations` (invite to private channel), `timeline` |
| `AlertsLinked` | `alertIds` | yes | `context`, `timeline` |
| `AlertStateChanged` | `alertId, state, sourceUrl, lastSeenAt` | yes | `context` (FR-CTX-03), `timeline` (FR-DOC-01 "alert event") |
| `KeyTimestampsCorrected` | `field, oldValue, newValue` | no | `timeline` (recompute TTx and republish `KeyTimestampsUpdated`; `reporting` reads it from there) |
| `SeverityDefinitionsChanged` | `severityId, change (CREATED/UPDATED/ARCHIVED/REORDERED)` | no | `comms` (cadence per severity), `actions` |
| `IncidentTypesChanged` | `typeId, change` | no | `people`, `actions`, `comms` (type defaults) |

---

## 6. Events consumed

| Event | From | Reaction |
|-------|------|----------|
| `OrganisationCreated` | `admin.api.events` | Seed SEV1–SEV4 and the four default incident types |

Synchronous api calls this module makes: `admin.api` (user's org role, user exists in org), `catalog.api` (services exist; service names for duplicate matching).
Calls made **into** this module: `integrations` (Slack/API declare, alert ingest, `IncidentLinkService`), `people` (`addMember` with `PAGED`/`ROLE_ASSIGNED`), `pir` (`startReview` / `close`), and every module (`IncidentAccess`, `IncidentQueryService`).

---

## 7. REST API

Base `/api/v1`; JSON; errors as `ApiError` (common §3.6). "Edit" = `IncidentAccess.canEdit`; "View" = `canView`. Writes send `version`; stale → 409.

| Method | Path | Role required | Purpose |
|--------|------|---------------|---------|
| POST | `/incidents` | Admin/Responder | Declare (FR-DEC-01) |
| GET | `/incidents` | Viewer+ (filtered by View) | List; filters `state, severityId, typeId, serviceId, q` |
| GET | `/incidents/{id}` | View | Incident detail |
| GET | `/incidents/by-number/{number}` | View | Lookup `INC-n` |
| PATCH | `/incidents/{id}` | Edit | Title, type |
| POST | `/incidents/{id}/transitions` | Edit | `{to, reason}` incl. re-open; rejects `POST_INCIDENT_REVIEW`/`CLOSED` |
| PUT | `/incidents/{id}/severity` | Edit | `{severityId, reason}` |
| PUT | `/incidents/{id}/affected-services` | Edit | `{serviceIds}` |
| PUT | `/incidents/{id}/visibility` | Edit | `{visibility}` |
| PATCH | `/incidents/{id}/timestamps` | Edit | Correct detected/mitigated/resolved |
| GET | `/incidents/{id}/members` | View | Member list |
| POST | `/incidents/{id}/members` | Edit | `{userId}` invite (`INVITED`) |
| DELETE | `/incidents/{id}/members/{userId}` | Edit | Remove (cannot remove last member of a restricted incident) |
| GET | `/incidents/{id}/alerts` | View | Linked alerts (data for `context` panel) |
| GET | `/incidents/similar?title=&serviceIds=` | Admin/Responder | Duplicate candidates (v1) |
| GET | `/triage` | Admin/Responder | Open triage items |
| GET | `/triage/{id}` | Admin/Responder | Triage item with alerts |
| POST | `/triage/{id}/promote` | Admin/Responder | `{severityId, title?, typeId?, visibility?}` |
| POST | `/triage/{id}/merge` | Admin/Responder + Edit on target | `{targetIncidentId}` |
| POST | `/triage/{id}/dismiss` | Admin/Responder | `{reason, note?}` |
| GET | `/severities` | Viewer+ | Active severities with definitions/examples |
| POST / PUT | `/severities`, `/severities/{id}` | Admin | Create / update |
| POST | `/severities/{id}/archive` | Admin | Archive |
| PUT | `/severities/order` | Admin | Reorder ranks |
| GET | `/incident-types` | Viewer+ | Active types |
| POST / PUT | `/incident-types`, `/incident-types/{id}` | Admin | Create / update |
| POST | `/incident-types/{id}/archive` | Admin | Archive |

Alert webhooks have no endpoint here; they are owned by `integrations` (common §3.4).

---

## 8. Frontend (`frontend/apps/web/src/features/incident/`)

Replaces the current `IncidentPage` placeholder. Routes registered in `src/areas.tsx`.

| Page / component | Route | Notes |
|------------------|-------|-------|
| `IncidentListPage` | `/incidents` | Active incidents first, then recent; filters; lock icon for restricted; live updates via push |
| `DeclareIncidentDialog` | opened from anywhere (header button) | Title + severity only required; severity picker shows definition and examples (FR-DEC-03); optional type (pre-fills severity/visibility), services, "Private" toggle, detected time, impact summary. v1: `DuplicatePanel` lists similar open incidents with **Join instead** (FR-DEC-05). Keyboard-only and phone usable (NFR-09, NFR-10). Target: declare in < 30 s (FR-DEC-01). |
| `IncidentShell` | `/incidents/:id` | Incident page (FR-DEC-04). Owns the header and layout; other features (`people`, `context`, `comms`, `actions`, `timeline`) render their panels inside it |
| `IncidentHeader` | — | `INC-n`, title (inline edit), `SeverityBadge`, `StatePicker` (allowed next states only, re-open with reason), visibility lock, affected services chips (`ServicePicker` from catalog) |
| `MembersDialog` | — | Restricted member list, invite/remove |
| `KeyTimestampsCard` | — | Shows detected/declared/mitigated/resolved/closed; correct with reason |
| `TriageInboxPage` | `/triage` | Open triage items with alert state and source link; **Promote** (severity picker), **Merge** (incident search), **Dismiss** (reason) |
| `SeveritySettings`, `IncidentTypeSettings` | mounted by the admin settings area | Admin config (FR-ADM-01); components live here, admin area routes to them |
| `SeverityBadge`, `StateBadge` | exported via `index.ts` | Reused by other features |

---

## 9. Dependencies (common §3.2)

| Module | Why |
|--------|-----|
| `common` | Ids, `DomainEvent`/`IncidentEvent`, `Actor`, `AuditEvent`, `RequestContext`, exceptions |
| `admin` | Org role (Admin/Responder/Viewer) for access checks; user exists in org; `OrganisationCreated` to seed defaults |
| `catalog` | Validate `affectedServiceIds`; service names for duplicate matching |

No dependency on `integrations`, `people`, `comms`, `actions`, `context`, `timeline` or `pir`; they depend on this module.

---

## 10. Non-functional requirements that apply

| NFR | What it means here |
|-----|--------------------|
| NFR-01 / NFR-02 | Declare, transitions and triage work from the web UI even if Slack or any integration is down: side effects run in listeners after commit and never roll back a declaration. |
| NFR-03 | `GET /incidents/{id}` p95 < 300 ms server time (budget inside the 2 s page load); pushed events listed in §5 reach viewers < 2 s. |
| FR-DEC-01 | `POST /incidents` p95 < 1 s; it does not wait for channel creation or paging. |
| NFR-05 | Lists and triage inbox paginated; queries indexed by `(orgId, state)`, `(orgId, number)`, `(orgId, source, fingerprint)`; 50 concurrent active incidents, 1,000 services per org. |
| NFR-07 | `AuditEvent` with before/after for every change, including config and membership. |
| NFR-08 | `IncidentAccess` on every read and write, including list, search, duplicates, alerts and by-number lookup. |
| NFR-09 / NFR-10 | Declare and triage screens mobile-responsive and WCAG 2.1 AA. |
| NFR-11 | Incidents, alerts and members kept indefinitely by default; org retention policy (owned by `admin`) applies. |

---

## 11. Phasing (requirement §9)

| Phase | Scope |
|-------|-------|
| **MVP** | Declare (web, Slack via `integrations`, API); full lifecycle incl. declined and re-open; severities config with definitions/examples; incident types (name, default severity, default visibility); restricted incidents and members; affected services; Alert entity and triage promote/merge/dismiss for generic webhook, Grafana/Alertmanager, CloudWatch (D10); key timestamps; `IncidentDeclared` payload for FR-DEC-04 |
| **v1** | Duplicate detection (FR-DEC-05); type defaults for roles/checklists/templates consumed by `people`/`actions`/`comms` (FR-DEC-06); `DATADOG`/`NEW_RELIC` alert sources |
| **Later** | Events already support Phase 3 "workflows triggered by incident events"; data residency (NFR-08) handled at platform level |

---

## 12. Acceptance criteria

**Declaration**
- [ ] Given a Responder, when they POST `/incidents` with only title and severity, then a `DECLARED` incident with the next `INC-n`, `detectedAt = declaredAt`, and the declarer as `DECLARER` member is returned, and one `IncidentDeclared` with all §5 fields is published.
- [ ] Given a Viewer without a page, when they POST `/incidents`, then 403.
- [ ] Given an archived severity, when declaring with it, then 400 `ValidationException`.
- [ ] Given Slack is down, when declaring from the web, then the incident is created and the response is under 1 s.
- [ ] Given type "Security", when declaring without a visibility, then the incident is `RESTRICTED`.

**Lifecycle**
- [ ] Every row in §3.6 is allowed for the listed actor, and every other from/to pair returns 409.
- [ ] Given `INVESTIGATING`, when moved straight to `RESOLVED`, then `mitigatedAt = resolvedAt`.
- [ ] Given `RESOLVED`, when re-opened to `INVESTIGATING` without a reason, then 400; with a reason, `resolvedAt` is cleared, `reopenCount = 1`, `IncidentStateChanged.reopened = true`.
- [ ] Given `CLOSED`, when PATCHing the title, then 409.
- [ ] Given two users with the same `version`, when both change state, then the second gets 409.
- [ ] REST transition to `CLOSED` returns 409; `pir` calling the api from `POST_INCIDENT_REVIEW` sets `closedAt`.

**Triage**
- [ ] Given a new firing alert, when ingested, then one `Alert` and one `DETECTED` item with `number = null` exist and `TriageItemCreated` is published.
- [ ] Given the same fingerprint fires again while the item is open, then no new item is created and `lastSeenAt` updates.
- [ ] When the alert resolves, then `Alert.state = RESOLVED` and `AlertStateChanged` is published.
- [ ] Promote sets `DECLARED`, a number, `detectedAt` = earliest alert `firstSeenAt`, and publishes `IncidentDeclared` with `source = ALERT_TRIAGE` and the alert ids.
- [ ] Merge moves all alerts to the target, sets the item `DECLINED/MERGED` with `mergedIntoId`, and fails with 409 if the target is not active.
- [ ] Dismiss sets `DECLINED` with the given reason.

**Access (NFR-08)**
- [ ] Given a restricted incident, a non-member Admin gets 404 on detail, alerts, members and by-number, and it is absent from list and duplicate results.
- [ ] Given a Viewer added as `PAGED` member, when they change state, then it succeeds (FR-ADM-06).
- [ ] Every other module's endpoints returning incident data call `IncidentAccess` (checked by a test per module).

**Config**
- [ ] A new org has SEV1–SEV4 and four default types.
- [ ] Archiving the last active severity returns 409; deleting a used severity is not possible.
- [ ] `GET /severities` returns definition and examples, ordered by rank.

**Timestamps**
- [ ] Given `declaredAt = 10:00`, when `mitigatedAt` is corrected to 09:55, then 400 (invariant 4).
- [ ] When a valid correction is made, then `KeyTimestampsCorrected` and an `AuditEvent` with the old value are published.

---

## 13. Open questions and assumptions

**Open questions**

| # | Question |
|---|----------|
| Q1 | §4 says Closed means "PIR published". Must every incident (e.g. SEV4) go through a PIR to close, or may some severities close straight from Resolved? Current spec: PIR always required. |
| Q2 | Should a triage item auto-decline when all its alerts resolve? Not in requirements; current spec: no, it stays until a human acts. |
| Q3 | Break-glass access for Admins to restricted incidents (e.g. all members left the company)? Current spec: none. |
| Q4 | May a restricted incident be made standard again? Slack cannot turn a private channel public. Current spec: allowed, channel stays private. |
| Q5 | §4/§13 say a Detected item can come from "a report". Should users create triage items manually (not just alerts)? Current spec: alerts only. |
| Q6 | Who maps alert labels to `ServiceId`? Assumed `integrations` using a mapping it keeps or `catalog` data; `catalog` §8 has no alert-label field. |
| Q7 | Can a *declared* incident be marked false alarm? §4 allows Declined only from Detected. Current spec: no; responders resolve it instead. |
| Q8 | Resolved (common §3.1): incident records the raw lifecycle timestamps; `people` records first ack (`PageAcknowledged`); `timeline` owns the consolidated view and TTA/TTM/TTR and publishes `KeyTimestampsUpdated`, which `pir` and `reporting` read. |
| Q9 | Should a promoted alert suggest a severity from the alert's own severity label? Not in requirements; not done. |

**Assumptions other modules must honour**

- `admin` publishes `OrganisationCreated` in `admin.api.events`.
- `people` calls `IncidentMembershipService.addMember(..., PAGED)` for everyone it pages and `ROLE_ASSIGNED` for role holders, so restricted incidents and seatless responders work.
- `integrations` maps the Slack user to a `UserId` and passes it as `declaredBy`; it creates a **private** channel when `visibility = RESTRICTED` and follows `IncidentVisibilityChanged`/`IncidentMember*`.
- `comms`, `statuspage`, `reporting` and outbound webhooks respect `visibility`: restricted incidents never go to company-wide channels or the public status page unless a member does it explicitly.
- `context` stores `impactSummary` from `IncidentDeclared` and uses `AlertQueryService` / `GET /incidents/{id}/alerts` for the linked-alert panel instead of keeping its own alert store.
- `pir` drives `RESOLVED → POST_INCIDENT_REVIEW → CLOSED` through `IncidentLifecycleService.startReview` / `close`.
- `integrations` reports the Slack channel and video bridge through `IncidentLinkService`.
- `people`, `actions`, `comms` store type defaults keyed by `IncidentTypeId` and apply them on `IncidentDeclared`.
- The incident page shell (`/incidents/:id`) lives in this feature; other features add panels to it.
