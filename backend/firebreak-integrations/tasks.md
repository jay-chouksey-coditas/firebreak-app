# firebreak-integrations — Tasks

Purpose: connectors (Slack, alert sources, on-call, paging, email, video, Jira, billing, CDN), inbound `/hooks/v1`, outbound webhooks, credential vault and health, plus the admin UI. MVP scope only.

Sources: `requirement.md` (§6, NFR-01/02/04/05/06/07/08/08a/11/12), `specs.md` (§2, §11), `plan.md` (22 tasks), `test.md` (IDs `TC-INT-<AREA>-NNN`; below abbreviated to `<AREA>-nnn`, e.g. `CON-001..048` = `TC-INT-CON-001..048`).

Phase tags: MVP = in this plan. v1/later items are excluded (see Out of scope).

## Status snapshot

Exists (scaffold plan, done):
- `pom.xml` (parent `firebreak-parent`; deps `firebreak-common`, `spring-modulith-api` only).
- Packages `com.firebreak.integrations`, `.api` (`@NamedInterface("api")`), `.internal`, each only `package-info.java`.
- Module listed in `backend/pom.xml`, dependency of `firebreak-app`; `ModuleStructureTest` (app) checks boundaries/cycles.
- Frontend placeholder `features/integrations/IntegrationsPage.tsx` + `index.ts`.

Missing: every class, test, migration, REST controller; web/JPA/Flyway/test deps; no `src/test`.

## Prerequisites / cross-module dependencies

Needed first (currently absent in repo):
- `firebreak-common`: only `DomainEvent` exists. Missing `IncidentEvent`, `Actor`/`SystemActor`, `AuditEvent`, `ApiError`, exceptions, typed ids, `RequestContext`. Task T01 shims them in `internal.core.shim` (replace when common publishes).
- Owner `api` packages (incident, people, catalog, admin, timeline, comms, statuspage, ...) are empty. T01 defines consumer-side `internal.ports` interfaces (TriageIngestPort, IncidentLinkPort, PagingPort, DirectoryPort, PagedParticipationPort, SubscriptionSyncPort, ServiceRulesPort, CallerContext, AuditPublisher, ...) swapped later for real APIs; Maven deps on owners are added then.
- No datasource in `firebreak-app`; this module adds JPA/Flyway itself (location `db/migration/integrations`). Owner for app datasource config unassigned (open item).

Provides to others:
- SPI beans: `OnCallProvider` (PagerDuty/Opsgenie/Grafana OnCall), `DirectPageChannel` (push/SMS/voice/Slack), `IssueTracker` (Jira), `StakeholderChannelPublisher` + `NotificationSender` (consumed by comms), `StatusEmailSender`, `AuthEmailSender`, `BillingProvider`, `StaticSiteStore`, `SiteHosting`.
- Public `api`: `IntegrationHealthQuery` and events `ConnectionCreated`, `ConnectionStatusChanged`, `ConnectionDisconnected`, `IncidentResourceStatusChanged`, `OutboundWebhookDisabled`.
- Frontend exports: `IntegrationHealthBanner`, `IncidentIntegrationsPanel`, `RemoteObjectPicker`, `PushOptIn`.

## Tasks

- [ ] **INT-T01 Build setup, test harness, owner ports and shims** [MVP]
  - Requirements: ARC-001/002/003/004/007 (spec §4.2, §4.3, §9); NFR-12 (module boundaries)
  - Depends on: firebreak-common (`DomainEvent`)
  - Deliverables: pom deps (web, JPA, validation, Flyway, Postgres, WireMock, Testcontainers, ArchUnit); `internal/ports/*`, `internal/core/shim/*`; `IntegrationsArchitectureTest`, `IntegrationTestApplication`, `PostgresContainerSupport`
  - Tests: ARC-001..007 (architecture rules)
  - Done when: `backend\mvnw.cmd -pl firebreak-integrations verify` and `backend\mvnw.cmd verify` pass (app health test still UP)

- [ ] **INT-T02 Connection, credential vault and envelope encryption** [MVP]
  - Requirements: NFR-06, NFR-08 (data/secrets), FR-ADM-05
  - Depends on: T01
  - Deliverables: `Connection`, `ConnectionStatus`, `ConnectorType`, `CredentialRef`, `CredentialVault` (AES-256-GCM, per-org data key), `KmsPort` + dev `LocalKmsAdapter`, `V1__connections.sql` with partial unique indexes (one active per org+type)
  - Tests: CON-011, 015, 029, 034, 040, 048; NFR-008
  - Done when: `-Dtest=CredentialVaultTest,ConnectionPersistenceIT` pass; stored rows never contain the seeded secret

