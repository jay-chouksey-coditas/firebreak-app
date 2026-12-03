# Firebreak

Firebreak is an incident response platform: one place to declare, run, communicate and learn from production incidents. What it must do is in [requirement.md](requirement.md).

The code is split into separate modules so different people can own different product areas and work on them in parallel. Right now every module is an empty shell: structure only, no features.

## Layout

```
firebreak/
  requirement.md            product requirements
  docs/                     conversation log, design specs and plans
  backend/                  Java 25 + Spring Boot 4.2, Maven multi-module
  frontend/                 React + TypeScript + Vite, npm workspaces
```

## Backend modules

One Spring Boot application, built from one Maven module per product area. Package root for each is `com.firebreak.<area>`.

| Module | Owns | Requirements |
|--------|------|--------------|
| `firebreak-common` | Shared kernel: ids, base types, domain events, errors. Keep it small. | — |
| `firebreak-incident` | Declaring incidents, lifecycle states, severities, incident types, triage items, alerts | §5.1 |
| `firebreak-people` | Incident roles and handovers, on-call lookup, paging and escalation, participants | §5.2 |
| `firebreak-catalog` | Service catalog: services, owning teams, dependencies, runbook links | FR-PPL-05, FR-ADM-02 |
| `firebreak-context` | Current-state summary, impact, evidence, hypotheses, recent changes | §5.3 |
| `firebreak-comms` | Internal status updates, templates, update cadence, stakeholder subscriptions | §5.4 |
| `firebreak-statuspage` | Public status page: components, public updates, email subscribers | FR-COM-04 |
| `firebreak-actions` | Live actions, checklists, follow-up actions | §5.5 |
| `firebreak-timeline` | Automatic timeline and key timestamps | FR-DOC-01 to 04 |
| `firebreak-pir` | Post-incident reviews and the searchable archive | FR-DOC-05 to 11 |
| `firebreak-reporting` | Counts, MTTx trends, follow-up completion | §5.7 |
| `firebreak-admin` | Org settings, users and teams, access control, seats, API keys | §5.8 |
| `firebreak-integrations` | Slack, PagerDuty / Opsgenie / Grafana OnCall, Jira, alert webhooks, video | §6 |
| `firebreak-app` | Starts the application. The only module that depends on all the others. | — |

### Module rules

- Each module has an `api` package (what other modules may use) and an `internal` package (private to the module). The module's root package (e.g. `com.firebreak.people`) holds only `package-info.java`: put every class in `api` or `internal`.
- A module depends only on `firebreak-common`. Modules talk to each other by publishing and listening to domain events (`com.firebreak.common.DomainEvent`).
- If a module truly needs to call another directly, add a Maven dependency on that module and use only its `api` package. Maven rejects circular dependencies.
- `ModuleStructureTest` in `firebreak-app` enforces this with Spring Modulith and ArchUnit. It fails the build if a module uses another module's `internal` code, if a class sits in a module's root package, or if modules depend on each other in a cycle. It runs only when `firebreak-app` is built, so building a single module with `-pl firebreak-<area>` skips it; run the full `verify` before pushing.
- There is no database yet. PostgreSQL and Flyway come in with the first feature that stores data.

## Frontend

```
frontend/
  apps/web/                 main Firebreak app
    src/features/<area>/    one folder per product area, same names as the backend modules
    src/areas.tsx           list of areas: route path, nav label, page
  apps/status-page/         public status page, built as static files for a CDN (NFR-08a)
  packages/shared/          types shared by both apps (@firebreak/shared)
```

The status page is a separate app on purpose: it has to stay reachable even when the main app is down.

## Build and run

You need JDK 25 and Node 24. Maven doesn't need to be installed; use the wrapper.

Backend (from `backend/`):

```powershell
.\mvnw.cmd verify
```

```powershell
.\mvnw.cmd -pl firebreak-app -am spring-boot:run
```

The app runs on http://localhost:8080. Health check: http://localhost:8080/actuator/health

Frontend (from `frontend/`):

```powershell
npm install
```

```powershell
npm run dev:web
```

```powershell
npm run dev:status
```

```powershell
npm run build
```

On macOS or Linux, use `./mvnw` in place of `.\mvnw.cmd`.
