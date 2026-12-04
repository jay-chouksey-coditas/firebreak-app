# firebreak-comms — Module Spec

**Module:** `firebreak-comms` (`com.firebreak.comms`)
**Source:** `requirement.md` v0.3 §5.4, §5.8, §7, §9, §10, §11; contracts in `backend/firebreak-common/specs.md` §3
**Status:** Draft

---

## 1. Purpose and scope

Comms keeps people inside the company informed during an incident: fast, on a steady cadence, with consistent wording, and without exposing technical chatter to stakeholders (G3).

**In scope**

- Internal `StatusUpdate`s and their one-action fan-out to the incident channel, the company-wide incidents channel and email/subscribers (FR-COM-01). Updates can be posted from the web app and the API (MVP) and from Slack with `/incident update` (v1, decision E4).
- Update cadence per severity, reminders to the Comms Lead/IC, overdue flags (FR-COM-02).
- Templates per state × audience, including the **external customer** templates that `statuspage` reuses (FR-COM-03).
- The **approval workflow** for external messages (FR-COM-05). Comms owns it; `statuspage` calls it (see §4.2).
- Stakeholder subscriptions to services, severities or incidents, with channel choice (FR-COM-06).
- Audience separation (FR-COM-07) and timeline recording through events (FR-COM-08).
- AI-assisted drafting through an SPI (FR-COM-09, Phase 3).
- Org configuration of templates and cadences (FR-ADM-01).

**Out of scope**

| Item | Owner |
|------|-------|
| Public status page, components, public incident updates, status-page email subscribers (FR-COM-04, 04a–e) | `statuspage` |
| Sending to Slack, email, SMS, chat DMs; channel creation (FR-DEC-04) | `integrations` (via comms SPIs) |
| Current-state and impact summary (FR-CTX-01/02) | `context` (comms reads them via `context.api`) |
| Who holds the Comms Lead / IC role | `people` |
| Storing timeline entries | `timeline` (records comms events) |
| "Post first update" checklist item (FR-ACT-04) | `actions` (listens to `StatusUpdatePublished`) |

---

## 2. Requirements covered

| ID | Summary | Pri | Phase |
|----|---------|-----|-------|
| FR-COM-01 | Internal update → incident channel + company incidents channel + email/subscribers in one action | M | MVP |
| FR-COM-02 | Cadence per severity, reminders to Comms Lead/IC, overdue flag | M | MVP |
| FR-COM-03 | Templates per state (investigating, identified, mitigated, resolved) × audience (internal technical, internal business, external customer) | M | MVP |
| FR-COM-05 | Optional approval step for external messages | S | v1 (paid plan, §11.1) |
| FR-COM-06 | Stakeholder subscriptions to services/severities/incidents with channel choice (email, chat, SMS) | S | v1 |
| FR-COM-07 | Technical chatter stays in incident channel; stakeholders get curated updates only | M | MVP |
| FR-COM-08 | Every update timestamped and on the timeline with author and audience | M | MVP |
| FR-COM-09 | AI-assisted drafting from current state and recent timeline | C | Later |
| FR-DEC-06 | Incident types carry their own comms templates | S | v1 |
| FR-ADM-01 | Admins configure templates and update cadences | M | MVP |
| NFR-02 | Updates still postable via web UI when Slack/integrations are down | — | MVP |
| §10 metrics | SEV1/2 first stakeholder update ≤ 15 min (≥ 90%); cadence adherence ≥ 85% | — | MVP (data), v1 (dashboards in `reporting`) |
| §11.1 | Viewers (free) receive updates; approvals are a paid-plan feature | — | MVP / v1 |

---

## 3. Domain model

### 3.1 Entities

