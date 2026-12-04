# firebreak-people — Module Spec

**Module:** `firebreak-people` (`com.firebreak.people`)
**Source:** `requirement.md` v0.3, `backend/firebreak-common/specs.md` (cross-module contracts), `README.md`
**Status:** Draft

---

## 1. Purpose and scope

People answers "who is responding, in what role, and have they been reached?" for every incident.

**In scope**

- Incident role definitions per org: Incident Commander (IC), Communications Lead, Scribe, Technical Lead, plus custom roles (FR-PPL-01, FR-ADM-01).
- Role assignment, reassignment, unassignment and handover with a handover note; declarer becomes IC (FR-PPL-02).
- On-call lookup per service and team, read live from PagerDuty / Opsgenie / Grafana OnCall through the `OnCallProvider` SPI; owning-team fallback when no tool is connected (FR-PPL-03, D2).
- Paging a person, team or service; acknowledgement tracking; automatic page of the on-call on declaration (FR-PPL-04, FR-DEC-04, NFR-02, NFR-04).
- Participant list: who joined, when, in which role, when they left (FR-PPL-06), including seatless paged responders (FR-ADM-06).
- Shift handovers (FR-PPL-07) and responder fatigue indicators (FR-PPL-08).
- Responder load data (pages and active hours per person) for `reporting` (FR-RPT-05).

**Out of scope**

| Concern | Owner |
|---------|-------|
| On-call schedules, rotations, escalation policies (no scheduler, D2) | external tool, reached via `integrations` |
| Service catalog: owning team, escalation path, runbooks, dependencies (FR-PPL-05) | `catalog` (consumed read-only) |
| Users, teams, contact methods, seats, org RBAC | `admin` |
| Incident membership / restricted visibility | `incident` |
| Role checklists and their completion (FR-ACT-04) | `actions` |
| Recording role/page events on the timeline, TTA (FR-DOC-01, FR-DOC-04) | `timeline` |
| Sending SMS / voice / push / Slack, calling on-call tool APIs | `integrations` (implements our SPIs) |
| Responder load dashboard (FR-RPT-05 UI) | `reporting` |

---

## 2. Requirements covered

| ID | Summary | Pri | Phase |
|----|---------|-----|-------|
| FR-PPL-01 | Built-in + custom incident roles with description and checklist | M | MVP |
| FR-PPL-02 | Declarer is IC by default; assign / reassign / hand over with handover note | M | MVP |
| FR-PPL-03 | Show who is on call per service from the connected tool; owning team if none | M | MVP |
| FR-PPL-04 | Page person / team / service; tool escalation policy or direct push/SMS/voice/Slack; track acks | M | MVP |
| FR-PPL-05 | Service catalog used to suggest who to pull in (consumed from `catalog`) | M | MVP |
| FR-PPL-06 | Participant list with role, joined and left times | M | MVP |
| FR-PPL-07 | Shift handovers with prompted summary | S | v1 |
| FR-PPL-08 | Responder fatigue indicators and rotate prompt | C | Later |
| FR-DEC-04 | Page on-call for affected services on declaration (paging part only) | M | MVP |
| FR-DEC-06 | Incident types carry default roles (roles part only) | S | v1 |
| FR-ADM-01 | Configure roles (roles part only) | M | MVP |
| FR-ADM-06 | Paged person takes part without a seat; admin told afterwards | S | MVP (participation) / v1 (admin notice) |
| FR-RPT-05 | Responder load data (pages and hours per person/team) | C | Later |
| NFR-02 | Paging falls back to SMS/voice when chat or an integration is down | — | MVP |
| NFR-04 | Pages dispatched within 10 s of trigger (p99) | — | MVP |
| D2 | On-call read from integrations only; direct paging built in | — | MVP |

---

## 3. Domain model

All entities carry `orgId`. Ids local to this module (`RoleDefinitionId`, `RoleAssignmentId`, `PageId`, `ShiftHandoverId`) live in `people.api`.

### 3.1 RoleDefinition (org config)

| Attribute | Type | Notes |
|-----------|------|-------|
| id, orgId | ids | |
| key | string | `IC`, `COMMS_LEAD`, `SCRIBE`, `TECH_LEAD` for built-ins; slug for custom |
| name, description | string | description shown when assigning (FR-PPL-01) |
| builtIn | boolean | |
| incidentTypeIds | set | v1, FR-DEC-06: role is a default slot for these types; empty = all types |
| sortOrder, archived | int, boolean | |

