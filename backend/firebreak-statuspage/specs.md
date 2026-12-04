# firebreak-statuspage — Module Spec

**Module:** `firebreak-statuspage` (`com.firebreak.statuspage`), plus the public static app `frontend/apps/status-page/`
**Source:** `requirement.md` v0.3, `backend/firebreak-common/specs.md` (cross-module contracts), `README.md`
**Status:** Draft

---

## 1. Purpose and scope

The public, Firebreak-hosted status page that tells customers what is broken and what is being done (FR-COM-04, D3). Responders author everything inside Firebreak; customers read it from a static site on a CDN that keeps working when the Firebreak app is down (NFR-08a).

**In scope**

- One StatusPage per org on every plan, in MVP and v1 (decision A5): Firebreak subdomain (all plans), custom domain and branding (paid, v1) (FR-COM-04c, §11.1).
- Components mapped to catalog services, with manually set states and a suggested state from open incidents (FR-COM-04a).
- Public incidents and public updates, drafted and published from inside the incident, using comms external templates (FR-COM-03) and comms approval (FR-COM-05, v1).
- Incident history on the public page (FR-COM-04).
- Email subscribers with double opt-in and one-click unsubscribe, for all or selected components (FR-COM-04b, D8). RSS/Atom, webhook and SMS subscribers in v1 (FR-COM-04e).
- Scheduled maintenance (FR-COM-04d, v1).
- Static publishing pipeline: publish-time generation of JSON/HTML snapshots uploaded to the CDN (NFR-08a).
- The public static app (`apps/status-page`) and the authoring UI (`apps/web/src/features/statuspage`).

**Out of scope**

- Internal status updates, templates, cadence reminders, approval workflow, stakeholder subscriptions — owned by `comms` (§3.1). Statuspage only calls them.
- Outbound webhooks on incident events (§6 "Public API & webhooks") — owned by `integrations`. Status page webhook subscribers (FR-COM-04e) are a separate, customer-facing feature.
- Actual email/SMS/HTTP delivery, object storage, CDN and TLS — reached through SPIs (§4.2).
- Uptime percentages/bars, component groups, multiple languages — not in requirements.

---

## 2. Requirements covered

| ID | Summary | Pri | Phase | Notes |
|----|---------|-----|-------|-------|
| FR-COM-04 | Hosted public page: components mapped to services, current incidents, history; external updates drafted and published from inside the incident | M | MVP | Core of module |
| FR-COM-04a | Component states set manually; Firebreak suggests a state from affected services + severity | M | MVP | Suggestion is never auto-applied |
| FR-COM-04b | Email subscribers: double opt-in, one-click unsubscribe, all or selected components | M | MVP | D8: email only in MVP |
| FR-COM-04c | Custom domain + basic branding (logo, colours) | S | v1 | Paid plan only (§11.1) |
| FR-COM-04d | Scheduled maintenance announcements | S | v1 | |
| FR-COM-04e | RSS/Atom feed, outbound webhook, SMS subscribers | S | v1 | D8 |
| FR-COM-05 | Optional approval before external messages publish | S | v1 | Workflow owned by `comms`; paid plan only (§11.1) |
| FR-COM-03 | Templates per state and audience (external customer) | M | MVP | Consumed from `comms` |
| FR-COM-07 | Separate audiences | M | MVP | Public page shows only explicitly published content |
| FR-COM-08 | Every update timestamped and on the timeline with author and audience | M | MVP | Via `PublicUpdatePublished` (IncidentEvent) |
| FR-DEC-07, NFR-08 | Restricted incidents | M | MVP | Authoring needs `IncidentAccess.canEdit` |
| NFR-08a | Static hosting/CDN, separate from main app, 99.99% monthly | — | MVP | §4.3 pipeline |
| NFR-10 | WCAG 2.1 AA for status page | — | MVP | §8.3 |
| D3 | Status page in MVP; custom domain, maintenance, approvals in Phase 2 | — | — | Drives §11 |
| D8 | Email only in MVP; RSS/webhook/SMS in Phase 2 | — | — | Drives §11 |
| §11.1 | Free: one page on Firebreak subdomain; subscribers free and unlimited | — | MVP | Plan checks via `admin.api` |

---

## 3. Domain model

Ids are `record`s wrapping `UUID` in `statuspage.api`: `StatusPageId`, `ComponentId`, `PublicIncidentId`, `PublicUpdateId`, `SubscriberId`, `MaintenanceId`.

### 3.1 Entities