| Entity | Attributes | Invariants |
|--------|-----------|------------|
| **StatusUpdate** | `id`, `orgId`, `incidentId`, `audience` (`INTERNAL_TECHNICAL` \| `INTERNAL_BUSINESS`), `body`, `templateId?`, `incidentStateAtPost`, `author` (`Actor`), `state` (`DRAFT` \| `PUBLISHED` \| `DISCARDED`), `approvalState` (always `NOT_REQUIRED`), `nextUpdateAt?`, `source` (`WEB` \| `API` \| `CHAT`), `aiAssisted`, `createdAt`, `publishedAt?` | Body 1–4,000 chars. `PUBLISHED` is immutable (no edits, no delete). `publishedAt` set exactly once. `nextUpdateAt` ≤ `publishedAt` + cadence interval. |
| **UpdateDelivery** | `id`, `updateId`, `target` (`INCIDENT_CHANNEL` \| `BROADCAST_CHANNEL` \| `EMAIL` \| `CHAT_DM` \| `SMS`), `recipient` (channel ref, `UserId` or email address), `state` (`PENDING` \| `SENT` \| `FAILED` \| `GAVE_UP`), `attempts`, `lastError?`, `sentAt?` | Created in the same transaction as the publish. Recipients are a snapshot at publish time. One row per (update, target, recipient). |
| **CommsTemplate** | `id`, `orgId`, `incidentTypeId?`, `state` (`INVESTIGATING` \| `IDENTIFIED` \| `MITIGATED` \| `RESOLVED`), `audience` (`INTERNAL_TECHNICAL` \| `INTERNAL_BUSINESS` \| `EXTERNAL_CUSTOMER`), `name`, `title?`, `body`, `isDefault`, `updatedAt` | Unique per (org, incidentType, state, audience). The 12 org defaults (`incidentTypeId = null`) always exist: they are seeded and can be edited but not deleted. Only known placeholders allowed (§3.4). |
| **CadencePolicy** | `orgId`, `severityId`, `firstUpdateMinutes?`, `intervalMinutes?`, `reminderLeadMinutes` (default 5), `overdueRepeatMinutes` (default 15) | One per (org, severity). Null `intervalMinutes` = no cadence for that severity. All values 1–1,440. |
| **IncidentCadence** | `incidentId`, `orgId`, `severityId`, `status` (`ACTIVE` \| `STOPPED`), `anchorAt`, `lastStakeholderUpdateAt?`, `nextDueAt?`, `reminderSentAt?`, `overdueSince?`, `lastOverdueNoticeAt?` | One per incident. `overdueSince` non-null only while `ACTIVE` and now > `nextDueAt`. |
| **CommsSettings** | `orgId`, `broadcastChannelRef?` (company-wide incidents channel), `stakeholderEmailLists` (severity → list of addresses) | Addresses validated as email. Only Admins can change the lists (decision E2). |
| **ApprovalPolicy** | `orgId`, `enabled`, `approverUserIds`, `approverTeamIds` | If `enabled`, at least one approver. Can only be enabled on the paid plan (§11.1). |
| **ApprovalRequest** | `id`, `orgId`, `incidentId`, `subject` (`subjectType`, `subjectId`), `contentSnapshot`, `contentHash`, `requestedBy`, `state` (`PENDING` \| `APPROVED` \| `REJECTED` \| `CANCELLED` \| `BYPASSED`), `decidedBy?`, `decidedAt?`, `comment?` (rejection comment or bypass reason), `createdAt` | At most one `PENDING` request per subject. An approval (or bypass) is valid only for the exact `contentHash` it was given. `decidedBy` ≠ `requestedBy` for `APPROVED` (no self-approval, decision E3). |
| **Subscription** | `id`, `orgId`, `userId`, `scopeType` (`SERVICE` \| `SEVERITY` \| `INCIDENT`), `scopeRef`, `channels` (set of `EMAIL` \| `CHAT` \| `SMS`), `createdAt` | Unique per (user, scopeType, scopeRef). At least one channel. `SMS` only if the user has a phone contact (admin). Any org role may subscribe, including Viewer (§11.1). |

Design decision: internal updates never need approval; `approvalState` stays `NOT_REQUIRED` to match the §8 data model. FR-COM-05 is about external messages only.
Design decision: published updates are immutable; corrections are posted as a new update. Rationale: stakeholders have already received the original (FR-COM-08 audit).

### 3.2 StatusUpdate state machine

```
 (new) ──► DRAFT ──publish──► PUBLISHED   (terminal, immutable)
             │
             └──discard──► DISCARDED      (terminal)
 (new) ──publishNow──► PUBLISHED          (one action, FR-COM-01)
```

UpdateDelivery: `PENDING → SENT`; `PENDING → FAILED → (retry) → SENT | GAVE_UP`. Retries use exponential backoff (30 s, 1, 2, 4, 8 min … up to 1 h total), then `GAVE_UP`. A delivery failure never changes the update's state.

### 3.3 Audience routing (FR-COM-01, FR-COM-07)

| Audience | Incident channel | Broadcast channel | Email lists (MVP) | Subscribers (v1) | Web app |
|----------|:---:|:---:|:---:|:---:|:---:|
| `INTERNAL_TECHNICAL` | yes | no | no | no | yes |
| `INTERNAL_BUSINESS` (stakeholder) | yes | yes | yes | yes | yes |

Restricted incidents (FR-DEC-07, NFR-08): the broadcast channel and email lists are skipped, and subscribers are filtered by `IncidentAccess.canView`. The composer shows this before publishing.

