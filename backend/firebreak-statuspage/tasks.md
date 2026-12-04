# firebreak-statuspage — Tasks

Purpose: one public status page per org (components mapped to services, manual + suggested state, public incident updates authored from an incident, static snapshot pipeline, double opt-in email subscribers).

Sources: `requirement.md` (v0.3), `backend/firebreak-statuspage/specs.md`, `backend/firebreak-statuspage/plan.md` (Task 0-16 map 1:1 to SP-T00..SP-T16), `backend/firebreak-statuspage/test.md` (IDs `TC-SP-*`; assumptions G-01..G-43 in its §7).

Commands run from `backend/`. Module test: `./mvnw -pl firebreak-statuspage test`; full gate: `./mvnw verify`.

## Status snapshot

Exists:
- `pom.xml` (deps: `firebreak-common`, `spring-modulith-api`), module registered in `backend/pom.xml` and `firebreak-app`.
- `com.firebreak.statuspage` with `api` and `internal` `package-info.java` only; `ModuleStructureTest` and `HealthEndpointTest` in `firebreak-app`.
- `specs.md`, `test.md` committed. `firebreak-common` has only `DomainEvent`.

Missing: everything else (no domain, services, events, SPIs, snapshot pipeline, subscribers, REST, no `src/test`). Frontend (`apps/status-page`, `features/statuspage`) is a separate plan and has no tasks here.

## Prerequisites / cross-module dependencies

- `firebreak-common` must gain (SP-T00, needs common owner sign-off; fallback: declare in `statuspage.api`): `IncidentEvent`, `Actor`/`Role`, `AuditEvent`, `OrgId`, `UserId`, `IncidentId`, `ServiceId`, `TemplateId`, `ValidationException`/`ForbiddenException`/`NotFoundException`/`ConflictException`; later `ApiError`, `RequestContext`.
- `admin`, `catalog`, `incident`, `comms` are empty scaffolds: reached via internal ports (`OrgAccessPort`, `IncidentPort`, `CatalogPort`, `TemplatePort`) with test fakes. Real adapters and `@ApplicationModuleListener` wiring land when their `api` / `api.events` exist (`ServiceArchived`, `IncidentStateChanged`, `RetentionPolicyChanged`).
- Allowed deps (spec §9): common, admin, catalog, incident, comms. Never `integrations`; `pir` must not depend on `statuspage`.
- Provides to others: `PublicUpdatePublished` (an `IncidentEvent`, consumed by `timeline`/`actions`/`reporting`), `ComponentStateChanged`, `StatusPageSnapshotPublished/Failed`, `StatusPageService`, `ComponentService`, `ComponentSuggestionQuery`, `PublicUpdateService`, `PublicIncidentQuery`, `SubscriberDeliveryFeedback`; SPIs `StaticSiteStore`, `SiteHosting`, `StatusEmailSender` (implemented by `integrations`/infra).

## Tasks

- [ ] **SP-T00 Module prerequisites: shared types, ports, test fakes** [MVP]
  - Requirements: enabler (NFR-08a, FR-COM-04 contracts)
  - Depends on: `firebreak-common` owner sign-off
  - Deliverables: pom test deps (`spring-boot-starter-test`, `spring-modulith-starter-test`, events-api); common types above; `internal/port/*` (4 ports); `src/test/.../support` (`Fixtures`, `Fake*Port`, `FakeStaticSiteStore`, `FakeSiteHosting`, `FakeStatusEmailSender`, `MutableClock` at 2026-12-03T10:00Z)
  - Tests: TC-SP-EVT-014 (`ModuleBoundaryTest`)
  - Done when: `./mvnw -pl firebreak-statuspage -am test -Dtest=ModuleBoundaryTest` passes and `./mvnw verify` stays green.

- [ ] **SP-T01 Domain vocabulary and overall status** [MVP]
  - Requirements: FR-COM-04, FR-COM-04a
  - Depends on: SP-T00
  - Deliverables: `api` ids (`StatusPageId`, `ComponentId`, `PublicIncidentId`, `PublicUpdateId`, `SubscriberId`), `ComponentState`, `PublicStatus`, `PublicUpdateState`, `Page`, `Cursor`; `internal/domain/OverallStatus.of` (explicit rank map, empty -> OPERATIONAL)
  - Tests: TC-SP-STATE-006..009, STATE-041
  - Done when: `./mvnw -pl firebreak-statuspage test -Dtest=OverallStatusTest` passes.

