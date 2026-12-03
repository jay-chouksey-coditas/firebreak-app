# Firebreak — Module Scaffold Design

**Date:** 2026-12-03
**Status:** Draft, awaiting approval
**Source:** `requirement.md` v0.3

## Intent

Set up the Firebreak codebase as separate modules so different people can own and build different areas of the product in parallel. This step creates **structure only**: build files, empty packages, one placeholder per module, and apps that build and start. No features.

## Goals / non-goals

- **Goal:** one module per product area from §5 of the requirements, with clear ownership boundaries enforced by the build.
- **Goal:** backend and both frontends build from a clean checkout with one command each.
- **Non-goal:** any feature code, database schema, auth, or integrations.
- **Anti-goal:** module boundaries that let areas reach into each other's internals; that would defeat working separately.

## Approaches

| Approach | Trade-off | Decision |
|----------|-----------|----------|
| **One Spring Boot app, Maven multi-module** (one module per area) | One deployable, one database, simple in-process events for the automatic timeline. Areas can be split into services later. | **Picked by user** |
| Separate microservices per area | Stricter boundaries, but brings service-to-service calls, distributed events and multi-service local setup before any feature exists. | Rejected |

## Layout

```
firebreak/
  requirement.md
  docs/
  backend/                      Maven multi-module (with mvnw wrapper)
    pom.xml                     parent: versions, plugins, module list
    firebreak-common/           shared kernel: ids, base types, domain events, errors
    firebreak-incident/         §5.1 declare, lifecycle, severities, types, triage, alerts
    firebreak-people/           §5.2 roles, handover, on-call lookup, paging, participants
    firebreak-catalog/          services, teams, dependencies, runbook links (FR-PPL-05, FR-ADM-02)
    firebreak-context/          §5.3 current state, impact, evidence, hypotheses, recent changes
    firebreak-comms/            §5.4 internal updates, templates, cadence, stakeholder subscriptions
    firebreak-statuspage/       §5.4 status page components, public updates, email subscribers
    firebreak-actions/          §5.5 live actions, checklists, follow-up actions
    firebreak-timeline/         §5.6 timeline events, key timestamps (FR-DOC-01..04)
    firebreak-pir/              §5.6 post-incident reviews, archive search
    firebreak-reporting/        §5.7 dashboards and metrics
    firebreak-admin/            §5.8 org settings, users, RBAC, seats, API keys
    firebreak-integrations/     §6 Slack, PagerDuty/Opsgenie/Grafana OnCall, Jira, alert webhooks, video
    firebreak-app/              Spring Boot main class; depends on all modules; config
  frontend/                     npm workspaces
    package.json
    apps/web/                   React + Vite + TS main app; one folder per area under src/features/
    apps/status-page/           React + Vite + TS public status page, built as static files (NFR-08a)
    packages/shared/            shared TS types and API client
```

## Rules for modules

- Package root per module: `com.firebreak.<area>` (e.g. `com.firebreak.incident`).
- Each module has an `api` package (what other modules may use) and an `internal` package (private to the module).
- Feature modules depend only on `firebreak-common` for now. Cross-area communication goes through domain events in `common`. If an area later needs a direct call into another, it adds a Maven dependency on that module; Maven rejects cycles.
- `firebreak-app` is the only module that knows about all the others.

## Stack (my calls)

- **Java 25** (installed, LTS), **Spring Boot 4.2.0** (latest stable at build time), **Maven 3.9.16** via wrapper since Maven isn't installed.
- **Spring Modulith 2.2.0** (test-time only) to check that no module reaches into another module's `internal` package and that there are no cycles. Maven alone can't catch the first, since Java packages are public.
- Spring Boot Actuator in `firebreak-app` so `/actuator/health` proves the app starts.
- **No database yet.** PostgreSQL + Flyway get added with the first real feature, so the scaffold starts without a DB running.
- **Frontend:** Node 24, Vite, React, TypeScript, React Router in `web`. ESLint from the Vite template.
- `git init` at `firebreak/` with a `.gitignore`. Nothing committed unless asked.

## Done means

- `backend/mvnw verify` succeeds and `firebreak-app` starts and returns UP on `/actuator/health`.
- `npm install` and `npm run build` in `frontend/` build both apps.
- A short `README.md` in `firebreak/` lists the modules, what each owns, and how to build and run.

## Left to the builder

Exact dependency versions, placeholder class names, and the content of the per-feature folders in `apps/web`.
