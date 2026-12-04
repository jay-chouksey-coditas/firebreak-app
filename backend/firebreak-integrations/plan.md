# firebreak-integrations (MVP) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the MVP of `firebreak-integrations`: connection/credential/health core, inbound `/hooks/v1` endpoints, alert sources, Slack, on-call tools, direct paging, email, video, Jira, outbound webhooks, status-page publishing and billing, plus the admin UI.

**Architecture:** One Spring module (`com.firebreak.integrations`). Public `api` holds only events (§5) and `IntegrationHealthQuery`; everything else is under `internal.<area>`. Every outward call goes through a persisted `DeliveryJob` outbox or a timeout-bounded sync call behind a circuit breaker; every owner-module call goes through an `internal.ports` interface (see Current status for why). Chat flows use one `ChatPlatform` port with a Slack adapter.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0, Spring MVC, Spring Data JPA, PostgreSQL + Flyway, JUnit 5, AssertJ, Mockito, WireMock, Testcontainers (PostgreSQL), ArchUnit; frontend React + TypeScript + Vitest/RTL.

**Spec:** `backend/firebreak-integrations/specs.md`; tests `backend/firebreak-integrations/test.md`; `requirement.md` §6, NFR-01/02/04/05/06/07/08/08a/11/12; decisions in `docs/open-questions.md` (A1, A7, A8, B7, D3, D4, I1-I8, L3). Scaffold rules: `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`.

## Current status

Done by the scaffold plan (nothing else exists):
- [x] `backend/firebreak-integrations/pom.xml` (parent `firebreak-parent`, deps: `firebreak-common`, `spring-modulith-api` only).
- [x] Packages `com.firebreak.integrations` (`@ApplicationModule`), `.api` (`@NamedInterface("api")`), `.internal` - each holds only `package-info.java`.
- [x] Module is listed in `backend/pom.xml`, is a dependency of `firebreak-app`, and `ModuleStructureTest` (app) already checks boundaries, cycles and empty root packages.
- [x] Frontend placeholder `frontend/apps/web/src/features/integrations/IntegrationsPage.tsx` + `index.ts`.

Missing (all remaining work below): every class, test, migration and REST controller; web/JPA/Flyway/test dependencies; no `src/test` exists.

Blockers outside this module (verified in the repo):
- `firebreak-common` contains only `DomainEvent`. The spec's `IncidentEvent`, `Actor`/`SystemActor`, `AuditEvent`, `ApiError`, exceptions (`NotFoundException` ...), typed ids and `RequestContext` are not there yet.
- Every other feature module's `api` package is empty, and feature modules may depend only on `common`. The owner interfaces in specs §4.1/§4.2 (`TriageService`, `OnCallProvider`, `IssueTracker`, `PagingService`, `PagedParticipation`, ...) do not exist, and no database is configured in `firebreak-app`.

Plan scope: MVP only (spec §11). v1 and Later items (Teams, `/incident update`, Datadog/New Relic, Linear/GitHub, change sources, docs exports, AI, multi-workspace, `OnCallReferenceValidator`, `SignupQueue`, SMS/webhook for subscribers) are excluded; the Review Focus and ports leave room for them.

## Global Constraints

- Java 25; Spring Boot 4.2.0; Spring Modulith 2.2.0; Maven via `backend/mvnw` (`mvnw.cmd` on Windows).
- Package root `com.firebreak.integrations`; `api` is public, `internal` is private; the module root package holds only `package-info.java`.
- Depend only on `firebreak-common` until an owner module publishes its `api`; then add that Maven dependency and swap the matching port (Task 1). No cycles; only `firebreak-app` may depend on integrations.
- Credentials: envelope encryption with per-org KMS data key; never returned, logged or put in `AuditEvent` (NFR-06). Signatures compared in constant time. Signature checked before parsing.
- Inbound codes: 202 accepted, 200 duplicate, 400 unparseable, 401 bad signature, 404 unknown/disabled token (no detail), 413 > 1 MB, 429 > 600 req/min per endpoint. Slack acks within 3 s.
- Raw `InboundDelivery` payloads kept 30 days fixed; dedup keys 24 h; `payloadExcerpt` <= 64 KB.
- Paging budget: `deliver` / `trigger` -> provider accepted within 3 s; on-call `currentOnCall` fails fast within 3 s.
- Retries: backoff 1 s, 2 s, 4 s ... max 10 min with jitter, up to 24 h, honour `Retry-After`; 4xx other than 408/429 not retried.
- Health: check every 60 s; ACTIVE->DEGRADED > 20 % failures over 5 min; DEGRADED->DOWN on 5 consecutive failures or 3 failed checks; half-open probe every 30 s; 401/403 -> NEEDS_REAUTH; DISCONNECTED terminal.
- One active connection per (orgId, connectorType) in MVP (409 otherwise); every connector on every plan (no plan checks).
- Restricted incidents: private channel, page text "Restricted incident (SEVn) - open Firebreak" with no title, no company-channel post, excluded from webhooks unless `includeRestricted`, no Jira sync unless enabled.
- Tests use a fixed `Clock`; third parties are WireMock stubs, owner modules are Mockito doubles; seeded secret `SEEDED-SECRET-7f3a9c`.
- No plan gating, no on-call scheduling, no native push, no Jira Data Center.

## Review Focus

1. Secret leakage through side channels (auth headers kept in `payloadExcerpt`, exception messages, `AuditEvent` before/after JSON) -> secret never appears (Task 2, Task 6).
2. Two parallel requests racing on a unique rule (second Slack connect, identical webhook deliveries, first command by an unknown Slack user) -> exactly one winner, no duplicate account/ingest (Tasks 4, 6, 10).
3. Cross-org access by id or token (connection, deliveries, webhooks, identities) -> 404, never another org's data (Tasks 4, 6, 10, 17).
4. Provider outage mid-incident (Slack, Jira, email, video) -> core flow unaffected, queued work delivered in order on recovery (Tasks 9, 11, 16, 17).
5. Hostile or odd payloads (label-order permutations, 1 MB boundary, unicode, SNS cert host `sns.amazonaws.com.evil.example.com`, webhook URLs to obfuscated private IPs) -> rejected or normalised per spec (Tasks 6, 7, 18).

---

### Task 1: Build setup, test harness, owner ports and shims

Traces: ARC-001/002/003/004/007, spec §4.2, §4.3, §9.

**Files:**
- Modify: `backend/firebreak-integrations/pom.xml`
- Create: `src/main/java/com/firebreak/integrations/internal/ports/*.java` (one interface per owner call group), `internal/core/shim/*.java` (only for common types still missing)
- Create: `src/main/resources/db/migration/integrations/` (empty, Flyway location)
- Test: `src/test/java/com/firebreak/integrations/IntegrationsArchitectureTest.java`, `src/test/java/com/firebreak/integrations/support/IntegrationTestApplication.java`, `support/PostgresContainerSupport.java`

**Interfaces:**
- Produces: ports (all in `com.firebreak.integrations.internal.ports`, ids as `java.util.UUID` until common provides typed ids): `TriageIngestPort.ingest(IngestAlert)`, `IncidentLinkPort.setLink(UUID incidentId, LinkKind kind, String url, String label)`, `IncidentAccessPort.canView/canEdit(UUID org, UUID user, UUID incidentId)`, `IncidentMembersPort.members(UUID incidentId)`, `IncidentDeclarationPort.declare(...)`, `ActionPort.createLive(...)/findByNumber`, `ExternalIssueSyncPort`, `TimelinePort.pinMessage/unpinMessage`, `PagingPort.acknowledge/recordProviderAck/recordDeliveryStatus/list`, `ParticipantPort.join/leave`, `RoleAssignmentPort.current`, `CurrentStatePort.current`, `CadencePort.status`, `DirectoryPort.findByEmail/findByExternalId`, `PagedParticipationPort.provisionPagedUser/grantPagedParticipation`, `SubscriptionSyncPort.applySubscription`, `ServiceRulesPort.rules(UUID org) -> List<AlertMatchRule>`, `CallerContext` (`orgId()`, `userId()`, `isAdmin()`, `canEditIncident(UUID)`), `AuditPublisher.publish(...)`. Each port documents the owner `api` type it will be replaced by.
- Consumes: `com.firebreak.common.DomainEvent`.

- [ ] **Step 1: Write the failing architecture test** `IntegrationsArchitectureTest`: `onlyApiPackageIsPublicApi` (ARC-003: classes in `..integrations.api..` are only events and `IntegrationHealthQuery`), `internalNeverImportsOtherModulesInternals` (ARC-002), `noFeatureResultsViaEvents` (ARC-007: nothing in `internal` publishes an event whose name ends `Ack`/`Sync`/`DeliveryStatus`), `slackAdapterImplementsChatPlatform` (ARC-004, added in Task 10), `rootPackageHoldsOnlyPackageInfo`. Run `backend\mvnw.cmd -pl firebreak-integrations test`; Expected: FAIL (no test deps / ports).
- [ ] **Step 2: Add dependencies** to the module pom: `spring-boot-starter-web`, `spring-boot-starter-data-jpa`, `spring-boot-starter-validation`, `flyway-core` + `flyway-database-postgresql`, `postgresql` (runtime); test: `spring-boot-starter-test`, `spring-modulith-starter-test`, `archunit-junit5`, `wiremock-standalone`, `testcontainers` + `postgresql` + `junit-jupiter`. Flyway location `classpath:db/migration/integrations`. Do not add other `firebreak-*` dependencies.
- [ ] **Step 3: Create the ports and shims.** Shim types (`ApiError`, `NotFoundException`, `ForbiddenException`, `ConflictException`, `ValidationException`, `AuditEvent`, `IncidentEvent`, `Actor`) are created only for what `common` still lacks, in `internal.core.shim`, each annotated `// replace with com.firebreak.common.<type> when published`. Also add `IntegrationTestApplication` (`@SpringBootApplication` scanning `com.firebreak.integrations`) and a `@Testcontainers` PostgreSQL base class.
- [ ] **Step 4: Run** `backend\mvnw.cmd -pl firebreak-integrations verify`; Expected: PASS. Then `backend\mvnw.cmd verify`; Expected: BUILD SUCCESS (app health test still UP: set `spring.flyway.enabled=false` and exclude datasource autoconfig in `firebreak-app` test profile only if it breaks; do not edit app main config).
- [ ] **Step 5: Commit** `git add backend/firebreak-integrations && git commit -m "build(integrations): test harness, owner ports, architecture test"`