- [ ] **INT-T03 Connection status machine and health tracking** [MVP]
  - Requirements: NFR-01/02 (availability, degradation), FR-ADM-05
  - Depends on: T02
  - Deliverables: `StatusPolicy` (pure), `HealthWindow` (5 min), `CircuitBreaker`, `HealthMonitor` (60 s check, 30 s half-open probe), `HealthProperties`, `V2__connector_health.sql`
  - Tests: HLT-001..027 (unit part `StatusPolicyTest`, IT part `HealthMonitorIT`)
  - Done when: `-Dtest=StatusPolicyTest,HealthMonitorIT` pass; exactly one `ConnectionStatusChanged` per transition

- [ ] **INT-T04 Connector catalog and connection management REST** [MVP]
  - Requirements: FR-ADM-05, NFR-06, NFR-07 (audit), A8 (all plans)
  - Depends on: T02, T03
  - Deliverables: `ConnectorCatalogController`, `ConnectionController`, `ConnectionService`, `ConnectionSettingsValidator`, `ConnectorAdapter` port; endpoints under `/api/v1/integrations` (catalog, CRUD, test, credentials, PATCH, DELETE); `AuditEvent` per change
  - Tests: CAT-001..013, CON-001/004..009/016..020/024..026/029/032..037/041/048
  - Done when: `-Dtest=ConnectorCatalogApiTest,ConnectionApiTest` pass; no response contains credentials; Responder 403, cross-org 404

- [ ] **INT-T05 OAuth start and callback (Slack, Jira, Zoom, Google)** [MVP]
  - Requirements: NFR-06 (least scopes), FR-ADM-05
  - Depends on: T04
  - Deliverables: `OAuthController`, `OAuthService`, `OAuthStateStore` (single use, 10 min, PKCE), `OAuthProvider` per connector, `V3__oauth_state.sql`
  - Tests: CON-002/003/012/015/021/022/023/027/028/030/031/046
  - Done when: `-Dtest=OAuthFlowTest` passes; scopes pinned to documented minimum; replayed state yields zero token calls

- [ ] **INT-T06 Inbound endpoint core (`/hooks/v1`)** [MVP]
  - Requirements: NFR-04/05 (ingest), NFR-06, NFR-11, NFR-12 (hardening)
  - Depends on: T02, T04
  - Deliverables: `InboundEndpoint`, `InboundDelivery`, `InboundController`, `SignatureVerifier` (HMAC, bearer, header secret; constant time), `DedupStore` (24 h), `EndpointRateLimiter` (600/min), `InboundRetentionJob` (30 d), `EndpointRotationService` (24 h overlap), `V4__inbound.sql`
  - Tests: INB-001..031, CON-010/038/039
  - Done when: `-Dtest=InboundEndpointApiTest,SignatureVerifierTest,InboundRetentionIT` pass; codes 202/200/400/401/404/413/429 per spec; no auth header kept in excerpt

- [ ] **INT-T07 Alert sources and normalisation** [MVP]
  - Requirements: FR-DEC-02, FR-CTX-03
  - Depends on: T06, T01 (`TriageIngestPort`)
  - Deliverables: `NormalisedAlert`, `Fingerprint`, parsers (Generic, Grafana, Alertmanager, SNS/CloudWatch), `SnsSignatureVerifier`, `AlertHandler`
  - Tests: ALR-001..013, 016..027, 029..042
  - Done when: `-Dtest=FingerprintTest,AlertParsersTest,SnsVerificationTest,AlertIngestApiTest` pass; SNS cert host allow-list enforced; batch of 3 gives 3 ingests, 202 under 1 s

- [ ] **INT-T08 Service hint from catalog alert match rules (D4)** [MVP]
  - Requirements: FR-DEC-02 (service hint), decision D4
  - Depends on: T07, `ServiceRulesPort`
  - Deliverables: `ServiceHintResolver`, `AlertRuleCache` (per org), `ServiceRuleEventListener` (Service updated/archived/restored)
  - Tests: SVC-001..015 (SVC-009 asserts no mapping table)
  - Done when: `-Dtest=ServiceHintResolverTest,AlertRuleCacheIT` pass; ambiguous match leaves hint unset

