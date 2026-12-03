# firebreak-admin — Module Spec

**Module:** `firebreak-admin` (`com.firebreak.admin`)
**Source:** `requirement.md` v0.3, `backend/firebreak-common/specs.md` (cross-module contracts), `README.md`
**Status:** Draft

---

## 1. Purpose and scope

`admin` owns tenancy, identity, access and billing state. It is the lowest product layer: every other module may call `admin.api`, and `admin` depends only on `common` (common §3.2).

**In scope**

- Organisation: name, settings, plan (Free / Paid), purchased seats.
- User (name, contact methods, teams, org role) and Team (name, members, on-call schedule reference).
- Org RBAC: Admin / Responder / Viewer (FR-ADM-04), and the capability checks other modules call.
- Seats and seat rules: Free limit of 5 paid seats, upgrade prompts, warnings before exceeding purchased seats, and "never block a response on billing" (FR-ADM-06, §11.1, D7, D9).
- Plan entitlements: which features are Paid-only (§11.1).
- API keys (FR-ADM-05).
- Login, SSO (SAML / OIDC) and SCIM provisioning (FR-ADM-03).
- Immutable audit log store and query, fed by `common.AuditEvent` from every module (NFR-07).
- Per-org data retention policy (NFR-11).
- The Admin UI shell, which also hosts config screens owned by other modules (FR-ADM-01).

**Out of scope (owned elsewhere, common §3.1)**

| Concern | Owner |
|---------|-------|
| Per-incident restriction / membership (FR-DEC-07) | `incident` |
| Severities, incident types | `incident` |
| Incident role definitions, participants, paging, on-call lookup | `people` |
| Checklists | `actions` |
| Comms templates, update cadences | `comms` |
| Service catalog and its import | `catalog` |
| Integration connector configs and credentials (Slack, PagerDuty, Jira, …) | `integrations` |
| Sending email / SMS / push | `integrations` (via SPI) |
| On-call schedules themselves (D2: no built-in scheduler) | external on-call tool, read by `people` |

---

## 2. Requirements covered

| ID | Summary | Pri | Phase |
|----|---------|-----|-------|
| FR-ADM-01 | Admin UI hosts config screens for severities, types, roles, checklists, templates, cadences (navigation only here) | M | MVP |
| FR-ADM-02 | Manage teams and users (service catalog part is `catalog`) | M | MVP |
| FR-ADM-03 | SSO (SAML/OIDC) and SCIM provisioning — Paid only (§11.1) | S | v1 |
| FR-ADM-04 | RBAC Admin / Responder / Viewer; Admin + Responder are paid seats, Viewer free and unlimited | M | MVP |
| FR-ADM-05 | Manage API keys (integration credentials are `integrations`) | M | MVP |
| FR-ADM-06 | Seat usage, Viewer→Responder upgrade, warning before exceeding purchased seats, paged person acts without a seat | S | v1 (paged-access rule from MVP, see §11) |
| §11.1 / D7 / D9 | Free plan ≤ 5 Admin+Responder seats; Paid per seat; Paid-only features; upgrade prompt, never lock out of an active incident | — | MVP |
| NFR-01 | Auth provider must not share failure domains with customers' systems | — | MVP |
| NFR-05 | 5,000 users per org | — | MVP |
| NFR-06 | TLS, encryption at rest, KMS secrets, OWASP, SOC 2 readiness | — | MVP |
| NFR-07 | Immutable audit log, who/what/when/before/after, ≥ 1 year | — | MVP |
| NFR-11 | Incident data kept indefinitely by default; configurable per org | — | MVP |

---

## 3. Domain model

### 3.1 Entities

