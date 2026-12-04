# Firebreak — Open Questions and Recommended Answers

**Date:** 2026-12-03
**Source:** the "Open questions" sections of every `backend/firebreak-*/specs.md`, de-duplicated.
**Status:** all recommendations accepted on 2026-12-03 and applied to the module specs. Each spec records the decision as `Resolved (decision <ID>)`. To change one later, edit the row here and the matching spec.

★ = needs a decision before MVP build starts. The rest can wait until v1 or later.

Questions that came up in more than one spec are merged; the source column lists every spec that raised one.

---

## A. Plans, seats and billing

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| A1 ★ | How is the Paid plan bought and how are seats charged? Not in requirements. | Use a billing provider (e.g. Stripe Billing) as the source of subscription and seat quantity. Firebreak stores only the plan and seat count it gets from it. | Sales-led invoices handled by hand for the first customers. · Build own billing (not advised). | admin OQ6 | Accepted (Rec) |
| A2 ★ | Downgrading Paid → Free with more than 5 paid seats or Paid features in use. | Allow the downgrade only when Admin + Responder seats ≤ 5. Paid features switch off, but their config is kept for a later re-upgrade. | Automatically turn extra Responders into Viewers (keep the most recently active). · Block the downgrade until every Paid feature is removed by hand. | admin OQ7 | Accepted (Rec) |
| A3 ★ | Do API keys use a seat? | No. They are not people. | Each key counts as a Responder seat. · Free plan limited to N keys. | admin OQ8 | Accepted (Rec) |
| A4 | Is 6 seats the minimum on Paid? | No minimum. Paid is billed per seat at any size, so a small team that needs SSO can buy it. | Minimum of 6 seats, the literal reading of §11.1. | admin OQ9 | Accepted (Rec) |
| A5 | How many status pages can a Paid org have? | One per org in MVP and v1. | Several pages on Paid (e.g. per product or region) in a later phase. | admin OQ10, statuspage 1 | Accepted (Rec) |
| A6 ★ | Should admins hear about every seatless person who was paged, or only those who acted? | Every seatless paged person, at most once per person per month. Add an "acted: yes/no" flag later. | Only people who actually made a change (needs extra calls from people/actions to admin). | admin OQ2 | Accepted (Rec) |
| A7 ★ | Someone is paged (in PagerDuty, or found in Slack) but has no Firebreak account. | Create a provisional Viewer account from their email. They sign in by a one-time email link and can act in that incident without a seat (FR-ADM-06). | Page them by name through the tool; they join only after an admin invites them. · Reject them with a sign-in link. | admin OQ4, people Q1, integrations 10 | Accepted (Rec) |
| A8 | Are v1 connectors (Teams, Datadog, docs exports, …) Paid only? | No. All connectors are on every plan; §11.1 does not list them as Paid features. | Put v1 connectors behind Paid. | integrations 7 | Accepted (Rec) |

## B. Identity and access

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| B1 ★ | What is the MVP login method? | Firebreak's own email + password with TOTP, required for Admins and optional for others. Hosted by Firebreak, so it does not share a failure domain with the customer's IdP (NFR-01). | One-time email link (depends on the email provider being up). · Google or GitHub sign-in (shared failure domain). | admin OQ13 | Accepted (Rec) |
| B2 ★ | The customer's SSO provider is down during an incident. Who can still sign in? | Break-glass local login (password + TOTP) for Admins **and** Responders, opt-in per org. Every use is audited and admins are told. | Break-glass for Admins only. · No break-glass; long SSO sessions (e.g. 7 days) instead. | admin OQ11 | Accepted (Rec) |
| B3 | Can one person belong to several orgs? | No. One org per user in MVP. | Several orgs with an org switcher (agencies, consultants) later. | admin OQ12 | Accepted (Rec) |
| B4 | Right to erasure vs. permanent audit and incident records. | Anonymise: the name becomes "Former user #N" and contact details are deleted. The audit log keeps only the user id, and personal fields in audit payloads are pseudonymised. | Keep everything (legitimate-interest basis). · Hard-delete (breaks audit, NFR-07). | admin OQ14 | Accepted (Rec) |
| B5 | Who can edit the service catalog? | Admins edit everything. Responders in a service's owning team can edit its runbook links and dependencies. | Admin only. · Any Responder. | admin OQ15, catalog Q4 | Accepted (Rec) |
| B6 ★ | Can an Admin get into a restricted incident (e.g. all members have left)? | Yes, break-glass: the Admin adds themself with a reason. It is audited and current members are told. | No access ever. · A separate "security admin" role. | incident Q3 | Accepted (Rec) |
| B7 | Can a restricted incident be made normal again? | Yes. The Slack channel stays private (Slack cannot make it public) and Firebreak shows a note. | One-way only: a restricted incident stays restricted. | incident Q4 | Accepted (Rec) |
| B8 | Exporting a restricted PIR to Confluence or Google Docs. | Allowed only for Admins and incident members, with a warning that access control leaves Firebreak. | Block export of restricted PIRs. · Allow anyone who can view it. | pir OQ-10 | Accepted (Rec) |

