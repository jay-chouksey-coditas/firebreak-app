# firebreak-catalog — Module Spec

**Module:** `firebreak-catalog` (`com.firebreak.catalog`)
**Source:** `requirement.md` v0.3, `README.md`, `backend/firebreak-common/specs.md` (cross-module contracts)
**Status:** Draft

---

## 1. Purpose and scope

The catalog is the organisation's list of services: who owns each one, how important it is, what it depends on, where its runbooks are and how to reach its on-call. Other modules read it to page the right people, suggest responders, draw the dependency view, offer runbooks and map status-page components to services.

**In scope**

- `Service` entity and its attributes from §8: name, owning team (ref), tier, dependencies, runbook links, on-call tool reference (FR-PPL-05). The §8 "status-page component" of a Service is **not** stored here: `statuspage` owns the Component ↔ service mapping (Component "linked services", common §3.1).
- Service dependency graph (upstream / downstream). Catalog stores and queries it; `context` draws it (FR-CTX-05).
- Escalation path reference (part of the on-call reference) used by `people` to page a service (FR-PPL-04, FR-PPL-05).
- Runbook links per service, and (v1) their steps, read by `actions` (FR-ACT-07).
- Service lookup used by `statuspage` when it links components to services (FR-COM-04); the mapping itself is `statuspage`'s.
- The data `people` needs to suggest who to pull in (FR-PPL-05).
- Manual entry (web UI + REST) and bulk import via API / YAML (FR-ADM-02, service part); YAML export in v1 (decision J2).
- **Alert match rules** per service (label key/value). `integrations` applies them to map incoming alerts to services (decision D4).
- (v1) Checking on-call references against the tool on save, through the `OnCallReferenceValidator` SPI (decision D3).

**Out of scope**

| Concern | Owner |
|---------|-------|
| Teams, users, team membership, org roles | `admin` (catalog only stores `TeamId`) |
| Who is on call right now, paging, acknowledgements, the actual suggestion list | `people` (via its `OnCallProvider` SPI) |
| Affected services of an incident | `incident` |
| Rendering the dependency view inside an incident | `context` |
| Components, their linked services (component ↔ service mapping) and their state; status page | `statuspage` |
| Runbook-step actions and ticking them off | `actions` |
| Talking to PagerDuty / Opsgenie / Grafana OnCall | `integrations` |
| An on-call scheduler | Nobody — non-goal (§2.2, D2) |

---

## 2. Requirements covered

| ID | Summary | Pri | Phase | Catalog's part |
|----|---------|-----|-------|----------------|
| FR-PPL-05 | Each service has owning team, escalation path, runbook links, dependencies; used to suggest who to pull in | M | MVP | Owns all of it; exposes `ResponderSuggestions` |
| FR-ADM-02 | Manage service catalog: manual entry and import via API/YAML | M | MVP | CRUD + bulk import (teams/users part is `admin`) |
| FR-COM-04 | Status page components mapped to services | M | MVP | Service lookup only; `statuspage` owns the mapping |
| FR-PPL-03 | Show on-call per service; fall back to owning team | M | MVP | Provides on-call reference and owning team |
| FR-PPL-04 | Page a service via the on-call tool's escalation policy | M | MVP | Provides the escalation reference |
| FR-DEC-04 | Page on-call for affected services on declaration | M | MVP | Same data as FR-PPL-04 |
| FR-CTX-05 | Dependency view of affected service, upstream/downstream | S | v1 | Graph query API (data only) |
| FR-ACT-07 | Runbook links per service; tick through steps as actions | S | v1 | Runbook links (MVP), steps (v1) |
| §8 Service | name, owning team, tier, dependencies, runbook links, status-page component, on-call tool ref | — | MVP | Entity definition (status-page component held by `statuspage` as Component linked services) |
| NFR-05 | 1,000 services per org | — | MVP | Performance targets in §10 |
| NFR-07 | Audit of all changes | — | MVP | `AuditEvent` per change |