| Entity | Key attributes | Invariants |
|--------|----------------|------------|
| **StatusPage** | id, orgId, name, `subdomainSlug`, customDomain (hostname, `DomainStatus`) [v1], branding (logoFile, primaryColour, accentColour) [v1], `severityStateMapping` (severity rank → ComponentState), `siteKey` (opaque, used for CDN paths and public API), lastPublishedVersion, lastPublishStatus | Exactly one page per org on every plan, in MVP and v1 (decision A5). Slug unique across Firebreak, 3–40 chars `[a-z0-9-]`. Custom domain and branding only stored/published while plan allows (§11.1). Brand colours must pass 4.5:1 contrast against the text colour used on them (NFR-10). |
| **Component** | id, pageId, name, description, displayOrder, `serviceIds` (set of catalog `ServiceId`), state (`ComponentState`), stateChangedAt, stateChangedBy | Name unique per page. A service may map to several components and vice versa. Every state change records actor, time and optional incidentId. |
| **PublicIncident** | id (public, distinct from `IncidentId`), pageId, incidentId, publicTitle, componentIds, publicStatus (`INVESTIGATING / IDENTIFIED / MITIGATED / RESOLVED`), firstPublishedAt, resolvedAt | At most one per (page, incident). Created only by the first published update — never automatically. ≥1 component. Never exposes internal title, `IncidentId`, severity or responders. |
| **PublicUpdate** | id, publicIncidentId (null until first publish), incidentId, publicStatus, body (plain text + limited Markdown), componentIds, templateId?, authorId, state (`PublicUpdateState`), approvalRef? [v1], approvedBy? [v1], approvalBypassed (bool) [v1], publishedAt | Body 1–5,000 chars. Published updates are immutable: no edit, no delete (decision E7). A mistake is corrected by publishing a new update. |
| **StatusPageSubscriber** | id, pageId, channel (`EMAIL` MVP; `SMS`, `WEBHOOK` v1), address (email / E.164 phone / https URL), `allComponents` (bool), componentIds, state (`PENDING`, `CONFIRMED`, `EXPIRED`), confirmTokenHash + expiresAt, manageTokenHash, confirmedAt, softBounceCount | Unique per (page, channel, address). `allComponents` xor non-empty componentIds. Tokens stored only as SHA-256 hashes. Free and unlimited (§11.1). No row is kept for an unsubscribed address (decision E8, §3.4). |
| **SuppressionEntry** | pageId, channel, addressHash (HMAC-SHA-256 of the normalised address with a server-side key), reason (`USER`, `ADMIN`, `HARD_BOUNCE`, `COMPLAINT`), suppressedAt | Unique per (page, channel, addressHash). Holds no plain address. Nothing is sent to a suppressed address except a confirmation the person asks for by signing up again (decision E8). |
| **ScheduledMaintenance** [v1] | id, pageId, title, body, componentIds, scheduledStart, scheduledEnd, `autoSetComponentState` (bool), state (`MaintenanceState`), updates (time, body) | start < end; ≥1 component. |

`ComponentState` (FR-COM-04a): `OPERATIONAL`, `DEGRADED_PERFORMANCE`, `PARTIAL_OUTAGE`, `MAJOR_OUTAGE`, `UNDER_MAINTENANCE`.
**Overall page status** = worst component state, ordered `MAJOR_OUTAGE > PARTIAL_OUTAGE > DEGRADED_PERFORMANCE > UNDER_MAINTENANCE > OPERATIONAL`. *Design decision:* maintenance ranks below any outage so a real outage is never hidden by maintenance.

### 3.2 Component state

Any state may move to any other state by a manual action (Admin or Responder). No transitions are automatic except maintenance windows the author opted into (v1, below).

**Suggested state** (FR-COM-04a), computed on read, never written:

1. Find open incidents (Declared…Identified) whose affected services intersect `component.serviceIds`, read via `incident.api`.
2. Map each incident's severity **rank** (1 = most severe) through `severityStateMapping`. Default: rank 1 → `MAJOR_OUTAGE`, rank 2 → `PARTIAL_OUTAGE`, rank ≥3 → `DEGRADED_PERFORMANCE`. *Design decision:* map by rank because severity names are configurable per org (FR-DEC-03).
3. Take the worst across incidents. If none remain open (all Mitigated/Resolved), suggest `OPERATIONAL`. If a v1 maintenance is in progress and no incident applies, suggest `UNDER_MAINTENANCE`.
4. Incidents the viewing user cannot see (FR-DEC-07) are left out of the suggestion shown to that user.

### 3.3 Public update states

```
DRAFT ──publish (no approval needed)──────────────► PUBLISHED
  │ └─publish (approval on, v1)──► PENDING_APPROVAL ──approved or IC bypass──► PUBLISHED
  │                                     └──rejected──► DRAFT (with reviewer comment)
  └──discard──► DISCARDED
```

- Approval is needed when the org has external approval enabled in `comms` and the plan allows it (FR-COM-05, §11.1).
- Approval rules belong to `comms` (decision E3): one approval from any listed approver, no self-approval. **SEV1 bypass [v1]:** the IC can publish with a bypass reason. Statuspage requests approval if none is pending, then calls `ApprovalService.bypass(requestId, reason)`; comms checks that the incident is SEV1 (rank 1) and the caller is the current IC, audits it and tells the approvers. On `ApprovalDecided(BYPASSED)` the update is published with `approvalBypassed = true`.
- `PUBLISHED` is final (decision E7). There is no edit or delete of a published update; to correct it, the author posts a new update, which may keep the same status. The authoring UI offers "Post a correction", which opens a new draft pre-filled with the old update's status, components and body.
- On PUBLISHED: create `PublicIncident` if missing, set its `publicStatus`/`componentIds` from the update, set `resolvedAt` when status is `RESOLVED`. A later non-resolved update re-opens it (matches incident re-open, §4).

### 3.4 Subscriber states (FR-COM-04b)