### Task 2: Connection, credential vault and encryption

Traces: specs §3.2 (`Connection`, `CredentialRef`), NFR-06; CON-011, CON-040, CON-048, CON-029, NFR-008, AC-2.

**Files:**
- Create: `internal/core/Connection.java`, `ConnectorType.java` (enum of MVP connectors + category/phase/auth kind), `ConnectionStatus.java` (PENDING_AUTH, ACTIVE, DEGRADED, DOWN, NEEDS_REAUTH, DISCONNECTED), `CredentialRef.java`, `CredentialKind.java`, `ConnectionRepository.java`, `CredentialRepository.java`, `CredentialVault.java`, `KmsPort.java`, `LocalKmsAdapter.java`
- Create: `db/migration/integrations/V1__connections.sql`
- Test: `internal/core/CredentialVaultTest.java`, `ConnectionPersistenceIT.java`

**Interfaces:**
- Produces: `CredentialVault.store(UUID connectionId, UUID orgId, CredentialKind kind, char[] secret) -> UUID credentialRefId`; `CredentialVault.use(UUID credentialRefId, Function<char[],T> call) -> T` (decrypts per call, zeroes buffer after); `CredentialVault.destroyAll(UUID connectionId)`; `KmsPort.generateDataKey(UUID orgId) -> DataKey(plaintext, wrapped, kmsKeyId)`, `KmsPort.unwrap(UUID orgId, byte[] wrapped, String kmsKeyId) -> byte[]`. `ConnectionRepository.findActive(UUID orgId, ConnectorType)`; partial unique index on `(org_id, connector_type) WHERE status <> 'DISCONNECTED'`; unique `(connector_type, external_account_id) WHERE status <> 'DISCONNECTED'`.

- [ ] **Step 1: Write failing tests.** `CredentialVaultTest`: `storedRowHoldsOnlyCiphertext` (stored `ciphertext` bytes do not contain `SEEDED-SECRET-7f3a9c`; `wrappedDataKey` and `kmsKeyId` non-empty - CON-011); `orgsUseDifferentDataKeys` (ORG-A vs ORG-B `kmsKeyId`/wrapped key differ); `decryptsOncePerCall` (KMS stub counts 3 unwraps for 3 `use` calls - CON-040); `destroyAllDeletesRows` (zero rows after - CON-048). `ConnectionPersistenceIT` (Testcontainers): `secondActiveConnectionOfSameTypeViolatesUniqueIndex`, `disconnectedRowDoesNotBlockReconnect` (CON-015), `parallelInsertsLeaveExactlyOneActive` (CON-034).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-integrations test -Dtest=CredentialVaultTest,ConnectionPersistenceIT`; Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** entities with the §3.2 attributes (`isDefault` column present, unused in MVP) and `V1__connections.sql`. `CredentialVault` uses AES-256-GCM with the per-org data key from `KmsPort`; `LocalKmsAdapter` (dev/test only, profile-guarded) wraps data keys with a per-org master key held in memory. A production KMS adapter is out of this plan (see Ambiguities).
- [ ] **Step 4: Run** the same command; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): connections and envelope-encrypted credentials`

### Task 3: Connection status machine and health tracking

Traces: specs §3.3, `ConnectorHealth`; HLT-001..027, AC-4.

**Files:**
- Create: `internal/core/health/StatusPolicy.java`, `HealthWindow.java`, `CircuitBreaker.java`, `ConnectorHealth.java`, `HealthMonitor.java`, `HealthCheck.java` (SPI per connector: `check(Connection) -> HealthResult`), `HealthProperties.java` (thresholds tunable, HLT-026)
- Create: `V2__connector_health.sql`
- Test: `StatusPolicyTest`, `HealthMonitorIT`

**Interfaces:**
- Produces: `StatusPolicy.next(ConnectionStatus current, CallOutcome outcome, HealthWindow window, Clock) -> Optional<ConnectionStatus>`; `CallOutcome` = SUCCESS, FAILURE, RATE_LIMITED, UNAUTHORIZED(401/403); `HealthMonitor.record(UUID connectionId, CallOutcome)`; `CircuitBreaker.allowCall(UUID connectionId) -> boolean`; publishes `ConnectionStatusChanged` (Task 19 defines the record; until then a package-private placeholder in `internal.core.health`).

- [ ] **Step 1: Write failing unit tests** `StatusPolicyTest` with a fixed `Clock`: `exactly20PercentStaysActive` (20 of 100 -> no change - HLT-011), `21PercentBecomesDegraded` (HLT-002), `rateLimitedCountsAsFailure` (HLT-020), `slidingWindowForgetsOldFailures` (25 failures at T, evaluate T+5m01s -> ACTIVE - HLT-021), `fiveConsecutiveFailuresOpenCircuit` / `fourDoNot` (HLT-003/012), `threeFailedChecksGoDown` / `twoDoNot` (HLT-004/013), `probeFailureKeepsDown` (HLT-014), `probeOkButCheckFailsNotActive` (HLT-015), `unauthorizedGoesNeedsReauth` from ACTIVE and PENDING_AUTH (HLT-006/007/022), `needsReauthDoesNotSelfHeal` (HLT-016), `degradedRecoversAtOrBelow20Percent` (HLT-027, assumption), `thresholdTunable` (50 % config, 30 % failures stays ACTIVE).
- [ ] **Step 2: Run** `-Dtest=StatusPolicyTest`; Expected: FAIL.
- [ ] **Step 3: Implement** `StatusPolicy` as a pure function; `HealthWindow` is a 5-minute sliding counter. `HealthMonitor` runs a scheduled 60 s check per non-DISCONNECTED, non-NEEDS_REAUTH connection, a 30 s half-open probe for DOWN, and emits exactly one `ConnectionStatusChanged` per transition.
- [ ] **Step 4: Write failing integration tests** `HealthMonitorIT` (WireMock Slack `auth.test`): `checksEverySixtySeconds` (180 s -> 3 calls, HLT-001), `noChecksWhenDisconnected` (HLT-017), `openCircuitShortCircuitsCalls` (zero WireMock requests - HLT-023), `oneEventPerTransition` (HLT-024), `revocationFoundOnNextRealCall` (HLT-025), `realCallsUpdateRecentErrorRate` (HLT-009). Run; Expected: PASS after wiring.
- [ ] **Step 5: Commit** `feat(integrations): connection status machine and health monitor`

### Task 4: Connector catalog and connection management REST

Traces: specs §7.1 (catalog, connections, test, credentials, PATCH, DELETE), §3.1; CAT-001..013, CON-001/004..009/016..020/024..026/029/033..037/041/048, AC-1, AC-3, AC-26, AC-32.

**Files:**
- Create: `internal/core/web/ConnectorCatalogController.java`, `ConnectionController.java`, `ConnectionService.java`, `ConnectionSettingsValidator.java` (schema per type), `ConnectorAdapter.java` (port: `type()`, `testConnection`, `revoke`), `CallerArgumentResolver` hookup via `CallerContext`
- Test: `ConnectorCatalogApiTest`, `ConnectionApiTest`

**Interfaces:**
- Consumes: Task 2 (`CredentialVault`, repositories), Task 3 (`HealthMonitor`), ports `CallerContext`, `AuditPublisher`.
- Produces: `ConnectionService.create(CreateConnection) -> ConnectionView` (view never has credential fields); `ConnectionService.disconnect(UUID id)`; `ConnectorAdapter` implemented per connector in later tasks; endpoints exactly as §7.1 minus OAuth (Task 5), endpoints rotate (Task 6), identities (Task 10), webhooks (Task 18).