Other modules also read service data for FR-DEC-05, FR-COM-06, FR-DOC-10 and FR-RPT-01/02; catalog's part there is only the read API.

---

## 3. Domain model

### 3.1 Entities

**Service** (aggregate root)

| Attribute | Type | Rules |
|-----------|------|-------|
| `id` | `ServiceId` (common) | UUID, generated |
| `orgId` | `OrgId` | Every query is scoped by it |
| `key` | String | **Design decision:** stable slug, `^[a-z0-9][a-z0-9-]{0,62}$`, unique per org, immutable. *Rationale: YAML import and external tools need an id that survives renames.* |
| `name` | String | 1–100 chars, unique per org (case-insensitive) |
| `owningTeamId` | `TeamId` (common) | Required (FR-PPL-05 "each service has an owning team"); must exist in `admin` for the org |
| `tier` | `Tier` enum | Optional. Fixed `TIER_1`…`TIER_4` (1 = most critical); not configurable per org (decision J1). |
| `onCallRef` | `OnCallReference` | Optional. See below |
| `status` | `ACTIVE` / `ARCHIVED` | See state machine |
| `ownerMissing` | boolean | Set when the owning team is archived in `admin` (§6) |
| `version` | long | Optimistic locking |
| `createdAt`, `updatedAt` | `Instant` | From injected `Clock` |

**OnCallReference** (value object — the "on-call tool reference" and "escalation path")

| Attribute | Type | Rules |
|-----------|------|-------|
| `tool` | `OnCallTool` enum: `PAGERDUTY`, `OPSGENIE`, `GRAFANA_ONCALL` | Tools from §6 / D2 |
| `externalServiceId` | String | Id of the service/schedule in that tool, 1–200 chars |
| `escalationPolicyId` | String | Optional. The escalation path. If empty, the tool's default for that service is used |

If a service has no `onCallRef`, consumers fall back to `owningTeamId` (FR-PPL-03).

**Checking the reference (decision D3).** MVP: catalog does not check the reference; when `people` looks up on-call and the tool does not know the reference, `people` shows a "broken on-call reference" warning and falls back to the owning team. v1: on create and update, catalog calls the `OnCallReferenceValidator` SPI (§4):
- `NOT_FOUND` → the save is rejected with 422 (field `onCallRef`).
- `TOOL_NOT_CONNECTED` or `UNAVAILABLE` (tool down or timeout, 3 s) → the save goes through and the response carries a warning. *Rationale: the catalog must keep working when integrations are down (NFR-02).*
- In an import, every non-`VALID` result is a warning, never an error, so a large import is not blocked by a tool problem.

**AlertMatchRule** (child of Service, decision D4)

| Attribute | Rules |
|-----------|-------|
| `labelKey` | 1–100 chars, e.g. `service` or `app` |
| `labelValue` | 1–200 chars, e.g. `checkout-api` |

An alert matches a service when the alert has a label with that key and that exact value (key and value compared case-sensitively). A service matches if **any** of its rules match. An alert may match several services; it then gets all of them. Archived services never match. Catalog only stores and serves the rules; `integrations` applies them when it ingests an alert and passes the matched `serviceIds` to `incident`. If nothing matches, the responder picks the service when promoting the triage item (incident spec).

**ServiceDependency** (edge, part of the Service aggregate)

| Attribute | Rules |
|-----------|-------|
| `serviceId` → `dependsOnId` | "A depends on B". B is **upstream** of A; A is **downstream** of B |

**RunbookLink** (child of Service)

| Attribute | Rules |
|-----------|-------|
| `id` | `RunbookLinkId` (catalog api) |
| `title` | 1–200 chars |
| `url` | Absolute `http`/`https` URL, ≤ 2,048 chars (other schemes rejected, NFR-06) |
| `position` | Display order |
| `steps` | **v1.** Ordered list of step texts, 0–50 items, each ≤ 500 chars. *Design decision: steps are typed into the catalog, because Firebreak does not fetch or parse external runbook docs (§6 has no runbook source).* |

