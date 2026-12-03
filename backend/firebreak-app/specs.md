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
| `RequestContext` | Resolves `OrgId` and `Actor` from the session, SSO token or API key, using `admin.api` lookups. |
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

**Design decision:** start with Server-Sent Events over HTTP for simplicity and proxy-friendliness; move to WebSocket only if bidirectional traffic is needed. Multi-node fan-out uses a shared broker (e.g. PostgreSQL `LISTEN/NOTIFY` or Redis) chosen when the first push feature lands.

## 8. Frontend

None owned. `frontend/apps/web/src/App.tsx`, `routes.tsx` and `areas.tsx` are the frontend equivalent of this module: they compose the feature folders. A shared client for the stream endpoint belongs in `@firebreak/shared`.

## 9. Dependencies

All Firebreak modules (to assemble them), Spring Boot web, security, actuator, Spring Modulith (runtime + test), ArchUnit (test).

## 10. Non-functional requirements

See §2. Plus: startup must not require any third-party integration to be reachable (NFR-02).

## 11. Phasing

| Phase | Work |
|-------|------|
| Scaffold (done) | Main class, actuator health, `ModuleStructureTest`. |
| MVP | Security chain (session + API key), `RequestContext`, error mapping, PostgreSQL + Flyway, real-time stream, health groups per connector. |
| v1 | SSO login flows (FR-ADM-03) wired via `admin`. |
| Later | Data residency (EU/US) deployment profiles (NFR-08). |

## 12. Acceptance criteria

- `mvnw verify` runs `ModuleStructureTest` and fails on any boundary violation, root-package class, or cycle.
- An ArchUnit rule checks each module only depends on modules allowed by common/specs.md §3.2.
- `/actuator/health` returns UP with every third-party connector disconnected.
- A request without valid session or API key to `/api/v1/**` returns 401 with an `ApiError` body.
- A `NotFoundException` thrown in any module returns 404 with `ApiError`.
- A user who cannot view a restricted incident receives no stream messages for it.
- An incident event reaches a connected browser within 2 s (p95) under 500 concurrent viewers in a load test.

## 13. Open questions and assumptions

- **Assumption:** one deployable per region (active/passive) satisfies NFR-01; the region pair and DNS/auth providers are chosen so they do not share failure domains with customers (infrastructure decision, D4).
- **Open:** broker for multi-node push fan-out (decide with the first real-time feature).
