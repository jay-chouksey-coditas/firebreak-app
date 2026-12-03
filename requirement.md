# Firebreak — Incident Response Platform

**Document type:** Product Requirements
**Status:** Draft v0.3 (all open questions resolved — see §12 Decision Log)
**Date:** 2026-12-03

---

## 1. Problem Statement

When a production system goes down, engineering teams must, under time pressure and stress:

1. **Coordinate people** — find out who is on call, pull in the right experts, assign clear roles, and avoid both "nobody is driving" and "too many cooks".
2. **Understand what's broken** — figure out which services and customers are affected, how bad it is, and what changed recently.
3. **Communicate updates** — keep responders, internal stakeholders (leadership, support, sales) and customers informed, at a steady cadence, with consistent messaging.
4. **Track actions** — know who is doing what right now, which mitigations were tried, and what follow-up work must happen afterward.
5. **Document what happened** — produce an accurate timeline and post-incident review so the organisation learns and the same failure does not recur.

Today these activities are spread across chat channels, phone calls, spreadsheets, monitoring dashboards, status pages and docs. The result is lost context, duplicated effort, slow and inconsistent communication, forgotten follow-ups, and post-mortems reconstructed from memory days later.

**Firebreak** is a single place where an incident is declared, run, communicated, and learned from — with the timeline captured automatically as the work happens.

---

## 2. Goals and Non-Goals

### 2.1 Goals

| ID | Goal |
|----|------|
| G1 | Reduce **time to assemble** the right responders after an incident is declared. |
| G2 | Reduce **mean time to resolve (MTTR)** by giving responders shared, current context. |
| G3 | Make stakeholder and customer communication **fast, regular and consistent**. |
| G4 | Ensure **no action item is lost** — during or after the incident. |
| G5 | Make the post-incident review **mostly auto-generated** from data captured during the incident. |
| G6 | Give leadership **visibility into incident trends** (frequency, severity, MTTR, recurring causes). |

### 2.2 Non-Goals (v1)

- Firebreak is **not a monitoring/observability tool**. It ingests alerts and links to dashboards; it does not collect metrics, logs or traces.
- Firebreak is **not a general ticketing system**. Follow-up actions can be synced to Jira/Linear/etc., but Firebreak does not replace them.
- Firebreak does **not auto-remediate** production systems in v1 (no automated rollbacks or runbook execution against infrastructure).
- Firebreak is **not an on-call scheduling product**. It has no scheduler of its own; it reads who is on call from existing tools (PagerDuty, Opsgenie, Grafana OnCall).
- Firebreak is **SaaS only**. No self-hosted or on-prem edition is planned.

---

## 3. Users and Personas

| Persona | Description | Primary needs |
|---------|-------------|---------------|
| **On-call Engineer** | First responder paged by an alert. | Quick declaration, context on what's broken, easy escalation. |
| **Incident Commander (IC)** | Coordinates the response; does not necessarily debug. | Single view of status, roles, actions; prompts for updates. |
| **Subject-Matter Expert (SME)** | Engineer pulled in for a specific service. | Fast onboarding into the incident: summary, timeline, current hypothesis. |
| **Communications Lead** | Owns stakeholder/customer messaging. | Templates, approval flow, one-click publish to all channels. |
| **Stakeholder** (leadership, support, sales, account managers) | Needs to know impact and ETA, not technical detail. | Plain-language updates, subscription to incidents they care about. |
| **Customer / End User** | Affected by the outage. | Public status page, timely and honest updates. |
| **Reliability / Platform Lead** | Owns the incident process and learning. | Post-incident reviews, action-item follow-through, trend analytics. |
| **Org Admin** | Configures the tool. | Severity definitions, roles, integrations, permissions, SSO. |

---

## 4. Incident Lifecycle

```
 Detected ──► Declared ──► Investigating ──► Identified ──► Mitigated ──► Resolved ──► Post-Incident Review ──► Closed
     │            ▲                                                                           │
     └── alert ───┘ (or manual)                                       follow-up actions tracked until done
```

