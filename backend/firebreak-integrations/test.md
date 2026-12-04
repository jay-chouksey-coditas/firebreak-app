# firebreak-integrations — Test Plan

**Module:** `firebreak-integrations` (`com.firebreak.integrations`) **Source:** `specs.md` (module), `requirement.md` v0.3 **Status:** Draft **Date:** 2026-12-03

Supporting sources: `backend/firebreak-common/specs.md` (ApiError, exception → HTTP mapping, events, `RequestContext`, `Actor`), `backend/firebreak-app/specs.md` (exception mapping 404 / 403 / 409 / 400), `docs/open-questions.md` (decision IDs A*, B*, D*, E*, I*, L*).

---

## 1. Scope and approach

### 1.1 Under test

- Connection, credential, endpoint and health core: `Connection`, `CredentialRef`, `InboundEndpoint`, `InboundDelivery`, `ExternalIdentity`, `PushSubscription`, `IncidentResource`, `SyncLink`, `DeliveryJob`, `OutboundWebhook`, `ConnectorHealth` (spec §3.2), status machine (§3.3).
- Inbound `/hooks/v1` endpoints: verification, normalisation, fingerprinting, dedup, response codes, rate limits, delivery log, 30-day payload retention (§3.4, §7.2, §10.2, decision I8).
- Every SPI the module implements (§4.1) and every owner api it calls (§4.2), tested at the boundary only.
- Slack chat flows (`ChatPlatform` port): slash commands, modals, events, channel lifecycle (§3.6), pinned "Current State", pin-to-timeline, unknown people (§3.5).
- Paging delivery (push / SMS / voice / Slack DM), ack links, on-call providers, email, video, Jira two-way sync, outbound webhooks, status page CDN/hosting, billing provider, auth emails.
- Events published (§5) and consumed (§6); connector-management REST API (§7.1); outbound webhook format (§7.3); frontend `features/integrations` (§8); NFRs (§10); acceptance criteria (§12).
- v1 and Later items are included and tagged **[v1]** / **[Later]**; untagged tests are MVP.

### 1.2 Out of scope

- Behaviour owned by other modules: alert grouping / triage (`incident`), who to page and escalation rules (`people`), follow-up data (`actions`), message content / cadence (`comms`), status page rendering and subscriber records (`statuspage`), alert match rule storage (`catalog`), phone numbers (`admin`, decision I3), seat rules and provisional account creation (`admin`, decision A7). Those modules are replaced by Mockito/Spring test doubles of their `api` interfaces; tests assert only the calls made and the arguments passed, and events consumed at the boundary.
- Third-party systems are never called for real. Each is a WireMock stub (HTTP APIs: Slack Web API, PagerDuty, Opsgenie US/EU, Grafana OnCall, Zoom, Google Meet, Jira Cloud, SMS/voice main + failover vendor, email provider, web push service, billing provider, CDN/object store, KMS, Atlassian/Google/Slack OAuth). Fault injection via WireMock: 5xx, 401/403, 408, 429 + `Retry-After`, fixed delays (2.9 s / 3.1 s / 30 s), connection reset. Inbound third-party calls are replayed from recorded fixture payloads signed with test secrets.
- Not built (verify absence only): on-call scheduling (D2), native mobile push (I2), Jira Data Center / Server (I4), monitoring of customer systems.

### 1.3 Test levels

| Level | Tooling | Used for |
|-------|---------|----------|
| Unit | JUnit 5, AssertJ, fixed `Clock` | Fingerprint rule, signature verification, service-hint matching, status thresholds, backoff schedule, SSRF guard, payload parsers per source, restricted page text |
| Integration | Spring Boot test slice + Testcontainers PostgreSQL, Spring Modulith `Scenario` / `PublishedEvents`, Testcontainers KMS emulator (e.g. LocalStack) | Persistence invariants, outbox, event publish/consume, retention job, encryption at rest |
| API | MockMvc / RestAssured against `/api/v1` and `/hooks/v1` | Status codes, `ApiError` body (`code`, `message`, `details[]`, `traceId`), role checks, write-only secrets |
| Contract | WireMock stubs per provider; Spring Modulith event contract tests; JSON-schema checks of outbound webhook bodies | Third-party request shape, signatures, idempotency keys; event fields |
| E2E / UI | Playwright against web app + backend with WireMock providers; Vitest/RTL for components | `features/integrations` pages and exported components |
| NFR | Gatling/k6, chaos via WireMock faults and Toxiproxy, log/response scanners | Latency (NFR-04), ingest throughput (NFR-05), security (NFR-06), degraded mode (NFR-02), audit (NFR-07) |

Exception → HTTP mapping (app spec): `NotFoundException` → 404, `ForbiddenException` → 403, `ConflictException` → 409, `ValidationException` → 400; unauthenticated `/api/v1/**` → 401; all with `ApiError`. `/hooks/v1` codes follow spec §7.2 (202 / 200 / 400 / 401 / 404 / 413 / 429).

### 1.4 Test ID scheme

`TC-INT-<AREA>-NNN`. Areas: CAT (connector catalog/plans), CON (connections/credentials/OAuth), HLT (status & health), INB (inbound endpoint core), ALR (alert sources), SVC (service hint D4), SLK (Slack inbound), UNK (unknown people A7), CHN (incident channel lifecycle), PIN (pinned Current State), CMS (comms chat/notification SPIs), ONC (on-call tools), PGE (direct paging), PSH (web push registrations), EML (email), VID (video), JIR (Jira / issue trackers), OWH (outbound webhooks), STP (status page SPIs), BIL (billing), AUT (auth emails/admin notices), JOB (outbox/retries), DEG (degraded mode), IDN (identities), TMS (Teams), CHG (change sources), DOC (docs exports), AI (AI providers), ARC (module boundaries), UI (frontend), EVT (event contracts), NFR (non-functional).

### 1.5 Test data and fixtures

| Fixture | Content |
|---------|---------|
| Orgs | `ORG-A` (Free plan, 5 responders), `ORG-B` (Paid), `ORG-C` (Free, zero connections). Each with distinct KMS data key. |
| Users per org | `adminA`, `responderA`, `viewerA`, `provisionalA` (provisional Viewer), `deactivatedA`; `adminB`, `responderB`. Same email `shared@x.test` exists only in ORG-B (cross-org match tests). |
| Incidents | `INC-N` normal SEV2 (members: responderA, adminA); `INC-R` restricted SEV1 title "Payroll DB breach" (members: adminA only); `INC-C` Closed; `INC-B` in ORG-B. |
| Connections | ORG-A: Slack (team `T-A`), Generic, Grafana, Alertmanager, SNS (allow-list `arn:aws:sns:eu-west-1:111:alerts`), PagerDuty, Opsgenie (EU), Grafana OnCall, Zoom, Google Meet, Jira (cloud id `J-A`, project `OPS`). ORG-B: Slack `T-B`, Jira `J-B`. |
| Seeded secret | `SEEDED-SECRET-7f3a9c` used as every credential/secret value; scanners grep responses, logs and `AuditEvent`s for it (AC-2). |
| Alert payloads | `generic-firing.json` (with/without `fingerprint`), `grafana-firing.json` / `grafana-resolved.json` (same fingerprint), `alertmanager-3-alerts.json`, `alertmanager-mixed.json`, `sns-notification-alarm.json`, `sns-notification-ok.json`, `sns-subscription-confirmation.json`, `sns-bad-cert-host.json`, oversized (1 MB + 1 byte) and 70 KB payloads, malformed JSON, unicode labels. |
| Slack payloads | slash commands (`/incident declare`, `/incident action Restart the cache`, `/incident update Database restored`), `view_submission`, message shortcut, `reaction_added`/`reaction_removed`, `member_joined_channel`/`member_left_channel`, `url_verification`, retries (`X-Slack-Retry-Num`). Users: matched, unknown-with-email, unknown-without-email. |
| On-call payloads | PagerDuty v3 `incident.acknowledged` (signed), Opsgenie ack callback, Grafana OnCall ack callback; PD on-call response with unknown email. |
| Jira payloads | `jira:issue_updated` (status change), `jira:issue_deleted`, issue without Firebreak property, echo of our own update (`remoteVersion == lastPushedVersion`). |
| Billing / email | Signed billing `subscription.updated` (seat change), bounce / complaint events with `SubscriberId` metadata. |
| Clock | Injectable `Clock` for 5-min Slack window, 1 h ack expiry, 24 h rotation grace, 24 h dedup, 24 h retry horizon, 30-day retention, archive delay, health check cadence. |
| Catalog rules | `svc-db` rule `{team=db}`, `svc-api` rule `{app=api}`, `svc-api2` rule `{app=api}` (overlap). |

---

## 2. Test cases

### 2.1 Connector catalog and plans (CAT)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CAT-001 | Catalog lists every connector type | adminA signed in | `GET /api/v1/integrations/catalog` | 200; one entry per §3.1 connector with connector type, category, phase, auth kind, `connected`; no plan/tier field | API | §7.1, §3.1, A8 |
| TC-INT-CAT-002 | Catalog marks connected types | ORG-A has Slack ACTIVE | `GET /integrations/catalog` | Slack entry `connected=true`; Teams `connected=false` | API | §7.1 |
| TC-INT-CAT-003 | Free-plan org connects every MVP connector | ORG-A on Free plan | Connect Slack, Generic, Grafana, Alertmanager, SNS, PagerDuty, Opsgenie, Grafana OnCall, Zoom, Google Meet, Jira | Every connect succeeds; no response carries a plan error code | Integration | AC-26, A8 |
| TC-INT-CAT-004 | [v1] Free-plan org connects v1 connectors | v1 connectors released; ORG-A Free | Connect Teams, Datadog, New Relic, Linear, GitHub Issues, GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly, Confluence, Google Docs, Notion | All succeed; no plan error | Integration | AC-26, A8 |
| TC-INT-CAT-005 | Paging, email and CDN need no per-org connection | ORG-C has zero connections | Call `DirectPageChannel(SMS).isAvailable`, `NotificationSender.send(EMAIL)`, `StaticSiteStore.put` | All usable through Firebreak platform accounts; no `Connection` row required | Integration | §3.1 design decision, I1 |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CAT-006 | Responder cannot read catalog | responderA | `GET /integrations/catalog` | 403 `ApiError` (`ForbiddenException`) | API | §7.1 |
| TC-INT-CAT-007 | Viewer cannot read catalog | viewerA | `GET /integrations/catalog` | 403 `ApiError` | API | §7.1 |
| TC-INT-CAT-008 | Unauthenticated catalog call | no session / API key | `GET /integrations/catalog` | 401 `ApiError` | API | common §3.6, app spec |
| TC-INT-CAT-009 | Jira Data Center not offered | — | Inspect catalog; attempt `POST /integrations/connections` type JIRA with a self-hosted base URL | Catalog has no Jira Data Center/Server entry. Assumption: create rejected 400 `ValidationException` (spec says "not supported", not how) | API | I4, §1 out of scope |
| TC-INT-CAT-010 | No native app push connector | — | Inspect catalog | No native mobile push connector; push is web push only | API | I2 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CAT-011 | Disconnected connector shows as not connected | ORG-A Slack DISCONNECTED | `GET /integrations/catalog` | Slack `connected=false` | API | §3.3, §7.1 |
| TC-INT-CAT-012 | Catalog is org-scoped | ORG-B has Linear, ORG-A not | adminA `GET /integrations/catalog` | ORG-A sees `connected=false` for types only ORG-B connected | API | common §3.5 |
| TC-INT-CAT-013 | Free plan with 5 responders at seat limit still connects | ORG-A at 5/5 seats | Connect PagerDuty | Succeeds; no seat/plan check in integrations | Integration | A8, §11.1 |

### 2.2 Connections, credentials and OAuth (CON)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CON-001 | Create key-based connection runs test | adminA; Opsgenie stub 200 | `POST /integrations/connections` `{type: OPSGENIE, settings:{region:EU}, credentials:{apiKey:SEEDED-SECRET}}` | 2xx; test call hits EU base URL; `Connection.status=ACTIVE`; `CredentialRef(kind=API_KEY)` with ciphertext, wrappedDataKey, kmsKeyId; `ConnectionCreated` + `AuditEvent(CREATED)` without key value | API | §7.1, §3.2, NFR-06 |
| TC-INT-CON-002 | OAuth start returns authorize URL with state + PKCE | adminA | `POST /integrations/oauth/SLACK/start` | 2xx with provider authorize URL containing `state` and (where supported) `code_challenge`; connection in `PENDING_AUTH` | API | §7.1, §3.3 |
| TC-INT-CON-003 | Slack OAuth completes only after `auth.test` passes | start done; Slack token + `auth.test` stubs OK | `GET /integrations/oauth/SLACK/callback?code=..&state=<valid>` | Redirect to connection page; `status=ACTIVE` only after `auth.test` 200; `externalAccountId=T-A`; `grantedScopes` stored; `ConnectionCreated` published | API | AC-1, §3.3 |
| TC-INT-CON-004 | List connections | adminA, several connections | `GET /integrations/connections` | 200 list of ORG-A connections; no credential values | API | §7.1, NFR-06 |
| TC-INT-CON-005 | Connection detail shows endpoints, never secrets | Alertmanager connection | `GET /integrations/connections/{id}` | 200 settings, status, endpoint URLs; no token secret, bearer, HMAC secret, `CredentialRef` ciphertext | API | §7.1, NFR-06 |
| TC-INT-CON-006 | PATCH settings | Slack connection | `PATCH .../{id}` `{archiveChannelAfterClosedDays: 14, pinEmoji: "pushpin"}` | 200; settings updated; `AuditEvent(UPDATED)` with before/after (no secrets) | API | §7.1, NFR-07 |
| TC-INT-CON-007 | Replace credentials (write-only) | PagerDuty key connection | `PUT .../{id}/credentials` with new key | 2xx; body contains no key; `CredentialRef.rotatedAt` set; old ciphertext gone; `AuditEvent` metadata only | API | §7.1, §3.2 |
| TC-INT-CON-008 | Test now runs a health check | Slack ACTIVE | `POST .../{id}/test` | `auth.test` called once; `lastCheckAt` updated; result status returned | API | §7.1, §3.3 |
| TC-INT-CON-009 | Disconnect revokes, destroys, disables | Slack ACTIVE with endpoint | `DELETE .../{id}` | Provider revoke called; `CredentialRef` rows deleted; endpoints `enabled=false`; status `DISCONNECTED`; `ConnectionDisconnected` + `AuditEvent`; endpoint returns 404 within 1 min | API | AC-3, §3.3 |
| TC-INT-CON-010 | Rotate endpoint token/secret | Generic endpoint | `POST .../{id}/endpoints/{eid}/rotate` | New token/secret issued (shown once); old token still accepted (202) for 24 h; `AuditEvent` for endpoint change | API | §7.1, §3.2 |
| TC-INT-CON-011 | Envelope encryption with per-org key | ORG-A and ORG-B each store a key | Inspect DB | Rows hold only ciphertext + wrapped data key; ORG-A and ORG-B `kmsKeyId`/data keys differ; plaintext absent | Integration | AC-2, NFR-06 |
| TC-INT-CON-012 | Least OAuth scopes requested | — | Inspect authorize URL for Slack, Jira, Zoom, Google | Scope parameter equals the documented minimal scope list per connector | Contract | NFR-06 |
| TC-INT-CON-013 | Remote-objects pick list | PagerDuty ACTIVE | `GET .../{id}/remote-objects?type=escalation_policies` | 200 list read from PD stub | API | §7.1 |
| TC-INT-CON-014 | Remote-objects for Slack channels and Jira projects/statuses | Slack, Jira ACTIVE | `?type=channels` / `?type=projects` / `?type=statuses` | 200 lists from stubs | API | §7.1 |
| TC-INT-CON-015 | Reconnect after disconnect | Slack DISCONNECTED | New OAuth flow for Slack | New `Connection` ACTIVE (DISCONNECTED is not "active", so no 409) | API | §3.2, I6 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CON-016 | Responder cannot create connection | responderA | `POST /integrations/connections` | 403 `ApiError`; no row; no audit | API | AC-1, FR-ADM-05 |
| TC-INT-CON-017 | Viewer cannot manage connections | viewerA | GET list, PATCH, PUT credentials, DELETE, rotate, test | 403 for each | API | §7.1 |
| TC-INT-CON-018 | Second Slack connection in MVP | ORG-A Slack ACTIVE | OAuth/POST second Slack | 409 `ConflictException`; no second row | API | AC-32, I6 |
| TC-INT-CON-019 | Second Jira connection in MVP | ORG-A Jira ACTIVE | Create second Jira site | 409 `ConflictException` | API | AC-32, I6 |
| TC-INT-CON-020 | Key-based create whose test fails | Opsgenie stub 401 | `POST /integrations/connections` | Connection not ACTIVE; error returned. Assumption: 400 `ValidationException` and no ACTIVE row (spec only says "runs test") | API | §7.1, §3.3 |
| TC-INT-CON-021 | OAuth callback with wrong state | start done | Callback with altered `state` | Rejected; no token exchange call; no connection ACTIVE. Assumption: 400 `ApiError` | API | §7.1 |
| TC-INT-CON-022 | OAuth callback state replay | callback already completed | Replay same `state` | Rejected; no second connection | API | §7.1 |
| TC-INT-CON-023 | `auth.test` fails after token exchange | `auth.test` stub `invalid_auth` | Complete callback | Connection stays `PENDING_AUTH` (never ACTIVE); `lastError` set | Integration | AC-1 |
| TC-INT-CON-024 | Invalid settings rejected | Slack connection | PATCH `archiveChannelAfterClosedDays` = -1, 91, "x" | 400 `ValidationException` with `details[]` naming the field | API | §3.6, I5 |
| TC-INT-CON-025 | Settings schema per type | Slack connection | PATCH with Jira-only field `statusMapping` | Assumption: 400 `ValidationException` (settings JSON schema per type) | API | §3.2 |
| TC-INT-CON-026 | Cross-org connection access | ORG-B connection id | adminA GET/PATCH/DELETE ORG-B connection | 404 `NotFoundException` (no existence leak) | API | common §3.5 |
| TC-INT-CON-027 | Slack team id mapped to one org only | `T-A` linked to ORG-A | adminB completes Slack OAuth for `T-A` | Rejected; `T-A` stays mapped to ORG-A only. Assumption: 409 `ConflictException` | API | §3.2 invariant |
| TC-INT-CON-028 | Jira cloud id mapped to one org only | `J-A` linked to ORG-A | adminB connects `J-A` | Rejected (Assumption 409) | API | §3.2 invariant |
| TC-INT-CON-029 | Credentials never readable after PUT | after CON-007 | GET detail, list, catalog, deliveries | No response contains `SEEDED-SECRET-7f3a9c` | API | AC-2, NFR-06 |
| TC-INT-CON-030 | OAuth start for key-based connector | adminA | `POST /integrations/oauth/OPSGENIE/start` | Assumption: 400 `ValidationException` (Opsgenie is API-key auth) | API | §3.1 |
| TC-INT-CON-031 | OAuth callback without admin session | API key caller / no session | `GET .../callback` | 401 (session required) | API | §7.1 |
| TC-INT-CON-032 | `make-default` in MVP | MVP build | `POST .../{id}/make-default` | Assumption: endpoint absent/disabled in MVP (404) | API | I6 |
| TC-INT-CON-033 | Remote-objects on other org's connection | ORG-B id | adminA GET remote-objects | 404 | API | §7.1 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CON-034 | Concurrent second Slack connect | no Slack | Two parallel completes for Slack | Exactly one ACTIVE; other 409 (unique active per (orgId, connectorType)) | Integration | §3.2, I6 |
| TC-INT-CON-035 | Disconnect where provider has no revoke API | Opsgenie (key) | DELETE | No revoke call; credentials still destroyed; endpoints disabled; DISCONNECTED | Integration | AC-3 |
| TC-INT-CON-036 | Disconnect when provider revoke fails | Slack revoke stub 500 | DELETE | Assumption: still DISCONNECTED, credentials destroyed, endpoints disabled; failure noted in audit/lastError | Integration | AC-3, §3.3 |
| TC-INT-CON-037 | DISCONNECTED is terminal | Slack DISCONNECTED | PATCH settings, PUT credentials, POST test | Rejected (Assumption 409 `ConflictException`); status unchanged | API | §3.3 |
| TC-INT-CON-038 | Rotation grace boundary | rotated at T | Old token at T+23h59m, then T+24h01m | First 202; second 404 | Integration | §7.1 |
| TC-INT-CON-039 | Rotate twice within 24 h | rotated at T | Rotate again at T+1h; use first token at T+2h | Gap: which old tokens remain valid is not stated; record outcome (see §7) | Integration | §7.1 |
| TC-INT-CON-040 | Credential decrypted only for the call | KMS stub counts decrypts | Perform 3 provider calls | KMS decrypt per call (or per call scope); plaintext never persisted or logged | Integration | NFR-06 |
| TC-INT-CON-041 | Unicode display name | — | Create with `displayName` "Alerts – 東京 🚨" | Stored and returned unchanged | API | §3.2 |
| TC-INT-CON-042 | [v1] Second Slack workspace allowed | v1 flag on | Connect second Slack | 2xx; `isDefault=false`; first remains default | API | I6 |
| TC-INT-CON-043 | [v1] make-default switches default | two Slack | `POST .../{id2}/make-default` | `id2.isDefault=true`, `id1.isDefault=false`; exactly one default per type | API | I6, §3.2 |
| TC-INT-CON-044 | [v1] New channels use default workspace | two Slack, default `id2` | `IncidentDeclared` | Channel created in `id2` workspace only | Integration | I6, §3.2 |
| TC-INT-CON-045 | [v1] Jira site chosen by team project | two Jira; team X project on site 2 | Create follow-up for team X; then for team without project | First on site 2; second on default site | Integration | I6, §3.2 |
| TC-INT-CON-046 | OAuth token refresh on expiry | `CredentialRef.expiresAt` passed | Next Jira call | Assumption: refresh token used, new `OAUTH_TOKEN` stored, `rotatedAt` updated, call succeeds; audit metadata only | Integration | §3.2 |
| TC-INT-CON-047 | Remote-objects when provider down | PD stub 503 | GET remote-objects | Gap: error shape not stated. Assumption: 5xx-free `ApiError` with retry hint; no secrets | API | §7.1 |
| TC-INT-CON-048 | CredentialRef deleted on disconnect | after CON-009 | Query DB | Zero `CredentialRef` rows for connection | Integration | §3.2 |