## C. Incident lifecycle and metrics

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| C1 | Should a triage item auto-decline when all its alerts resolve? | No. Show an "all alerts resolved" badge and suggest dismissing. | Auto-decline after a quiet period set by the org (e.g. 30 min). | incident Q2 | Accepted (Rec) |
| C2 ★ | Can users create a triage item by hand ("a report", §4)? | Yes: "Report a problem" from the web and API creates a Detected item. | Alerts only. | incident Q5 | Accepted (Rec) |
| C3 ★ | Can a declared incident be marked a false alarm? (§4 allows it only from Detected.) | Yes, as a flag when resolving ("Resolved — false alarm"). Left out of MTTx, counted separately. | Strict §4: only from Detected. · A full Declined transition from any active state. | incident Q7, reporting | Accepted (Rec) |
| C4 | Suggest a severity from the alert's own severity label? | Yes. Prefill from an org mapping of alert label → severity; a person confirms. | No suggestion. | incident Q9 | Accepted (Rec) |
| C5 ★ | How do incidents that never get a PIR reach Closed? | The org sets which severities need a PIR (default SEV1–2). For the rest, `incident` offers "Close without PIR" once Resolved. | Every incident needs a PIR. · Auto-close N days after Resolved. | pir OQ-2 | Accepted (Rec) |
| C6 | Page the on-call automatically when an affected service is added after declaration? | No. Suggest it, with one-click paging. | Always auto-page. · Auto-page only for SEV1/2. | people Q6 | Accepted (Rec) |
| C7 ★ | What counts as "acknowledged" (for TTA)? | The first human acknowledgement. For a manual declaration, the declaration itself counts. For an alert, the earlier of the first page ack or promotion to an incident. | Only page acknowledgements count (manual declarations with no page have no TTA). · Acknowledged = IC assigned. | timeline Q5, reporting | Accepted (Rec) |

## D. Paging and on-call

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| D1 ★ | With no on-call tool connected, who gets paged for a service or team? | The team's "escalation contacts" (default: team leads). If none are set, all team members. | Always all members. · The IC chooses who to page each time. | people Q2 | Accepted (Rec) |
| D2 ★ | Default timeout for a direct-page ack, and the default fatigue threshold. | 5 min ack timeout, then the next channel. Fatigue off by default; suggest 4 h when an admin turns it on. | 3 min or 10 min timeout. · Fatigue on by default at 8 h. | people Q3 | Accepted (Rec) |
| D3 | Check on-call references against the tool when a service is saved? | v1: yes, through an `OnCallReferenceValidator` SPI. MVP: warn when the lookup fails. | Never check. · Check from MVP. | catalog Q5 | Accepted (Rec) |
| D4 ★ | Who maps alert labels to services? | `catalog` stores "alert match rules" per service (label key/value); `integrations` applies them. If nothing matches, the responder picks a service when promoting. | `integrations` keeps a mapping per connection. · Always picked by hand at promotion. | incident Q6 | Accepted (Rec) |