- [ ] **Step 1: Write failing MockMvc tests.** `ConnectorCatalogApiTest`: `catalogListsEveryMvpConnectorWithoutPlanField` (CAT-001), `connectedFlagReflectsOrg` (CAT-002/011/012), `responderViewerAndAnonymousGet403403401` (CAT-006/007/008), `noJiraDataCenterOrNativePush` (CAT-009/010; Data Center base URL -> 400 `ValidationException`), `freePlanOrgConnectsAnyMvpConnector` (CAT-003/013), `paletteNeedsNoConnectionForPagingEmailCdn` deferred to Tasks 14-16. `ConnectionApiTest`: `createOpsgenieRunsTestAgainstEuBase` (CON-001: `ACTIVE`, `CredentialRef(API_KEY)`, `ConnectionCreated` + `AuditEvent(CREATED)` without key), `failedTestLeavesNoActiveRow` (CON-020, 400), `responderCreateIs403` (CON-016/AC-1), `secondSlackAndSecondJiraAre409` (CON-018/019/AC-32), `patchValidatesRange` (`archiveChannelAfterClosedDays` -1, 91, "x" -> 400 with `details[]`; 14 ok - CON-006/024), `wrongTypeSettingRejected` (CON-025), `putCredentialsIsWriteOnly` (CON-007), `detailAndListNeverContainSeededSecret` (CON-004/005/029), `crossOrgIs404` (CON-026/033), `disconnectedIsTerminal409` (CON-037), `disconnectRevokesDestroysDisablesEndpoints` (CON-009/AC-3), `disconnectWithoutRevokeApiOrRevokeFailureStillDisconnects` (CON-035/036), `unicodeDisplayNameRoundTrips` (CON-041), `makeDefaultIs404InMvp` (CON-032), `testNowRunsCheckOnce` (CON-008).
- [ ] **Step 2: Run** `-Dtest=ConnectorCatalogApiTest,ConnectionApiTest`; Expected: FAIL.
- [ ] **Step 3: Implement** controllers under `/api/v1/integrations`, mapping the shim exceptions to `ApiError` (`NotFoundException` 404, `ForbiddenException` 403, `ConflictException` 409, `ValidationException` 400). Creation tests the connection before it can be ACTIVE; disconnect = best-effort provider revoke, `CredentialVault.destroyAll`, endpoints disabled, status DISCONNECTED. Publish `AuditEvent` (metadata only) for every change.
- [ ] **Step 4: Run** same command; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): connector catalog and connection management API`

### Task 5: OAuth start and callback

Traces: specs §7.1 (`oauth/{connectorType}/start|callback`), NFR-06 least scopes; CON-002/003/012/015/021/022/023/027/028/030/031/046, AC-1.

**Files:**
- Create: `internal/core/oauth/OAuthController.java`, `OAuthService.java`, `OAuthStateStore.java`, `OAuthProvider.java` (per connector: authorize URL, scopes, token exchange, refresh, `externalAccountId`)
- Create: `internal/slack/SlackOAuthProvider.java`, `internal/video/ZoomOAuthProvider.java`, `internal/video/GoogleOAuthProvider.java`, `internal/issues/JiraOAuthProvider.java`
- Create: `V3__oauth_state.sql`
- Test: `OAuthFlowTest`

**Interfaces:**
- Produces: `OAuthProvider.scopes() -> List<String>`, `exchange(code, verifier) -> TokenSet`, `refresh(refreshToken) -> TokenSet`, `identify(TokenSet) -> ExternalAccount(id, name)`; `OAuthService.refreshIfExpired(UUID connectionId)` used by adapters.

- [ ] **Step 1: Write failing tests** `OAuthFlowTest` (WireMock providers): `startReturnsAuthorizeUrlWithStateAndPkce` and connection `PENDING_AUTH` (CON-002); `slackCallbackActiveOnlyAfterAuthTest` (`externalAccountId=T-A`, scopes stored, `ConnectionCreated` - CON-003); `authTestFailureLeavesPendingAuth` (CON-023); `alteredOrReplayedStateRejectedWithoutTokenExchange` (400, zero token calls - CON-021/022); `scopesEqualDocumentedMinimum` for Slack, Jira, Zoom, Google (CON-012); `keyBasedConnectorOauthStartIs400` (CON-030); `callbackNeedsSession401` (CON-031); `teamIdAndCloudIdMapToOneOrg409` (CON-027/028); `reconnectAfterDisconnect` (CON-015); `expiredTokenRefreshedBeforeJiraCall` (CON-046).
- [ ] **Step 2: Run** `-Dtest=OAuthFlowTest`; Expected: FAIL.
- [ ] **Step 3: Implement** state as 32 random bytes bound to org+admin, single use, 10 min expiry; PKCE where the provider supports it. Scope lists are constants per provider, pinned by the test.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): OAuth connect flow for Slack, Jira, Zoom, Google`

### Task 6: Inbound endpoint core

Traces: specs §3.2 (`InboundEndpoint`, `InboundDelivery`), §7.2 response codes, §10.2 idempotency; INB-001..031, CON-010/038/039, AC-6, I8, AC-34.

**Files:**
- Create: `internal/core/inbound/InboundEndpoint.java`, `InboundDelivery.java`, `InboundController.java` (`/hooks/v1/**` shared filter chain), `EndpointResolver.java`, `SignatureVerifier.java` (interface) + `HmacSha256Verifier`, `BearerVerifier`, `HeaderSecretVerifier`, `DedupStore.java`, `EndpointRateLimiter.java`, `InboundRetentionJob.java`, `EndpointRotationService.java`
- Create: `V4__inbound.sql`
- Test: `InboundEndpointApiTest`, `SignatureVerifierTest`, `InboundRetentionIT`

**Interfaces:**
- Produces: `SignatureVerifier.verify(HttpHeaders, byte[] rawBody, Secret) -> boolean` (constant time, `MessageDigest.isEqual`); `InboundHandler` (per endpoint kind): `handle(InboundEndpoint, byte[] body, HttpHeaders) -> HandlerResult` where `HandlerResult.dedupKey()` may be provider id; `InboundOutcome` = ACCEPTED, DUPLICATE, REJECTED_SIGNATURE, INVALID_PAYLOAD, FAILED. Token: >= 32 random bytes, URL-safe base64.

- [ ] **Step 1: Write failing tests.** `InboundEndpointApiTest` (generic handler stub): `validDeliveryIs202AndLogged` (INB-001), `duplicateBodyIs200WithNoSecondHandlerCall` (INB-002/004 SHA-256 key), `providerIdBeatsBodyHash` (INB-003), `unknownAndDisabledTokenBodiesIdentical404` (INB-010/011/019), `badSignatureIs401RejectedSignature` (INB-012), `signatureCheckedBeforeParse` (INB-013, parser mock never called), `malformedJsonWithValidSignatureIs400` (INB-014), `emptyBodyIs400` (INB-031), `1MBPlus1is413and1MBis202` (INB-015/022), `rate600Then429PerEndpointIsolated` (INB-016/026), `kindMismatchIs404` (INB-021), `handlerFailureStill202OutcomeFailed` (INB-029), `concurrentIdenticalPostsOneAccepted` (10 threads, INB-025), `authHeadersNotStoredInExcerpt` (SEEDED secret absent - INB-030), `excerptCappedAt64KB` (INB-023), `routesByTokenNotPayload` (INB-018), `deliveryLogPagedAdminOnlyOrgScoped` (INB-005/017/020), `dedupExpiresAfter24h` (INB-009/024 with fixed Clock). `InboundEndpointApiTest#rotation`: `oldTokenValid23h59mNot24h01m` (CON-038), `secondRotationRecordsBehaviour` (CON-039: previous-previous token invalid; document in test), `rotateIssuesNewSecretShownOnce` (CON-010). `SignatureVerifierTest`: all verifiers use constant-time compare (INB-027), token format (INB-006). `InboundRetentionIT`: `deletesOlderThan30DaysKeepsNewer` (31 d / 10 d; 30 d 1 h / 29 d 23 h - INB-007/028), `retentionPolicyEventDoesNotChangeTtl` (INB-008).
- [ ] **Step 2: Run** `-Dtest=InboundEndpointApiTest,SignatureVerifierTest,InboundRetentionIT`; Expected: FAIL.
- [ ] **Step 3: Implement** the controller so the order is: resolve token -> size check -> rate limit -> verify signature -> dedup -> parse -> hand to handler -> persist delivery. Daily `InboundRetentionJob` deletes by `receivedAt < now - 30 d`.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): inbound webhook core, dedup, rate limit, retention`

### Task 7: Alert sources and normalisation

Traces: specs §3.4 `NormalisedAlert` and fingerprint rule, §3.1 alert rows, §7.2 `/hooks/v1/alerts/{token}`; ALR-001..013, ALR-016..027, ALR-029..042, AC-5..9, FR-DEC-02, FR-CTX-03.

**Files:**
- Create: `internal/alerts/NormalisedAlert.java`, `AlertStatus.java`, `Fingerprint.java`, `AlertParser.java` (interface) + `GenericParser`, `GrafanaParser`, `AlertmanagerParser`, `SnsCloudWatchParser`, `SnsSignatureVerifier.java`, `AlertHandler.java` (adapts to `TriageIngestPort`)
- Test: `FingerprintTest`, `AlertParsersTest`, `SnsVerificationTest`, `AlertIngestApiTest`

**Interfaces:**
- Produces: `NormalisedAlert` record with the §3.4 fields; `Fingerprint.of(UUID sourceConnectionId, String title, Map<String,String> labels) -> String` = hex SHA-256 over connection id + title + labels sorted by key; `AlertParser.parse(byte[] body, Instant receivedAt) -> List<NormalisedAlert>`. Consumed by Task 8 (`ServiceHintResolver.resolve(UUID org, Map labels)`).

- [ ] **Step 1: Write failing tests.** `FingerprintTest`: `labelOrderIrrelevant` (ALR-031), `differentLabelDifferentHash` (ALR-032), `connectionIdPartOfHash` (ALR-033), `generic given fingerprint wins` (ALR-001/003). `AlertParsersTest`: `grafanaBatchSplitsWithOwnFingerprints` (ALR-004), `grafanaResolvedKeepsFingerprint` (ALR-005/AC-9), `alertmanagerThreeAlerts` (ALR-006), `alertmanagerResolvedMapsEndsAt` (ALR-007), `mixedBatchStatusesPerAlert` (ALR-030), `missingFingerprintFallsBack` (ALR-042/039), `emptyBatchGivesNoAlerts` (ALR-029), `alarmFiringOkResolved` (SNS `AlarmArn` fingerprint - ALR-008/009), `sourceUrlFromGeneratorUrl` (ALR-012), `unicodePreserved` (ALR-035), `rawPayloadCappedAt64KB` (ALR-034), `missingStartsAtUsesReceiveTime` (ALR-038), `genericMissingTitleInvalid` and `alertsNotArrayInvalid` (ALR-025/026). `SnsVerificationTest`: `certHostMustBeAmazonawsComHttpsOnly` (`evil.example.com`, `sns.amazonaws.com.evil.example.com`, `http://` rejected, cert never fetched - ALR-021/027), `tamperedMessageRejected` (ALR-020), `arnNotAllowListedRejected401` (ALR-022), `subscriptionConfirmationOnlyForAllowListedValidSignature` (WireMock `SubscribeURL` called once/never - ALR-010/023/024/AC-8), `unsubscribeConfirmationLoggedOnly` (ALR-040). `AlertIngestApiTest`: `alertmanagerBatchIsOneIngestPerAlertUnderOneSecond202` (AC-5), `wrongTokenOrSignatureNoIngest` per source (ALR-016..019, AC-6), `snsDuplicateMessageIdOneIngest` (ALR-041/AC-7), `orgComesFromEndpoint` (ALR-013), `repeatNotificationDuplicate` (ALR-036), `resolvedBeforeFiringPassedInOrder` (ALR-037).
- [ ] **Step 2: Run** `-Dtest=FingerprintTest,AlertParsersTest,SnsVerificationTest,AlertIngestApiTest`; Expected: FAIL.
- [ ] **Step 3: Implement** parsers and `SnsSignatureVerifier` (build canonical string per AWS rules; cache certs by URL; SNS ALARM -> FIRING, OK -> RESOLVED, INSUFFICIENT_DATA -> treated as FIRING-unchanged is not specified: ignore and log, see Ambiguities). Generic endpoint accepts HMAC header or bearer.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): alert sources, normalisation, fingerprints`

### Task 8: Service hint from catalog alert match rules

Traces: specs §3.4 service hint (D4), §6 (`ServiceUpdated/Archived/Restored`); SVC-001..015, AC-35.

**Files:**
- Create: `internal/alerts/ServiceHintResolver.java`, `AlertRuleCache.java`, `ServiceRuleEventListener.java`
- Test: `ServiceHintResolverTest`, `AlertRuleCacheIT`

**Interfaces:**
- Consumes: `ServiceRulesPort.rules(UUID orgId) -> List<AlertMatchRule(UUID serviceId, Map<String,String> labels)>`.
- Produces: `ServiceHintResolver.resolve(UUID orgId, Map<String,String> labels) -> HintResult(Optional<UUID> service, Set<UUID> matched)`; `AlertHandler` (Task 7) sets `serviceHint` from it and logs `matched` to the delivery log when several match.

- [ ] **Step 1: Write failing tests.** `ServiceHintResolverTest`: `oneMatchGivesService` (SVC-001), `noMatchUnset` (002), `severalMatchUnsetAndListed` (svc-api, svc-api2 - 003), `emptyLabelsUnset` (011), `allPairsRequired` (012), `caseSensitive` (013), `perAlertInBatch` (015). `AlertRuleCacheIT`: `rulesLoadedOncePerOrg` (50 alerts, one port call - 004), `serviceUpdatedArchivedRestoredReload` (005/006/007), `otherOrgEventLeavesCacheAlone` (010), `otherOrgsRulesNeverApplied` (008), `catalogDownStillIngestsWithoutHint` (014), `noLabelToServiceTableExists` (009: schema inspection).
- [ ] **Step 2: Run** `-Dtest=ServiceHintResolverTest,AlertRuleCacheIT`; Expected: FAIL.
- [ ] **Step 3: Implement** a per-org cache invalidated by an `@ApplicationModuleListener`/`@EventListener` on the three catalog events (use a port-level event type until `catalog.api` exists). Integrations stores no mapping.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): apply catalog alert match rules (D4)`