### 3.2 Invariants

| # | Invariant |
|---|-----------|
| I1 | `key` and `name` unique within an org; `key` never changes |
| I2 | `owningTeamId` always set and valid in `admin` at write time |
| I3 | No self-dependency; no duplicate edge; both ends in the same org |
| I4 | New edges may only point to `ACTIVE` services |
| I5 | **Cycles are allowed.** *Design decision: real systems often call each other (A↔B); rejecting cycles would make real catalogs fail to import. Graph queries use a visited set and a depth limit so cycles are safe.* |
| I6 | Max 100 dependencies, 20 runbook links and 20 alert match rules per service (*Design decision: protects graph queries and UI; well above typical use*) |
| I9 | No duplicate `(labelKey, labelValue)` rule within one service. The same rule on two services is allowed (the alert then maps to both) |
| I10 | Who may write (decision B5): Admins can change everything. A Responder who is a member of the service's owning team can change only that service's **runbook links** and **dependencies**. Everything else (create, name, team, tier, on-call reference, alert match rules, archive, import) is Admin only. Checked with `admin.api.AccessPolicy` (`MANAGE_CATALOG` for Admins, `EDIT_OWNED_SERVICE_LINKS` for Responders) plus `Directory.teamsOf` to confirm the caller is in the owning team |
| I7 | Catalog stores no status-page component reference; `statuspage` owns Component ↔ service links (common §3.1) |
| I8 | Every write checks `version` (stale write → `ConflictException`, 409) |

### 3.3 State machine

```
ACTIVE ──archive──► ARCHIVED ──restore──► ACTIVE
```

- **Design decision:** no hard delete. *Rationale: past incidents, PIRs and reports reference `ServiceId` (FR-DOC-10, FR-RPT-01) and data is kept indefinitely (NFR-11).*
- Archived services: hidden from pickers and search by default, still returned by id, edges kept but skipped by graph and suggestion queries, cannot gain new edges, cannot be added as an affected service (enforced by `incident` via `ServiceCatalog`).
- Restore checks I1 again (name may have been reused meanwhile).

---

## 4. Module API

Package `com.firebreak.catalog.api`. All methods take `OrgId` explicitly (they are also called from async listeners where there is no request). Writes take an `Actor` (common).

**Read — `ServiceCatalog`**

```java
Optional<ServiceView> find(OrgId org, ServiceId id);
Optional<ServiceView> findByKey(OrgId org, String key);
List<ServiceView> findAll(OrgId org, Collection<ServiceId> ids);          // batch, keeps archived
ServicePage search(OrgId org, ServiceQuery q);                           // text, teamId, tier, status, page, size
List<ServiceSummary> findByOwningTeam(OrgId org, TeamId team);
List<RunbookLink> runbooks(OrgId org, ServiceId id);                     // FR-ACT-07
boolean isActive(OrgId org, ServiceId id);
List<ServiceAlertMatchRules> alertMatchRules(OrgId org);                 // D4: rules of all ACTIVE services, for integrations
// ServiceAlertMatchRules(serviceId, List<AlertMatchRule(labelKey, labelValue)>)
```

`integrations` reads `alertMatchRules` (cached, refreshed on `ServiceUpdated` / `ServiceArchived` / `ServiceRestored`), applies the match rule from §3.1 to each incoming alert and passes the result as `serviceIds` to `incident` (decision D4).

**Graph — `DependencyGraphQuery`** (FR-CTX-05)

```java
DependencyGraph graph(OrgId org, Set<ServiceId> focus, Direction dir, int depth);
// Direction = UPSTREAM | DOWNSTREAM | BOTH; depth 1..5 (default 1)
// DependencyGraph(List<GraphNode> nodes, List<GraphEdge> edges, boolean truncated)
// GraphNode(serviceId, key, name, tier, owningTeamId, distance, focus)
```

