# firebreak-integrations — Module Spec

**Module:** `firebreak-integrations` (`com.firebreak.integrations`)
**Source:** `requirement.md` v0.3 (§6, NFR-01/02/04/06), `backend/firebreak-common/specs.md` (§3), `README.md`
**Status:** Draft

This module is the only place Firebreak talks to third-party systems. Feature modules declare SPIs; this module implements them. Inbound data (alerts, Slack commands, tracker changes, acknowledgements) is verified, normalised and handed to the owning module's `api` (common §3.4).

---

## 1. Purpose and scope

**In scope**

| Area | What this module does |
|------|-----------------------|
| Connections | Connect / disconnect connectors per org, store config and encrypted credentials (NFR-06), health per connector, degraded-mode behaviour (NFR-02). |
| Chat | Slack (MVP), Microsoft Teams (v1): slash commands, incident channel, pinned "Current State" message, pin-to-timeline, posting internal updates. |
| Alert sources | Receive alert webhooks, verify, normalise, fingerprint, firing/resolved, hand to `incident` api. |
| On-call tools | PagerDuty, Opsgenie, Grafana OnCall: read who is on call, trigger escalations, receive acknowledgements (D2). |
| Direct paging delivery | Push, SMS, voice, Slack DM to a named person; NFR-04 latency; SMS/voice fallback (NFR-02). |
| Email delivery | Internal update emails (comms), status page subscriber emails incl. double opt-in (statuspage). |
| Video | Create a Zoom / Google Meet bridge when an incident is declared (FR-DEC-04). |
| Issue trackers | Two-way sync of follow-up actions with Jira (MVP), Linear / GitHub Issues (v1). |
| Change sources | GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly change events (v1). |
| Docs exports | Confluence, Google Docs, Notion (v1). |
| Outbound webhooks | Signed webhooks on incident events to customer URLs (§6, MVP). |
| Status page publishing | Upload static status page files to object storage/CDN and bind subdomains/custom domains (`statuspage` SPIs `StaticSiteStore`, `SiteHosting`, NFR-08a). |
| AI providers (Later) | LLM-backed summaries and drafts behind context, comms and pir SPIs (FR-CTX-09, FR-COM-09, FR-DOC-09). |
| Admin notices | Email digests and warnings to org admins (`admin` SPI `AdminNotifier`). |

**Out of scope**

| Item | Owner |
|------|-------|
| Public REST API and API keys | `admin` (§3.1, FR-ADM-05) |
| Alert and triage item storage, grouping, promote/merge/dismiss | `incident` |
| Who to page, escalation rules, page/ack records | `people` |
| Follow-up action data, live actions | `actions` |
| Recent-changes storage and display | `context` |
| Rendering PIR content, Markdown/PDF export | `pir` |
| Rendering status page HTML, subscriber records | `statuspage` |
| Message content, templates, cadence | `comms` |
| Any on-call scheduling (D2, §2.2) | not built |
| Monitoring of customer systems (§2.2) | not built |

---

## 2. Requirements covered