| Entity | Attributes | Invariants |
|--------|-----------|------------|
| **Organisation** | `OrgId id`, `name`, `settings` (timezone; working days), `plan` (FREE / PAID), `purchasedSeats` (Paid only), `billingCustomerRef?`, `billingSubscriptionRef?`, `createdAt` | `name` non-blank. `purchasedSeats` is null on Free, ≥ 1 on Paid: there is no minimum, Paid is billed per seat at any size (decision A4). `plan` and `purchasedSeats` are only written from the billing provider's subscription (decision A1, `SubscriptionSync`). Working days are fixed Mon–Fri in the org's time zone, with no holidays (decision G4); a holiday calendar comes later. |
| **User** | `UserId id`, `orgId`, `name`, `email` (login id), `contactMethods[]`, `orgRole` (ADMIN / RESPONDER / VIEWER), `primaryTeamId?`, `status` (INVITED / ACTIVE / DEACTIVATED / ANONYMISED), `source` (MANUAL / SCIM / SSO_JIT / PAGED_PROVISIONAL), `externalIds` (e.g. SCIM id, Slack user id), `createdAt` | `email` unique per org (cleared on anonymisation). A user belongs to exactly one org (decision B3). Never hard-deleted (timeline/audit keep pointing at it). At least one ACTIVE Admin per org. `primaryTeamId`, when set, is one of the user's teams; it is the default team for follow-up actions the user owns (decision H2). |
| **LocalCredential** | `userId`, `passwordHash`, `totpSecretRef?` (KMS), `totpEnrolledAt?`, `failedAttempts`, `lockedUntil?` | Firebreak's own login (decision B1). TOTP is required for Admins (an Admin without TOTP must enrol before the session is usable) and optional for others. Provisional users have no password. |
| **OneTimeLoginLink** | `orgId`, `userId`, `tokenHash`, `incidentId?`, `createdAt`, `expiresAt` (15 min), `usedAt?` | Used only by PAGED_PROVISIONAL users (decision A7). Single use; stored as a hash. |
| **ContactMethod** | `type` (EMAIL / PHONE_SMS / PHONE_VOICE / SLACK), `value`, `primary` | Used by `people` for direct paging (FR-PPL-04). At most one primary per type. Phone numbers live here, in E.164 form; web-push registrations live in `integrations`, not here (decision I3). |
| **Team** | `TeamId id`, `orgId`, `name`, `memberIds[]`, `leadIds[]`, `escalationContactIds[]`, `onCallScheduleRef?` = { `provider` (PAGERDUTY / OPSGENIE / GRAFANA_ONCALL), `externalScheduleId` }, `archived` | `name` unique per org among non-archived teams. Leads and escalation contacts must be members. The ref is only a pointer; the connection and credentials live in `integrations` (D2). With no on-call tool, the team is paged through its escalation contacts; if none are set, its leads; if no leads, all members (decision D1, resolved by `Directory.escalationContacts`). |
| **Seat** | `orgId`, `userId`, `type` (ADMIN / RESPONDER / VIEWER), `assignedAt`, `releasedAt?` | One open Seat per non-deactivated user; `type == user.orgRole`. Seat history is kept for billing. |
| **PagedParticipationGrant** | `orgId`, `userId`, `IncidentId`, `grantedAt`, `endedAt?`, `adminNoticeState` (NEW / SEEN), `adminNotified` (bool) | Created only for users without a paid seat. Lets the user act in that one incident (§11.1). Idempotent per (user, incident). `adminNotified` is true only for the first grant of that user in a calendar month (org time zone), see S6. |
| **ApiKey** | `ApiKeyId id`, `orgId`, `name`, `prefix` (first 8 chars, shown in UI), `secretHash`, `role` (ADMIN / RESPONDER / VIEWER), `createdBy`, `createdAt`, `lastUsedAt?`, `expiresAt?`, `revokedAt?` | Raw secret shown once at creation, stored only as a hash (NFR-06). Revoked or expired keys always fail. A key never uses a seat, whatever its role (decision A3). |
| **SsoConfig** | `orgId`, `protocol` (SAML / OIDC), SAML: `idpEntityId`, `idpSsoUrl`, `idpCertificate`; OIDC: `issuer`, `clientId`, `clientSecretRef` (KMS); `enforced` (bool), `jitProvisioning` (bool), `breakGlassEnabled` (bool, default false), `groupRoleMappings[]` | Requires Paid plan. Secrets only as KMS references (NFR-06). `breakGlassEnabled` lets Admins and Responders use local login while `enforced=true` (decision B2). |
| **ScimToken** | `orgId`, `tokenHash`, `createdAt`, `rotatedAt` | One active token per org. Paid only. |
| **AuditEntry** | `id`, `orgId`, `actor`, `entityType`, `entityId`, `action` (CREATED / UPDATED / DELETED), `before` (JSON), `after` (JSON), `occurredAt`, `recordedAt`, `prevHash`, `hash` | Append-only. No update path. Deleted only by the retention job after the retention period. Refers to people by user id only. Personal fields of a User (name, email, contact methods) in `before`/`after` are stored as pseudonym tokens, never as plain values (decision B4). |
| **PersonalDataVault** | `orgId`, `userId`, `token`, `value` (encrypted) | Maps audit pseudonym tokens back to real values for display. Deleted when the user is anonymised, so old audit entries stay intact (hash chain unchanged) but no longer show personal data (decision B4). |
| **RetentionPolicy** | `orgId`, `incidentDataRetention` (INDEFINITE or N days), `auditRetentionDays` | Default INDEFINITE (NFR-11). `auditRetentionDays` ≥ 365 (NFR-07). Above 365 only on Paid (§11.1). |

New ids in `admin.api`: `ApiKeyId`. `OrgId`, `UserId`, `TeamId`, `IncidentId` come from common.

### 3.2 State machines