- [ ] **SP-T02 StatusPageService: page lifecycle and settings** [MVP]
  - Requirements: FR-COM-04, §11.1 (one page per org, A5)
  - Depends on: SP-T00, SP-T01
  - Deliverables: `StatusPageService`, `StatusPageView`, `StatusPageSettings`, `SeverityStateMapping`, `api.spi.SiteHosting`/`SiteKey`; `StatusPage` entity + in-memory repo with atomic slug/org uniqueness; `SlugPolicy`; `SnapshotRequested` internal event; Admin-only create/update/republish; audit on every write
  - Tests: TC-SP-PAGE-001..014, 020..033, 040..047; AC1
  - Done when: `-Dtest='SlugPolicyTest,StatusPageServiceTest'` passes (incl. concurrent slug claim, second page 409).

- [ ] **SP-T03 ComponentService and service mapping** [MVP]
  - Requirements: FR-COM-04
  - Depends on: SP-T02; catalog (`ServiceArchived`, via port)
  - Deliverables: `ComponentService`, `ComponentView`, `ComponentDraft`; `Component` + repo; `DefaultComponentService` (dense display order, case-insensitive unique names, dedup of service ids); `ComponentServiceArchivedHandler`; delete blocked if referenced by published incident (stubbed repo interface until SP-T07)
  - Tests: TC-SP-COMP-001..010, 020..028, 040..048
  - Done when: `-Dtest=ComponentServiceTest` passes.

- [ ] **SP-T04 Manual component state and ComponentStateChanged** [MVP]
  - Requirements: FR-COM-04a
  - Depends on: SP-T03; `IncidentPort.canView`
  - Deliverables: `api.events.ComponentStateChanged`; `ComponentService.setState` (Responder/Admin, reason <= 500 chars, plain text, no-op on same state emits nothing); audit + snapshot request
  - Tests: TC-SP-STATE-001..005, 011, 020..024, 040..044; TC-SP-EVT-001, 002, 010
  - Done when: `-Dtest=ComponentStateTest` passes.

- [ ] **SP-T05 Suggested component state** [MVP]
  - Requirements: FR-COM-04a, FR-DEC-07
  - Depends on: SP-T02 (`SeverityStateMapping`), SP-T03; `IncidentPort`
  - Deliverables: `ComponentSuggestionQuery` (`forIncident`, `forPage`, both take `viewer`), `ComponentSuggestion`; pure `SuggestionCalculator`; one batched port call per page; degrade to current state when incident port fails; restricted incidents hidden
  - Tests: TC-SP-SUGG-001..016, 020..024, 040..047; AC2-AC4
  - Done when: `-Dtest='SuggestionCalculatorTest,ComponentSuggestionQueryTest'` passes; stored state never changed by suggestions.

- [ ] **SP-T06 Public update drafts** [MVP]
  - Requirements: FR-COM-03, FR-COM-04, FR-COM-07, FR-DEC-07
  - Depends on: SP-T02, SP-T03; `TemplatePort` (comms), `IncidentPort.canEdit/canView`
  - Deliverables: `PublicUpdateService` draft methods (`createDraft`, `updateDraft`, `discard`), `PublicUpdateView`, `PublicUpdateDraft`; `PublicUpdate` + repo; `BodyPolicy` (1-5,000 code points); template prefill from external template; discard idempotent
  - Tests: TC-SP-DRAFT-001..009, 020..033, 040..045; AC5
  - Done when: `-Dtest='BodyPolicyTest,PublicUpdateDraftTest'` passes.

- [ ] **SP-T07 Publish, public incident, corrections, query** [MVP]
  - Requirements: FR-COM-04, FR-COM-07, FR-COM-08, E7
  - Depends on: SP-T06, SP-T03
  - Deliverables: `publish` (atomic create-if-missing public incident keyed by (page, incident), `firstUpdate` flag), `createCorrectionDraft`, `PublicIncidentQuery`/`PublicIncidentView`, `PublishResult`, `api.events.PublicUpdatePublished` (`IncidentEvent`, EXTERNAL_PUBLIC); published updates immutable (409); replaces SP-T03 delete stub
  - Tests: TC-SP-PUB-001..015 (not 012), 020..029, 040..047; TC-SP-EVT-003, 004, 012; AC6, AC23
  - Done when: `-Dtest=PublishTest` passes (double-click and concurrent first publish yield one public incident).

- [ ] **SP-T08 SnapshotBuilder: files, content, sanitising** [MVP]
  - Requirements: NFR-08a, NFR-06, NFR-10 (noscript content), FR-COM-07
  - Depends on: SP-T03, SP-T07
  - Deliverables: `SnapshotBuilder` (details -> history -> `data/summary.json` -> `index.html`), `MarkdownSanitizer` (allow-list, https/http/mailto only), `SiteFilePaths`, `CachePolicy`; `api.spi.StaticSiteStore`, `SiteFile`; UTC history buckets; no internal data in any file
  - Tests: TC-SP-SNAP-007..011, 025, 043, 044, 047; SITE-006 (noscript); DRAFT-020, PUB-028, SEC-004, SEC-005, CHAN-026
  - Done when: `-Dtest='MarkdownSanitizerTest,SnapshotBuilderTest'` passes (hostile payloads escaped in every file).

