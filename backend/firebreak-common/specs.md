# firebreak-common — Module Spec

**Module:** `firebreak-common` (`com.firebreak.common`)
**Type:** Shared kernel (Spring Modulith `OPEN` module)
**Source:** `requirement.md` v0.3, `README.md`
**Status:** Draft

This spec has two jobs:

1. Define what goes in the shared kernel (and what does not).
2. Hold the **cross-module contracts** every other module spec follows: entity ownership, the allowed dependency graph, event conventions and the spec template. Each module's `specs.md` refers back here instead of repeating these rules.

---

## 1. Purpose and scope

`firebreak-common` holds the small set of types that every product area needs to talk about the same things. It has no Spring beans with behaviour, no persistence and no REST endpoints.

**In scope**

- Typed identifiers shared across areas.
- The `DomainEvent` contract and the event envelope fields.
- The generic audit event used by every module to feed the audit log (NFR-07).
- Common error types and the REST error shape.
- Tenant and actor context (who is acting, in which organisation).
- Clock abstraction for testable timestamps.

**Out of scope**

- Anything specific to one product area (incident states, severities, roles, templates, …). Those live in the owning module's `api` package.
- Persistence base classes, HTTP clients, integration code.

---

## 2. Shared types

| Type | Kind | Notes |
|------|------|-------|
| `OrgId`, `UserId`, `TeamId`, `ServiceId`, `IncidentId` | `record` wrapping a `UUID` | The only ids shared through common, because nearly every module references them. All other ids (e.g. `ActionId`, `HypothesisId`) live in the owning module's `api`. |
| `DomainEvent` | interface | Exists today with `occurredAt()`. Extended with `eventId()` (a `UUID`, unique per event, so consumers such as timeline and reporting can de-duplicate and be idempotent) and `orgId()` (every event is tenant-scoped). |
| `IncidentEvent` | interface extends `DomainEvent` | Adds `incidentId()`, `actor()` and `default boolean timelineVisible() { return true; }`. Every event about a specific incident implements it, so `firebreak-timeline` can record it generically. An event overrides `timelineVisible()` to return `false` when it is incident-scoped but must not appear on the timeline, e.g. PIR editing events (decision G2). |
| `Actor` | sealed interface | `UserActor(UserId)`, `SystemActor(String component)`, `IntegrationActor(String source)` — e.g. an alert webhook or a Slack command. Needed by FR-DOC-01 ("timestamp and actor"). |
| `AuditEvent` | record implementing `DomainEvent` | `orgId, actor, entityType, entityId, action (CREATED/UPDATED/DELETED), before (JSON), after (JSON), occurredAt`. Every module publishes one for each change to its own data. `firebreak-admin` stores them (NFR-07). |
| `RequestContext` | interface | Current `OrgId` and `Actor`, resolved from the authenticated request. The interface lives here; it is implemented in `firebreak-app` using `admin.api` (decision K2). Modules only read it. |
| `FirebreakException` hierarchy | classes | `NotFoundException`, `ForbiddenException`, `ConflictException`, `ValidationException`. Mapped to HTTP by `firebreak-app`. |
| `ApiError` | record | REST error body: `code`, `message`, `details[]`, `traceId`. |
| `Clock` usage | convention | Modules inject `java.time.Clock`; never call `Instant.now()` directly. |

**Rule:** a type is added to common only if at least three modules need it and it has no product-area behaviour. Otherwise it belongs in a module's `api`.

---

## 3. Cross-module contracts (all module specs follow these)

### 3.1 Entity ownership

Each entity from `requirement.md` §8 has exactly one owning module. Only the owner writes it; others read it through the owner's `api` or keep their own read model built from the owner's events.

| Entity / concept | Owner |
|------------------|-------|
| Organisation, User, Team (membership), org roles (RBAC), Seat, API keys, SSO/SCIM, audit log store | `admin` |
| Service, service dependencies, runbook links, service→team ownership, service→on-call-tool reference | `catalog` |
| Incident (id, title, type, severity, state, visibility/members, affected services, key lifecycle timestamps), severity definitions, incident types, Alert, triage items, duplicate detection | `incident` |
| Incident role definitions, IncidentRoleAssignment, handovers, participants, pages and acknowledgements, on-call lookup (via SPI) | `people` |
| Current-state summary, impact summary, affected customers/regions, evidence, hypotheses, recent changes, similar past incidents, linked-alert display | `context` |
| Internal StatusUpdate, comms templates, update cadences and reminders, approval workflow, stakeholder Subscription | `comms` |
| StatusPage, Component (incl. linked services — the component ↔ service mapping), component state, public incident updates, StatusPageSubscriber, scheduled maintenance | `statuspage` |
| Action (live and follow-up), checklists and checklist templates, runbook-step actions, external tracker link | `actions` |
| TimelineEvent, pinned messages, manual/back-dated entries, the consolidated key-timestamps view and TTA/TTM/TTR | `timeline` |
| PostIncidentReview, PIR templates, contributing factors, review workflow, exports, incident archive search | `pir` |
| Reporting read models and dashboards | `reporting` |
| Connector configs and credentials, Slack, on-call tools, Jira, video, alert-source webhooks, CI/CD and flag sources, docs exports, email/SMS/voice/push delivery, outbound webhooks | `integrations` |