```
User:   INVITED ──accept / SSO first login / SCIM create──► ACTIVE ◄──reactivate── DEACTIVATED
                                                              └────deactivate / SCIM delete────┘
        (none) ──people: provisionPagedUser──► ACTIVE (VIEWER, source PAGED_PROVISIONAL)
        DEACTIVATED ──anonymise (Admin)──► ANONYMISED   (terminal)
Grant:  (none) ──people: grantPagedParticipation──► OPEN ──people: endPagedParticipation──► ENDED
Plan:   FREE ──billing provider confirms subscription──► PAID
        PAID ──downgrade (only if Admin + Responder seats ≤ 5, S11) or subscription ended──► FREE
```

**Anonymisation (decision B4).** Only a DEACTIVATED user can be anonymised. The name becomes "Former user #N" (N is a per-org counter), email and contact methods are deleted, external ids and credentials are removed, and the user's `PersonalDataVault` rows are deleted. The user id stays, so timeline, audit and incident records still point at it.

### 3.3 Seat and plan rules

| # | Rule | Source |
|---|------|--------|
| S1 | Admin and Responder use a paid seat. Viewer is free and unlimited. API keys never use a seat (decision A3). | FR-ADM-04, §11.1 |
| S2 | Seats used = ACTIVE + INVITED users with role ADMIN or RESPONDER. **Design decision:** pending invites count, so accepting an invite can never push the org over its limit. | — |
| S3 | Free plan: seats used ≤ 5. An admin action that would make it 6 (invite, role change, reactivate) is not applied; the API returns `409 SEAT_LIMIT_FREE` and the UI shows the upgrade prompt. | §11.1, D9 |
| S4 | Paid plan: an admin action that would exceed `purchasedSeats` first returns `409 SEAT_WARNING_PURCHASED`; repeating it with `acknowledgeSeatWarning=true` applies it and asks the billing provider to raise the seat quantity (`BillingProvider.requestSeatQuantity`). `purchasedSeats` changes only when the provider confirms (decision A1). | FR-ADM-06, decision A1 |
| S5 | A user without a paid seat who is paged into an incident can act in that incident. No seat check is made on this path, on any plan, at any seat count. | FR-ADM-06, §11.1, §3.5 common |
| S6 | Every grant from S5 is listed for admins on the seats page. Admins are notified (digest + push) about each seatless paged person at most once per person per calendar month, even if that person is paged into several incidents. Every paged person counts, not only those who acted; an "acted: yes/no" flag may be added later. | FR-ADM-06, §11.1, decision A6 |
| S7 | Seat rules never revoke access mid-incident. Hitting a limit only affects admin actions on roles. | §11.1 "never locks anyone out" |
| S8 | Deactivating a user, or changing Admin/Responder → Viewer, releases the seat at once. | — |
| S9 | Cannot deactivate or demote the last ACTIVE Admin (`409 LAST_ADMIN`). | Design decision: an org must stay manageable. |
| S10 | SCIM and SSO-JIT users get the role from `groupRoleMappings`, default VIEWER. If that would break S3/S4 (no one to prompt), the user is created as VIEWER and admins get a seat warning. | Design decision: provisioning must not fail silently or overspend. |
| S11 | Downgrade Paid → Free is allowed only when Admin + Responder seats used ≤ 5; otherwise `409 DOWNGRADE_SEAT_LIMIT` and nothing changes. After the downgrade, Paid features switch off (entitlement checks return false) but their configuration (SSO, custom domain, branding, approvals) is kept, so a later re-upgrade turns them back on. If the billing provider ends the subscription while more than 5 seats are used, the org still moves to FREE, no one is demoted (S7), and S3 blocks new paid seats until the count is ≤ 5. | decision A2 |
| S12 | A paged person with no Firebreak account gets a provisional user: role VIEWER, status ACTIVE, source PAGED_PROVISIONAL, created from their email. They sign in only with a one-time email link and act in that incident through a normal grant (S5). An Admin can later turn them into a normal user by changing their role or inviting them; the user record is reused. | FR-ADM-06, decision A7 |

### 3.4 Entitlements (Paid-only features, §11.1)

| `Feature` | Free | Paid | Checked by |
|-----------|------|------|------------|
| `SSO_SCIM` | no | yes | admin |
| `STATUS_PAGE_CUSTOM_DOMAIN` (FR-COM-04c) | no | yes | statuspage |
| `STATUS_PAGE_BRANDING` (FR-COM-04c) | no | yes | statuspage |
| `EXTERNAL_MESSAGE_APPROVALS` (FR-COM-05) | no | yes | comms |
| `REPORTING_DASHBOARDS` (FR-RPT-01..03) | no | yes | reporting |
| `EXTENDED_AUDIT_RETENTION` | no (365 days) | yes | admin |
| Limit `maxStatusPages` | 1, on a Firebreak subdomain | 1 in MVP and v1 (decision A5) | statuspage |

All core incident features, Slack, Jira, MVP alert sources and unlimited Viewers are on both plans (§11.1). All connectors, including v1 ones (Teams, Datadog, docs exports, …), are on both plans too (decision A8). After a downgrade, Paid features read as off but their config is kept (S11).

### 3.5 Permission matrix (org RBAC)