Decision E2: in MVP, "email" recipients are the org's stakeholder email lists per severity (`CommsSettings`), set by Admins. Rationale: FR-COM-01 is MVP but personal subscriptions (FR-COM-06) are v1. The lists stay in v1 alongside subscriptions.
Design decision: subscriber recipients for an update = users whose subscription matches the incident id, any affected service, or the incident severity; deduplicated per user, channels unioned.

### 3.4 Templates

- Lookup: incident-type template (v1, FR-DEC-06) → org default for (state, audience).
- Incident state → template state: `DECLARED`/`INVESTIGATING` → `INVESTIGATING`; `IDENTIFIED`, `MITIGATED`, `RESOLVED` map 1:1. No template is suggested in `DETECTED`, `PIR`, `CLOSED`.
- Placeholders: `{{incident.title}}`, `{{incident.severity}}`, `{{incident.state}}`, `{{incident.url}}`, `{{affectedServices}}`, `{{commsLead}}`, `{{incidentCommander}}`, `{{nextUpdateAt}}`, `{{impactSummary}}` (from `context.api.ImpactService`), `{{currentState}}` (from `context.api.CurrentStateService`). Callers may still override any value through `extraVars`.
- Unknown placeholders are rejected when a template is saved. Missing values render as empty and are listed in the render result so the author can fill them.

### 3.5 Cadence and reminder rules (FR-COM-02, §10)

| Trigger | Effect on `IncidentCadence` |
|---------|------------------------------|
| Incident declared (or triage item promoted) | Create `ACTIVE`; `anchorAt` = declared at; `nextDueAt` = anchor + `firstUpdateMinutes` (falls back to `intervalMinutes`). |
| `INTERNAL_BUSINESS` update published | `lastStakeholderUpdateAt` = publishedAt; `nextDueAt` = author's `nextUpdateAt` if set, else publishedAt + interval; clear `reminderSentAt`, `overdueSince`. |
| Severity changed | `nextDueAt` = (last update or anchor) + new interval. If that is in the past, the incident is overdue at once. |
| Severity has no cadence | `nextDueAt` = null; no reminders. |
| State → `RESOLVED` | `STOPPED`. If no `INTERNAL_BUSINESS` update was posted since resolving, one reminder: "post the resolved update". |
| State → `CLOSED` / Declined | `STOPPED`. |
| Re-opened | `ACTIVE`; anchor = reopened at; `nextDueAt` = anchor + interval. |

| Timer | Fires at | Sent to | Channels |
|-------|----------|---------|----------|
| Due-soon reminder | `nextDueAt` − `reminderLeadMinutes` | Comms Lead; IC if no Comms Lead | Chat DM + in-app; email/SMS if chat delivery fails (NFR-02) |
| Overdue flag | `nextDueAt` | Comms Lead **and** IC | Same, plus red flag on incident page and Comms console |
| Overdue repeat | every `overdueRepeatMinutes` while overdue | Comms Lead and IC | Same |

- Role holders are looked up from `people.api` when the timer fires (no local copy), so handovers are respected.
- Only `INTERNAL_BUSINESS` updates reset the cadence. Design decision: the §10 metrics measure stakeholder updates, and technical notes are not stakeholder updates.
- Public status-page updates do **not** reset the internal cadence and do not count as the first stakeholder update (decisions E1, E10). The audiences are kept apart (FR-COM-07), so comms needs no call or event from `statuspage`.
- Default policies seeded per org (admins can change): SEV1 first 15 / every 30 min; SEV2 first 15 / every 60; SEV3 first 60 / every 120; SEV4 no cadence. Design decision: SEV1 30 min is the FR-COM-02 example, 15 min first update is the §10 target; the rest are starting values.
- Scheduling: one scheduler polls due timers every 30 s, claiming rows with `SELECT … FOR UPDATE SKIP LOCKED`. Design decision: works across app instances without extra infrastructure; reminders are accurate to within 1 minute.

### 3.6 Approval workflow (FR-COM-05)

```
 requestApproval ──► PENDING ──approve──► APPROVED
                        │ ──reject───► REJECTED
                        │ ──bypass───► BYPASSED    (SEV1 only, IC only, reason required)
                        └ ──cancel───► CANCELLED   (requester, or new content submitted)
```

- Comms owns the workflow, the policy and the approvers; the subject (e.g. a public update draft) is owned by the caller. `statuspage` is the first and only caller in v1, with `subjectType = "statuspage.public-update"`.
- Approvers are notified via `NotificationSender` (chat DM, then email).
- Rules (decision E3, v1):
  - **One approval** from any listed approver (directly or via team) is enough.
  - **No self-approval**: the requester cannot approve their own request, even if they are a listed approver (403). Someone else must approve, or the IC uses the bypass on SEV1.
  - A rejection needs a comment.
  - **SEV1 bypass**: on an incident whose severity rank is 1, the current IC (read from `people.api` at the time of the call) can bypass a `PENDING` request with a reason. The request becomes `BYPASSED` and counts as approved for that exact content. The bypass is audited (`AuditEvent` with the reason), shown on the timeline (`ApprovalDecided` with `decision = BYPASSED`), and every listed approver is told via `NotificationSender`. Anyone else, or any other severity, gets 403.