**Key timestamps (FR-DOC-04):** `incident` records the raw lifecycle facts on the Incident (detected, declared, mitigated, resolved, reopened) as part of its state machine. `people` records the first acknowledgement through its page events. `timeline` is the single owner of the consolidated key-timestamps view and the TTA/TTM/TTR values computed from it, and publishes `KeyTimestampsUpdated`. `pir` and `reporting` read metrics from `timeline`, not from `incident`.

Org-level configuration (FR-ADM-01) is stored by the module that uses it (severities in `incident`, roles in `people`, checklists in `actions`, templates and cadences in `comms`). The Admin UI is a front end over those modules' `api`; `admin` does not own them.

### 3.2 Allowed module dependencies

To keep Maven free of cycles, a module may add a Maven dependency **only** on modules listed for it below, and only use their `api` packages. Anything else is reached through events published by a module that is allowed to depend on you, or through an SPI.

| Module | May depend on |
|--------|---------------|
| `common` | — |
| `admin` | common |
| `catalog` | common, admin |
| `incident` | common, admin, catalog |
| `context` | common, admin, catalog, incident |
| `people` | common, admin, catalog, incident, context |
| `comms` | common, admin, catalog, incident, context, people |
| `statuspage` | common, admin, catalog, incident, comms |
| `actions` | common, admin, catalog, incident, people, context, comms, statuspage |
| `timeline` | common, admin, incident, people, context, comms, statuspage, actions |
| `pir` | common, admin, catalog, incident, people, context, actions, timeline |
| `reporting` | every module except integrations and app |
| `integrations` | every module except app |
| `app` | every module |

If a module needs something not on its list, its spec records it under **Open questions** rather than adding the dependency.

### 3.3 Events

- Events a module publishes are Java `record`s in `com.firebreak.<area>.api.events`, named in past tense: `IncidentDeclared`, `RoleAssigned`, `StatusUpdatePublished`.
- Every event implements `DomainEvent`; events about one incident implement `IncidentEvent` (so `timeline` records them, FR-DOC-01).
- `timeline` records an `IncidentEvent` only when `timelineVisible()` is true (the default). Events that are about an incident but are not incident history override it to return `false`: PIR editing events (`PirSectionEdited`, `PirCommentAdded`, `PirStatusChanged`, `ContributingFactorsChanged`, decision G2) and update reminders (`UpdateReminderSent`, decision E5). `timeline` keeps no ignore list of its own.
- **Agreed exception (decision K3):** `SeatlessParticipationRecorded` (admin) carries an `incidentId` but is **not** an `IncidentEvent`. It is a billing fact, not incident history, so it never reaches the timeline.
- Events are published in-process with Spring's `ApplicationEventPublisher` and consumed with Spring Modulith `@ApplicationModuleListener` (transactional, async after commit). When persistence arrives, the Spring Modulith event publication registry makes delivery reliable.
- Events carry ids and the changed values, not whole aggregates.
- Every state change also publishes an `AuditEvent` (common) with before/after values.

### 3.4 Integrations via SPI (dependency inversion)

Feature modules never depend on `integrations`. When a feature needs an external system, it declares an interface in `com.firebreak.<area>.api.spi` (e.g. `people.api.spi.OnCallProvider`, `context.api.spi.ChangeSource`, `actions.api.spi.IssueTracker`) and `integrations` implements it. Inbound data (alert webhooks, Slack slash commands) is received by `integrations`, normalised, and handed to the owning module's `api` service.

### 3.5 Access control

- Org RBAC (Admin / Responder / Viewer) comes from `admin.api`.
- Restricted-incident membership comes from `incident.api` (`IncidentAccess.canView/canEdit`). Every module that returns incident data checks it at the API level (FR-DEC-07, NFR-08).
- Billing never blocks a response: someone paged into an incident can act in it without a seat (FR-ADM-06).