## E. Communication and status page

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| E1 | Does a public status-page update reset the internal update cadence? | No. The audiences are kept apart (FR-COM-07). | Yes. · Each org decides. | comms 3 | Accepted (Rec) |
| E2 ★ | Who gets internal email updates in MVP, before subscriptions arrive in v1? | Org email lists per severity, set by admins. | Every Viewer in the org. · The IC picks recipients per update. | comms 4 | Accepted (Rec) |
| E3 | Approval rules for external messages (v1). | One approval from any listed approver; you cannot approve your own message. On SEV1 the IC can bypass with a reason, which is audited and approvers are told. | No bypass ever. · Two approvals required. | comms 5, statuspage 4 | Accepted (Rec) |
| E4 | Post internal updates from Slack (`/incident update`)? | v1. | MVP. · Web only, never Slack. | comms 6 | Accepted (Rec) |
| E5 | Should reminders and overdue flags appear on the timeline? | Overdue flags yes (they show process gaps in the PIR); reminders no. | Neither. · Both. | comms 7 | Accepted (Rec) |
| E6 | Should status-page sign-up work while the Firebreak API is down? | Not in MVP. In v1, an edge function writes sign-ups to a durable queue. | Build it in MVP. · Never. | statuspage 2 | Accepted (Rec) |
| E7 ★ | How is a published public update corrected? | It cannot be edited; post a new correcting update. | Editable, with a visible "edited" mark and history. | statuspage 3 | Accepted (Rec) |
| E8 ★ | How long are unsubscribed and expired subscriber records kept? | Delete EXPIRED records after 30 days. Keep UNSUBSCRIBED only as a hashed email on a suppression list. | Keep full records forever. · Delete everything at once (lose the suppression list). | statuspage 6 | Accepted (Rec) |
| E9 | SMS opt-in rules per country (v1). | Decide in v1 with the chosen SMS vendor; start with a country allow-list. | Single opt-in code for every country. | statuspage 7 | Accepted (Rec) |
| E10 | Does a public update count as the "first stakeholder update" in §10? | No. Count internal updates only, and report the first public update as its own metric. | Either kind counts. | reporting | Accepted (Rec) |

## F. Context and evidence

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| F1 | Should recent changes also cover direct upstream services? | Affected services only (as FR-CTX-04 says); add a toggle for direct upstream later. | Include direct upstream now. | context 3 | Accepted (Rec) |
| F2 | Should the 24 h change window and the 12-month similar-incident lookback be org settings? | No. Fixed defaults, with a filter in the UI. | Org settings in Admin. | context 4 | Accepted (Rec) |
| F3 | Automatic PII detection in attachments? | Defer to a later phase; manual redaction only. | A simple pattern warning (emails, card numbers) in v1. | context 5 | Accepted (Rec) |
| F4 ★ | Upload size limit and allowed types. | 25 MB; images, plain text/logs, PDF, CSV, JSON. | 10 MB. · 100 MB. | context 6 | Accepted (Rec) |
| F5 | Region for evidence file storage. | The app's region in MVP; buckets per region when data residency arrives. | Per-region buckets from the start. | context 7 | Accepted (Rec) |
| F6 ★ | Keep "Context" as a top-level nav item? | No. Context is a tab on the incident page. Do the same for other incident-scoped areas (timeline, actions). | Keep the top-level nav item. | context 8 | Accepted (Rec) |

## G. Timeline and PIR

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| G1 | Mirror timeline entries into the Slack channel? | No. | Post the key changes (state, severity, role) to the channel. | timeline Q6 | Accepted (Rec) |
| G2 | Keep PIR editing events (edits, comments) off the timeline. | Add `timelineVisible()` to `IncidentEvent`, default true; PIR editing events return false. | Timeline keeps its own ignore list. · PIR editing events do not implement `IncidentEvent`. | pir OQ-5 | Accepted (Rec) |
| G3 | How deep should PIR co-editing go (v1)? | Lock per section, with live pushed updates. | Full real-time co-editing (CRDT such as Yjs plus WebSocket). | pir OQ-6 | Accepted (Rec) |
| G4 | Business days for PIR due dates and follow-up dates. | Mon–Fri in the org's time zone, no holidays (v1). Add a holiday calendar later. | Working days and holidays set by the org from v1. | pir OQ-7, actions 11 | Accepted (Rec) |
| G5 | Should blameless nudges also match first names? | No. Match full names and @mentions only. | Match first names when they are unique in the org. | pir OQ-8 | Accepted (Rec) |

## H. Reporting

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| H1 | What is the MTTR baseline for the "20% reduction" target? | The org's first 30 days in Firebreak, or a baseline an admin enters by hand. | First 90 days. · No baseline; show the trend only. | reporting | Accepted (Rec) |
| H2 | Which team gets credit for a follow-up action? | The follow-up's own `teamId` (set at creation, defaulting to the owner's main team). | Every team the owner belongs to. · The teams owning the incident's services. | reporting, actions | Accepted (Rec) |
| H3 | Report by the service's owning team at incident time, or the current one? | At incident time (a snapshot). | The current owning team. | catalog Q7 | Accepted (Rec) |
| H4 | A job to rebuild reporting data from scratch? | Yes, in v1. Each module provides a bulk-read API. | Rely only on replaying the event registry. | reporting | Accepted (Rec) |
| H5 | Restricted incidents in aggregate numbers. | Counted by default; the org can choose to leave them out. | Always counted. · Never counted. | reporting | Accepted (Rec) |
| H6 | Abandoned follow-ups in the "completed by due date" rate. | Left out of the rate and shown separately. | Counted as missed. | actions 6 | Accepted (Rec) |