Invariants: the four built-ins exist for every org (seeded on first access); built-ins can be renamed and re-described but not archived; `IC` key is fixed; `key` unique per org; archived roles stay readable on past incidents.

**Design decision:** the role → checklist link is stored in `actions` keyed by `RoleDefinitionId`, not here — `actions` owns checklist templates (common §3.1) and may depend on `people`, so people never holds an id it cannot validate.

### 3.2 RoleAssignment

| Attribute | Notes |
|-----------|-------|
| id, incidentId, roleId, userId | |
| assignedAt, assignedBy (Actor) | |
| kind | `DEFAULT_DECLARER`, `ASSIGNED`, `REASSIGNED`, `HANDOVER`, `SHIFT_HANDOVER` |
| endedAt, endedReason | `REPLACED`, `UNASSIGNED` |
| handoverNote | required for `HANDOVER`/`SHIFT_HANDOVER`, optional for `REASSIGNED` (FR-PPL-02) |
| shiftHandoverId | set when created by a shift handover |

Invariants:
- At most one active holder per role per incident; one person may hold several roles. **Design decision:** one clear owner per role avoids "nobody is driving / too many cooks" (§1).
- Once an IC is set, IC can be reassigned or handed over but not unassigned while the incident is open.
- Assignments are never deleted; history is the list of ended rows (feeds the PIR participants section, FR-DOC-05).
- Assigning a role to someone not yet a participant makes them a participant (source `ROLE`).

### 3.3 Participant

| Attribute | Notes |
|-----------|-------|
| incidentId, userId | unique pair |
| sessions | list of `(joinedAt, leftAt?, joinSource, leaveReason?)` — rejoining opens a new session |
| joinSource | `DECLARER`, `ROLE`, `PAGE_ACK`, `SELF`, `CHAT_CHANNEL` |
| seatless | true if user has no Admin/Responder seat and joined via a page (FR-ADM-06); includes provisional Viewers (§3.4a) |
| fatiguePromptedAt | last session's prompt time (FR-PPL-08) |

Derived for display: current roles, first joined, last left, `activeFor` = now − current session `joinedAt`.
**Design decision:** when the incident reaches Resolved or Declined, open sessions close with `leaveReason = INCIDENT_ENDED`, so active hours (FR-RPT-05) stop counting.

### 3.4 Page and page lifecycle

| Attribute | Notes |
|-----------|-------|
| id, incidentId | |
| target | `PERSON(userId)`, `TEAM(teamId)`, `SERVICE(serviceId)` |
| route | `ON_CALL_TOOL`, `DIRECT`, `FALLBACK_DIRECT` |
| reason | `DECLARATION` (FR-DEC-04) or `MANUAL` |
| message, severitySnapshot | restricted incidents send no title, only id + severity (FR-DEC-07, NFR-08) |
| triggeredBy, triggeredAt, dispatchedAt | dispatch latency = dispatchedAt − triggeredAt (NFR-04) |
| tool, providerRef | e.g. PagerDuty incident id, for acks and resolve |
| recipients | `(userId?, displayName, externalRef?)`; resolved on-call people or direct target |
| deliveries | `(channel, recipient, attemptedAt, result, error)` — PUSH / SMS / VOICE / SLACK / TOOL |
| state, acknowledgedBy, acknowledgedAt, ackSource | ackSource: `TOOL`, `WEB`, `LINK`, `SMS`, `VOICE`, `SLACK` |
| endedAt, endReason | |

```
TRIGGERED ──dispatch ok──► DISPATCHED ──ack──► ACKNOWLEDGED
    │                          │  └── ack timeout (direct only) ──► UNACKNOWLEDGED
    │                          └── cancel / incident ended ──► CANCELLED
    ├── all routes failed ──► FAILED
    └── cancel ──► CANCELLED
```