### 3.6 REST conventions

- Base path `/api/v1`. Incident-scoped resources nest under `/api/v1/incidents/{incidentId}/…`.
- JSON, camelCase, ISO-8601 UTC timestamps, errors as `ApiError`.
- The public API (§6 "REST API for all core objects") is the same API the web app uses, authenticated by session or API key.
- Real-time push to viewers (NFR-03) is provided by `firebreak-app` (WebSocket/SSE) relaying selected events; modules mark which of their events are pushed to clients.

### 3.7 Spec template

Every module `specs.md` uses these sections:

1. Purpose and scope (in / out)
2. Requirements covered (ID, summary, priority, phase)
3. Domain model (entities, attributes, invariants, state machines)
4. Module API (Java `api` services, SPIs it declares)
5. Events published
6. Events consumed
7. REST API
8. Frontend (`frontend/apps/web/src/features/<area>/`, and `apps/status-page/` where relevant)
9. Dependencies (from §3.2, and why each is needed)
10. Non-functional requirements that apply
11. Phasing (MVP / v1 / later)
12. Acceptance criteria
13. Open questions and assumptions

### 3.8 Event catalog

Built from the reconciled module specs. The owner's "Events published" section is the source of truth for names and fields; consumers use these names exactly. IE = implements `IncidentEvent` (recorded by `timeline`'s generic listener when `timelineVisible()` is true, §3.3; events without a timeline mapper become `OTHER` entries, timeline §6.2). Every module also publishes `AuditEvent` (common, consumed by `admin`). `app` relays events each owner marks as pushed (§3.6). There is **no** organisation-deletion event and **no** incident-deletion event: data removal follows the retention policy (`RetentionPolicyChanged`).