**Suggestions data — `ResponderSuggestions`** (FR-PPL-05)

```java
List<ServiceContact> contactsFor(OrgId org, Set<ServiceId> affected, int dependencyDepth);
// ServiceContact(serviceId, name, tier, relation, distance, owningTeamId, Optional<OnCallReference> onCallRef)
// relation = AFFECTED | UPSTREAM | DOWNSTREAM; dependencyDepth 0..2 (default 1)
```

Catalog returns owners and on-call references only. `people` resolves them to humans via its `OnCallProvider` SPI, ranks them and shows the suggestion.

**Write — `CatalogAdmin`**

```java
ServiceView create(OrgId org, Actor actor, ServiceDraft draft);
ServiceView update(OrgId org, Actor actor, ServiceId id, ServiceDraft draft, long expectedVersion);
void archive(OrgId org, Actor actor, ServiceId id);
void restore(OrgId org, Actor actor, ServiceId id);
void setDependencies(OrgId org, Actor actor, ServiceId id, Set<ServiceId> dependsOn, long expectedVersion);
void setRunbooks(OrgId org, Actor actor, ServiceId id, List<RunbookLinkDraft> links, long expectedVersion);
```

`ServiceDraft(key, name, owningTeamId, tier, onCallRef, alertMatchRules)`; `key` is ignored on update. `setDependencies` and `setRunbooks` also accept an owning-team Responder (I10, decision B5); the other writes are Admin only. In v1, `create`/`update` return `ServiceView` plus `warnings` from the on-call reference check (D3).

**Import — `CatalogImport`** (FR-ADM-02)

```java
ImportResult importServices(OrgId org, Actor actor, ImportRequest req);
// ImportRequest(List<ServiceSpec> services, boolean dryRun, boolean prune)
// ImportResult(importId, dryRun, List<ImportChange> changes, List<ImportError> errors, List<ImportWarning> warnings, counts)
// ImportChange(key, kind CREATE|UPDATE|ARCHIVE|UNCHANGED, changedFields)
// ImportError(index, key, field, message)
// ImportWarning(index, key, field, message)   // v1: on-call reference check results (D3)
```

**Export — `CatalogExport`** (v1, decision J2)

```java
String exportServices(OrgId org, ExportFormat format, boolean includeArchived);   // YAML or JSON, same schema as import (§7.1)
```

The export is the full desired state, so importing it back unchanged gives only `UNCHANGED` (round trip / GitOps). Owning teams are written by team name; dependencies by key.

**SPIs declared** (`com.firebreak.catalog.api.spi`, implemented by `integrations`):

```java
interface OnCallReferenceValidator {        // v1, decision D3
  OnCallReferenceCheck validate(OrgId org, OnCallReference ref);
  // OnCallReferenceCheck = VALID | NOT_FOUND | TOOL_NOT_CONNECTED | UNAVAILABLE, plus message
}
```

Called with a 3 s timeout; a timeout counts as `UNAVAILABLE`. If no bean is present (MVP), catalog skips the check.

---

## 5. Events published

Package `com.firebreak.catalog.api.events`. All implement `DomainEvent` (`orgId`, `occurredAt`). None are about one incident, so none implement `IncidentEvent`. None are pushed to browsers (§3.6 of common). Every change also publishes an `AuditEvent` (entityType `Service`) with before/after (NFR-07).

| Event | Fields (plus `orgId`, `actor`, `occurredAt`) | Likely consumers |
|-------|----------------------------------------------|------------------|
| `ServiceCreated` | `serviceId, key, name, owningTeamId, tier` | incident, people, comms, reporting |
| `ServiceUpdated` | `serviceId, name, owningTeamId, tier, onCallRef, changedFields` (may include `alertMatchRules`) | incident, people, reporting, integrations (refresh alert match rules, D4) |
| `ServiceArchived` | `serviceId` | incident, comms (FR-COM-06 subscriptions), statuspage, integrations (D4) |
| `ServiceRestored` | `serviceId` | same |
| `ServiceDependenciesChanged` | `serviceId, added: Set<ServiceId>, removed: Set<ServiceId>` | context |
| `RunbookLinksChanged` | `serviceId, links: List<RunbookLinkView>` | actions |
| `ServiceCatalogImported` | `importId, created, updated, archived, unchanged` (counts) | admin (audit view) |