## I. Integrations and vendors

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| I1 ★ | Vendors for SMS/voice, email and push. | One main SMS/voice vendor plus a second one for failover (NFR-02, NFR-04), a transactional email provider, and standard web push. Final picks to be made by price and region cover. | One vendor for everything (no failover). | integrations 1 | Accepted (Rec) |
| I2 ★ | "Built-in push": web or native app? | Browser web push only (NFR-09 asks for a responsive web UI, not an app). | A native mobile app (much larger scope). | integrations 2 | Accepted (Rec) |
| I3 | Where phone numbers and push registrations live. | Phone numbers in `admin` (User contact methods, §8); web-push registrations in `integrations`. | Everything in `admin`. | integrations 3 | Accepted (Rec) |
| I4 ★ | Jira Cloud only, or Data Center too? | Cloud only; a SaaS product cannot easily reach Data Center behind a firewall. | Data Center in v1. | integrations 4 | Accepted (Rec) |
| I5 | Archive the Slack channel when the incident closes? | Archive it 7 days after Closed; the org can change the delay. | Never archive. · Archive at once when Closed. | integrations 5 | Accepted (Rec) |
| I6 | Several Slack workspaces or Jira sites per org? | One each in MVP; several in v1 for larger customers. | One each, always. | integrations 6 | Accepted (Rec) |
| I7 | Can an existing Jira issue be linked to a follow-up action? | Yes, link by issue key (avoids duplicate issues). | Only issues created from Firebreak. | integrations 8 | Accepted (Rec) |
| I8 | How long are raw inbound webhook payloads kept? | 30 days fixed; they are operational data, not incident records. | Follow the org's retention policy. | integrations 9 | Accepted (Rec) |

## J. Catalog

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| J1 | Should service tiers be configurable per org? | No. Fixed TIER_1 – TIER_4 in MVP. | Tiers set by the org. | catalog Q1 | Accepted (Rec) |
| J2 | Offer a YAML export of the catalog (round trip / GitOps)? | Yes, in v1. It is cheap given the YAML import. | No export. | catalog Q6 | Accepted (Rec) |

## K. Platform

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| K1 ★ | Which broker fans live updates out to several app nodes? | PostgreSQL `LISTEN/NOTIFY` in MVP (no new infrastructure); move to Redis if load needs it. | Redis from the start. | app | Accepted (Rec) |
| K2 | Where does `RequestContext` live? | Interface in `common`, implementation in `app` using `admin.api`. | Implementation in `admin`. | common | Accepted (Rec) |
| K3 | `SeatlessParticipationRecorded` is not an `IncidentEvent`. Agree? | Yes. It is a billing fact, not incident history. | Make it an `IncidentEvent` so it shows on the timeline. | admin OQ5 | Accepted (Rec) |

---

## L. New questions raised while applying the decisions

These came up while the decisions above were written into the specs. All four recommendations were accepted on 2026-12-03 and applied to the specs.

| # | Question | Recommended | Other options | Source | Decision |
|---|----------|-------------|---------------|--------|----------|
| L1 | Can an incident be re-opened while it is in Post-Incident Review? (§4 allows re-open only from Resolved.) | Yes: it goes back to Investigating. The draft PIR is kept and shows a "refresh from timeline" prompt. | Only from Resolved; otherwise declare a new incident linked to the old one. | pir OQ-3 | Accepted (Rec) |
| L2 | Who gets the escalation for an overdue follow-up action? | The owner first, then the owner's team escalation contacts (decision D1, default team leads). | Owner plus the whole team. · Owner plus the IC of the incident. | actions 5 | Accepted (Rec) |
| L3 | A normal incident becomes restricted, but Slack cannot make its public channel private. | Create a new private channel, invite current members, post a pointer in the old channel and archive it. | Keep the public channel and show a warning. · Only on Slack plans that allow converting channels. | integrations 15 | Accepted (Rec) |
| L4 | Does an incident resolved as a false alarm need a PIR? | No, whatever its severity. (Applied in the incident spec.) | Follow the normal severity rule (C5). | incident (C3 + C5) | Accepted (Rec) |