`Capability` enum in `admin.api`. Per-incident restriction (FR-DEC-07) is applied on top by `incident.api.IncidentAccess`.

| Capability | Admin | Responder | Viewer | Paged, no seat (that incident only) |
|-----------|:-----:|:---------:|:------:|:-----------------------------------:|
| `VIEW_INCIDENTS` (read incidents, receive updates) | ✓ | ✓ | ✓ | ✓ |
| `SUBSCRIBE` (FR-COM-06) | ✓ | ✓ | ✓ | ✓ |
| `DECLARE_INCIDENT` | ✓ | ✓ | — | — |
| `ACT_IN_INCIDENT` (roles, paging, updates, actions, timeline, evidence) | ✓ | ✓ | — | ✓ |
| `EDIT_PIR` | ✓ | ✓ | — | — |
| `VIEW_REPORTS` (Paid) | ✓ | ✓ | ✓ | ✓ |
| `MANAGE_CATALOG` (all service fields, import) | ✓ | — | — | — |
| `EDIT_OWNED_SERVICE_LINKS` (runbook links and dependencies of services owned by one of the user's teams; `catalog` checks the team) | ✓ | ✓ | — | — |
| `CONFIGURE_ORG` (severities, types, roles, checklists, templates, cadences — FR-ADM-01) | ✓ | — | — | — |
| `MANAGE_USERS_TEAMS` | ✓ | — | — | — |
| `MANAGE_SEATS_PLAN` | ✓ | — | — | — |
| `MANAGE_API_KEYS` | ✓ | — | — | — |
| `MANAGE_INTEGRATIONS` | ✓ | — | — | — |
| `MANAGE_SSO_SCIM` (Paid) | ✓ | — | — | — |
| `VIEW_AUDIT_LOG` | ✓ | — | — | — |
| Edit own name and contact methods | ✓ | ✓ | ✓ | ✓ |

Design decisions: Viewers can see reports because leadership is a stakeholder persona needing trends (G6, §3). Admins edit the whole catalog; Responders in a service's owning team can edit only its runbook links and dependencies (decision B5). Admin grants the capability; `catalog` checks team ownership with `Directory.teamsOf`.

---

## 4. Module API (`com.firebreak.admin.api`)

All methods are tenant-scoped and throw common `NotFoundException` / `ForbiddenException`.

```java
public interface AccessPolicy {
    OrgRole roleOf(OrgId org, UserId user);
    boolean can(OrgId org, Actor actor, Capability cap);           // org-level check
    void require(OrgId org, Actor actor, Capability cap);           // throws ForbiddenException
    boolean canActInIncident(OrgId org, Actor actor, IncidentId incident);
        // true if role has ACT_IN_INCIDENT, or an OPEN PagedParticipationGrant exists.
        // Does NOT check incident restriction — incident.api.IncidentAccess combines both.
}

public interface Entitlements {
    Plan planOf(OrgId org);
    boolean has(OrgId org, Feature feature);
    void require(OrgId org, Feature feature);                       // ForbiddenException code PLAN_REQUIRED
    int maxStatusPages(OrgId org);
}

public interface Directory {
    Optional<UserSummary> user(OrgId org, UserId id);
    List<UserSummary> users(OrgId org, Collection<UserId> ids);     // batch, for 5,000-user orgs
    Optional<UserSummary> findByEmail(OrgId org, String email);
    Optional<UserSummary> findByExternalId(OrgId org, ExternalIdType type, String value); // e.g. SLACK
    Page<UserSummary> search(OrgId org, String text, PageRequest page);   // used by PIR name matching (FR-DOC-11)
    List<ContactMethod> contactMethods(OrgId org, UserId id);       // for direct paging (FR-PPL-04)
    Optional<TeamSummary> team(OrgId org, TeamId id);               // includes onCallScheduleRef
    Optional<TeamSummary> findTeamByName(OrgId org, String name);   // non-archived; catalog YAML import resolves owningTeam by name
    List<TeamSummary> teamsOf(OrgId org, UserId user);
    List<UserSummary> membersOf(OrgId org, TeamId team);
}

public interface PagedParticipation {                               // called by people
    GrantResult grantPagedParticipation(OrgId org, UserId user, IncidentId incident, Instant pagedAt);
        // idempotent; returns NOT_NEEDED if user already has a paid seat
    void endPagedParticipation(OrgId org, UserId user, IncidentId incident);
}

public interface OrgSettingsQuery {
    OrgSettings settings(OrgId org);                                 // name, timezone, working days
    RetentionPolicy retention(OrgId org);
}

public interface ApiKeyAuthenticator {                              // called by app to build RequestContext
    Optional<ApiKeyPrincipal> authenticate(String rawKey);          // ApiKeyPrincipal(orgId, apiKeyId, role)
}
```

Records: `UserSummary(id, name, email, orgRole, status, teamIds)`, `TeamSummary(id, name, memberIds, onCallScheduleRef, archived)`, `OnCallScheduleRef(provider, externalScheduleId)`, `OrgSettings`, `RetentionPolicy`, `GrantResult` (GRANTED / ALREADY_GRANTED / NOT_NEEDED). Enums: `OrgRole`, `Plan`, `Feature`, `Capability`, `ContactMethodType`, `ExternalIdType`.

**API-key actor.** Requests made with an API key run as `IntegrationActor("api-key:" + apiKeyId)`; `AccessPolicy` resolves its role from the key.

### SPIs declared by admin (`com.firebreak.admin.api.spi`)

| SPI | Implemented by | Purpose |
|-----|----------------|---------|
| `AdminNotifier` — `notifyAdmins(OrgId, AdminNotice)` | `integrations` | Email the seatless-participation digest, seat warnings, SCIM role fallbacks (common §3.4). |
| `AuditVisibilityFilter` — `boolean visible(OrgId, UserId viewer, AuditEntryRef)` | `incident` (allowed: incident depends on admin) | Hide audit entries about restricted incidents from admins who are not members (NFR-08). Default when absent: show all to Admins. |

---

## 5. Events published (`com.firebreak.admin.api.events`)

All implement `DomainEvent` (`orgId`, `occurredAt`). Every change also publishes a common `AuditEvent` with before/after.

| Event | Fields | Main consumers | Pushed to clients |
|-------|--------|----------------|:-----------------:|
| `OrganisationCreated` | orgId, name, plan | all (seed per-org defaults, e.g. default SEV1–4) | — |
| `OrganisationSettingsChanged` | orgId, changed fields | pir (working days), comms | — |
| `PlanChanged` | orgId, oldPlan, newPlan, purchasedSeats | statuspage, comms, reporting (disable Paid features) | ✓ |
| `UserCreated` | orgId, userId, name, email, orgRole, source | people, comms, pir (name cache), reporting | — |
| `UserUpdated` | orgId, userId, name?, contactMethodsChanged | people, comms, pir (name cache) | — |
| `UserDeactivated` / `UserReactivated` | orgId, userId | people, comms (stop notifications), actions, pir, integrations | ✓ (ends sessions) |
| `OrgRoleChanged` | orgId, userId, oldRole, newRole, actor | people, reporting | ✓ (refresh permissions) |
| `TeamCreated` / `TeamUpdated` | orgId, teamId, name, onCallScheduleRef | catalog, people | — |
| `TeamArchived` | orgId, teamId | catalog (flag services owned by it) | — |
| `TeamMembershipChanged` | orgId, teamId, addedUserIds, removedUserIds | people, comms | — |
| `SeatThresholdReached` | orgId, used, limit, kind (FREE_LIMIT / PURCHASED) | admin UI | ✓ (admins) |
| `SeatlessParticipationRecorded` | orgId, userId, incidentId, grantedAt | admin UI, reporting | ✓ (admins) |
| `ApiKeyCreated` / `ApiKeyRevoked` | orgId, apiKeyId, name, role | — | — |
| `SsoSettingsChanged` | orgId, protocol, enforced | — | — |
| `RetentionPolicyChanged` | orgId, incidentDataRetention, auditRetentionDays | every module holding incident data (incident, context, timeline, pir, statuspage, reporting, …) | — |

**Design decision:** `SeatlessParticipationRecorded` carries an `incidentId` but does **not** implement `IncidentEvent`. It is billing information, not incident history, so it should not appear on the incident timeline. (Recorded as an exception to common §3.3 in §13.)

---

## 6. Events consumed

| Event | From | Handling |
|-------|------|----------|
| `AuditEvent` | common — published by every module | Append to the audit store with a hash chain. Never updated. |

No other module events: admin cannot depend on other modules (common §3.2). Facts admin needs from others arrive as calls into `admin.api` (e.g. `PagedParticipation` from `people`).

---

## 7. REST API

Base `/api/v1`, JSON, errors as `ApiError` (common §3.6). "Member" = any active user or API key of the org.

| Method | Path | Role | Notes |
|--------|------|------|-------|
| POST | `/orgs` | public | Sign-up: creates org on FREE and the caller as Admin. |
| GET | `/org` | Member | Name, settings, plan. |
| PATCH | `/org` | Admin | Name, timezone, working days. |
| GET | `/org/entitlements` | Member | Plan + feature flags, so the UI can show paid badges. |
| PUT | `/org/plan` | Admin | `{plan, purchasedSeats}`. Payment flow is an open question. |
| GET / PUT | `/org/retention` | Admin | Retention policy. Audit > 365 days needs Paid. |
| GET | `/me` | Member | Own profile, role, capabilities. |
| PATCH | `/me` | Member | Own name and contact methods. |
| GET | `/users?query=&role=&teamId=&status=&cursor=` | Member | Cursor-paged; default page 50 (NFR-05). |
| POST | `/users` | Admin | Invite `{name, email, orgRole}`. Seat rules S2–S4. |
| GET | `/users/{userId}` | Member | |
| PATCH | `/users/{userId}` | Admin | Name, contact methods, external ids. |
| PUT | `/users/{userId}/role` | Admin | `{orgRole, acknowledgeSeatWarning?}`. 409 `SEAT_LIMIT_FREE`, `SEAT_WARNING_PURCHASED`, `LAST_ADMIN`. |
| POST | `/users/{userId}/deactivate` · `/reactivate` | Admin | Releases / re-takes a seat. |
| GET | `/teams` · `/teams/{teamId}` | Member | |
| POST | `/teams` | Admin | `{name, onCallScheduleRef?}` |
| PATCH | `/teams/{teamId}` | Admin | Name, on-call schedule ref. |
| PUT | `/teams/{teamId}/members` | Admin | Full member list. |
| POST | `/teams/{teamId}/archive` | Admin | |
| GET | `/seats` | Admin | `{plan, used, limit, purchased, byRole}` + seat list. |
| GET | `/seats/seatless-participation?status=NEW&cursor=` | Admin | Paged-without-seat list with user and incident ids. |
| POST | `/seats/seatless-participation/{grantId}/seen` | Admin | Mark notice seen. |
| GET | `/api-keys` | Admin | Never returns secrets. |
| POST | `/api-keys` | Admin | `{name, role, expiresAt?}` → secret returned once. |
| DELETE | `/api-keys/{apiKeyId}` | Admin | Revokes (soft). |
| GET / PUT | `/sso` | Admin, Paid | SAML/OIDC config, `enforced`, `jitProvisioning`, group→role mappings. |
| POST | `/sso/scim-token` | Admin, Paid | Creates/rotates the SCIM token; returned once. |
| GET | `/audit-events?entityType=&entityId=&actorId=&action=&from=&to=&cursor=` | Admin | Newest first; filtered by `AuditVisibilityFilter`. |

### 7.1 Auth, SSO and SCIM endpoints (sketch)

| Method | Path | Notes |
|--------|------|-------|
| POST | `/auth/login` · `/auth/logout` | Firebreak-held login (see NFR-01 below). |
| GET | `/auth/sso/{orgSlug}/start` | Redirects to the org's IdP. |
| GET | `/auth/saml/{orgId}/metadata` | SP metadata for the customer's IdP. |
| POST | `/auth/saml/{orgId}/acs` | SAML assertion consumer. |
| GET | `/auth/oidc/{orgId}/callback` | OIDC code callback. |
| GET, POST | `/scim/v2/Users` | SCIM 2.0 (RFC 7644), bearer SCIM token, Paid only. |
| GET, PUT, PATCH, DELETE | `/scim/v2/Users/{id}` | DELETE / `active=false` → deactivate (never hard delete). |
| GET, POST | `/scim/v2/Groups` | Groups map to Teams. |
| GET, PUT, PATCH, DELETE | `/scim/v2/Groups/{id}` | DELETE → archive team. |
| GET | `/scim/v2/ServiceProviderConfig`, `/ResourceTypes`, `/Schemas` | Discovery. |

---

## 8. Frontend (`frontend/apps/web/src/features/admin/`)

Replaces the current `AdminPage` placeholder with an `AdminLayout` (left nav + outlet) mounted at `/admin`.

| Route | Page / component | Owner of logic |
|-------|------------------|----------------|
| `/admin/organisation` | `OrgSettingsPage` | admin |
| `/admin/users`, `/admin/users/:id` | `UsersPage` (search, role/team/status filters, `InviteUserDialog`, `ChangeRoleDialog` with seat warning), `UserDetailPage` | admin |
| `/admin/teams`, `/admin/teams/:id` | `TeamsPage`, `TeamDetailPage` (members, on-call schedule ref picker) | admin |
| `/admin/seats` | `SeatsPage` (`SeatUsageMeter`, `SeatlessParticipationList`, `UpgradePrompt`) | admin |
| `/admin/plan` | `PlanPage` (Free vs Paid, entitlement list) | admin |
| `/admin/api-keys` | `ApiKeysPage` (`CreateKeyDialog` shows secret once) | admin |
| `/admin/sso` | `SsoPage` (SAML/OIDC form, SCIM token, group→role mappings) behind `PaidFeatureGate` | admin |
| `/admin/audit-log` | `AuditLogPage` (filters, cursor paging, before/after diff view) | admin |
| `/admin/retention` | `RetentionPage` | admin |
| `/admin/severities`, `/admin/incident-types` | hosted screen | incident |
| `/admin/roles` | hosted screen | people |
| `/admin/checklists` | hosted screen | actions |
| `/admin/templates`, `/admin/cadences` | hosted screen | comms |
| `/admin/catalog` (incl. import) | hosted screen | catalog |
| `/admin/integrations` | hosted screen | integrations |
| `/settings/profile` | `ProfilePage` (own name, contact methods) | admin |

**Design decision:** each owning feature exports an `adminRoutes` array (`{path, label, element}`) from its `index.ts`; `AdminLayout` only lists and mounts them. Admin holds no logic for those screens.

Shared exports for other features: `useAccess()` (role, `can(capability)`), `useEntitlements()`, `PaidFeatureGate`, `UpgradePrompt`, `RoleBadge`. `OrgRole`, `Plan`, `Feature`, `Capability` types go in `@firebreak/shared`. All admin pages work at phone width (NFR-09) and meet WCAG 2.1 AA (NFR-10).

---

## 9. Dependencies

| Depends on | Why |
|-----------|-----|
| `firebreak-common` | Ids, `Actor`, `DomainEvent`, `AuditEvent`, `RequestContext`, exceptions. The only allowed dependency (common §3.2). |

Inbound callers (they depend on admin): every module uses `AccessPolicy`, `Directory`, `Entitlements`; `people` uses `PagedParticipation`; `app` uses `ApiKeyAuthenticator` to build `RequestContext`; `integrations` implements `AdminNotifier`; `incident` implements `AuditVisibilityFilter`.

---

## 10. Non-functional requirements

| NFR | What it means for admin |
|-----|-------------------------|
| NFR-01 (auth independence) | Login is on Firebreak's own infrastructure, multi-region with the app, and must not rely on a cloud region, DNS or auth SaaS that customers commonly run production on. **Design decision:** Firebreak keeps a local credential login (password + TOTP) for every user, so login has no external dependency at incident time. For SSO orgs: (a) sessions outlive a customer IdP outage (length is an open question); (b) Admins keep a break-glass local login even when `enforced=true`, because the customer's IdP may be part of the outage. |
| NFR-02 | Login and access checks never call Slack or any integration. `AdminNotifier` failures are retried and never block admin actions. |
| NFR-03 | `AccessPolicy` / `Entitlements` are read on every request: in-memory cache per org, invalidated by admin's own events. Role changes reach open sessions within 2 s via push. |
| NFR-05 | 5,000 users/org: cursor paging, indexed search on name/email, batch `Directory.users(...)`. Audit store indexed by (orgId, occurredAt) and (orgId, entityType, entityId). |
| NFR-06 | TLS 1.2+; API keys, SCIM tokens and passwords stored only as salted hashes; OIDC client secrets and SAML keys in KMS; rate limits on login and key auth; OWASP checks on SAML (signature, replay, audience) and SCIM input. |
| NFR-07 | Append-only store: app DB role has INSERT/SELECT only on audit tables; per-org hash chain (`prevHash`, `hash`) for tamper evidence. **Design decision:** the chain gives SOC 2 auditors proof of immutability. Retention ≥ 365 days; longer on Paid. |
| NFR-08 | Audit entries about restricted incidents filtered via `AuditVisibilityFilter`. Data residency (later) will add `region` to Organisation. |
| NFR-11 | Admin stores the policy and publishes `RetentionPolicyChanged`. Each owning module purges its own data using `OrgSettingsQuery.retention()`. Admin purges audit entries past `auditRetentionDays`. |

---

## 11. Phasing

| Phase | Scope |
|-------|-------|
| **MVP** | Organisation + sign-up; users, teams, contact methods; on-call schedule ref on Team; RBAC Admin/Responder/Viewer and `AccessPolicy`; Free (≤ 5) and Paid plans with S1–S3, S7–S9; `Entitlements`; `PagedParticipation` grant (S5) — **Design decision:** shipped in MVP because paging and the Free limit are both MVP and §11.1 says billing never blocks a response; API keys; audit log store and query; retention policy; local login; Admin UI shell hosting other modules' config screens. |
| **v1** | Seat management (FR-ADM-06): seats page, Viewer→Responder upgrade flow, purchased-seat warnings (S4), seatless-participation notice and digest (S6), `AdminNotifier`; SSO SAML/OIDC, SCIM, group→role mappings (S10). |
| **Later** | Data residency region on Organisation (NFR-08). |

---

## 12. Acceptance criteria

1. Signing up creates a FREE org whose creator is an ACTIVE Admin holding one paid seat.
2. On FREE with 5 paid seats used, inviting a Responder or changing a Viewer to Responder returns `409 SEAT_LIMIT_FREE`, nothing changes, and the UI shows the upgrade prompt.
3. Pending invites with a paid role count towards the seat limit.
4. On PAID with `purchasedSeats = N` and N used, a role change returns `409 SEAT_WARNING_PURCHASED`; the same call with `acknowledgeSeatWarning=true` succeeds and publishes `OrgRoleChanged`.
5. A Viewer paged into incident X (people calls `grantPagedParticipation`) gets `canActInIncident(X) == true` and `canActInIncident(Y) == false`, on FREE with 5/5 seats used.
6. That grant publishes `SeatlessParticipationRecorded` once (repeat calls return `ALREADY_GRANTED`) and appears under `/seats/seatless-participation?status=NEW`.
7. `grantPagedParticipation` for a Responder returns `NOT_NEEDED` and records nothing.
8. No seat or plan rule ever turns `canActInIncident` from true to false for an open grant.
9. Deactivating or demoting the last active Admin returns `409 LAST_ADMIN`.
10. Viewer gets 403 on `DECLARE_INCIDENT`-guarded endpoints; Responder gets 403 on every Admin-only endpoint in §7.
11. `Entitlements.has(org, SSO_SCIM)` is false on FREE; `PUT /sso` and `/scim/v2/*` return 403 `PLAN_REQUIRED` on FREE.
12. An API key's secret is returned only on creation; a revoked or expired key fails authentication; requests act as `IntegrationActor("api-key:<id>")`.
13. Every `AuditEvent` published by any module appears in `/audit-events` with actor, entity, before and after; no endpoint or service method updates or deletes an entry; the hash chain verifies.
14. `auditRetentionDays` below 365 is rejected; above 365 is rejected on FREE.
15. A new org's `incidentDataRetention` is INDEFINITE.
16. `GET /users?query=` returns the first page in < 500 ms (p95) for an org with 5,000 users.
17. SCIM `DELETE /Users/{id}` deactivates the user (record kept, seat released, `UserDeactivated` published).
18. SCIM-created user whose mapped role would exceed the seat limit is created as VIEWER and admins are notified.
19. With SSO `enforced=true`, non-Admins cannot use local login; Admins still can (break-glass).
20. Admin UI shows nav entries for every hosted screen; those routes render components exported by their owning features.

---

## 13. Open questions and assumptions

| # | Item |
|---|------|
| OQ1 | **Seatless-participant notice path (proposed).** Admin cannot listen to `people` events. Proposal: `people` calls `admin.api.PagedParticipation.grantPagedParticipation(...)` when it pages a user (people → admin is allowed), and `endPagedParticipation(...)` when the incident closes or the person is removed. Admin then publishes `SeatlessParticipationRecorded`. Alternative considered: a generic event in common — rejected because only people and admin need it (common §2 "three modules" rule). People spec must honour this. |
| OQ2 | Should admins be told about every seatless *paged* user, or only those who actually acted? This spec reports every grant; "acted" would need `people`/`actions` to call admin again. |
| OQ3 | `incident.api.IncidentAccess.canEdit` is assumed to be `admin.AccessPolicy.canActInIncident(...)` AND restricted-incident membership. A paged user into a restricted incident must also be added as a member by `incident`/`people`. |
| OQ4 | Paged people who are not Firebreak users at all (e.g. only in PagerDuty): can they get a provisional user? Not covered by requirements. |
| OQ5 | `SeatlessParticipationRecorded` intentionally does not implement `IncidentEvent` (exception to common §3.3). Needs agreement in common. |
| OQ6 | Billing and payment provider: how a Paid plan is bought and how purchased-seat overage (S4) is charged is not in requirement.md. `PUT /org/plan` is a placeholder. |
| OQ7 | Downgrade Paid → Free with > 5 paid seats or Paid features configured (custom domain, SSO): what happens? Proposal: refuse until ≤ 5 seats; Paid features switch off but config is kept. |
| OQ8 | Do API keys consume seats? Assumed no (they are not people). |
| OQ9 | Is "6+" a minimum purchase on Paid, or can a Paid org buy fewer? Assumed ≥ 6 from §11.1. |
| OQ10 | Number of status pages on Paid (Free = 1). |
| OQ11 | Session length for SSO users during an IdP outage, and whether break-glass should be allowed for Responders too. |
| OQ12 | Can one person belong to several orgs? Assumed no: a User belongs to one org; email is unique per org. |
| OQ13 | MVP login method is not stated in requirement.md. Proposed local password + TOTP (NFR-01 rationale). |
| OQ14 | Right-to-erasure for deactivated users vs. immutable audit (NFR-07) and indefinite incident retention (NFR-11). |
| OQ15 | Who may edit the catalog: Admin-only here; `catalog` may want Responders to edit runbook links. |
| A1 | `RequestContext` is implemented in `app` using `admin.api` (common §9). |
| A2 | Org settings hold timezone and working days because `pir` (FR-DOC-07 "business days") and `comms` need them. |
| A3 | Teams are archived, never hard-deleted, so `catalog` service ownership references stay valid; `catalog` reacts to `TeamArchived`. |
| A4 | Every module publishes `AuditEvent` for its own changes (common §3.3); admin does not audit on their behalf. |
| A5 | No organisation deletion / tenant offboarding flow is in requirement.md, so admin publishes no `OrganisationDeleted` event; consumers must not rely on one. Data removal is driven only by the retention policy (`RetentionPolicyChanged` + `OrgSettingsQuery.retention()`, NFR-11). Add an event here if offboarding is ever specified. |