A non-dry-run import publishes the per-service events above for each changed service, then one `ServiceCatalogImported`. Dry runs publish nothing.

---

## 6. Events consumed

Catalog may only listen to `admin` events (§3.2).

| Event (from `admin`) | Reaction |
|----------------------|----------|
| `TeamArchived(orgId, teamId)` | Set `ownerMissing = true` on that team's services; publish `ServiceUpdated`. `owningTeamId` is kept until an admin reassigns it. UI shows "Owner missing". |

Admin publishes no organisation-deletion event (admin §13 A5); catalog data is never hard-deleted (§3.3).

---

## 7. REST API

Base `/api/v1` (common §3.6). Read = any org role (Viewer and up). Write = **Admin**, except dependencies and runbook links, which a Responder in the service's owning team may also change (I10, decision B5). "Admin or owning-team Responder" below means exactly that; any other Responder gets 403.

| Method | Path | Role | Notes |
|--------|------|------|-------|
| GET | `/services?q=&teamId=&tier=&status=ACTIVE&page=&size=` | Viewer | Paged list; default size 50, max 200 |
| GET | `/services/{serviceId}` | Viewer | Includes dependencies (direct), runbooks, onCallRef, `version` |
| GET | `/services/by-key/{key}` | Viewer | For API / YAML users |
| POST | `/services` | Admin | Body `ServiceDraft` (incl. `alertMatchRules`, + optional `dependsOn`, `runbooks`). 201. v1: 422 if the on-call reference is `NOT_FOUND`; `warnings` in the body for other check failures (D3) |
| PUT | `/services/{serviceId}` | Admin | `If-Match: <version>`; 409 on stale; same on-call check as POST (v1) |
| POST | `/services/{serviceId}/archive` | Admin | 204 |
| POST | `/services/{serviceId}/restore` | Admin | 204; 409 if name taken |
| PUT | `/services/{serviceId}/dependencies` | Admin or owning-team Responder | Body `{ "dependsOn": [ServiceId…] }`, `If-Match` |
| GET | `/services/{serviceId}/dependency-graph?direction=BOTH&depth=1` | Viewer | `DependencyGraph` JSON |
| GET | `/services/{serviceId}/runbooks` | Viewer | |
| PUT | `/services/{serviceId}/runbooks` | Admin or owning-team Responder | Full replace, `If-Match` |
| GET | `/service-catalog/alert-match-rules` | Viewer | All active services' alert match rules (D4); mainly read by `integrations` in-process, exposed for API users |
| POST | `/service-catalog/import?dryRun=true&prune=false` | Admin | Body `application/yaml` or `application/json` (same schema). 200 with `ImportResult`; 422 if any error (nothing applied) |
| GET | `/service-catalog/export?format=yaml&includeArchived=false` | Viewer | v1 (J2). Same schema as import; `format=yaml` or `json` |

The status-page component mapping is not part of catalog's API; it is read and edited through `statuspage`'s component endpoints (I7).

### 7.1 Import format (YAML; JSON is the same shape)

```yaml
apiVersion: firebreak/v1
kind: ServiceCatalog
services:
  - key: checkout-api               # required, upsert key
    name: Checkout API              # required
    owningTeam: payments            # required: team name or TeamId
    tier: TIER_1                    # optional
    dependsOn: [payments-gateway, user-db]   # keys, in this file or already in the catalog
    onCall:                         # optional
      tool: PAGERDUTY
      serviceId: PX1234
      escalationPolicyId: PY5678    # optional
    runbooks:                       # optional, full replace
      - title: Checkout errors spike
        url: https://wiki.example.com/runbooks/checkout
        steps: ["Check gateway status", "Roll back last deploy"]   # v1
    alertMatch:                     # optional, full replace (decision D4)
      - label: service
        value: checkout-api
```