### Task 9: Delivery outbox, retries, ordering and rate limits

Traces: specs §3.2 `DeliveryJob`, §10.2; JOB-001..011, DEG-005, NFR-016, NFR-04 (pool isolation).

**Files:**
- Create: `internal/core/jobs/DeliveryJob.java`, `JobKind.java`, `JobStatus.java`, `DeliveryJobRepository.java`, `Outbox.java`, `JobWorker.java` (normal pool) and `PageWorker.java` (dedicated high-priority pool), `BackoffPolicy.java`, `JobHandler.java`, `PerKeyExecutor.java`, `ConnectionRateLimiter.java`
- Create: `V5__delivery_jobs.sql`
- Test: `BackoffPolicyTest`, `OutboxIT`

**Interfaces:**
- Produces: `Outbox.enqueue(JobKind kind, UUID orgId, UUID connectionId, String idempotencyKey, String orderingKey, Object payload) -> UUID` (returns existing id on duplicate key; returns immediately, JOB-011); `JobHandler.kind()`, `JobHandler.run(DeliveryJob) -> JobResult` (SUCCESS, RETRY(after), PERMANENT_FAILURE); `BackoffPolicy.nextDelay(int attempt, Optional<Duration> retryAfter) -> Duration`; page jobs (`PAGE_*`) never share a pool or queue with others.