| ID | Summary | Pri | Phase | How this module helps |
|----|---------|-----|-------|-----------------------|
| §6 Chat | Slack; Teams later | M | MVP / v1 | Slack connector; Teams adapter (D1) |
| §6 Alerting | Generic, Grafana, Alertmanager, CloudWatch; Datadog, New Relic later | M | MVP / v1 | Inbound alert endpoints (D10) |
| §6 On-call | PagerDuty, Opsgenie, Grafana OnCall | M | MVP | Implements on-call SPI (D2) |
| §6 Direct paging | Push, SMS, voice | M | MVP | Implements page delivery SPI |
| §6 Video | Zoom, Google Meet | M | MVP | Bridge on declaration |
| §6 Issue trackers | Jira two-way; Linear, GitHub Issues later | M | MVP / v1 | Implements issue tracker SPI (D5) |
| §6 CI/CD | GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly | S | v1 | Implements change source SPI |
| §6 Docs | Confluence, Google Docs, Notion | S | v1 | Implements doc exporter SPI |
| §6 Webhooks | Outbound webhooks on incident events | M | MVP | Outbound webhook engine |
| FR-DEC-01 | Declare from Slack `/incident declare` in < 30 s | M | MVP | Slash command + modal |
| FR-DEC-02 | Alerts via webhook create triage items | M | MVP | Normalise, hand to `incident` |
| FR-DEC-04 | Declaration creates Slack channel, video link, pages on-call | M | MVP | Channel + bridge on `IncidentDeclared`; paging via SPI |
| FR-DEC-07 | Restricted incidents visible to members only | M | MVP | Private channels, minimal page text, webhook exclusion |
| FR-PPL-03 | Show who is on call from connected tool | M | MVP | `OnCallProvider.currentOnCall` |
| FR-PPL-04 | Escalate via tool policy or direct; acks tracked | M | MVP | Trigger escalation, direct delivery, ack callbacks |
| FR-PPL-06 | Participants joined/left | M | MVP | Slack channel join/leave forwarded to `people` |
| FR-CTX-02 | Pinned "Current State" in incident channel | M | MVP | Pinned message sync |
| FR-CTX-03 | Linked alerts with state and source link | M | MVP | Normalised firing/resolved + source URL |
| FR-CTX-04 | Recent changes from CI/CD and flag tools | S | v1 | Change source connectors |
| FR-COM-01 | Internal updates to incident channel, company channel, email | M | MVP | Chat + email delivery |
| FR-COM-04b | Status page email subscribers, double opt-in, one-click unsubscribe | M | MVP | Email delivery with `List-Unsubscribe` |
| FR-COM-04e | RSS/webhook/SMS subscribers | S | v1 | Webhook + SMS delivery (RSS is statuspage's) |
| FR-COM-06 | Stakeholder subscriptions by email/chat/SMS | S | v1 | Delivery channels |
| FR-ACT-01 | Live actions from chat `/incident action ...` | M | MVP | Slash command |
| FR-ACT-05 | Follow-ups synced two-way with Jira/Linear/GitHub Issues | M | MVP / v1 | `IssueTracker` |
| FR-DOC-02 | Pin chat messages to timeline (emoji / message action) | M | MVP | Reaction + message shortcut |
| FR-DOC-08 | Export PIR to Confluence / Google Docs | S | v1 | `PirDocExporter` |
| FR-ADM-05 | Manage integrations | M | MVP | Connector admin REST + UI |
| NFR-01, 02, 04, 05, 06, 07, 08, 08a, 12 | See §10 | — | — | — |

---

## 3. Domain model

### 3.1 Connector catalog

| Connector | Category | Direction | Phase | SPI implemented / api fed | Auth (outbound) | Inbound verification |
|-----------|----------|-----------|-------|---------------------------|-----------------|----------------------|
| Slack | Chat | In + out | MVP (D1) | `comms` StakeholderChannelPublisher + NotificationSender (DM), `people` DirectPageChannel (SLACK), `context` ChannelHistorySource (Later); feeds `incident`, `actions`, `timeline`, `people` | OAuth 2.0 bot token | Slack signing secret (HMAC-SHA256, 5 min timestamp window) |
| Microsoft Teams | Chat | In + out | v1 (D1) | same as Slack | Azure AD app consent | Bot Framework JWT |
| Generic webhook | Alerts | In | MVP | `incident` alert ingestion | — | Endpoint token + HMAC-SHA256 header or bearer token |
| Grafana alerting | Alerts | In | MVP (D10) | `incident` | — | Endpoint token + `Authorization` header set in contact point |
| Prometheus Alertmanager | Alerts | In | MVP (D10) | `incident` | — | Endpoint token + bearer token (`http_config`) |
| AWS CloudWatch via SNS | Alerts | In | MVP (D10) | `incident` | — | SNS message signature (cert host must be `*.amazonaws.com`) + topic ARN allow-list |
| Datadog | Alerts | In | v1 (D10) | `incident` | — | Endpoint token + custom header secret |
| New Relic | Alerts | In | v1 (D10) | `incident` | — | Endpoint token + custom header secret |
| PagerDuty | On-call | In + out | MVP (D2) | `people` OnCallProvider | OAuth or REST API key | v3 webhook HMAC (`X-PagerDuty-Signature`) |
| Opsgenie | On-call | In + out | MVP (D2) | `people` OnCallProvider | API key (+ US/EU region) | Endpoint token + header secret |
| Grafana OnCall | On-call | In + out | MVP (D2) | `people` OnCallProvider | API token + instance URL | Endpoint token + `Authorization` header |
| Push / SMS / voice | Direct paging | Out (+ ack in) | MVP | `people` DirectPageChannel (PUSH, SMS, VOICE); SMS also `statuspage` StatusSmsSender (v1), `comms` NotificationSender (SMS) | Firebreak platform provider accounts | Provider request signatures |
| Email | Email | Out (+ bounce in) | MVP | `comms` NotificationSender, `statuspage` StatusEmailSender, `actions` ActionNotifier (v1), `pir` PirReminderSender (v1), `admin` AdminNotifier (v1) | Firebreak platform provider account | Provider signature on bounce events |
| Zoom | Video | Out | MVP | event-driven (`IncidentDeclared`) | OAuth | — |
| Google Meet | Video | Out | MVP | event-driven (`IncidentDeclared`) | Google OAuth | — |
| Jira Cloud | Issues | In + out | MVP (D5) | `actions` IssueTracker | Atlassian OAuth 2.0 (3LO) | Webhook secret (HMAC) |
| Linear | Issues | In + out | v1 | `actions` IssueTracker | OAuth | Webhook HMAC |
| GitHub Issues | Issues | In + out | v1 | `actions` IssueTracker | GitHub App | `X-Hub-Signature-256` |
| GitHub | Changes | In | v1 | `context` ChangeSource | GitHub App (shared with Issues) | `X-Hub-Signature-256` |
| GitLab | Changes | In | v1 | `context` ChangeSource | Access token | `X-Gitlab-Token` |
| ArgoCD | Changes | In | v1 | `context` ChangeSource | — | Endpoint token + header secret |
| Jenkins | Changes | In | v1 | `context` ChangeSource | — | Endpoint token + header secret |
| LaunchDarkly | Changes | In | v1 | `context` ChangeSource | API token | `X-LD-Signature` HMAC |
| Confluence | Docs | Out | v1 | `pir` PirDocExporter | Atlassian OAuth 3LO | — |
| Google Docs | Docs | Out | v1 | `pir` PirDocExporter | Google OAuth | — |
| Notion | Docs | Out | v1 | `pir` PirDocExporter (`DocTarget.NOTION`) | Notion OAuth | — |
| Outbound webhooks | Webhooks | Out | MVP (§6) | consumes incident/comms/actions events; also `statuspage` StatusWebhookSender (v1) | — (Firebreak signs) | — |
| Status page CDN | Hosting | Out | MVP (NFR-08a) | `statuspage` StaticSiteStore, SiteHosting |
| LLM provider | AI | Out | Later | `context` SummaryGenerator, `comms` UpdateDraftAssistant, `pir` PirNarrativeDrafter | Platform or org API key | — | Platform cloud credentials | — |

- **Design decision:** paging (push/SMS/voice), email and CDN use Firebreak-owned platform accounts, not per-org connections. Rationale: paging must work for every org with zero setup and is the NFR-02 fallback path.
- **Design decision:** one connector of each MVP type is allowed per org (e.g. one Slack workspace, one Jira site). Rationale: keeps routing simple; revisit if customers need more (Open questions).

### 3.2 Entities

| Entity | Key attributes | Invariants |
|--------|----------------|------------|
| `Connection` | id, orgId, connectorType, category, displayName, status, settings (JSON, non-secret, schema per type), externalAccountId (Slack team id, Jira cloud id, …), grantedScopes, credentialRefId, createdBy, createdAt, lastHealthyAt, lastError | One active `Connection` per (orgId, connectorType) in MVP. A Slack team id / Jira cloud id maps to exactly one org. |
| `CredentialRef` | id, connectionId, kind (OAUTH_TOKEN, REFRESH_TOKEN, API_KEY, WEBHOOK_SECRET), ciphertext, wrappedDataKey, kmsKeyId, expiresAt, rotatedAt | Envelope-encrypted with a per-org data key from managed KMS (NFR-06). Never returned by any API or log. Deleted on disconnect. |
| `InboundEndpoint` | id, orgId, connectionId, kind (ALERTS, ONCALL, ISSUES, CHANGES), publicToken (≥ 32 random bytes, URL-safe), verificationMethod, secretRefId, enabled, lastReceivedAt | Token is unguessable, unique, rotatable. Disabled endpoints answer 404. |
| `InboundDelivery` | id, endpointId, receivedAt, dedupKey, verified, outcome (ACCEPTED, DUPLICATE, REJECTED_SIGNATURE, INVALID_PAYLOAD, FAILED), error, payloadExcerpt (≤ 64 KB) | Kept 30 days for debugging. Dedup keys kept 24 h. |
| `ExternalIdentity` | orgId, connectionId, externalUserId, userId, matchedBy (EMAIL, MANUAL), matchedAt | One Firebreak user per external user per connection. |
| `IncidentResource` | id, orgId, incidentId, connectionId, kind (CHAT_CHANNEL, PINNED_MESSAGE, VIDEO_BRIDGE), externalId, url, status (PENDING, CREATED, FAILED), attempts, lastError | At most one of each kind per incident. Creation is idempotent on (incidentId, kind). |
| `SyncLink` | id, orgId, connectionId, localType (FOLLOW_UP_ACTION, PIR_EXPORT, ESCALATION), localId, externalId, externalUrl, lastPushedVersion, lastRemoteVersion, lastSyncedAt, status (PENDING, LINKED, ERROR, UNLINKED) | One link per (localType, localId, connectionId). |
| `DeliveryJob` | id, orgId, connectionId?, kind (PAGE_PUSH, PAGE_SMS, PAGE_VOICE, PAGE_CHAT, CHAT_POST, CHAT_PIN_UPDATE, EMAIL, ISSUE_SYNC, DOC_EXPORT, WEBHOOK, CDN_PUBLISH, INCIDENT_RESOURCE), priority (PAGE = highest), idempotencyKey, payload, status (QUEUED, IN_FLIGHT, SUCCEEDED, FAILED, DEAD), attempts, nextAttemptAt, lastError | Persisted outbox; unique idempotencyKey; survives restarts. |
| `OutboundWebhook` | id, orgId, url (HTTPS), eventTypes[], secretRefId, enabled, includeRestricted (default false), consecutiveFailures, createdBy | URL must resolve to a public IP (SSRF guard). |
| `ConnectorHealth` | connectionId, status, circuitState (CLOSED, OPEN, HALF_OPEN), lastCheckAt, lastSuccessAt, recentErrorRate | Updated by active checks and by real call outcomes. |

### 3.3 Connection status

```
PENDING_AUTH ──auth ok + test ok──► ACTIVE ◄──► DEGRADED ◄──► DOWN
      │                               │             │           │
      └──────────── any ──────────────┴──► NEEDS_REAUTH (401 / revoked token)
any ──admin disconnects──► DISCONNECTED (terminal; credentials destroyed, endpoints disabled)
```

| Transition | Rule (Design decision: thresholds tunable) |
|------------|--------------------------------------------|
| ACTIVE → DEGRADED | > 20 % of calls fail or are rate-limited over 5 min |
| DEGRADED → DOWN | Circuit opens: 5 consecutive failures or 3 failed health checks |
| DOWN → ACTIVE | Half-open probe succeeds (every 30 s) and next health check passes |
| any → NEEDS_REAUTH | Provider returns 401/403 for a valid-looking token; admin must reconnect |

Health checks: a cheap authenticated call (e.g. Slack `auth.test`) every 60 s per active connection.

### 3.4 Normalised inbound records (internal → handed to owner api)

| Record | Fields | Handed to |
|--------|--------|-----------|
| `NormalisedAlert` | orgId, sourceConnectionId, sourceType, externalAlertId, fingerprint, status (FIRING, RESOLVED), title, description, severityHint, labels (map), serviceHint, sourceUrl, startsAt, endsAt, rawPayload (≤ 64 KB) | `incident.api` alert ingestion (FR-DEC-02, FR-CTX-03) |
| `NormalisedChange` (v1) | orgId, sourceType, kind (DEPLOY, FLAG_CHANGE, CONFIG_CHANGE), serviceHint, environment, title, author, url, occurredAt, externalId | Kept in integrations' internal change log; returned as `ChangeRecord`s when `context` calls `context.api.spi.ChangeSource.fetchChanges` (context pulls, FR-CTX-04) |
| `ExternalIssueChange` | tracker, externalKey, fields changed (title, assignee userId, status, priority, dueDate), remoteVersion, changedAt | `actions.api.ExternalIssueSync.applyRemoteChange` / `remoteIssueDeleted` (FR-ACT-05) |
| `PageAck` | pageId or providerRef, userId?, channel, acknowledgedAt | `people.api.PagingService.acknowledge` (link, SMS, voice, Slack) or `recordProviderAck` (on-call tool webhooks) (FR-PPL-04) |

**Fingerprint rule.** Use the source's own key when present (Alertmanager / Grafana `fingerprint`, CloudWatch `AlarmArn`, generic payload `fingerprint` field). Otherwise SHA-256 of (sourceConnectionId + title + sorted labels). Alertmanager and Grafana batches are split into one `NormalisedAlert` per alert. Grouping alerts into triage items is `incident`'s job.

**Service hint.** Each alert source has settings `serviceLabelKey` (default `service`) and optional `defaultServiceId`; the value is resolved via `catalog.api`.

---

## 4. Module API

### 4.1 SPIs this module implements

Names and signatures are the owners' (owner's spec is the source of truth; common §3.9). This table lists every SPI an owner says `integrations` implements.