| Event | Owner | IncidentEvent? | Main consumers |
|-------|-------|:--------------:|----------------|
| `OrganisationCreated` | admin | no | incident (seed severities, types); modules seed own defaults |
| `OrganisationSettingsChanged` | admin | no | pir (working days), comms |
| `PlanChanged` | admin | no | statuspage, comms, reporting |
| `UserCreated` / `UserUpdated` | admin | no | people, comms, pir (name cache), reporting (`UserCreated`) |
| `UserDeactivated` / `UserReactivated` | admin | no | people, comms, actions, pir, integrations |
| `UserAnonymised` | admin | no | people, comms, pir, reporting, integrations — drop cached names and contact details (decision B4) |
| `OrgRoleChanged` | admin | no | people, reporting, app push |
| `TeamCreated` / `TeamUpdated` | admin | no | catalog, people |
| `TeamArchived` | admin | no | catalog (`ownerMissing`) |
| `TeamMembershipChanged` | admin | no | people, comms |
| `SeatThresholdReached`, `SeatlessParticipationRecorded` | admin | no (agreed exception, decision K3) | admin UI; reporting (`SeatlessParticipationRecorded`) |
| `ApiKeyCreated` / `ApiKeyRevoked`, `SsoSettingsChanged` | admin | no | audit only |
| `RetentionPolicyChanged` | admin | no | every module holding incident data (context, statuspage, pir, reporting, …) |
| `ServiceCreated` / `ServiceUpdated` | catalog | no | incident, people, reporting |
| `ServiceArchived` / `ServiceRestored` | catalog | no | incident, comms (subscriptions), statuspage (component links) |
| `ServiceDependenciesChanged` | catalog | no | context |
| `RunbookLinksChanged` | catalog | no | actions |
| `ServiceCatalogImported` | catalog | no | admin (audit view) |
| `IncidentDeclared` | incident | yes | people, context, comms, actions, statuspage, timeline, pir, reporting, integrations |
| `TriageItemCreated` / `TriageItemDeclined` | incident | yes | timeline, web triage inbox, context (`TriageItemDeclined`) |
| `IncidentStateChanged` (incl. resolve, re-open, close) | incident | yes | comms, statuspage, people, context, actions, timeline, pir, reporting, integrations |
| `IncidentSeverityChanged` | incident | yes | comms, statuspage, actions, timeline, pir, reporting, integrations |
| `IncidentDetailsUpdated` (title, type) | incident | yes | integrations, actions (type checklists), pir, timeline |
| `AffectedServicesChanged` | incident | yes | context, statuspage, pir, reporting, timeline, web (people paging suggestion) |
| `IncidentVisibilityChanged` | incident | yes | integrations, comms, pir, reporting, timeline |
| `IncidentMemberAdded` / `IncidentMemberRemoved` | incident | yes | integrations (private channel), timeline |
| `AlertsLinked`, `AlertStateChanged` | incident | yes | context, timeline |
| `KeyTimestampsCorrected` | incident | yes | timeline (recompute TTx) |
| `SeverityDefinitionsChanged`, `IncidentTypesChanged` | incident | no | comms, actions, people (`IncidentTypesChanged`) |
| `RoleAssigned` | people | yes | timeline, actions, integrations, reporting (declared → IC) |
| `RoleHandedOver` | people | yes | timeline, actions, integrations |
| `RoleUnassigned` | people | yes | timeline, actions |
| `ParticipantJoined` / `ParticipantLeft` | people | yes | timeline, reporting, integrations (`ParticipantJoined`) |
| `PageTriggered` | people | yes | timeline, reporting |
| `PageDispatched` | people | yes | timeline, reporting, integrations (channel invite) |
| `PageAcknowledged` | people | yes | timeline (first ack → TTA), reporting |
| `PageUnacknowledged`, `PageFailed`, `PageCancelled` | people | yes | timeline |
| `ShiftHandoverCompleted` | people | yes | timeline |
| `ResponderFatigueThresholdReached` | people | yes | app push (IC only; not on timeline) |
| `ImpactSummaryUpdated` | context | yes | timeline, integrations, pir (archive text) |
| `CurrentStateUpdated` | context | yes | integrations (Slack pin), timeline |
| `EvidenceAttached` / `EvidenceRedacted` | context | yes | timeline |
| `HypothesisRecorded` / `HypothesisStatusChanged` | context | yes | timeline |
| `RecentChangesRefreshed`, `CatchUpSummaryGenerated` (Later) | context | yes | app push only |
| `StatusUpdatePublished` | comms | yes | timeline, actions, reporting, integrations (webhooks) |
| `StatusUpdateDeliveryFailed` | comms | yes | app push |
| `UpdateReminderSent` | comms | yes (`timelineVisible()` false, decision E5) | app push only; not on the timeline |
| `UpdateOverdue` | comms | yes | timeline, reporting |
| `UpdateCadenceChanged` | comms | yes | app push (context panel), integrations (Slack pin), reporting |
| `ApprovalRequested` | comms | yes | timeline, app push |
| `ApprovalDecided` / `ApprovalCancelled` | comms | yes | statuspage, timeline (`ApprovalDecided`; its `decision` can be APPROVED, REJECTED or BYPASSED — SEV1 IC bypass with a reason, decision E3) |
| `ComponentStateChanged` | statuspage | no (nullable `incidentId`) | timeline (when `incidentId` set), app push |
| `PublicUpdatePublished` | statuspage | yes | timeline, actions (checklist auto-complete); carries `approvalBypassed` (decision E3) |
| `PublicUpdateSubmittedForApproval` | statuspage | yes | timeline |
| `MaintenanceScheduled`, `MaintenanceStateChanged` | statuspage | no | — (UI) |
| `StatusPageSnapshotPublished` / `StatusPageSnapshotFailed` | statuspage | no | app push (admin UI) |
| `ActionCreated`, `ActionStatusChanged` | actions | yes | timeline, reporting, integrations (webhooks) |
| `ActionUpdated`, `ActionConvertedToFollowUp` | actions | yes | reporting, timeline |
| `ActionLinked` / `ActionUnlinked`, `ActionTrackerLinked` / `ActionTrackerUnlinked`, `ActionSyncConflictResolved`, `ActionSyncFailed`, `FollowUpReminderSent` | actions | yes | timeline, app push |
| `ChecklistCreated`, `ChecklistItemCompleted`, `ChecklistItemReopened` / `ChecklistItemSkipped` | actions | yes | timeline, app push |
| `TimelineEntryAdded` / `Edited` / `Annotated` / `Retracted` | timeline | yes | app relay (timeline ignores its own events) |
| `KeyTimestampsUpdated` | timeline | yes | pir, reporting, app relay |
| `PirCreated` | pir | yes | timeline, reporting |
| `PirPublished` | pir | yes | timeline, reporting |
| `PirOwnerChanged`, `PirSubmittedForReview`, `PirReviewRecorded`, `PirAmended` | pir | yes | timeline |
| `PirSectionEdited`, `PirCommentAdded`, `PirStatusChanged`, `ContributingFactorsChanged` | pir | yes (`timelineVisible()` false, decision G2) | app push only; not on the timeline |
| `PirDueSoon`, `PirOverdue`, `PirExported` | pir | yes | — (reminder / export record) |
| `ConnectionCreated`, `ConnectionStatusChanged`, `ConnectionDisconnected`, `OutboundWebhookDisabled` | integrations | no | app push |
| `IncidentResourceStatusChanged` | integrations | yes | app push, timeline |