```
            confirm link (≤7 days)                 one-click unsubscribe / admin remove
PENDING ───────────────────────────► CONFIRMED ─────────────────────────────────────► UNSUBSCRIBED
   │ token expires                        ▲                                                │
   ▼                                      └──────── sign up again (new PENDING cycle) ◄────┘
EXPIRED ── sign up again ──► PENDING
```

- Only `CONFIRMED` subscribers receive notifications.
- **Retention (decision E8):** `UNSUBSCRIBED` is not kept as a subscriber row. On unsubscribe (user, admin, hard bounce or complaint) the row is deleted and only a `SuppressionEntry` (hashed address + reason) remains, so no further mail is sent. `EXPIRED` rows are deleted 30 days after their token expired, by a daily job. Signing up again works as before (new double opt-in); confirming removes the suppression entry.
- Delivery feedback (from `integrations`, see `SubscriberDeliveryFeedback`): a **hard bounce** or **spam complaint** moves the subscriber to `UNSUBSCRIBED` with that reason. A **soft bounce** increments `softBounceCount`; 3 soft bounces in a row also unsubscribe (`HARD_BOUNCE`); any successful delivery resets the count. *Design decision:* stops sending to dead or unwilling addresses, which protects deliverability for every org on the shared email provider. The address can sign up again later (new double opt-in).
- *Design decision:* confirm token valid 7 days; rationale: covers weekends and slow inboxes.
- Sign-up for an existing address never reveals its state; it re-sends confirmation if PENDING/EXPIRED/UNSUBSCRIBED, and does nothing visible if CONFIRMED.
- v1: `WEBHOOK` confirms when a verification POST to the URL returns 2xx; `SMS` confirms with a 6-digit code typed on the page (*Design decision:* the same double opt-in idea per channel).
- v1 SMS countries (decision E9): SMS sign-up is accepted only for numbers in a platform-wide country allow-list; other numbers get 400 `SMS_COUNTRY_NOT_SUPPORTED`. Any extra per-country opt-in rules are set in v1 with the chosen SMS vendor.

### 3.5 Scheduled maintenance [v1] (FR-COM-04d)

`SCHEDULED → IN_PROGRESS → COMPLETED`, `SCHEDULED | IN_PROGRESS → CANCELLED`. Start/end are moved by a scheduler at the stored times; an author may end early. If `autoSetComponentState`, start sets components to `UNDER_MAINTENANCE` and end sets them back to `OPERATIONAL` unless someone changed them manually during the window. *Design decision:* scheduling is itself the manual action, so this respects FR-COM-04a.

---

## 4. Module API

### 4.1 Java `api` services (`com.firebreak.statuspage.api`)

| Service | Methods (brief) | Used by |
|---------|-----------------|---------|
| `StatusPageService` | `StatusPageView create(OrgId, String name, String slug)`; `update(StatusPageId, StatusPageSettings)`; `Optional<StatusPageView> findForOrg(OrgId)`; `republish(StatusPageId)` | REST, admin UI |
| `ComponentService` | `ComponentView create(StatusPageId, ComponentDraft)`; `update(ComponentId, ComponentDraft)`; `delete(ComponentId)`; `reorder(StatusPageId, List<ComponentId>)`; `setState(ComponentId, ComponentState, String reason, Optional<IncidentId>)`; `List<ComponentView> list(StatusPageId)` | REST |
| `ComponentSuggestionQuery` | `List<ComponentSuggestion> forIncident(IncidentId)`; `List<ComponentSuggestion> forPage(StatusPageId)` — `ComponentSuggestion(componentId, currentState, suggestedState, List<IncidentId> basedOn)` | REST, incident page panel |
| `PublicUpdateService` | `PublicUpdateView createDraft(IncidentId, PublicStatus, Optional<TemplateId>)`; `updateDraft(PublicUpdateId, PublicUpdateDraft)`; `PublishResult publish(PublicUpdateId, Optional<String> bypassReason)` (`PUBLISHED` or `PENDING_APPROVAL`; bypass reason v1, SEV1 IC only, §3.3); `discard(PublicUpdateId)` (drafts only). No method edits a published update (E7) | REST |
| `PublicUpdateBulkQuery` [v1] | `Page<PublicUpdateSummary> page(OrgId, Cursor, int size)` — first public update per incident (decision H4) | `reporting` rebuild job only (system caller) |
| `PublicIncidentQuery` | `Optional<PublicIncidentView> findByIncident(IncidentId)` (with published updates) | `timeline`, `actions` (checklist start-up check), `reporting` (read-only). Not `pir`: pir may not depend on statuspage (common §3.2) |
| `MaintenanceService` [v1] | `schedule(StatusPageId, MaintenanceDraft)`; `update(...)`; `cancel(MaintenanceId)`; `completeEarly(MaintenanceId)`; `postUpdate(MaintenanceId, String body)` | REST |

| `SubscriberDeliveryFeedback` | `void recordFeedback(SubscriberId id, DeliveryFeedback kind, Instant at, String providerMessageId)` — `DeliveryFeedback`: `DELIVERED`, `SOFT_BOUNCE`, `HARD_BOUNCE`, `COMPLAINT`. Idempotent per `providerMessageId`. | `integrations` (email provider bounce/complaint webhooks) |