| SPI | Owner | Phase | Operations (see owner spec) | Sync / async |
|-----|-------|-------|----------------------------|--------------|
| `people.api.spi.OnCallProvider` (one bean per tool) | people | MVP | `tool()`, `isConnected`, `currentOnCall(org, ref)`, `trigger(org, ref, msg)`, `resolve(org, providerRef)` | Sync, 3 s timeout (people falls back on its cache) |
| `people.api.spi.DirectPageChannel` (PUSH, SMS, VOICE, SLACK) | people | MVP | `channel()`, `isAvailable`, `deliver(org, contactMethod, msg, ackLink)` → `DeliveryResult` | Sync hand-off to provider, 3 s timeout; people orders channels and falls back (NFR-02) |
| `comms.api.spi.StakeholderChannelPublisher` | comms | MVP | `postToIncidentChannel`, `postToBroadcastChannel`, `isChannelRefValid` → `DeliveryReceipt` | Sync per delivery; comms' delivery worker retries |
| `comms.api.spi.NotificationSender` | comms | MVP | `send(recipient, channel EMAIL/CHAT_DM/SMS, msg)` → `DeliveryReceipt` | Same |
| `comms.api.spi.UpdateDraftAssistant` | comms | Later | `draft(incidentId, audience, draftContext)`; adds recent timeline (`TimelineQueries`) | Sync |
| `statuspage.api.spi.StaticSiteStore` | statuspage | MVP | `put`, `delete`, `purge` | Sync; statuspage's pipeline retries |
| `statuspage.api.spi.SiteHosting` | statuspage | MVP (subdomain) / v1 (custom) | `bindSubdomain`, `unbind`, `requestCustomDomain`, `checkCustomDomain` | Sync |
| `statuspage.api.spi.StatusEmailSender` | statuspage | MVP | `send(StatusEmail)` with `List-Unsubscribe` headers | Outbox |
| `statuspage.api.spi.StatusSmsSender` | statuspage | v1 | `send(e164, text, idempotencyKey)` | Outbox |
| `statuspage.api.spi.StatusWebhookSender` | statuspage | v1 | `post(url, json, signingSecretRef, idempotencyKey)` → `WebhookResult` | Sync with timeout |
| `actions.api.spi.IssueTracker` (JIRA, LINEAR, GITHUB) | actions | MVP (Jira) / v1 | `type()`, `isConnected`, `create`, `fetch`, `update` → `RemoteIssue` | Sync; actions' outbox worker retries |
| `actions.api.spi.ActionNotifier` | actions | v1 | `send(ActionReminder)` | Outbox |
| `context.api.spi.ChangeSource` (github, gitlab, argocd, jenkins, launchdarkly) | context | v1 | `sourceKey()`, `isConfigured`, `fetchChanges(org, services, from, to)` | Sync, 10 s timeout |
| `context.api.spi.ChannelHistorySource` | context | Later | `messages(incidentId, from, to)` | Sync |
| `context.api.spi.SummaryGenerator` | context | Later | `summarise(CatchUpInput)` | Sync |
| `pir.api.spi.PirDocExporter` (CONFLUENCE, GOOGLE_DOCS) | pir | v1 | `target()`, `export(org, doc, previous)` → `ExternalDocRef` | Sync |
| `pir.api.spi.PirReminderSender` | pir | v1 | `send(org, recipient, reminder)` | Outbox |
| `pir.api.spi.PirNarrativeDrafter` | pir | Later | `draft(org, incidentId, timeline)`; may read channel history itself | Sync |
| `admin.api.spi.AdminNotifier` | admin | v1 | `notifyAdmins(org, notice)` | Outbox |