| Rule | Detail |
|------|--------|
| Routing | SERVICE → service's on-call tool escalation policy (from `catalog`). TEAM → team's on-call reference (from `admin`). PERSON → DIRECT by default; may use the tool if the person maps to a tool user (FR-PPL-04). |
| No tool connected (decision D1) | SERVICE/TEAM page goes DIRECT to the owning team's **escalation contacts** (§3.6a). If none are set, to the team leads; if the team has no leads, to all team members (FR-PPL-03 fallback). |
| Tool down (NFR-02) | If the tool call fails or times out, route becomes `FALLBACK_DIRECT`: SMS + voice to the last known on-call people for that target (cache, §3.6), else the owning team's escalation contacts (as above). |
| Broken on-call reference (decision D3) | If the tool says the service's on-call reference does not exist, the lookup returns `OnCallAnswer.warning = REFERENCE_NOT_FOUND`, the UI shows "On-call reference is broken — tell an admin", and paging falls back to the owning team as above. In v1 `catalog` also checks references on save. |
| Direct channels | Requester picks from push / SMS / voice / Slack; default from settings. Push is browser web push only (decision I2). If Slack or push fails, SMS + voice are tried (NFR-02). |
| Ack timeout (direct only, decision D2) | Each channel waits `directAckTimeout` (default 5 min) for an ack, then the page moves to the next channel in `defaultDirectChannels` order. After the last channel times out, the page ends `UNACKNOWLEDGED`. **Design decision:** tool pages follow the tool's own escalation policy, so Firebreak does not re-escalate them. |
| Paged person without an account (decision A7) | See §3.4a. |
| First ack wins | Later acks on the same page are recorded as deliveries and still add the person as participant; state does not change. |
| Ack side effects | Acker becomes participant (`PAGE_ACK`), gets incident membership/edit rights, seatless flag set if needed (FR-ADM-06). |
| Incident ended | On Resolved / Declined, open pages → `CANCELLED`; tool incidents resolved via SPI. |
| Idempotent | Declaration pages are keyed `(incidentId, serviceId, DECLARATION)`; redelivered events create no duplicate page. |
| Service added after declaration (decision C6) | Not paged automatically. The incident page suggests "Page on-call for *service*?" with a one-click button that creates a normal `MANUAL` SERVICE page. Applies to every severity. |

### 3.4a Paged person without a Firebreak account (decision A7)

When the on-call tool (or Slack) names a responder whose email matches no Firebreak user:

1. People asks `admin` to create a **provisional Viewer** from that email and name (`PagedParticipation.provisionPagedUser`, see §13 A2). `admin` sends a one-time email sign-in link.
2. People pages them as usual (through the tool, or direct to that email / tool contact) and calls `grantPagedParticipation` and `IncidentMembershipService.addMember(…, PAGED)` for the new user.
3. After signing in by the link, they can act in **that** incident without a seat (FR-ADM-06). They show as seatless in the participant list.

If the responder has no email at all (tool user with no email), they are shown and paged by name through the tool only, and are not given an account.

### 3.5 ShiftHandover (v1, FR-PPL-07)

| Attribute | Notes |
|-----------|-------|
| id, incidentId, fromUserId, toUserId, createdBy, createdAt | |
| roleIds | roles moved from outgoing to incoming |
| stateSummary, openActionsSummary, currentHypothesis, notes | text; prompted sections from FR-PPL-07 |
| outgoingLeaves | boolean; closes outgoing participant session |

Invariant: completing a handover creates one `RoleAssignment(kind=SHIFT_HANDOVER)` per role, all in one transaction, with the summary as handover note. **Design decision:** `ShiftHandoverService.prefill` builds `stateSummary` and `currentHypothesis` server-side from `context.api` (`CurrentStateService.current`, `HypothesisService.list(OPEN/CONFIRMED)`; people may depend on context, common §3.2). `openActionsSummary` is still composed in the frontend from the `actions` REST API, because `people` may not depend on `actions`. The backend stores the edited text.

### 3.6 PeopleSettings (org config) and caches

| Setting | Notes |
|---------|-------|
| defaultDirectChannels | ordered subset of PUSH, SLACK, SMS, VOICE; also the escalation order after each ack timeout |
| directAckTimeout | duration; default 5 min (decision D2) |
| fatigueThreshold | duration or null; default null = fatigue prompts off. When an admin turns it on, the form suggests 4 h (decision D2, FR-PPL-08) |

On-call lookup cache: last successful answer per service/team, TTL 60 s for display, kept up to 24 h only as the NFR-02 fallback recipient list. **Design decision:** a read cache, not a schedule, so it stays within D2.

### 3.6a Team escalation contacts (decision D1)

Stored by `admin` on the Team (`leadIds`, `escalationContactIds`). People reads the resolved list with `admin.api.Directory.escalationContacts(org, team)`: the escalation contacts if set, else the team leads, else all ACTIVE members. People stores no copy; it is used for SERVICE/TEAM pages when no on-call tool covers the target, and as the last fallback when the tool is down.