- [ ] **SP-T09 SnapshotPublisher: coalescing, upload, retry, events** [MVP]
  - Requirements: NFR-08a
  - Depends on: SP-T08, SP-T02 (`SnapshotRequested`)
  - Deliverables: `SnapshotPublisher`, `SnapshotCoordinator` (2 s coalesce, injectable scheduler), `RetryPolicy` (2 s doubling, 5 min cap); `StatusPageSnapshotPublished/Failed`; `fullRepublish` flag; asset copy on first publish; purge changed paths only; previous snapshot stays live on failure
  - Tests: TC-SP-SNAP-001..006, 012, 015, 020..024, 027, 040..042, 045, 046; TC-SP-EVT-008, 009, 013, 031; AC9
  - Done when: `-Dtest='RetryPolicyTest,SnapshotPublisherTest'` passes (incl. restart re-delivery via Modulith `Scenario`).

- [ ] **SP-T10 Subscriber lifecycle** [MVP]
  - Requirements: FR-COM-04b, D8 (email only), NFR-05/NFR-024 (rate limits)
  - Depends on: SP-T03, SP-T02; `StatusEmailSender` SPI
  - Deliverables: `api.spi.StatusEmailSender`/`StatusEmail`; `internal/subscriber/*` (`StatusPageSubscriber`, `SuppressionEntry`, `SubscriberService`, `AddressNormalizer`, `TokenService` 256-bit + SHA-256, `AddressHasher` HMAC, `SignupRateLimiter`); confirm 7 d, 410 `TOKEN_EXPIRED`, idempotent unsubscribe, admin list/remove; masked-address audit
  - Tests: TC-SP-SUB-001..015, 020..029, 031, 035, 040..053; SEC-024, SEC-043; AC10, AC11, AC13, AC24
  - Done when: `-Dtest='AddressNormalizerTest,TokenServiceTest,SubscriberServiceTest'` passes (no plaintext address after unsubscribe, tokens never logged).

- [ ] **SP-T11 Delivery feedback and retention job** [MVP]
  - Requirements: FR-COM-04b, NFR-11
  - Depends on: SP-T10
  - Deliverables: `SubscriberDeliveryFeedback`, `DeliveryFeedback`; `FeedbackLedger` (idempotent by `providerMessageId`); hard bounce/complaint -> suppression, 3 soft bounces -> unsubscribe; `SubscriberRetentionJob` (expire PENDING, delete EXPIRED after 30 d)
  - Tests: TC-SP-FDBK-001..008, 020..024, 040..045; TC-SP-RET-001; AC21, AC22, AC24
  - Done when: `-Dtest='DeliveryFeedbackTest,SubscriberRetentionJobTest'` passes.

- [ ] **SP-T12 Notification fan-out** [MVP]
  - Requirements: FR-COM-04b, NFR-05
  - Depends on: SP-T07, SP-T09, SP-T10, SP-T11
  - Deliverables: `NotificationFanOut`, `NotificationOutbox`, `EmailComposer`; send after snapshot confirmed or 2 min fallback; batches (default 100); idempotency key `{updateId}:{subscriberId}`; List-Unsubscribe headers; public data only
  - Tests: TC-SP-NOTIF-001..007, 020..023, 040..043; SNAP-013, 026, 042; AC12, AC13
  - Done when: `-Dtest=NotificationFanOutTest` passes (no email before snapshot; fallback sends once).

- [ ] **SP-T13 Consumed-event handlers** [MVP]
  - Requirements: FR-COM-04 (public incident follow-through), NFR-11 (retention)
  - Depends on: SP-T07, SP-T09; incident/admin events (via plain handlers until they exist)
  - Deliverables: `IncidentResolvedHandler` (sets `needsResolvedUpdate`), `RetentionPolicyHandler` (delete old public incidents, snapshot), `ConsumedEventDedup`; `PublicIncidentView.needsResolvedUpdate()`
  - Tests: TC-SP-EVT-020..023, 027..031; RET-002..004; PUB-012 (publisher side), PUB-014
  - Done when: `-Dtest=ConsumedEventHandlersTest` passes.