- [ ] **INT-T09 Delivery outbox, retries, ordering, rate limits** [MVP]
  - Requirements: NFR-01/02, NFR-04 (pool isolation), NFR-05 (durability)
  - Depends on: T02, T03
  - Deliverables: `DeliveryJob`, `Outbox.enqueue`, `JobWorker` + dedicated `PageWorker`, `BackoffPolicy` (1 s..10 min, 24 h), `PerKeyExecutor`, `ConnectionRateLimiter`, `V5__delivery_jobs.sql` (`FOR UPDATE SKIP LOCKED`)
  - Tests: JOB-001..011 (+ DEG-005)
  - Done when: `-Dtest=BackoffPolicyTest,OutboxIT` pass; jobs survive restart, per-key order held, page jobs never share a pool

- [ ] **INT-T10 Slack inbound, identity matching, unknown people** [MVP]
  - Requirements: FR-DEC-01, FR-ACT-01, FR-DOC-02, FR-PPL-06, FR-ADM-06, FR-ADM-05
  - Depends on: T05, T06, T09; ports Declaration/Action/Timeline/Participant/Directory/PagedParticipation/Access
  - Deliverables: Slack controller/verifier/router/interaction/event handlers, `ChatPlatform` port + `SlackAdapter`, `IdentityService` (match by email), `ExternalIdentity`, `IdentityController`, `V6__identities.sql`
  - Tests: SLK-001..012/015..020/022..031, UNK-001..018, IDN-001..006
  - Done when: `-Dtest=SlackSignatureVerifierTest,SlackInboundApiTest,UnknownPeopleIT,IdentityApiTest` pass; Slack acks within 3 s; concurrent first commands create one account

- [ ] **INT-T11 Incident channel lifecycle and pinned Current State** [MVP]
  - Requirements: FR-DEC-04, FR-DEC-07, FR-CTX-02, NFR-02
  - Depends on: T09, T10; ports Link/Members/CurrentState/Cadence/RoleAssignment/Paging
  - Deliverables: `IncidentResource`, `IncidentChannelService`, `ChannelArchiveScheduler`, `PinnedStateRenderer/Syncer` (2 s coalescing), `IncidentEventListener`, `IncidentIntegrationsController` (`GET /incidents/{id}/integrations`, retry), `V7__incident_resources.sql`
  - Tests: CHN-001..037 (+ CHN-0xx per test.md), PIN-001..011, DEG-002/003
  - Done when: `-Dtest=IncidentChannelLifecycleIT,PinnedStateIT,IncidentIntegrationsApiTest` pass; restricted incidents private, never posted to company channel

- [ ] **INT-T12 Comms SPIs (channel publishing, notifications, DM)** [MVP]
  - Requirements: FR-COM-01, FR-DEC-07
  - Depends on: T09, T10, T11 (email via T15, SMS via T14)
  - Deliverables: `SlackChannelPublisher` (`StakeholderChannelPublisher`), `NotificationSenderImpl` (EMAIL, CHAT_DM, SMS)
  - Tests: CMS-001..014
  - Done when: `-Dtest=CommsSpiContractTest` passes; Slack down gives retry in order, restricted never posted to broadcast

- [ ] **INT-T13 On-call tools (PagerDuty, Opsgenie, Grafana OnCall)** [MVP]
  - Requirements: FR-PPL-03, FR-PPL-04, FR-ADM-06 (no account creation here)
  - Depends on: T03, T06, T09
  - Deliverables: three `OnCallProvider` beans, `OnCallHandler` (ack webhooks `/hooks/v1/oncall/{token}`), `PagerDutySignatureVerifier`, `OnCallRemoteObjects`
  - Tests: ONC-001..028 (MVP subset; spec lists 40 ONC cases total, others v1)
  - Done when: `-Dtest=OnCallProvidersContractTest,OnCallWebhookApiTest` pass; lookup fails within 3 s on outage

- [ ] **INT-T14 Direct paging, ack links, web-push registrations** [MVP]
  - Requirements: FR-PPL-04, NFR-01/02/03/04 (3 s page budget), decisions I1/I2/I3
  - Depends on: T09 (`PageWorker`), T10 (Slack DM), T04
  - Deliverables: `DirectPageChannelImpl` (PUSH/SMS/VOICE/SLACK), `SmsVoiceGateway` (main + failover vendor), `WebPushSender` (VAPID), `AckLinkService/AckController`, `PushSubscription` + controller, `PageMessageFormatter`, `V8__push_subscriptions.sql`
  - Tests: PGE-001..032 (PGE cases 001..045 total), PSH-001..018 (23 listed), CAT-005
  - Done when: `-Dtest=PageFormatterTest,PageDeliveryContractTest,AckLinkApiTest,PushRegistrationApiTest` pass; restricted page text has no title; ack link GET never acks