`SubscriberService` (sign-up, confirm, unsubscribe, preferences, admin list/remove) and `SnapshotPublisher` stay in `internal`; only REST uses them. Outgoing subscriber emails carry the `SubscriberId` in provider metadata so feedback can be matched back.
Every write checks org RBAC from `admin.api` (§3.5 of common) and, for incident-scoped calls, `IncidentAccess.canEdit`.

### 4.2 SPIs declared (`com.firebreak.statuspage.api.spi`)

Implemented by `integrations` or app infrastructure (common §3.4). Statuspage never depends on them directly.

| SPI | Methods (brief) | Phase |
|-----|-----------------|-------|
| `StaticSiteStore` | `void put(SiteKey, List<SiteFile> files)` (`SiteFile(path, bytes, contentType, cacheControl)`); `void delete(SiteKey, List<String> paths)`; `void purge(SiteKey, List<String> paths)` (CDN invalidation) | MVP |
| `SiteHosting` | `void bindSubdomain(SiteKey, String slug)`; `void unbind(SiteKey, String host)`; `DomainSetup requestCustomDomain(SiteKey, String hostname)` (DNS records to add); `DomainStatus checkCustomDomain(SiteKey, String hostname)` (`PENDING_VERIFICATION / ACTIVE / FAILED`, TLS issued by CDN) | MVP (subdomain), v1 (custom) |
| `StatusEmailSender` | `void send(StatusEmail)` — `StatusEmail(to, subject, htmlBody, textBody, listUnsubscribeUrl, listUnsubscribePostUrl, idempotencyKey)` | MVP |
| `StatusSmsSender` | `void send(String e164, String text, String idempotencyKey)` | v1 |
| `StatusWebhookSender` | `WebhookResult post(URI url, String jsonBody, String signingSecretRef, String idempotencyKey)` | v1 |
| `SignupQueue` | `List<QueuedSignup> poll(int max)`; `void ack(String queueMessageId)` — `QueuedSignup(queueMessageId, siteKey, channel, address, allComponents, componentIds, receivedAt)`. Reads sign-ups that the edge function stored while the API was down (§4.3) | v1 |

### 4.3 Static publishing pipeline (NFR-08a)

**Principle:** the public page reads only static files from the CDN. The main app and API are never on the read path.

| Step | What happens |
|------|--------------|
| 1. Trigger | Any committed change that affects published content (component state, published update, maintenance, page settings, branding, plan change) records an internal `SnapshotRequested(pageId)` through the Spring Modulith event registry, so it survives restarts. Drafts and pending updates never trigger. |
| 2. Coalesce | Requests for the same page within 2 s are merged; the newest committed data wins. Each snapshot gets the next `version`. |
| 3. Build | `SnapshotBuilder` reads only published data and renders files (below). Public ids only; no internal ids, names or severities. |
| 4. Upload | `StaticSiteStore.put` in order: detail files → history → `data/summary.json` → `index.html`, then `purge` the changed paths. Readers never see a summary pointing at a missing file. |
| 5. Confirm | On success: store `lastPublishedVersion`, publish `StatusPageSnapshotPublished`. On failure: retry with backoff (2 s → 5 min cap); after 3 failures publish `StatusPageSnapshotFailed` and show it in the admin UI. The previous snapshot stays live. |
| 6. Notify | Subscriber notifications for an update are sent **after** the snapshot containing it is confirmed, so email links resolve. *Design decision:* fallback send after 2 min if publishing still fails, so customers still hear about the incident. |

**Files per site** (CDN path `/{siteKey}/…`, served on the subdomain and on the custom domain):

| Path | Content | Cache-Control (*Design decision*) |
|------|---------|-----------------------------------|
| `assets/*` | Built `apps/status-page` bundle (hashed names); copied on each app release and on first publish | `max-age=31536000, immutable` |
| `index.html` | App shell + inline branding + a server-rendered `<noscript>` summary (overall status, components, active incidents) | `max-age=60, stale-if-error=604800` |
| `data/summary.json` | version, generatedAt, page name, branding, overall status, components (publicId, name, description, state, order), active public incidents (title, status, components, latest update), maintenance (active + upcoming) [v1] | `max-age=30, stale-while-revalidate=30, stale-if-error=604800` |
| `data/incidents/{publicIncidentId}.json` | Public incident with all published updates | same as summary |
| `data/history/index.json`, `data/history/{yyyy-mm}.json` | Months available; incidents and completed maintenance per month | `max-age=300` |
| `feed.atom`, `feed.rss` [v1] | Last 50 public updates and maintenance notices (FR-COM-04e) | `max-age=60` |

- *Design decision:* publish-to-visible target ≤ 60 s (p95). Rationale: requirements set no number; this keeps customer updates timely (G3).
- *Design decision:* status sites use a separate apex domain and DNS provider from the main app, so they do not share failure domains (NFR-01, NFR-08a).
- Full republish (all files) on app release, branding change, slug/domain change, or admin "Republish".

**Subscriber sign-up path.** Sign-up, confirm, unsubscribe and preference changes are the only calls from the public page to Firebreak; they go to the public endpoints (§7.2). Decision E6:
- **MVP:** if the API is unreachable, the page still renders fully, and the form shows "Subscriptions are temporarily unavailable. Please try again later."
- **v1:** sign-up goes to an edge function on the status host (CDN side, outside the main app). If the API does not answer, the edge function writes the sign-up to a durable queue and returns the same 202. When the API is back, a statuspage worker drains the queue through `SignupQueue` and handles each item exactly like a normal sign-up (rate limits, suppression check, double opt-in), so the confirmation email goes out then. Only sign-up is queued; confirm, unsubscribe and preference changes still need the API.