---

## 4. Module API (`com.firebreak.people.api`)

### 4.1 Services (brief signatures)

```java
interface RoleDefinitionService {            // FR-PPL-01, FR-ADM-01
  List<RoleDefinition> list(OrgId org, boolean includeArchived);
  RoleDefinition create(OrgId org, NewRoleDefinition def);
  RoleDefinition update(RoleDefinitionId id, RoleDefinitionChanges changes);
  void archive(RoleDefinitionId id);
  List<RoleDefinition> defaultsForType(OrgId org, IncidentTypeId type); // v1, FR-DEC-06
}
interface RoleAssignmentService {            // FR-PPL-02
  List<RoleAssignmentView> current(IncidentId incident);
  List<RoleAssignmentView> history(IncidentId incident);
  Optional<UserId> holderOf(IncidentId incident, String roleKey);       // e.g. comms reminders (FR-COM-02)
  RoleAssignmentView assign(IncidentId incident, RoleDefinitionId role, UserId user, @Nullable String note);
  RoleAssignmentView handOver(IncidentId incident, RoleDefinitionId role, UserId to, String note);
  void unassign(IncidentId incident, RoleDefinitionId role);
}
interface ParticipantService {               // FR-PPL-06, FR-PPL-08
  List<ParticipantView> list(IncidentId incident);
  ParticipantView join(IncidentId incident, UserId user, JoinSource source);
  void leave(IncidentId incident, UserId user);
  boolean isActiveParticipant(IncidentId incident, UserId user);
}
interface OnCallService {                    // FR-PPL-03
  OnCallAnswer forService(ServiceId service);
  OnCallAnswer forTeam(TeamId team);
  List<OnCallAnswer> forIncident(IncidentId incident);                  // affected services + suggestions (FR-PPL-05)
}
interface PagingService {                    // FR-PPL-04
  PageView page(IncidentId incident, PageTarget target, PageOptions options);
  void cancel(PageId page);
  PageView acknowledge(PageId page, UserId user, AckSource source);
  void recordProviderAck(OrgId org, OnCallTool tool, String providerRef, ExternalResponder who, Instant at); // tool webhooks
  void recordDeliveryStatus(PageId page, PageChannel channel, DeliveryStatus status, @Nullable String error);
      // integrations: late provider status callbacks (e.g. SMS undelivered) after deliver() returned; may trigger the next fallback channel
  List<PageView> list(IncidentId incident);
}
interface ShiftHandoverService {             // FR-PPL-07 (v1)
  ShiftHandoverDraft prefill(IncidentId incident);                      // current state + hypotheses from context.api
  ShiftHandoverView complete(IncidentId incident, ShiftHandoverRequest request);
  List<ShiftHandoverView> list(IncidentId incident);
}
interface ResponderLoadQuery {               // FR-RPT-05 (later)
  List<ResponderLoad> load(OrgId org, Instant from, Instant to, @Nullable TeamId team); // pages received/acked, active hours, incidents
}
interface PeopleSettingsService { PeopleSettings get(OrgId org); PeopleSettings update(OrgId org, PeopleSettings s); }
interface PeopleBulkQuery {                  // v1, decision H4: reporting rebuild job; read-only, system callers only
  BulkPage<PeopleBulkRecord> page(OrgId org, String cursor, int size);  // role assignments, pages, participants in a stable order
}
```

`OnCallAnswer` = `(targetRef, source: PAGERDUTY | OPSGENIE | GRAFANA_ONCALL | OWNING_TEAM_FALLBACK, responders: List<OnCallResponder(userId?, name, email, level, until?)>, fetchedAt, stale, warning?: REFERENCE_NOT_FOUND | TOOL_NOT_CONNECTED)`. `warning` is how a broken catalog on-call reference shows up in MVP (decision D3).

### 4.2 SPIs declared (`com.firebreak.people.api.spi`, implemented by `integrations`)