- [ ] **SP-T14 Authenticated REST API (`/api/v1`)** [MVP]
  - Requirements: FR-COM-04, FR-COM-04a, FR-DEC-07 (404 for restricted)
  - Depends on: SP-T02..SP-T07, SP-T10, SP-T09
  - Deliverables: `internal/web` controllers (page, component, incident status-page panel, subscriber admin, publishing), `ApiErrorAdvice`, `RequestContextResolver` stub; MVP routes of specs §7.1 only (logo, custom-domain, maintenances unmapped)
  - Tests: TC-SP-PAGE-001..004, 011, 014, 031, 032; SEC-001, 020..022, 042; COMP-007/009; AC23
  - Done when: `-Dtest=AuthenticatedApiTest` passes (role matrix, cross-org 404, no stack traces).

- [ ] **SP-T15 Public REST API and CORS** [MVP]
  - Requirements: FR-COM-04b, NFR-024, E6
  - Depends on: SP-T10, SP-T14
  - Deliverables: `PublicSubscriptionController` (sign-up always 202, confirm, one-click unsubscribe RFC 8058, manage with `X-Subscription-Token`), `PublicCorsConfig`, `ClientKeyResolver`; rate-limit config keys; no unauth page-content read
  - Tests: TC-SP-SUB-001, 003, 005, 008, 009, 021, 031..034, 036, 046, 049; SEC-007, 022..024, 043; AC10, AC11, AC13, AC14
  - Done when: `-Dtest=PublicApiTest` passes (foreign origin gets no CORS header, 429 on limits).

- [ ] **SP-T16 Module-level verification** [MVP]
  - Requirements: NFR-08a, cross-cutting (events, audit)
  - Depends on: SP-T00..SP-T15
  - Deliverables: `ModuleContractTest` (events implement `DomainEvent`/`IncidentEvent`, only `api` visible, root package holds only `package-info`, every write emits `AuditEvent`)
  - Tests: TC-SP-EVT-011, 014; SEC-002; MVP acceptance criteria
  - Done when: `./mvnw verify` from `backend/` is BUILD SUCCESS with `ModuleStructureTest` and `HealthEndpointTest` green.

## Requirement coverage

| Requirement | Tasks |
|-------------|-------|
| FR-COM-04 | SP-T01, T02, T03, T06, T07, T08, T09, T13, T14 |
| FR-COM-04a | SP-T01, T04, T05, T14 |
| FR-COM-04b | SP-T10, T11, T12, T15 |
| FR-COM-03 | SP-T06 (consumed from `comms` via `TemplatePort`) |
| FR-COM-07 | SP-T06, T07, T08 |
| FR-COM-08 | SP-T07 (`PublicUpdatePublished` as `IncidentEvent`) |
| FR-DEC-07 / NFR-08 | SP-T05, T06, T14 (restricted incidents hidden, 404) |
| NFR-08a | SP-T08, T09, T16 |
| NFR-10 | SP-T08 (noscript HTML only) |
| NFR-06 | SP-T08 (sanitising) |
| NFR-11 | SP-T11, T13 |
| §11.1 (one page per org, Free included) | SP-T02 |
| D8 (email only in MVP) | SP-T10, T12 |

Gaps:
- NFR-10 (WCAG 2.1 AA) and specs §8 frontend (authoring UI, public app) are in a separate frontend plan: no task here; AC7, AC8, AC14, AC19 are E2E/frontend.
- Specs §10 NFRs for availability, load, DAST, latency (NFR-001..009, 021..023) and test families APPR, CHAN, EDGE, DOM, MNT, SEC-006/008/040/041 are not planned here (infra/frontend/v1).
- FR-COM-05 approval path: `PENDING_APPROVAL`/`PublishResult.PENDING_APPROVAL` only reserved, no behaviour.

## Out of scope / deferred

- v1: FR-COM-04c custom domain + branding (paid, `PLAN_REQUIRED`), FR-COM-04d scheduled maintenance, FR-COM-04e RSS/webhook/SMS (`StatusSmsSender`, `StatusWebhookSender`), FR-COM-05 approval + SEV1 IC bypass (E3), edge sign-up queue (E6, `SignupQueue`), `PublicUpdateBulkQuery`, consumption of `ApprovalDecided/Cancelled`, `PlanChanged`.
- Frontend plan: `apps/status-page`, `features/statuspage`.
- Real persistence: in-memory repositories only; DB-backed repos wait for the project-wide persistence stack.

## Open items

- Common-owner sign-off for new `firebreak-common` types (SP-T00); fallback is `statuspage.api` copies.
- Plan-resolved assumptions to confirm with spec owner: G-05, G-06/G-07 (component delete blocked; subscriber selection fallback to all components), G-08, G-10, G-11, G-12, G-14 (optimistic lock deferred), G-15, G-19, G-25, G-26, G-42 (reason max 500 chars), G-43.
- Pending ops decision: public rate-limit defaults (G-02); HMAC suppression key rotation (FDBK-045, `v1:` hash prefix reserved).