### 2.3 Connection status and health (HLT)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-HLT-001 | Health check every 60 s | Slack ACTIVE; clock control | Advance 180 s | 3 `auth.test` calls; `lastCheckAt`, `lastSuccessAt` updated | Integration | §3.3 |
| TC-INT-HLT-002 | ACTIVE → DEGRADED above 20 % in 5 min | 100 calls in 5 min | 21 fail (5xx) | `DEGRADED`; `ConnectionStatusChanged(from=ACTIVE,to=DEGRADED,reason)` | Unit + Integration | §3.3 |
| TC-INT-HLT-003 | DEGRADED → DOWN on 5 consecutive failures | DEGRADED | 5 consecutive call failures | `DOWN`; `circuitState=OPEN`; event published | Unit | §3.3 |
| TC-INT-HLT-004 | DEGRADED → DOWN on 3 failed health checks | DEGRADED | 3 failed checks | `DOWN`; circuit OPEN | Unit | §3.3 |
| TC-INT-HLT-005 | DOWN → ACTIVE after probe + health check | DOWN | Half-open probe at +30 s succeeds; next health check passes | `ACTIVE`; circuit `CLOSED`; event published | Integration | §3.3 |
| TC-INT-HLT-006 | Revoked token → NEEDS_REAUTH | Slack ACTIVE | Stub returns 401 on next call | `NEEDS_REAUTH`; event with reason; `IntegrationHealthBanner` shows it | Integration + UI | AC-4, §3.3 |
| TC-INT-HLT-007 | 403 for valid-looking token → NEEDS_REAUTH | Jira ACTIVE | Stub returns 403 | `NEEDS_REAUTH` | Unit | §3.3 |
| TC-INT-HLT-008 | Any user reads health summary | viewerA | `GET /integrations/health` | 200 name + status per connection; no settings, endpoints, secrets | API | §7.1 |
| TC-INT-HLT-009 | Real call outcomes update health | Jira ACTIVE | 10 real calls, 2 fail | `ConnectorHealth.recentErrorRate`, `lastSuccessAt` updated without a health check | Integration | §3.2 |
| TC-INT-HLT-010 | `IntegrationHealthQuery` summary | mixed statuses | Call query | Returns org summary matching connection statuses | Integration | §4.3 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-HLT-011 | Exactly 20 % stays ACTIVE | 100 calls in 5 min | 20 fail | `ACTIVE`; no event | Unit | §3.3 (">20 %") |
| TC-INT-HLT-012 | 4 consecutive failures not DOWN | DEGRADED | 4 failures then success | `DEGRADED` | Unit | §3.3 |
| TC-INT-HLT-013 | 2 failed health checks not DOWN | DEGRADED | 2 failed checks | `DEGRADED` | Unit | §3.3 |
| TC-INT-HLT-014 | Probe fails → stays DOWN | DOWN | Half-open probe fails | `DOWN`; circuit back to OPEN; next probe in 30 s | Unit | §3.3 |
| TC-INT-HLT-015 | Probe OK but health check fails | DOWN | Probe OK, next health check fails | Not ACTIVE | Unit | §3.3 |
| TC-INT-HLT-016 | NEEDS_REAUTH does not self-heal | NEEDS_REAUTH | Stub healthy again; advance 10 min | Still `NEEDS_REAUTH` until admin reconnects / replaces credentials | Integration | §3.3 |
| TC-INT-HLT-017 | No health checks for DISCONNECTED | Slack DISCONNECTED | Advance 5 min | Zero `auth.test` calls | Integration | §3.3 |
| TC-INT-HLT-018 | Health requires auth | no session | `GET /integrations/health` | 401 | API | §7.1 |
| TC-INT-HLT-019 | Health is org-scoped | ORG-B Jira DOWN | viewerA GET health | ORG-B connections absent | API | common §3.5 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-HLT-020 | 429s count toward DEGRADED | 100 calls | 21 rate-limited (429) | `DEGRADED` | Unit | §3.3 |
| TC-INT-HLT-021 | 5-minute sliding window | 25 failures at T | Evaluate at T+5m01s with 100 successes since | Old failures excluded; `ACTIVE` | Unit | §3.3 |
| TC-INT-HLT-022 | PENDING_AUTH → NEEDS_REAUTH | PENDING_AUTH | Provider 401 during test | `NEEDS_REAUTH` ("any" transition) | Unit | §3.3 |
| TC-INT-HLT-023 | Open circuit short-circuits calls | DOWN | Call SPI | Fails immediately; zero requests reach WireMock | Integration | §3.2, §3.3 |
| TC-INT-HLT-024 | One event per transition | DOWN | 20 more failures | No further `ConnectionStatusChanged` | Integration | §5 |
| TC-INT-HLT-025 | Revocation found on next real call | Slack ACTIVE | Revoke at provider; post a message before next health check | `NEEDS_REAUTH` immediately after the 401 call | Integration | AC-4 |
| TC-INT-HLT-026 | Thresholds tunable | config DEGRADED threshold 50 % | 30 % failures | Stays `ACTIVE` | Unit | §3.3 design decision |
| TC-INT-HLT-027 | DEGRADED → ACTIVE recovery | DEGRADED | Error rate falls below threshold | Gap: recovery rule not stated; Assumption returns ACTIVE when rate ≤ 20 % over 5 min | Unit | §3.3 |

### 2.4 Inbound endpoint core (INB)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-INB-001 | Valid delivery accepted | Generic endpoint enabled | POST signed `generic-firing.json` to `/hooks/v1/alerts/{token}` | 202; `InboundDelivery(verified=true, outcome=ACCEPTED)`; `lastReceivedAt` updated; processing async | API | §7.2, §3.2 |
| TC-INT-INB-002 | Duplicate delivery returns 200 | INB-001 done | Re-POST identical body within 24 h | 200; outcome `DUPLICATE`; no second `TriageService.ingest` | API | §7.2, §10.2 |
| TC-INT-INB-003 | Dedup by provider delivery id | — | Slack `event_id`, SNS `MessageId`, `X-GitHub-Delivery`, PagerDuty event id each sent twice with differing bodies | Second of each: 200 `DUPLICATE` (key = provider id) | Integration | §10.2 |
| TC-INT-INB-004 | Dedup falls back to body SHA-256 | Source with no delivery id (Alertmanager) | Same body twice | Second 200 `DUPLICATE`; `dedupKey` = SHA-256 of body | Unit | §10.2 |
| TC-INT-INB-005 | Delivery log paged | 120 deliveries | adminA `GET .../{id}/deliveries?page=..` | 200 paged list with `receivedAt`, `outcome`, `error`, `payloadExcerpt` | API | §7.1, §8 DeliveryLog |
| TC-INT-INB-006 | Public token format | create endpoint | Inspect `publicToken` | ≥ 32 random bytes, URL-safe alphabet, unique across all endpoints | Unit | §3.2 |
| TC-INT-INB-007 | Daily job deletes payloads older than 30 days | ORG-A retention policy 7 years; deliveries aged 31 d and 10 d | Run daily retention job | 31-day row deleted; 10-day row kept | Integration | AC-34, I8, NFR-11 |
| TC-INT-INB-008 | Retention policy change does not affect payload TTL | — | Publish `RetentionPolicyChanged` (1 day and 10 years) | `InboundDelivery` TTL stays 30 days | Integration | I8, §3.2 |
| TC-INT-INB-009 | Dedup keys kept 24 h | — | Inspect dedup store after 24 h | Key expired / removed | Integration | §3.2 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-INB-010 | Unknown token | — | POST to `/hooks/v1/alerts/doesNotExist` | 404 with no detail (no org/endpoint hints) | API | §7.2 |
| TC-INT-INB-011 | Disabled endpoint | endpoint `enabled=false` | POST valid signed payload | 404, same body as unknown token | API | §3.2, §7.2 |
| TC-INT-INB-012 | Bad signature rejected | Generic HMAC endpoint | Wrong HMAC | 401; `InboundDelivery(outcome=REJECTED_SIGNATURE, verified=false)`; no owner api call | API | AC-6 |
| TC-INT-INB-013 | Signature checked before parsing | — | Malformed JSON + wrong signature | 401 (not 400); parser never invoked | Unit | §7.2 |
| TC-INT-INB-014 | Unparseable payload | — | Malformed JSON + valid signature | 400; outcome `INVALID_PAYLOAD` logged with excerpt | API | §7.2 |
| TC-INT-INB-015 | Payload over 1 MB | — | 1 MB + 1 byte body | 413; nothing reaches owner | API | §7.2 |
| TC-INT-INB-016 | Rate limit per endpoint | — | 601 requests in 60 s | Request 601 gets 429 | API | §7.2 |
| TC-INT-INB-017 | Delivery log needs Admin | responderA | GET deliveries | 403 | API | §7.1 |
| TC-INT-INB-018 | Token routes to its own org only | ORG-A Generic token | POST payload containing `orgId` of ORG-B | Alert ingested for ORG-A only; ORG-B receives nothing | Integration | §7.2 routing, common §3.5 |
| TC-INT-INB-019 | Endpoint of disconnected connection | DELETE connection at T | POST at T+60 s | 404 | API | AC-3 |
| TC-INT-INB-020 | Delivery log cross-org | ORG-B connection | adminA GET ORG-B deliveries | 404 | API | common §3.5 |
| TC-INT-INB-021 | Endpoint kind mismatch | ALERTS token | POST to `/hooks/v1/oncall/{alertsToken}` | Assumption: 404 (token not valid for that path kind) | API | §3.2 kind, §7.2 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-INB-022 | Exactly 1 MB accepted | — | 1,048,576-byte valid body | 202 | API | §7.2 |
| TC-INT-INB-023 | Payload excerpt cap | — | 70 KB valid payload | Processed; `payloadExcerpt` length ≤ 64 KB | Integration | §3.2 |
| TC-INT-INB-024 | Dedup after 24 h | delivery at T | Same body at T+24h01m | Assumption: 202 and processed again (dedup key expired) | Integration | §3.2 |
| TC-INT-INB-025 | Concurrent identical deliveries | — | 10 parallel identical POSTs | Exactly one `ACCEPTED`, nine `DUPLICATE` (200); one ingest call | Integration | §10.2 |
| TC-INT-INB-026 | Rate limit boundary and isolation | two endpoints | 600 req/min to endpoint 1; 1 req to endpoint 2 | All 600 accepted; endpoint 2 unaffected | API | §7.2 |
| TC-INT-INB-027 | Constant-time signature compare | — | Code review + unit test of comparator | Uses constant-time comparison (e.g. `MessageDigest.isEqual`) for every verifier | Unit | NFR-06 |
| TC-INT-INB-028 | Retention boundary | rows aged 29 d 23 h and 30 d 1 h | Run job | First kept, second deleted | Integration | I8 |
| TC-INT-INB-029 | Owner api failure after accept | `TriageService.ingest` throws | Valid POST | 202 to sender; outcome `FAILED` with `error` set | Integration | §3.2, §7.2 |
| TC-INT-INB-030 | Secret headers not in excerpt | — | Valid POST with `Authorization: Bearer SEEDED-SECRET-7f3a9c` | Gap: spec silent on header storage. Expected (NFR-06): seeded secret absent from `InboundDelivery` and logs | Integration | NFR-06, AC-2 |
| TC-INT-INB-031 | Empty body | — | Signed empty body | 400 `INVALID_PAYLOAD` | API | §7.2 |

