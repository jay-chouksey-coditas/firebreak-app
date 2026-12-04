# firebreak-actions — Module Spec

**Module:** `firebreak-actions` (`com.firebreak.actions`)
**Source:** `requirement.md` v0.3 §5.5, FR-ADM-01, G4, §10; contracts in `backend/firebreak-common/specs.md` §3
**Status:** Draft

---

## 1. Purpose and scope

Make sure **no action item is lost, during or after the incident** (G4). This module owns every piece of work tracked against an incident: live actions, checklists, follow-up actions and their link to an external issue tracker.

**In scope**

- `Action` entity, live and follow-up (§8 data model), with status, owner, priority, due date, external tracker link.
- Live actions created from the web UI, the API and Slack `/incident action ...` (Slack is received by `integrations`, which calls this module's `api`).
- The IC action board, with unowned actions highlighted.
- Links from an action to hypotheses (owned by `context`). Links between actions and timeline entries are stored by `timeline` (Open question 1).
- Checklist templates (org config, FR-ADM-01) attached to severities, incident types (FR-DEC-06) and role definitions (FR-PPL-01); checklist instances per incident with completion tracking and auto-completion.
- Follow-up actions with two-way sync to Jira (MVP, D5), Linear and GitHub Issues (v1) through the `IssueTracker` SPI.
- Due-soon / overdue reminders and escalation; follow-up completion data per team for `reporting`.
- Runbook steps turned into actions (runbook links come from `catalog`).

**Out of scope**

- Talking to Jira / Linear / GitHub / Slack / email: `integrations` implements the SPIs.
- Tracker connection config, credentials, project choice and status mapping: `integrations` (§3.1).
- Timeline storage: `timeline` records this module's events (FR-DOC-01).
- Dashboards and charts: `reporting` (FR-RPT-03).
- Running runbooks against infrastructure: non-goal (§2.2, §11.2).
- Replacing a ticketing system (§2.2): Firebreak syncs a small, fixed set of fields only.

---

## 2. Requirements covered

| ID | Summary | Pri | Phase |
|----|---------|-----|-------|
| FR-ACT-01 | Live actions: title, owner, status todo/in progress/done/abandoned; from web UI or chat | M | MVP |
| FR-ACT-02 | IC action board of open actions and owners; unowned highlighted | M | MVP |
| FR-ACT-03 | Actions linked to hypotheses and timeline events | S | v1 |
| FR-ACT-04 | Role- and severity-based checklists with completion tracking | M | MVP |
| FR-ACT-05 | Follow-up actions with owner, priority, due date; two-way sync with Jira / Linear / GitHub Issues | M | MVP (Jira), v1 (Linear, GitHub) |
| FR-ACT-06 | Reminders and escalation for overdue follow-ups; completion rate per team | S | v1 (data captured from MVP) |
| FR-ACT-07 | Tick through runbook steps as actions | S | v1 |
| FR-PPL-01 | Each role has a checklist (content stored here, keyed by role) | M | MVP |
| FR-DEC-06 | Incident types carry their own default checklists | S | v1 |
| FR-ADM-01 | Configure checklists | M | MVP |
| FR-DOC-01 | Every action change is an event the timeline records | M | MVP |
| FR-DOC-05 | PIR pre-fills follow-up actions (read through `ActionQuery`) | M | MVP |
| FR-RPT-03 | Completion rate and ageing data | S | v1 |
| §10 | "Follow-up actions completed by due date ≥ 75%" — computed from this module's data | — | v1 |

---

## 3. Domain model

### 3.1 Action

| Attribute | Type | Rules |
|-----------|------|-------|
| `id` | `ActionId` (UUID, in `actions.api`) | |
| `orgId`, `incidentId` | `OrgId`, `IncidentId` | Never change. |
| `number` | int | Sequential per incident, shown as `A-7`. Lets people refer to an action in chat. |
| `kind` | `LIVE` / `FOLLOW_UP` | Only `LIVE → FOLLOW_UP` is allowed. |
| `title` | string 1–200 | Required. |
| `description` | string ≤ 10 000, markdown | Optional. |
| `ownerId` | `UserId?` | Optional for LIVE (unowned is highlighted); required for FOLLOW_UP. |
| `teamId` | `TeamId?` | Required for FOLLOW_UP (completion rate per team, FR-ACT-06). If the caller leaves it out, it is set to the owner's `primaryTeamId` (from `admin.api` `UserSummary`) at creation or conversion. It does not change when the owner changes later. Reporting gives credit to this team only (decision H2). |
| `status` | `ActionStatus` | See §3.2. |
| `priority` | `URGENT` / `HIGH` / `MEDIUM` / `LOW` | Required for FOLLOW_UP (default MEDIUM). Optional for LIVE. |
| `dueDate`, `originalDueDate` | `LocalDate?` | Required for FOLLOW_UP. A calendar date in the org's time zone (from `admin`), with no time part (decision G4). `originalDueDate` is set once, for ageing/slip reporting. |
| `source` | `WEB` / `SLACK` / `API` / `RUNBOOK` / `PIR` / `TRACKER` | How it was created. |
| `runbookStep` | `RunbookStepRef?` | `serviceId`, `runbookLinkId`, `stepIndex` (FR-ACT-07). |
| `hypothesisIds` | set of `HypothesisId` (`context.api`) | Same incident only (FR-ACT-03). |
| `trackerLink` | `TrackerLink?` | FOLLOW_UP only. See §3.4. |
| `abandonReason` | string? | Required when a FOLLOW_UP is abandoned. |
| `createdBy`, `createdAt`, `updatedAt`, `completedAt` | `Actor`, `Instant` | `completedAt` set on DONE, cleared on reopen. |
| `version` | long | Optimistic locking; stale writes get `ConflictException` (409). |

**Invariants**

1. A LIVE action can only be **created** while the incident is Declared, Investigating, Identified or Mitigated (or re-opened). After Resolved, new work is a follow-up. *Design decision:* keeps "live" and "follow-up" clearly distinct as FR-ACT-05 asks.
2. A FOLLOW_UP can be created in any state from Declared to Closed (§4: follow-ups are tracked after Closed).
3. A FOLLOW_UP always has `ownerId`, `teamId`, `priority`, `dueDate`. `teamId` defaults to the owner's `primaryTeamId`; if the owner has no `primaryTeamId` and none is given, the request fails with 400. A due date set from Firebreak cannot be before today in the org's time zone; one received from the tracker is accepted as is.
4. Converting LIVE → FOLLOW_UP needs owner, priority and due date (team defaults as in 3); `number` and links are kept.
5. Only FOLLOW_UP actions can have a `trackerLink`; one link per action; one action per external issue.
6. Every write checks `IncidentAccess.canEdit` (FR-DEC-07). Reads check `canView`.

### 3.2 Action status machine

```
         ┌──────────────► DONE ──────┐
TODO ◄──►IN_PROGRESS ─────►│          │ reopen
  │          │             ▼          ▼
  └──────────┴──────────► ABANDONED ─► TODO
```

| From | Allowed to | Side effects |
|------|-----------|--------------|
| TODO | IN_PROGRESS, DONE, ABANDONED | |
| IN_PROGRESS | TODO, DONE, ABANDONED | |
| DONE | TODO, IN_PROGRESS (reopen) | clears `completedAt` |
| ABANDONED | TODO (reopen) | clears `abandonReason` |

Moving to the same status is a no-op (no event). DONE sets `completedAt`. "Open" means TODO or IN_PROGRESS.

### 3.3 Checklists

| Entity | Attributes | Rules |
|--------|-----------|-------|
| `ChecklistTemplate` (org config, FR-ADM-01) | `id`, `orgId`, `name`, `appliesTo` { `severityIds` (empty = all), `incidentTypeIds` (empty = all), `roleId?` }, `items[]`, `enabled`, `version` | `roleId` set ⇒ **role checklist** (FR-PPL-01); else **incident checklist** (severity/type, FR-ACT-04, FR-DEC-06). |
| `ChecklistTemplateItem` | `key`, `text` (1–200), `order`, `autoComplete` (`AutoCompleteRule`) | |
| `Checklist` (instance) | `id`, `incidentId`, `templateId`, `templateVersion`, `name`, `roleId?`, `items[]` | Items are **copied** at creation. *Design decision:* later template edits never change a running incident. |
| `ChecklistItem` | `id`, `text`, `order`, `autoComplete`, `status` OPEN / DONE / SKIPPED, `ownerId?`, `completedBy` (Actor), `completedAt`, `autoCompleted` bool, `skipReason?` | Role checklist items are owned by the current role holder. |

*Design decision:* checklist items are **not** Actions. Keeps the action board for real work; checklist progress shows next to it. SKIPPED (with reason) exists so "not applicable" items don't make completion look worse than it is.

**When checklists are created**

| Trigger | Result |
|---------|--------|
| `IncidentDeclared` | One instance per enabled incident template matching severity and type. |
| Severity or type changes | Add instances for templates that now match and were not added before. Nothing is removed. *Design decision:* history and progress are kept. |
| `RoleAssigned` (first time for that role in the incident) | One instance per role template for that role; items owned by the assignee. |
| `RoleAssigned` (reassign) / `RoleHandedOver` (handover, shift handover) | Open items move to the new holder; done items keep their `completedBy`. |
| Manual "Add checklist" by a Responder | Any enabled template can be added once per incident. |

Creating the same template twice for one incident is prevented (unique `incidentId + templateId + roleId`), so replayed events are harmless.

**Auto-completion** (*Design decision:* a small fixed set of rules, not a workflow engine — "advanced automation" is Later, §9.)

| `AutoCompleteRule` | Completes when | Example item |
|--------------------|----------------|--------------|
| `MANUAL` (default) | A person ticks it | "Notify support" |
| `ROLE_ASSIGNED(roleId)` | `people` publishes `RoleAssigned` for that role in the incident | "Assign IC" |
| `STATUS_UPDATE_PUBLISHED(audience?)` | `comms` publishes `StatusUpdatePublished` for the incident (optionally of a given audience) | "Post first update" |
| `PUBLIC_UPDATE_PUBLISHED` | `statuspage` publishes `PublicUpdatePublished` for the incident | "Post first status page update" |

- When an instance is created, current facts are checked through `people.api` (`RoleAssignmentService.current`), `comms.api` (`StatusUpdateService.list(incident, audience)`) and `statuspage.api` (`PublicIncidentQuery.findByIncident`), so an item whose trigger already happened (e.g. the declarer is IC by default, FR-PPL-02) starts as DONE. Event order therefore does not matter.
- Auto-completed items record `SystemActor("actions.checklist")`, `autoCompleted = true` and the source event id. A person may reopen them.
- An item is never auto-reopened (e.g. if the IC role is later removed).

**Default templates** seeded for each new org (editable): *Design decision* using the FR-ACT-04 examples.

| Template | Applies to | Items |
|----------|-----------|-------|
| "Incident basics" | all severities, all types | Assign IC (`ROLE_ASSIGNED(IC)`), Post first update (`STATUS_UPDATE_PUBLISHED(INTERNAL)`), Notify support (`MANUAL`) |
| One per built-in role (IC, Comms Lead, Scribe, Technical Lead) | that role | Short starter list, `MANUAL` |

### 3.4 Tracker link and two-way sync (FR-ACT-05, D5)

| `TrackerLink` attribute | Notes |
|-------------------------|-------|
| `tracker` | `JIRA` (MVP), `LINEAR`, `GITHUB` (v1) |
| `externalKey`, `url` | e.g. `OPS-123` |
| `syncState` | `SYNCED`, `PENDING`, `ERROR`, `REMOTE_DELETED` |
| `lastSyncedAt`, `lastRemoteVersion` | remote `updatedAt` or etag |
| `lastSynced` | snapshot of the synced field values at last successful sync (base for conflict checks) |
| `warnings[]` | e.g. "remote status not mapped", "assignee not a Firebreak user" |

**Synced fields:** title ↔ summary, status ↔ status (mapping owned by `integrations`), owner ↔ assignee, due date ↔ due date, priority ↔ priority. Description is sent once at issue creation only. *Design decision:* the tracker is the place for detailed discussion (§2.2 non-goal).

**Flow**

| Direction | How |
|-----------|-----|
| Firebreak → tracker | Each change to a synced field is written to an outbox row and sent by a worker through `IssueTracker.updateIssue`. Retries with backoff; `syncState = PENDING` until sent. Tracker down never blocks the action (NFR-02). |
| Tracker → Firebreak | `integrations` receives the webhook and calls `ExternalIssueSync.applyRemoteChange`. |
| Echo suppression | A remote change whose values equal `lastSynced` is ignored (stops ping-pong loops). |

**Linking an existing issue by key** (decision I7). A follow-up can be linked to an issue that already exists, instead of creating a new one, so teams do not get duplicate issues. This works for Jira from MVP, and for Linear and GitHub Issues when they arrive in v1.

| Step | Rule |
|------|------|
| 1. Look up | The user gives an issue key (e.g. `OPS-123`). `IssueTracker.fetch` reads it from the org's connected site. Not found or not reachable → 400 "issue not found". |
| 2. Uniqueness | The issue must not already be linked to another action (invariant 5) → else 409 naming the other action. The action must not already have a link → else 409. |
| 3. Preview | The link dialog shows the synced fields where the action and the issue differ. |
| 4. Link | On confirm, the link is stored with `syncState = PENDING` and `lastSynced` set from the fetched issue. Firebreak's values for the synced fields are then pushed to the issue through the outbox, as for a newly created issue. The issue's description and comments are not touched. |
| 5. After linking | The normal two-way sync and conflict rules below apply, unchanged. Unlinking leaves the issue in the tracker. |

*Design decision:* the follow-up is the record being tracked, so at link time Firebreak's values win; the preview makes this visible before anything changes.

**Conflict handling** — *Design decision:* field-level merge, last writer wins per field, nothing lost silently.

| Case | Result |
|------|--------|
| Different fields changed on each side | Both changes kept; no conflict. |
| Same field changed on both sides since `lastSynced` | The change with the later timestamp wins (tie: remote wins). The losing value is kept in the audit log and an `ActionSyncConflictResolved` event is published; the detail drawer shows "Jira changed X, your change was overwritten" (or the reverse). |
| Remote status has no mapping | Status not changed; warning added. |
| Remote assignee is not a Firebreak user / cleared | Local owner kept (follow-ups must have an owner, §3.1); warning added. |
| Remote due date cleared | Local due date kept; warning added. |
| Remote issue deleted or moved out of reach | `syncState = REMOTE_DELETED`; action kept, unlink offered. |
| Tracker unreachable | `PENDING`, retried; after 24 h of failures `ERROR` + `ActionSyncFailed`. |

### 3.5 Follow-up reminders and escalation (FR-ACT-06)

Org setting `FollowUpPolicy`: `remindBeforeDays` (default 2), `escalateAfterDaysOverdue` (default 7), `enabled`. Both day counts are **business days**: Monday to Friday in the org's time zone, with no holidays (decision G4, v1). A holiday calendar is a later addition. A daily job runs on business days only (org time zone, from `admin`) and does:

| Condition (open follow-up) | Notice | To |
|----------------------------|--------|----|
| due in `remindBeforeDays` business days or fewer | `DUE_SOON` | owner |
| due date passed | `OVERDUE` (once, then every 5 business days) | owner |
| overdue by ≥ `escalateAfterDaysOverdue` business days | `ESCALATED` (once) | owner, then the owner's team escalation contacts from `admin.api` `Directory.escalationContacts` (default team leads; decision L2) |

The due date itself stays a plain calendar date: a follow-up may be due on a Saturday, and it is late from the next day. Only the reminder counts skip weekends.

Each notice is sent once per action per level (tracked in `ReminderLog`), via `ActionNotifier` SPI, and published as an event.

### 3.6 Completion data (FR-ACT-06, FR-RPT-03, §10)

"Per team" means the follow-up's own `teamId` (decision H2), not every team the owner is in.

| Measure (per team, per period by due date) | Definition |
|---|---|
| `due` | follow-ups whose `dueDate` falls in the period, not ABANDONED |
| `doneOnTime` | DONE with `completedAt` ≤ end of `dueDate` (org time zone) |
| `doneLate`, `openOverdue`, `abandoned` | as named |
| `onTimeRate` | `doneOnTime / due` — the §10 metric (target ≥ 75%) |
| ageing | days open, days past `originalDueDate`, due-date change count |

ABANDONED follow-ups are left out of `due` and of `onTimeRate`, and are always reported next to the rate as their own count, so abandoning to improve the rate is visible (decision H6).

---

## 4. Module API (`com.firebreak.actions.api`)

```java
public interface ActionService {
  ActionView createLive(IncidentId id, CreateLiveAction cmd);       // title, ownerId?, description?, priority?, hypothesisId?, source, requestId?
  ActionView createFollowUp(IncidentId id, CreateFollowUp cmd);     // title, ownerId, teamId? (default: owner's primaryTeamId), priority, dueDate, description?, source, syncTo?
  ActionView linkExistingIssue(ActionId id, TrackerType t, String externalKey, long version); // decision I7, §3.4
  ActionView update(ActionId id, UpdateAction cmd, long version);   // title, description, ownerId, priority, dueDate, teamId (partial)
  ActionView changeStatus(ActionId id, ActionStatus to, String reason, long version);
  ActionView convertToFollowUp(ActionId id, ConvertToFollowUp cmd, long version);
  ActionView link(ActionId id, ActionLink link);                    // ActionLink = Hypothesis(HypothesisId) | TimelineEvent(UUID)
  ActionView unlink(ActionId id, ActionLink link);
  List<ActionView> createFromRunbook(IncidentId id, RunbookStepsCommand cmd); // serviceId, runbookLinkId, steps[]
}

public interface ActionQuery {
  Optional<ActionView> find(ActionId id);
  Optional<ActionView> findByNumber(IncidentId id, int number);     // for chat commands
  List<ActionView> list(IncidentId id, ActionFilter f);             // kind, status, ownerId, unownedOnly
  Page<ActionView> followUps(OrgId org, FollowUpFilter f, PageRequest p); // teamId, ownerId, status, overdue, dueFrom/To
  Page<ActionView> allFollowUpsForRebuild(OrgId org, PageRequest p); // v1, decision H4: bulk read for reporting's rebuild job; system callers only; includes restricted incidents; stable order by id
}

public interface ChecklistService {
  List<ChecklistView> list(IncidentId id);
  ChecklistView attach(IncidentId id, ChecklistTemplateId t);
  ChecklistItemView complete(ChecklistItemId item);
  ChecklistItemView reopen(ChecklistItemId item);
  ChecklistItemView skip(ChecklistItemId item, String reason);
}

public interface ChecklistTemplateService {                         // FR-ADM-01, Admin only
  List<ChecklistTemplateView> list(OrgId org);
  ChecklistTemplateView create(OrgId org, ChecklistTemplateDraft d);
  ChecklistTemplateView update(ChecklistTemplateId id, ChecklistTemplateDraft d, long version);
  void disable(ChecklistTemplateId id);                             // no hard delete: instances reference it
}

public interface FollowUpStatsQuery {                               // used by reporting
  List<TeamFollowUpStats> byTeam(OrgId org, LocalDate from, LocalDate to);
}

public interface ExternalIssueSync {                                // called by integrations on webhooks
  void applyRemoteChange(RemoteIssueChange change);                 // tracker, externalKey, remoteVersion, changedAt, fields
  void remoteIssueDeleted(OrgId org, TrackerType t, String externalKey);
}
```

- `requestId` makes Slack/API creation idempotent: a retried command returns the same action. *Design decision:* Slack retries slash commands.
- `ActionView` carries all §3.1 attributes plus `overdue` and `unowned` flags.

### 4.1 SPIs declared (`com.firebreak.actions.api.spi`, implemented by `integrations`)

```java
public interface IssueTracker {
  TrackerType type();                                               // JIRA, LINEAR, GITHUB
  boolean isConnected(OrgId org);
  RemoteIssue create(OrgId org, IssueDraft draft);                  // title, description, priority, dueDate, assignee UserId, teamId, actionId, incidentUrl
  RemoteIssue fetch(OrgId org, String externalKey);                 // used for "link existing issue" (decision I7); not found → TrackerRejectedException
  RemoteIssue update(OrgId org, String externalKey, IssueFieldChanges changes);
}
// RemoteIssue: externalKey, url, title, status (ActionStatus or null if unmapped), assignee UserId?, dueDate?, priority?, remoteVersion, updatedAt
// Failures throw TrackerUnavailableException (retry) or TrackerRejectedException (no retry, ERROR).

public interface ActionNotifier {
  void send(ActionReminder r);   // kind DUE_SOON|OVERDUE|ESCALATED|ASSIGNED, actionId, incidentId, title, dueDate, recipients (UserIds, TeamId?), link
}
```

`integrations` maps users to tracker accounts (by email from `admin`), chooses the tracker project (per team / org default) and maps tracker statuses to `ActionStatus`.

---

## 5. Events published (`com.firebreak.actions.api.events`)

All implement `IncidentEvent` (`orgId, incidentId, actor, occurredAt`) unless marked. Every change also publishes an `AuditEvent` (NFR-07). "Push" = relayed to web clients (NFR-03).

| Event | Extra fields | Push |
|-------|--------------|------|
| `ActionCreated` | actionId, number, kind, title, ownerId, teamId, status, priority, dueDate, source, runbookStep | yes |
| `ActionUpdated` | actionId, changes (field → before/after) for title, description, owner, priority, dueDate, team | yes |
| `ActionStatusChanged` | actionId, kind, from, to, reason, completedAt | yes |
| `ActionConvertedToFollowUp` | actionId, ownerId, teamId, priority, dueDate | yes |
| `ActionLinked` / `ActionUnlinked` | actionId, linkType (HYPOTHESIS), targetId | yes |
| `ActionTrackerLinked` / `ActionTrackerUnlinked` | actionId, tracker, externalKey, url | yes |
| `ActionSyncConflictResolved` | actionId, field, localValue, remoteValue, winner | yes |
| `ActionSyncFailed` | actionId, tracker, externalKey, error | yes |
| `FollowUpReminderSent` | actionId, kind (DUE_SOON/OVERDUE/ESCALATED), dueDate, ownerId, teamId | no |
| `ChecklistCreated` | checklistId, templateId, name, roleId, itemCount | yes |
| `ChecklistItemCompleted` | checklistId, itemId, text, autoCompleted, sourceEventId | yes |
| `ChecklistItemReopened` / `ChecklistItemSkipped` | checklistId, itemId, reason | yes |

Org-level template and policy changes publish `AuditEvent` only.

---

## 6. Events consumed

| Event (owner) | Assumed fields | Reaction |
|---------------|----------------|----------|
| `IncidentDeclared` (incident) | incidentId, severityId, typeId | Create matching incident checklists; check auto-complete facts. |
| `IncidentSeverityChanged` (incident) | incidentId, fromSeverityId, toSeverityId | Add newly matching checklists (§3.3). |
| `IncidentDetailsUpdated` (incident) | incidentId, title, typeId | If `typeId` changed: same as above (v1, FR-DEC-06). Incident publishes type changes in this event; there is no separate type-change event. |
| `IncidentStateChanged` (incident) | incidentId, from, to | On Resolved: mark the incident "has open live actions" so the UI prompts to finish, convert or abandon them (G4). Nothing is changed automatically. |
| `RoleAssigned` (people) | incidentId, roleId, roleKey, userId, previousUserId?, kind | Role checklist create/reassign; complete `ROLE_ASSIGNED` items. |
| `RoleHandedOver` (people) | incidentId, roleId, fromUserId, toUserId | Move open role-checklist items to the new holder (handovers and shift handovers publish this, not `RoleAssigned`). |
| `StatusUpdatePublished` (comms) | incidentId, audience, updateId | Complete `STATUS_UPDATE_PUBLISHED` items. |
| `PublicUpdatePublished` (statuspage) | incidentId, updateId, firstUpdate | Complete `PUBLIC_UPDATE_PUBLISHED` items. |
| `UserDeactivated` (admin) | userId | Open live actions → unowned (highlighted); open follow-ups flagged "owner left" on the team list. |

APIs called: `incident.api` (`IncidentAccess`, incident state, severity, type), `people.api` (`RoleDefinitionService`, `RoleAssignmentService.current`), `comms.api` (`StatusUpdateService.list(incident, audience)` — has a published update of audience X), `statuspage.api` (`PublicIncidentQuery.findByIncident` — has a public update been published), `context.api` (`HypothesisService.find` — hypothesis exists in same incident), `catalog.api` (runbook links), `admin.api` (users, teams, each user's `primaryTeamId` for the default `teamId`, org RBAC, org time zone).

---

## 7. REST API

Base `/api/v1`. "View"/"Edit" = `IncidentAccess.canView/canEdit` (includes paged-in users without a seat, FR-ADM-06). Writes take `version` and return 409 on a stale version.

| Method | Path | Purpose | Role |
|--------|------|---------|------|
| GET | `/incidents/{incidentId}/actions?kind&status&ownerId&unowned` | Action board / list | Viewer + View |
| POST | `/incidents/{incidentId}/actions` | Create live or follow-up (`kind` in body) | Responder + Edit |
| GET | `/incidents/{incidentId}/actions/{actionId}` | Detail | Viewer + View |
| PATCH | `/incidents/{incidentId}/actions/{actionId}` | Edit fields | Responder + Edit |
| POST | `/incidents/{incidentId}/actions/{actionId}/status` | `{status, reason?, version}` | Responder + Edit |
| POST | `/incidents/{incidentId}/actions/{actionId}/convert-to-follow-up` | LIVE → FOLLOW_UP | Responder + Edit |
| POST / DELETE | `/incidents/{incidentId}/actions/{actionId}/links` | `{type: HYPOTHESIS, targetId}` | Responder + Edit |
| POST | `/incidents/{incidentId}/actions/{actionId}/tracker-link` | `{tracker, mode: CREATE \| LINK_EXISTING, externalKey?, version}`; `externalKey` required for `LINK_EXISTING` (§3.4) | Responder + Edit |
| GET | `/incidents/{incidentId}/actions/{actionId}/tracker-link/preview?tracker&externalKey` | Fields that will change when linking an existing issue (§3.4 step 3) | Responder + Edit |
| DELETE | `/incidents/{incidentId}/actions/{actionId}/tracker-link` | Unlink (issue is not deleted) | Responder + Edit |
| POST | `/incidents/{incidentId}/actions/{actionId}/tracker-link/resync` | Retry / pull fresh | Responder + Edit |
| POST | `/incidents/{incidentId}/actions/from-runbook` | `{serviceId, runbookLinkId, steps[]}` (v1) | Responder + Edit |
| GET | `/incidents/{incidentId}/checklists` | Checklists with progress | Viewer + View |
| POST | `/incidents/{incidentId}/checklists` | Attach template `{templateId}` | Responder + Edit |
| POST | `/incidents/{incidentId}/checklists/{checklistId}/items/{itemId}/complete` \| `/reopen` \| `/skip` | Tick / untick / skip `{reason}` | Responder + Edit |
| GET | `/actions/follow-ups?teamId&ownerId&status&overdue&dueFrom&dueTo&page` | Org follow-up list (restricted incidents filtered out unless View) | Viewer |
| GET | `/actions/follow-ups/stats?teamId&from&to` | Completion data (v1); `abandoned` returned next to `onTimeRate` | Viewer |
| GET | `/checklist-templates` | List templates | Responder |
| POST / PUT | `/checklist-templates`, `/checklist-templates/{id}` | Create / update | Admin |
| POST | `/checklist-templates/{id}/disable` | Disable | Admin |
| GET / PUT | `/actions/settings` | `FollowUpPolicy` (v1) | GET Responder, PUT Admin |

Restricted incidents (NFR-08): stats include their follow-ups as counts only; titles never leave the API without View.

---

## 8. Frontend (`frontend/apps/web/src/features/actions/`)

| Item | Kind | Notes |
|------|------|-------|
| `ActionsPage` (route `/actions`) | page | Replaces the placeholder. Tabs: My follow-ups, Team follow-ups (filter by team, overdue, status), Stats (v1). |
| `ActionBoard` | component, shown as the **Actions tab** of the incident page (decision F6; no separate incident-scoped nav item) | Columns TODO / IN_PROGRESS / DONE / ABANDONED (last two collapsed). Unowned cards have a badge, icon and border (not colour only, NFR-10) and sort first. Filters: mine, unowned. Live updates via push. |
| `ActionQuickAdd` | component | Title + optional owner, Enter to save; usable on a phone (NFR-09). |
| `ActionDetailDrawer` | component | Edit fields, status, links to hypotheses, linked timeline entries (read from timeline `GET /timeline?actionId=`), tracker link with `TrackerSyncBadge` and warnings, conflict notes; "Link existing issue" (enter key, see the fields that will change, confirm). |
| `FollowUpForm` | component | Owner, team (pre-filled with the owner's `primaryTeamId` and updated when the owner is changed, until the user picks a team by hand), priority, due date (date picker in the org's time zone), "Create in Jira" or "Link existing Jira issue". Used by incident page and PIR. |
| `ChecklistPanel` | component | Checklists with progress bar, auto-completed tag, skip with reason. |
| `OpenActionsPrompt` | component | Shown after Resolved when live actions are still open: finish, convert or abandon. |
| `RunbookStepsPicker` | component (v1) | Pick a service runbook, edit steps, create actions. |
| `ChecklistTemplateEditor`, `FollowUpPolicySettings` | components | Exported for the Admin area (admin is a front end over this module's api, §3.1). |
| `api.ts`, `hooks.ts` | data | `useIncidentActions(incidentId)`, `useChecklists(incidentId)`, `useFollowUps(filter)`; subscribe to pushed action events. |

`index.ts` exports `ActionsPage` and the components the incident, PIR and admin features embed.

---

## 9. Dependencies

| Module | Why |
|--------|-----|
| `common` | Ids, `IncidentEvent`, `Actor`, `AuditEvent`, errors, `RequestContext`. |
| `admin` | Users, teams, each user's `primaryTeamId` (default follow-up team), org RBAC, org time zone; `UserDeactivated`. |
| `catalog` | Runbook links (FR-ACT-07). |
| `incident` | `IncidentAccess`, state, severity/type ids and events. |
| `people` | Role definitions (role checklists), current assignments, `RoleAssigned`. |
| `context` | Hypothesis lookup for links (FR-ACT-03). |
| `comms` | `StatusUpdatePublished`; "has update been published" query. |
| `statuspage` | `PublicUpdatePublished`; `PublicIncidentQuery` for the start-up check of external-update checklist items. |

Not depended on: `timeline` (it depends on us), `integrations` (SPI instead, §3.4). Used by: `timeline`, `pir`, `reporting`, `integrations`, `app`.

---

## 10. Non-functional requirements

| NFR | How it applies |
|-----|----------------|
| NFR-02 Degraded mode | Actions and checklists work from the web UI when Slack or the tracker is down; tracker sync is queued and retried. |
| NFR-03 Latency | Action and checklist events reach all viewers < 2 s. Board list endpoint p95 < 300 ms for 200 actions. |
| NFR-05 Scale | 50 concurrent incidents, 500 viewers on one board; follow-up list paged; daily reminder job handles 100 k open follow-ups per run. |
| NFR-06 Security | No tracker credentials here (owned by `integrations`). Inputs length-limited; markdown sanitised on render. |
| NFR-07 Audit | `AuditEvent` with before/after for every action, checklist, template and policy change, including sync-applied changes (actor `IntegrationActor("jira")`). |
| NFR-08 Privacy | `IncidentAccess` on every read and write, including org-wide follow-up lists and stats. |
| NFR-09 / NFR-10 | Board and quick-add usable on a phone; WCAG 2.1 AA (keyboard-movable cards, non-colour unowned indicator). |

---

## 11. Phasing

| Phase | Scope |
|-------|-------|
| **MVP** | Action entity, live actions (web, API, Slack via `integrations`), status machine, action board with unowned highlight; checklists by severity and role, default templates, admin template editor, auto-complete (`ROLE_ASSIGNED`, `STATUS_UPDATE_PUBLISHED`, `PUBLIC_UPDATE_PUBLISHED`); follow-ups with owner/team (default: owner's `primaryTeamId`)/priority/due date (calendar date, org time zone); Jira two-way sync with conflict handling, including linking an existing Jira issue by key (I7); open-actions prompt at resolution; follow-up list page. Store `completedAt`, `originalDueDate` from day one so v1 stats have history. |
| **v1** | Links to hypotheses and timeline events (FR-ACT-03); incident-type checklists (FR-DEC-06); reminders and escalation counted in business days Mon–Fri (G4), `FollowUpPolicy`, stats API for `reporting` with abandoned shown separately (FR-ACT-06, FR-RPT-03, H6); `allFollowUpsForRebuild` bulk read for reporting's rebuild job (H4); runbook steps as actions (FR-ACT-07); Linear and GitHub Issues trackers; `/incident action` from Microsoft Teams (handled in `integrations`, same api). |
| **Later** | Holiday calendar for business-day counts (G4); configurable auto-complete rules / workflows triggered by incident events (§9 "advanced automation"); AI-suggested follow-ups from PIR (§9 AI items). |

---

## 12. Acceptance criteria

1. Creating a live action with only a title returns 201 with status TODO, `number` = next in incident, `unowned = true`, and `ActionCreated` is published.
2. `integrations` calling `createLive` twice with the same `requestId` creates one action.
3. Creating a LIVE action on a Resolved incident returns 409; creating a FOLLOW_UP on a Closed incident succeeds.
4. Creating a FOLLOW_UP without owner, team, priority or due date returns 400 naming the missing fields.
5. Every transition not in §3.2 returns 409; DONE sets `completedAt`, reopening clears it; abandoning a follow-up without a reason returns 400.
6. Two users editing the same action with the same `version`: the second gets 409.
7. The board lists unowned open actions first and marks them with a non-colour indicator; an action owned by a deactivated user becomes unowned.
8. A Viewer gets 403 on any write; a user without View on a restricted incident gets 404 on its actions and does not see its follow-ups in `/actions/follow-ups`.
9. Declaring a SEV1 with the default template creates "Incident basics" with "Assign IC" already DONE (declarer is IC) and `autoCompleted = true`.
10. Publishing the first internal update completes "Post first update" within 2 s; "Notify support" stays OPEN until ticked.
11. Replaying `IncidentDeclared` or `RoleAssigned` does not create duplicate checklists.
12. Raising severity SEV3 → SEV1 adds SEV1-only templates and keeps existing progress.
13. Reassigning a role moves its open checklist items to the new holder.
14. Editing a template does not change checklists already created.
15. Creating a follow-up with "Create in Jira" calls `IssueTracker.create` and stores `externalKey`, `url`, `SYNCED`; when Jira is down the action is saved with `PENDING` and synced after recovery.
16. A Jira webhook moving the issue to Done sets the action DONE with actor `IntegrationActor("jira")`; the echo of our own change is ignored.
17. Same-field edits on both sides: later timestamp wins, `ActionSyncConflictResolved` is published and the losing value is in the audit log; different-field edits are both kept.
18. Unmapped remote status or unknown assignee leaves local values unchanged and adds a warning.
19. (v1) A follow-up due tomorrow (policy 2 days) triggers one `DUE_SOON` notice; 7 days overdue triggers one `ESCALATED`; re-running the job sends nothing new.
20. (v1) Stats for a team with 4 due follow-ups (3 done on time, 1 late) and 1 abandoned return `onTimeRate = 0.75`, `abandoned = 1`.
21. (v1) Linking a hypothesis from another incident returns 400; creating actions from 5 runbook steps creates 5 TODO actions in order with `source = RUNBOOK`.
22. Every write produces one `AuditEvent` with before/after.
23. Creating a follow-up without `teamId` stores the owner's `primaryTeamId`; if the owner has no `primaryTeamId` the request returns 400 naming `teamId`. Changing the owner later does not change `teamId`.
24. With org time zone `Asia/Kolkata`, a due date of today (in that zone) is accepted and yesterday's is rejected with 400; a follow-up due on 10 March and done at 23:30 local time on 10 March counts as `doneOnTime`.
25. Linking an existing Jira issue by key stores the link, shows the differing fields first, and pushes Firebreak's values; an unknown key returns 400; a key already linked to another action returns 409; no new Jira issue is created.
26. (v1) With `remindBeforeDays = 2`, a follow-up due on a Monday gets its `DUE_SOON` notice on the Thursday before (Saturday and Sunday are not counted); no reminder job runs on a weekend.
27. (v1) `allFollowUpsForRebuild` returns every follow-up of the org, including those of restricted incidents, and rejects non-system callers with 403.

---

## 13. Open questions and assumptions

| # | Question / assumption | Owner to confirm |
|---|-----------------------|------------------|
| 1 | **Resolved:** timeline ↔ action links (FR-ACT-03) are owned by `timeline` (`TimelineEntry.relatedActionIds`), which may depend on `actions` and validates the `ActionId`. `actions` stores no timeline ids; the action drawer reads linked entries from timeline REST. | timeline |
| 2 | Resolved: `actions` may now depend on `statuspage` (common §3.2); external-update items use `PUBLIC_UPDATE_PUBLISHED`, completed from `PublicUpdatePublished`. | — |
| 3 | Resolved: `people` still cannot depend on `actions`; the shift-handover open-actions list is composed in the frontend (people reads current state/hypotheses from `context` server-side). | — |
| 4 | Resolved: `catalog` stores runbook steps (v1, typed into the catalog); `RunbookStepsPicker` pre-fills from `ServiceCatalog.runbooks` and lets the user edit. | — |
| 5 | Resolved (decision L2): an overdue escalation goes to the owner, then the owner's team escalation contacts (`Directory.escalationContacts`, default team leads, decision D1) (§3.5). | — |
| 6 | Resolved (decision H6): ABANDONED follow-ups are left out of the §10 rate and shown separately (§3.6). | — |
| 7 | Event names and fields consumed in §6 match the owners' specs (`IncidentDeclared`, `IncidentSeverityChanged`, `IncidentDetailsUpdated`, `IncidentStateChanged`, `RoleAssigned`, `RoleHandedOver`, `StatusUpdatePublished`, `PublicUpdatePublished`, `UserDeactivated`). | incident, people, comms, statuspage, admin |
| 8 | **Assumption:** `people` stores role definitions only; the role's checklist (FR-PPL-01) lives here keyed by `RoleDefinitionId`. Same for incident types (FR-DEC-06) keyed by `IncidentTypeId`. | people, incident |
| 9 | **Assumption:** `integrations` owns tracker project choice, status mapping and user matching (by email), and calls `ExternalIssueSync` for inbound webhooks and `ActionService.createLive` for `/incident action`. | integrations |
| 10 | Start-up check in §3.3 uses existing owner apis: `comms.api.StatusUpdateService.list(incident, audience)`, `people.api.RoleAssignmentService.current`, `statuspage.api.PublicIncidentQuery.findByIncident`. | comms, people, statuspage |
| 11 | Resolved (decision G4): due dates are calendar dates in the org time zone; reminder day counts are business days Mon–Fri with no holidays (v1); holiday calendar later (§3.5). | — |
| 12 | Resolved (decision H2): a follow-up's `teamId` defaults to the owner's `primaryTeamId` (from `admin.api` `UserSummary`) and is the only team credited in reports (§3.1, §3.6). | — |
| 13 | Resolved (decision I7): an existing tracker issue can be linked by key; normal sync rules apply after linking (§3.4). | — |
| 14 | Resolved (decision F6): the action board is the Actions tab of the incident page; `/actions` stays the org-wide follow-up list (§8). | — |
| 15 | Resolved (decision H4): `ActionQuery.allFollowUpsForRebuild` gives `reporting` a bulk read for its v1 rebuild job (§4). | — |