```java
interface OnCallProvider {                   // one bean per tool; D2, FR-PPL-03/04
  OnCallTool tool();                                        // PAGERDUTY, OPSGENIE, GRAFANA_ONCALL
  boolean isConnected(OrgId org);
  List<OnCallResponder> currentOnCall(OrgId org, OnCallRef ref);         // ref = schedule/policy/service id in the tool
  ProviderPage trigger(OrgId org, OnCallRef ref, PageMessage msg);       // runs the tool's escalation policy
  void resolve(OrgId org, String providerRef);
}
interface DirectPageChannel {                // built-in push / SMS / voice / Slack; NFR-02
  PageChannel channel();                                    // PUSH, SMS, VOICE, SLACK
  boolean isAvailable(OrgId org);
  DeliveryResult deliver(OrgId org, ContactMethod to, PageMessage msg, AckLink ackLink);
}
```

Every SPI call runs with a 3 s timeout so a failed tool still leaves time for fallback within the 10 s budget (NFR-04).

`ContactMethod` comes from `admin` (phone numbers live on the User's contact methods, decision I3). For `PUSH`, people passes the user; `integrations` looks up that user's browser web-push registrations, which it stores (decisions I2, I3).

---

## 5. Events published (`com.firebreak.people.api.events`)

All implement `IncidentEvent` (orgId, incidentId, actor, occurredAt) and are pushed to clients unless noted. Each change also emits an `AuditEvent`.

| Event | Extra fields | Main consumers |
|-------|--------------|----------------|
| `RoleAssigned` | roleId, roleKey, userId, previousUserId?, kind, note? | timeline, actions (role checklists), integrations (channel invite, pinned roles), reporting (declared → IC) |
| `RoleHandedOver` | roleId, roleKey, fromUserId, toUserId, note, shiftHandoverId? | timeline, actions, integrations |
| `RoleUnassigned` | roleId, roleKey, userId | timeline, actions |
| `ParticipantJoined` | userId, joinSource, seatless | timeline, reporting, integrations (channel invite); pir reads participants via `ParticipantService` |
| `ParticipantLeft` | userId, leaveReason, activeDuration | timeline, reporting |
| `PageTriggered` | pageId, targetType, targetId, route, reason | timeline, reporting (page target) |
| `PageDispatched` | pageId, route, tool?, channels, fallback, dispatchLatencyMs | timeline, reporting, integrations (invite paged users to channel) |
| `PageAcknowledged` | pageId, acknowledgedBy?, ackSource, ackAt | timeline (TTA, FR-DOC-04), reporting |
| `PageUnacknowledged` | pageId | timeline |
| `PageFailed` | pageId, reason | timeline |
| `PageCancelled` | pageId, reason | timeline |
| `ShiftHandoverCompleted` | shiftHandoverId, fromUserId, toUserId, roleIds | timeline |
| `ResponderFatigueThresholdReached` | userId, activeSince, activeDuration | pushed to IC only; not on timeline |

Role definition and settings changes publish `AuditEvent` only (no feature event).

---

## 6. Events consumed

| Event (module) | Reaction |
|----------------|----------|
| `IncidentDeclared` (incident) | 1) If declarer is a `UserActor`, assign IC (`DEFAULT_DECLARER`) and add as participant (FR-PPL-02). Otherwise leave IC empty and flag "Assign IC". 2) For each `affectedServiceId`, create a `DECLARATION` page to the service's on-call (FR-DEC-04). 3) v1: show default role slots for `type` (FR-DEC-06). |
| `IncidentStateChanged` (incident) | To Resolved / Declined: cancel open pages (resolve in tool), close participant sessions, stop fatigue timers. Re-opened: nothing automatic; responders rejoin or are paged. |
| `AffectedServicesChanged` (incident) | Not consumed by the backend. **Decision C6:** no auto-page; the web UI receives the pushed event and shows a one-click paging suggestion for each added service. |
| `IncidentSeverityChanged` (incident) | Not consumed. **Design decision:** requirements tie paging to declaration and manual escalation only. |

Inbound calls from `integrations` (through the `api` services above, not events): on-call tool ack webhooks → `recordProviderAck`; SMS reply / voice keypress / Slack button acks → `acknowledge`; Slack channel join/leave → `ParticipantService.join/leave` with `CHAT_CHANNEL`; Slack commands for paging and roles → `PagingService` / `RoleAssignmentService`.

---

## 7. REST API

Base `/api/v1`. "canView/canEdit" = `incident.api.IncidentAccess` (FR-DEC-07, NFR-08). Paged participants count as canEdit (FR-ADM-06).

