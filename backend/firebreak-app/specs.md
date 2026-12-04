# firebreak-app — Module Spec

**Module:** `firebreak-app` (`com.firebreak`)
**Type:** Application assembly (the only module that depends on every other module)
**Source:** `requirement.md` v0.3, `README.md`, `backend/firebreak-common/specs.md`
**Status:** Draft

Follows the template and contracts in [`firebreak-common/specs.md`](../firebreak-common/specs.md) §3.

---

## 1. Purpose and scope

`firebreak-app` turns the product-area modules into one running Spring Boot application. It holds no product features.

**In scope**

- `FirebreakApplication` main class and Spring Boot configuration (`application.yml`, profiles).
- Cross-cutting web concerns: security filter chain, `RequestContext` implementation, exception → `ApiError` mapping, API versioning (`/api/v1`).
- Real-time push channel to browsers (NFR-03).
- Health, metrics and readiness endpoints for Firebreak's own monitoring (NFR-12).
- Architecture tests (`ModuleStructureTest`) and whole-application integration tests.
- Database and migrations wiring once the first feature stores data (PostgreSQL + Flyway, per README).

**Out of scope**

- Any product-area logic, entity or REST resource. Those live in the area modules.

---

## 2. Requirements covered

| ID | Summary | How app supports it | Phase |
|----|---------|---------------------|-------|
| NFR-01 | 99.95% availability, no shared failure domains, multi-region active/passive | Stateless app nodes, externalised config per region, readiness probes for failover. Hosting choices are infrastructure (D4). | MVP |
| NFR-02 | Degraded mode | Integration failures are caught per connector; app health stays UP if only a third party is down (separate health groups). | MVP |
| NFR-03 | Page load < 2 s p95; updates to all viewers < 2 s | Real-time push channel (see §7). | MVP |
| NFR-05 | 500 concurrent viewers per incident | Push fan-out per incident topic; horizontal scaling of app nodes. | MVP |
| NFR-06 | TLS, OWASP Top 10, secrets in KMS | Security filter chain, CSRF for session auth, secure headers, no secrets in `application.yml`. | MVP |
| NFR-07 | Audit | Ensures every request has an `Actor` in `RequestContext`, so modules can emit `AuditEvent`s. | MVP |
| NFR-08 | API-level access enforcement | Authentication here; authorisation decisions delegated to `admin.api` (org role) and `incident.api` (restricted incidents). | MVP |
| NFR-12 | Firebreak monitored independently of its own paging | Actuator health/metrics exposed for an external monitor; no dependency on Firebreak's own paging pipeline. | MVP |
| §6 Public API | REST API for all core objects | Authenticates API keys (issued by `admin`) on `/api/v1/**`. | MVP |

---

## 3. Domain model

None. `firebreak-app` owns no entities.

## 4. Module API

None for other modules. It provides implementations of common contracts:

| Contract (from common) | Implementation in app |
|------------------------|-----------------------|
| `RequestContext` | Resolves `OrgId` and `Actor` from the session, SSO token or API key, using `admin.api` lookups. The interface stays in common and the implementation lives here (decision K2). |
| `FirebreakException` hierarchy | `@RestControllerAdvice` mapping to HTTP 404 / 403 / 409 / 400 with `ApiError` body. |
| `java.time.Clock` | Single UTC `Clock` bean. |

## 5. Events published

None.

## 6. Events consumed

| Event | Purpose |
|-------|---------|
| Any event a module marks as client-visible (incident-scoped `IncidentEvent`s) | Relayed to subscribed browsers on the incident's topic, after an `IncidentAccess.canView` check per subscriber (FR-DEC-07). |

## 7. REST API and real-time channel

| Endpoint | Purpose | Auth |
|----------|---------|------|
| `GET /actuator/health` (liveness, readiness groups) | Load balancer and external monitor | none (health only) |
| `GET /actuator/metrics`, `/actuator/prometheus` | Firebreak's own observability (NFR-12) | internal network only |
| `WS /api/v1/stream` (or SSE `GET /api/v1/stream`) | Subscribe to `incident:{id}` and `org:{id}` topics for live updates (NFR-03) | session or API key |

**Design decision:** start with Server-Sent Events over HTTP for simplicity and proxy-friendliness; move to WebSocket only if bidirectional traffic is needed.