Not implemented here: `context.api.spi.TimelineDigestSource` (by `timeline`), `context.api.spi.PastIncidentSource` (by `pir`), `admin.api.spi.AuditVisibilityFilter` (by `incident`).

- **Design decision:** fire-and-forget sends (emails, SMS, reminders, notices) are accepted into the `DeliveryJob` outbox and return at once. Calls whose owner SPI returns a result (on-call lookup, page channel hand-off, issue tracker, change fetch, site store, doc export) run synchronously with a timeout, because the owner already calls them off the request path and handles retry/fallback. Rationale: core incident functions never wait on a third party (NFR-02).
- Later results (provider status callbacks, inbound webhooks) go back through the owner's `api` (§4.2), not through integrations events (feature modules cannot depend on integrations, common §3.2).

### 4.2 Owner apis this module calls

| Call | Owner | Used for |
|------|-------|----------|
| `IncidentDeclarationService.declare(...)` | incident | `/incident declare` (FR-DEC-01) |
| `TriageService.ingest(IngestAlert)` | incident | Alerts (FR-DEC-02) |
| `IncidentLinkService.setLink(incidentId, kind, url, label)` | incident | Slack channel and video link shown on incident page (FR-DEC-04) |
| `IncidentAccess.canView/canEdit`, `IncidentQueryService.get`, `IncidentMembershipService.members` | incident | Access checks, channel privacy (FR-DEC-07) |
| `ActionService.createLive(...)` (with `requestId`), `ActionQuery.findByNumber` | actions | `/incident action ...` (FR-ACT-01) |
| `ExternalIssueSync.applyRemoteChange / remoteIssueDeleted` | actions | Jira sync (FR-ACT-05) |
| `TimelineService.pinMessage(...)` / `unpinMessage(...)`; `TimelineQueries` | timeline | Pin-to-timeline (FR-DOC-02); timeline input for AI drafts (Later) |
| `PagingService.acknowledge`, `recordProviderAck`, `recordDeliveryStatus`; `PagingService.list`; `ParticipantService.join/leave` (`CHAT_CHANNEL`); `RoleAssignmentService.current` | people | FR-PPL-04, FR-PPL-06, channel invites, pinned roles |
| `CurrentStateService.current(incidentId)` | context | Pinned message content |
| `CadenceService.status(incidentId)` | comms | "Next update" on the pinned message (FR-CTX-02) |
| `StatusUpdateService.publishNow` (`source = CHAT`, if Slack updates are added, comms OQ6) | comms | Chat-originated updates |
| `Directory.findByEmail / findByExternalId`, `AccessPolicy`, `OrgSettingsQuery` | admin | Identity matching, role checks |
| `ServiceCatalog.findByKey / search`, `ResponderSuggestions` | catalog | Service hints, on-call refs |

### 4.3 `integrations.api` (own public package)

Only `firebreak-app` may depend on integrations. The package holds the events in §5 and `IntegrationHealthQuery` (org connector health summary) for app-level real-time push. Everything else is in `internal` (`internal.core`, `internal.slack`, `internal.teams`, `internal.alerts`, `internal.oncall`, `internal.paging`, `internal.email`, `internal.video`, `internal.issues`, `internal.changes`, `internal.docs`, `internal.webhooks`, `internal.cdn`).

**Design decision:** chat flows use one internal `ChatPlatform` port with Slack and Teams adapters. Rationale: Teams (v1) reuses the same flows.

---

## 5. Events published

