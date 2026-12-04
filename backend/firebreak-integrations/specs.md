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
| Chat | Slack (MVP), Microsoft Teams (v1): slash commands, incident channel, pinned "Current State" message, pin-to-timeline, posting internal updates (`/incident update`, v1), channel archiving after Closed. |
| Alert sources | Receive alert webhooks, verify, normalise, fingerprint, firing/resolved, hand to `incident` api. |
| On-call tools | PagerDuty, Opsgenie, Grafana OnCall: read who is on call, trigger escalations, receive acknowledgements (D2); check catalog on-call references (v1). |
| Alert → service | Apply catalog's per-service alert match rules to inbound alerts (decision D4). |
| Direct paging delivery | Browser web push, SMS, voice, Slack DM to a named person; NFR-04 latency; SMS/voice fallback (NFR-02); web-push registrations. |
| Unknown people | Slack users or on-call people with no Firebreak account get a provisional Viewer account through `admin.api` (decision A7, §3.5). |
| Email delivery | Internal update emails (comms), status page subscriber emails incl. double opt-in (statuspage). |
| Video | Create a Zoom / Google Meet bridge when an incident is declared (FR-DEC-04). |
| Issue trackers | Two-way sync of follow-up actions with Jira Cloud (MVP), Linear / GitHub Issues (v1); create an issue or link an existing one by key. |
| Change sources | GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly change events (v1). |
| Docs exports | Confluence, Google Docs, Notion (v1). |
| Outbound webhooks | Signed webhooks on incident events to customer URLs (§6, MVP). |
| Status page publishing | Upload static status page files to object storage/CDN and bind subdomains/custom domains (`statuspage` SPIs `StaticSiteStore`, `SiteHosting`, NFR-08a). |
| AI providers (Later) | LLM-backed summaries and drafts behind context, comms and pir SPIs (FR-CTX-09, FR-COM-09, FR-DOC-09). |
| Admin notices | Email digests and warnings to org admins (`admin` SPI `AdminNotifier`). |
| Auth emails | Invites, password resets and one-time sign-in links (`admin` SPI `AuthEmailSender`, decisions A7, B1). |
| Billing | Talk to the billing provider for checkout, seat and plan changes (`admin` SPI `BillingProvider`); pass its webhooks to `admin.api.SubscriptionSync` (decision A1). |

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
| Alert match rules (storing and editing them) | `catalog` |
| User phone numbers and other contact methods | `admin` (decision I3) |
| Native mobile app for push | not built (decision I2) |
| Jira Data Center / Server | not supported (decision I4) |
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
| FR-COM-01 | Internal updates to incident channel, company channel, email | M | MVP | Chat + email delivery; `/incident update` from Slack (v1, decision E4) |
| FR-COM-04b | Status page email subscribers, double opt-in, one-click unsubscribe | M | MVP | Email delivery with `List-Unsubscribe` |
| FR-COM-04e | RSS/webhook/SMS subscribers | S | v1 | Webhook + SMS delivery (RSS is statuspage's) |
| FR-COM-06 | Stakeholder subscriptions by email/chat/SMS | S | v1 | Delivery channels |
| FR-ACT-01 | Live actions from chat `/incident action ...` | M | MVP | Slash command |
| FR-ACT-05 | Follow-ups synced two-way with Jira/Linear/GitHub Issues | M | MVP / v1 | `IssueTracker` |
| FR-DOC-02 | Pin chat messages to timeline (emoji / message action) | M | MVP | Reaction + message shortcut |
| FR-DOC-08 | Export PIR to Confluence / Google Docs | S | v1 | `PirDocExporter` |
| FR-ADM-05 | Manage integrations | M | MVP | Connector admin REST + UI |
| FR-ADM-06 | Paged users take part without a seat | M | MVP | Provisional Viewer for unknown Slack / on-call people (decision A7) |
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
| PagerDuty | On-call | In + out | MVP (D2) | `people` OnCallProvider; `catalog` OnCallReferenceValidator (v1) | OAuth or REST API key | v3 webhook HMAC (`X-PagerDuty-Signature`) |
| Opsgenie | On-call | In + out | MVP (D2) | `people` OnCallProvider; `catalog` OnCallReferenceValidator (v1) | API key (+ US/EU region) | Endpoint token + header secret |
| Grafana OnCall | On-call | In + out | MVP (D2) | `people` OnCallProvider; `catalog` OnCallReferenceValidator (v1) | API token + instance URL | Endpoint token + `Authorization` header |
| Web push | Direct paging | Out | MVP | `people` DirectPageChannel (PUSH) | Standard Web Push protocol with VAPID keys (Firebreak-owned); browser only, no native app (decision I2) | — |
| SMS / voice (main + failover vendor) | Direct paging | Out (+ ack in) | MVP | `people` DirectPageChannel (SMS, VOICE); SMS also `statuspage` StatusSmsSender (v1), `comms` NotificationSender (SMS) | Firebreak platform accounts at a main vendor and a second failover vendor (decision I1) | Provider request signatures |
| Email (transactional provider) | Email | Out (+ bounce in) | MVP | `comms` NotificationSender, `statuspage` StatusEmailSender, `actions` ActionNotifier (v1), `pir` PirReminderSender (v1), `admin` AdminNotifier (v1), `admin` AuthEmailSender | Firebreak platform account at a transactional email provider (decision I1) | Provider signature on bounce events |
| Billing provider (e.g. Stripe Billing) | Billing | Out + in | MVP (decision A1) | `admin` BillingProvider; webhooks → `admin.api.SubscriptionSync` | Firebreak platform API key | Provider webhook signature |
| Zoom | Video | Out | MVP | event-driven (`IncidentDeclared`) | OAuth | — |
| Google Meet | Video | Out | MVP | event-driven (`IncidentDeclared`) | Google OAuth | — |
| Jira Cloud (Cloud only, decision I4) | Issues | In + out | MVP (D5) | `actions` IssueTracker | Atlassian OAuth 2.0 (3LO) | Webhook secret (HMAC) |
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
| Status page CDN | Hosting | Out | MVP (NFR-08a) | `statuspage` StaticSiteStore, SiteHosting; v1: sign-up edge function + durable queue behind `statuspage` SignupQueue (decision E6, with app infrastructure) |
| LLM provider | AI | Out | Later | `context` SummaryGenerator, `comms` UpdateDraftAssistant, `pir` PirNarrativeDrafter | Platform or org API key | — | Platform cloud credentials | — |

- **Design decision:** paging (push/SMS/voice), email and CDN use Firebreak-owned platform accounts, not per-org connections. Rationale: paging must work for every org with zero setup and is the NFR-02 fallback path.
- **Delivery vendors (decision I1):** one main SMS/voice vendor plus a second SMS/voice vendor for failover (NFR-02, NFR-04), one transactional email provider, and standard browser web push. The vendor names are picked by price and region cover; the code reaches each vendor through an internal adapter so the pick can change without touching owner SPIs.
- **Plans (decision A8):** every connector in this table is available on every plan, Free and Paid. No connector is gated by plan.
- **Number of connections (decision I6):** one Slack workspace and one Jira site per org in MVP (one active connection per connector type). From v1 an org may connect several Slack workspaces and several Jira sites; see §3.2 `Connection.isDefault`.
- **Jira (decision I4):** Jira Cloud only. Jira Data Center / Server is not supported, because a SaaS product cannot easily reach a server behind a customer firewall.

### 3.2 Entities

| Entity | Key attributes | Invariants |
|--------|----------------|------------|
| `Connection` | id, orgId, connectorType, category, displayName, status, settings (JSON, non-secret, schema per type), externalAccountId (Slack team id, Jira cloud id, …), isDefault (v1), grantedScopes, credentialRefId, createdBy, createdAt, lastHealthyAt, lastError | MVP: one active `Connection` per (orgId, connectorType). v1 (decision I6): several active Slack and Jira connections per org; exactly one per type is `isDefault`. New incident channels go to the default Slack workspace; a Jira issue goes to the site of the project chosen for the follow-up's team (else the default site). A Slack team id / Jira cloud id maps to exactly one org. |
| `CredentialRef` | id, connectionId, kind (OAUTH_TOKEN, REFRESH_TOKEN, API_KEY, WEBHOOK_SECRET), ciphertext, wrappedDataKey, kmsKeyId, expiresAt, rotatedAt | Envelope-encrypted with a per-org data key from managed KMS (NFR-06). Never returned by any API or log. Deleted on disconnect. |
| `InboundEndpoint` | id, orgId, connectionId, kind (ALERTS, ONCALL, ISSUES, CHANGES), publicToken (≥ 32 random bytes, URL-safe), verificationMethod, secretRefId, enabled, lastReceivedAt | Token is unguessable, unique, rotatable. Disabled endpoints answer 404. |
| `InboundDelivery` | id, endpointId, receivedAt, dedupKey, verified, outcome (ACCEPTED, DUPLICATE, REJECTED_SIGNATURE, INVALID_PAYLOAD, FAILED), error, payloadExcerpt (≤ 64 KB) | Raw payloads are kept **30 days, fixed** (decision I8), then deleted by a daily job. They are operational data, not incident records, so the org's retention policy (NFR-11, `RetentionPolicyChanged`) does not change this. Alert data handed to `incident` follows `incident`'s retention. Dedup keys kept 24 h. |
| `ExternalIdentity` | orgId, connectionId, externalUserId, userId, matchedBy (EMAIL, MANUAL, PROVISIONED), matchedAt | One Firebreak user per external user per connection. `PROVISIONED` = a provisional Viewer was created for this person (decision A7, §3.5). |
| `PushSubscription` | id, orgId, userId, endpoint (push service URL), p256dh and auth keys (encrypted), userAgent, createdAt, lastSuccessAt | Browser web-push registration (decisions I2, I3). Many per user (one per browser). Deleted when the push service answers 404/410, when the user removes it, or on `UserDeactivated`. Phone numbers are **not** stored here; they are User contact methods in `admin`. |
| `IncidentResource` | id, orgId, incidentId, connectionId, kind (CHAT_CHANNEL, PINNED_MESSAGE, VIDEO_BRIDGE), externalId, url, status (PENDING, CREATED, FAILED, ARCHIVED), private (bool), archiveAt?, attempts, lastError | At most one of each kind per incident. Creation is idempotent on (incidentId, kind). `archiveAt` is set for CHAT_CHANNEL when the incident is Closed (§3.6). |
| `SyncLink` | id, orgId, connectionId, localType (FOLLOW_UP_ACTION, PIR_EXPORT, ESCALATION), localId, externalId, externalUrl, lastPushedVersion, lastRemoteVersion, lastSyncedAt, status (PENDING, LINKED, ERROR, UNLINKED) | One link per (localType, localId, connectionId). |
| `DeliveryJob` | id, orgId, connectionId?, kind (PAGE_PUSH, PAGE_SMS, PAGE_VOICE, PAGE_CHAT, CHAT_POST, CHAT_PIN_UPDATE, CHAT_ARCHIVE, EMAIL, ISSUE_SYNC, DOC_EXPORT, WEBHOOK, CDN_PUBLISH, INCIDENT_RESOURCE), priority (PAGE = highest), idempotencyKey, payload, status (QUEUED, IN_FLIGHT, SUCCEEDED, FAILED, DEAD), attempts, nextAttemptAt, lastError | Persisted outbox; unique idempotencyKey; survives restarts. |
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

**Service hint (decision D4).** `catalog` stores "alert match rules" per service (label key/value pairs); `integrations` applies them. For each `NormalisedAlert`, the alert's labels are checked against the rules read from `catalog.api`:

| Result | `serviceHint` |
|--------|---------------|
| Exactly one service's rule matches | that service |
| No rule matches | left unset; the responder picks the service when promoting the triage item |
| Rules of several services match | left unset (no guess); the delivery log notes the services that matched |

Rules are cached per org and reloaded when `catalog` publishes `ServiceUpdated`, `ServiceArchived` or `ServiceRestored`. Integrations keeps no label → service mapping of its own.

### 3.5 Unknown people (decision A7)

When a person reaches Firebreak through a connector but has no Firebreak account:

| Case | Behaviour |
|------|-----------|
| On-call tool returns a person (`currentOnCall`) whose email matches no user | Integrations returns the `OnCallResponder` with the tool's email and name and no `UserId`. `people` creates the provisional Viewer when it pages them (`admin.api.PagedParticipation.provisionPagedUser`, people §3.4a). When the account appears, integrations stores an `ExternalIdentity` with `matchedBy = PROVISIONED` on the next lookup. |
| A Slack user with no matching account acts inside an incident channel (slash command, pin, joining the channel) | Integrations calls `admin.api.PagedParticipation.provisionPagedUser(org, email, name, incidentId)` with the Slack profile email, then `grantPagedParticipation` for that incident, stores an `ExternalIdentity` with `matchedBy = PROVISIONED`, and runs the action as that user. |
| A Slack user with no matching account runs `/incident declare` outside an incident channel | No incident to act in, so nothing is created; ephemeral reply asks them to get an invite from an admin. |
| Slack profile has no email | No account is created; ephemeral reply explains why. |

A provisional Viewer signs in to the web app by a one-time email link and can act in the incident they were paged into or joined without using a seat (FR-ADM-06). `admin` owns the account, the seat rules and the link; integrations sends the link email through `AuthEmailSender.sendLoginLink` (§4.1).

### 3.6 Incident chat channel lifecycle

| Event | Channel behaviour |
|-------|-------------------|
| Declared, normal | Public channel. |
| Declared, restricted | Private channel; members kept in line with incident members (FR-DEC-07). |
| Restricted → normal (decision B7) | The channel **stays private**, because Slack cannot make a private channel public. Membership is no longer trimmed to incident members; new participants, role holders and paged responders are still invited. `IncidentResource.private` stays true and the incident page shows a note: "Slack channel is private; ask a member to invite you". |
| Normal → restricted (decision L3) | Slack cannot make a public channel private on most plans, so integrations creates a **new private channel**, invites the current incident members, posts a pointer in the old channel ("This incident is now restricted; discussion moved"), archives the old channel and updates `IncidentResource` to the new channel id. Pins and the Current State message are recreated in the new channel. |
| Closed (decision I5) | `archiveAt` = Closed time + the org's `archiveChannelAfterClosedDays` (Slack setting, default 7, allowed 0–90; 0 = archive at once). A `CHAT_ARCHIVE` job archives the channel then; status becomes ARCHIVED. |
| Re-opened before `archiveAt` | The scheduled archive is cancelled. |
| Re-opened after archiving | The channel is unarchived and used again. |

Teams (v1) follows the same rules where its API allows.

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
| `admin.api.spi.AuthEmailSender` | admin | MVP | `sendInvite`, `sendPasswordReset`, `sendLoginLink(org, userId, email, link, incidentId?)` — invites, local-login emails (decision B1) and one-time sign-in links for provisional users (decision A7) | Outbox, high priority (a sign-in link may be needed during an incident) |
| `admin.api.spi.BillingProvider` | admin | MVP | `checkoutUrl(org, plan, seats)`, `requestSeatQuantity(org, seats)`, `requestPlanChange(org, plan)`, `portalUrl(org)` — backed by the billing provider (e.g. Stripe Billing, decision A1) | Sync for URLs; seat/plan requests via outbox with retry. Results come back through the provider's webhook → `SubscriptionSync` |
| `statuspage.api.spi.SignupQueue` | statuspage | v1 (decision E6) | `poll(max)`, `ack(queueMessageId)` over the durable queue that the sign-up edge function writes to while the API is down; built together with app infrastructure | Sync |
| `catalog.api.spi.OnCallReferenceValidator` (one bean per on-call tool) | catalog | v1 (decision D3) | Check that a service's on-call reference (service / schedule / escalation policy) exists in the connected tool; see catalog spec | Sync, 3 s timeout; on timeout or tool down, report "could not check" so catalog only warns (MVP behaviour) |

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
| `StatusUpdateService.publishNow` (`audience = INTERNAL`, `source = UpdateSource.CHAT`) | comms | `/incident update <text>` from Slack (v1, decision E4); comms applies its normal rules (routing, cadence reset) |
| `Directory.findByEmail / findByExternalId`, `AccessPolicy`, `OrgSettingsQuery` | admin | Identity matching, role checks |
| `PagedParticipation.provisionPagedUser`, `grantPagedParticipation` | admin | Unknown Slack users acting in an incident channel (decision A7, §3.5) |
| `SubscriptionSync.applySubscription` | admin | Billing-provider webhooks: plan and seat count (decision A1) |
| `ServiceCatalog.findByKey / search`, `ResponderSuggestions`; per-service alert match rules | catalog | Service hints (decision D4, §3.4), on-call refs |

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
| `IncidentResourceStatusChanged` (implements `IncidentEvent`) | orgId, incidentId, kind, status (incl. ARCHIVED), url?, error?, actor = `SystemActor("integrations")`, occurredAt | Yes (incident viewers) |
| `OutboundWebhookDisabled` | orgId, webhookId, consecutiveFailures, occurredAt | Yes (admins) |
| `AuditEvent` (common) | for every change to Connection, credentials (no values), endpoints, identities, webhooks | — |

---

## 6. Events consumed

Event names match the owning specs (common §3.8).

| Event | From | Reaction |
|-------|------|----------|
| `IncidentDeclared` | incident | Create Slack channel (private if restricted), set topic, invite declarer, post + pin Current State; create video bridge; report links to `incident.api`; queue outbound webhooks (FR-DEC-04) |
| `IncidentStateChanged`, `IncidentSeverityChanged`, `IncidentDetailsUpdated` | incident | Update channel topic and pinned message; outbound webhooks. Resolved / re-opened (`reopened = true`) / Closed are all `IncidentStateChanged` (`to` = `RESOLVED` / active state / `CLOSED`); incident publishes no separate resolve/reopen/close events. On `CLOSED`: schedule the channel archive; on re-open: cancel it or unarchive (§3.6, decision I5). |
| `IncidentVisibilityChanged`, `IncidentMemberAdded/Removed` | incident | Keep private channel membership in line with incident members while restricted (FR-DEC-07). Restricted → normal: channel stays private, membership trimming stops, note shown (§3.6, decision B7). |
| `ServiceUpdated`, `ServiceArchived`, `ServiceRestored` | catalog | Reload the org's cached alert match rules (§3.4, decision D4) |
| `CurrentStateUpdated` | context | Edit pinned "Current State" message (FR-CTX-02) |
| `UpdateCadenceChanged` | comms | Re-render "next update due" on the pinned message (context §4.4) |
| `RoleAssigned`, `RoleHandedOver` | people | Invite user to channel; update pinned message roles |
| `PageDispatched` / `ParticipantJoined` | people | Invite paged responders (recipients read via `PagingService.list`) and new participants to the channel |
| `StatusUpdatePublished` | comms | Outbound webhooks (delivery itself goes via SPI) |
| `ActionCreated` / `ActionStatusChanged` | actions | Outbound webhooks |
| `UserDeactivated` | admin | Delete `ExternalIdentity` rows; delete the user's `PushSubscription` rows |

---

## 7. REST API

### 7.1 Connector management (session or API key, `/api/v1`)

| Method | Path | Role | Purpose |
|--------|------|------|---------|
| GET | `/integrations/catalog` | Admin | Connector types, category, phase, auth kind, connected? (no plan gating, decision A8) |
| GET | `/integrations/health` | Any user | Name + status of each connection (no settings) |
| GET | `/integrations/connections` | Admin | List connections |
| POST | `/integrations/connections` | Admin | Create key-based connection (type, settings, credentials); runs test. A second Slack or Jira connection returns 409 in MVP (decision I6) |
| POST | `/integrations/connections/{id}/make-default` | Admin | v1: make this the default Slack workspace / Jira site (decision I6) |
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
| GET | `/integrations/push/vapid-public-key` | Any user | Public key the browser needs to subscribe (decision I2) |
| GET / POST / DELETE | `/integrations/me/push-subscriptions` | Any user | List / register / remove this browser's web-push registration (`PushSubscription`, decision I3) |
| GET | `/incidents/{incidentId}/integrations` | `IncidentAccess.canView` | Channel link, video link, resource status, `private` flag and `archiveAt` for the channel |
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
| POST | `/hooks/v1/billing/{provider}/events` | Subscription created / changed / cancelled (decision A1) | Provider webhook signature | provider customer id → org; passed to `admin.api.SubscriptionSync.applySubscription` (idempotent) |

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
| `SlackSettingsForm` | detail | Company incidents channel, channel name pattern, pin emoji, "archive channel N days after Closed" (default 7, decision I5); v1: default workspace | Admin |
| `AlertSourceSetup` | detail | Endpoint URL with copy button, secret shown once, per-tool setup steps (Grafana contact point, Alertmanager `webhook_configs`, SNS subscription), link to the catalog's per-service alert match rules (decision D4) | Admin |
| `OnCallSettingsForm` | detail | Region / instance URL, user matching summary | Admin |
| `VideoSettingsForm` | detail | Default provider (Zoom or Meet), fallback static bridge URL | Admin |
| `JiraSettingsForm` | detail | Jira Cloud site (decision I4), project, issue type, status mapping (todo / in progress / done / abandoned ↔ Jira statuses), priority mapping, sync restricted incidents (off by default) | Admin |
| `DeliveryLog` | detail | Recent inbound deliveries with outcome and payload excerpt | Admin |
| `IdentityMappingTable` | detail | Unmatched external users; manual match; people matched as provisional Viewers (`PROVISIONED`, decision A7) | Admin |
| `HealthPanel` | detail | Status, last success, last error, "Test now" | Admin |
| `DisconnectDialog` | detail | Explains effects; type name to confirm | Admin |
| `WebhooksPage`, `WebhookForm`, `WebhookDeliveryLog` | `/integrations/webhooks` | Outbound webhooks (secret shown once, test, redeliver) | Admin |
| `IntegrationHealthBanner` | app shell (exported) | Shows when a connector is DOWN / NEEDS_REAUTH, says what still works (NFR-02) | All |
| `IncidentIntegrationsPanel` | incident page (exported) | Slack channel link, video link, status, Retry; note when the channel is private on a normal incident (decision B7); "archived" / "archives on <date>" | Incident viewers |
| `RemoteObjectPicker` | catalog service form (exported) | Pick PD/Opsgenie/OnCall service, schedule or escalation policy | Admin |
| `PushOptIn` | user settings (exported) | Browser web-push permission + registration, list of registered browsers (phone numbers are edited in admin's contact methods) | Any user |
API client in `features/integrations/api.ts`; live status via the app's real-time channel (`ConnectionStatusChanged`, `IncidentResourceStatusChanged`). Cross-feature exports go through `features/integrations/index.ts`.

---

## 9. Dependencies

Integrations may depend on every module except `app` (common §3.2). It uses only their `api` packages.

| Module | Why |
|--------|-----|
| common | Ids, `DomainEvent`, `IncidentEvent`, `Actor` (`IntegrationActor`), `AuditEvent`, errors, `RequestContext` |
| admin | Users by email, org RBAC, seat status, org settings, deactivation events; provisional Viewer accounts (`PagedParticipation`, A7); `SubscriptionSync` (A1); implements `AdminNotifier`, `AuthEmailSender`, `BillingProvider` |
| catalog | Service lookup for alert/change hints; per-service alert match rules (D4); service → on-call tool reference; implements `OnCallReferenceValidator` (D3, v1) |
| incident | Declare, alert ingestion, incident links, access checks, incident events |
| people | Implements `OnCallProvider`, `DirectPageChannel`; acks, delivery status, participants; role and page events |
| context | Implements `ChangeSource`, `ChannelHistorySource`, `SummaryGenerator`; current state for the pinned message |
| comms | Implements `StakeholderChannelPublisher`, `NotificationSender`, `UpdateDraftAssistant`; cadence for the pinned message; `StatusUpdatePublished` for webhooks; `publishNow` for `/incident update` (E4, v1) |
| statuspage | Implements `StaticSiteStore`, `SiteHosting`, `StatusEmailSender`, `StatusSmsSender`, `StatusWebhookSender`, `SignupQueue` (v1, E6) |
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
| NFR-07 Audit | `AuditEvent` for every connection, credential (metadata only), endpoint, identity (incl. provisional accounts created) and webhook change. |
| NFR-11 Retention | Raw inbound payloads (`InboundDelivery`) are kept 30 days fixed, outside the org retention policy (decision I8). |
| NFR-08 Privacy | Restricted incidents: private chat channel with members only; page text says "Restricted incident (SEVn) – open Firebreak" without title; excluded from outbound webhooks unless `includeRestricted`; Jira sync off unless enabled; never posted to the company channel. |
| NFR-08a Status page | CDN publish runs from the job outbox and retries; status page keeps serving the last published files if publish fails. |
| NFR-12 | Integration metrics (job lag, error rate, page latency) are exported to Firebreak's own monitoring, which alerts through a path independent of this paging pipeline. |

### 10.1 Degraded mode (NFR-02)

| Third party down | Behaviour |
|------------------|-----------|
| Slack / Teams | Incident declared and run in web UI. Channel creation retried with backoff for 24 h, then marked FAILED (Retry button). When it recovers: channel created, Current State posted, queued updates delivered in order. Slack page deliveries fail fast so `people` falls through to its next channel (ending SMS → voice). Updates still go by email. |
| On-call tool | `currentOnCall` fails fast (≤ 3 s); `people` serves its own cached answer (people §3.6) or the owning team (FR-PPL-03). `trigger` failure is reported within 3 s so `people` can page the cached on-call person directly by SMS/voice. |
| Push / SMS / voice provider | `deliver` returns failure fast; `people` moves to the next channel (people §3.4). SMS and voice fail over from the main vendor to the second vendor inside the 3 s budget (decision I1), because this is the fallback path itself. |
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
| Two-way sync conflicts | Per-field last-writer-wins by timestamp. Inbound changes equal to `lastPushedVersion` are ignored (loop prevention). Issues with no Firebreak link are ignored. An issue gets a link either when Firebreak creates it or when a user links an existing issue by key (decision I7): integrations checks the key on the org's connected site via `IssueTracker.fetch`, then sets the Firebreak id property on the issue so webhooks and retries find it; from then on the same sync rules apply. |
| Webhook endpoint health | Outbound webhook disabled after 50 consecutive failed deliveries over ≥ 24 h; admin notified via `OutboundWebhookDisabled` (design decision). |

---

## 11. Phasing

| Phase | Scope |
|-------|-------|
| **MVP** | Connection/credential/health core, admin UI. Slack: `/incident declare`, `/incident action`, auto channel (private for restricted), topic, pinned Current State sync, pin-to-timeline (emoji + message action), internal updates to incident + company channel, DM pages, join/leave → participants, channel stays private after restricted → normal (B7), channel archive 7 days after Closed, org-configurable (I5). Provisional Viewer accounts for unknown Slack / on-call people (A7). One Slack workspace and one Jira site per org (I6). Alerts: generic webhook, Grafana, Alertmanager, CloudWatch via SNS (D10), with catalog alert match rules applied (D4); raw payloads kept 30 days (I8). On-call: PagerDuty, Opsgenie, Grafana OnCall lookup, escalation, ack (D2). Direct paging by browser web push (I2) and SMS/voice through a main and a failover vendor (I1). Email through a transactional provider (internal updates, status page double opt-in + notifications, `AuthEmailSender` invites / resets / sign-in links). Billing provider: `BillingProvider` and billing webhooks → `SubscriptionSync` (A1). Video: Zoom, Google Meet. Jira Cloud two-way sync (D5, I4), including linking an existing issue by key (I7). Outbound webhooks. Status page `StaticSiteStore`, `SiteHosting` (subdomain) and `StatusEmailSender`. Every connector, in every phase, is available on every plan (A8). |
| **v1** | Microsoft Teams (D1). `/incident update` from Slack (and Teams) via `comms` with `UpdateSource.CHAT` (E4). `OnCallReferenceValidator` for catalog (D3). Status page sign-up edge function, durable queue and `SignupQueue` with app infrastructure (E6). Several Slack workspaces / Jira sites per org with a default each (I6). Datadog, New Relic (D10). Linear, GitHub Issues. GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly change sources (FR-CTX-04). Confluence, Google Docs, Notion exports (FR-DOC-08). SMS and webhook delivery for status page subscribers (FR-COM-04e) and stakeholder subscriptions (FR-COM-06). |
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

**Decisions applied**

26. (A8) A Free-plan org can connect every connector in §3.1, including v1 ones once released; no connector call returns a plan error.
27. (A7) PagerDuty returns an on-call person whose email matches no user: `currentOnCall` returns them with email and name and no `UserId`, and integrations creates no account itself (people provisions when paging).
28. (A7) An unknown Slack user runs `/incident action …` in an incident channel: `PagedParticipation.provisionPagedUser` and `grantPagedParticipation` are called once, an `ExternalIdentity` with `matchedBy = PROVISIONED` is stored, and the action is created as that user; a second command does not create another account; the same user running `/incident declare` outside an incident channel gets an ephemeral error and no account.
29. (B7) Making a restricted incident normal leaves the Slack channel private, stops removing non-members, and `GET /incidents/{id}/integrations` returns `private = true`.
30. (L3) Making a normal incident restricted creates a new private channel with only incident members, posts a pointer in the old public channel, archives it, and `GET /incidents/{id}/integrations` returns the new channel with `private = true`.
31. (I5) With the default setting, the channel is archived 7 days after Closed; re-opening on day 3 cancels the archive; re-opening after archiving unarchives it; an org setting of 0 archives at once.
32. (I6) In MVP, creating a second Slack or Jira connection for the same org returns 409.
33. (I7) Linking follow-up `A-3` to existing Jira issue `OPS-123` creates no new issue, sets the Firebreak id property on `OPS-123`, and a later status change in Jira reaches `actions` via `ExternalIssueSync`; an unknown key returns an error from `IssueTracker.fetch`.
34. (I8) An `InboundDelivery` older than 30 days is deleted by the daily job even when the org's retention policy is longer.
35. (D4) An alert whose labels match exactly one service's alert match rule gets that `serviceHint`; with no match or several matches `serviceHint` is empty.
36. (I1) With the main SMS vendor failing, an SMS page is sent through the failover vendor and `deliver` still returns within 3 s.
37. (I2, I3) A browser registers for web push; a push service 410 response deletes that `PushSubscription`; no phone number is stored by integrations.
38. (v1, E4) `/incident update Database restored` in an incident channel calls `StatusUpdateService.publishNow` with `audience = INTERNAL` and `source = CHAT` as the matched user; a user without edit access to the incident gets an ephemeral error.
39. (v1, D3) `OnCallReferenceValidator` reports a missing PagerDuty escalation policy as invalid, and reports "could not check" within 3 s when PagerDuty is down.
40. (A7, B1) `AuthEmailSender.sendLoginLink` queues one email job and returns at once; with the email provider down the job is retried and the admin call is not blocked.
41. (A1) A signed billing webhook for a seat change calls `SubscriptionSync.applySubscription` once; the same webhook delivered twice is a 200 duplicate; a bad signature gets 401 and nothing reaches `admin`.
42. (v1, E6) Sign-ups written by the edge function while the API is down are returned by `SignupQueue.poll` and are not returned again after `ack`.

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

1. Resolved (decision I1): one main SMS/voice vendor plus a failover vendor, a transactional email provider and standard web push; vendor names picked by price and region cover (§3.1).
2. Resolved (decision I2): browser web push only, no native app (§3.1).
3. Resolved (decision I3): phone numbers live in `admin`; web-push registrations live here as `PushSubscription` (§3.2).
4. Resolved (decision I4): Jira Cloud only (§3.1).
5. Resolved (decision I5): the channel is archived 7 days after Closed; the org can change the delay (§3.6).
6. Resolved (decision I6): one Slack workspace / Jira site per org in MVP; several, with a default, in v1 (§3.1, §3.2).
7. Resolved (decision A8): all connectors are on every plan (§3.1).
8. Resolved (decision I7): an existing Jira issue can be linked by key (§10.2; actions §3.4).
9. Resolved (decision I8): raw inbound payloads are kept 30 days fixed, outside the org retention policy (§3.2).
10. Resolved (decision A7): unmatched Slack / on-call people get a provisional Viewer account (`admin.api.PagedParticipation.provisionPagedUser`), sign in by one-time email link sent via `AuthEmailSender`, and act without a seat (§3.5).
11. Resolved (decision B7): a channel stays private when a restricted incident becomes normal (§3.6).
12. Resolved (decision D3): integrations implements `catalog.api.spi.OnCallReferenceValidator` in v1 (§4.1).
13. Resolved (decision D4): catalog's per-service alert match rules are applied here; no match leaves the service unset (§3.4).
14. Resolved (decision E4): `/incident update` arrives in v1 and calls `comms` with `UpdateSource.CHAT` (§4.2).
15. Resolved (decision L3): normal → restricted moves the discussion to a new private channel; the old public channel gets a pointer and is archived (§3.6).
16. Resolved (decision A1): integrations implements `admin.api.spi.BillingProvider` and passes billing webhooks to `admin.api.SubscriptionSync` (§4.1, §7.2).
17. Resolved (decision E6): integrations, with app infrastructure, provides the v1 sign-up edge function, durable queue and `statuspage.api.spi.SignupQueue` (§4.1).