- Submitting new content for the same subject cancels the old `PENDING` request. Any change to content after approval needs a new approval (`contentHash` check).
- When the policy is disabled or the plan is Free, `isApprovalRequired` returns false and callers publish directly.

---

## 4. Module API

Package `com.firebreak.comms.api`. All methods check org RBAC (`admin.api`) and incident access (`incident.api.IncidentAccess`) and throw `ForbiddenException`/`NotFoundException`/`ValidationException`/`ConflictException` from common.

### 4.1 Services

```java
interface StatusUpdateService {
  StatusUpdateView publishNow(IncidentId id, ComposeUpdate cmd);            // one action, FR-COM-01
  StatusUpdateView saveDraft(IncidentId id, ComposeUpdate cmd);
  StatusUpdateView editDraft(StatusUpdateId u, ComposeUpdate cmd);
  StatusUpdateView publish(StatusUpdateId u);
  void discard(StatusUpdateId u);
  List<StatusUpdateView> list(IncidentId id, Optional<UpdateAudience> audience);
  List<DeliveryView> deliveries(StatusUpdateId u);
  void retryFailedDeliveries(StatusUpdateId u);
  RoutingPreview previewRouting(IncidentId id, UpdateAudience audience);   // who will receive it
}
record ComposeUpdate(UpdateAudience audience, String body, Optional<TemplateId> templateId,
                     Optional<Instant> nextUpdateAt, UpdateSource source, boolean aiAssisted) {}

interface CommsBulkQuery {                                                // v1, decision H4: reporting rebuild job; system callers only
  Page<IncidentCommsSummary> page(OrgId org, Cursor cursor, int size);     // per incident: first internal update, cadenceApplies, overdue count
}

interface TemplateService {                                                // statuspage uses find/render with EXTERNAL_CUSTOMER
  Optional<TemplateView> find(OrgId org, Optional<IncidentTypeId> type, TemplateState s, TemplateAudience a);
  List<TemplateView> list(OrgId org, TemplateFilter f);
  RenderedMessage render(TemplateId t, IncidentId id, Map<String, String> extraVars);
  RenderedMessage renderSuggested(IncidentId id, TemplateAudience a, Map<String, String> extraVars);
  TemplateView create(UpsertTemplate cmd); TemplateView update(TemplateId t, UpsertTemplate cmd); void delete(TemplateId t);
}
record RenderedMessage(TemplateId templateId, String title, String body, List<String> missingPlaceholders) {}

interface CadenceService {
  CadenceStatus status(IncidentId id);        // intervalMinutes, lastUpdateAt, nextDueAt, overdue, overdueSince
  List<CadenceStatus> activeForOrg(OrgId org); // Comms console
  List<CadencePolicyView> policies(OrgId org);
  CadencePolicyView setPolicy(OrgId org, SeverityId sev, CadencePolicyInput in);
}

interface ApprovalService {                                                // used by statuspage
  boolean isApprovalRequired(OrgId org, IncidentId id);
  ApprovalRequestId requestApproval(IncidentId id, ApprovalSubject subject, String content);
  ApprovalView decide(ApprovalRequestId r, ApprovalDecision d, Optional<String> comment); // 403 if caller is the requester
  ApprovalView bypass(ApprovalRequestId r, String reason);                 // v1, SEV1 + current IC only (§3.6)
  void cancel(ApprovalRequestId r);
  ApprovalView get(ApprovalRequestId r);
  boolean isApproved(ApprovalSubject subject, String content);             // true only for APPROVED or BYPASSED + same contentHash
  List<ApprovalView> pendingFor(UserId approver);
  ApprovalPolicyView policy(OrgId org); ApprovalPolicyView setPolicy(OrgId org, ApprovalPolicyInput in);
}
record ApprovalSubject(String subjectType, String subjectId) {}

interface SubscriptionService {
  SubscriptionView subscribe(UserId user, SubscriptionScope scope, Set<SubscriptionChannel> channels);
  SubscriptionView changeChannels(SubscriptionId s, Set<SubscriptionChannel> channels);
  void unsubscribe(SubscriptionId s);
  List<SubscriptionView> forUser(UserId user);
}

interface CommsSettingsService { CommsSettingsView get(OrgId org); CommsSettingsView update(OrgId org, CommsSettingsInput in); }
```