Package `com.firebreak.integrations.api.events`. Because only `app` may depend on integrations, these events are for app (real-time push to clients, §3.6) and for the audit log via `AuditEvent`. Facts feature modules need are passed to their `api` instead.

| Event | Fields | Pushed to clients |
|-------|--------|-------------------|
| `ConnectionCreated` | orgId, connectionId, connectorType, actor, occurredAt | Yes (admins) |
| `ConnectionStatusChanged` | orgId, connectionId, connectorType, fromStatus, toStatus, reason, occurredAt | Yes (all users; degraded banner) |
| `ConnectionDisconnected` | orgId, connectionId, connectorType, actor, occurredAt | Yes (admins) |
| `IncidentResourceStatusChanged` (implements `IncidentEvent`) | orgId, incidentId, kind, status, url?, error?, actor = `SystemActor("integrations")`, occurredAt | Yes (incident viewers) |
| `OutboundWebhookDisabled` | orgId, webhookId, consecutiveFailures, occurredAt | Yes (admins) |
| `AuditEvent` (common) | for every change to Connection, credentials (no values), endpoints, identities, webhooks | — |

---

## 6. Events consumed

Event names match the owning specs (common §3.8).

| Event | From | Reaction |
|-------|------|----------|
| `IncidentDeclared` | incident | Create Slack channel (private if restricted), set topic, invite declarer, post + pin Current State; create video bridge; report links to `incident.api`; queue outbound webhooks (FR-DEC-04) |
| `IncidentStateChanged`, `IncidentSeverityChanged`, `IncidentDetailsUpdated` | incident | Update channel topic and pinned message; outbound webhooks. Resolved / re-opened (`reopened = true`) / Closed are all `IncidentStateChanged` (`to` = `RESOLVED` / active state / `CLOSED`); incident publishes no separate resolve/reopen/close events. |
| `IncidentVisibilityChanged`, `IncidentMemberAdded/Removed` | incident | Keep private channel membership in line with incident members (FR-DEC-07) |
| `CurrentStateUpdated` | context | Edit pinned "Current State" message (FR-CTX-02) |
| `UpdateCadenceChanged` | comms | Re-render "next update due" on the pinned message (context §4.4) |
| `RoleAssigned`, `RoleHandedOver` | people | Invite user to channel; update pinned message roles |
| `PageDispatched` / `ParticipantJoined` | people | Invite paged responders (recipients read via `PagingService.list`) and new participants to the channel |
| `StatusUpdatePublished` | comms | Outbound webhooks (delivery itself goes via SPI) |
| `ActionCreated` / `ActionStatusChanged` | actions | Outbound webhooks |
| `UserDeactivated` | admin | Delete `ExternalIdentity` rows; drop push registrations |

---

## 7. REST API

### 7.1 Connector management (session or API key, `/api/v1`)

| Method | Path | Role | Purpose |
|--------|------|------|---------|
| GET | `/integrations/catalog` | Admin | Connector types, category, phase, auth kind, connected? |
| GET | `/integrations/health` | Any user | Name + status of each connection (no settings) |
| GET | `/integrations/connections` | Admin | List connections |
| POST | `/integrations/connections` | Admin | Create key-based connection (type, settings, credentials); runs test |
| GET | `/integrations/connections/{id}` | Admin | Detail: settings, status, endpoints (URLs, never secrets) |
| PATCH | `/integrations/connections/{id}` | Admin | Update settings |
| PUT | `/integrations/connections/{id}/credentials` | Admin | Replace credentials (write-only) |
| POST | `/integrations/connections/{id}/test` | Admin | Run health check now |
| DELETE | `/integrations/connections/{id}` | Admin | Disconnect: revoke token at provider where supported, destroy credentials, disable endpoints |
| POST | `/integrations/oauth/{connectorType}/start` | Admin | Returns provider authorize URL (state + PKCE where supported) |
| GET | `/integrations/oauth/{connectorType}/callback` | Admin (session) | Completes OAuth; validates state; redirects to connection page |
| POST | `/integrations/connections/{id}/endpoints/{endpointId}/rotate` | Admin | New token/secret; old one valid 24 h |
| GET | `/integrations/connections/{id}/deliveries` | Admin | Inbound delivery log (paged) |
| GET | `/integrations/connections/{id}/remote-objects?type=` | Admin | Pick lists: Slack channels, PD services/escalation policies/schedules, Jira projects/statuses, … (used by catalog and admin UIs) |
| GET | `/integrations/connections/{id}/identities` | Admin | External user ↔ Firebreak user matches |
| PUT | `/integrations/connections/{id}/identities/{externalUserId}` | Admin | Manual match |
| GET / POST | `/integrations/webhooks` | Admin | List / create outbound webhooks |
| PATCH / DELETE | `/integrations/webhooks/{id}` | Admin | Update / delete |
| POST | `/integrations/webhooks/{id}/test` | Admin | Send a signed `ping` |
| GET | `/integrations/webhooks/{id}/deliveries` | Admin | Delivery attempts |
| POST | `/integrations/webhooks/{id}/deliveries/{deliveryId}/redeliver` | Admin | Re-send |
| POST / DELETE | `/integrations/me/push-subscriptions` | Any user | Register / remove this browser for push pages |
| GET | `/incidents/{incidentId}/integrations` | `IncidentAccess.canView` | Channel link, video link, resource status |
| POST | `/incidents/{incidentId}/integrations/resources/{kind}/retry` | Responder + `canEdit` | Retry a FAILED channel/bridge |

Credentials and secrets are write-only: no response ever contains them (NFR-06).

### 7.2 Inbound endpoints (public, no session; `/hooks/v1`)

**Design decision:** inbound traffic uses a separate `/hooks/v1` prefix. Rationale: own auth (signatures), own rate limits, can be routed and scaled apart from the user API.