| State | Meaning |
|-------|---------|
| **Detected** | An alert or report exists; not yet confirmed as an incident (triage). |
| **Declared** | Confirmed incident; severity set; response started. |
| **Investigating** | Impact known, cause unknown. |
| **Identified** | Probable cause found; fix in progress. |
| **Mitigated** | Customer impact stopped (e.g. rollback, failover) but underlying cause may remain. |
| **Resolved** | Service fully restored; incident over from the customer's point of view. |
| **Post-Incident Review (PIR)** | Review document being written / review meeting pending. |
| **Closed** | PIR published. Follow-up actions may still be open and tracked separately. |

Incidents may also be marked **Declined / False alarm** from Detected, and **re-opened** from Resolved.

---

## 5. Functional Requirements

Priority key: **M** = Must (MVP), **S** = Should (v1), **C** = Could (later).

### 5.1 Detection and Declaration

| ID | Requirement | Pri |
|----|-------------|-----|
| FR-DEC-01 | Users can declare an incident manually from the web app, Slack (`/incident declare`), or the API, in **under 30 seconds** with only a title and severity required. | M |
| FR-DEC-02 | Incoming alerts from monitoring tools (via webhook) create a **triage item** that an on-call engineer can promote to an incident, merge into an existing incident, or dismiss. | M |
| FR-DEC-03 | Severity levels are configurable per organisation (default: SEV1 critical – SEV4 minor) with a written definition and examples shown at declaration time. | M |
| FR-DEC-04 | Declaring an incident automatically: creates a dedicated Slack channel, a video bridge link, an incident page, and pages the on-call for the affected service(s). | M |
| FR-DEC-05 | Duplicate detection: when declaring, show open incidents with similar titles/affected services and offer to join instead. | S |
| FR-DEC-06 | Incident types (e.g. outage, security, data loss, degraded performance) can carry their own default roles, checklists and comms templates. | S |
| FR-DEC-07 | Private / restricted incidents (e.g. security) are visible only to invited members. | M |

### 5.2 Coordinate People

| ID | Requirement | Pri |
|----|-------------|-----|
| FR-PPL-01 | Defined **incident roles**: Incident Commander, Communications Lead, Scribe, Technical Lead, plus custom roles. Each role has a description and checklist. | M |
| FR-PPL-02 | The declarer becomes IC by default; roles can be assigned, reassigned, or handed over with a recorded **handover note**. | M |
| FR-PPL-03 | Show **who is currently on call** for each service, read from the connected on-call tool (PagerDuty, Opsgenie or Grafana OnCall). Firebreak keeps no schedule of its own. If no on-call tool is connected, the service's owning team is shown instead. | M |
| FR-PPL-04 | **Escalate / page** a person, team or service owner from inside the incident. Paging a service or team goes through the connected on-call tool's escalation policy; paging a named person can also go direct (push, SMS, phone call, Slack). Acknowledgements are tracked either way. | M |
| FR-PPL-05 | Service catalog: each service has an owning team, escalation path, runbook links and dependencies, used to suggest who to pull in. | M |
| FR-PPL-06 | Participant list shows who has joined, their role, and when they joined/left. | M |
| FR-PPL-07 | Long-running incidents support **shift handovers** with a prompted summary of state, open actions and current hypothesis. | S |
| FR-PPL-08 | Responder fatigue indicators: show how long each responder has been active and prompt the IC to rotate after a configurable threshold. | C |

### 5.3 Understand What's Broken