**Updates from Slack (decision E4, v1).** `integrations` handles the `/incident update` slash command: it maps the Slack user to a Firebreak user, asks for audience and text in a Slack dialog, and calls `StatusUpdateService.publishNow` with `source = UpdateSource.CHAT`. The same access checks, routing, cadence and events apply as for a web update. Comms has no Slack code; the command is not offered in MVP.

### 4.2 SPIs declared (`com.firebreak.comms.api.spi`, implemented by `integrations`)

```java
interface StakeholderChannelPublisher {                       // Slack in MVP, Teams later (D1)
  DeliveryReceipt postToIncidentChannel(IncidentId id, OutboundMessage m);
  DeliveryReceipt postToBroadcastChannel(OrgId org, String channelRef, OutboundMessage m);
  boolean isChannelRefValid(OrgId org, String channelRef);
}
interface NotificationSender {                                 // email, chat DM, SMS to one person or address
  DeliveryReceipt send(Recipient to, DeliveryChannel channel, OutboundMessage m);  // Recipient = UserId | email address
}
interface UpdateDraftAssistant {                               // Phase 3, FR-COM-09
  DraftSuggestion draft(IncidentId id, UpdateAudience audience, DraftContext ctx); // ctx = current state + impact from context.api; integrations adds recent timeline
}
record OutboundMessage(String title, String body, String incidentUrl, Optional<String> manageSubscriptionUrl) {}
record DeliveryReceipt(boolean delivered, Optional<String> externalRef, Optional<String> error, boolean retryable) {}
```

Design decision: AI drafting is an SPI. Comms reads the current state and impact from `context` (allowed, common §3.2) and passes them in `DraftContext`; `integrations` (which may read `timeline`) adds recent timeline entries and calls the LLM. Comms cannot depend on `timeline` (it would be a cycle). The result is always a `DRAFT` with `aiAssisted = true`; it is never auto-published (§11.2).

---

## 5. Events published (`com.firebreak.comms.api.events`)

All incident-scoped events implement `IncidentEvent` (`orgId`, `incidentId`, `actor`, `occurredAt`). Every config/data change also publishes an `AuditEvent` (NFR-07). `timelineVisible()` (common, default true) is overridden to return false only by `UpdateReminderSent` (decision E5): overdue flags appear on the timeline because they show process gaps in the PIR; reminders do not.