| Method | Path | Source | Verification | Routing to org |
|--------|------|--------|--------------|----------------|
| POST | `/hooks/v1/slack/commands` | Slack slash commands | Slack signing secret | `team_id` → Connection |
| POST | `/hooks/v1/slack/interactions` | Slack modals, message shortcuts | Slack signing secret | `team_id` |
| POST | `/hooks/v1/slack/events` | Slack Events API (reactions, member join/leave, url_verification) | Slack signing secret | `team_id` |
| POST | `/hooks/v1/teams/messages` (v1) | Teams bot | Bot Framework JWT | tenant id |
| POST | `/hooks/v1/alerts/{endpointToken}` | Generic, Grafana, Alertmanager, SNS, Datadog, New Relic | Per §3.1 for the endpoint's type | endpoint token |
| POST | `/hooks/v1/oncall/{endpointToken}` | PagerDuty, Opsgenie, Grafana OnCall ack/escalation callbacks | Per §3.1 | endpoint token |
| POST | `/hooks/v1/issues/{endpointToken}` | Jira (Linear, GitHub Issues v1) | Per §3.1 | endpoint token |
| POST | `/hooks/v1/changes/{endpointToken}` (v1) | GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly | Per §3.1 | endpoint token |
| POST | `/hooks/v1/paging/{provider}/status` | SMS/voice/push provider status + voice keypress | Provider signature | job id |
| GET / POST | `/hooks/v1/ack/{ackToken}` | Ack link in SMS/push | Signed single-use token, 1 h expiry; GET shows confirm page, POST acks | token |
| POST | `/hooks/v1/email/{provider}/events` | Bounces, complaints | Provider signature | message id |

**Inbound response codes:** 202 accepted (stored, processed async); 200 duplicate; 400 unparseable (logged); 401 bad signature; 404 unknown or disabled token (no detail); 413 > 1 MB; 429 over limit (600 req/min per endpoint, design decision). Signature is checked before parsing. Slack commands are acknowledged within 3 s (Slack limit); the rest of the work uses `response_url`.

### 7.3 Outbound webhook format

`POST` JSON to customer URL with headers `X-Firebreak-Event` (e.g. `incident.declared.v1`), `X-Firebreak-Delivery` (uuid), `X-Firebreak-Timestamp`, `X-Firebreak-Signature` (HMAC-SHA256 of `timestamp.body`). Body: `{id, type, orgId, occurredAt, data}` where `data` holds the incident event fields (ids and changed values, §3.3). Event types offered in MVP map 1:1 to owner events: `IncidentDeclared`, `IncidentStateChanged` (covers resolved / reopened / closed via `to` and `reopened`), `IncidentSeverityChanged`, `StatusUpdatePublished`, `ActionCreated`, `ActionStatusChanged`.

---

## 8. Frontend

Folder `frontend/apps/web/src/features/integrations/` (route `/integrations`, already in `areas.tsx`). Replaces the current `PlaceholderPage`.

| Page / component | Route / used in | Purpose | Role |
|------------------|-----------------|---------|------|
| `IntegrationsPage` | `/integrations` | Catalog grid grouped by category with status badges; v1 items shown as "coming later" until enabled | Admin edits; others read-only health |
| `ConnectorCard` | IntegrationsPage | Name, logo, phase, status, Connect / Manage | — |
| `ConnectDialog` | IntegrationsPage | OAuth redirect or API-key form; runs test before save | Admin |
| `ConnectionDetailPage` | `/integrations/connections/:id` | Settings, health, endpoints, deliveries, identities, disconnect | Admin |
| `SlackSettingsForm` | detail | Company incidents channel, channel name pattern, pin emoji | Admin |
| `AlertSourceSetup` | detail | Endpoint URL with copy button, secret shown once, per-tool setup steps (Grafana contact point, Alertmanager `webhook_configs`, SNS subscription), service label mapping | Admin |
| `OnCallSettingsForm` | detail | Region / instance URL, user matching summary | Admin |
| `VideoSettingsForm` | detail | Default provider (Zoom or Meet), fallback static bridge URL | Admin |
| `JiraSettingsForm` | detail | Project, issue type, status mapping (todo / in progress / done / abandoned ↔ Jira statuses), priority mapping, sync restricted incidents (off by default) | Admin |
| `DeliveryLog` | detail | Recent inbound deliveries with outcome and payload excerpt | Admin |
| `IdentityMappingTable` | detail | Unmatched external users; manual match | Admin |
| `HealthPanel` | detail | Status, last success, last error, "Test now" | Admin |
| `DisconnectDialog` | detail | Explains effects; type name to confirm | Admin |
| `WebhooksPage`, `WebhookForm`, `WebhookDeliveryLog` | `/integrations/webhooks` | Outbound webhooks (secret shown once, test, redeliver) | Admin |
| `IntegrationHealthBanner` | app shell (exported) | Shows when a connector is DOWN / NEEDS_REAUTH, says what still works (NFR-02) | All |
| `IncidentIntegrationsPanel` | incident page (exported) | Slack channel link, video link, status, Retry | Incident viewers |
| `RemoteObjectPicker` | catalog service form (exported) | Pick PD/Opsgenie/OnCall service, schedule or escalation policy | Admin |
| `PushOptIn` | user settings (exported) | Browser push permission + registration | Any user |

API client in `features/integrations/api.ts`; live status via the app's real-time channel (`ConnectionStatusChanged`, `IncidentResourceStatusChanged`). Cross-feature exports go through `features/integrations/index.ts`.

---

## 9. Dependencies

Integrations may depend on every module except `app` (common §3.2). It uses only their `api` packages.

| Module | Why |
|--------|-----|
| common | Ids, `DomainEvent`, `IncidentEvent`, `Actor` (`IntegrationActor`), `AuditEvent`, errors, `RequestContext` |
| admin | Users by email, org RBAC, seat status, org settings, deactivation events; implements `AdminNotifier` |
| catalog | Service lookup for alert/change hints; service → on-call tool reference |
| incident | Declare, alert ingestion, incident links, access checks, incident events |
| people | Implements `OnCallProvider`, `DirectPageChannel`; acks, delivery status, participants; role and page events |
| context | Implements `ChangeSource`, `ChannelHistorySource`, `SummaryGenerator`; current state for the pinned message |
| comms | Implements `StakeholderChannelPublisher`, `NotificationSender`, `UpdateDraftAssistant`; cadence for the pinned message; `StatusUpdatePublished` for webhooks |
| statuspage | Implements `StaticSiteStore`, `SiteHosting`, `StatusEmailSender`, `StatusSmsSender`, `StatusWebhookSender` |
| actions | Implements `IssueTracker`, `ActionNotifier`; live action create; follow-up sync |
| timeline | Pin chat messages; `TimelineQueries` for AI drafts (Later). Resource outcomes reach the timeline through `IncidentResourceStatusChanged` (an `IncidentEvent`) |
| pir | Implements `PirDocExporter`, `PirReminderSender`, `PirNarrativeDrafter` |
| reporting | Not needed |