| ID | Requirement | Pri |
|----|-------------|-----|
| FR-CTX-01 | Each incident records **affected services**, **affected customers/regions**, and an **impact summary** in plain language. | M |
| FR-CTX-02 | A pinned **"Current State" summary** (what we know, what we're doing, next update time) that is always at the top of the incident page and channel. | M |
| FR-CTX-03 | Linked alerts are shown with their current state (firing/resolved) and links back to the source dashboard. | M |
| FR-CTX-04 | **Recent changes** feed: deployments, feature-flag changes and config changes for affected services in the window before the incident, ingested from CI/CD and flag tools. | S |
| FR-CTX-05 | Service dependency view highlighting the affected service and its upstream/downstream dependencies. | S |
| FR-CTX-06 | Responders can attach evidence (graphs, log snippets, screenshots, links) which is added to the timeline. | M |
| FR-CTX-07 | **Hypothesis tracking**: record hypotheses with status (open / confirmed / ruled out) so newcomers don't re-investigate dead ends. | S |
| FR-CTX-08 | Surface **similar past incidents** (same services, similar alerts) with their resolution and PIR. | S |
| FR-CTX-09 | AI-generated **catch-up summary** for anyone joining mid-incident, built from timeline and channel messages. | C |

### 5.4 Communicate Updates

| ID | Requirement | Pri |
|----|-------------|-----|
| FR-COM-01 | **Internal status updates** posted from Firebreak go to the incident channel, a company-wide incidents channel, and email/subscribers in one action. | M |
| FR-COM-02 | **Update cadence reminders**: based on severity (e.g. SEV1 every 30 min), the Comms Lead/IC is reminded when the next update is due; overdue updates are flagged. | M |
| FR-COM-03 | **Templates** for each state (investigating, identified, mitigated, resolved) and audience (internal technical, internal business, external customer). | M |
| FR-COM-04 | **Public status page** (hosted by Firebreak) with components mapped to services, current incidents and incident history. External updates are drafted and published from inside the incident. | M |
| FR-COM-04a | Status page component states (operational / degraded / partial outage / major outage / maintenance) can be set manually, and Firebreak suggests a state from the incident's affected services and severity. | M |
| FR-COM-04b | Customers can subscribe to the status page by **email** (double opt-in, one-click unsubscribe), for all components or selected ones, to receive new incidents and updates. | M |
| FR-COM-04e | Additional subscriber channels: RSS/Atom feed, outbound webhook, SMS. | S |
| FR-COM-04c | Status page supports a custom domain (e.g. `status.example.com`) and basic branding (logo, colours). | S |
| FR-COM-04d | Scheduled maintenance announcements on the status page. | S |
| FR-COM-05 | Optional **approval step** for external messages (e.g. Comms/Legal must approve before publishing). | S |
| FR-COM-06 | **Stakeholder subscriptions**: users can follow specific services, severities or incidents and choose channels (email, chat, SMS). | S |
| FR-COM-07 | Separate audiences: technical chatter stays in the incident channel; stakeholders receive curated updates only. | M |
| FR-COM-08 | All updates are timestamped and recorded on the timeline with author and audience. | M |
| FR-COM-09 | AI-assisted drafting of a stakeholder update from the current state and recent timeline. | C |

### 5.5 Track Actions

| ID | Requirement | Pri |
|----|-------------|-----|
| FR-ACT-01 | **Live actions/tasks** during the incident: title, owner, status (todo / in progress / done / abandoned), created from the web UI or chat (`/incident action ...`). | M |
| FR-ACT-02 | The IC sees an **action board** of all open actions and who owns them; unowned actions are highlighted. | M |
| FR-ACT-03 | Actions are linked to hypotheses and timeline events where relevant. | S |
| FR-ACT-04 | Role- and severity-based **checklists** (e.g. "Assign IC", "Post first update", "Notify support") with completion tracking. | M |
| FR-ACT-05 | **Follow-up actions** (post-incident remediation) are distinguished from live actions, have owner, priority and due date, and can be synced two-way with Jira / Linear / GitHub Issues. | M |
| FR-ACT-06 | Reminders and escalation for overdue follow-up actions; reporting on follow-up completion rate per team. | S |
| FR-ACT-07 | Runbook links per service, with the ability to tick through runbook steps as actions. | S |

### 5.6 Document What Happened

| ID | Requirement | Pri |
|----|-------------|-----|
| FR-DOC-01 | **Automatic timeline**: every state change, severity change, role change, page, update, action, attached evidence and alert event is recorded with timestamp and actor. | M |
| FR-DOC-02 | Responders can **pin chat messages** to the timeline (e.g. emoji reaction or message action), and add manual timeline entries, including back-dated ones. | M |
| FR-DOC-03 | Timeline entries can be edited/annotated; original values are retained in the audit log. | M |
| FR-DOC-04 | Key timestamps captured automatically: detected, declared, acknowledged, mitigated, resolved — used to compute TTA, TTM, TTR. | M |
| FR-DOC-05 | **Post-Incident Review (PIR) document** generated from a configurable template, pre-filled with summary, impact, timeline, participants, metrics and follow-up actions. | M |
| FR-DOC-06 | PIR supports collaborative editing, comments, contributing-factor tagging, and a review/approval workflow. | S |
| FR-DOC-07 | PIR is due within a configurable period (e.g. 5 business days for SEV1/2); owners are reminded. | S |
| FR-DOC-08 | Export PIR to Markdown / PDF / Confluence / Google Docs. | S |
| FR-DOC-09 | AI-drafted PIR narrative from the timeline and channel history, clearly marked as draft for human review. | C |
| FR-DOC-10 | Searchable incident archive (by service, severity, tag, date, text). | M |
| FR-DOC-11 | **Blameless nudges**: the PIR editor shows blameless-writing guidance and flags people's names (matched against org users) in cause / contributing-factor fields. Flags are warnings only; they never block publishing. | S |

### 5.7 Insights and Reporting

| ID | Requirement | Pri |
|----|-------------|-----|
| FR-RPT-01 | Dashboard of incident counts by severity, service and team over time. | S |
| FR-RPT-02 | MTTA, MTTM, MTTR trends, filterable by severity/service/team. | S |
| FR-RPT-03 | Follow-up action completion rate and ageing. | S |
| FR-RPT-04 | Recurring contributing factors / tags across incidents. | C |
| FR-RPT-05 | Responder load report (pages and hours per person/team) to spot burnout. | C |

### 5.8 Administration

| ID | Requirement | Pri |
|----|-------------|-----|
| FR-ADM-01 | Configure severities, incident types, roles, checklists, templates and update cadences. | M |
| FR-ADM-02 | Manage teams, users and service catalog (manual entry and import via API/YAML). | M |
| FR-ADM-03 | SSO (SAML/OIDC) and SCIM user provisioning. | S |
| FR-ADM-04 | Role-based access control: Admin, Responder, Viewer, plus per-incident restriction. Admin and Responder are paid seats; Viewer (stakeholders) is free and unlimited (see §11). | M |
| FR-ADM-06 | Seat management: admins see seat usage, can upgrade a Viewer to Responder, and are warned before exceeding purchased seats. Anyone paged into an incident can take part even without a seat, so billing never blocks a response. | S |
| FR-ADM-05 | Manage integrations and API keys. | M |

---

## 6. Integrations

| Category | Examples | Pri |
|----------|----------|-----|
| Chat | **Slack** (MVP); Microsoft Teams later | M |
| Alerting / monitoring | **MVP:** generic webhook, Grafana alerting, Prometheus Alertmanager, AWS CloudWatch (via SNS). **Later:** Datadog, New Relic | M |
| On-call schedules | PagerDuty, Opsgenie, Grafana OnCall (read schedules, trigger escalations) | M |
| Direct paging | Built-in push, SMS and voice to a named person | M |
| Video | Zoom, Google Meet | M |
| Issue trackers | **Jira** (MVP, two-way sync); Linear, GitHub Issues later | M |
| CI/CD and change sources | GitHub, GitLab, ArgoCD, Jenkins, LaunchDarkly | S |
| Docs | Confluence, Google Docs, Notion | S |
| Public API & webhooks | REST API for all core objects; outbound webhooks on incident events | M |

---

## 7. Non-Functional Requirements

| ID | Category | Requirement |
|----|----------|-------------|
| NFR-01 | **Availability** | 99.95% monthly. Firebreak must stay up **when customers' production is down** — it must not share failure domains (cloud region, DNS, auth provider) with the systems it is used to manage. Multi-region active/passive deployment. |
| NFR-02 | **Degraded mode** | If chat or a third-party integration is down, core incident functions (declare, update, actions, timeline) remain usable via web UI, and paging falls back to SMS/voice. |
| NFR-03 | **Latency** | Incident page loads < 2 s (p95); timeline and state updates propagate to all viewers in < 2 s (real-time push). |
| NFR-04 | **Paging latency** | Pages dispatched within 10 s of trigger (p99). |
| NFR-05 | **Scalability** | Support orgs with 5,000 users, 1,000 services, 50 concurrent incidents and 500 concurrent viewers on one incident. |
| NFR-06 | **Security** | Encryption in transit (TLS 1.2+) and at rest; secrets stored in a managed KMS; OWASP Top 10 addressed; SOC 2 Type II readiness. |
| NFR-07 | **Audit** | Immutable audit log of all changes (who, what, when, before/after) retained ≥ 1 year. |
| NFR-08 | **Privacy** | Restricted incidents enforce access at the API level; PII in attachments can be redacted; data residency options (EU/US) in a later phase. |
| NFR-08a | **Status page availability** | The public status page is served from static hosting/CDN, separate from the main app, so it stays reachable even if the Firebreak app is degraded. 99.99% monthly. |
| NFR-09 | **Usability** | A first-time responder can declare an incident and post an update without training. Mobile-responsive web UI; core actions usable from phone. |
| NFR-10 | **Accessibility** | WCAG 2.1 AA for the web app and status page. |
| NFR-11 | **Data retention** | Incident data retained indefinitely by default; configurable retention policy per org. |
| NFR-12 | **Observability of Firebreak** | Firebreak itself is monitored with its own alerting independent of its own paging pipeline. |

---

## 8. Core Data Model (conceptual)

| Entity | Key attributes |
|--------|----------------|
| **Organisation** | name, settings, severity definitions, integrations |
| **User** | name, contact methods, teams, org role |
| **Team** | name, members, on-call schedule reference |
| **Service** | name, owning team, tier, dependencies, runbook links, status-page component, on-call tool reference |
| **StatusPage / Component** | org, domain, branding; component name, linked services, current state |
| **StatusPageSubscriber** | email, components followed, confirmed at |
| **Seat** | org, user, seat type (Admin / Responder / Viewer) |
| **Alert** | source, payload, fingerprint, state, linked incident |
| **Incident** | id, title, type, severity, state, visibility, affected services, impact summary, current-state summary, key timestamps |
| **IncidentRole Assignment** | incident, role, user, assigned at, handed over at, handover note |
| **TimelineEvent** | incident, timestamp, actor, type (state change, update, page, action, note, evidence, alert), payload |
| **StatusUpdate** | incident, audience (internal/external), body, author, approval state, published at |
| **Action** | incident, kind (live / follow-up), title, owner, status, priority, due date, external tracker link |
| **Hypothesis** | incident, statement, status, author |
| **PostIncidentReview** | incident, document body, contributing factors, status, reviewers, published at |
| **Subscription** | user, scope (service / severity / incident), channels |

---

## 9. Release Phasing

### Phase 1 — MVP ("Run an incident end-to-end, and tell customers")
- Declare (web + Slack + alerts → triage), severities, private incidents
- Alert sources: generic webhook, Grafana / Alertmanager, AWS CloudWatch
- Auto-created Slack channel, video link, incident page
- Roles with handover, on-call lookup via PagerDuty/Opsgenie/Grafana OnCall, paging/escalation
- Service catalog (basic)
- Current-state summary, affected services, evidence attachments
- Internal updates with templates and cadence reminders
- **Public status page**: components, incident updates, history, email subscribers
- Free plan (up to 5 responders) and paid per-seat plan
- Live actions, checklists, follow-up actions synced two-way with Jira
- Automatic timeline, pinned messages, key timestamps
- PIR generated from template; searchable archive
- RBAC with Responder/Viewer seats, audit log, public API

### Phase 2 — v1 ("Communicate and learn")
- Status page custom domain, branding, scheduled maintenance; RSS/webhook/SMS subscribers; approval workflow for external messages
- Datadog and New Relic alert integrations
- Internal stakeholder subscriptions
- Recent-changes feed, dependency view, hypothesis tracking, similar past incidents
- Shift handovers, runbooks as actions
- PIR collaboration, review workflow, blameless nudges, exports
- Reporting dashboards (MTTx, follow-up completion)
- SSO/SCIM, seat management, Microsoft Teams, Linear/GitHub Issues

### Phase 3 — Later
- AI catch-up summaries, AI-drafted updates and PIRs
- Responder fatigue and load analytics, recurring-cause analysis
- Data residency, advanced automation (workflows triggered by incident events)

---

## 10. Success Metrics

| Metric | Target (6 months after adoption) |
|--------|-----------------------------------|
| Time from alert to incident declared | ≤ 5 min median |
| Time from declaration to IC assigned | ≤ 2 min median |
| SEV1/2 incidents with first stakeholder update within 15 min | ≥ 90% |
| Update cadence adherence (no overdue updates) | ≥ 85% |
| MTTR (SEV1/2) | 20% reduction vs. baseline |
| SEV1/2 incidents with PIR published within SLA | ≥ 90% |
| Follow-up actions completed by due date | ≥ 75% |
| Responder satisfaction (post-incident survey) | ≥ 4 / 5 |

---

## 11. Commercial Model and Assumptions

### 11.1 Pricing — per responder seat
- **Paid seats:** Admin and Responder (anyone who can declare, lead, or take actions in incidents).
- **Free, unlimited:** Viewers / stakeholders (read incidents, receive updates) and public status-page subscribers. Updates should reach everyone without licence friction.
- **Never block a response on billing:** a person paged into an incident can take part even without a seat; admins are told about it afterwards (FR-ADM-06).

| Plan | Responders | Includes |
|------|-----------|----------|
| **Free** | Up to 5 (Admin + Responder seats combined) | All core incident features (declare, roles, paging, updates, actions, timeline, PIR), Slack, Jira, all MVP alert sources, one public status page on a Firebreak subdomain, unlimited Viewers. |
| **Paid (per seat)** | 6+; every responder seat is billed | Everything in Free, plus SSO/SCIM, status page custom domain and branding, external-message approvals, reporting dashboards, longer audit-log retention. |

Exceeding 5 responders on the Free plan prompts the admin to upgrade; it never locks anyone out of an active incident.

### 11.2 Assumptions
- Target customers are software organisations that use Slack, have at least one on-call rotation, and already use (or will adopt) PagerDuty, Opsgenie or Grafana OnCall.
- Teams already have monitoring; Firebreak consumes their alerts rather than replacing it.
- Firebreak ships as a multi-tenant SaaS web application only.
- Human judgement drives the response; automation assists (reminders, pre-fill, summaries) but never takes production actions in v1.

## 12. Decision Log

| # | Question | Decision | Effect on scope |
|---|----------|----------|-----------------|
| D1 | First chat integration | **Slack** | Slack in MVP; Microsoft Teams in Phase 2. |
| D2 | On-call scheduling | **Integrations only** | No built-in scheduler. On-call is read from PagerDuty/Opsgenie/Grafana OnCall; direct person-to-person paging stays built in. |
| D3 | Public status page in MVP | **Yes** | FR-COM-04, 04a, 04b moved to Must; status page added to Phase 1 and gets its own availability target (NFR-08a). Custom domain, maintenance and approvals stay in Phase 2. |
| D4 | Deployment model | **SaaS only** | No self-hosted edition (added to non-goals). The NFR-01 independence requirement is met by hosting choices, not on-prem. |
| D5 | First issue tracker | **Jira** | Two-way Jira sync for follow-up actions in MVP; Linear and GitHub Issues in Phase 2. |
| D6 | Blameless PIRs | **Gentle nudges** | FR-DOC-11: guidance plus warnings on names in cause fields; never blocks publishing. |
| D7 | Pricing | **Per responder seat** | Viewers free and unlimited; seat management (FR-ADM-06); billing never blocks incident participation. |
| D8 | Status page subscriber channels in MVP | **Email only** | FR-COM-04b is email with double opt-in; RSS, webhook and SMS moved to Phase 2 (FR-COM-04e). |
| D9 | Small-team pricing | **Free up to 5 responders** | Free plan with all core features; paid plan adds enterprise and polish features (§11.1). |
| D10 | Native alerting integrations in MVP | **Grafana / Alertmanager and AWS CloudWatch** | Plus the generic webhook. Datadog and New Relic moved to Phase 2. |

No open questions remain at this stage.

---

## 13. Glossary

| Term | Definition |
|------|------------|
| **IC** | Incident Commander — the person coordinating the response. |
| **SEV** | Severity level of an incident. |
| **MTTA / MTTM / MTTR** | Mean time to acknowledge / mitigate / resolve. |
| **PIR** | Post-Incident Review (a.k.a. post-mortem, retrospective). |
| **Triage item** | An alert or report not yet confirmed as an incident. |
| **Follow-up action** | Remediation work that continues after the incident is resolved. |