| Method | Path | Role required | Purpose |
|--------|------|---------------|---------|
| GET | `/incident-roles` | Viewer | List role definitions |
| POST | `/incident-roles` | Admin | Create custom role |
| PUT | `/incident-roles/{roleId}` | Admin | Edit name/description/types |
| DELETE | `/incident-roles/{roleId}` | Admin | Archive custom role |
| GET / PUT | `/people/settings` | Responder / Admin | Paging and fatigue settings || GET | `/incidents/{id}/roles` | canView | Current holders + empty slots |
| GET | `/incidents/{id}/roles/history` | canView | All assignments with notes |
| PUT | `/incidents/{id}/roles/{roleId}` | canEdit | Assign / reassign `{userId, note?}` |
| POST | `/incidents/{id}/roles/{roleId}/handover` | holder, IC or Admin | Hand over `{toUserId, note}` |
| DELETE | `/incidents/{id}/roles/{roleId}` | canEdit (not IC) | Unassign |
| GET | `/incidents/{id}/participants` | canView | List with roles, sessions, activeFor, fatigue flag |
| POST / DELETE | `/incidents/{id}/participants/me` | canView / participant | Join / leave |
| GET | `/services/{serviceId}/on-call` | Responder | On-call for one service |
| GET | `/teams/{teamId}/on-call` | Responder | On-call for one team |
| GET | `/incidents/{id}/on-call` | canView | On-call for affected services + suggestions |
| POST | `/incidents/{id}/pages` | canEdit | Page `{targetType, targetId, message?, channels?}` |
| GET | `/incidents/{id}/pages` | canView | Pages with state and deliveries |
| POST | `/incidents/{id}/pages/{pageId}/cancel` | canEdit | Cancel |
| POST | `/pages/{pageId}/acknowledge` | paged user (session) or signed ack token | Acknowledge from link / web |
| GET / POST | `/incidents/{id}/shift-handovers` | canView / canEdit | List / complete shift handover (v1) |
| GET | `/incidents/{id}/shift-handovers/prefill` | canEdit | Draft summary with current state and hypotheses from `context` (v1) |

Errors: `409 Conflict` for second active holder or unassigning IC; `422` for handover without note; `404` (not 403) for restricted incidents the caller cannot see.

---

## 8. Frontend (`frontend/apps/web/src/features/people/`)

| Component / page | Where used | Notes |
|------------------|-----------|-------|
| `PeoplePage` (replaces placeholder) | `/people` nav area | Org-wide "Who's on call" lookup by service or team, with source badge and fallback marker (FR-PPL-03) |
| `IncidentRolesPanel` | incident page | Role slots, holder, "Assign IC" highlight when empty, assign / reassign picker |
| `HandoverDialog` | roles panel | Required note; shows role description |
| `ParticipantsPanel` | incident page | Joined/left times, roles, active time, seatless badge, fatigue badge (later) |
| `PageDialog` | incident page | Pick person / team / service; shows current on-call and catalog suggestions; channel choice for persons; "broken on-call reference" warning (D3) |
| `PageSuggestionBanner` | incident page | On `AffectedServicesChanged` with added services: "Page on-call for *service*?" with one-click **Page** (C6); dismissible |
| `PagesList` | incident page | Live page state, deliveries, fallback used, who acked |
| `ShiftHandoverDialog` (v1) | incident page | Current state and hypotheses from `GET …/shift-handovers/prefill` (server reads `context`); open actions added in the frontend from the `actions` API |
| `FatigueBanner` (later) | incident page, IC only | "X active for 4h 10m — rotate?" with link to shift handover |
| `RoleDefinitionsSettings`, `PeopleSettingsForm` | exported for the admin settings area | FR-ADM-01; settings form shows 5 min ack timeout and, when fatigue is switched on, prefills 4 h (D2). Team escalation contacts are edited on admin's team page (D1) |
| `AcknowledgePage` | route `/pages/:pageId/ack` | One-tap ack from push/SMS link; mobile first (NFR-09), WCAG 2.1 AA (NFR-10) |

Live updates come from the app's real-time channel relaying §5 events (NFR-03).

---

## 9. Dependencies (common §3.2)

| Module | Why |
|--------|-----|
| `common` | Ids, `IncidentEvent`, `Actor`, `AuditEvent`, `RequestContext`, errors |
| `admin` | Users, contact methods, teams and members, team escalation contacts (`Directory.escalationContacts`, D1), team on-call reference, seat type, org RBAC; record seatless participation (FR-ADM-06); create provisional Viewers for paged people without an account (A7) |
| `catalog` | Service owning team and on-call tool reference (FR-PPL-03/05) |
| `incident` | `IncidentDeclared`, `IncidentStateChanged`; incident summary, `IncidentAccess`; grant membership to paged responders (`IncidentMembershipService.addMember(…, PAGED / ROLE_ASSIGNED)`) |
| `context` | Current state and hypotheses for the shift-handover prefill (FR-PPL-07, v1) |