---

## 10. Non-functional requirements

| NFR | Rule in this module |
|-----|---------------------|
| NFR-01 Availability | Inbound `/hooks/v1` served from every Firebreak region behind Firebreak's own DNS. Paging/email providers chosen outside the main cloud provider's failure domain where possible. |
| NFR-02 Degraded mode | See table below. No core function (declare, update, actions, timeline) waits on a third-party call. |
| NFR-04 Paging latency | Pages use a dedicated high-priority worker pool, never batched, never behind other jobs. Target: `DirectPageChannel.deliver` / `OnCallProvider.trigger` → provider accepted within people's 3 s per-call budget, so people meets 10 s p99 end to end. Metric `page_dispatch_latency_seconds`. |
| NFR-05 Scale | Alert ingest sized for 1,000 services: sustain 100 alerts/s per org, burst 1,000/s across platform (design decision). 50 concurrent incidents → 50 channels and pinned messages synced. |
| NFR-06 Security | TLS 1.2+ both ways. Credentials envelope-encrypted with per-org KMS data keys; decrypted only in memory for a call; never logged. Signatures compared in constant time. SSRF guard on customer URLs (HTTPS, public IPs only, no redirects to private ranges). Least OAuth scopes. |
| NFR-07 Audit | `AuditEvent` for every connection, credential (metadata only), endpoint, identity and webhook change. |
| NFR-08 Privacy | Restricted incidents: private chat channel with members only; page text says "Restricted incident (SEVn) – open Firebreak" without title; excluded from outbound webhooks unless `includeRestricted`; Jira sync off unless enabled; never posted to the company channel. |
| NFR-08a Status page | CDN publish runs from the job outbox and retries; status page keeps serving the last published files if publish fails. |
| NFR-12 | Integration metrics (job lag, error rate, page latency) are exported to Firebreak's own monitoring, which alerts through a path independent of this paging pipeline. |

### 10.1 Degraded mode (NFR-02)

| Third party down | Behaviour |
|------------------|-----------|
| Slack / Teams | Incident declared and run in web UI. Channel creation retried with backoff for 24 h, then marked FAILED (Retry button). When it recovers: channel created, Current State posted, queued updates delivered in order. Slack page deliveries fail fast so `people` falls through to its next channel (ending SMS → voice). Updates still go by email. |
| On-call tool | `currentOnCall` fails fast (≤ 3 s); `people` serves its own cached answer (people §3.6) or the owning team (FR-PPL-03). `trigger` failure is reported within 3 s so `people` can page the cached on-call person directly by SMS/voice. |
| Push / SMS / voice provider | `deliver` returns failure fast; `people` moves to the next channel (people §3.4). **Design decision:** a secondary SMS/voice provider is configured for failover, because this is the fallback path itself. |
| Email provider | Jobs retried for 24 h; failures reported to the caller's api. |
| Video provider | Incident continues without bridge; org's fallback static bridge URL used if set (design decision: so FR-DEC-04 still yields a link); Retry offered. |
| Jira / Linear / GitHub | Follow-ups stay editable in Firebreak; changes queued and pushed in order on recovery. |
| Docs, change sources, CDN | Export/publish queued and retried; change backfill returns partial result with a warning. |

### 10.2 Reliability rules

| Topic | Rule |
|-------|------|
| Retries | Exponential backoff with jitter (1 s, 2 s, 4 s … max 10 min) for up to 24 h; pages: one provider failover within the 3 s budget, then report failure so `people` tries the next channel. Honour `Retry-After`. 4xx other than 408/429 is not retried. After the last attempt the job is DEAD and the caller is told. |
| Idempotency (out) | Every job has an idempotency key (e.g. `page:{pageId}:{channel}:{attempt}`, `channel:{incidentId}`). Before creating a remote object, check `IncidentResource` / `SyncLink`; Jira issues carry a Firebreak id property so a retried create finds the existing issue. |
| Idempotency (in) | Dedup by provider delivery id (Slack `event_id`, SNS `MessageId`, `X-GitHub-Delivery`, PagerDuty event id) or SHA-256 of body; duplicates return 200 without reprocessing. |
| Rate limits (out) | Token bucket per connection matching provider limits; pages jump the queue. |
| Ordering | Chat posts and issue updates for one incident/action are delivered in order (per-key serial queue). Pinned message updates are coalesced for 2 s; latest wins. |
| Two-way sync conflicts | Per-field last-writer-wins by timestamp. Inbound changes equal to `lastPushedVersion` are ignored (loop prevention). Issues created in Jira without a Firebreak link are ignored (design decision: Firebreak is where follow-ups start, FR-ACT-05). |
| Webhook endpoint health | Outbound webhook disabled after 50 consecutive failed deliveries over ≥ 24 h; admin notified via `OutboundWebhookDisabled` (design decision). |

---

## 11. Phasing

| Phase | Scope |
|-------|-------|
| **MVP** | Connection/credential/health core, admin UI. Slack: `/incident declare`, `/incident action`, auto channel (private for restricted), topic, pinned Current State sync, pin-to-timeline (emoji + message action), internal updates to incident + company channel, DM pages, join/leave → participants. Alerts: generic webhook, Grafana, Alertmanager, CloudWatch via SNS (D10). On-call: PagerDuty, Opsgenie, Grafana OnCall lookup, escalation, ack (D2). Direct paging push/SMS/voice with fallback. Email (internal updates, status page double opt-in + notifications). Video: Zoom, Google Meet. Jira two-way sync (D5). Outbound webhooks. Status page `StaticSiteStore`, `SiteHosting` (subdomain) and `StatusEmailSender`. All MVP connectors available on the Free plan (§11.1). |
| **v1** | Microsoft Teams (D1). Datadog, New Relic (D10). Linear, GitHub Issues. GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly change sources (FR-CTX-04). Confluence, Google Docs, Notion exports (FR-DOC-08). SMS and webhook delivery for status page subscribers (FR-COM-04e) and stakeholder subscriptions (FR-COM-06). |
| **Later** | Channel message history for AI catch-up and AI PIR drafts (FR-CTX-09, FR-DOC-09). Workflows triggered by incident events (§9 Phase 3). Data residency for stored payloads (NFR-08). |