The v1 export (decision J2) writes this same format, so an exported file can be edited and imported again.

| Rule | Behaviour |
|------|-----------|
| Matching | Upsert by `key`. Omitted optional fields are **cleared** (the file is the full desired state of each listed service) |
| Atomic | All-or-nothing: any error → nothing applied, all errors returned with item index and field |
| Dry run | `dryRun=true` validates and returns the change list without writing |
| Prune | `prune=true` archives active services whose key is not in the file. Default `false` |
| References | `dependsOn` resolved in two passes, so order in the file does not matter; cycles allowed (I5) |
| Idempotent | Re-importing the same file gives only `UNCHANGED` and publishes no events |
| Limits | ≤ 1,000 services and ≤ 5 MB per request (NFR-05); YAML parsed safely: no custom tags, alias count capped (NFR-06) |
| On-call check (v1) | Each `onCall` is checked through `OnCallReferenceValidator`; problems are returned as `warnings` and never block the import (D3) |
| Not in file | Status-page components (owned by `statuspage`, I7) |

---

## 8. Frontend

Folder `frontend/apps/web/src/features/catalog/` (replaces the current `CatalogPage` placeholder).

| File / component | Purpose | Phase |
|------------------|---------|-------|
| `CatalogPage.tsx` | Searchable, paged service list; filters: team, tier, archived; "Owner missing" badge | MVP |
| `ServiceDetailPage.tsx` (`/catalog/services/:serviceId`) | Owner, tier, on-call/escalation ref, runbooks, alert match rules, direct upstream/downstream lists | MVP |
| `ServiceForm.tsx` | Create / edit (Admin only); team picker from `admin` API; v1 shows on-call check warnings (D3) | MVP |
| `AlertMatchRulesEditor.tsx` | Add/remove `label = value` rules (Admin only, D4) | MVP |
| `DependencyEditor.tsx` | Search-and-add picker for "depends on" (Admin or owning-team Responder, B5) | MVP |
| `RunbookLinksEditor.tsx` | Add/reorder/remove links (Admin or owning-team Responder, B5); steps editor in v1 | MVP / v1 |
| `ImportDialog.tsx` | Paste or upload YAML → dry-run diff table, errors and (v1) warnings → Apply | MVP |
| `ExportButton.tsx` | Download the catalog as YAML or JSON (J2) | v1 |
| `ServicePicker.tsx` | Exported via `index.ts` for other features (e.g. affected services at declaration) | MVP |
| `DependencyGraphView.tsx` | Upstream/downstream graph; exported for `context`'s incident view (FR-CTX-05) | v1 |
| `catalogApi.ts`, `types.ts` | REST client and types; shared ids from `@firebreak/shared` | MVP |

Write controls are hidden from users who cannot use them (the API still enforces it): owning-team Responders see only the dependency and runbook editors. Mobile-responsive and WCAG 2.1 AA (NFR-09, NFR-10): the graph view has a list alternative. Nothing in `apps/status-page/`.

---

## 9. Dependencies

| Module | Why |
|--------|-----|
| `common` | `ServiceId`, `TeamId`, `OrgId`, `Actor`, `DomainEvent`, `AuditEvent`, exceptions, `RequestContext` |
| `admin` | Validate `owningTeamId` and resolve team names in import (`Directory.team` / `Directory.findTeamByName`); org role checks (`AccessPolicy`); owning-team check for Responder edits (`Directory.teamsOf`, B5); consume `TeamArchived` |

Catalog depends on nothing else. `integrations` implements catalog's `OnCallReferenceValidator` SPI (v1) and reads alert match rules; it depends on catalog, not the other way round (§3.4). `incident`, `people`, `context`, `comms`, `actions`, `statuspage`, `pir`, `reporting` depend on catalog (all allowed by §3.2).