**Multi-node fan-out (decision K1).** In MVP, app nodes share push messages through PostgreSQL `LISTEN/NOTIFY`, so no new infrastructure is needed. Each node `NOTIFY`s a small message (topic + event id + payload reference) after commit; every node `LISTEN`s and pushes to its own connected browsers after the `canView` check. NOTIFY payloads stay under PostgreSQL's 8 KB limit by carrying ids, not whole events. The broker sits behind one internal interface (`PushBroker`) so it can move to Redis if load needs it, with no change to modules.

### 7.1 Security filter chain

| Path | How a request is authenticated | Phase |
|------|-------------------------------|-------|
| Session from local login | Email + password, then TOTP when enrolled (required for Admins), handled by `admin` `/auth/login` (decision B1). | MVP |
| Session from one-time sign-in link | Provisional paged users only; the session lets them view per the Viewer role and act only in incidents they hold a grant for (decision A7). | MVP |
| API key | `Authorization: Bearer <key>` checked with `admin.api.ApiKeyAuthenticator`. | MVP |
| Session from SSO (SAML/OIDC) | `admin` SSO endpoints. | v1 |
| Break-glass local login on SSO-enforced orgs | Allowed only when the org has `breakGlassEnabled=true`, and only for Admins and Responders, with password + TOTP. The chain marks the session as break-glass so each use is audited and admins are told (decision B2). Viewers are refused. | v1 |

## 8. Frontend

None owned. `frontend/apps/web/src/App.tsx`, `routes.tsx` and `areas.tsx` are the frontend equivalent of this module: they compose the feature folders. A shared client for the stream endpoint belongs in `@firebreak/shared`.

**Navigation (decision F6).** Incident-scoped areas (context, timeline, actions) are tabs on the incident page, not top-level nav items in `areas.tsx`. The top-level nav lists only org-level areas (e.g. incidents, catalog, reports, status page, admin).

## 9. Dependencies

All Firebreak modules (to assemble them), Spring Boot web, security, actuator, Spring Modulith (runtime + test), ArchUnit (test).

## 10. Non-functional requirements

See §2. Plus: startup must not require any third-party integration to be reachable (NFR-02).

## 11. Phasing

| Phase | Work |
|-------|------|
| Scaffold (done) | Main class, actuator health, `ModuleStructureTest`. |
| MVP | Security chain (local login session with TOTP, one-time-link session, API key), `RequestContext`, error mapping, PostgreSQL + Flyway, real-time stream with PostgreSQL `LISTEN/NOTIFY` fan-out (K1), health groups per connector. |
| v1 | SSO login flows (FR-ADM-03) wired via `admin`; break-glass path for SSO-enforced orgs (B2). |
| Later | Move `PushBroker` to Redis if load needs it (K1). |
| Later | Data residency (EU/US) deployment profiles (NFR-08). |

## 12. Acceptance criteria

- `mvnw verify` runs `ModuleStructureTest` and fails on any boundary violation, root-package class, or cycle.
- An ArchUnit rule checks each module only depends on modules allowed by common/specs.md §3.2.
- `/actuator/health` returns UP with every third-party connector disconnected.
- A request without valid session or API key to `/api/v1/**` returns 401 with an `ApiError` body.
- A `NotFoundException` thrown in any module returns 404 with `ApiError`.
- A user who cannot view a restricted incident receives no stream messages for it.
- An incident event reaches a connected browser within 2 s (p95) under 500 concurrent viewers in a load test.
- With two app nodes, an event committed on node A reaches a browser connected to node B through PostgreSQL `LISTEN/NOTIFY` within the same 2 s budget (decision K1).
- On an SSO-enforced org with `breakGlassEnabled=false`, local login returns 403 for every role; with it `true`, an Admin or Responder signs in with password + TOTP, a Viewer gets 403, and each success produces an audit entry (decision B2).
- A session from a one-time sign-in link gets 403 on acting in an incident the user holds no grant for (decision A7).
- `areas.tsx` has no top-level entry for context, timeline or actions (decision F6).

## 13. Open questions and assumptions

- **Assumption:** one deployable per region (active/passive) satisfies NFR-01; the region pair and DNS/auth providers are chosen so they do not share failure domains with customers (infrastructure decision, D4).
- Resolved (decision K1): PostgreSQL `LISTEN/NOTIFY` for multi-node push fan-out in MVP; Redis later if load needs it.
- Resolved (decision K2): `RequestContext` interface in common, implementation in app using `admin.api`.