| Event | Extra fields | Consumers | Pushed to clients |
|-------|-------------|-----------|:---:|
| `StatusUpdatePublished` | `updateId`, `audience`, `body`, `authorId`, `incidentState`, `templateId?`, `publishedAt`, `nextUpdateAt?`, `firstStakeholderUpdate` (bool), `aiAssisted`, `source` (`WEB` \| `API` \| `CHAT`) | timeline (FR-COM-08), actions (FR-ACT-04), reporting (§10), integrations (outbound webhooks), app push | yes |
| `StatusUpdateDeliveryFailed` | `updateId`, `target`, `recipient`, `error`, `willRetry` | app push | yes |
| `UpdateReminderSent` | `dueAt`, `recipientUserIds`, `kind` (`DUE_SOON` \| `RESOLVED_UPDATE`); `timelineVisible() = false` | — (audit only; not on the timeline, decision E5) | no |
| `UpdateOverdue` | `dueAt`, `severityId`, `notifiedUserIds`; timeline-visible | timeline (decision E5), reporting (§10 adherence), app push | yes |
| `UpdateCadenceChanged` | `severityId`, `intervalMinutes?`, `nextDueAt?`, `status` — published whenever `nextDueAt`, interval or status changes | app push (context's `CurrentStatePanel`), integrations (Slack pinned "next update"), reporting (`cadence_applies`) | yes |
| `ApprovalRequested` | `requestId`, `subjectType`, `subjectId`, `requestedBy`, `approverUserIds` | timeline, app push | yes |
| `ApprovalDecided` | `requestId`, `subjectType`, `subjectId`, `decision` (`APPROVED` \| `REJECTED` \| `BYPASSED`), `decidedBy`, `comment?` (rejection comment or bypass reason) | statuspage (`BYPASSED` treated as approved), timeline, app push | yes |
| `ApprovalCancelled` | `requestId`, `subjectType`, `subjectId` | statuspage | no |

---

## 6. Events consumed

| Event (publisher) | Effect |
|-------------------|--------|
| `IncidentDeclared` / triage promoted (`incident`) | Create `IncidentCadence` (§3.5). |
| `IncidentSeverityChanged` (`incident`) | Recalculate `nextDueAt`. |
| `IncidentStateChanged` (`incident`) | Stop / restart cadence; resolved reminder (§3.5). |
| `IncidentVisibilityChanged` (`incident`) | Future updates use restricted routing (§3.3). |
| `UserDeactivated` (`admin`) | Delete that user's subscriptions; skip them as reminder recipient. |
| `ServiceArchived` (`catalog`) | Delete subscriptions with that service scope. |

Role holders are read on demand from `people.api` (`RoleAssignmentService.holderOf`), so no `people` events are consumed. Context data is read on demand from `context.api`, so no `context` events are consumed.

---

## 7. REST API

Base `/api/v1`. "view"/"edit" = `IncidentAccess.canView/canEdit` (edit includes people paged in without a seat, FR-ADM-06).

| Method | Path | Role | Purpose |
|--------|------|------|---------|
| GET | `/incidents/{id}/updates?audience=` | Viewer + view | List updates |
| POST | `/incidents/{id}/updates` | Responder + edit | Create; `publish: true` = one-action publish, else draft |
| PATCH | `/incidents/{id}/updates/{updateId}` | Responder + edit | Edit draft |
| POST | `/incidents/{id}/updates/{updateId}/publish` | Responder + edit | Publish draft |
| DELETE | `/incidents/{id}/updates/{updateId}` | Responder + edit | Discard draft (409 if published) |
| GET | `/incidents/{id}/updates/{updateId}/deliveries` | Responder + view | Delivery status per target |
| POST | `/incidents/{id}/updates/{updateId}/deliveries/retry` | Responder + edit | Retry failed deliveries |
| GET | `/incidents/{id}/updates/routing-preview?audience=` | Responder + edit | Who will receive it |
| POST | `/incidents/{id}/updates/render` | Responder + edit | Render template (`templateId` or `audience`, `extraVars`) |
| POST | `/incidents/{id}/updates/ai-draft` | Responder + edit | AI draft (Phase 3) |
| GET | `/incidents/{id}/cadence` | Viewer + view | Next due, overdue |
| GET | `/comms/cadence/active` | Responder | Comms console: all active incidents' cadence |
| GET / PUT | `/comms/cadence-policies[/{severityId}]` | Responder / Admin | Cadence config (FR-ADM-01) |
| GET | `/comms/templates?state=&audience=&incidentTypeId=` | Responder | List templates |
| POST / PUT / DELETE | `/comms/templates[/{templateId}]` | Admin | Manage templates (defaults: no DELETE) |
| GET / PUT | `/comms/settings` | Admin | Broadcast channel, email lists |
| GET / PUT | `/comms/approval-policy` | Admin | Approval policy (v1, paid) |
| GET | `/comms/approvals?state=PENDING&mine=true` | Responder | Approval inbox |
| GET | `/comms/approvals/{requestId}` | Responder + view | Request detail |
| POST | `/comms/approvals/{requestId}/decision` | Listed approver, not the requester | `{decision, comment}`; 403 on self-approval |
| GET / POST | `/me/subscriptions` | Viewer | List / create (v1) |
| PATCH / DELETE | `/me/subscriptions/{subscriptionId}` | Viewer (owner) | Change channels / remove |

Approval requests are created by `statuspage` through `ApprovalService`, so there is no public create endpoint. The SEV1 bypass is also started from the subject's owner (statuspage's publish endpoint with a bypass reason), which calls `ApprovalService.bypass` as the IC; comms still checks the rules. Errors use `ApiError`.

---

## 8. Frontend (`frontend/apps/web/src/features/comms/`)

| Item | Kind | Notes |
|------|------|-------|
| `CommsPage` | page (area route) | Comms console: active incidents with next-due countdown and overdue flags; my pending approvals (v1). Replaces the placeholder. |
| `UpdateComposer` | component on incident page | Audience toggle (technical / stakeholder), template picker pre-selected from incident state, preview, routing preview ("goes to #inc-123, #incidents, 3 lists, 42 subscribers"), next-update time, one Publish button. Restricted-incident warning. |
| `UpdateFeed`, `UpdateCard` | components | Updates with author, audience badge, time; delivery chips (sent / failed / retrying) with Retry. |
| `CadenceBanner` | component | "Next update due in 12 min" / red "Overdue by 6 min". Live via push (NFR-03). |
| `ApprovalPanel` | component (exported in `index.ts`) | Approve / reject with comment; Approve is hidden for the requester. Shows "Bypassed by IC" with the reason for `BYPASSED`. Reused by the statuspage feature in the web app (v1). |
| `TemplatesAdminPage` | admin page | Grid state × audience; editor with placeholder list and live preview; per incident type (v1). |
| `CadenceSettingsPage`, `CommsSettingsPage`, `ApprovalPolicyPage` | admin pages | FR-ADM-01; approval page shows "paid plan" when on Free. |
| `MySubscriptionsPage`, `FollowButton` | page / component (v1) | Follow incident/service/severity; pick email, chat, SMS. `FollowButton` exported for incident and catalog pages. |
| `AiDraftButton` | component (Phase 3) | Fills the composer with a draft marked "AI draft – review before posting". |