---

## 5. Events published (`com.firebreak.statuspage.api.events`)

All implement `DomainEvent`; incident-scoped ones implement `IncidentEvent`. Every state change also publishes an `AuditEvent` (subscriber addresses masked, e.g. `j***@example.com`). "Push" = relayed to web viewers by `firebreak-app` (NFR-03).

| Event | Fields | Type | Push |
|-------|--------|------|------|
| `ComponentStateChanged` | orgId, pageId, componentId, componentName, from, to, reason, `@Nullable incidentId`, actor, occurredAt | DomainEvent | yes |
| `PublicUpdatePublished` | orgId, incidentId, pageId, publicIncidentId, updateId, publicStatus, body, componentIds, authorId, `@Nullable approvedBy`, approvalBypassed (bool) [v1], audience = `EXTERNAL_PUBLIC`, firstUpdate (bool), actor, occurredAt | IncidentEvent | yes |
| `PublicUpdateSubmittedForApproval` [v1] | orgId, incidentId, updateId, approvalRef, authorId, actor, occurredAt | IncidentEvent | yes |
| `MaintenanceScheduled` [v1] | orgId, pageId, maintenanceId, title, componentIds, scheduledStart, scheduledEnd, actor, occurredAt | DomainEvent | no |
| `MaintenanceStateChanged` [v1] | orgId, pageId, maintenanceId, from, to, actor, occurredAt | DomainEvent | no |
| `StatusPageSnapshotPublished` | orgId, pageId, version, publishedAt | DomainEvent | yes (admin UI) |
| `StatusPageSnapshotFailed` | orgId, pageId, version, attempts, errorSummary, occurredAt | DomainEvent | yes (admin UI) |

FR-COM-08 is met by `timeline` recording `PublicUpdatePublished` (author, audience, time). `ComponentStateChanged` with a non-null `incidentId` should also be recorded by `timeline`. `actions` consumes `PublicUpdatePublished` to auto-complete "post external update" checklist items (actions may depend on statuspage, common §3.2). `PublicUpdatePublished` does not reset comms' internal update cadence and is not the "first stakeholder update" (decisions E1, E10); `reporting` measures the first public update (`firstUpdate = true`) as its own metric.

---

## 6. Events consumed

Names match the owning modules' specs (common §3.8).

| From | Event | Reaction |
|------|-------|----------|
| `incident` | `IncidentDeclared`, `IncidentSeverityChanged`, `AffectedServicesChanged`, `IncidentStateChanged` | No writes. UI re-fetches suggestions (incident page already receives these pushes). On `IncidentStateChanged` to Resolved with a non-resolved public incident: flag "post a resolved update" in the incident panel. |
| `catalog` | `ServiceArchived` | Remove the service from every `Component.serviceIds`; component itself stays. |
| `comms` [v1] | `ApprovalDecided(requestId, subjectType, subjectId, decision, decidedBy, comment?)` with `subjectType = "statuspage.public-update"` | `APPROVED` or `BYPASSED` (SEV1 IC bypass, E3) → move the matching `PublicUpdate` to PUBLISHED (after `isApproved(subject, content)` confirms the content hash; set `approvalBypassed` for `BYPASSED`); `REJECTED` → back to DRAFT with the comment. |
| `comms` [v1] | `ApprovalCancelled(requestId, subjectType, subjectId)` | Matching `PENDING_APPROVAL` update returns to DRAFT. |
| `admin` | `PlanChanged(orgId, oldPlan, newPlan, purchasedSeats)` | On downgrade to Free: stop publishing custom domain/branding (`SiteHosting.unbind` custom host), republish. Data kept for re-upgrade. |
| `admin` | `RetentionPolicyChanged` | Apply the org's incident-data retention to public incidents and history (NFR-11). Admin has no organisation-deletion event (admin §13 A5). |

---

## 7. REST API

### 7.1 Authenticated (`/api/v1`, session or API key, common §3.6)