Not allowed and not used: `actions`, `comms`, `timeline`, `integrations` (reached via SPI).

---

## 10. Non-functional requirements

| NFR | How this module meets it |
|-----|--------------------------|
| NFR-04 | Declaration pages created in the `IncidentDeclared` listener; dispatch on a dedicated executor; 3 s SPI timeouts; metric `paging.dispatch.latency` with p99 alert at 10 s. |
| NFR-02 | Fallback chain tool → direct SMS/voice; Slack/push failure → SMS/voice; uses cached on-call list when the tool is down. |
| NFR-01 / NFR-12 | Paging path has no dependency on Slack; Firebreak's own monitoring must not use this paging pipeline. |
| NFR-03 | Role, participant and page changes pushed to viewers in < 2 s. |
| NFR-05 | 1,000 services / 50 concurrent incidents: on-call cache per service; one page per affected service. |
| NFR-07 | `AuditEvent` on every assignment, page, settings and role-definition change. |
| NFR-08 / FR-DEC-07 | Access checked on every endpoint; restricted incident titles not sent in page messages. |
| NFR-09 / NFR-10 | Ack page and roles panel usable on phone; accessible. |

---

## 11. Phasing

| Phase | Scope |
|-------|-------|
| MVP | Role definitions (built-in + custom), assignment / reassign / handover, declarer as IC, on-call lookup (3 tools + team escalation-contacts fallback, D1; broken-reference warning, D3), paging person/team/service, direct web push/SMS/voice/Slack, channel-by-channel ack timeout (5 min, D2), fallback, acks, declaration paging, one-click paging suggestion for later services (C6), provisional Viewers for paged people without an account (A7), participants, seatless participation, load events emitted |
| v1 | Shift handovers (FR-PPL-07), incident-type default roles (FR-DEC-06), admin notice for seatless participants (FR-ADM-06 seat management), `PeopleBulkQuery` for the reporting rebuild (H4) |
| Later | Responder fatigue (FR-PPL-08), `ResponderLoadQuery` for load report (FR-RPT-05) |

---

## 12. Acceptance criteria

1. A new org lists IC, Communications Lead, Scribe and Technical Lead, each with a description; built-ins cannot be archived; an Admin can add, edit and archive a custom role (FR-PPL-01, FR-ADM-01).
2. Declaring an incident as a user makes that user IC and a participant, and publishes `RoleAssigned(kind=DEFAULT_DECLARER)` (FR-PPL-02).
3. Assigning a role that already has a holder ends the old assignment and leaves exactly one active holder.
4. Handover without a note returns 422; with a note, history shows from, to, note and time (FR-PPL-02).
5. Unassigning IC on an open incident returns 409.
6. For a service mapped to PagerDuty, Opsgenie or Grafana OnCall, `GET /services/{id}/on-call` returns the tool's current on-call; with no tool connected it returns the owning team with source `OWNING_TEAM_FALLBACK` (FR-PPL-03).
6a. With no tool connected, a team page goes to the team's escalation contacts; with none set, to the team leads; with no leads, to all members (D1).
6b. When the tool reports the service's on-call reference as unknown, the answer has `warning = REFERENCE_NOT_FOUND` and paging falls back to the owning team (D3).
7. Declaring with two affected services creates two `DECLARATION` pages; replaying `IncidentDeclared` creates none (FR-DEC-04).
8. In a load test, 99% of pages reach `DISPATCHED` within 10 s of trigger (NFR-04).
9. With the on-call tool stubbed to time out, the page is dispatched by SMS and voice to the cached on-call within 10 s and `PageDispatched.fallback = true` (NFR-02).
10. With the Slack channel failing, a direct page to a person is still sent by SMS.
11. An ack from the tool webhook, the ack link, or the web UI moves the page to `ACKNOWLEDGED` once; the acker appears as participant with source `PAGE_ACK` (FR-PPL-04, FR-PPL-06).
12. A new org has `directAckTimeout = 5 min` and fatigue off. An unacknowledged direct page with channels PUSH, SMS, VOICE moves to SMS after 5 min, to VOICE after 10 min, and ends `UNACKNOWLEDGED` after 15 min (D2).
13. A Viewer paged into a restricted incident can open it, take actions and be assigned a role without a seat (FR-ADM-06).
13a. When the on-call tool returns a responder whose email matches no user, a provisional Viewer is created, paged, made a `PAGED` member, and after signing in by the email link can act in that incident without a seat (A7).
13b. Adding an affected service after declaration creates no page; the incident page shows a paging suggestion, and one click creates a `MANUAL` page for that service (C6).
14. Resolving the incident cancels open pages and closes all participant sessions.
15. Participants list shows join and leave times for each session and current roles (FR-PPL-06).
16. A user who cannot view a restricted incident gets 404 from every endpoint in §7 for it (NFR-08).
17. (v1) A shift handover moves all chosen roles to the incoming person in one step and stores the summary (FR-PPL-07).
18. (Later) With fatigue switched on, the form suggests 4 h; with a 4 h threshold, the IC gets one fatigue prompt per participant session after 4 h active (FR-PPL-08, D2).