---

## 10. Non-functional requirements

| NFR | How catalog meets it |
|-----|----------------------|
| NFR-05 | Targets at 1,000 active services and 10,000 edges per org: list/search p95 < 300 ms; `graph` depth 3 p95 < 200 ms; `contactsFor` p95 < 100 ms; full 1,000-service import < 30 s. Graph loaded per org into memory per query (small enough) |
| NFR-03 | Catalog reads used by the incident page are fast enough not to threaten the 2 s page load |
| NFR-04 | `contactsFor` / `find` used on the paging path make no external calls |
| NFR-02 | Catalog has no external dependency, so it works when chat/integrations are down. The v1 on-call check never blocks a save when the tool is unreachable (D3) |
| NFR-06 | Only `http(s)` runbook URLs (no `javascript:`); safe YAML parsing with size and alias limits; input length limits |
| NFR-07 | `AuditEvent` with before/after for every create, update, archive, restore, dependency and runbook change, including each one inside an import |
| NFR-08 | Every query filtered by `orgId`; cross-org ids rejected as not found |
| NFR-11 | No hard delete; archived services kept |

---

## 11. Phasing

| Phase | Catalog scope |
|-------|---------------|
| **MVP** ("Service catalog (basic)") | Service CRUD + archive; owning team, fixed tier (J1), on-call/escalation reference (no check; `people` warns at lookup, D3); direct dependencies; runbook links; owning-team Responders edit dependencies and runbook links (B5); alert match rules (D4); YAML/JSON import with dry run; `ServiceCatalog`, `ResponderSuggestions` (depth 0–1), `CatalogAdmin`, `CatalogImport`; list/detail/form/import UI; `ServicePicker` |
| **v1** | `DependencyGraphQuery` with depth up to 5 and `DependencyGraphView` (FR-CTX-05); runbook steps (FR-ACT-07); `contactsFor` depth 2; `OnCallReferenceValidator` SPI check on save and import (D3); YAML/JSON export (J2) |
| **Later** | Nothing required by `requirement.md` |

---

## 12. Acceptance criteria

1. Admin creates a service with key, name and owning team; it appears in the list and `ServiceCreated` + `AuditEvent` are published.
2. Create without owning team, or with a team from another org or unknown to `admin`, → 422 `ValidationException`.
3. Duplicate key or name (case-insensitive) in the same org → 409; the same key in another org succeeds.
4. Changing `key` through update has no effect; key stays the same.
5. A Viewer can GET services but gets 403 on every write endpoint and on import. A Responder outside the owning team gets 403 on every write. A Responder in the owning team can PUT that service's dependencies and runbooks, and gets 403 on create, update, archive, restore, alert match rules and import (B5).
6. Update with a stale `If-Match` version → 409; nothing changes.
7. Self-dependency → 422. Adding A→B then B→A succeeds (cycle allowed), and `graph({A}, BOTH, 5)` returns A and B once each and terminates.
8. Dependency to an archived service → 422. Archiving B removes it from A's graph and from `contactsFor` results but `find(B)` still returns it.
9. `graph({A}, UPSTREAM, 1)` returns exactly A's direct dependencies; `DOWNSTREAM, 1` returns exactly the services that depend on A.
10. `contactsFor({A}, 1)` returns A as `AFFECTED` plus its direct upstream and downstream services, each with owning team and on-call reference; a service with no on-call reference returns an empty `onCallRef`.
11. Runbook URL with scheme `javascript:` or `ftp:` → 422; 21st runbook link → 422.
12. Catalog's API, events, REST and import format contain no status-page component field (mapping owned by `statuspage`).
13. Import of a valid 1,000-service YAML file creates all services and their edges in < 30 s, in one transaction.
14. Import with one bad item (e.g. unknown team, unknown `dependsOn` key) applies nothing and returns the item index, key and field of every error.
15. Dry-run import returns the change list and writes nothing and publishes no events.
16. Importing the same file twice: second run reports all `UNCHANGED` and publishes no events.
17. `prune=true` archives active services missing from the file; `prune=false` leaves them.
18. YAML with a custom tag, too many aliases, or over 5 MB is rejected with 4xx before parsing completes.
19. `TeamArchived` from `admin` sets `ownerMissing` on that team's services and the UI shows the badge.
20. No catalog query ever returns another org's data (tested with two orgs sharing service names and keys).
21. Performance targets in §10 hold in a test with 1,000 services and 10,000 edges.
22. A service with rule `service = checkout-api` is returned by `alertMatchRules`; an archived service's rules are not. A duplicate rule on one service → 422; the 21st rule → 422 (D4).
23. Changing a service's alert match rules publishes `ServiceUpdated` with `alertMatchRules` in `changedFields` (D4).
24. Tier values other than `TIER_1`…`TIER_4` → 422 (J1).
25. (v1) With the validator returning `NOT_FOUND`, saving the service → 422 on `onCallRef`; with `UNAVAILABLE` or a 3 s timeout, the save succeeds and returns a warning; in an import both are warnings only (D3).
26. (v1) Exporting the catalog and importing the file back reports all `UNCHANGED` and publishes no events (J2).