- [ ] **INT-T15 Email delivery, auth emails, admin notices** [MVP]
  - Requirements: FR-COM-01, FR-COM-04b, NFR-02
  - Depends on: T09
  - Deliverables: `EmailGateway` + adapter, `StatusEmailSenderImpl` (List-Unsubscribe headers), `AuthEmailSenderImpl`, `EmailEventController` (bounces/complaints), `EmailSignatureVerifier`
  - Tests: EML-001..013, AUT-001..005
  - Done when: `-Dtest=EmailDeliveryContractTest,EmailEventsApiTest` pass; auth links never logged

- [ ] **INT-T16 Video bridges and billing provider** [MVP]
  - Requirements: FR-DEC-04, decision A1
  - Depends on: T05, T11 (`IncidentResource`), `IncidentLinkPort`, `SubscriptionSyncPort`
  - Deliverables: `VideoBridgeService`, `ZoomClient`, `GoogleMeetClient`, `VideoSettings`; `BillingProviderImpl`, `BillingEventController`, `BillingSignatureVerifier`
  - Tests: VID-001..011, BIL-001..008
  - Done when: `-Dtest=VideoBridgeIT,BillingApiTest` pass; restricted meeting topic has no title

- [ ] **INT-T17 Jira Cloud two-way sync** [MVP]
  - Requirements: FR-ACT-05, decisions D5/I4/I7
  - Depends on: T05, T09, `ExternalIssueSyncPort`
  - Deliverables: `JiraIssueTracker` (`IssueTracker`), `JiraClient`, `JiraWebhookHandler`, `JiraFieldMapper`, `SyncLink`, `ConflictResolver` (per-field last writer wins), `V9__sync_links.sql`
  - Tests: JIR-001..031
  - Done when: `-Dtest=ConflictResolverTest,JiraIssueTrackerContractTest,JiraSyncIT` pass; retried create yields one issue; restricted sync off by default

- [ ] **INT-T18 Outbound webhooks and SSRF guard** [MVP]
  - Requirements: FR-DEC-07 (exclude restricted), NFR-11, NFR-12 (SSRF)
  - Depends on: T09, T20 (events; placeholder until then)
  - Deliverables: `OutboundWebhook`, `WebhookController`, `WebhookDispatcher`, `WebhookSigner` (HMAC over `timestamp.body`), `SsrfGuard` (DNS pinned, redirects validated), `V10__outbound_webhooks.sql`
  - Tests: OWH-001..034
  - Done when: `-Dtest=SsrfGuardTest,WebhookSignerTest,OutboundWebhookIT,WebhookApiTest` pass; private/obfuscated IPs rejected; auto-disable at 50 failures over 24 h

- [ ] **INT-T19 Status page publishing SPIs** [MVP]
  - Requirements: NFR-08a, FR-COM-04b (email part in T15)
  - Depends on: T09
  - Deliverables: `StaticSiteStoreImpl`, `SiteHostingImpl` (subdomain only), `CdnGateway` + adapter, `CdnPublishHandler`
  - Tests: STP-001/002/004/009/010, CAT-005
  - Done when: `-Dtest=StatusPageSpiContractTest` passes; failed publish keeps last published files

- [ ] **INT-T20 Published events, health query, audit, degraded-mode checks** [MVP]
  - Requirements: NFR-01/02, NFR-07, NFR-17 (audit)
  - Depends on: T03, T11, T18 (replaces their placeholders), all SPIs
  - Deliverables: `api/IntegrationHealthQuery`, `api/events/*` (5 records), `IntegrationHealthQueryImpl`, `HealthController` (`GET /integrations/health`)
  - Tests: EVT-001..008, HLT-008/010/018/019, DEG-001/004/006, ARC-005/006
  - Done when: `-Dtest=PublishedEventsContractTest,HealthApiTest,DegradedModeIT,IntegrationsArchitectureTest` pass and `backend\mvnw.cmd verify` BUILD SUCCESS