| Method & path | Purpose | Min role |
|---------------|---------|----------|
| `GET /status-pages` | Org's page (at most one, A5) | Viewer |
| `POST /status-pages` | Create `{name, subdomainSlug}`; 409 if org already has one, on every plan (A5) | Admin |
| `PATCH /status-pages/{pageId}` | Name, slug, `severityStateMapping`, branding colours [v1] | Admin |
| `PUT /status-pages/{pageId}/logo` [v1] | Upload logo (PNG/SVG, ≤ 512 KB) | Admin |
| `PUT / GET / DELETE /status-pages/{pageId}/custom-domain` [v1] | Set hostname → DNS records; check status; remove. 403 `PLAN_REQUIRED` on Free | Admin |
| `GET /status-pages/{pageId}/publishing` | Last version, status, last error, public URL(s) | Viewer |
| `POST /status-pages/{pageId}/publishing/republish` | Force full republish | Admin |
| `GET / POST /status-pages/{pageId}/components` | List (with suggestions) / create | Viewer / Admin |
| `PATCH / DELETE /status-pages/{pageId}/components/{componentId}` | Edit name, description, services / delete | Admin |
| `PUT /status-pages/{pageId}/components/order` | Reorder | Admin |
| `PUT /status-pages/{pageId}/components/{componentId}/state` | `{state, reason?, incidentId?}` | Responder |
| `GET /status-pages/{pageId}/subscribers?channel=&state=&q=` | Paged list (`PENDING`, `CONFIRMED`, `EXPIRED`), counts per state plus the suppressed count | Admin |
| `DELETE /status-pages/{pageId}/subscribers/{subscriberId}` | Remove: row deleted, suppression entry added (E8) | Admin |
| `GET / POST /status-pages/{pageId}/maintenances` [v1] | List / schedule | Viewer / Responder |
| `PATCH /…/maintenances/{id}`, `POST /…/{id}/cancel`, `POST /…/{id}/complete`, `POST /…/{id}/updates` [v1] | Edit, cancel, end early, post note | Responder |
| `GET /incidents/{incidentId}/status-page` | Public incident, published updates, drafts, suggestions | Viewer + `canView` |
| `POST /incidents/{incidentId}/status-page/drafts` | `{publicStatus, templateId?}`; body pre-filled from comms external template | Responder + `canEdit` |
| `PATCH /incidents/{incidentId}/status-page/drafts/{updateId}` | Edit title (first update only), body, components, status | Responder + `canEdit` |
| `POST /incidents/{incidentId}/status-page/drafts/{updateId}/publish` | Body `{bypassReason?}` [v1]. 200 `PUBLISHED` or 202 `PENDING_APPROVAL`. With `bypassReason` on a draft or a `PENDING_APPROVAL` update: SEV1 IC bypass through comms (E3); 403 if not allowed | Responder + `canEdit` |
| `DELETE /incidents/{incidentId}/status-page/drafts/{updateId}` | Discard | Responder + `canEdit` |

`PATCH` or `DELETE` on a published update returns 409 (E7); corrections are new drafts.

### 7.2 Public, unauthenticated (`/api/v1/public/status-pages/{siteKey}`)

*Design decision:* there is no public read API on the main app; all content comes from the CDN, so there is one source of truth and no app dependency. CORS allows only the page's own hosts. All endpoints are rate-limited per IP and per address (limits in config).

| Method & path | Body / result |
|---------------|---------------|
| `POST /subscriptions` | `{channel: EMAIL, address, allComponents, componentIds[]}` → always `202` (no address enumeration) |
| `POST /subscriptions/confirm` | `{token}` → 200 or 410 `TOKEN_EXPIRED` |
| `POST /subscriptions/unsubscribe` | `{token}` or `?token=` with `List-Unsubscribe=One-Click` (RFC 8058) → 200, idempotent |
| `GET / PUT /subscriptions/me` | Header `X-Subscription-Token`; read/change component selection |
| `POST /subscriptions/sms/verify` [v1] | `{subscriberId, code}` |

Tokens travel in the URL fragment on the static page (`#token=…`) so they never reach CDN logs; the page sends them in the request body/header.

---

## 8. Frontend

### 8.1 Authoring UI — `frontend/apps/web/src/features/statuspage/`

| Route / component | Content |
|-------------------|---------|
| `/status-page` (overview) | Live page link, overall status, last publish version/time and failures (`StatusPageSnapshot*` pushes), "Republish", setup checklist if no page yet |
| `/status-page/components` | Ordered list, state selector per component (icon + text), suggested state with "Apply" and the incidents it is based on, service mapping (catalog picker), add/edit/delete/reorder |
| `/status-page/subscribers` | Counts by state/channel and suppressed count, search by address, remove |
| `/status-page/maintenance` [v1] | Calendar/list, schedule form (components, window, auto-state), cancel/end early |
| `/status-page/settings` | Name, slug, severity→state mapping; custom domain with DNS instructions and status [v1]; logo/colours with contrast check and preview [v1]; plan upsell on Free |
| `IncidentStatusPagePanel` (exported, rendered on the incident page) | Suggested component states with one-click apply; draft editor (status picker, template picker from comms, components, body, live preview as customers will see it); Publish / Submit for approval [v1]; for the IC on SEV1, "Publish now (bypass approval)" with a required reason [v1]; published updates list (read-only, each with "Post a correction"); "resolved, post a final update" prompt |

### 8.2 Public app — `frontend/apps/status-page/`

React static build (`base: './'`); hash routes so the CDN needs no rewrite rules.

| Route | Content |
|-------|---------|
| `#/` | Overall status banner, components with state, active incidents with latest update, active/upcoming maintenance [v1], "Subscribe" button, "Last updated" from `generatedAt` |
| `#/incidents/{publicIncidentId}` | Title, affected components, all updates newest first with status and time |
| `#/history[?month=yyyy-mm]` | Past incidents and maintenance by month |
| `#/subscribe` | Email (MVP), SMS/webhook [v1], all or selected components; links to RSS/Atom [v1] |
| `#/confirm`, `#/unsubscribe`, `#/manage` | Read token from fragment, call public API, show result |

Behaviour: fetch `data/summary.json` on load and every 60 s; on fetch failure keep showing the last good data with "Could not refresh — information may be out of date". Times shown in viewer's local time with UTC available. Without JavaScript, `index.html` `<noscript>` content still shows current status.