---

## 13. Open questions and assumptions

| # | Item |
|---|------|
| A1 | **Assumption (incident):** `IncidentDeclared` carries `declaredBy` (UserId) and `source`, plus the event `actor`; Slack and web declarations arrive as `UserActor`. People calls `IncidentMembershipService.addMember(incidentId, userId, PAGED)` for everyone it pages (and `ROLE_ASSIGNED` for role holders); `IncidentAccess.canEdit` returns true for `PAGED` members, so seatless paged responders can act in every module (FR-ADM-06). |
| A2 | **Assumption (admin):** `admin.api.Directory` exposes user contact methods, user lookup by email, team members and the team's on-call reference (§8 Team); `AccessPolicy` gives the seat/role; people calls `PagedParticipation.grantPagedParticipation(orgId, userId, incidentId, pagedAt)` when it pages a user and `endPagedParticipation` when the incident ends or they are removed (admin OQ1). For decision A7, admin also offers `PagedParticipation.provisionPagedUser(orgId, email, displayName, incidentId) → UserId` (creates a provisional Viewer and sends the one-time sign-in link; returns the existing user if the email already exists). For decision D1, `Directory.escalationContacts(org, team)` returns the team's escalation contacts, else leads, else all ACTIVE members. |
| A3 | **Assumption (catalog):** `catalog.api` gives, per service, the owning team and an on-call reference `(tool, externalId)`. |
| A4 | **Assumption (actions):** `actions` stores the role → checklist template link by `RoleDefinitionId` and starts the checklist on `RoleAssigned` / `RoleHandedOver` (FR-ACT-04). |
| A5 | **Assumption (integrations):** implements `OnCallProvider` per tool and `DirectPageChannel` per channel; routes tool ack webhooks, SMS/voice/Slack acks, late provider delivery status (`recordDeliveryStatus`) and Slack channel join/leave into the `people.api` services. Channel fallback order is decided by people, not integrations. |
| A6 | **Assumption (timeline):** computes the "acknowledged" key timestamp (TTA) from the first human acknowledgement (decision C7): the first `PageAcknowledged`, or the declaration itself for a manual declaration, or for an alert the earlier of the first ack and promotion (common §3.1). |
| Q1 | Resolved (decision A7): a paged person with no account gets a provisional Viewer account via `admin` and can act in that incident without a seat (§3.4a). |
| Q2 | Resolved (decision D1): page the team's escalation contacts, default team leads, else all members (§3.6a). |
| Q3 | Resolved (decision D2): 5 min ack timeout then the next channel; fatigue off by default, 4 h suggested when turned on (§3.4, §3.6). |
| Q4 | Incident-type default roles (FR-DEC-06) are stored here on `RoleDefinition.incidentTypeIds`; `incident` must not also store them. Resolved: the incident spec (§3.4) confirms type defaults for roles are stored by `people`. |
| Q5 | Resolved: `people` may now depend on `context` (common §3.2), so current state and hypotheses are pre-filled server-side; `people` still cannot depend on `actions`, so the open-actions list is composed in the frontend. |
| Q6 | Resolved (decision C6): no auto-page; the UI suggests it with one-click paging (§3.4). |
| A7 | **Assumption (integrations, decision I3):** web-push registrations are stored in `integrations`; phone numbers stay in `admin` contact methods. |