### 2.5 Alert sources (ALR)

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-ALR-001 | Generic webhook with HMAC header | Generic endpoint (HMAC) | `generic-firing.json` with `fingerprint:"abc"` signed HMAC-SHA256 | 202; one `TriageService.ingest` with `fingerprint=abc`, `status=FIRING`, `sourceType=GENERIC` | API | §3.1, §3.4, FR-DEC-02 |
| TC-INT-ALR-002 | Generic webhook with bearer token | Generic endpoint (bearer) | Same payload, `Authorization: Bearer <secret>` | 202; ingested | API | §3.1 |
| TC-INT-ALR-003 | Generic without fingerprint uses hash rule | — | Payload without `fingerprint`, labels `{b:2,a:1}` | `fingerprint = SHA-256(sourceConnectionId + title + sorted labels)` | Unit | §3.4 fingerprint rule |
| TC-INT-ALR-004 | Grafana batch split | Grafana endpoint with `Authorization` header | `grafana-firing.json` with 2 alerts | 202; 2 ingest calls, each with Grafana `fingerprint` | API | §3.1, §3.4, D10 |
| TC-INT-ALR-005 | Grafana resolved keeps fingerprint | ALR-004 done | `grafana-resolved.json` for same alert | `status=RESOLVED`; same fingerprint as firing | API | AC-9 |
| TC-INT-ALR-006 | Alertmanager 3 alerts | Alertmanager endpoint, bearer | `alertmanager-3-alerts.json` | 202 in < 1 s; exactly 3 ingest calls with the 3 Alertmanager fingerprints | API | AC-5 |
| TC-INT-ALR-007 | Alertmanager resolved | — | Alert `status: resolved`, `endsAt` set | `status=RESOLVED`; `endsAt` mapped | Unit | §3.4 |
| TC-INT-ALR-008 | CloudWatch via SNS notification | SNS endpoint; allow-listed ARN; cert host `sns.eu-west-1.amazonaws.com` | `sns-notification-alarm.json` (ALARM) | 202; ingest with `fingerprint=AlarmArn`, `status=FIRING`. Assumption: ALARM → FIRING, OK → RESOLVED | API | §3.1, §3.4, D10 |
| TC-INT-ALR-009 | SNS OK → RESOLVED | ALR-008 | `sns-notification-ok.json` | `status=RESOLVED`; same fingerprint | API | §3.4, FR-CTX-03 |
| TC-INT-ALR-010 | SNS subscription confirmation | allow-listed ARN; valid signature | `sns-subscription-confirmation.json` | `SubscribeURL` called once (WireMock); no ingest | Contract | AC-8 |
| TC-INT-ALR-011 | Normalised fields mapped | — | Payload per source | `NormalisedAlert` has orgId, sourceConnectionId, sourceType, externalAlertId, fingerprint, status, title, description, severityHint, labels, serviceHint, sourceUrl, startsAt, endsAt, rawPayload | Unit | §3.4 |
| TC-INT-ALR-012 | Source link preserved | — | Grafana / Alertmanager `generatorURL`; CloudWatch console link | `sourceUrl` set so `incident` can link back to the dashboard | Unit | FR-CTX-03 |
| TC-INT-ALR-013 | orgId comes from endpoint | ORG-A token | Valid payload | `IngestAlert.orgId = ORG-A` | Integration | §7.2 |
| TC-INT-ALR-014 | [v1] Datadog with custom header secret | Datadog endpoint | Signed payload | 202; ingested | API | §3.1, D10 |
| TC-INT-ALR-015 | [v1] New Relic with custom header secret | New Relic endpoint | Signed payload | 202; ingested | API | §3.1, D10 |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-ALR-016 | Grafana missing Authorization header | — | No header | 401; `REJECTED_SIGNATURE`; no ingest | API | AC-6 |
| TC-INT-ALR-017 | Grafana wrong Authorization | — | Wrong value | 401; no ingest | API | AC-6 |
| TC-INT-ALR-018 | Alertmanager wrong bearer | — | Wrong token | 401; no ingest | API | AC-6 |
| TC-INT-ALR-019 | Generic missing HMAC header | HMAC endpoint | No signature header | 401 | API | AC-6 |
| TC-INT-ALR-020 | SNS invalid signature | — | Tampered `Message` | 401; no ingest | API | §3.1, AC-6 |
| TC-INT-ALR-021 | SNS cert host not amazonaws.com | — | `SigningCertURL` host `evil.example.com` and `sns.amazonaws.com.evil.example.com` | 401; certificate never fetched | Unit + API | §3.1 |
| TC-INT-ALR-022 | SNS topic not allow-listed | — | Valid signature, ARN `arn:aws:sns:us-east-1:999:other` | Rejected; no ingest. Assumption: 401 `REJECTED_SIGNATURE` | API | §3.1 |
| TC-INT-ALR-023 | Confirmation for non-allow-listed ARN | — | Valid signed `SubscriptionConfirmation`, other ARN | `SubscribeURL` not called | Contract | AC-8 |
| TC-INT-ALR-024 | Confirmation with bad signature | allow-listed ARN | Tampered signature | 401; `SubscribeURL` not called | Contract | AC-8 |
| TC-INT-ALR-025 | Alertmanager `alerts` not an array | — | `{"alerts": {}}` valid auth | 400 `INVALID_PAYLOAD` | API | §7.2 |
| TC-INT-ALR-026 | Generic payload missing title | — | Valid auth, no title | Gap: required generic fields not stated. Assumption: 400 `INVALID_PAYLOAD` | API | §3.4 |
| TC-INT-ALR-027 | SNS cert URL over plain HTTP | — | `SigningCertURL` `http://sns...amazonaws.com/...` | Assumption: 401 (HTTPS only, TLS 1.2+) | Unit | NFR-06 |
| TC-INT-ALR-028 | [v1] Datadog/New Relic wrong header secret | — | Wrong secret | 401 | API | §3.1 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-ALR-029 | Empty Alertmanager batch | — | `alerts: []` | Assumption: 202; zero ingest calls | API | §3.4 |
| TC-INT-ALR-030 | Mixed batch | — | `alertmanager-mixed.json` (2 firing, 1 resolved) | 3 calls; per-alert status correct | Unit | §3.4 |
| TC-INT-ALR-031 | Label order irrelevant to hash | — | Same alert with labels in different order | Same computed fingerprint | Unit | §3.4 |
| TC-INT-ALR-032 | Different labels → different hash | — | Same title, one label changed | Different fingerprint | Unit | §3.4 |
| TC-INT-ALR-033 | Same content on two connections | Generic on two connections | Identical payload without fingerprint | Different fingerprints (connection id is part of hash) | Unit | §3.4 |
| TC-INT-ALR-034 | Raw payload capped | — | 70 KB valid payload | Ingest succeeds; `rawPayload` ≤ 64 KB | Unit | §3.4 |
| TC-INT-ALR-035 | Unicode title and labels | — | Title "DB 遅延 🔥", label value "ñ" | Preserved unchanged in `NormalisedAlert` | Unit | §3.4 |
| TC-INT-ALR-036 | Alertmanager repeat notification | — | Identical body re-sent after `repeat_interval` within 24 h | 200 `DUPLICATE` (body hash) | Integration | §10.2 |
| TC-INT-ALR-037 | Resolved arrives before firing | — | RESOLVED then FIRING for same fingerprint | Both handed to `incident` in arrival order; integrations does no reordering (grouping is incident's job) | Integration | §3.4 |
| TC-INT-ALR-038 | Missing startsAt | — | Generic payload without time | Gap: default not stated. Assumption: `startsAt` = receive time | Unit | §3.4 |
| TC-INT-ALR-039 | SNS AlarmArn missing | — | SNS message JSON without `AlarmArn` | Fingerprint falls back to SHA-256 rule | Unit | §3.4 |
| TC-INT-ALR-040 | SNS `UnsubscribeConfirmation` | — | Valid signed message | Assumption: 202, logged, no ingest, no confirmation call | API | §3.1 |
| TC-INT-ALR-041 | SNS duplicate MessageId | — | Same `MessageId` twice | One ingest; second 200 | API | AC-7 |
| TC-INT-ALR-042 | Alertmanager alert with no fingerprint | — | Batch alert missing `fingerprint` | SHA-256 rule used for that alert | Unit | §3.4 |

### 2.6 Service hint from catalog alert match rules (SVC)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-SVC-001 | Exactly one rule matches | rule for `svc-db` `{team=db}` | Alert labels `{team:db}` | `serviceHint=svc-db` | Unit | AC-35, D4 |
| TC-INT-SVC-002 | No rule matches | — | Labels `{team:web}` | `serviceHint` unset | Unit | AC-35, D4 |
| TC-INT-SVC-003 | Several services match | `svc-api`, `svc-api2` both `{app=api}` | Labels `{app:api}` | `serviceHint` unset; delivery log lists `svc-api`, `svc-api2` | Integration | AC-35, §3.4 |
| TC-INT-SVC-004 | Rules cached per org | — | Ingest 50 alerts | `catalog.api` rules read once for ORG-A | Integration | §3.4 |
| TC-INT-SVC-005 | `ServiceUpdated` reloads rules | cache warm | Change `svc-db` rule to `{team=data}`; publish `ServiceUpdated` | Next alert `{team:data}` → `svc-db`; `{team:db}` → unset | Integration | §3.4, §6 |
| TC-INT-SVC-006 | `ServiceArchived` reloads rules | — | Archive `svc-db`; publish event | `{team:db}` → unset | Integration | §6 |
| TC-INT-SVC-007 | `ServiceRestored` reloads rules | archived `svc-db` | Restore; publish event | `{team:db}` → `svc-db` | Integration | §6 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-SVC-008 | Other org's rules never applied | ORG-B has `{team=db}` rule | ORG-A alert `{team:db}`, no ORG-A rule | `serviceHint` unset | Integration | common §3.5 |
| TC-INT-SVC-009 | No own label → service mapping | — | Schema / ArchUnit inspection | No integrations table or setting maps labels to services | Unit (arch) | §3.4, D4 |
| TC-INT-SVC-010 | Reload event for other org | — | `ServiceUpdated` for ORG-B | ORG-A cache untouched | Integration | §3.4 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-SVC-011 | Alert with no labels | — | Empty labels | Unset | Unit | §3.4 |
| TC-INT-SVC-012 | Multi-pair rule partially matched | rule `{team=db, env=prod}` | Labels `{team:db}` | Assumption: no match (all pairs required); see Gaps | Unit | §3.4 |
| TC-INT-SVC-013 | Case of label values | rule `{team=db}` | Labels `{team:DB}` | Assumption: exact, case-sensitive → unset; see Gaps | Unit | §3.4 |
| TC-INT-SVC-014 | catalog unavailable while loading rules | `catalog.api` throws | Ingest alert | Assumption: alert still ingested with `serviceHint` unset; error noted in delivery log | Integration | §3.4, NFR-02 |
| TC-INT-SVC-015 | Per-alert hint in batches | Alertmanager batch with `{team:db}` and `{app:api}` alerts | Ingest | First `svc-db`; second unset (2 matches) | Unit | §3.4 |

### 2.7 Slack inbound: commands, interactions, events (SLK)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-SLK-001 | `/incident declare` opens modal within 3 s | Slack ACTIVE; user matched | POST `/hooks/v1/slack/commands` signed | HTTP response < 3 s; `views.open` called with title + severity fields and severity definitions | API + Contract | AC-10, FR-DEC-01 |
| TC-INT-SLK-002 | Modal submit declares as matched user | SLK-001 | `view_submission` to `/hooks/v1/slack/interactions` | `IncidentDeclarationService.declare` once with actor = matched Firebreak user (responderA) | Integration | AC-10, FR-DEC-01 |
| TC-INT-SLK-003 | Identity matched by email | Slack profile email = responderA | First command | `ExternalIdentity(matchedBy=EMAIL)` stored; `AuditEvent` | Integration | §3.2, NFR-07 |
| TC-INT-SLK-004 | `/incident action` in incident channel | INC-N channel | `/incident action Restart the cache` | `ActionService.createLive` with incident INC-N, title "Restart the cache", a `requestId` | Integration | AC-14, FR-ACT-01 |
| TC-INT-SLK-005 | Emoji pin creates timeline pin | INC-N channel; pin emoji `pushpin` | `reaction_added` pushpin on message | `TimelineService.pinMessage` once | Integration | AC-13, FR-DOC-02 |
| TC-INT-SLK-006 | Message shortcut pins | INC-N channel | Message action "Pin to timeline" | `pinMessage` once | Integration | FR-DOC-02 |
| TC-INT-SLK-007 | Channel join → participant join | INC-N channel | `member_joined_channel` | `ParticipantService.join(..., CHAT_CHANNEL)` | Integration | FR-PPL-06 |
| TC-INT-SLK-008 | Channel leave → participant leave | — | `member_left_channel` | `ParticipantService.leave(..., CHAT_CHANNEL)` | Integration | FR-PPL-06 |
| TC-INT-SLK-009 | URL verification | — | `url_verification` with `challenge` | 200 echoing `challenge` | API | §7.2 |
| TC-INT-SLK-010 | Follow-up work via `response_url` | slow owner api | Slash command | Ack < 3 s; result posted later to `response_url` | Integration | §7.2 |
| TC-INT-SLK-011 | Routing by `team_id` | ORG-A `T-A`, ORG-B `T-B` | Commands from each team | Each runs in its own org | Integration | §7.2 |
| TC-INT-SLK-012 | Signature within 5-min window | — | Valid HMAC, timestamp now − 120 s | Accepted | Unit | §3.1 |
| TC-INT-SLK-013 | [v1] `/incident update` publishes internal update | INC-N channel; responderA canEdit | `/incident update Database restored` | `StatusUpdateService.publishNow` with `audience=INTERNAL`, `source=UpdateSource.CHAT`, actor responderA, text "Database restored" | Integration | AC-38, E4, FR-COM-01 |
| TC-INT-SLK-014 | Emoji removal | pinned via emoji | `reaction_removed` | Assumption: `TimelineService.unpinMessage` called (spec lists `unpinMessage`, trigger not stated) | Integration | §4.2 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-SLK-015 | Bad Slack signature | — | Wrong `X-Slack-Signature` on each of commands / interactions / events | 401; nothing reaches owner apis | API | §3.1, §7.2 |
| TC-INT-SLK-016 | Replay older than 5 min | — | Valid HMAC, timestamp now − 301 s | 401 | Unit + API | §3.1 |
| TC-INT-SLK-017 | Timestamp too far in future | — | Valid HMAC, timestamp now + 301 s | 401 | Unit | §3.1 |
| TC-INT-SLK-018 | `/incident action` outside incident channel | `#general` | `/incident action Restart the cache` | Ephemeral error; `createLive` not called | Integration | AC-14 |
| TC-INT-SLK-019 | Unknown `team_id` | — | Signed command from `T-X` | Assumption: no org resolved; nothing created; generic ephemeral error | API | §7.2 |
| TC-INT-SLK-020 | Disconnected workspace | Slack DISCONNECTED | Command from `T-A` | Nothing processed in ORG-A | Integration | §3.3 |
| TC-INT-SLK-021 | [v1] `/incident update` without edit access | viewerA matched, not canEdit | `/incident update x` | Ephemeral error; `publishNow` not called | Integration | AC-38 |
| TC-INT-SLK-022 | Non-configured emoji ignored | pin emoji `pushpin` | `reaction_added` `thumbsup` | No pin | Integration | FR-DOC-02 |
| TC-INT-SLK-023 | Pin emoji outside incident channel | `#general` | `reaction_added` pushpin | No pin | Integration | FR-DOC-02 |
| TC-INT-SLK-024 | Declare modal empty title | — | `view_submission` with blank title | Assumption: `response_action=errors` on title field; `declare` not called | Integration | FR-DEC-01 |
| TC-INT-SLK-025 | `/incident action` with empty text | INC-N channel | `/incident action` | Assumption: ephemeral usage hint; no action | Integration | FR-ACT-01 |
| TC-INT-SLK-026 | Unknown sub-command | — | `/incident foo` | Assumption: ephemeral help text; nothing created | Integration | §7.2 |
| TC-INT-SLK-027 | Declare rejected by incident module | `declare` throws `ForbiddenException` | Submit modal | Ephemeral/modal error; no channel created | Integration | §4.2 |
| TC-INT-SLK-028 | Restricted incident action by non-member | INC-R channel; Slack user matched to responderA (not member) | `/incident action x` | `IncidentAccess.canEdit` false → ephemeral error; no action | Integration | FR-DEC-07, §4.2 |
| TC-INT-SLK-029 | `/incident update` in MVP | MVP build | `/incident update x` | Assumption: ephemeral "not available"; `publishNow` not called | Integration | E4 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-SLK-030 | Slack event retry | — | Same `event_id` with `X-Slack-Retry-Num: 1` | 200 duplicate; no second pin/join | Integration | §10.2 |
| TC-INT-SLK-031 | Second pin with same emoji | message already pinned | Another user adds pushpin | No second timeline pin | Integration | AC-13 |
| TC-INT-SLK-032 | Ack under slow dependency | `declare` delayed 10 s | Submit modal / command | Slack receives HTTP ack < 3 s; work completes async | Integration | §7.2, AC-10 |
| TC-INT-SLK-033 | Double modal submit | — | Same `view_submission` twice | Assumption: one incident (dedup on view id / request id) | Integration | §10.2 |
| TC-INT-SLK-034 | Unicode and long action text | — | `/incident action` with emoji + 2,000 chars | Text passed unchanged; length limits are `actions`' | Integration | FR-ACT-01 |
| TC-INT-SLK-035 | Window boundary | — | Timestamp exactly now − 300 s | Assumption: accepted (inclusive) | Unit | §3.1 |
| TC-INT-SLK-036 | Manual identity wins over email | `ExternalIdentity(MANUAL)` → adminA, email matches responderA | Command | Actor adminA | Integration | §3.2 |
| TC-INT-SLK-037 | Restricted member pins in private channel | INC-R member | Emoji pin | One pin created | Integration | FR-DOC-02, FR-DEC-07 |
| TC-INT-SLK-038 | Command for Closed incident | INC-C channel | `/incident action x` | Handed to `actions` (it decides); its error returned ephemerally | Integration | §3.6 |
| TC-INT-SLK-039 | Duplicate `/incident action` retry | Slack retries command | Same command twice | `createLive` gets the same `requestId` → one action | Integration | §4.2 |

### 2.8 Unknown people — provisional Viewers (UNK)

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-UNK-001 | Unknown Slack user acts in incident channel | Slack user `U-NEW` email `new@x.test`, no account | `/incident action Restart the cache` in INC-N channel | `provisionPagedUser(ORG-A, new@x.test, name, INC-N)` once, `grantPagedParticipation` once; `ExternalIdentity(matchedBy=PROVISIONED)`; `createLive` as new user | Integration | AC-28, A7 |
| TC-INT-UNK-002 | Second command reuses account | UNK-001 done | Another `/incident action` | No further `provisionPagedUser`; action created as same user | Integration | AC-28 |
| TC-INT-UNK-003 | Unknown user pins a message | — | Emoji pin by `U-NEW` | Provision + grant + pin as that user | Integration | §3.5 |
| TC-INT-UNK-004 | Unknown user joins channel | — | `member_joined_channel` | Provision + grant + `ParticipantService.join` as that user | Integration | §3.5, FR-PPL-06 |
| TC-INT-UNK-005 | On-call person with unknown email | PD returns `oncall@x.test`, no user | `currentOnCall` | `OnCallResponder(email, name, userId=null)`; no `admin` call from integrations | Integration | AC-27, A7 |
| TC-INT-UNK-006 | Identity stored once account exists | UNK-005; people later provisions | Next `currentOnCall` | `ExternalIdentity(matchedBy=PROVISIONED)` stored; responder now carries `UserId` | Integration | §3.5 |
| TC-INT-UNK-007 | Provisioning is audited | UNK-001 | Inspect events | `AuditEvent` for identity (incl. provisional account) | Integration | NFR-07 |
| TC-INT-UNK-008 | Seatless participation | ORG-A at 5/5 seats | UNK-001 | Action created; no seat check by integrations | Integration | FR-ADM-06 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-UNK-009 | Unknown user declares outside incident channel | `U-NEW` | `/incident declare` in `#general` | Ephemeral "ask an admin for an invite"; no `provisionPagedUser`; no modal; no account | Integration | AC-28, §3.5 |
| TC-INT-UNK-010 | Slack profile without email | `U-NOMAIL` | `/incident action x` in INC-N channel | Ephemeral explanation; no account; no action | Integration | §3.5 |
| TC-INT-UNK-011 | Email of another org's user | `shared@x.test` user only in ORG-B | Slack user from `T-A` with that email acts | Not matched to ORG-B user. Assumption: provisional flow in ORG-A via `admin` (lookups org-scoped) | Integration | common §3.5, B3 |
| TC-INT-UNK-012 | Provisioning fails | `provisionPagedUser` throws | `/incident action x` | Assumption: ephemeral error; no `ExternalIdentity`; no action | Integration | §3.5 |
| TC-INT-UNK-013 | Integrations never creates accounts on on-call lookup | — | UNK-005 | Zero calls to `PagedParticipation.*` | Integration | AC-27 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-UNK-014 | Concurrent first actions | `U-NEW` | Two commands in parallel | One `ExternalIdentity` (invariant); Assumption: `provisionPagedUser` idempotent at admin | Integration | §3.2 invariant |
| TC-INT-UNK-015 | Provisional user in a second incident | `U-NEW` provisioned for INC-N | Acts in channel of another incident | No new account; `grantPagedParticipation` for the new incident | Integration | §3.5 |
| TC-INT-UNK-016 | Unknown user in restricted incident channel | `U-NEW` invited to INC-R private channel | `/incident action x` | Gap: whether provision + grant applies to restricted incidents. Assumption: same flow; access then via `IncidentAccess` | Integration | §3.5, FR-DEC-07 |
| TC-INT-UNK-017 | Unknown user declares inside incident channel | `U-NEW` in INC-N channel | `/incident declare` | Gap: spec covers only "outside an incident channel"; record behaviour | Integration | §3.5 |
| TC-INT-UNK-018 | Sign-in link email for provisional user | admin calls `AuthEmailSender.sendLoginLink(org, userId, email, link, INC-N)` | Call SPI | One EMAIL job queued (high priority); call returns at once | Integration | §3.5, A7 |

### 2.9 Incident chat channel lifecycle and incident resources (CHN)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CHN-001 | Normal incident gets public channel | Slack ACTIVE | Publish `IncidentDeclared` (INC-N, declarer responderA) | Public channel created (name per configured pattern), topic set, declarer invited, Current State posted and pinned; `IncidentLinkService.setLink(INC-N, CHAT, url, label)`; `IncidentResource(CHAT_CHANNEL, CREATED, private=false)`; `IncidentResource(PINNED_MESSAGE, CREATED)`; `IncidentResourceStatusChanged` | Integration + Contract | AC-11, FR-DEC-04, FR-CTX-02 |
| TC-INT-CHN-002 | Restricted incident gets private channel with members only | INC-R members: adminA | `IncidentDeclared` (restricted) | Private channel; only incident members invited; `private=true` | Integration | AC-11, FR-DEC-07, NFR-08 |
| TC-INT-CHN-003 | Member added to restricted incident | INC-R channel | `IncidentMemberAdded(responderA)` | `conversations.invite` for responderA's Slack id | Integration | §6, FR-DEC-07 |
| TC-INT-CHN-004 | Member removed from restricted incident | INC-R channel | `IncidentMemberRemoved(responderA)` | `conversations.kick` for responderA | Integration | §6, FR-DEC-07 |
| TC-INT-CHN-005 | Restricted → normal keeps channel private | INC-R | `IncidentVisibilityChanged` → normal | No new channel; `private` stays true; trimming stops; `GET /incidents/{id}/integrations` returns `private=true` | Integration + API | AC-29, B7 |
| TC-INT-CHN-006 | After B7, invites continue, removals stop | CHN-005 done | `ParticipantJoined(viewerA)`, `RoleAssigned(responderB)`, `PageDispatched`, then `IncidentMemberRemoved(adminA)` | viewerA, responderB and paged responders invited; adminA not kicked | Integration | B7, §3.6 |
| TC-INT-CHN-007 | Normal → restricted moves discussion | INC-N public channel | `IncidentVisibilityChanged` → restricted | New private channel; current members invited; pointer "This incident is now restricted; discussion moved" posted in old; old archived; `IncidentResource` externalId = new channel, `private=true`; Current State and pins recreated in new channel; `IncidentLinkService.setLink` updated | Integration | AC-30, L3 |
| TC-INT-CHN-008 | Archive 7 days after Closed by default | Default settings | `IncidentStateChanged(to=CLOSED)` at T | `archiveAt = T + 7 d`; at T+7d `CHAT_ARCHIVE` job archives channel; status `ARCHIVED`; `IncidentResourceStatusChanged(status=ARCHIVED)` | Integration | AC-31, I5 |
| TC-INT-CHN-009 | Re-open before archiveAt cancels archive | CHN-008 at T+3d | `IncidentStateChanged(reopened=true)` | Scheduled job cancelled; `archiveAt` cleared; channel not archived at T+7d | Integration | AC-31, I5 |
| TC-INT-CHN-010 | Re-open after archive unarchives | ARCHIVED | `IncidentStateChanged(reopened=true)` | `conversations.unarchive`; channel reused; status `CREATED` | Integration | AC-31, I5 |
| TC-INT-CHN-011 | Setting 0 archives at once | `archiveChannelAfterClosedDays=0` | Closed | Channel archived immediately | Integration | AC-31, I5 |
| TC-INT-CHN-012 | Setting 90 | `=90` | Closed at T | `archiveAt = T + 90 d` | Unit | I5 |
| TC-INT-CHN-013 | Role events invite and update pin | channel exists | `RoleAssigned(IC, responderB)`, `RoleHandedOver` | Role holder invited; pinned message roles section updated | Integration | §6 |
| TC-INT-CHN-014 | Paged responders invited | — | `PageDispatched` | `PagingService.list` read; each recipient with a Slack identity invited | Integration | §6 |
| TC-INT-CHN-015 | New participants invited | — | `ParticipantJoined(viewerA)` | viewerA invited | Integration | §6 |
| TC-INT-CHN-016 | State / severity / details update topic | channel exists | `IncidentStateChanged`, `IncidentSeverityChanged`, `IncidentDetailsUpdated(title)` | Topic and pinned message updated after each | Integration | §6 |
| TC-INT-CHN-017 | Incident integrations view | channel + bridge created | `GET /api/v1/incidents/INC-N/integrations` as viewer with canView | 200: channel link, video link, statuses, `private`, `archiveAt` | API | §7.1 |
| TC-INT-CHN-018 | Retry a FAILED channel | channel FAILED | responderA (canEdit) `POST /incidents/INC-N/integrations/resources/CHAT_CHANNEL/retry` | 2xx; job queued; channel created; status `CREATED`; event published | API | §7.1, §10.1 |
| TC-INT-CHN-019 | Channel name pattern | pattern `inc-{number}-{slug}` | Declare "DB down" | Channel name follows pattern (Slack-safe characters) | Unit | §8 SlackSettingsForm |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CHN-020 | Restricted incident: non-members never invited | INC-R still restricted | `ParticipantJoined` / `PageDispatched` for a non-member | Assumption: invite only if `IncidentMembershipService.members` contains the user; no invite otherwise | Integration | FR-DEC-07, NFR-08 |
| TC-INT-CHN-021 | Integrations view for restricted non-member | INC-R; responderA not member | `GET /incidents/INC-R/integrations` | `IncidentAccess.canView` false → Assumption 404 `NotFoundException` (no existence leak); no channel URL | API | §7.1, FR-DEC-07 |
| TC-INT-CHN-022 | Retry by Viewer | viewerA | POST retry | 403 | API | §7.1 |
| TC-INT-CHN-023 | Retry by Responder without canEdit | INC-R, responderA non-member | POST retry | 403 (or 404 per incident access convention) | API | §7.1 |
| TC-INT-CHN-024 | Retry a resource that is not FAILED | CHAT_CHANNEL CREATED | POST retry | Assumption: 409 `ConflictException`; no second channel | API | §7.1, §3.2 |
| TC-INT-CHN-025 | Retry unknown kind | — | POST `.../resources/FOO/retry` | 400 `ValidationException` | API | §7.1 |
| TC-INT-CHN-026 | Duplicate `IncidentDeclared` | channel created | Redeliver same event | No second channel or pinned message (idempotent on (incidentId, kind)) | Integration | §3.2, §10.2 |
| TC-INT-CHN-027 | Restricted incident never posted to company channel | INC-R | `postToBroadcastChannel` for INC-R | Blocked by integrations (safety net); nothing posted; failed receipt | Integration | NFR-08, §13 |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CHN-028 | Channel name already taken | Slack `name_taken` | Declare | Gap: naming fallback not stated. Assumption: suffix added and retried; channel created | Integration | §3.6 |
| TC-INT-CHN-029 | Re-open racing the archive job | archiveAt = now | Re-open and job fire concurrently | Final state: channel active (unarchived or never archived); never ARCHIVED on an active incident | Integration | I5 |
| TC-INT-CHN-030 | Closed → re-open → Closed | — | Close at T1, reopen, close at T2 | `archiveAt = T2 + delay`; no job for T1 remains | Integration | I5 |
| TC-INT-CHN-031 | Archive delay changed after Closed | Closed with 7 d | Admin sets 14 d | Gap: whether existing `archiveAt` is recomputed. Record behaviour | Integration | I5 |
| TC-INT-CHN-032 | L3 archive of old channel fails | `conversations.archive` 500 | Normal → restricted | `IncidentResource` points to new channel; old archive retried by `CHAT_ARCHIVE` job | Integration | L3, §10.2 |
| TC-INT-CHN-033 | L3 then B7 | INC-N → restricted → normal | Visibility changes | Ends on the new private channel; `private=true`; no third channel | Integration | L3, B7 |
| TC-INT-CHN-034 | Member event before channel exists | channel PENDING (Slack slow) | `IncidentMemberAdded` | Member present in private channel once created | Integration | §6 |
| TC-INT-CHN-035 | Restricted closed incident | INC-R Closed | Archive after delay | Private channel archived; status ARCHIVED | Integration | I5 |
| TC-INT-CHN-036 | Slack user not resolvable for invite | Firebreak user with no Slack identity | `RoleAssigned` | No invite attempted; no error status on channel | Integration | §6 |
| TC-INT-CHN-037 | `IncidentStateChanged` to RESOLVED | — | `to=RESOLVED` | Topic/pin updated; no archive scheduled (only on CLOSED) | Integration | §6, I5 |

### 2.10 Pinned "Current State" message (PIN)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-PIN-001 | Current state change updates pin | channel + pin exist | Change current state in web app (`CurrentStateUpdated`) | Slack `chat.update` on pinned message within 5 s (p95) | Integration + NFR | AC-12, FR-CTX-02 |
| TC-INT-PIN-002 | Pin content sources | — | Render pin | Body from `CurrentStateService.current`, "next update" from `CadenceService.status`, roles from `RoleAssignmentService.current` | Integration | §4.2, FR-CTX-02 |
| TC-INT-PIN-003 | Cadence change re-renders | — | `UpdateCadenceChanged` | "Next update due" re-rendered | Integration | §6 |
| TC-INT-PIN-004 | Updates coalesced for 2 s | — | 5 `CurrentStateUpdated` within 1.5 s | One `chat.update` with the latest content | Integration | §10.2 |
| TC-INT-PIN-005 | Pin recreated after L3 move | — | Normal → restricted | New pinned message in new channel; `PINNED_MESSAGE` resource updated | Integration | L3 |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-PIN-006 | At most one pinned message per incident | — | Redeliver `IncidentDeclared`; retry `CHAT_PIN_UPDATE` | One `PINNED_MESSAGE` resource; no second pin | Integration | §3.2 |
| TC-INT-PIN-007 | Event for incident without channel | channel FAILED | `CurrentStateUpdated` | No Slack call; latest state used when channel later created | Integration | §10.1 |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-PIN-008 | Out-of-order updates, latest wins | — | Events v2 then v1 delivered (v1 late) | Pinned text equals latest current state (re-read from `CurrentStateService`) | Integration | §10.2 |
| TC-INT-PIN-009 | Slack down during updates | Slack 5xx | 3 updates, then recovery | After recovery pin shows latest Current State | Integration | AC-15 |
| TC-INT-PIN-010 | Pinned message deleted in Slack | user deletes pin | Next `CurrentStateUpdated` | Gap: recovery not stated. Assumption: new message posted and pinned; resource updated | Integration | FR-CTX-02 |
| TC-INT-PIN-011 | Two updates 2.5 s apart | — | Update at 0 s and 2.5 s | Two edits (outside coalescing window) | Integration | §10.2 |

### 2.11 Comms chat and notification SPIs (CMS)

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CMS-001 | Post to incident channel | INC-N channel | `StakeholderChannelPublisher.postToIncidentChannel` | Message posted; `DeliveryReceipt` success with external id | Contract | §4.1, FR-COM-01 |
| TC-INT-CMS-002 | Post to company channel | Normal incident; company channel set | `postToBroadcastChannel` | Posted to configured company channel | Contract | §4.1, FR-COM-01 |
| TC-INT-CMS-003 | Channel ref validation | — | `isChannelRefValid` for existing / archived / unknown channel | true / false / false | Contract | §4.1 |
| TC-INT-CMS-004 | Email notification queued | — | `NotificationSender.send(recipient, EMAIL, msg)` | `DeliveryJob(EMAIL, QUEUED)`; returns at once | Integration | §4.1, §4.1 design decision |
| TC-INT-CMS-005 | Chat DM notification | Slack identity known | `send(recipient, CHAT_DM, msg)` | Slack DM sent | Contract | §4.1 |
| TC-INT-CMS-006 | SMS notification | — | `send(recipient, SMS, msg)` | SMS job via main vendor | Integration | §4.1 |
| TC-INT-CMS-007 | Per-incident order | — | 3 posts for INC-N queued while Slack slow | Delivered in enqueue order (per-key serial queue) | Integration | §10.2 |
| TC-INT-CMS-008 | [v1] Stakeholder subscriptions by chat/SMS | v1 | `send` with CHAT_DM / SMS for a follower | Delivered via the channel | Integration | FR-COM-06 |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CMS-009 | Restricted incident to company channel | INC-R | `postToBroadcastChannel` | Refused; no Slack call; failed `DeliveryReceipt` | Integration | NFR-08, §13 |
| TC-INT-CMS-010 | Slack down | Slack 5xx | `postToIncidentChannel` | Failed receipt (comms' worker retries; comms still sends email) | Integration | §4.1, §10.1 |
| TC-INT-CMS-011 | DM to user with no Slack identity | — | `send(CHAT_DM)` | Failed `DeliveryReceipt` with reason | Contract | §4.1 |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CMS-012 | Slack 429 with Retry-After | Slack 429 `Retry-After: 7` | Post | Next attempt not before 7 s | Integration | §10.2 |
| TC-INT-CMS-013 | Queued updates delivered in order after recovery | Slack down 10 min, 4 updates | Recover | 4 posts in original order | Integration | §10.1 |
| TC-INT-CMS-014 | Long message with unicode | — | 10,000-char update with emoji | Assumption: split or truncated per Slack limits; never dropped silently | Contract | §4.1 |

### 2.12 On-call tools (ONC)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-ONC-001 | PagerDuty current on-call | PD ACTIVE; schedule ref | `currentOnCall(ORG-A, ref)` | Responders with `UserId` matched by email | Contract | FR-PPL-03, §4.1 |
| TC-INT-ONC-002 | Opsgenie EU region | Opsgenie region EU | `currentOnCall` | Request to EU API host | Contract | §3.1 |
| TC-INT-ONC-003 | Grafana OnCall instance URL | instance `https://oncall.example.test` | `currentOnCall` | Request to that URL with API token | Contract | §3.1 |
| TC-INT-ONC-004 | Trigger escalation | PD | `trigger(org, ref, msg)` | PD incident created via escalation policy; provider ref returned | Contract | FR-PPL-04 |
| TC-INT-ONC-005 | Resolve escalation | ONC-004 | `resolve(org, providerRef)` | PD incident resolved | Contract | §4.1 |
| TC-INT-ONC-006 | PD acknowledged webhook | PD webhook endpoint; page with providerRef | Signed v3 `incident.acknowledged` to `/hooks/v1/oncall/{token}` | 202; exactly one `PagingService.recordProviderAck` for matching page | API | AC-18, FR-PPL-04 |
| TC-INT-ONC-007 | Opsgenie ack callback | header secret | Ack callback | One `recordProviderAck` | API | §3.1 |
| TC-INT-ONC-008 | Grafana OnCall ack callback | Authorization header | Ack callback | One `recordProviderAck` | API | §3.1 |
| TC-INT-ONC-009 | `tool()` and `isConnected` per bean | PD ACTIVE, Opsgenie not connected | Query beans | One bean per tool; PD `isConnected=true`, Opsgenie false | Integration | §4.1 |
| TC-INT-ONC-010 | Remote objects for catalog picker | PD | `GET remote-objects?type=services|schedules|escalation_policies` | Lists returned | API | §7.1, §8 RemoteObjectPicker |
| TC-INT-ONC-011 | [v1] Validator: existing reference | PD has policy P1 | `OnCallReferenceValidator` check P1 | Valid | Contract | D3 |
| TC-INT-ONC-012 | [v1] Validator: missing escalation policy | P9 absent | Check P9 | Invalid | Contract | AC-39, D3 |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-ONC-013 | PagerDuty unreachable on lookup | PD stub delay 30 s / connection refused | `currentOnCall` | Fails within 3 s (people uses its cache) | Integration | AC-19, §10.1 |
| TC-INT-ONC-014 | Trigger failure reported fast | PD 503 | `trigger` | Failure within 3 s | Integration | §10.1 |
| TC-INT-ONC-015 | PD bad signature | — | Wrong `X-PagerDuty-Signature` | 401; no ack call | API | §3.1 |
| TC-INT-ONC-016 | Ack for unknown page | — | Valid webhook, unknown providerRef | Assumption: 202, delivery logged; `recordProviderAck` either not called or rejected by people without error to PD | API | §3.4 |
| TC-INT-ONC-017 | Opsgenie wrong header secret | — | Wrong secret | 401 | API | §3.1 |
| TC-INT-ONC-018 | `isConnected` false when not ACTIVE-ish | PD NEEDS_REAUTH / DISCONNECTED | `isConnected` | Assumption: false | Integration | §4.1 |
| TC-INT-ONC-019 | [v1] Validator when PD down | PD unreachable | Check | "could not check" within 3 s | Integration | AC-39, D3 |
| TC-INT-ONC-020 | PD 401 on lookup | — | `currentOnCall` | Failure; connection → NEEDS_REAUTH | Integration | §3.3 |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-ONC-021 | PD webhook redelivery | ONC-006 | Same PD event id again | 200; still one ack call | API | §10.2 |
| TC-INT-ONC-022 | Ack then resolve webhooks | — | `incident.acknowledged` then `incident.resolved` | One ack. Gap: handling of provider `resolved` not stated | Integration | §3.4 |
| TC-INT-ONC-023 | Several on-call layers | PD returns 3 people | `currentOnCall` | All 3 returned with known/unknown matching per person | Contract | FR-PPL-03 |
| TC-INT-ONC-024 | 3 s budget boundary | stub delay 2.9 s / 3.1 s | `currentOnCall` | 2.9 s succeeds; 3.1 s times out at ~3 s | Integration | §4.1 |
| TC-INT-ONC-025 | Opsgenie region mismatch | key valid for US, region EU | Test connection | Error surfaced; not ACTIVE | Integration | §3.1 |
| TC-INT-ONC-026 | PD signature with several values | header `v1=bad,v1=good` (secret rotation) | Webhook | Assumption: accepted if any value matches | Unit | §3.1 |
| TC-INT-ONC-027 | Circuit OPEN | PD DOWN | `currentOnCall` | Immediate failure, no HTTP request | Integration | §3.3 |
| TC-INT-ONC-028 | Lookup with email in different case | PD email `Responder@X.test` | `currentOnCall` | Assumption: matched case-insensitively to responderA | Unit | §3.5 |

### 2.13 Direct paging delivery and acknowledgements (PGE)

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-PGE-001 | Web push page | responderA has 2 `PushSubscription`s | `DirectPageChannel(PUSH).deliver(org, cm, msg, ackLink)` | Web Push sent with VAPID to both endpoints; success `DeliveryResult` | Contract | §3.1, I2 |
| TC-INT-PGE-002 | SMS page via main vendor | — | `deliver(SMS)` | Main vendor accepted ≤ 3 s; success result | Contract | §4.1 |
| TC-INT-PGE-003 | Voice page | — | `deliver(VOICE)` | Voice call request accepted | Contract | §4.1 |
| TC-INT-PGE-004 | Slack DM page | Slack identity | `deliver(SLACK)` | DM sent with ack button | Contract | §4.1 |
| TC-INT-PGE-005 | SMS failover vendor | Main SMS vendor 503 | `deliver(SMS)` | Failover vendor used; success returned within 3 s | Integration | AC-36, I1 |
| TC-INT-PGE-006 | Voice failover vendor | Main voice 503 | `deliver(VOICE)` | Failover vendor; within 3 s | Integration | I1, §10.1 |
| TC-INT-PGE-007 | Ack link confirm page | valid ack token | `GET /hooks/v1/ack/{token}` | 200 confirm page; no acknowledge call | API | §7.2 |
| TC-INT-PGE-008 | Ack link POST acknowledges | valid token | `POST /hooks/v1/ack/{token}` | `PagingService.acknowledge` once | API | §7.2, FR-PPL-04 |
| TC-INT-PGE-009 | Voice keypress ack | — | Provider status callback with keypress | `PagingService.acknowledge` | API | §7.2 |
| TC-INT-PGE-010 | Delivery status callback | — | Signed `/hooks/v1/paging/{provider}/status` (delivered / failed) | `PagingService.recordDeliveryStatus` | API | §7.2 |
| TC-INT-PGE-011 | Slack DM ack button | — | Interaction from DM | `PagingService.acknowledge` | Integration | §3.4 PageAck |
| TC-INT-PGE-012 | Restricted page text | INC-R SEV1 "Payroll DB breach" | `deliver` SMS / VOICE / PUSH | Text "Restricted incident (SEV1) – open Firebreak"; title absent in all three | Unit + Contract | AC-20, NFR-08 |
| TC-INT-PGE-013 | Pages on high-priority pool | 10,000 EMAIL jobs queued | Page | Page dispatched without waiting behind emails | Integration | NFR-04 |
| TC-INT-PGE-014 | Idempotency key format | — | Page job | Key `page:{pageId}:{channel}:{attempt}` | Unit | §10.2 |
| TC-INT-PGE-015 | `isAvailable` per channel | — | Query PUSH/SMS/VOICE/SLACK | PUSH true when user has subscription; SMS/VOICE true (platform account); SLACK true when Slack ACTIVE | Integration | §4.1 |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-PGE-016 | Push provider fails | push service 500 | `deliver(PUSH)` | Failed `DeliveryResult` within 3 s | Integration | AC-17 |
| TC-INT-PGE-017 | Both SMS vendors fail | both 503 | `deliver(SMS)` | Failure within 3 s; no further retries by integrations (people moves to voice) | Integration | §10.2, NFR-02 |
| TC-INT-PGE-018 | Slack down for DM page | Slack 5xx | `deliver(SLACK)` | Fails fast (≤ 3 s) | Integration | §10.1 |
| TC-INT-PGE-019 | Expired ack token | issued at T | POST at T+1h01m | Rejected; no acknowledge. Assumption: 404/410 with page saying link expired | API | §7.2 |
| TC-INT-PGE-020 | Ack token single use | PGE-008 done | POST same token again | No second `acknowledge` | API | §7.2 |
| TC-INT-PGE-021 | Tampered ack token | — | Modify one char | Rejected; no acknowledge | API | §7.2 |
| TC-INT-PGE-022 | Status callback bad signature | — | Unsigned callback | 401; no `recordDeliveryStatus` | API | §7.2 |
| TC-INT-PGE-023 | GET never acknowledges | link preview bot GETs link 3 times | GET ×3 | Zero acknowledge calls | API | §7.2 |
| TC-INT-PGE-024 | Push with no subscriptions | user has none | `deliver(PUSH)` | Failure fast (Assumption: `isAvailable=false` and failed result) | Integration | §4.1 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-PGE-025 | Late failure after acceptance | push accepted, later failed | Provider status callback "failed" | `recordDeliveryStatus(failed)` so people can try SMS | Integration | AC-17 |
| TC-INT-PGE-026 | Ack at boundary | issued at T | POST at T+59m59s | Acknowledged | API | §7.2 |
| TC-INT-PGE-027 | Status callback for unknown job | — | Valid signature, unknown job id | Assumption: 200/202 logged, no owner call | API | §7.2 |
| TC-INT-PGE-028 | Duplicate status callbacks | — | Same callback twice | One `recordDeliveryStatus` | API | §10.2 |
| TC-INT-PGE-029 | Pages never batched | — | Two pages to same user within 100 ms | Two separate provider requests | Integration | NFR-04 |
| TC-INT-PGE-030 | Retry attempt key | attempt 1 failed | people re-requests (attempt 2) | New key `...:2`; attempt 1 not re-sent | Unit | §10.2 |
| TC-INT-PGE-031 | Failover only once inside budget | main fails at 2.5 s | `deliver(SMS)` | Failover tried only if budget remains; total return ≤ 3 s | Integration | §10.2, I1 |
| TC-INT-PGE-032 | Pages jump rate-limit queue | connection token bucket empty | Page via Slack DM | Page sent ahead of queued CHAT_POST jobs | Integration | §10.2 |

### 2.14 Web push registrations (PSH)

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-PSH-001 | VAPID public key | any user | `GET /integrations/push/vapid-public-key` | 200 public key (never private key) | API | §7.1, I2 |
| TC-INT-PSH-002 | Register browser | responderA | `POST /integrations/me/push-subscriptions` {endpoint, p256dh, auth, userAgent} | 2xx; `PushSubscription` stored; p256dh/auth encrypted; `createdAt` set | API | AC-37, I3 |
| TC-INT-PSH-003 | Many per user | — | Register Chrome and Firefox | Two rows for responderA | API | §3.2 |
| TC-INT-PSH-004 | List own registrations | — | GET | Only caller's subscriptions; keys not returned | API | §7.1 |
| TC-INT-PSH-005 | Remove registration | — | DELETE own | Row deleted | API | §7.1 |
| TC-INT-PSH-006 | 410 deletes subscription | — | Push service answers 410 | That `PushSubscription` deleted | Integration | AC-37 |
| TC-INT-PSH-007 | 404 deletes subscription | — | Push service 404 | Deleted | Integration | §3.2 |
| TC-INT-PSH-008 | `UserDeactivated` deletes registrations | 2 subs | Publish `UserDeactivated` | Both deleted | Integration | §6 |
| TC-INT-PSH-009 | No phone numbers stored | — | Schema + data scan of integrations tables | No phone-number column/value anywhere | Integration | AC-37, I3 |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-PSH-010 | Missing keys | — | POST without `p256dh` | 400 `ValidationException` | API | §3.2 |
| TC-INT-PSH-011 | Non-HTTPS endpoint | — | `endpoint: http://...` | Assumption: 400 | API | NFR-06 |
| TC-INT-PSH-012 | Delete another user's subscription | viewerA's id | responderA DELETE | 404 | API | §7.1 |
| TC-INT-PSH-013 | Unauthenticated | — | GET / POST | 401 | API | §7.1 |
| TC-INT-PSH-014 | Phone number in body | — | POST with `phone` field | Ignored/rejected; nothing stored | API | I3 |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-PSH-015 | Re-register same endpoint | — | POST same endpoint twice | Assumption: one row (upsert) | API | §3.2 |
| TC-INT-PSH-016 | `lastSuccessAt` updated | — | Successful push | `lastSuccessAt` = now | Integration | §3.2 |
| TC-INT-PSH-017 | 429 does not delete | — | Push service 429 | Subscription kept | Integration | §3.2 |
| TC-INT-PSH-018 | Deactivated user's other data | — | `UserDeactivated` | `ExternalIdentity` rows also deleted (see IDN) | Integration | §6 |

### 2.15 Email delivery and feedback (EML)

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-EML-001 | Status page email headers | — | `StatusEmailSender.send(StatusEmail)` confirmation | Sent email has `List-Unsubscribe` and `List-Unsubscribe-Post` headers | Contract | AC-22, FR-COM-04b |
| TC-INT-EML-002 | Bounce webhook to statuspage | signed bounce with `SubscriberId` metadata | POST `/hooks/v1/email/{provider}/events` | Verified; `statuspage.api.SubscriberDeliveryFeedback` called with that subscriber | API | AC-22 |
| TC-INT-EML-003 | Complaint webhook to statuspage | signed complaint | POST | `SubscriberDeliveryFeedback` called | API | AC-22 |
| TC-INT-EML-004 | Feedback idempotent per provider message id | EML-002 | Same event again | One feedback call; 200 duplicate | API | AC-22 |
| TC-INT-EML-005 | Internal update emails | — | `NotificationSender.send(EMAIL)` | One EMAIL job; sent via transactional provider | Integration | FR-COM-01 |
| TC-INT-EML-006 | Double opt-in confirmation email | — | `StatusEmailSender.send` confirmation type | Delivered with confirm link and unsubscribe headers | Contract | FR-COM-04b |
| TC-INT-EML-007 | [v1] Other email SPIs queue jobs | v1 | `ActionNotifier.send`, `PirReminderSender.send`, `AdminNotifier.notifyAdmins` | One EMAIL job each; return at once | Integration | §4.1 |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-EML-008 | Bounce with bad signature | — | Unsigned bounce | 401; no feedback call | API | AC-22 |
| TC-INT-EML-009 | Provider down 24 h | email provider 503 | Queue email | Retries with backoff for 24 h, then DEAD; caller's api told | Integration | §10.1, §10.2 |
| TC-INT-EML-010 | 4xx permanent reject | provider 400 invalid address | Send | Not retried; job FAILED/DEAD; caller told | Integration | §10.2 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-EML-011 | Bounce for non-status-page email | bounce without `SubscriberId` | POST | Gap: routing for comms/auth email bounces not stated; Assumption logged only | API | §7.2 |
| TC-INT-EML-012 | Unicode / IDN recipient | — | Send to `user@exämple.test` | Accepted and encoded per provider | Contract | §4.1 |
| TC-INT-EML-013 | Email job idempotency | — | Enqueue same idempotency key twice | One job, one email | Integration | §3.2 |

### 2.16 Video bridges (VID)

#### 2.16.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-VID-001 | Zoom meeting on declaration | Zoom ACTIVE, default provider Zoom | `IncidentDeclared` | Meeting created; `IncidentLinkService.setLink(INC-N, VIDEO, joinUrl, label)`; `IncidentResource(VIDEO_BRIDGE, CREATED)`; shown by `GET /incidents/{id}/integrations` | Integration + API | AC-25, FR-DEC-04 |
| TC-INT-VID-002 | Google Meet as default | Meet default | `IncidentDeclared` | Meet created; link set | Integration | §3.1 |
| TC-INT-VID-003 | Default provider when both connected | Zoom + Meet; default Meet | Declare | Only Meet called | Integration | §8 VideoSettingsForm |
| TC-INT-VID-004 | Provider down → fallback static URL | Zoom 503; fallback URL set | Declare | Incident continues; fallback URL passed to `setLink`; Retry offered | Integration | §10.1 |
| TC-INT-VID-005 | Retry bridge | VIDEO_BRIDGE FAILED; Zoom recovered | POST retry `VIDEO_BRIDGE` | Meeting created; link updated; `CREATED` | API | §7.1 |

#### 2.16.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-VID-006 | Provider down, no fallback | Zoom 503, no fallback | Declare | Resource `FAILED`; `IncidentResourceStatusChanged(error)`; incident declare unaffected | Integration | §10.1 |
| TC-INT-VID-007 | Duplicate declaration event | — | Redeliver `IncidentDeclared` | One meeting (idempotent on (incidentId, VIDEO_BRIDGE)) | Integration | §3.2 |
| TC-INT-VID-008 | Zoom 401 | — | Declare | Connection → NEEDS_REAUTH; fallback URL if set | Integration | §3.3 |

#### 2.16.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-VID-009 | No video connector | none connected, no fallback | Declare | Gap: not stated. Assumption: no VIDEO_BRIDGE resource; nothing failed | Integration | FR-DEC-04 |
| TC-INT-VID-010 | Timeout after meeting created | Zoom times out but created meeting | Retry | Gap: Zoom has no idempotency key; possible duplicate meeting; record | Integration | §10.2 |
| TC-INT-VID-011 | Restricted incident meeting name | INC-R | Declare | Gap: spec silent on meeting topic for restricted. Expected (NFR-08 spirit): title not in meeting topic | Integration | NFR-08 |

### 2.17 Jira Cloud two-way sync and issue trackers (JIR)

#### 2.17.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-JIR-001 | Create follow-up issue | Jira ACTIVE; project OPS; mappings set | `IssueTracker.create` for follow-up A-1 | One Jira issue with Firebreak id property, mapped status/priority/due date; `SyncLink(FOLLOW_UP_ACTION, LINKED, externalId, externalUrl, lastPushedVersion)`; `RemoteIssue` returned | Contract | FR-ACT-05, D5 |
| TC-INT-JIR-002 | Create retried after timeout | Jira creates issue but response times out | Job retried | Search by Firebreak id property finds existing issue; exactly one issue in Jira | Integration | AC-21, §10.2 |
| TC-INT-JIR-003 | Jira status change reaches actions | A-1 linked | Signed `jira:issue_updated` (status → Done) to `/hooks/v1/issues/{token}` | 202; `ExternalIssueSync.applyRemoteChange` with mapped status `done`, `remoteVersion`, `changedAt` | API | AC-21, FR-ACT-05 |
| TC-INT-JIR-004 | No echo of own update | JIR-003 causes action update | `IssueTracker.update` pushes; Jira sends webhook with `remoteVersion == lastPushedVersion` | Inbound change ignored; no `applyRemoteChange`; no further push | Integration | AC-21, §10.2 |
| TC-INT-JIR-005 | Update pushes mapped fields | A-1 linked | `update` with title, assignee, status, priority, dueDate | Jira edit/transition calls use status and priority mappings; assignee via `ExternalIdentity` | Contract | §3.4, §8 JiraSettingsForm |
| TC-INT-JIR-006 | Fetch by key | — | `fetch(OPS-1)` | `RemoteIssue` | Contract | §4.1 |
| TC-INT-JIR-007 | Link existing issue by key | follow-up A-3; issue OPS-123 exists | Link A-3 to OPS-123 | `fetch(OPS-123)` on org's site; Firebreak id property set on OPS-123; no create call; `SyncLink LINKED` | Integration | AC-33, I7 |
| TC-INT-JIR-008 | Linked issue status flows back | JIR-007 | Status change on OPS-123 webhook | `ExternalIssueSync.applyRemoteChange` for A-3 | Integration | AC-33, I7 |
| TC-INT-JIR-009 | Remote delete | A-1 linked | `jira:issue_deleted` | `ExternalIssueSync.remoteIssueDeleted`; `SyncLink` → UNLINKED (Assumption) | API | §3.4 |
| TC-INT-JIR-010 | Per-field last-writer-wins | local title edit at T2, remote title at T1 < T2 | Remote webhook arrives | Remote title not applied; other changed fields from remote applied | Unit | §10.2 |
| TC-INT-JIR-011 | Concurrent edits of different fields | local status, remote dueDate | Sync both ways | Both kept | Integration | §10.2 |
| TC-INT-JIR-012 | Restricted sync enabled | `sync restricted incidents` on | Follow-up of INC-R | Issue created | Integration | NFR-08, §8 |
| TC-INT-JIR-013 | `type()` and `isConnected` | Jira ACTIVE | Query bean | `JIRA`, true | Integration | §4.1 |
| TC-INT-JIR-014 | [v1] Linear two-way sync | Linear connected | create, webhook (HMAC) | Same rules as Jira | Contract | FR-ACT-05 |
| TC-INT-JIR-015 | [v1] GitHub Issues two-way sync | GitHub App | create; webhook with `X-Hub-Signature-256` | Same rules | Contract | FR-ACT-05 |

#### 2.17.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-JIR-016 | Unknown key on link | — | Link A-3 to OPS-999 (404 in Jira) | `IssueTracker.fetch` returns error; no property set; no `SyncLink` | Integration | AC-33 |
| TC-INT-JIR-017 | Bad webhook HMAC | — | Wrong secret | 401; no `applyRemoteChange` | API | §3.1 |
| TC-INT-JIR-018 | Issue without Firebreak link | — | Webhook for OPS-500 (no property/link) | Ignored; 202; no actions call | Integration | §10.2 |
| TC-INT-JIR-019 | Restricted sync off by default | default settings | Follow-up of INC-R | No Jira call; follow-up stays local | Integration | NFR-08 |
| TC-INT-JIR-020 | Jira 400 validation error | Jira rejects field | `update` | Not retried; job failed; error returned to `actions` | Integration | §10.2 |
| TC-INT-JIR-021 | Key from another org's site | ORG-A links key that only exists on `J-B` | Link | `fetch` on ORG-A site fails; error | Integration | I7, common §3.5 |
| TC-INT-JIR-022 | Jira Data Center URL | — | Connect a server URL | Not supported (see CAT-009) | API | I4 |

#### 2.17.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-JIR-023 | Jira down: changes queued in order | Jira 503 | 3 updates to A-1, then recovery | Follow-up editable in Firebreak throughout; 3 updates pushed in order after recovery | Integration | §10.1, §10.2 |
| TC-INT-JIR-024 | Jira 429 with Retry-After | — | Update | Waits `Retry-After` | Integration | §10.2 |
| TC-INT-JIR-025 | Webhook redelivery | — | Same webhook twice | One `applyRemoteChange` | API | §10.2 |
| TC-INT-JIR-026 | Out-of-order webhooks | changes v2 then v1 | Deliver | Older change not applied over newer (per-field timestamp) | Unit | §10.2 |
| TC-INT-JIR-027 | Key already linked to another follow-up | OPS-123 linked to A-3 | Link A-4 to OPS-123 | Gap: not stated. Assumption: 409 / error, no second link | Integration | §3.2, I7 |
| TC-INT-JIR-028 | Unmapped Jira status | status "Blocked" has no mapping | Webhook | Gap: not stated. Assumption: status ignored, other fields applied, logged | Integration | §8 |
| TC-INT-JIR-029 | Jira assignee with no Firebreak match | — | Webhook assignee change | Gap: assignee `userId` unknown. Assumption: assignee field skipped | Integration | §3.4 |
| TC-INT-JIR-030 | One link per (localType, localId, connection) | — | Create twice for A-1 | One `SyncLink`; one issue | Integration | §3.2 |
| TC-INT-JIR-031 | Restricted → normal after create skipped | INC-R follow-up unsynced; incident made normal | Next update | Gap: whether backfill create happens; record | Integration | NFR-08 |

### 2.18 Outbound webhooks (OWH)

#### 2.18.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-OWH-001 | Create webhook | adminA | `POST /integrations/webhooks` {url https public, eventTypes} | 2xx; secret shown once; `includeRestricted=false` default; `AuditEvent` | API | §7.1, §3.2 |
| TC-INT-OWH-002 | Signed delivery headers | webhook for `IncidentDeclared` | `IncidentDeclared` | POST with `X-Firebreak-Event: incident.declared.v1`, `X-Firebreak-Delivery` uuid, `X-Firebreak-Timestamp`, `X-Firebreak-Signature` = HMAC-SHA256(secret, `timestamp.body`) verifiable | Contract | AC-23, §7.3 |
| TC-INT-OWH-003 | Body envelope | — | Any event | Body `{id, type, orgId, occurredAt, data}` with ids and changed values | Contract | §7.3 |
| TC-INT-OWH-004 | All MVP event types | subscribed to all | Fire `IncidentDeclared`, `IncidentStateChanged`, `IncidentSeverityChanged`, `StatusUpdatePublished`, `ActionCreated`, `ActionStatusChanged` | One delivery each with matching type | Contract | §7.3, §6 |
| TC-INT-OWH-005 | Resolve / reopen / close via state event | — | `IncidentStateChanged` to RESOLVED, reopened=true, CLOSED | `data.to` and `data.reopened` carry the change; no separate types | Contract | §7.3 |
| TC-INT-OWH-006 | Event type filter | subscribed to `IncidentDeclared` only | `ActionCreated` | Not sent | Integration | §3.2 |
| TC-INT-OWH-007 | 500 retried with backoff | receiver 500 twice then 200 | Event | 3 attempts at ~1 s, ~2 s (jitter) | Integration | AC-23, §10.2 |
| TC-INT-OWH-008 | Restricted excluded by default | `includeRestricted=false` | `IncidentDeclared` for INC-R | No delivery | Integration | AC-23, NFR-08 |
| TC-INT-OWH-009 | Restricted included when enabled | `includeRestricted=true` | INC-R event | Delivered | Integration | AC-23 |
| TC-INT-OWH-010 | Test ping | — | `POST /webhooks/{id}/test` | Signed `ping` sent | API | §7.1 |
| TC-INT-OWH-011 | Delivery attempts list | — | `GET /webhooks/{id}/deliveries` | Attempts with status codes and times | API | §7.1 |
| TC-INT-OWH-012 | Redeliver | failed delivery | `POST .../deliveries/{id}/redeliver` | Re-sent, newly signed | API | §7.1 |
| TC-INT-OWH-013 | Auto-disable after 50 failures over ≥ 24 h | receiver always 500 | 50 consecutive failures spanning 25 h | `enabled=false`; `OutboundWebhookDisabled(consecutiveFailures=50)` | Integration | §10.2, §5 |
| TC-INT-OWH-014 | Success resets counter | 30 failures | One 200 | `consecutiveFailures=0` | Integration | §3.2 |
| TC-INT-OWH-015 | Update and delete | — | PATCH eventTypes; DELETE | Applied; `AuditEvent`s | API | §7.1, NFR-07 |
| TC-INT-OWH-016 | [v1] `StatusWebhookSender.post` | — | `post(url, json, signingSecretRef, idempotencyKey)` | Signed POST; `WebhookResult`; SSRF guard applied | Contract | §4.1, FR-COM-04e |

#### 2.18.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-OWH-017 | Private IP URL rejected on create | — | URLs resolving to 10.0.0.5, 127.0.0.1, 169.254.169.254, 192.168.1.1, ::1, fc00::1 | 400 `ValidationException` each | API | AC-24, NFR-06 |
| TC-INT-OWH-018 | Private IP at send time (DNS rebinding) | public at create, private later | Event | Not sent; delivery failed with SSRF reason | Integration | AC-24 |
| TC-INT-OWH-019 | Redirect to private range | receiver 302 → `http://10.0.0.5` | Event | Redirect not followed | Integration | NFR-06 |
| TC-INT-OWH-020 | Non-HTTPS URL | — | `http://example.com/hook` | 400 | API | §3.2 |
| TC-INT-OWH-021 | Responder cannot manage | responderA | GET/POST/PATCH/DELETE webhooks | 403 | API | §7.1 |
| TC-INT-OWH-022 | 4xx not retried | receiver 400 | Event | One attempt | Integration | §10.2 |
| TC-INT-OWH-023 | 50 failures within < 24 h | 50 fails in 2 h | — | Still enabled | Integration | §10.2 |
| TC-INT-OWH-024 | 49 failures over 30 h | — | — | Still enabled | Integration | §10.2 |
| TC-INT-OWH-025 | Disabled webhook | `enabled=false` | Event | Nothing sent | Integration | §3.2 |
| TC-INT-OWH-026 | Secret never returned | — | GET list/detail | No secret | API | NFR-06 |
| TC-INT-OWH-027 | Cross-org | ORG-B event | — | Never sent to ORG-A webhooks; ORG-B webhook id → 404 for adminA | Integration | common §3.5 |

#### 2.18.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-OWH-028 | 408 and 429 retried | receiver 429 `Retry-After: 30` | Event | Retried, not before 30 s; 408 retried | Integration | §10.2 |
| TC-INT-OWH-029 | Timeout counts as failure | receiver hangs | Event | Retried with backoff | Integration | §10.2 |
| TC-INT-OWH-030 | Retry horizon | always 500 | 24 h elapses | Job DEAD; backoff capped at 10 min | Integration | §10.2 |
| TC-INT-OWH-031 | Source event redelivered | same `eventId` twice | — | One delivery (idempotency key) | Integration | §10.2 |
| TC-INT-OWH-032 | Obfuscated private address | `https://2130706433/`, `https://0x7f.1/`, IPv4-mapped IPv6 `::ffff:10.0.0.1` | Create | 400 | Unit | AC-24 |
| TC-INT-OWH-033 | Redelivery delivery id | — | Redeliver | Gap: whether `X-Firebreak-Delivery` is reused; record | Contract | §7.3 |
| TC-INT-OWH-034 | Incident turns restricted mid-life | INC-N later restricted | Later events | Not sent without `includeRestricted` | Integration | NFR-08 |

### 2.19 Status page publishing SPIs (STP)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-STP-001 | Put / delete / purge files | CDN stub | `StaticSiteStore.put`, `delete`, `purge` | Object stored/removed; CDN purge called | Contract | §4.1, NFR-08a |
| TC-INT-STP-002 | Bind subdomain | — | `SiteHosting.bindSubdomain` then `unbind` | Bound / removed | Contract | §4.1 |
| TC-INT-STP-003 | [v1] Custom domain | — | `requestCustomDomain`, `checkCustomDomain` | Request recorded; status reflects DNS/cert state | Contract | FR-COM-04c |
| TC-INT-STP-004 | CDN publish failure retried | CDN 503 | `CDN_PUBLISH` job | Retried from outbox; last published files still served | Integration | NFR-08a, §10.1 |
| TC-INT-STP-005 | [v1] Status SMS | — | `StatusSmsSender.send(e164, text, key)` twice with same key | One SMS | Integration | FR-COM-04e |
| TC-INT-STP-006 | [v1] SignupQueue poll and ack | 3 sign-ups written while API down | `poll(10)`, `ack` each | 3 returned; after ack not returned again | Integration | AC-42, E6 |
| TC-INT-STP-007 | [v1] poll respects max | 5 queued | `poll(2)` | 2 returned | Integration | E6 |
| TC-INT-STP-008 | [v1] Un-acked messages reappear | polled, not acked | Visibility timeout passes; poll | Assumption: returned again | Integration | E6 |
| TC-INT-STP-009 | Subdomain already taken | — | `bindSubdomain` existing name | Gap: error contract not stated | Contract | §4.1 |
| TC-INT-STP-010 | Status email via outbox | — | `StatusEmailSender.send` | Queued, returns at once | Integration | §4.1 |

### 2.20 Billing provider (BIL)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-BIL-001 | Checkout and portal URLs | billing stub | `checkoutUrl(org, PAID, 8)`, `portalUrl(org)` | URLs returned synchronously | Contract | §4.1, A1 |
| TC-INT-BIL-002 | Seat and plan change via outbox | — | `requestSeatQuantity`, `requestPlanChange` | Jobs queued and sent; retry on failure | Integration | §4.1 |
| TC-INT-BIL-003 | Signed seat-change webhook | — | POST `/hooks/v1/billing/{provider}/events` | 202; `SubscriptionSync.applySubscription` once for org from provider customer id | API | AC-41, A1 |
| TC-INT-BIL-004 | Duplicate billing webhook | BIL-003 | Same event again | 200; no second call | API | AC-41 |
| TC-INT-BIL-005 | Bad signature | — | Tampered | 401; nothing reaches `admin` | API | AC-41 |
| TC-INT-BIL-006 | Provider down for seat request | billing 503 | `requestSeatQuantity` | Retried; caller not blocked | Integration | §4.1 |
| TC-INT-BIL-007 | Unknown customer id | — | Signed event for unknown customer | Gap: not stated. Assumption: logged, no admin call | API | §7.2 |
| TC-INT-BIL-008 | Out-of-order subscription events | newer then older | Deliver | Both passed; ordering left to `admin` (idempotent) — Gap | Integration | §7.2 |

### 2.21 Auth emails and admin notices (AUT)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-AUT-001 | Login link queued | — | `AuthEmailSender.sendLoginLink(org, userId, email, link, INC-N)` | One high-priority EMAIL job; returns at once | Integration | AC-40, A7, B1 |
| TC-INT-AUT-002 | Provider down does not block | email 503 | `sendLoginLink` | Returns at once; job retried | Integration | AC-40 |
| TC-INT-AUT-003 | Invite and password reset | — | `sendInvite`, `sendPasswordReset` | One job each | Integration | §4.1, B1 |
| TC-INT-AUT-004 | Auth email ahead of bulk mail | 5,000 status emails queued | `sendLoginLink` | Sent before the bulk queue drains | Integration | §4.1 high priority |
| TC-INT-AUT-005 | Link not logged | — | Send | One-time link value absent from logs | Integration | NFR-06 |
| TC-INT-AUT-006 | [v1] Admin notices | — | `AdminNotifier.notifyAdmins` | Job queued to org admins | Integration | §4.1 |

### 2.22 Outbox, retries, ordering, rate limits (JOB)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-JOB-001 | Backoff schedule | always 503 | Run job | Delays ≈ 1, 2, 4 … s with jitter, capped at 10 min | Unit | §10.2 |
| TC-INT-JOB-002 | Retry horizon 24 h then DEAD | — | Advance 24 h | `status=DEAD`; caller told via its api | Integration | §10.2 |
| TC-INT-JOB-003 | Retry-After honoured | 429 `Retry-After: 120` | — | Next attempt ≥ 120 s | Unit | §10.2 |
| TC-INT-JOB-004 | 4xx not retried except 408/429 | 400, 404, 409, 408, 429 | — | 400/404/409: one attempt; 408/429: retried | Unit | §10.2 |
| TC-INT-JOB-005 | Survives restart | job IN_FLIGHT; kill app | Restart | Job resumed; remote effect once (idempotency check) | Integration | §3.2 |
| TC-INT-JOB-006 | Unique idempotency key | — | Enqueue `channel:{incidentId}` twice | One job | Integration | §3.2, §10.2 |
| TC-INT-JOB-007 | Token bucket per connection | Slack limit 1/s | 10 posts | Spread to provider limit; no 429 storm | Integration | §10.2 |
| TC-INT-JOB-008 | Page priority | full queues | Page job | Dispatched first | Integration | §3.2, NFR-04 |
| TC-INT-JOB-009 | Per-key serial queue | — | Updates for action A-1 and incident INC-N interleaved | Each key in order; keys run in parallel | Integration | §10.2 |
| TC-INT-JOB-010 | Remote check before create | `IncidentResource` CREATED | Retry `INCIDENT_RESOURCE` job | No second remote create | Integration | §10.2 |
| TC-INT-JOB-011 | Fire-and-forget returns at once | provider delay 30 s | `NotificationSender.send(EMAIL)` | Returns < 100 ms | Integration | §4.1 design decision |

### 2.23 Degraded mode (DEG)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-DEG-001 | Slack 5xx: incident run in web UI | Slack 500 | Declare and update in web UI | Both succeed without waiting on Slack; channel job retried | E2E | AC-15, NFR-02 |
| TC-INT-DEG-002 | Channel created after recovery with latest state | DEG-001; state changed twice | Slack recovers | Channel created; Current State = latest; queued updates posted in order | Integration | AC-15, §10.1 |
| TC-INT-DEG-003 | Channel FAILED after 24 h | Slack down 24 h | — | `CHAT_CHANNEL` FAILED; `IncidentResourceStatusChanged(FAILED)`; Retry shown | Integration | §10.1 |
| TC-INT-DEG-004 | Slack page fails fast | Slack down | `deliver(SLACK)` | Failure ≤ 3 s | Integration | §10.1 |
| TC-INT-DEG-005 | Core functions never wait on third parties | all stubs delayed 30 s | Declare, update, action, timeline via API | p95 unchanged vs baseline (< 2 s) | NFR | NFR-02 |
| TC-INT-DEG-006 | Docs / changes / CDN queued | providers down | Export, fetchChanges, publish | Export/publish queued and retried; change backfill partial + warning | Integration | §10.1 |
| TC-INT-DEG-007 | Health banner says what still works | Slack DOWN | Load app | `IntegrationHealthBanner` shows Slack DOWN and that web UI/paging still work | E2E | NFR-02, §8 |

### 2.24 Identity mapping (IDN)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-IDN-001 | List identities | Slack identities exist | `GET .../{id}/identities` | Matched (EMAIL / MANUAL / PROVISIONED) and unmatched users | API | §7.1 |
| TC-INT-IDN-002 | Manual match | unmatched `U-9` | `PUT .../identities/U-9` {userId} | `matchedBy=MANUAL`; `AuditEvent` | API | §7.1, NFR-07 |
| TC-INT-IDN-003 | One user per external user per connection | U-9 → viewerA | PUT U-9 → responderA | Single row now responderA | Integration | §3.2 |
| TC-INT-IDN-004 | Match to other org's user | — | PUT userId of ORG-B | 400 / 404; no row | API | common §3.5 |
| TC-INT-IDN-005 | Non-admin | responderA | GET / PUT | 403 | API | §7.1 |
| TC-INT-IDN-006 | `UserDeactivated` removes identities | viewerA has 2 identities | Publish event | Rows deleted | Integration | §6 |

### 2.25 Microsoft Teams [v1] (TMS)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-TMS-001 | [v1] Valid Bot Framework JWT | Teams connected | POST `/hooks/v1/teams/messages` | Processed; routed by tenant id | API | §7.2, D1 |
| TC-INT-TMS-002 | [v1] Invalid JWT | — | Bad / expired JWT | 401 | API | §3.1 |
| TC-INT-TMS-003 | [v1] Channel lifecycle parity | Teams default | Declare / restrict / close | Same rules as §3.6 where API allows | Integration | §3.6 |
| TC-INT-TMS-004 | [v1] `/incident update` from Teams | — | Command | `publishNow(INTERNAL, CHAT)` | Integration | E4 |
| TC-INT-TMS-005 | [v1] Same `ChatPlatform` flows | — | Run SLK flow suite against Teams adapter | Pass | Integration | §4.3 |

### 2.26 Change sources [v1] (CHG)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-CHG-001 | [v1] GitHub deploy event | GitHub App | Signed `X-Hub-Signature-256` webhook | `NormalisedChange(DEPLOY)` stored | API | FR-CTX-04 |
| TC-INT-CHG-002 | [v1] GitLab | — | `X-Gitlab-Token` correct / wrong | 202 / 401 | API | §3.1 |
| TC-INT-CHG-003 | [v1] ArgoCD and Jenkins | — | Endpoint token + header secret | 202; wrong secret 401 | API | §3.1 |
| TC-INT-CHG-004 | [v1] LaunchDarkly flag change | — | `X-LD-Signature` valid / invalid | `FLAG_CHANGE` stored / 401 | API | §3.1 |
| TC-INT-CHG-005 | [v1] fetchChanges | changes for svc-db and svc-api | `ChangeSource.fetchChanges(org, [svc-db], from, to)` | Only svc-db changes within window as `ChangeRecord`s | Integration | §3.4 |
| TC-INT-CHG-006 | [v1] Timeout 10 s, partial result | one source slow | fetchChanges | Returns within 10 s with partial result and warning | Integration | §4.1, §10.1 |
| TC-INT-CHG-007 | [v1] GitHub delivery dedup | same `X-GitHub-Delivery` | Twice | 200 second time; one change | API | §10.2 |
| TC-INT-CHG-008 | [v1] isConfigured | not connected | Query | false | Integration | §4.1 |
| TC-INT-CHG-009 | [v1] Org isolation | ORG-B changes | ORG-A fetch | None from ORG-B | Integration | common §3.5 |

### 2.27 Docs exports [v1] (DOC)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-DOC-001 | [v1] Confluence export | Confluence connected | `export(org, doc, null)` | Page created; `ExternalDocRef`; `SyncLink(PIR_EXPORT)` | Contract | FR-DOC-08 |
| TC-INT-DOC-002 | [v1] Re-export updates previous | DOC-001 | `export(org, doc, previous)` | Same page updated, not duplicated | Contract | §4.1 |
| TC-INT-DOC-003 | [v1] Google Docs and Notion | — | export | Doc created with ref | Contract | FR-DOC-08 |
| TC-INT-DOC-004 | [v1] Provider down | 503 | export | Queued and retried | Integration | §10.1 |

### 2.28 AI providers [Later] (AI)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-AI-001 | [Later] Summary / drafts | LLM stub | `SummaryGenerator.summarise`, `UpdateDraftAssistant.draft`, `PirNarrativeDrafter.draft` | Calls LLM; draft returned; timeline read via `TimelineQueries` | Contract | FR-CTX-09, FR-COM-09, FR-DOC-09 |
| TC-INT-AI-002 | [Later] Channel history | — | `ChannelHistorySource.messages(incidentId, from, to)` | Messages from incident channel in range | Contract | §4.1 |
| TC-INT-AI-003 | [Later] Org API key never returned | org key stored | GET connection | Key absent | API | NFR-06 |

### 2.29 Module boundaries and architecture (ARC)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-ARC-001 | Only app depends on integrations | — | Spring Modulith `verify()` / ArchUnit | No module other than `firebreak-app` references `com.firebreak.integrations` | Unit (arch) | §4.3, common §3.2 |
| TC-INT-ARC-002 | Uses only other modules' `api` | — | ArchUnit | No import of `*.internal..` of other modules | Unit (arch) | §9 |
| TC-INT-ARC-003 | Public package content | — | Inspect `integrations.api` | Only events (§5) and `IntegrationHealthQuery` | Unit (arch) | §4.3 |
| TC-INT-ARC-004 | One `ChatPlatform` port | — | Inspect | Slack adapter implements it (Teams in v1) | Unit (arch) | §4.3 |
| TC-INT-ARC-005 | Every listed SPI has an implementation bean | MVP context | Start context | Beans for each MVP SPI in §4.1 (one `OnCallProvider` per tool, `IssueTracker` JIRA) | Integration | §4.1 |
| TC-INT-ARC-006 | SPIs not implemented here | — | Inspect beans | No `TimelineDigestSource`, `PastIncidentSource`, `AuditVisibilityFilter` in integrations | Integration | §4.1 |
| TC-INT-ARC-007 | Feature results via owner apis, not events | — | Inspect | Ack/status/sync results go through `PagingService` / `ExternalIssueSync`, never integrations events | Unit (arch) | §4.1 |

### 2.30 Frontend `features/integrations` (UI)

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-INT-UI-001 | IntegrationsPage grid | adminA | Open `/integrations` | Cards grouped by category with status badges; v1 items "coming later"; replaces `PlaceholderPage` | E2E | §8 |
| TC-INT-UI-002 | Non-admin read-only | viewerA | Open `/integrations` | Health only; no Connect/Manage actions | E2E | §8 |
| TC-INT-UI-003 | ConnectDialog tests before save | — | API-key form submit with failing key | Error shown; nothing saved | E2E | §8 |
| TC-INT-UI-004 | OAuth connect | — | Connect Slack | Redirect to provider, back to detail page ACTIVE | E2E | §8 |
| TC-INT-UI-005 | AlertSourceSetup | — | Open Alertmanager detail | URL with copy button; secret shown once (absent after reload); per-tool steps; link to catalog alert match rules | E2E | §8, D4 |
| TC-INT-UI-006 | SlackSettingsForm | — | Edit archive days | Default 7; values outside 0–90 rejected inline | Component | §8, I5 |
| TC-INT-UI-007 | JiraSettingsForm | — | Open | Site, project, issue type, status mapping (todo/in progress/done/abandoned), priority mapping, sync restricted off by default | Component | §8 |
| TC-INT-UI-008 | VideoSettingsForm and OnCallSettingsForm | — | Edit | Default provider, fallback URL; region / instance URL, matching summary | Component | §8 |
| TC-INT-UI-009 | DisconnectDialog requires typed name | — | Confirm with wrong name | Button disabled until exact name typed | Component | §8 |
| TC-INT-UI-010 | HealthPanel "Test now" | — | Click | `POST .../test`; status refresh | E2E | §8 |
| TC-INT-UI-011 | DeliveryLog and IdentityMappingTable | — | Open tabs | Outcomes + excerpt; unmatched users, manual match, PROVISIONED shown | E2E | §8 |
| TC-INT-UI-012 | WebhooksPage | — | Create, test, redeliver | Secret shown once; delivery log | E2E | §8 |
| TC-INT-UI-013 | IntegrationHealthBanner live | Slack goes DOWN | Real-time `ConnectionStatusChanged` | Banner appears without reload; hides on recovery | E2E | §8, AC-4 |
| TC-INT-UI-014 | IncidentIntegrationsPanel | B7 incident; Closed incident | Open incident page | Private-channel note; "archives on <date>" / "archived"; Retry on FAILED; live via `IncidentResourceStatusChanged` | E2E | §8, B7, I5 |
| TC-INT-UI-015 | RemoteObjectPicker | catalog service form | Pick PD escalation policy | Options loaded from remote-objects | E2E | §8 |
| TC-INT-UI-016 | PushOptIn | any user | Allow notifications | Subscription registered; browser list shown; no phone field | E2E | §8, I3 |
| TC-INT-UI-017 | Exports via index.ts | — | Lint / import check | Other features import only from `features/integrations/index.ts` | Unit | §8 |

---

## 3. Event contract tests

### 3.1 Events published (`com.firebreak.integrations.api.events`)

| ID | Event | Must fire when | Must NOT fire when | Fields asserted | Pushed to | Ref |
|----|-------|----------------|--------------------|-----------------|-----------|-----|
| TC-INT-EVT-001 | `ConnectionCreated` | Connection created (OAuth complete or key-based create) | Create rejected (403, 409, failed test) | orgId, connectionId, connectorType, actor (UserActor admin), occurredAt, eventId | Admins only | §5 |
| TC-INT-EVT-002 | `ConnectionStatusChanged` | Each status transition (§3.3) | No transition (repeat failures while DOWN; exactly 20 % errors) | orgId, connectionId, connectorType, fromStatus, toStatus, reason, occurredAt | All users of the org (banner) | §5, AC-4 |
| TC-INT-EVT-003 | `ConnectionDisconnected` | DELETE connection | Delete by non-admin (403) | orgId, connectionId, connectorType, actor, occurredAt | Admins | §5 |
| TC-INT-EVT-004 | `IncidentResourceStatusChanged` | Resource PENDING → CREATED / FAILED / ARCHIVED, unarchive, L3 move | Idempotent redelivery that changes nothing | orgId, incidentId, kind, status, url?, error?, actor = `SystemActor("integrations")`, occurredAt; implements `IncidentEvent` (timeline records it) | Incident viewers only (restricted: members only) | §5 |
| TC-INT-EVT-005 | `OutboundWebhookDisabled` | 50th consecutive failure spanning ≥ 24 h | < 50 failures or < 24 h | orgId, webhookId, consecutiveFailures, occurredAt | Admins | §5, §10.2 |
| TC-INT-EVT-006 | `AuditEvent` | Every change to Connection, credentials, endpoints, identities (incl. provisional), webhooks | Read-only calls | entityType, entityId, action, before/after with no credential values; seeded secret absent | — (admin stores) | §5, NFR-07, AC-2 |
| TC-INT-EVT-007 | Org scoping of pushed events | Any published event | — | Every event's `orgId` equals the acting org; ORG-B clients never receive ORG-A events | — | common §3.3 |
| TC-INT-EVT-008 | `eventId` uniqueness | 100 events | — | Unique UUID per event | — | common §2 |

### 3.2 Events consumed

| ID | Event (from) | Handler behaviour asserted | Redelivery / idempotency | Unknown / out-of-order | Ref |
|----|--------------|----------------------------|--------------------------|------------------------|-----|
| TC-INT-EVT-009 | `IncidentDeclared` (incident) | Channel (private if restricted), topic, declarer invite, Current State post + pin, video bridge, `setLink` for both, outbound webhooks queued | Same `eventId` twice → one channel, one bridge, one webhook delivery | Unknown incident id from `IncidentQueryService.get` → Assumption: logged, no resources | §6, FR-DEC-04 |
| TC-INT-EVT-010 | `IncidentStateChanged` (incident) | Topic + pin updated; CLOSED schedules archive; `reopened=true` cancels or unarchives; outbound webhook | Redelivered CLOSED → one archive job | CLOSED arriving before the channel exists → archive scheduled when created (Assumption) | §6, I5 |
| TC-INT-EVT-011 | `IncidentSeverityChanged`, `IncidentDetailsUpdated` (incident) | Topic + pin updated; severity → webhook | Coalesced, no duplicate edits | Older event after newer → pin re-reads current state (latest wins) | §6 |
| TC-INT-EVT-012 | `IncidentVisibilityChanged` (incident) | → restricted: L3 move; → normal: B7 (stays private, trimming stops) | Redelivery → no second new channel | Visibility change before channel created → channel created with the current visibility | §6, L3, B7 |
| TC-INT-EVT-013 | `IncidentMemberAdded` / `IncidentMemberRemoved` (incident) | Invite / remove while restricted; removal ignored after B7 | Duplicate add → one invite (Slack `already_in_channel` tolerated) | Remove before add → end state matches `IncidentMembershipService.members` | §6, FR-DEC-07 |
| TC-INT-EVT-014 | `ServiceUpdated`, `ServiceArchived`, `ServiceRestored` (catalog) | Org's alert-rule cache reloaded | Redelivery → extra reload only, no error | Event for unknown service → reload anyway | §6, D4 |
| TC-INT-EVT-015 | `CurrentStateUpdated` (context) | Pinned message edited (coalesced 2 s) | Duplicate → at most one extra edit, same content | Out-of-order → latest content | §6, FR-CTX-02 |
| TC-INT-EVT-016 | `UpdateCadenceChanged` (comms) | "Next update due" re-rendered | Duplicate harmless | — | §6 |
| TC-INT-EVT-017 | `RoleAssigned`, `RoleHandedOver` (people) | Invite user; update pinned roles | Duplicate → one invite | Handover before assign → pin shows `RoleAssignmentService.current` | §6 |
| TC-INT-EVT-018 | `PageDispatched`, `ParticipantJoined` (people) | Recipients read via `PagingService.list` and invited; participant invited | Duplicate → no double invite | Restricted: only members invited | §6 |
| TC-INT-EVT-019 | `StatusUpdatePublished` (comms) | Outbound webhook only (delivery itself via SPI) | One webhook per eventId | Restricted excluded unless `includeRestricted` | §6, §7.3 |
| TC-INT-EVT-020 | `ActionCreated` / `ActionStatusChanged` (actions) | Outbound webhooks | One per eventId | — | §6 |
| TC-INT-EVT-021 | `UserDeactivated` (admin) | Delete `ExternalIdentity` and `PushSubscription` rows | Redelivery → no error | Unknown user → no-op | §6 |
| TC-INT-EVT-022 | Listener failure retry | Handler throws once (Slack 500) | Spring Modulith publication registry re-delivers; side effects once | — | common §3.3 |

## 4. Non-functional tests

| ID | Area | Test | Pass criteria | Ref |
|----|------|------|---------------|-----|
| TC-INT-NFR-001 | Paging latency | 100 concurrent pages across PUSH/SMS/VOICE, WireMock provider latency 200–800 ms | `DirectPageChannel.deliver` → provider accepted ≤ 3 s at p99; `page_dispatch_latency_seconds` exported | AC-16, NFR-04 |
| TC-INT-NFR-002 | Paging isolation | Same as NFR-001 while 50,000 EMAIL/WEBHOOK jobs queued | p99 still ≤ 3 s; page jobs never wait behind others | NFR-04 |
| TC-INT-NFR-003 | Trigger latency | `OnCallProvider.trigger` with provider accepting in 1 s, 100 concurrent | p99 ≤ 3 s | NFR-04 |
| TC-INT-NFR-004 | Alert ingest response | Alertmanager 3-alert payload, 1,000 requests | 202 in < 1 s for every request (p100 under nominal load) | AC-5 |
| TC-INT-NFR-005 | Ingest throughput | 100 alerts/s sustained for 30 min for one org; 1,000/s platform burst for 60 s | No 5xx; no lost alerts (ingest count = sent count); 429 only above 600 req/min per endpoint | NFR-05 |
| TC-INT-NFR-006 | Concurrent incidents | 50 concurrent incidents declared within 1 min | 50 channels + 50 pinned messages created; pin updates p95 ≤ 5 s | NFR-05, AC-12 |
| TC-INT-NFR-007 | Pin update latency | 200 `CurrentStateUpdated` events | Slack edit within 5 s at p95 | AC-12 |
| TC-INT-NFR-008 | Secret leakage scan | Seed `SEEDED-SECRET-7f3a9c` as every credential; run full API + hooks suite with DEBUG logging | Zero matches in API responses, logs, `AuditEvent`s, `InboundDelivery`, metrics; DB credential columns hold ciphertext only | AC-2, NFR-06 |
| TC-INT-NFR-009 | TLS | Connect to `/hooks/v1` with TLS 1.0/1.1; outbound to stub offering only TLS 1.1 | Inbound refused; outbound refused | NFR-06 |
| TC-INT-NFR-010 | Signature timing | Statistical timing test of verifiers with prefix-matching signatures | No significant timing difference (constant-time compare) | NFR-06 |
| TC-INT-NFR-011 | SSRF | OWASP SSRF payload list on webhook create and send, incl. DNS rebinding and redirects | 100 % blocked | NFR-06, AC-24 |
| TC-INT-NFR-012 | OWASP checks | ZAP scan of `/api/v1/integrations/**` and `/hooks/v1/**` | No High findings; no stack traces in error bodies (404 for unknown token has no detail) | NFR-06 |
| TC-INT-NFR-013 | Degraded mode chaos | Kill Slack, PD, Zoom, Jira, email stubs during an E2E incident | Declare, update, actions, timeline work in web UI; paging falls back to SMS/voice; recovery delivers queued work in order | NFR-02, AC-15 |
| TC-INT-NFR-014 | Vendor failover | Main SMS/voice vendor down for 10 min during 100 pages | All pages accepted by failover vendor ≤ 3 s | NFR-02, AC-36 |
| TC-INT-NFR-015 | Availability / multi-region | Fail primary region | `/hooks/v1` served from other region via Firebreak DNS; no accepted delivery lost | NFR-01 |
| TC-INT-NFR-016 | Outbox durability | Kill app nodes randomly during 10,000 jobs | Every job reaches SUCCEEDED/DEAD; no duplicate remote effects | §3.2, §10.2 |
| TC-INT-NFR-017 | Audit completeness | Perform every connection/credential/endpoint/identity/webhook change | One `AuditEvent` each with actor, before/after (metadata only) | NFR-07 |
| TC-INT-NFR-018 | Retention | 31-day-old payloads after daily job; org policy 10 years | Deleted; dedup keys gone after 24 h | NFR-11, I8, AC-34 |
| TC-INT-NFR-019 | Observability | Inject provider errors and queue lag | Job lag, error rate, page latency metrics exported; alert fires via path independent of paging pipeline | NFR-12 |
| TC-INT-NFR-020 | Status page independence | Firebreak app down; CDN publish fails | Status page keeps serving last published files | NFR-08a |
| TC-INT-NFR-021 | Privacy of restricted incidents | Run full suite for INC-R | No title in pages, no company-channel post, no webhook (default), no Jira issue (default), private channel only | NFR-08, FR-DEC-07 |
| TC-INT-NFR-022 | Inbound rate limit | 1,000 req/min to one endpoint | 600 accepted, rest 429; other endpoints unaffected | §7.2 |

## 5. Acceptance criteria traceability

All 42 acceptance criteria in spec §12 are covered.

| AC | Summary | Test IDs |
|----|---------|----------|
| 1 | Slack OAuth ACTIVE only after `auth.test`; Responder POST → 403 | TC-INT-CON-003, TC-INT-CON-016, TC-INT-CON-023 |
| 2 | No credential in responses/logs/audit; ciphertext only | TC-INT-CON-011, TC-INT-CON-029, TC-INT-INB-030, TC-INT-EVT-006, TC-INT-NFR-008 |
| 3 | Disconnect revokes, deletes `CredentialRef`, endpoints 404 within 1 min | TC-INT-CON-009, TC-INT-CON-035, TC-INT-CON-036, TC-INT-CON-048, TC-INT-INB-019 |
| 4 | Provider-side revoke → NEEDS_REAUTH + banner | TC-INT-HLT-006, TC-INT-HLT-025, TC-INT-UI-013, TC-INT-EVT-002 |
| 5 | Alertmanager 3 alerts → 3 ingests, 202 < 1 s | TC-INT-ALR-006, TC-INT-NFR-004 |
| 6 | Wrong signature → 401, REJECTED_SIGNATURE, nothing to incident | TC-INT-INB-012, TC-INT-ALR-016, TC-INT-ALR-017, TC-INT-ALR-018, TC-INT-ALR-019, TC-INT-ALR-020 |
| 7 | Same SNS `MessageId` twice → one ingest, 200 | TC-INT-ALR-041, TC-INT-INB-003 |
| 8 | SNS confirmation only with allow-listed ARN + valid signature | TC-INT-ALR-010, TC-INT-ALR-023, TC-INT-ALR-024 |
| 9 | Grafana resolved → RESOLVED, same fingerprint | TC-INT-ALR-005 |
| 10 | `/incident declare` ack < 3 s, modal, declare as matched user | TC-INT-SLK-001, TC-INT-SLK-002, TC-INT-SLK-032 |
| 11 | Channel, invite, Current State pinned; restricted private | TC-INT-CHN-001, TC-INT-CHN-002 |
| 12 | Pinned message updated within 5 s p95 | TC-INT-PIN-001, TC-INT-NFR-006, TC-INT-NFR-007 |
| 13 | Pin emoji → one timeline pin, no duplicate | TC-INT-SLK-005, TC-INT-SLK-031 |
| 14 | `/incident action` in channel creates live action; outside → ephemeral error | TC-INT-SLK-004, TC-INT-SLK-018 |
| 15 | Slack 5xx: web UI works; channel created after recovery with latest state | TC-INT-PIN-009, TC-INT-DEG-001, TC-INT-DEG-002, TC-INT-NFR-013 |
| 16 | 100 concurrent pages ≤ 3 s p99 | TC-INT-NFR-001 |
| 17 | Push failure → failed result ≤ 3 s or later via `recordDeliveryStatus` | TC-INT-PGE-016, TC-INT-PGE-025 |
| 18 | PD `incident.acknowledged` → one acknowledge call | TC-INT-ONC-006, TC-INT-ONC-021 |
| 19 | PD unreachable → `currentOnCall` fails within 3 s | TC-INT-ONC-013 |
| 20 | Restricted page has no title in SMS/voice/push | TC-INT-PGE-012 |
| 21 | One Jira issue despite retry; Jira status → actions; no echo | TC-INT-JIR-002, TC-INT-JIR-003, TC-INT-JIR-004 |
| 22 | `List-Unsubscribe` headers; bounces/complaints verified, matched, idempotent | TC-INT-EML-001, TC-INT-EML-002, TC-INT-EML-003, TC-INT-EML-004, TC-INT-EML-008 |
| 23 | Signed webhooks; 500 retried; restricted excluded unless `includeRestricted` | TC-INT-OWH-002, TC-INT-OWH-007, TC-INT-OWH-008, TC-INT-OWH-009 |
| 24 | Private IP rejected at create and send | TC-INT-OWH-017, TC-INT-OWH-018, TC-INT-OWH-032, TC-INT-NFR-011 |
| 25 | Zoom meeting → `setLink` → shown in integrations view | TC-INT-VID-001 |
| 26 | (A8) Free plan connects every connector | TC-INT-CAT-003, TC-INT-CAT-004 |
| 27 | (A7) Unknown PD person returned without UserId; no account by integrations | TC-INT-UNK-005, TC-INT-UNK-013 |
| 28 | (A7) Unknown Slack user provisioned once; declare outside channel → error, no account | TC-INT-UNK-001, TC-INT-UNK-002, TC-INT-UNK-009 |
| 29 | (B7) Restricted → normal keeps channel private | TC-INT-CHN-005, TC-INT-CHN-006 |
| 30 | (L3) Normal → restricted moves to new private channel | TC-INT-CHN-007, TC-INT-PIN-005 |
| 31 | (I5) Archive after 7 d; reopen cancels/unarchives; 0 = at once | TC-INT-CHN-008, TC-INT-CHN-009, TC-INT-CHN-010, TC-INT-CHN-011 |
| 32 | (I6) Second Slack/Jira in MVP → 409 | TC-INT-CON-018, TC-INT-CON-019, TC-INT-CON-034 |
| 33 | (I7) Link existing Jira key; unknown key errors | TC-INT-JIR-007, TC-INT-JIR-008, TC-INT-JIR-016 |
| 34 | (I8) 30-day payload deletion regardless of org policy | TC-INT-INB-007, TC-INT-INB-028, TC-INT-NFR-018 |
| 35 | (D4) One match → hint; none/several → empty | TC-INT-SVC-001, TC-INT-SVC-002, TC-INT-SVC-003 |
| 36 | (I1) SMS failover vendor within 3 s | TC-INT-PGE-005, TC-INT-NFR-014 |
| 37 | (I2, I3) Web push registration; 410 deletes; no phone stored | TC-INT-PSH-002, TC-INT-PSH-006, TC-INT-PSH-009 |
| 38 | (v1, E4) `/incident update` → `publishNow(INTERNAL, CHAT)`; no edit access → error | TC-INT-SLK-013, TC-INT-SLK-021 |
| 39 | (v1, D3) Validator invalid / "could not check" ≤ 3 s | TC-INT-ONC-012, TC-INT-ONC-019 |
| 40 | (A7, B1) `sendLoginLink` queues one job; provider down not blocking | TC-INT-AUT-001, TC-INT-AUT-002 |
| 41 | (A1) Billing webhook once; duplicate 200; bad signature 401 | TC-INT-BIL-003, TC-INT-BIL-004, TC-INT-BIL-005 |
| 42 | (v1, E6) `SignupQueue.poll` / `ack` | TC-INT-STP-006, TC-INT-STP-007 |

## 6. Requirement traceability

| Requirement | Test IDs |
|-------------|----------|
| §6 Chat (Slack; Teams v1) | TC-INT-SLK-001…039, TC-INT-CHN-001…037, TC-INT-TMS-001…005 |
| §6 Alerting (generic, Grafana, Alertmanager, CloudWatch; Datadog, New Relic v1) | TC-INT-ALR-001…042, TC-INT-INB-001…031 |
| §6 On-call (PagerDuty, Opsgenie, Grafana OnCall) | TC-INT-ONC-001…028 |
| §6 Direct paging (push, SMS, voice) | TC-INT-PGE-001…032, TC-INT-PSH-001…018 |
| §6 Video | TC-INT-VID-001…011 |
| §6 Issue trackers | TC-INT-JIR-001…031 |
| §6 CI/CD (v1) | TC-INT-CHG-001…009 |
| §6 Docs (v1) | TC-INT-DOC-001…004 |
| §6 Webhooks | TC-INT-OWH-001…034 |
| FR-DEC-01 | TC-INT-SLK-001, TC-INT-SLK-002, TC-INT-SLK-024 |
| FR-DEC-02 | TC-INT-ALR-001, TC-INT-ALR-004, TC-INT-ALR-006, TC-INT-ALR-008 |
| FR-DEC-04 | TC-INT-CHN-001, TC-INT-VID-001, TC-INT-VID-009, TC-INT-EVT-009 |
| FR-DEC-07 | TC-INT-SLK-028, TC-INT-SLK-037, TC-INT-UNK-016, TC-INT-CHN-002, TC-INT-CHN-003, TC-INT-CHN-004, TC-INT-CHN-020, TC-INT-CHN-021, TC-INT-EVT-013, TC-INT-NFR-021 |
| FR-PPL-03 | TC-INT-ONC-001, TC-INT-ONC-023 |
| FR-PPL-04 | TC-INT-ONC-004, TC-INT-ONC-006, TC-INT-PGE-008 |
| FR-PPL-06 | TC-INT-SLK-007, TC-INT-SLK-008, TC-INT-UNK-004 |
| FR-CTX-02 | TC-INT-CHN-001, TC-INT-PIN-001, TC-INT-PIN-002, TC-INT-PIN-010, TC-INT-EVT-015 |
| FR-CTX-03 | TC-INT-ALR-009, TC-INT-ALR-012 |
| FR-CTX-04 (v1) | TC-INT-CHG-001, TC-INT-CHG-005 |
| FR-COM-01 | TC-INT-SLK-013, TC-INT-CMS-001, TC-INT-CMS-002, TC-INT-EML-005 |
| FR-COM-04b | TC-INT-EML-001, TC-INT-EML-006 |
| FR-COM-04e (v1) | TC-INT-OWH-016, TC-INT-STP-005 |
| FR-COM-06 (v1) | TC-INT-CMS-008 |
| FR-ACT-01 | TC-INT-SLK-004, TC-INT-SLK-025, TC-INT-SLK-034 |
| FR-ACT-05 | TC-INT-JIR-001, TC-INT-JIR-003, TC-INT-JIR-014, TC-INT-JIR-015 |
| FR-DOC-02 | TC-INT-SLK-005, TC-INT-SLK-006, TC-INT-SLK-022, TC-INT-SLK-023, TC-INT-SLK-037 |
| FR-DOC-08 (v1) | TC-INT-DOC-001, TC-INT-DOC-003 |
| FR-ADM-05 | TC-INT-CON-001…048, TC-INT-UI-001…012 |
| FR-ADM-06 | TC-INT-UNK-001, TC-INT-UNK-008 |
| FR-CTX-09, FR-COM-09, FR-DOC-09 (Later) | TC-INT-AI-001, TC-INT-AI-002 |
| NFR-01 | TC-INT-NFR-015 |
| NFR-02 | TC-INT-SVC-014, TC-INT-PGE-017, TC-INT-DEG-001…007, TC-INT-NFR-013, TC-INT-NFR-014 |
| NFR-04 | TC-INT-PGE-013, TC-INT-PGE-029, TC-INT-JOB-008, TC-INT-NFR-001, TC-INT-NFR-002, TC-INT-NFR-003 |
| NFR-05 | TC-INT-NFR-005, TC-INT-NFR-006 |
| NFR-06 | TC-INT-CON-001, TC-INT-CON-011, TC-INT-CON-012, TC-INT-CON-029, TC-INT-CON-040, TC-INT-INB-027, TC-INT-OWH-017, TC-INT-OWH-019, TC-INT-NFR-008…012 |
| NFR-07 | TC-INT-CON-006, TC-INT-SLK-003, TC-INT-UNK-007, TC-INT-OWH-015, TC-INT-IDN-002, TC-INT-EVT-006, TC-INT-NFR-017 |
| NFR-08 | TC-INT-CHN-002, TC-INT-CHN-027, TC-INT-CMS-009, TC-INT-PGE-012, TC-INT-JIR-019, TC-INT-OWH-008, TC-INT-NFR-021 |
| NFR-08a | TC-INT-STP-001, TC-INT-STP-004, TC-INT-NFR-020 |
| NFR-11 | TC-INT-INB-007, TC-INT-INB-008, TC-INT-NFR-018 |
| NFR-12 | TC-INT-NFR-019 |

Decision coverage: A1 (BIL), A7 (UNK, AUT-001), A8 (CAT), B1 (AUT), B7 (CHN-005/006), D1/D2/D5/D10 from requirement.md §12 (TMS, ONC, JIR, ALR), D3/D4 from open-questions (ONC-011/012/019, SVC), E4 (SLK-013/021/029), E6 (STP-006…008), I1 (PGE-005/006/031), I2/I3 (PSH, PGE-001), I4 (CAT-009, JIR-022), I5 (CHN-008…012), I6 (CON-018/019/042…045), I7 (JIR-007/008/016), I8 (INB-007/008/028), L3 (CHN-007, PIN-005).

## 7. Gaps, ambiguities and assumptions

| # | Topic | Gap / ambiguity | Assumption used in tests | Tests |
|---|-------|-----------------|--------------------------|-------|
| 1 | Decision ID collision | Spec uses "D2", "D1", "D5", "D10" from requirement.md §12 and "D3", "D4" from open-questions.md, but both documents define different D3/D4 (requirement D3 = status page in MVP, D4 = SaaS only). | Ref column follows the spec's meaning. Recommend prefixing (e.g. RQ-D2 vs OQ-D4). | ONC, SVC |
| 2 | Status codes for management API | Success codes (201 vs 200), the code for a failed connection test on create, OAuth state errors, retrying a non-FAILED resource, second link of a Jira key, DISCONNECTED edits are not stated. | 2xx; 400 for failed test / bad state; 409 for conflicts. | CON-020/021/037, CHN-024, JIR-027 |
| 3 | Restricted access response | Whether `GET /incidents/{id}/integrations` for a non-member gives 403 or 404. | 404 (no existence leak). | CHN-021, CHN-023 |
| 4 | Generic webhook schema | Required fields, default `startsAt`, severity field name for the generic payload are not defined. | Title required → 400; `startsAt` = receive time. | ALR-026, ALR-038 |
| 5 | CloudWatch state mapping | ALARM/OK/INSUFFICIENT_DATA → FIRING/RESOLVED mapping not stated; handling of `UnsubscribeConfirmation`; topic-ARN rejection status code. | ALARM → FIRING, OK → RESOLVED; INSUFFICIENT_DATA unspecified; 401 on ARN mismatch. | ALR-008/009/022/040 |
| 6 | Alert match rule semantics | Whether all key/value pairs must match, case sensitivity, regex support, behaviour when `catalog.api` is down. | All pairs, exact case; ingest continues without hint. | SVC-012/013/014 |
| 7 | DEGRADED → ACTIVE | Recovery rule from DEGRADED is not given (only DOWN → ACTIVE). | ≤ 20 % errors over 5 min. | HLT-027 |
| 8 | Endpoint rotation | Two rotations within 24 h: which old secrets stay valid. | Record behaviour. | CON-039 |
| 9 | Dedup after 24 h | Re-delivery after the 24 h dedup window is reprocessed — intended? Also endpoint-kind mismatch on token paths. | Reprocessed; 404 on kind mismatch. | INB-021, INB-024 |
| 10 | Inbound header storage | Whether auth headers are stored in `InboundDelivery`/excerpts. | Never stored (NFR-06). | INB-030 |
| 11 | Unknown people edge cases | Unknown user in a restricted incident channel; unknown user running `/incident declare` inside an incident channel; failure of `provisionPagedUser`; same email in another org. | Same provisional flow; error ephemeral on failure; lookups org-scoped. | UNK-011/012/016/017 |
| 12 | Slack details | Emoji removal → `unpinMessage`? Channel name collisions; pinned message deleted manually; archive delay changed after Closed; unknown `team_id` response; `/incident update` in MVP. | unpin on removal; suffix on collision; recreate pin; existing `archiveAt` kept (record). | SLK-014/019/029, CHN-028/031, PIN-010 |
| 13 | Restricted incidents elsewhere | Video meeting topic for restricted incidents; Jira follow-ups created before restricted → normal; webhooks after visibility change; non-member invites from `PageDispatched` while restricted. | No title in meeting topic; no backfill; members only. | VID-011, JIR-031, OWH-034, CHN-020 |
| 14 | Jira mapping holes | Unmapped Jira status, unmatched Jira assignee, key already linked to another follow-up. | Skip field and log; 409 on second link. | JIR-027/028/029 |
| 15 | Video | No video connector and no fallback URL; Zoom timeouts may create duplicate meetings (no idempotency key on provider side). | No resource; duplicate risk accepted, recorded. | VID-009/010 |
| 16 | Feedback routing | AC-22 names `statuspage.api.SubscriberDeliveryFeedback`, which is not in spec §4.2; bounces for non-status-page email (comms, auth) have no stated destination. | Logged only. | EML-002, EML-011 |
| 17 | Events consumed vs common catalog | common §3.8 lists integrations as a consumer of `UserAnonymised` (B4), `UserReactivated` and `ImpactSummaryUpdated`; spec §6 lists none of them. `ParticipantLeft` is not consumed (channel leave is inbound only). | Not tested; spec should be reconciled. | — |
| 18 | Billing | Unknown provider customer id; out-of-order subscription events; subdomain bind conflict for `SiteHosting`. | Logged, no admin call; ordering left to admin. | BIL-007/008, STP-009 |
| 19 | Ack links | Response code for expired/used ack token; unknown job id on status callbacks. | 404/410 with explanatory page; logged, no owner call. | PGE-019/027 |
| 20 | Webhooks | Whether redelivery reuses `X-Firebreak-Delivery`; outbound webhook request timeout value is not stated. | Record behaviour; timeout treated as failure. | OWH-029, OWH-033 |
| 21 | Push registrations | Duplicate endpoint registration and HTTPS-only endpoint rule not stated. | Upsert; HTTPS only. | PSH-011, PSH-015 |
| 22 | Jira Data Center | How a Data Center URL is rejected is not stated (I4). | 400 `ValidationException`. | CAT-009 |
| 23 | Table formatting | §3.1 LLM provider row has extra columns (two auth / verification pairs). | Platform or org API key both tested as never returned. | AI-003 |
| 24 | Latency targets | AC-5 "< 1 s" and AC-12 "5 s p95" lack a load profile. | Nominal load as in NFR-004 / NFR-007. | NFR-004, NFR-007 |