- [ ] **INT-T21 Frontend `features/integrations`** [MVP]
  - Requirements: FR-ADM-05, NFR-02 (degraded banner)
  - Depends on: T04, T06, T10, T11, T14, T18, T20 (REST)
  - Deliverables: `IntegrationsPage`, connect/disconnect dialogs, per-connector settings forms, delivery log, identity table, health panel, webhooks pages, `IntegrationHealthBanner`, `IncidentIntegrationsPanel`, `RemoteObjectPicker`, `PushOptIn`; `index.ts` exports only the four shared components
  - Tests: UI-001..017 (Vitest + RTL)
  - Done when: `npm --prefix frontend run test -w apps/web -- features/integrations` and `npm --prefix frontend run build` pass

- [ ] **INT-T22 Non-functional verification** [MVP]
  - Requirements: NFR-01..08, 10..14, 16..19, 21, 22 (MVP-relevant)
  - Depends on: T01-T21
  - Deliverables: `SecretLeakageScanTest`, `PagingLatencyTest` (p99 <= 3 s), `IngestThroughputTest` (100 alerts/s), `PrivacyOfRestrictedIncidentsTest`, `SecurityChecksTest`; `-Pnfr` profile
  - Tests: NFR-001..050 (MVP subset)
  - Done when: `backend\mvnw.cmd -pl firebreak-integrations verify -Pnfr` and `backend\mvnw.cmd verify` pass

## Requirement coverage

| Requirement | Tasks |
|---|---|
| §6 Chat (Slack) | T05, T10, T11, T12 |
| §6 Alerting | T06, T07, T08 |
| §6 On-call | T13 |
| §6 Direct paging | T14 |
| §6 Video | T16 |
| §6 Issue trackers (Jira) | T17 |
| §6 Webhooks | T18 |
| FR-DEC-01 | T10 |
| FR-DEC-02 | T07, T08 |
| FR-DEC-04 | T11, T16 |
| FR-DEC-07 | T11, T12, T14, T18 |
| FR-PPL-03 | T13 |
| FR-PPL-04 | T13, T14 |
| FR-PPL-06 | T10 |
| FR-CTX-02 | T11 |
| FR-CTX-03 | T07 |
| FR-COM-01 | T12, T15 |
| FR-COM-04b | T15, T19 |
| FR-ACT-01 | T10 |
| FR-ACT-05 | T17 |
| FR-DOC-02 | T10 |
| FR-ADM-05 | T02, T03, T04, T05, T21 |
| FR-ADM-06 | T10, T13 |
| NFR-01, 02 | T03, T09, T20, T22 |
| NFR-04, 05 | T06, T09, T14, T22 |
| NFR-06 | T02, T04, T05, T22 |
| NFR-07 | T04, T20 |
| NFR-08, 08a | T02, T19, T22 |
| NFR-11, 12 | T06, T18, T22 |

Gaps: none among MVP rows of specs §2. FR-COM-04e, FR-COM-06, FR-CTX-04, FR-DOC-08 are v1 by design. Weak spots: FR-DEC-04 "pages on-call" is only indirect (T13/T14 provide the SPIs; the paging trigger lives in `people`). Billing (BIL-*) and `SubscriptionSync` trace to decision A1 but not to an FR/NFR id.

## Out of scope / deferred

- v1: Teams (TMS), `/incident update`, Datadog/New Relic, Linear/GitHub Issues, change sources (CHG), docs exports (DOC), `OnCallReferenceValidator`, `SignupQueue`, SMS/webhook for subscribers, multi-workspace/site per org.
- Later: AI providers (AI), channel history, workflows, data residency.
- No plan gating, on-call scheduling, native push, or Jira Data Center.

## Open items

- Owner `api` packages and common types missing: confirm port/shim approach and who adds owner Maven deps (plan Ambiguities).
- No database/datasource in `firebreak-app`; Flyway location ownership assumed `db/migration/integrations`.
- Production KMS, SMS/voice, email, billing, CDN vendors unnamed (I1); only adapters and local/test implementations planned.
- test.md §7 assumptions: generic webhook schema, SNS `INSUFFICIENT_DATA` mapping (ignored/logged), DEGRADED to ACTIVE rule (HLT-027), match-rule semantics, two-token rotation behaviour. Decision-ID collisions D3/D4 follow spec meaning.
- Plan inconsistency: T03 says "Task 19 defines `ConnectionStatusChanged`" but events are defined in T20; T18 depends on events from T20 (placeholder first).