---

## 12. Acceptance criteria

**Connections and security**

1. An admin connects Slack via OAuth; the connection becomes ACTIVE only after `auth.test` passes. A Responder calling `POST /integrations/connections` gets 403.
2. No API response, log line or `AuditEvent` contains a credential value; database rows hold only ciphertext (checked by test that scans responses and logs for a seeded secret).
3. Disconnecting a connection revokes the token at the provider (where supported), deletes `CredentialRef`, and its inbound endpoints return 404 within 1 min.
4. Revoking the token on the provider side moves the connection to NEEDS_REAUTH on the next call or health check, and `IntegrationHealthBanner` shows it.

**Alerts**

5. A valid Alertmanager payload with 3 alerts gives 3 calls to `incident` alert ingestion with the Alertmanager fingerprints; response 202 in < 1 s.
6. A request with a wrong signature/token gets 401 and is logged as REJECTED_SIGNATURE; nothing reaches `incident`.
7. The same SNS `MessageId` delivered twice produces one ingestion call; the second gets 200.
8. An SNS `SubscriptionConfirmation` is confirmed only if the topic ARN is in the endpoint's allow-list and the signature is valid.
9. A Grafana `resolved` notification yields `status=RESOLVED` with the same fingerprint as the firing one.

**Slack**

10. `/incident declare` is acknowledged within 3 s and opens a modal with title + severity (with definitions); submitting declares the incident with the Slack user's matched Firebreak user as actor.
11. On `IncidentDeclared`, a channel is created, the declarer invited, and Current State posted and pinned; restricted incidents get a private channel with only incident members.
12. Changing the current state in the web app updates the pinned message within 5 s (p95, design target).
13. Adding the configured pin emoji to a message in an incident channel creates one timeline pin; adding it again does not duplicate.
14. `/incident action Restart the cache` in an incident channel creates a live action on that incident; outside an incident channel it returns an ephemeral error.
15. With Slack returning 5xx, an incident can still be declared and updated in the web UI; the channel is created after Slack recovers, with the latest Current State.

**Paging and on-call**

16. Under a load of 100 concurrent pages, `DirectPageChannel.deliver` → provider accepted is ≤ 3 s at p99 (so people meets NFR-04's 10 s).
17. If the push provider fails, `DirectPageChannel(PUSH).deliver` returns a failed `DeliveryResult` within 3 s (or a later failure arrives via `recordDeliveryStatus`), so `people` can try SMS, then voice.
18. A PagerDuty `incident.acknowledged` webhook results in one `people.api` acknowledge call for the matching page.
19. With PagerDuty unreachable, `currentOnCall` fails within 3 s so `people` can use its cache.
20. A page for a restricted incident contains no incident title in SMS, voice or push text.

**Jira, email, webhooks, video**

21. Creating a follow-up action creates one Jira issue even if the job is retried after a timeout; changing status in Jira updates the action via `actions.api`; the resulting outbound update does not echo back.
22. Status page confirmation emails include `List-Unsubscribe` and `List-Unsubscribe-Post` headers; bounce and complaint webhooks for status-page emails are verified, matched by `SubscriberId` metadata and passed to `statuspage.api.SubscriberDeliveryFeedback` (idempotent per provider message id).
23. Outbound webhook deliveries carry a valid `X-Firebreak-Signature`; a 500 response is retried with backoff; restricted incidents are not sent unless `includeRestricted=true`.
24. A webhook URL resolving to a private IP is rejected on create and at send time.
25. On `IncidentDeclared` with Zoom connected, a meeting is created and its join URL is passed to `incident.api.IncidentLinkService.setLink` and shown via `GET /incidents/{id}/integrations`.

---

## 13. Open questions and assumptions

**Must be reconciled with other module specs (being written in parallel)**

| Item | Assumption here |
|------|-----------------|
| SPI names and signatures | Resolved: §4.1 uses the owners' names and signatures (common §3.9). |
| Async result callbacks | Resolved: results come back synchronously from the SPI where the owner defines a return value; later callbacks use owner apis (`PagingService.acknowledge/recordProviderAck/recordDeliveryStatus`, `ExternalIssueSync`). |
| Incident links | Resolved: `incident.api.IncidentLinkService.setLink` stores the Slack channel and video bridge links. |
| Email SPI | Resolved: each owner declares its own SPI (`comms` `NotificationSender`, `statuspage` `StatusEmailSender`, `actions` `ActionNotifier`, `pir` `PirReminderSender`, `admin` `AdminNotifier`); integrations backs them all with one email provider. |
| Event names consumed | Resolved: §6 uses the owners' names. |
| `people` fallback | `people` decides to page cached on-call users directly when an escalation trigger fails; integrations only reports the failure fast. |
| Participants via Slack | Slack join/leave is forwarded to `people` as participant join/leave (FR-PPL-06). |
| Company channel | `comms` decides what goes to the company channel; integrations also blocks restricted incidents there as a safety net. |

**Genuine unknowns**

1. Vendors for SMS/voice, push and email (and the secondary SMS/voice provider). Not in requirements.
2. "Built-in push" (§6): browser web push only, or a native mobile app? Requirements mention only a mobile-responsive web UI (NFR-09); this spec assumes web push.
3. Where push registrations and phone numbers live: `admin` owns User contact methods (§8); this spec assumes `admin` stores phone numbers and integrations stores web push registrations as delivery details.
4. Jira Cloud only, or also Jira Data Center? MVP assumes Cloud.
5. Should the Slack channel be archived when the incident is Closed? Not stated; MVP leaves it open.
6. Multiple Slack workspaces / Jira sites per org: excluded in MVP (design decision in §3.1); confirm with customers.
7. Are v1 connectors (Teams, Datadog, docs exports, …) limited to the paid plan? §11.1 lists only MVP ones for Free.
8. Can an existing Jira issue be linked to a follow-up action, or only created from Firebreak?
9. Retention for `InboundDelivery` payloads (30 days assumed) vs. NFR-11 per-org retention policy.
10. Unmatched Slack users (no Firebreak account with that email): assumed rejected with a sign-in link; confirm with FR-ADM-06 "paged users can take part without a seat".