### 8.3 Accessibility (NFR-10, WCAG 2.1 AA)

- State is never shown by colour alone: icon + text label for every component and incident status.
- Brand colours are rejected at save if contrast < 4.5:1 (text) / 3:1 (UI elements); default theme meets AA in light and dark.
- Landmarks, skip link, one `h1`, logical heading order, `lang` attribute, visible focus, full keyboard use.
- Auto-refresh announces changes via a polite `aria-live` region only when overall status changes; respects `prefers-reduced-motion`.
- Forms: labelled fields, errors linked with `aria-describedby`, no CAPTCHA-only gates.
- Responsive to 320 px width and 200% zoom (NFR-09).
- Emails: plain-text alternative, semantic HTML, sufficient contrast.

---

## 9. Dependencies (common §3.2)

| Module | Why |
|--------|-----|
| `common` | Ids, `DomainEvent`/`IncidentEvent`, `Actor`, `AuditEvent`, `RequestContext`, exceptions |
| `admin` | Org RBAC, plan/entitlements (`Entitlements`: custom domain, branding, `maxStatusPages` = 1 on every plan, A5), `PlanChanged`, `RetentionPolicyChanged` |
| `catalog` | Service lookup for component ↔ service mapping (owned here); `ServiceArchived` |
| `incident` | Incident title/state/severity rank/affected services for suggestions (`IncidentQueryService.list` filtered by service and active state); `IncidentAccess.canView/canEdit` |
| `comms` | External-customer templates (`TemplateService`, FR-COM-03), approval workflow (`ApprovalService`) and `ApprovalDecided`/`ApprovalCancelled` (FR-COM-05) |

No dependency on `integrations`; it implements the SPIs in §4.2.

---

## 10. Non-functional requirements

| NFR | How it applies |
|-----|----------------|
| NFR-08a | Read path = CDN + object store only (§4.3). Stale-if-error caching keeps the last snapshot served for 7 days if the origin store fails. External synthetic probe of each status host, independent of Firebreak's own paging (NFR-12). |
| NFR-01 | Separate apex domain and DNS provider for status sites; authoring side follows the main app's 99.95%. |
| NFR-03 | Authoring events pushed to viewers < 2 s; public page target ≤ 60 s from publish (design decision). |
| NFR-05 | 500+ concurrent viewers of the public page served by CDN with no app load. Subscriber fan-out is async and batched. |
| NFR-06 | Tokens random 256-bit, stored hashed; webhook payloads signed [v1]; TLS on all hosts including custom domains; OWASP input checks on Markdown (sanitised at build time). |
| NFR-07 | `AuditEvent` for every change; addresses masked. |
| NFR-08 / FR-DEC-07 | Nothing reaches the public page without an explicit publish by a user with `canEdit`; suggestions hide incidents the viewer cannot see. |
| NFR-10 | §8.3. |
| NFR-11 | Public incidents and history kept indefinitely by default; follow org retention policy. Subscriber data (E8): `EXPIRED` rows deleted after 30 days; unsubscribed addresses kept only as hashed suppression entries. |

---

## 11. Phasing (§9, D3, D8)

| Phase | Scope |
|-------|-------|
| **MVP** | One page per org on Firebreak subdomain; components mapped to services; manual state + suggestion; public incidents and updates from the incident with comms templates; history; email subscribers (double opt-in, one-click unsubscribe, all/selected components); static publishing pipeline; timeline events; WCAG 2.1 AA |
| **v1** | Still one page per org (A5); custom domain + branding (paid); scheduled maintenance; RSS/Atom, webhook and SMS subscribers (SMS country allow-list, E9); external approval step via comms (paid) with SEV1 IC bypass (E3); edge sign-up with durable queue when the API is down (E6) |
| **Later** | Nothing specific in requirements. AI-drafted updates (FR-COM-09) would plug into the draft editor via comms. |

---

## 12. Acceptance criteria