### 3.9 SPI catalog

Every SPI declared under `com.firebreak.<area>.api.spi` (§3.4). Names and signatures are the declaring module's; implementers adapt.

| SPI | Declared by | Implemented by | Phase |
|-----|-------------|----------------|-------|
| `OnCallProvider` | people | integrations | MVP |
| `DirectPageChannel` | people | integrations | MVP |
| `StakeholderChannelPublisher` | comms | integrations | MVP |
| `NotificationSender` | comms | integrations | MVP |
| `UpdateDraftAssistant` | comms | integrations | Later |
| `ChangeSource` | context | integrations | v1 |
| `PastIncidentSource` | context | pir | v1 |
| `TimelineDigestSource` | context | timeline | Later |
| `ChannelHistorySource` | context | integrations | Later |
| `SummaryGenerator` | context | integrations | Later |
| `StaticSiteStore` | statuspage | integrations (or app infrastructure) | MVP |
| `SiteHosting` | statuspage | integrations (or app infrastructure) | MVP (subdomain) / v1 (custom domain) |
| `StatusEmailSender` | statuspage | integrations | MVP |
| `StatusSmsSender` | statuspage | integrations | v1 |
| `StatusWebhookSender` | statuspage | integrations | v1 |
| `SignupQueue` (durable queue for status-page sign-ups while the API is down; decision E6) | statuspage | integrations (or app infrastructure) | v1 |
| `IssueTracker` | actions | integrations | MVP (Jira) / v1 (Linear, GitHub) |
| `ActionNotifier` | actions | integrations | v1 |
| `PirDocExporter` | pir | integrations | v1 |
| `PirReminderSender` | pir | integrations | v1 |
| `PirNarrativeDrafter` | pir | integrations | Later |
| `AdminNotifier` | admin | integrations | v1 |
| `AuditVisibilityFilter` | admin | incident | MVP |
| `AuthEmailSender` (invites, password reset, one-time sign-in links; decisions B1, A7) | admin | integrations | MVP |
| `BillingProvider` (checkout, seat quantity, plan change; decision A1) | admin | integrations | MVP |
| `OnCallReferenceValidator` (checks on-call references when a service is saved; decision D3) | catalog | integrations | v1 |

Inbound billing-provider webhooks are received by `integrations` and handed to `admin.api.SubscriptionSync` (§3.4).

`incident`, `timeline`, `reporting` and `integrations` declare no SPIs. Every implementer depends on the declarer, as §3.2 requires.

---

## 4. Requirements covered

Common covers no feature requirement directly. It supports:

| ID | How |
|----|-----|
| FR-DOC-01 | `IncidentEvent` + `Actor` let timeline record every event with timestamp and actor. |
| NFR-07 | `AuditEvent` gives one shape for the immutable audit log. |
| NFR-08 | `RequestContext` carries tenant and actor for API-level access checks. |

## 5. Events published / consumed

None. Common defines event contracts; it does not publish or listen.

## 6. REST API / Frontend

None. The TypeScript mirror of the shared ids, `ApiError` and event envelope lives in `frontend/packages/shared` (`@firebreak/shared`).

## 7. Dependencies

Java standard library and `spring-modulith` annotations only. No other Firebreak module.

## 8. Acceptance criteria

- No class in common references a product-area concept (incident state, severity, role, …).
- `ModuleStructureTest` passes with common as an `OPEN` module.
- All shared ids reject `null` and serialise to/from a plain UUID string in JSON.
- Every module's events implement `DomainEvent`, and every incident-scoped event implements `IncidentEvent` (checked by an ArchUnit rule to be added to `ModuleStructureTest`). The rule allows one listed exception: `SeatlessParticipationRecorded` (decision K3).
- `IncidentEvent.timelineVisible()` returns `true` unless an event overrides it; the PIR editing events and `UpdateReminderSent` return `false` (decisions G2, E5).
- `RequestContext` has no implementation in common or `admin`; its only implementation is in `app` (decision K2).

## 9. Open questions and assumptions

- **Assumption:** in-process events are enough while Firebreak is one deployable. If modules are later split into services, the same event records become message schemas.
- Resolved (decision K2): `RequestContext` interface in common, implementation in `app` using `admin.api`.
- Resolved (decision K3): `SeatlessParticipationRecorded` is not an `IncidentEvent` (§3.3 exception).