All of it mobile-responsive and WCAG 2.1 AA (NFR-09, NFR-10).

---

## 9. Dependencies

| Module | Why |
|--------|-----|
| `common` | Ids, `IncidentEvent`, `Actor`, `AuditEvent`, errors, `RequestContext`. |
| `admin` | RBAC, users and contact methods, teams (approver teams), plan entitlement for approvals, `UserDeactivated`. |
| `catalog` | Affected service names for templates and service-scoped subscriptions; `ServiceArchived`. |
| `incident` | Incident data, severities, incident types, `IncidentAccess`, lifecycle events. |
| `context` | Impact summary and current state for `{{impactSummary}}`/`{{currentState}}` and AI draft input (FR-COM-03, FR-COM-09). |
| `people` | Current Comms Lead and IC for reminders and `{{commsLead}}`/`{{incidentCommander}}`. |

Who depends on comms: `statuspage` (templates, approvals), `actions` (checklist), `timeline` (records events), `reporting`, `integrations` (implements SPIs; routes chat-originated updates to `StatusUpdateService`).

---

## 10. Non-functional requirements

| NFR | How comms meets it |
|-----|-------------------|
| NFR-02 Degraded mode | Publishing commits the update and delivery rows first; SPI calls run async after commit. If Slack is down, the update is live in the web app, deliveries show `FAILED` and retry. Reminders fall back to email/SMS when chat fails. |
| NFR-03 Latency | `StatusUpdatePublished`, `UpdateOverdue`, delivery and approval events pushed to viewers in < 2 s. |
| NFR-05 Scale | Fan-out to thousands of subscribers runs in the async delivery worker, batched; publish call returns in < 1 s regardless of recipient count. |
| NFR-07 Audit | `AuditEvent` for every update, template, cadence, settings, policy, approval and subscription change. |
| NFR-08 Privacy | Access checked on every endpoint; restricted routing (§3.3). |
| NFR-09 Usability | A first-time responder can publish an update from a template in ≤ 3 clicks. |

---

## 11. Phasing (§9)

| Phase | Scope |
|-------|-------|
| **MVP** | Internal updates with one-action fan-out (incident channel, broadcast channel, email lists); audience separation; 12 default templates incl. external customer templates exposed to `statuspage`; cadence policies, reminders, overdue flags; events for timeline/reporting; degraded-mode delivery and retry; admin config of templates, cadences, settings; Comms console. |
| **v1** | Approval workflow for external messages (paid plan) with one approval, no self-approval and SEV1 IC bypass (E3); stakeholder subscriptions with email/chat/SMS (FR-COM-06); per-incident-type templates (FR-DEC-06); Microsoft Teams via the same SPI (D1); `/incident update` from Slack via `integrations` (E4). |
| **Later** | AI-assisted drafting (FR-COM-09). |

---

## 12. Acceptance criteria