1. An Admin on the Free plan can create one page on a Firebreak subdomain; a second create returns 409 (also on Paid, A5); custom domain and logo calls return 403 `PLAN_REQUIRED`.
2. A component linked to a service affected by an open rank-1 incident shows suggested `MAJOR_OUTAGE`; its actual state does not change until a user applies it.
3. With two open incidents (rank 1 and rank 3) on the same component, the suggestion is `MAJOR_OUTAGE`; once both are Mitigated it is `OPERATIONAL`.
4. A user without access to a restricted incident does not see that incident in any suggestion.
5. Creating a draft with an external template pre-fills the body from comms; drafts never appear in any CDN file.
6. Publishing the first update creates exactly one public incident; `PublicUpdatePublished` is emitted with author and audience `EXTERNAL_PUBLIC`, and the timeline shows it (FR-COM-08).
7. After publish, `data/summary.json` and `data/incidents/{id}.json` on the CDN contain the update within 60 s (p95), and contain no internal title, `IncidentId`, severity or responder name.
8. With the Firebreak app and API stopped, the public page still loads and shows the last published state, incidents and history.
9. If an upload fails, the previous snapshot remains live, retries happen, and after 3 failures the admin UI shows the error.
10. Sign-up sends one confirmation email; no notification is sent until the link is used; the link expires after 7 days (410).
11. Signing up an already-confirmed address returns the same 202 and sends nothing.
12. A subscriber for components A only receives emails for incidents affecting A; an all-components subscriber receives all.
13. Every notification email has `List-Unsubscribe` + `List-Unsubscribe-Post`; one POST unsubscribes; repeating it is harmless.
14. MVP: with the API down, the subscribe form shows the "temporarily unavailable" message and the rest of the page works.
15. [v1] With approval enabled on a Paid plan, publish returns 202; nothing is public until comms approves; a rejection returns the draft with the comment.
16. [v1] A maintenance with auto-state sets its components to `UNDER_MAINTENANCE` at start and back to `OPERATIONAL` at end, unless changed manually meanwhile.
17. [v1] `feed.atom`/`feed.rss` validate and list the latest updates; webhook subscribers receive signed JSON; SMS subscribers confirm by code.
18. [v1] On downgrade to Free, the custom domain stops serving and branding is removed at the next publish; the subdomain keeps working.
19. Automated axe checks report no WCAG 2.1 AA violations on every public route and on the authoring panel; every status is readable without colour.
20. Every write produces an `AuditEvent`; subscriber addresses are masked in it.
21. A hard bounce or complaint reported through `SubscriberDeliveryFeedback` unsubscribes the address (row deleted, `SuppressionEntry` with that reason added), and no further email is sent; repeating the same feedback changes nothing.
22. Three soft bounces in a row unsubscribe the address; a successful delivery in between resets the count.
23. `PATCH` or `DELETE` on a published update returns 409; "Post a correction" creates a new draft, and publishing it adds a second update while the first stays unchanged on the CDN (E7).
24. After an unsubscribe, the database holds no plain-text copy of the address, only its hashed suppression entry; an `EXPIRED` row is deleted 30 days after its token expired (E8).
25. [v1] On a SEV1 incident with approval on, the IC publishing with a bypass reason gets 200 `PUBLISHED`, `PublicUpdatePublished.approvalBypassed = true`, and comms records the bypass; a non-IC or a SEV2 incident gets 403 and the update stays unpublished (E3).
26. [v1] With the API down, a sign-up through the edge function returns 202 and is queued; after the API is back, the confirmation email is sent and the normal double opt-in applies (E6).
27. [v1] An SMS sign-up for a number outside the country allow-list returns 400 `SMS_COUNTRY_NOT_SUPPORTED` (E9).

---

## 13. Open questions and assumptions

| # | Item | Type |
|---|------|------|
| 1 | Resolved (decision A5): one status page per org on every plan, in MVP and v1. | Resolved |
| 2 | Resolved (decision E6): not in MVP; in v1 an edge function writes sign-ups to a durable queue, drained via `SignupQueue` (§4.3). | Resolved |
| 3 | Resolved (decision E7): published updates are immutable; correct with a new update (§3.3). | Resolved |
| 4 | Resolved (decision E3): SEV1 IC bypass with reason, run and audited by comms, approvers notified (§3.3). | Resolved |
| 5 | Resolved: `integrations` reports bounces and complaints through `SubscriberDeliveryFeedback` (§4); hard bounce / complaint / 3 soft bounces → `UNSUBSCRIBED` (§3.4). | Resolved |
| 6 | Resolved (decision E8): `EXPIRED` deleted after 30 days; `UNSUBSCRIBED` kept only as a hashed suppression entry (§3.4). | Resolved |
| 7 | Resolved (decision E9): v1 starts with a country allow-list; extra per-country rules are set with the chosen SMS vendor in v1 (§3.4). | Resolved |
| 8 | Resolved: `statuspage` owns the component ↔ service mapping (`Component.serviceIds`, §8 "linked services", common §3.1); `catalog` stores none. | Decision |
| 9 | `incident.api` exposes severity **rank**, affected services, open incidents by service (`IncidentQueryService.list`), `IncidentAccess`; event names in §6 match the incident spec. | Assumption (incident) |
| 10 | Resolved: `comms.api.ApprovalService` offers `isApprovalRequired`, `requestApproval(subject)`, `isApproved(subject, content)`; decisions arrive as `ApprovalDecided` / `ApprovalCancelled`. `PublicUpdate.approvalRef` holds the comms `ApprovalRequestId`. | Decision (comms) |
| 11 | `admin.api` exposes plan entitlements and publishes `PlanChanged`, `RetentionPolicyChanged` (no organisation-deletion event). | Assumption (admin) |
| 12 | `timeline` records `PublicUpdatePublished`, `PublicUpdateSubmittedForApproval` and `ComponentStateChanged` when `incidentId` is set. `actions` auto-completes external-update checklist items from `PublicUpdatePublished`. | Assumption (timeline, actions) |
| 13 | `integrations`/app infra implement `StaticSiteStore`, `SiteHosting`, `StatusEmailSender` (and v1 `StatusSmsSender`/`StatusWebhookSender`), and deploy the `apps/status-page` build to the CDN on each release. In v1 they also provide the sign-up edge function, the durable queue and `SignupQueue` (E6). | Assumption (integrations/app) |
| 14 | The incident page (`features/incident`) renders `IncidentStatusPagePanel` from `features/statuspage`; frontend cross-feature import rules are not yet defined. | Assumption (frontend) |