- [ ] **Step 1: Write failing tests.** `BackoffPolicyTest`: `delaysDoubleFrom1sCappedAt10min` with jitter bounds (JOB-001), `retryAfterHonoured` (JOB-003), `only408And429AmongFourXxAreRetried` (JOB-004). `OutboxIT`: `deadAfter24hAndCallerNotified` (JOB-002), `survivesRestart` (JOB-005), `idempotencyKeyUnique` (JOB-006), `tokenBucketPerConnection` (JOB-007), `pageJumpsQueueAndNeverBatched` (JOB-008, PGE-029/032), `perKeySerialOrder` (JOB-009), `enqueueReturnsWithoutCallingProvider` (JOB-011), `remoteObjectCheckedBeforeCreate` (JOB-010, uses `IncidentResource` from Task 11 via a test handler), `workerExceptionDoesNotKillPool`.
- [ ] **Step 2: Run** `-Dtest=BackoffPolicyTest,OutboxIT`; Expected: FAIL.
- [ ] **Step 3: Implement** a Postgres-backed outbox claimed with `FOR UPDATE SKIP LOCKED`; per-key ordering by `orderingKey` (e.g. `incident:{id}`); `PageWorker` has its own bounded executor; policy constants from Global Constraints.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): persisted delivery outbox with retry and ordering`

### Task 10: Slack inbound, identity matching and unknown people

Traces: specs §3.5, §3.1 Slack row, §7.2 `/hooks/v1/slack/*`, `ChatPlatform` port (§4.3); SLK-001..012/015..020/022..031, UNK-001..018, IDN-001..006, AC-10, AC-13, AC-14, AC-28, FR-DEC-01, FR-ACT-01, FR-DOC-02, FR-PPL-06, FR-ADM-06.

**Files:**
- Create: `internal/slack/SlackSignatureVerifier.java`, `SlackController.java`, `SlackCommandRouter.java`, `SlackInteractionHandler.java`, `SlackEventHandler.java`, `SlackWebApi.java`, `SlackAdapter.java` (implements `ChatPlatform`), `SlackConnectorAdapter.java` (`ConnectorAdapter`)
- Create: `internal/chat/ChatPlatform.java` (port), `ChatUserResolver.java`, `internal/core/identity/ExternalIdentity.java`, `ExternalIdentityRepository.java`, `IdentityService.java`, `IdentityController.java`
- Create: `V6__identities.sql`
- Test: `SlackSignatureVerifierTest`, `SlackInboundApiTest`, `UnknownPeopleIT`, `IdentityApiTest`

**Interfaces:**
- Produces: `ChatPlatform.createChannel(ChannelSpec) -> ChannelRef`, `inviteUsers(ChannelRef, List<String>)`, `postMessage(ChannelRef, ChatMessage) -> MessageRef`, `updateMessage`, `pin(ChannelRef, MessageRef)`, `setTopic`, `archive`, `unarchive`, `postEphemeral(ChannelRef, userId, text)`, `openModal(triggerId, view)`; `IdentityService.resolve(UUID orgId, UUID connectionId, String externalUserId, Optional<UUID> incidentId, boolean mayProvision) -> ResolvedUser(UUID userId, matchedBy)` (throws `NoEmailException`, `NoAccountException`); `SlackSignatureVerifier.verify(timestamp, signature, body, signingSecret, Clock)`.
- Consumes: Task 6 inbound core (Slack uses its own verifier and `team_id` routing instead of endpoint tokens), ports `IncidentDeclarationPort`, `ActionPort`, `TimelinePort`, `ParticipantPort`, `DirectoryPort`, `PagedParticipationPort`, `IncidentAccessPort`.

- [ ] **Step 1: Write failing tests.** `SlackSignatureVerifierTest`: `acceptsWithin5Minutes` (now-120 s - SLK-012), `rejectsOlderAndFuture301s` (SLK-016/017), `badHmacRejected`. `SlackInboundApiTest`: `declareOpensModalWithin3s` (`views.open` with title+severity definitions - SLK-001/AC-10), `modalSubmitDeclaresAsMatchedUser` (SLK-002), `blankTitleReturnsFieldError` (SLK-024), `declareRejectedShowsError` (SLK-027), `actionInIncidentChannelCreatesLive` (SLK-004/AC-14, `requestId` present), `actionOutsideIncidentChannelEphemeral` and `emptyTextUsageHint` (SLK-018/025), `restrictedNonMemberCannotAct` via `canEdit=false` (SLK-028), `emojiPinOncePinsOnce` (pushpin -> one `pinMessage`; second reaction no duplicate - SLK-005/031/AC-13), `otherEmojiOrNonIncidentChannelIgnored` (SLK-022/023), `emojiRemovalUnpins` (SLK-014, assumption), `messageShortcutPins` (SLK-006), `joinLeaveForwardedAsChatChannelParticipants` (SLK-007/008), `urlVerificationEchoesChallenge` (SLK-009), `slowOwnerCallAcksUnder3sThenPostsToResponseUrl` (SLK-010), `routesByTeamId` and `unknownTeamNothingCreated` and `disconnectedWorkspaceIgnored` (SLK-011/019/020), `eventRetryDuplicateNoSecondEffect` (`X-Slack-Retry-Num`, `event_id` - SLK-030), `unknownSubcommandHelp` (SLK-026), `updateInMvpNotAvailable` (SLK-029), `badSignatureOnAllThreeEndpoints401` (SLK-015). `UnknownPeopleIT`: `unknownUserActionProvisionsOnceGrantsOnce` (`provisionPagedUser(ORG-A,new@x.test,name,INC-N)`, `grantPagedParticipation`, identity `PROVISIONED`, action created as new user - UNK-001/AC-28), `secondCommandNoNewAccount` (UNK-002), `pinAndJoinProvisionToo` (UNK-003/004), `onCallUnknownEmailReturnsNoUserIdAndNoAdminCall` (UNK-005/013/AC-27), `identityStoredWhenAccountAppears` (UNK-006), `provisioningAudited` (UNK-007), `noSeatCheck` (UNK-008), `declareOutsideIncidentChannelEphemeralNoAccount` (UNK-009), `profileWithoutEmailNoAccount` (UNK-010), `lookupsOrgScopedSharedEmailOtherOrg` (UNK-011), `provisionFailureEphemeralNoAction` (UNK-012), `concurrentFirstActionsOneAccount` (UNK-014), `restrictedChannelSameFlow` (UNK-016), `declareInsideIncidentChannelFollowsOutsideRule` (UNK-017, assumption), `matchedByEmailStoredAndAudited` (SLK-003). `IdentityApiTest`: list/manual match/one user per external user/other-org user rejected/non-admin 403 (IDN-001..005), `userDeactivatedDeletesIdentities` (IDN-006).
- [ ] **Step 2: Run** `-Dtest=SlackSignatureVerifierTest,SlackInboundApiTest,UnknownPeopleIT,IdentityApiTest`; Expected: FAIL.
- [ ] **Step 3: Implement.** Slack endpoints verify the signing secret (read via `CredentialVault`), resolve org by `team_id`, ack within 3 s and continue on a worker using `response_url`. `IdentityService` matches by profile email through `DirectoryPort.findByEmail`; provisioning is serialised per (org, externalUserId) with a unique key on `ExternalIdentity`. Add `slackAdapterImplementsChatPlatform` to the Task 1 architecture test.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): Slack inbound commands, identity matching, provisional users`

### Task 11: Incident channel lifecycle and pinned Current State

Traces: specs §3.6, §3.2 `IncidentResource`, §6 (incident/people/context/comms events), §7.1 incident endpoints; CHN-001..037, PIN-001..011, DEG-002/003, AC-11, AC-12, AC-15, AC-29..31, FR-DEC-04, FR-DEC-07, FR-CTX-02.

**Files:**
- Create: `internal/chat/IncidentResource.java`, `ResourceKind.java`, `ResourceStatus.java`, `IncidentResourceRepository.java`, `IncidentChannelService.java`, `ChannelArchiveScheduler.java`, `PinnedStateRenderer.java`, `PinnedStateSyncer.java` (2 s coalescing), `IncidentEventListener.java`, `IncidentIntegrationsController.java`
- Create: `V7__incident_resources.sql`
- Test: `IncidentChannelLifecycleIT`, `PinnedStateIT`, `IncidentIntegrationsApiTest`

**Interfaces:**
- Consumes: `ChatPlatform` (Task 10), `Outbox` (Task 9), ports `IncidentLinkPort`, `IncidentMembersPort`, `CurrentStatePort`, `CadencePort`, `RoleAssignmentPort`, `PagingPort.list`.
- Produces: `IncidentChannelService.onDeclared/onVisibilityChanged/onStateChanged/onMemberAdded/onMemberRemoved`; `IncidentResource` creation idempotent on `(incidentId, kind)`; `IncidentResourceStatusChanged` (Task 19). `GET /incidents/{incidentId}/integrations`, `POST .../resources/{kind}/retry`.

- [ ] **Step 1: Write failing tests.** `IncidentChannelLifecycleIT`: `normalGetsPublicChannelTopicInviteAndLink` (CHN-001, AC-11), `restrictedPrivateMembersOnly` (CHN-002/020), `memberAddedRemovedWhileRestricted` (CHN-003/004), `restrictedToNormalStaysPrivate` and `trimmingStopsInvitesContinue` (CHN-005/006, AC-29), `normalToRestrictedMovesDiscussion` (new private channel, pointer text "This incident is now restricted; discussion moved", old archived, resource points at new id, pins recreated, `setLink` updated - CHN-007/AC-30), `l3ThenB7` and `archiveOfOldChannelFails` (CHN-032/033), `archiveSevenDaysAfterClosedByDefault` (CHN-008), `reopenBeforeArchiveCancels` / `reopenAfterArchiveUnarchives` (CHN-009/010/029/030), `zeroDaysArchivesAtOnce` and `ninetyIsMax` (CHN-011/012), `archiveDelayChangeAfterClosedKeepsExistingArchiveAt` (CHN-031, record), `duplicateDeclaredOneChannel` (CHN-026), `roleEventsInviteAndUpdatePin` / `pagedAndParticipantsInvited` (CHN-013/014/015), `stateSeverityDetailsUpdateTopic` (CHN-016/037), `channelNamePatternAndCollisionSuffix` (CHN-019/028), `memberEventBeforeChannelExistsApplied` (CHN-034), `unresolvableSlackUserSkipped` (CHN-036), `restrictedNeverToCompanyChannel` (CHN-027), `restrictedClosedIncidentArchives` (CHN-035). `PinnedStateIT`: `stateChangeUpdatesPin` (PIN-001), `contentHasStateRolesNextUpdate` (PIN-002/003), `updatesCoalescedFor2s` and `twoUpdates2_5sApartBoth` (PIN-004/011), `latestWins` (PIN-008), `atMostOnePinned` (PIN-006), `noChannelNoop` (PIN-007), `slackDownQueuedLatestStateOnRecovery` (PIN-009, DEG-002/AC-15), `failedAfter24hWithRetry` (DEG-003), `manuallyDeletedPinRecreated` (PIN-010), `recreatedAfterL3` (PIN-005). `IncidentIntegrationsApiTest`: view returns link/status/`private`/`archiveAt` (CHN-017), restricted non-member 404 (CHN-021), retry only by responder with `canEdit` (CHN-018/022/023), retry non-FAILED 409 and unknown kind 400 (CHN-024/025).
- [ ] **Step 2: Run** `-Dtest=IncidentChannelLifecycleIT,PinnedStateIT,IncidentIntegrationsApiTest`; Expected: FAIL.
- [ ] **Step 3: Implement** listeners on the consumed events (event types from a port-level event package until owners publish theirs); every Slack action is an `Outbox` job keyed `channel:{incidentId}` / `pin:{incidentId}` with ordering key `incident:{incidentId}`; `ChannelArchiveScheduler` polls `archiveAt <= now`.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): incident channel lifecycle and pinned Current State`

### Task 12: Comms SPIs (channel publishing, notifications, DM)

Traces: specs §4.1 `StakeholderChannelPublisher`, `NotificationSender`; CMS-001..014, FR-COM-01.

**Files:**
- Create: `internal/chat/SlackChannelPublisher.java`, `internal/chat/NotificationSenderImpl.java` (EMAIL via Task 15, CHAT_DM via Slack, SMS via Task 14)
- Test: `CommsSpiContractTest`

**Interfaces:**
- Produces: beans implementing the owner SPIs, declared as ports until `comms.api.spi` exists: `StakeholderChannelPublisher.postToIncidentChannel/postToBroadcastChannel/isChannelRefValid -> DeliveryReceipt`; `NotificationSender.send(Recipient, NotificationChannel, Message) -> DeliveryReceipt`.

- [ ] **Step 1: Write failing tests** `CommsSpiContractTest` (WireMock Slack): `postsToIncidentAndCompanyChannel` (CMS-001/002), `channelRefValidation` (CMS-003), `emailQueuedViaOutbox` and `smsQueued` (CMS-004/006), `dmWithoutSlackIdentityReturnsFailedReceipt` (CMS-011), `chatDm` (CMS-005), `perIncidentOrderPreserved` (CMS-007), `restrictedNeverPostedToCompanyChannel` safety net (CMS-009), `slackDownRetriedThenDeliveredInOrder` (CMS-010/013), `slack429HonoursRetryAfter` (CMS-012), `longUnicodeMessageSplit` (CMS-014).
- [ ] **Step 2: Run** `-Dtest=CommsSpiContractTest`; Expected: FAIL.
- [ ] **Step 3: Implement** beans over `ChatPlatform` and `Outbox`.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): comms channel and notification SPIs`

### Task 13: On-call tools

Traces: specs §3.1 on-call rows, §4.1 `OnCallProvider`, §7.2 `/hooks/v1/oncall/{token}`, §10.1; ONC-001..028 (MVP), AC-18, AC-19, AC-27, FR-PPL-03, FR-PPL-04.

**Files:**
- Create: `internal/oncall/PagerDutyProvider.java`, `OpsgenieProvider.java`, `GrafanaOnCallProvider.java`, `OnCallHandler.java` (inbound acks), `PagerDutySignatureVerifier.java`, `OnCallRemoteObjects.java`
- Test: `OnCallProvidersContractTest`, `OnCallWebhookApiTest`

**Interfaces:**
- Produces: one `OnCallProvider` bean per tool: `tool()`, `isConnected(UUID org)`, `currentOnCall(UUID org, String ref) -> List<OnCallResponder(name, email, Optional<UUID> userId)>` (<= 3 s), `trigger(UUID org, String ref, String msg) -> TriggerResult`, `resolve(UUID org, String providerRef)`. Ack callbacks call `PagingPort.recordProviderAck(providerRef, userId?, at)`.

- [ ] **Step 1: Write failing tests.** `OnCallProvidersContractTest`: `pagerDutyCurrentOnCall` / `opsgenieEuBaseUrl` / `grafanaOnCallInstanceUrl` (ONC-001/002/003/025), `triggerAndResolve` (ONC-004/005), `unknownEmailReturnedWithoutUserId` and `identityStoredLater` (ONC-… UNK-005/006), `emailCaseInsensitive` (ONC-028), `severalLayers` (ONC-023), `beansPerToolAndIsConnectedFalseWhenNotActive` (ONC-009/018), `lookupFailsWithin3sOnOutage` (stub 30 s delay, ONC-013/024/AC-19), `triggerFailureReportedFast` (ONC-014), `401OnLookupMovesNeedsReauth` (ONC-020), `openCircuitFailsImmediately` (ONC-027), `remoteObjectsForPicker` (ONC-010). `OnCallWebhookApiTest`: `pagerDutyAckCallsRecordProviderAckOnce` (ONC-006/AC-18), `opsgenieAndGrafanaAck` (ONC-007/008), `badSignatureOrHeaderSecret401` (ONC-015/017), `unknownPageLoggedNoCall` (ONC-016), `redeliveryDuplicate200` (ONC-021), `ackThenResolve` (ONC-022), `multipleSignatureValuesAnyValid` (ONC-026).
- [ ] **Step 2: Run** `-Dtest=OnCallProvidersContractTest,OnCallWebhookApiTest`; Expected: FAIL.
- [ ] **Step 3: Implement** with a 3 s client timeout and the Task 3 breaker; integrations never creates accounts here.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): PagerDuty, Opsgenie, Grafana OnCall providers`

### Task 14: Direct paging (push, SMS, voice, Slack DM), ack links and web-push registrations

Traces: specs §4.1 `DirectPageChannel`, §3.2 `PushSubscription`, §7.1 push endpoints, §7.2 paging/ack paths, I1/I2/I3, NFR-04; PGE-001..032, PSH-001..018, AC-16, AC-17, AC-20, AC-36, AC-37, FR-PPL-04.

**Files:**
- Create: `internal/paging/DirectPageChannelImpl.java` (one bean per `PUSH`, `SMS`, `VOICE`, `SLACK`), `PageMessageFormatter.java`, `SmsVoiceGateway.java` + `MainVendorAdapter`, `FailoverVendorAdapter`, `WebPushSender.java` (VAPID), `AckLinkService.java`, `AckController.java`, `PagingStatusController.java`, `PushSubscription.java`, `PushSubscriptionController.java`, `V8__push_subscriptions.sql`
- Test: `PageDeliveryContractTest`, `AckLinkApiTest`, `PushRegistrationApiTest`, `PageFormatterTest`

**Interfaces:**
- Produces: `DirectPageChannel.channel() -> PageChannel`, `isAvailable(UUID org)`, `deliver(UUID org, ContactMethod, PageMessage, AckLink) -> DeliveryResult` (<= 3 s; one vendor failover inside the budget, then failure); `AckLinkService.issue(pageId, channel) -> String` (signed single-use, 1 h expiry); `PageMessageFormatter.format(PageMessage) -> String` (restricted: "Restricted incident (SEVn) - open Firebreak", no title).
- Page jobs use `PageWorker` (Task 9) and idempotency key `page:{pageId}:{channel}:{attempt}`.

- [ ] **Step 1: Write failing tests.** `PageFormatterTest`: `restrictedTextHasNoTitle` for SMS, voice, push (PGE-012/AC-20). `PageDeliveryContractTest`: `pushSmsVoiceSlackDmDelivered` (PGE-001..004), `smsFailsOverToSecondVendorWithin3s` and `voiceFailover` (PGE-005/006/AC-36), `bothVendorsFailReturnsFailure` (PGE-017), `failoverOnlyOnce` (PGE-031), `pushProviderFailureReturnsFailedResultWithin3s` (PGE-016/AC-17), `slackDownFailsFast` (PGE-018), `lateFailureViaRecordDeliveryStatus` (PGE-025), `noSubscriptionsFails` (PGE-024), `isAvailablePerChannel` (PGE-015), `idempotencyKeyFormat` and `retryAttemptKey` (PGE-014/030), `pagesOnDedicatedPoolNeverBatched` (PGE-013/029/032), `statusCallbackSignedUnknownJobDuplicate` (PGE-010/022/027/028), `voiceKeypressAcks` (PGE-009). `AckLinkApiTest`: `getShowsConfirmNeverAcks` (PGE-007/023), `postAcknowledgesOnce` (PGE-008/020), `expiredTamperedUsed404or410` (PGE-019/021, 1 h boundary PGE-026), `slackDmButtonAcks` (PGE-011). `PushRegistrationApiTest`: `vapidKeyPublic` (PSH-001), `registerListRemoveOwnOnly` (PSH-002..005/012), `manyPerUser` (PSH-003), `invalidBodyRejected` for missing keys, non-HTTPS endpoint, phone number in body (PSH-010/011/014), `reRegisterUpserts` (PSH-015), `410And404DeleteButTransient429DoesNot` (PSH-006/007/017/AC-37), `userDeactivatedDeletes` (PSH-008), `noPhoneNumberColumns` (PSH-009), `lastSuccessAtUpdated` (PSH-016), `unauthenticated401` (PSH-013). `PageDeliveryContractTest#platformAccountsNeedNoConnection` (CAT-005).
- [ ] **Step 2: Run** `-Dtest=PageFormatterTest,PageDeliveryContractTest,AckLinkApiTest,PushRegistrationApiTest`; Expected: FAIL.
- [ ] **Step 3: Implement.** Vendor adapters behind `SmsVoiceGateway` so vendor names are config only (I1); web-push payloads encrypted per RFC 8291; ack tokens HMAC-signed with a platform key.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): direct paging, ack links, web push registrations`

### Task 15: Email delivery, auth emails and admin notices

Traces: specs §4.1 (`StatusEmailSender`, `NotificationSender` EMAIL, `AuthEmailSender`), §7.2 email events; EML-001..013 (MVP), AUT-001..005, AC-22, AC-40, FR-COM-04b, FR-COM-01.

**Files:**
- Create: `internal/email/EmailGateway.java` + `TransactionalEmailAdapter`, `EmailJobHandler.java`, `StatusEmailSenderImpl.java`, `AuthEmailSenderImpl.java`, `EmailEventController.java` (bounces/complaints), `EmailSignatureVerifier.java`
- Test: `EmailDeliveryContractTest`, `EmailEventsApiTest`

**Interfaces:**
- Produces: `StatusEmailSender.send(StatusEmail)` (adds `List-Unsubscribe` + `List-Unsubscribe-Post: List-Unsubscribe=One-Click`); `AuthEmailSender.sendInvite/sendPasswordReset/sendLoginLink(UUID org, UUID userId, String email, String link, Optional<UUID> incidentId)` enqueued at highest non-page priority; bounce/complaint events call `SubscriberDeliveryFeedbackPort.record(subscriberId, providerMessageId, kind)` (idempotent per provider message id).

- [ ] **Step 1: Write failing tests.** `EmailDeliveryContractTest`: `statusEmailsCarryUnsubscribeHeaders` (EML-001/006/AC-22), `internalUpdateEmails` (EML-005), `loginLinkQueuesOneJobAndReturnsAtOnce` (AUT-001/AC-40), `providerDownRetriedAndCallerNotBlocked` (EML-009/AUT-002), `permanent4xxNotRetried` (EML-010), `authEmailsAheadOfBulk` (AUT-004), `linkNeverLogged` (AUT-005), `inviteAndReset` (AUT-003), `idnRecipientEncoded` (EML-012), `jobIdempotent` (EML-013). `EmailEventsApiTest`: `bounceAndComplaintMatchedBySubscriberId` (EML-002/003), `feedbackIdempotentPerMessageId` (EML-004), `badSignature401` (EML-008), `nonStatusEmailBounceLoggedOnly` (EML-011).
- [ ] **Step 2: Run** `-Dtest=EmailDeliveryContractTest,EmailEventsApiTest`; Expected: FAIL.
- [ ] **Step 3: Implement** on `Outbox` (kind EMAIL); `EmailGateway` hides the provider.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): transactional email and auth email SPIs`

### Task 16: Video bridges and billing provider

Traces: specs §3.1 Zoom/Meet/billing rows, §3.2 `IncidentResource` (VIDEO_BRIDGE), §4.1 `BillingProvider`, §7.2 billing events, §10.1 video row; VID-001..011, BIL-001..008, AC-25, AC-41, FR-DEC-04, decision A1.

**Files:**
- Create: `internal/video/VideoBridgeService.java`, `ZoomClient.java`, `GoogleMeetClient.java`, `VideoSettings.java`; `internal/billing/BillingProviderImpl.java`, `BillingEventController.java`, `BillingSignatureVerifier.java`
- Test: `VideoBridgeIT`, `BillingApiTest`

**Interfaces:**
- Consumes: `IncidentResource` (Task 11), `IncidentLinkPort.setLink`, `SubscriptionSyncPort.applySubscription`.
- Produces: `BillingProvider.checkoutUrl/portalUrl` (sync), `requestSeatQuantity/requestPlanChange` (outbox); `VideoBridgeService.onDeclared(UUID incidentId)`.

- [ ] **Step 1: Write failing tests.** `VideoBridgeIT`: `zoomMeetingCreatedAndLinked` (VID-001/AC-25), `meetAsDefault` and `defaultWhenBothConnected` (VID-002/003), `providerDownUsesFallbackUrl` (VID-004), `noFallbackFailedThenRetryWorks` (VID-005/006), `duplicateDeclaredOneBridge` (VID-007), `zoom401NeedsReauth` (VID-008), `noConnectorNoResource` (VID-009), `timeoutAfterCreateRecordsDuplicateRisk` (VID-010), `restrictedMeetingTopicHasNoTitle` (VID-011). `BillingApiTest`: `urlsFromProvider` (BIL-001), `seatAndPlanChangeViaOutboxRetried` (BIL-002/006), `signedSeatWebhookCallsApplySubscriptionOnce` (BIL-003/AC-41), `duplicateWebhook200` (BIL-004), `badSignature401NoAdminCall` (BIL-005), `unknownCustomerLoggedNoCall` and `outOfOrderLeftToAdmin` (BIL-007/008).
- [ ] **Step 2: Run** `-Dtest=VideoBridgeIT,BillingApiTest`; Expected: FAIL.
- [ ] **Step 3: Implement** both; provider is behind an adapter (Stripe Billing as first implementation per A1).
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): video bridges and billing provider`

### Task 17: Jira Cloud two-way sync

Traces: specs §3.2 `SyncLink`, §3.4 `ExternalIssueChange`, §4.1 `IssueTracker`, §7.2 `/hooks/v1/issues/{token}`, §10.2 conflict rules (I7); JIR-001..031 (MVP), AC-21, AC-33, FR-ACT-05.

**Files:**
- Create: `internal/issues/JiraIssueTracker.java`, `JiraClient.java`, `JiraWebhookHandler.java`, `JiraFieldMapper.java`, `JiraSettings.java` (status/priority mapping, `syncRestricted` default false), `SyncLink.java`, `SyncLinkRepository.java`, `ConflictResolver.java`, `V9__sync_links.sql`
- Test: `JiraIssueTrackerContractTest`, `ConflictResolverTest`, `JiraSyncIT`

**Interfaces:**
- Produces: `IssueTracker.type() -> TrackerType.JIRA`, `isConnected(UUID org)`, `create(UUID org, FollowUpIssue) -> RemoteIssue`, `fetch(UUID org, String key) -> RemoteIssue` (unknown key -> error), `update(UUID org, String key, FieldChanges) -> RemoteIssue`; `ConflictResolver.merge(FieldState local, FieldState remote) -> Merged` per-field last-writer-wins by timestamp; unique `SyncLink(localType, localId, connectionId)`; issues carry Firebreak id property.

- [ ] **Step 1: Write failing tests.** `ConflictResolverTest`: `perFieldLastWriterWins` (JIR-010), `outOfOrderWebhooksIgnoreOlder` (JIR-026), `echoOfOwnUpdateIgnored` (`remoteVersion == lastPushedVersion` - JIR-004). `JiraIssueTrackerContractTest`: `createSendsMappedFieldsAndProperty` (JIR-001), `updatePushesMappedFields` (JIR-005), `fetchByKey` (JIR-006), `typeAndIsConnected` (JIR-013), `validation400NotRetried` (JIR-020), `429HonoursRetryAfter` (JIR-024). `JiraSyncIT`: `retriedCreateAfterTimeoutMakesOneIssue` (finds issue by Firebreak property - JIR-002/AC-21), `statusChangeReachesActionsAndNoEcho` (JIR-003), `linkExistingByKeySetsPropertyNoNewIssue` and `linkedStatusFlowsBack` (JIR-007/008/AC-33), `unknownKeyError` and `keyFromOtherSiteRejected` (JIR-016/021), `remoteDeleteCallsRemoteIssueDeleted` (JIR-009), `issueWithoutLinkIgnored` (JIR-018), `restrictedSyncOffByDefaultAndOnWhenEnabled` and `noBackfillAfterRestrictedToNormal` (JIR-012/019/031), `jiraDownQueuedInOrder` (JIR-023), `differentFieldsConcurrentMerge` (JIR-011), `oneLinkPerLocal` and `keyAlreadyLinked409` (JIR-027/030), `unmappedStatusSkippedAndLogged` and `unmatchedAssigneeSkipped` (JIR-028/029), bad HMAC 401 and redelivery 200 (JIR-017/025).
- [ ] **Step 2: Run** `-Dtest=ConflictResolverTest,JiraIssueTrackerContractTest,JiraSyncIT`; Expected: FAIL.
- [ ] **Step 3: Implement** with `Outbox` kind ISSUE_SYNC (ordering key `action:{id}`); remote changes go to `ExternalIssueSyncPort`; Jira Cloud only (`api.atlassian.com` via cloud id).
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): Jira Cloud two-way follow-up sync`

### Task 18: Outbound webhooks and SSRF guard

Traces: specs §3.2 `OutboundWebhook`, §7.1 webhooks, §7.3, §10.2 webhook health; OWH-001..034 (MVP), AC-23, AC-24, NFR-011, FR-DEC-07.

**Files:**
- Create: `internal/webhooks/OutboundWebhook.java`, `WebhookController.java`, `WebhookDispatcher.java`, `WebhookSigner.java`, `SsrfGuard.java`, `WebhookEventListener.java`, `WebhookDeliveryAttempt.java`, `V10__outbound_webhooks.sql`
- Test: `SsrfGuardTest`, `WebhookSignerTest`, `OutboundWebhookIT`, `WebhookApiTest`

**Interfaces:**
- Produces: `SsrfGuard.check(URI) -> void` (HTTPS only; every resolved address public; also validates redirect targets; used at create and send time); `WebhookSigner.sign(long timestamp, byte[] body, byte[] secret) -> String` = hex HMAC-SHA256 of `timestamp + "." + body`; headers `X-Firebreak-Event` (`incident.declared.v1`...), `X-Firebreak-Delivery`, `X-Firebreak-Timestamp`, `X-Firebreak-Signature`; body `{id, type, orgId, occurredAt, data}`.

- [ ] **Step 1: Write failing tests.** `SsrfGuardTest`: `rejectsPrivateLoopbackLinkLocalIpv6AndObfuscated` (`127.1`, `0x7f000001`, `::ffff:10.0.0.1`, `169.254.169.254` - OWH-017/032), `rejectsHttp` (OWH-020), `rejectsRedirectToPrivate` (OWH-019), `rejectsDnsRebindingAtSendTime` (OWH-018/AC-24). `WebhookSignerTest`: signature over `timestamp.body` (OWH-002). `OutboundWebhookIT`: `allMvpEventTypesEnvelope` (OWH-003/004/005), `eventTypeFilter` (006), `500RetriedWithBackoff` and `408And429RetriedFourXxNot` (007/022/028/AC-23), `timeoutIsFailure` (029), `restrictedExcludedUnlessIncluded` and `becomesRestrictedMidLife` (008/009/034), `disabledAfter50FailuresOver24hOnly` (013/023/024 with boundaries; `OutboundWebhookDisabled` published), `successResetsCounter` (014), `disabledWebhookSkipped` (025), `retryHorizon` (030), `sourceEventRedeliveredOneDelivery` (031). `WebhookApiTest`: create/update/delete/test ping/attempts/redeliver (001/010/011/012/015/033), `secretShownOnceNeverReturned` (026), `responderForbidden` (021), `crossOrg404` (027).
- [ ] **Step 2: Run** `-Dtest=SsrfGuardTest,WebhookSignerTest,OutboundWebhookIT,WebhookApiTest`; Expected: FAIL.
- [ ] **Step 3: Implement** `SsrfGuard` by resolving DNS itself and connecting to the vetted IP (not re-resolving); disable automatic redirects, validate each hop.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): signed outbound webhooks with SSRF guard`

### Task 19: Status page publishing SPIs

Traces: specs §4.1 `StaticSiteStore`, `SiteHosting`, §10 NFR-08a, §10.1 CDN row; STP-001/002/004/009/010, AC-22 (email part in Task 15).

**Files:**
- Create: `internal/cdn/StaticSiteStoreImpl.java`, `SiteHostingImpl.java`, `CdnGateway.java` + adapter, `CdnPublishHandler.java`
- Test: `StatusPageSpiContractTest`

**Interfaces:**
- Produces: `StaticSiteStore.put/delete/purge`; `SiteHosting.bindSubdomain/unbind` (custom-domain methods return "not available" in MVP); jobs `CDN_PUBLISH` retried without removing last published files.

- [ ] **Step 1: Write failing tests** `StatusPageSpiContractTest`: `putDeletePurge` (STP-001), `bindSubdomain` and `subdomainTakenReturnsConflictResult` (STP-002/009), `publishFailureRetriedAndLastFilesKept` (STP-004/NFR-08a), `statusEmailViaOutbox` (STP-010), `worksWithoutPerOrgConnection` (CAT-005).
- [ ] **Step 2: Run** `-Dtest=StatusPageSpiContractTest`; Expected: FAIL.
- [ ] **Step 3: Implement** over an object-store/CDN gateway on `Outbox`.
- [ ] **Step 4: Run**; Expected: PASS.
- [ ] **Step 5: Commit** `feat(integrations): status page static site and hosting SPIs`

### Task 20: Published events, health query, audit and degraded-mode verification

Traces: specs §4.3, §5, §10.1; EVT-001..008, HLT-008/010/018/019, DEG-001/004/006, ARC-005/006, NFR-017, AC-4.

**Files:**
- Create: `api/IntegrationHealthQuery.java`, `api/events/ConnectionCreated.java`, `ConnectionStatusChanged.java`, `ConnectionDisconnected.java`, `IncidentResourceStatusChanged.java` (implements `IncidentEvent`, actor `SystemActor("integrations")`), `OutboundWebhookDisabled.java`; `internal/core/health/IntegrationHealthQueryImpl.java`, `HealthController.java` (`GET /integrations/health`)
- Modify: replace the placeholders from Tasks 3, 11, 18 with these records
- Test: `PublishedEventsContractTest`, `HealthApiTest`, `DegradedModeIT`, extend `IntegrationsArchitectureTest`

**Interfaces:**
- Produces: events exactly as §5 (fields in the spec table, each implements `DomainEvent`, has unique `eventId` and `orgId`); `IntegrationHealthQuery.summary(UUID orgId) -> List<ConnectionHealthSummary(name, status)>`.

- [ ] **Step 1: Write failing tests.** `PublishedEventsContractTest` (Spring Modulith `PublishedEvents`): each event has the §5 fields and audience (EVT-001..005), `AuditEvent` for connections, credentials (no values), endpoints, identities, webhooks (EVT-006/NFR-017), org-scoped and unique ids (EVT-007/008), `IncidentResourceStatusChanged` includes ARCHIVED and is restricted-member-only. `HealthApiTest`: any user reads name+status only (HLT-008), 401 anonymous (HLT-018), org-scoped (HLT-019), `IntegrationHealthQuery` matches statuses (HLT-010). `DegradedModeIT`: `slackDownPageFailsFastToNextChannel` (DEG-004), `docsChangesCdnQueued` (DEG-006), `coreCallsNeverWaitOnThirdParty` (DEG-005, stub 30 s delays on every provider, owner-facing calls return per budget), every MVP SPI has a bean and the three non-implemented SPIs have none (ARC-005/006).
- [ ] **Step 2: Run** `-Dtest=PublishedEventsContractTest,HealthApiTest,DegradedModeIT,IntegrationsArchitectureTest`; Expected: FAIL.
- [ ] **Step 3: Implement** the records and query; wire `ConnectionStatusChanged` etc. via `ApplicationEventPublisher`.
- [ ] **Step 4: Run** `backend\mvnw.cmd verify`; Expected: BUILD SUCCESS (including `firebreak-app` `ModuleStructureTest`).
- [ ] **Step 5: Commit** `feat(integrations): public events, health query, degraded-mode checks`

### Task 21: Frontend `features/integrations`

Traces: specs §8; UI-001..017 (MVP), HLT-006 banner, DEG-007, AC-4.

**Files:**
- Modify: `frontend/apps/web/src/features/integrations/IntegrationsPage.tsx`, `index.ts`
- Create under `frontend/apps/web/src/features/integrations/`: `api.ts`, `ConnectorCard.tsx`, `ConnectDialog.tsx`, `ConnectionDetailPage.tsx`, `SlackSettingsForm.tsx`, `AlertSourceSetup.tsx`, `OnCallSettingsForm.tsx`, `VideoSettingsForm.tsx`, `JiraSettingsForm.tsx`, `DeliveryLog.tsx`, `IdentityMappingTable.tsx`, `HealthPanel.tsx`, `DisconnectDialog.tsx`, `WebhooksPage.tsx`, `WebhookForm.tsx`, `WebhookDeliveryLog.tsx`, `IntegrationHealthBanner.tsx`, `IncidentIntegrationsPanel.tsx`, `RemoteObjectPicker.tsx`, `PushOptIn.tsx`
- Test: co-located `*.test.tsx` (Vitest + React Testing Library)

**Interfaces:**
- Consumes: REST from Tasks 4, 6, 10, 11, 14, 18, 20. Produces `index.ts` exports only `IntegrationHealthBanner`, `IncidentIntegrationsPanel`, `RemoteObjectPicker`, `PushOptIn`, plus the page entry (UI-017).

- [ ] **Step 1: Write failing component tests** (mock `api.ts`): `IntegrationsPage` groups by category with status badges and shows v1 items as "coming later" (UI-001); non-admins read-only (UI-002); `ConnectDialog` runs the test before save and starts OAuth redirect (UI-003/004); `AlertSourceSetup` shows endpoint URL with copy and secret once (UI-005); `SlackSettingsForm` default 7 days, rejects 91 (UI-006); `JiraSettingsForm` status/priority mapping and restricted-sync toggle off by default (UI-007); `DisconnectDialog` enables confirm only when the typed name matches (UI-009); `HealthPanel` "Test now" (UI-010); `DeliveryLog`/`IdentityMappingTable` show `PROVISIONED` (UI-011); `WebhooksPage` secret shown once, test, redeliver (UI-012); `IntegrationHealthBanner` appears on DOWN/NEEDS_REAUTH and names what still works (UI-013, DEG-007); `IncidentIntegrationsPanel` shows link, status, Retry, private-channel note and "archives on <date>" (UI-014); `RemoteObjectPicker` (UI-015); `PushOptIn` registers a browser and lists it, no phone field (UI-016); `index.ts` exports only the four shared components (UI-017).
- [ ] **Step 2: Run** `npm --prefix frontend run test -w apps/web -- features/integrations`; Expected: FAIL.
- [ ] **Step 3: Implement** components and `api.ts`; subscribe to `ConnectionStatusChanged` and `IncidentResourceStatusChanged` through the app real-time channel (hook provided by the app shell; stub behind an interface if absent).
- [ ] **Step 4: Run** the same test command plus `npm --prefix frontend run build`; Expected: PASS / build succeeds.
- [ ] **Step 5: Commit** `feat(web): integrations admin UI and shared components`

### Task 22: Non-functional verification

Traces: specs §10, §12; NFR-001..022 (MVP-relevant: 001..008, 010..014, 016..019, 021, 022), AC-2, AC-16.

**Files:**
- Test: `src/test/java/com/firebreak/integrations/nfr/SecretLeakageScanTest.java`, `PagingLatencyTest.java`, `IngestThroughputTest.java`, `PrivacyOfRestrictedIncidentsTest.java`, `SecurityChecksTest.java`

**Interfaces:**
- Consumes everything above; no new production code beyond fixes the tests expose.

- [ ] **Step 1: Write the tests.** `SecretLeakageScanTest`: run Tasks 4-18 flows with `SEEDED-SECRET-7f3a9c`, grep all responses, captured logs, `AuditEvent`s, `InboundDelivery` rows (NFR-008/AC-2); `PagingLatencyTest`: 100 concurrent pages, p99 <= 3 s with WireMock latency and with background load that must not delay pages (NFR-001/002/003, AC-16); `IngestThroughputTest`: 100 alerts/s per org sustained, 202 under 1 s at nominal load (NFR-004/005); `PrivacyOfRestrictedIncidentsTest`: no title in pages, webhooks, meetings, company channel (NFR-021); `SecurityChecksTest`: TLS-only outbound clients, constant-time compare, SSRF, OWASP header checks on `/hooks/v1` (NFR-009..012); outbox durability and audit completeness (NFR-016/017); retention (NFR-018); `page_dispatch_latency_seconds`, job lag and error-rate metrics exposed (NFR-019).
- [ ] **Step 2: Run** `backend\mvnw.cmd -pl firebreak-integrations verify -Pnfr` (tag NFR tests; define the profile in the module pom if absent); Expected: failures point at real gaps.
- [ ] **Step 3: Fix** each failure in the owning package (no spec changes).
- [ ] **Step 4: Run** the same command and `backend\mvnw.cmd verify`; Expected: PASS / BUILD SUCCESS.
- [ ] **Step 5: Commit** `test(integrations): non-functional verification`

---

## Self-review

- Spec coverage: §3.1-3.6 -> Tasks 2-3, 6-8, 10-11, 14-17; §4.1 SPIs -> Tasks 12-19 (one bean per MVP SPI, ARC-005); §4.2 -> ports in Task 1; §5 -> Task 20; §6 -> Tasks 8, 11, 14, 18; §7.1 -> Tasks 4-6, 10, 11, 14, 18, 20; §7.2 -> Tasks 6, 7, 10, 13-17; §7.3 -> Task 18; §8 -> Task 21; §10/§12 -> Tasks 20, 22. Acceptance criteria 1-41 are each covered by a task trace (AC-1..4: 4, 5, 3; 5-9: 7; 10-15: 10, 11; 16-20: 13, 14; 21-25: 15-18; 26-41: 4, 10, 11, 14, 17, 6, 8, 16, 15). v1/Later AC (38, 39, 42) intentionally excluded.
- Type consistency: `Outbox.enqueue` (Task 9) used in Tasks 11, 12, 14-19; `ChatPlatform` (Task 10) used in 11, 12; `CredentialVault.use` (Task 2) used in 4, 5, 10, 13-18; events defined in Task 20 replace placeholders created in Tasks 3, 11, 18.
- Proportion: tests/signatures/values only, no method bodies except the algorithm descriptions.

## Ambiguities and risks to confirm before starting

- Owner `api` packages and most `common` types do not exist; the plan uses `internal.ports` and `internal.core.shim` that are swapped for the real types later. Confirm that this is preferred over waiting for owners, and who adds Maven dependencies on owner modules (spec §9 allows them; scaffold spec limits to `common` for now).
- No database in `firebreak-app`: the plan adds JPA/Flyway to this module; shared Flyway location ownership and an `app` datasource config need an owner (migration folder `db/migration/integrations` assumed).
- Production KMS, SMS/voice, email, billing and CDN vendors are unnamed (decision I1); only adapters and local/test implementations are planned.
- Test.md Gaps section items (generic webhook schema, SNS INSUFFICIENT_DATA mapping, DEGRADED->ACTIVE rule, match-rule semantics, rotation of two tokens) are implemented using the assumptions recorded in `test.md` section 7; spec decision-ID collisions (D3/D4) follow the spec's meaning.