1. Publishing an `INTERNAL_BUSINESS` update on a non-restricted incident creates exactly one delivery each for the incident channel, the broadcast channel and every address in the severity's email list, in one request.
2. An `INTERNAL_TECHNICAL` update creates only an incident-channel delivery (FR-COM-07).
3. On a restricted incident, no broadcast-channel or email-list delivery is created, and no subscriber without view access is a recipient.
4. With `StakeholderChannelPublisher` failing, `POST /updates` still returns 201, the update is `PUBLISHED` and visible in the web app, chat deliveries are `FAILED` with `willRetry = true`, and they become `SENT` once the SPI recovers (NFR-02).
5. Every published update emits one `StatusUpdatePublished` with author, audience and `publishedAt`; the timeline shows it (FR-COM-08).
6. A published update cannot be edited or deleted (409).
7. SEV1 declared at 10:00 with defaults: due-soon reminder to the Comms Lead at 10:10; overdue flag and notice to Comms Lead and IC at 10:15; repeat at 10:30 if still overdue.
8. With no Comms Lead assigned, the due-soon reminder goes to the IC.
9. A stakeholder update at 10:12 sets `nextDueAt` = 10:42 and clears any overdue flag; a technical update does not change `nextDueAt`.
10. SEV2 → SEV1 change recalculates `nextDueAt` from the last update; if already past, `UpdateOverdue` fires within 1 minute.
11. Moving to `RESOLVED` stops the cadence; no reminders are sent after that except one "resolved update" reminder if none was posted.
12. `firstStakeholderUpdate` is true on exactly one `StatusUpdatePublished` per incident, so `reporting` can compute the §10 15-minute metric.
13. `TemplateService.find(org, empty, INVESTIGATING, EXTERNAL_CUSTOMER)` returns a template for every new org; the 12 defaults cannot be deleted.
14. Saving a template with an unknown placeholder fails with `ValidationException`.
15. With approvals enabled: `isApproved` is false while `PENDING`, true after approval, and false again if the content changes by one character.
16. A non-approver deciding gets 403; rejecting without a comment gets 400.
17. On the Free plan, enabling the approval policy is refused and `isApprovalRequired` returns false.
18. A Viewer can create a subscription to a service with `EMAIL`; a stakeholder update on an incident affecting that service delivers one email to them, even if they also follow the incident (dedup).
19. A Viewer cannot create or publish an update (403).
20. AI draft endpoint returns a `DRAFT` with `aiAssisted = true`; nothing is published without a human publish action.
21. A public status-page update does not change `nextDueAt`, clear an overdue flag or set `firstStakeholderUpdate` (E1, E10).
22. A requester who is also a listed approver gets 403 when approving their own request; a different approver's single approval makes `isApproved` true (E3).
23. On a rank-1 (SEV1) incident, the current IC can bypass a `PENDING` request with a reason: state becomes `BYPASSED`, `isApproved` is true for that content, `ApprovalDecided(decision = BYPASSED)` and an `AuditEvent` with the reason are published, and every listed approver gets a notification. Bypass without a reason returns 400; by a non-IC or on a SEV2 incident it returns 403.
24. `UpdateOverdue` is timeline-visible and appears on the timeline; `UpdateReminderSent` returns `timelineVisible() = false` and does not (E5).
25. [v1] An update posted through `integrations` for `/incident update` is stored with `source = CHAT`, fans out like a web update and resets the cadence when it is a stakeholder update (E4).
26. Only an Admin can change the stakeholder email lists; a Responder gets 403 on `PUT /comms/settings` (E2).

---

## 13. Open questions and assumptions

**Open questions**

1. Resolved: common §3.2 now allows `comms → context`; templates fill `{{impactSummary}}`/`{{currentState}}` from `context.api` and AI drafting reads the current state.
2. Resolved: "next update time" in the Current State summary (FR-CTX-02) is composed by the web app from `GET /incidents/{id}/cadence` + `UpdateCadenceChanged`, and by `integrations` for the pinned Slack summary (agreed in context §4.4).
3. Resolved (decision E1): public status-page updates do not reset the internal cadence (§3.5).
4. Resolved (decision E2): MVP email recipients are admin-set org email lists per severity (§3.3).
5. Resolved (decision E3): one approval from any listed approver, no self-approval, SEV1 IC bypass with reason — audited, approvers notified; v1 (§3.6).
6. Resolved (decision E4): `/incident update` from Slack in v1; `integrations` calls `StatusUpdateService` with `UpdateSource.CHAT` (§4.1).
7. Resolved (decision E5): `UpdateOverdue` is on the timeline; `UpdateReminderSent` is not (`timelineVisible() = false`, §5).

**Assumptions other modules must honour**

- `incident` publishes `IncidentDeclared` (incl. triage promotion), `IncidentSeverityChanged`, `IncidentStateChanged`, `IncidentVisibilityChanged` with severity id and state; exposes severities, incident types and `IncidentAccess` in its `api`. Exact names follow the incident spec.
- `people.api` exposes the current holder of the Comms Lead and IC roles for an incident (`RoleAssignmentService.holderOf`).
- `context.api` exposes `ImpactService.get` and `CurrentStateService.current`.
- `admin.api` exposes user contact methods (`Directory`), team members, plan entitlement (`Entitlements`, `EXTERNAL_MESSAGE_APPROVALS`), and publishes `UserDeactivated`. `catalog` publishes `ServiceArchived`.
- `statuspage` reuses `EXTERNAL_CUSTOMER` templates via `TemplateService`, and before publishing a public update calls `isApprovalRequired`, then `requestApproval`, and publishes only when `isApproved(subject, content)` is true; it listens to `ApprovalDecided` (treating `BYPASSED` as approved) and `ApprovalCancelled`, and calls `bypass` when the IC publishes with a bypass reason.
- `integrations` implements `StakeholderChannelPublisher`, `NotificationSender` and (Phase 3) `UpdateDraftAssistant`; it maps `IncidentId` to the incident's Slack channel and returns `retryable` correctly. In v1 it handles `/incident update` and calls `StatusUpdateService` with `UpdateSource.CHAT`.
- `timeline` records `StatusUpdatePublished` with author and audience (FR-COM-08), `UpdateOverdue` and the approval events, and skips events whose `timelineVisible()` is false (`UpdateReminderSent`); `actions` ticks "Post first update" from `StatusUpdatePublished` (FR-ACT-04).