---

## 13. Open questions and assumptions

**Open questions**

| # | Question | Proposed default |
|---|----------|------------------|
| Q1 | Resolved (decision J1): tiers are fixed `TIER_1`–`TIER_4`, not configurable per org. | — |
| Q2 | Resolved: `statuspage` owns the service ↔ component mapping (Component "linked services", common §3.1); catalog stores none. | — |
| Q3 | Resolved: runbook steps are typed into catalog (v1) and read by `actions` via `ServiceCatalog.runbooks`. | — |
| Q4 | Resolved (decision B5): Admins edit everything; owning-team Responders edit that service's runbook links and dependencies (I10). | — |
| Q5 | Resolved (decision D3): v1 checks references on save through `catalog.api.spi.OnCallReferenceValidator` (implemented by `integrations`); MVP only warns at lookup in `people` (§3.1). | — |
| Q6 | Resolved (decision J2): YAML/JSON export in v1, same format as import (§4, §7). | — |
| Q7 | Resolved (decision H3): reports use the owning team **at incident time**. Catalog keeps current state only; `reporting` snapshots the owning team when the service is added to the incident (from `ServiceCatalog` / `ServiceUpdated`). | — |
| Q8 | Resolved (decision D4): catalog stores per-service alert match rules (label key/value); `integrations` applies them (§3.1). | — |

**Assumptions other modules must honour**

- `admin.api.Directory` lets catalog check a `TeamId` and resolve a team by name (team names unique per org among non-archived teams); admin publishes `TeamArchived` (teams are never hard-deleted).
- `people` maps `OnCallTool` + ids to its `OnCallProvider` SPI and falls back to `owningTeamId` when `onCallRef` is empty (FR-PPL-03). Ranking of suggestions is `people`'s job.
- `statuspage` owns the component ↔ service mapping (`Component.serviceIds`), validates service ids via `ServiceCatalog`, and reacts to `ServiceArchived`.
- `incident` rejects archived services as new affected services (`ServiceCatalog.isActive`) but keeps showing them on past incidents.
- `integrations` applies alert match rules exactly as §3.1 defines and refreshes its cache on `ServiceUpdated` / `ServiceArchived` / `ServiceRestored` (D4); in v1 it implements `OnCallReferenceValidator` (D3).
- `admin` grants `EDIT_OWNED_SERVICE_LINKS` to Responders and answers `Directory.teamsOf` (B5).
- Dependency direction everywhere: "A depends on B" ⇒ B is upstream of A.
- `ServiceId` is never reused; consumers may keep it forever.
