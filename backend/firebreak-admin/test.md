# firebreak-admin — Test Plan

**Module:** `firebreak-admin` (`com.firebreak.admin`) **Source:** specs.md (module), requirement.md v0.3 **Status:** Draft **Date:** 2026-12-03

Secondary sources: `backend/firebreak-common/specs.md` (ids, `Actor`, `DomainEvent`, `AuditEvent`, `ApiError`, exception hierarchy, §3.2 dependencies, §3.3 events, §3.5 access, §3.6 REST), `docs/open-questions.md` (decision IDs A1–A8, B1–B5, D1, G4, H2, I3, K2, K3).

---

## 1. Scope and approach

### 1.1 Under test

- Domain model and invariants of spec §3.1: `Organisation`, `User`, `LocalCredential`, `OneTimeLoginLink`, `ContactMethod`, `Team`, `Seat`, `PagedParticipationGrant`, `ApiKey`, `SsoConfig`, `ScimToken`, `AuditEntry`, `PersonalDataVault`, `RetentionPolicy`.
- State machines of spec §3.2 (User, Grant, Plan) and anonymisation (decision B4).
- Seat and plan rules S1–S12 (spec §3.3), entitlements (§3.4), permission matrix (§3.5).
- Module API (§4): `AccessPolicy`, `Entitlements`, `Directory`, `PagedParticipation`, `OrgSettingsQuery`, `SubscriptionSync`, `ApiKeyAuthenticator`, and the SPIs admin declares (`AdminNotifier`, `AuthEmailSender`, `BillingProvider`, `AuditVisibilityFilter`) from the caller side.
- Events published (§5) and consumed (`AuditEvent`, §6).
- REST API (§7) and auth/SSO/SCIM endpoints (§7.1).
- Admin frontend (§8): `AdminLayout`, admin pages, shared exports (`useAccess`, `useEntitlements`, `PaidFeatureGate`, `UpgradePrompt`, `RoleBadge`).
- NFRs as they apply to admin (§10): NFR-01, 02, 03, 05, 06, 07, 08, 09, 10, 11.

### 1.2 Out of scope (boundary only)

- Other modules' behaviour. Only the contract at the boundary is tested: calls into `admin.api` from `people`, `incident`, `catalog`, `app`, `integrations`; events admin publishes; `AuditEvent`s admin consumes.
- Per-incident restriction (`incident.api.IncidentAccess`, FR-DEC-07): only that `canActInIncident` does **not** apply it.
- Real implementations of `AdminNotifier`, `AuthEmailSender`, `BillingProvider` (integrations) and `AuditVisibilityFilter` (incident): replaced by fakes; their contracts are exercised.
- Hosted config screens' own logic (severities, roles, checklists, templates, cadences, catalog, integrations): only that `AdminLayout` lists and mounts them.
- Purging of incident data by owning modules (NFR-11): only that admin stores the policy and publishes `RetentionPolicyChanged`.

### 1.3 Test levels

| Level | What | Tooling (proposed) |
|-------|------|--------------------|
| Unit | Pure rules: seat counting (S2), seat decisions (S3/S4/S9/S11), permission matrix, entitlements table, escalation-contact fallback (D1), E.164 validation, month bucketing in org time zone (S6), hash chain computation, pseudonymisation. | JUnit 5, AssertJ, fixed `java.time.Clock` |
| Integration | Services + persistence + Spring Modulith events; transactional rules, concurrency, DB permissions on audit tables, KMS refs. | Spring Boot test, Testcontainers PostgreSQL, Spring Modulith `Scenario` / `PublishedEvents` |
| API | REST endpoints through `firebreak-app` mapping: status codes, `ApiError {code, message, details[], traceId}` body, auth (session, API key, SCIM bearer). | MockMvc / RestAssured |
| Contract | Event record shapes and `@firebreak/shared` TS mirror; `admin.api` interfaces as used by callers; SPI call contracts with fakes; ArchUnit rules. | JUnit + ArchUnit, JSON schema snapshot |
| E2E/UI | Admin pages and login flows in the web app. | Playwright, axe-core |
| NFR | Latency, scale (5,000 users), security (OWASP, SAML, hashing, rate limits), immutability, availability of login. | k6/Gatling, ZAP, custom checks |

### 1.4 Test ID scheme

`TC-ADM-<AREA>-NNN`, numbered per area. Areas: `ORG` organisation & settings, `USR` users & profile, `TEAM` teams, `DIR` Directory API, `RBAC` access policy, `SEAT` seats & seat rules, `PLAN` plans, billing & entitlements, `PAGE` paged participation & provisional users, `AUTH` local login / TOTP / reset / one-time links, `KEY` API keys, `SSO` SSO / SCIM / break-glass, `AUD` audit log, `ANON` anonymisation, `RET` retention, `UI` frontend, `EVT` event contracts, `NFR` non-functional.

Phase tags in **Ref**: no tag = MVP; `[v1]` = v1 (spec §11); `[Later]` = later. Tests marked **Assumption:** assert behaviour the spec does not state; each is also listed in §7.

### 1.5 Error conventions used in expected results

- `400` = `ValidationException`, `403` = `ForbiddenException`, `404` = `NotFoundException`, `409` = `ConflictException`, body is `ApiError` with `code`, `message`, `details[]`, `traceId`. Named codes from the spec: `SEAT_LIMIT_FREE`, `SEAT_WARNING_PURCHASED`, `LAST_ADMIN`, `DOWNGRADE_SEAT_LIMIT`, `USER_NOT_DEACTIVATED`, `PLAN_REQUIRED`.
- `401` for unauthenticated requests is an **Assumption** (common has no `UnauthorizedException`; see §7 G-01).
- "Nothing changes" means: no DB change, no `DomainEvent`, no `AuditEvent`, no SPI call.

### 1.6 Test data and fixtures

| Fixture | Content |
|---------|---------|
| `ORG_F3` | FREE, timezone UTC; Admin `adm1` (TOTP enrolled), Responders `rsp1` (no TOTP), `rsp2` (TOTP) ACTIVE → 3 seats used; Viewers `vw1`, `vw2`. |
| `ORG_F5` | FREE, 1 Admin + 3 Responders ACTIVE + 1 Responder INVITED (5/5 used); Viewer `vw1`; DEACTIVATED Responder `dct1`. |
| `ORG_F6` | FREE with 6 Admin+Responder ACTIVE (state reached via subscription ended, S11). |
| `ORG_P3` | PAID, `purchasedSeats=3`, 3 used (2 Admins `adm1`,`adm2` + 1 Responder), Viewers. |
| `ORG_P10` | PAID, `purchasedSeats=10`, 4 used. |
| `ORG_P1` | PAID, `purchasedSeats=1`, 1 Admin (decision A4). |
| `ORG_SSO` | PAID, `SsoConfig` SAML, `enforced=true`, `breakGlassEnabled` toggled per test, `jitProvisioning` toggled, `groupRoleMappings` `{fb-admins→ADMIN, fb-resp→RESPONDER}`, active `ScimToken`. |
| `ORG_B` | Second tenant with its own users/teams/keys, used for cross-org isolation. |
| `ORG_TZ` | FREE, timezone `Asia/Kolkata` (UTC+05:30), for calendar-month boundary tests (S6). |
| `ORG_5K` | 5,000 users (mixed roles/status), 200 teams, 100k audit entries, for NFR-05. |
| Users | `prov1` PAGED_PROVISIONAL Viewer; `anon1` ANONYMISED; `inv1` INVITED Responder; `dct1` DEACTIVATED. |
| Teams | `T_FULL` (members m1..m5, leads m1, escalation contacts m2); `T_LEADS` (members, leads, no contacts); `T_MEMBERS` (members only); `T_ARCH` archived. |
| Keys | One active key per role; one revoked; one expired (`expiresAt` < clock). |
| Clock | Injected mutable `Clock` (common §2) for TOTP steps, 15-min link expiry, key expiry, lockout, month boundaries. |
| Fakes | `FakeBillingProvider` (records `checkoutUrl`/`requestSeatQuantity`/`requestPlanChange`/`portalUrl`, can fail), `FakeAdminNotifier`, `FakeAuthEmailSender` (captures raw link/reset tokens), `FakeAuditVisibilityFilter`, `FakeKms`, TOTP generator with known secret, SAML IdP / OIDC provider simulators. |
| Event capture | Spring Modulith `PublishedEvents`; app push relay spy for "pushed to clients" checks. |

---

## 2. Test cases

### 2.1 Organisation, sign-up and settings (ORG)

#### 2.1.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-ORG-001 | Sign-up creates FREE org with creator as ACTIVE Admin holding one paid seat | None | `POST /orgs` with org name, creator name, email, password | 201; `plan=FREE`, `purchasedSeats=null`; creator `status=ACTIVE`, `orgRole=ADMIN`, `source=MANUAL`; one open `Seat` type ADMIN; `GET /seats` `used=1` | API | AC1, §7, S1 |
| TC-ADM-ORG-002 | Sign-up publishes creation events and audit | None | `POST /orgs` | `OrganisationCreated{orgId,name,plan=FREE}` once; `UserCreated{orgRole=ADMIN,source=MANUAL}` once; `AuditEvent` CREATED for Organisation and User | Integration | §5, AC1 |
| TC-ADM-ORG-003 | `GET /org` returns name, settings and plan to any member | `ORG_F3`, Viewer session | `GET /org` | 200; `name`, `timezone`, working days MON–FRI, `plan=FREE` | API | §7 |
| TC-ADM-ORG-004 | `GET /org` works with an API key (API key is a Member) | `ORG_F3`, VIEWER API key | `GET /org` with key | 200, same body as for a user | API | §7 "Member" |
| TC-ADM-ORG-005 | Admin renames org | `ORG_F3`, Admin | `PATCH /org {name:"Acme Ops"}` | 200; name stored; `OrganisationSettingsChanged{changed fields=[name]}`; `AuditEvent` UPDATED with before/after name | API | §7, §5 |
| TC-ADM-ORG-006 | Admin changes timezone | `ORG_F3`, Admin | `PATCH /org {timezone:"Europe/Berlin"}` | 200; `OrgSettingsQuery.settings().timezone=Europe/Berlin`; `OrganisationSettingsChanged` lists timezone | API | §7, G4 |
| TC-ADM-ORG-007 | `OrgSettingsQuery.settings` always returns MON–FRI | Any org, any timezone | Call `settings(org)` | Working days = MON,TUE,WED,THU,FRI; no holidays | Unit | AC29, G4 |
| TC-ADM-ORG-008 | `GET /org/entitlements` returns plan and feature flags | `ORG_F3`, Viewer | `GET /org/entitlements` | 200; `plan=FREE`; every Paid `Feature` false; `maxStatusPages=1` | API | §7, §3.4 |
| TC-ADM-ORG-009 | `GET /org/entitlements` on PAID | `ORG_P10`, Responder | `GET /org/entitlements` | 200; `plan=PAID`; all §3.4 Paid features true; `maxStatusPages=1` | API | §3.4, A5 |

#### 2.1.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-ORG-010 | Blank org name rejected at sign-up | None | `POST /orgs` with name `"   "` | 400 `ApiError`; no org, user, seat; no events | API | §3.1 Organisation invariant |
| TC-ADM-ORG-011 | Blank org name rejected on PATCH | `ORG_F3`, Admin | `PATCH /org {name:""}` | 400; name unchanged; no `OrganisationSettingsChanged`, no `AuditEvent` | API | §3.1 |
| TC-ADM-ORG-012 | Working days cannot be changed | `ORG_F3`, Admin | `PATCH /org {workingDays:[MON..SAT]}` | **Assumption:** 400 (not silently ignored); `settings()` still MON–FRI; no event | API | AC29, G4 |
| TC-ADM-ORG-013 | Responder cannot `PATCH /org` | `ORG_F3`, Responder | `PATCH /org {name:"x"}` | 403; unchanged | API | AC10, §3.5 `CONFIGURE_ORG` |
| TC-ADM-ORG-014 | Viewer cannot `PATCH /org` | `ORG_F3`, Viewer | `PATCH /org {name:"x"}` | 403; unchanged | API | §3.5 |
| TC-ADM-ORG-015 | Invalid timezone rejected | `ORG_F3`, Admin | `PATCH /org {timezone:"Mars/Olympus"}` | **Assumption:** 400; timezone unchanged | API | §3.1 settings |
| TC-ADM-ORG-016 | `PATCH /org` cannot write plan or seats | `ORG_F3`, Admin | `PATCH /org {plan:"PAID", purchasedSeats:50}` | 400 or fields ignored; `plan=FREE`, `purchasedSeats=null`; no `PlanChanged` | API | A1, §3.1 |
| TC-ADM-ORG-017 | Unauthenticated `GET /org` | No session, no key | `GET /org` | **Assumption:** 401 `ApiError`; no org data | API | §7, G-01 |

#### 2.1.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-ORG-018 | Unicode org name round-trips | None | `POST /orgs` name `"Équipe 火 🔥"` | Stored and returned byte-identical (NFC) | API | §3.1 |
| TC-ADM-ORG-019 | Org name max length | None | Name at max length, and max+1 | **Assumption:** at max → 201; max+1 → 400 (max not specified, G-05) | API | §3.1 |
| TC-ADM-ORG-020 | PATCH with no effective change | `ORG_F3`, Admin | `PATCH /org` with current name | 200; **Assumption:** no `OrganisationSettingsChanged`, no `AuditEvent` | API | §5 |
| TC-ADM-ORG-021 | Cross-org isolation of `/org` | Users in `ORG_F3` and `ORG_B` | Each calls `GET /org` | Each sees only its own org; no field of the other tenant | API | §4 tenant-scoped |
| TC-ADM-ORG-022 | Sign-up with an email already used by a user | User `x@acme.io` exists in `ORG_B` | `POST /orgs` creator email `x@acme.io` | **Assumption:** 409 (one org per user, B3); no org created. See G-03 | API | B3 |
| TC-ADM-ORG-023 | New org has no `region` attribute | After sign-up | Inspect Organisation | No `region` field in MVP (data residency is Later) | Contract | NFR-08 [Later] |

### 2.2 Users and profile (USR)

#### 2.2.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-USR-001 | Admin invites a Responder within the Free limit | `ORG_F3` (3/5) | `POST /users {name,email,orgRole:RESPONDER}` | 201; `status=INVITED`, `source=MANUAL`; open `Seat` RESPONDER; `used=4`; `AuthEmailSender.sendInvite` once; `UserCreated`; `AuditEvent` CREATED | API | §7, S2, B1 |
| TC-ADM-USR-002 | Inviting a Viewer never uses a seat | `ORG_F5` (5/5) | `POST /users {orgRole:VIEWER}` | 201; `used` stays 5; Seat type VIEWER | API | S1, FR-ADM-04 |
| TC-ADM-USR-003 | Accepting an invite activates the user without changing seat count | `inv1` INVITED | Accept invite (set password via invite link) | `status=ACTIVE`; `used` unchanged | Integration | §3.2, S2 |
| TC-ADM-USR-004 | `GET /users` is cursor-paged with default page 50 | Org with 120 users | `GET /users`, follow cursor | Pages of 50, 50, 20; last page has no cursor; no duplicates | API | §7, NFR-05 |
| TC-ADM-USR-005 | `GET /users` filters combine | Mixed users | `GET /users?query=ali&role=RESPONDER&teamId=T&status=ACTIVE` | Only users matching all filters; `query` matches name or email | API | §7, NFR-05 |
| TC-ADM-USR-006 | `GET /users/{id}` for any member | Viewer session | `GET /users/{rsp1}` | 200; `UserSummary(id,name,email,orgRole,status,source,teamIds,primaryTeamId)` | API | §7, §4 |
| TC-ADM-USR-007 | Admin edits a user's profile fields | `ORG_F3`, Admin | `PATCH /users/{rsp1}` name, contact methods, externalIds (SLACK), `primaryTeamId` | 200; `UserUpdated{name, contactMethodsChanged=true}`; `AuditEvent` with personal fields as pseudonym tokens | API | §7, H2, I3, B4 |
| TC-ADM-USR-008 | `GET /me` returns profile, role and capabilities | Responder | `GET /me` | 200; role RESPONDER; capabilities exactly the Responder column of §3.5 | API | §7, §3.5 |
| TC-ADM-USR-009 | Every role can edit own name and contact methods | Admin, Responder, Viewer, `prov1` | `PATCH /me {name, contactMethods}` | 200 for each; `UserUpdated` | API | §3.5 last row |
| TC-ADM-USR-010 | Deactivate a user releases the seat at once | `ORG_F3`, Admin | `POST /users/{rsp1}/deactivate` | 200; `status=DEACTIVATED`; Seat `releasedAt` set; `used=2`; `UserDeactivated` (pushed, ends sessions); `AuditEvent` | API | S8, §5 |
| TC-ADM-USR-011 | Reactivate a user within the limit re-takes a seat | `rsp1` DEACTIVATED, `used=2` | `POST /users/{rsp1}/reactivate` | 200; `ACTIVE`; new open Seat RESPONDER; `used=3`; `UserReactivated` | API | §7, §3.2 |
| TC-ADM-USR-012 | `primaryTeamId` set to one of the user's teams | `rsp1` in `T_FULL` | `PATCH /users/{rsp1} {primaryTeamId:T_FULL}` | 200; `UserSummary.primaryTeamId=T_FULL` | API | H2 |
| TC-ADM-USR-013 | Phone numbers accepted in E.164 | Admin | Contact `{type:PHONE_SMS,value:"+14155550123"}` and `{type:PHONE_VOICE,value:"+919812345678"}` | 200; stored unchanged | API | AC30, I3 |
| TC-ADM-USR-014 | All four contact method types accepted | Admin | EMAIL, PHONE_SMS, PHONE_VOICE, SLACK each once | 200; `Directory.contactMethods` returns all four | API | §3.1 ContactMethod |
| TC-ADM-USR-015 | One primary per type across different types | Admin | Primary EMAIL + primary PHONE_SMS + non-primary EMAIL | 200 | Unit | §3.1 ContactMethod |
| TC-ADM-USR-016 | Provisional user converted by invite reuses the record | `prov1`, `ORG_F3` | `POST /users {email: prov1.email, orgRole:RESPONDER}` | Same `UserId`; role RESPONDER; seat rules applied (`used=4`); no duplicate user; `OrgRoleChanged` | API | S12, A7 |
| TC-ADM-USR-017 | Provisional user converted by role change | `prov1`, `ORG_F3` | `PUT /users/{prov1}/role {orgRole:RESPONDER}` | 200; same id; seat taken; `OrgRoleChanged{VIEWER→RESPONDER}` | API | S12 |

#### 2.2.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-USR-018 | Duplicate email in same org rejected | `rsp1@acme.io` exists | `POST /users {email:"rsp1@acme.io"}` | 409 `ApiError`; nothing changes; no invite email | API | §3.1 User invariant |
| TC-ADM-USR-019 | Duplicate email differing only in case | `alice@acme.io` exists | `POST /users {email:"Alice@ACME.io"}` | **Assumption:** 409 (case-insensitive uniqueness, G-04) | API | §3.1 |
| TC-ADM-USR-020 | Invalid email rejected | Admin | `email:"not-an-email"` | 400; `details[]` names `email` | API | §7 |
| TC-ADM-USR-021 | Missing required invite fields | Admin | Body without `name`, without `email`, without `orgRole` (3 cases) | 400 each; nothing changes | API | §7 |
| TC-ADM-USR-022 | Unknown role rejected | Admin | `orgRole:"OWNER"` | 400 | API | §3.1 `orgRole` enum |
| TC-ADM-USR-023 | Responder cannot invite | Responder | `POST /users` | 403; nothing changes | API | AC10, `MANAGE_USERS_TEAMS` |
| TC-ADM-USR-024 | Viewer cannot edit another user | Viewer | `PATCH /users/{rsp1}` | 403 | API | §3.5 |
| TC-ADM-USR-025 | Responder cannot change own role (privilege escalation) | Responder | `PUT /users/{self}/role {orgRole:ADMIN}` | 403; role unchanged; no `OrgRoleChanged` | API | AC10, §3.5 |
| TC-ADM-USR-026 | `PATCH /me` cannot change role, email or status | Responder | `PATCH /me {orgRole:"ADMIN", email:"x@y", status:"ACTIVE"}` | 400 or fields ignored; role/email/status unchanged; no `OrgRoleChanged` | API | §7 `PATCH /me` |
| TC-ADM-USR-027 | Contact method of type PUSH rejected | Admin or self | `{type:"PUSH",value:"..."}` | 400; contact methods unchanged | API | AC30, I3 |
| TC-ADM-USR-028 | Non-E.164 phone rejected | Admin | `"(415) 555-0123"`, `"004415550123"`, `"+0123"`, `"+1234567890123456"` (16 digits) | 400 each | API | AC30, I3 |
| TC-ADM-USR-029 | Two primaries of the same type rejected | Admin | Two EMAIL with `primary=true` | 400 | API | §3.1 ContactMethod |
| TC-ADM-USR-030 | `primaryTeamId` must be one of the user's teams | `rsp1` not in `T_LEADS` | `PATCH {primaryTeamId:T_LEADS}` | 400 | API | §3.1, H2 |
| TC-ADM-USR-031 | `primaryTeamId` of another org's team | `ORG_B` team id | `PATCH {primaryTeamId:<B team>}` | 400 or 404; no leakage of the other team | API | §4 tenant-scoped |
| TC-ADM-USR-032 | User of another org is not found | Admin of `ORG_F3` | `GET/PATCH /users/{ORG_B user}` | 404 (not 403) | API | §4, B3 |
| TC-ADM-USR-033 | Unknown user id | Admin | `PATCH /users/{random UUID}`; `POST .../deactivate` | 404 | API | §4 |
| TC-ADM-USR-034 | Reactivate an ANONYMISED user | `anon1` | `POST /users/{anon1}/reactivate` | 409; stays ANONYMISED (terminal) | API | §3.2 |
| TC-ADM-USR-035 | No hard-delete endpoint for users | Admin | `DELETE /users/{rsp1}` | 404/405; record intact | API | §3.1 "never hard-deleted" |
| TC-ADM-USR-036 | Inviting an email that belongs to a user in another org | User `x@acme.io` in `ORG_B` | `POST /users {email:"x@acme.io"}` in `ORG_F3` | **Assumption:** 409 (B3 one org per user); see G-03 | API | B3 |

#### 2.2.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-USR-037 | Unicode user name | Admin | name `"Zoë Ñúñez 李雷"` | Stored and returned intact; searchable by `query=Zoë` | API | §3.1 |
| TC-ADM-USR-038 | User name max length | Admin | At max, max+1 | **Assumption:** max accepted, max+1 → 400 (G-05) | API | §3.1 |
| TC-ADM-USR-039 | Search input is treated literally | Users incl. `o'brien`, `a_b`, `50%` | `query` = `'`, `%`, `_`, `' OR 1=1 --` | Literal match only; no SQL error; no extra rows | API | NFR-06 OWASP |
| TC-ADM-USR-040 | Tampered or foreign cursor | Admin | `cursor=garbage`; cursor from `ORG_B` | 400; never returns `ORG_B` rows | API | §7, NFR-05 |
| TC-ADM-USR-041 | Cursor stable while users are added | 120 users | Read page 1; insert 10 users; read page 2, 3 | No user skipped or duplicated among pre-existing users | Integration | NFR-05 |
| TC-ADM-USR-042 | Deactivate an already DEACTIVATED user | `dct1` | `POST /users/{dct1}/deactivate` | **Assumption:** 409 or 200 no-op; no second `UserDeactivated`, no seat change (G-10) | API | §3.2 |
| TC-ADM-USR-043 | Reactivate an ACTIVE user | `rsp1` ACTIVE | `POST .../reactivate` | **Assumption:** 409; no event, no extra Seat (G-10) | API | §3.2 |
| TC-ADM-USR-044 | Concurrent PATCH of the same user | Admin x2 | Two parallel `PATCH /users/{rsp1}` | Both well-formed results; final state equals one of the two requests; two `AuditEvent`s with consistent before/after. **Assumption:** no optimistic locking specified (G-11) | Integration | §3.1 |
| TC-ADM-USR-045 | Deactivation ends open sessions | `rsp1` logged in | Admin deactivates `rsp1`; `rsp1` calls `GET /me` | Within 2 s `rsp1` session rejected (401) | Integration | §5 pushed, NFR-03 |
| TC-ADM-USR-046 | Empty contact-method list allowed | Admin | `PATCH {contactMethods:[]}` | 200; `Directory.contactMethods` empty | API | §3.1 |
| TC-ADM-USR-047 | Email contact method different from login email | Admin | Login `a@x.io`, contact EMAIL `pager@x.io` | 200; login id unchanged | API | §3.1 |
| TC-ADM-USR-048 | Filter `status=ANONYMISED` | `anon1` | `GET /users?status=ANONYMISED` | Returns `anon1` with name `Former user #N`, no email | API | B4 [v1] |
| TC-ADM-USR-049 | Invite email with surrounding whitespace | Admin | `email:"  bob@acme.io "` | **Assumption:** trimmed and stored `bob@acme.io`; duplicate check uses trimmed value | API | §3.1 |
| TC-ADM-USR-050 | Each user belongs to exactly one org | Any user | Query user's org links | Exactly one `orgId`; no multi-org membership API | Unit | B3 |

### 2.3 Teams (TEAM)

#### 2.3.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-TEAM-001 | Create team with name only | Admin | `POST /teams {name:"Payments"}` | 201; `archived=false`, no members; `TeamCreated{teamId,name,onCallScheduleRef=null}`; `AuditEvent` | API | §7, §5 |
| TC-ADM-TEAM-002 | Create team with on-call schedule ref for each provider | Admin | `onCallScheduleRef` with PAGERDUTY, OPSGENIE, GRAFANA_ONCALL | 201 each; ref stored as pointer; no call to integrations | API | §3.1 Team, D2 |
| TC-ADM-TEAM-003 | Replace member list | `T_FULL` members m1..m5 | `PUT /teams/{T_FULL}/members [m1,m2,m3,m6]` | 200; `TeamMembershipChanged{addedUserIds=[m6], removedUserIds=[m4,m5]}` | API | §7, §5 |
| TC-ADM-TEAM-004 | Set leads and escalation contacts from members | `T_MEMBERS` | `PATCH {leadIds:[m1], escalationContactIds:[m2]}` | 200; `TeamUpdated`; `Directory.team` shows both | API | §7, D1 |
| TC-ADM-TEAM-005 | Archive a team | `T_FULL` | `POST /teams/{id}/archive` | 200; `archived=true`; `TeamArchived{orgId,teamId}`; still returned by `GET /teams/{id}` | API | §7, A3 |
| TC-ADM-TEAM-006 | Archived team's name can be reused | `T_ARCH` named "Legacy" | `POST /teams {name:"Legacy"}` | 201 | API | §3.1 "unique among non-archived" |
| TC-ADM-TEAM-007 | Members can list and read teams | Viewer | `GET /teams`, `GET /teams/{id}` | 200; includes `onCallScheduleRef`, members, leads, contacts, archived | API | §7 |
| TC-ADM-TEAM-008 | Rename team and change schedule ref | Admin | `PATCH {name:"Pay", onCallScheduleRef:{OPSGENIE,"sch-9"}}` | 200; `TeamUpdated{name, onCallScheduleRef}` | API | §7 |

#### 2.3.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-TEAM-009 | Duplicate name among non-archived teams | "Payments" exists | `POST /teams {name:"Payments"}`; also `PATCH` another team to "Payments" | 409 each; nothing changes | API | §3.1 Team |
| TC-ADM-TEAM-010 | Lead must be a member | `T_MEMBERS` | `PATCH {leadIds:[nonMember]}` | 400; unchanged | API | §3.1 Team |
| TC-ADM-TEAM-011 | Escalation contact must be a member | `T_MEMBERS` | `PATCH {escalationContactIds:[nonMember]}` | 400 | API | §3.1, D1 |
| TC-ADM-TEAM-012 | Leads on create when team has no members yet | Admin | `POST /teams {name, leadIds:[u1]}` | 400 per invariant (create payload has no `memberIds`, G-12) | API | §3.1, §7 |
| TC-ADM-TEAM-013 | Responder cannot manage teams | Responder | `POST /teams`, `PATCH`, `PUT members`, `POST archive` | 403 each | API | AC10 |
| TC-ADM-TEAM-014 | Member from another org | Admin | `PUT members [ORG_B user]` | 400/404; unchanged | API | §4 |
| TC-ADM-TEAM-015 | Unknown on-call provider | Admin | `onCallScheduleRef.provider:"VICTOROPS"` | 400 | API | §3.1 |
| TC-ADM-TEAM-016 | Blank team name | Admin | `name:" "` | **Assumption:** 400 | API | §3.1 |
| TC-ADM-TEAM-017 | No hard-delete endpoint | Admin | `DELETE /teams/{id}` | 404/405; team intact | API | A3 |
| TC-ADM-TEAM-018 | Removing a lead from members | `T_FULL` lead m1 | `PUT members` without m1 | Invariant "leads ⊆ members" holds after: either 400, or m1 removed from leads too (G-12) | API | §3.1 |

#### 2.3.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-TEAM-019 | Duplicate ids in member list | Admin | `PUT members [m1,m1,m2]` | Membership {m1,m2}; added list has no duplicates | API | §7 |
| TC-ADM-TEAM-020 | Empty member list | `T_MEMBERS`, no leads/contacts | `PUT members []` | 200; `removedUserIds` = all previous | API | §7 |
| TC-ADM-TEAM-021 | Same member list again | `T_FULL` | `PUT` identical list | **Assumption:** no `TeamMembershipChanged` | API | §5 |
| TC-ADM-TEAM-022 | Name differing only in case | "Payments" exists | `POST {name:"payments"}` | **Assumption:** 409 (G-04) | API | §3.1 |
| TC-ADM-TEAM-023 | Removing a user from their primary team | `rsp1.primaryTeamId=T_FULL` | `PUT T_FULL members` without `rsp1` | Invariant holds: `primaryTeamId` cleared or request rejected (G-13) | Integration | §3.1, H2 |
| TC-ADM-TEAM-024 | Archive an already archived team | `T_ARCH` | `POST archive` | **Assumption:** 200 no-op, no second `TeamArchived` | API | §7 |
| TC-ADM-TEAM-025 | Concurrent create with same name | Admin x2 | Parallel `POST /teams {name:"X"}` | Exactly one 201, one 409 | Integration | §3.1 |
| TC-ADM-TEAM-026 | Deactivated member stays in team | m3 deactivated | `GET /teams/{id}` | m3 still in `memberIds`; excluded from `escalationContacts` | Integration | D1, §4 |
| TC-ADM-TEAM-027 | Unicode team name and 5,000 members | `ORG_5K` | Create team "Équipe 🔥", `PUT` 5,000 member ids | 200; all stored; `TeamMembershipChanged` lists all added | Integration | NFR-05 |
| TC-ADM-TEAM-028 | `PATCH` an archived team | `T_ARCH` | `PATCH {name:"New"}` | **Assumption:** 409 (archived teams read-only, G-14) | API | §3.1 |

### 2.4 Directory API (DIR)

#### 2.4.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-DIR-001 | `user()` returns summary | `rsp1` | `user(org, rsp1)` | `UserSummary` with all record fields | Unit | §4 |
| TC-ADM-DIR-002 | `users()` batch | 50 ids | `users(org, ids)` | 50 summaries; one DB round-trip | Integration | §4, NFR-05 |
| TC-ADM-DIR-003 | `findByEmail` | `rsp1` | `findByEmail(org, rsp1.email)` | `rsp1` | Unit | §4 |
| TC-ADM-DIR-004 | `findByExternalId` SLACK | `rsp1` externalIds SLACK `U123` | `findByExternalId(org, SLACK, "U123")` | `rsp1` | Unit | §4 |
| TC-ADM-DIR-005 | `search` for PIR name matching | Users "Ana Lima", "Anil" | `search(org,"Ana",page)` | Paged result containing "Ana Lima" | Integration | §4, FR-DOC-11 |
| TC-ADM-DIR-006 | `contactMethods` | `rsp1` with phone | `contactMethods(org, rsp1)` | All methods with type, value, primary | Unit | §4, FR-PPL-04 |
| TC-ADM-DIR-007 | `team` includes on-call ref | `T_FULL` with ref | `team(org, T_FULL)` | `TeamSummary` with `onCallScheduleRef(provider, externalScheduleId)` | Unit | §4 |
| TC-ADM-DIR-008 | `findTeamByName` | "Payments" non-archived | `findTeamByName(org,"Payments")` | Team returned | Unit | §4 |
| TC-ADM-DIR-009 | `teamsOf` and `membersOf` | `rsp1` in 2 teams | Call both | Correct teams / members | Unit | §4, B5 |
| TC-ADM-DIR-010 | Escalation contacts used when set | `T_FULL` (contact m2, lead m1) | `escalationContacts(org,T_FULL)` | [m2] | Unit | AC28, D1 |
| TC-ADM-DIR-011 | Falls back to leads | `T_LEADS` | `escalationContacts` | Leads | Unit | AC28, D1 |
| TC-ADM-DIR-012 | Falls back to all ACTIVE members | `T_MEMBERS` | `escalationContacts` | All ACTIVE members | Unit | AC28, D1 |

#### 2.4.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-DIR-013 | Other org's user is invisible | `ORG_B` user | `user(ORG_F3, bUser)`, `findByEmail(ORG_F3, bEmail)` | `Optional.empty()` | Unit | §4 tenant-scoped |
| TC-ADM-DIR-014 | `findTeamByName` ignores archived | `T_ARCH` "Legacy" only | `findTeamByName(org,"Legacy")` | empty | Unit | §4 |
| TC-ADM-DIR-015 | Batch skips foreign ids | Mixed own + `ORG_B` ids | `users(ORG_F3, ids)` | Only own-org users | Integration | §4 |
| TC-ADM-DIR-016 | Unknown team for `membersOf` / `escalationContacts` | Random TeamId | Call | `NotFoundException` (§4 "throw common NotFoundException") | Unit | §4 |

#### 2.4.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-DIR-017 | Escalation contacts exclude non-ACTIVE users | `T_MEMBERS` with INVITED, DEACTIVATED, ANONYMISED members | `escalationContacts` | Only ACTIVE members | Unit | §4, D1 |
| TC-ADM-DIR-018 | All escalation contacts deactivated | `T_FULL`, m2 deactivated | `escalationContacts` | **Assumption:** falls back to leads (G-15) | Unit | D1 |
| TC-ADM-DIR-019 | Team with no members | Empty team | `escalationContacts` | Empty list, no exception | Unit | D1 |
| TC-ADM-DIR-020 | Empty id collection | — | `users(org, [])` | Empty list; no DB query | Unit | §4 |
| TC-ADM-DIR-021 | Batch of 5,000 ids | `ORG_5K` | `users(org, all ids)` | 5,000 results; bounded queries (no N+1) | Integration | NFR-05 |
| TC-ADM-DIR-022 | `findByEmail` with different case | `alice@acme.io` | `findByEmail(org,"ALICE@acme.io")` | **Assumption:** found (G-04) | Unit | §4 |
| TC-ADM-DIR-023 | Lookups after anonymisation | `anon1` (was `old@acme.io`, SLACK `U9`) | `findByEmail(old)`, `findByExternalId(SLACK,U9)` | Both empty; `user(anon1)` returns "Former user #N" | Integration | B4 [v1] |
| TC-ADM-DIR-024 | Search excludes anonymised users from name matching | `anon1` | `search(org,"Former user")` | **Assumption:** not returned for PIR name matching (G-16) | Integration | FR-DOC-11, B4 |

### 2.5 Access policy and permission matrix (RBAC)

#### 2.5.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-RBAC-001 | Admin has every `Capability` | Admin | `can(org, admin, cap)` for every enum value | true for all 16 capabilities of §3.5 | Unit | §3.5, FR-ADM-04 |
| TC-ADM-RBAC-002 | Responder capability set | Responder | `can` for every capability | true only for `VIEW_INCIDENTS`, `SUBSCRIBE`, `DECLARE_INCIDENT`, `ACT_IN_INCIDENT`, `EDIT_PIR`, `VIEW_REPORTS`, `EDIT_OWNED_SERVICE_LINKS` | Unit | §3.5 |
| TC-ADM-RBAC-003 | Viewer capability set | Viewer | `can` for every capability | true only for `VIEW_INCIDENTS`, `SUBSCRIBE`, `VIEW_REPORTS` | Unit | §3.5, G6 |
| TC-ADM-RBAC-004 | `roleOf` returns the org role | Each role | `roleOf(org,user)` | ADMIN / RESPONDER / VIEWER | Unit | §4 |
| TC-ADM-RBAC-005 | `require` passes silently when allowed | Responder | `require(org, rsp, DECLARE_INCIDENT)` | No exception | Unit | §4 |
| TC-ADM-RBAC-006 | `canActInIncident` true for Admin and Responder on any incident | Admin, Responder | `canActInIncident(org, actor, X)` | true, no grant needed | Unit | §4 |
| TC-ADM-RBAC-007 | Catalog capabilities split (B5) | Responder in owning team, Admin | `can(EDIT_OWNED_SERVICE_LINKS)`, `can(MANAGE_CATALOG)`; `teamsOf(rsp)` returns owning team | Responder: true / false; Admin: true / true; team data available to `catalog` | Unit | AC27, B5 |
| TC-ADM-RBAC-008 | API-key actor resolves role from key | RESPONDER key | `can(org, IntegrationActor("api-key:"+id), DECLARE_INCIDENT)` and `MANAGE_USERS_TEAMS` | true / false | Unit | AC12, §4 API-key actor |
| TC-ADM-RBAC-009 | `VIEW_REPORTS` independent of plan entitlement | FREE org, Viewer | `can(VIEW_REPORTS)`; `has(REPORTING_DASHBOARDS)` | true; false (reporting enforces both) | Unit | §3.4, §3.5 |
| TC-ADM-RBAC-010 | `canActInIncident` ignores incident restriction | Responder not member of restricted incident R | `canActInIncident(org, rsp, R)` | true (restriction applied by `IncidentAccess`) | Unit | §4, OQ3 |
| TC-ADM-RBAC-011 | `GET /me` for a seatless paged user | `vw1` with OPEN grant for X | `GET /me` | Role VIEWER; capabilities = Viewer column; act allowed on X only | API | §3.5 last column |

#### 2.5.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-RBAC-012 | Viewer denied `DECLARE_INCIDENT` | Viewer | `require(org, vw, DECLARE_INCIDENT)`; guarded endpoint stub | `ForbiddenException` → 403 `ApiError` | Unit/API | AC10 |
| TC-ADM-RBAC-013 | Viewer cannot act without a grant | Viewer, no grant | `canActInIncident(org, vw, X)` | false | Unit | §4, S5 |
| TC-ADM-RBAC-014 | Viewer lacks `EDIT_PIR` and `EDIT_OWNED_SERVICE_LINKS` | Viewer in owning team | `can` | false, false | Unit | AC27, §3.5 |
| TC-ADM-RBAC-015 | Responder gets 403 on every Admin-only endpoint | Responder session | Each of: `PATCH /org`, `POST /org/billing/checkout`, `GET /org/billing/portal`, `PUT /org/plan`, `GET`/`PUT /org/retention`, `POST /users`, `PATCH /users/{id}`, `PUT /users/{id}/role`, deactivate, reactivate, anonymise, `POST /teams`, `PATCH /teams/{id}`, `PUT /teams/{id}/members`, archive, `GET /seats`, seatless list, seen, `GET`/`POST /api-keys`, `DELETE /api-keys/{id}`, `GET`/`PUT /sso`, `POST /sso/scim-token`, `GET /audit-events` | 403 for each; no state change; no event | API | AC10, §7 |
| TC-ADM-RBAC-016 | Viewer gets 403 on every Admin-only endpoint | Viewer session | Same list as RBAC-015 | 403 for each | API | §3.5, §7 |
| TC-ADM-RBAC-017 | Responder lacks admin-only capabilities | Responder | `can` for `CONFIGURE_ORG`, `MANAGE_INTEGRATIONS`, `MANAGE_SEATS_PLAN`, `MANAGE_API_KEYS`, `MANAGE_SSO_SCIM`, `VIEW_AUDIT_LOG`, `MANAGE_CATALOG`, `MANAGE_USERS_TEAMS` | false for each | Unit | §3.5, FR-ADM-01 |
| TC-ADM-RBAC-018 | Actor of another org | `ORG_B` user | `can(ORG_F3, bUser, VIEW_INCIDENTS)`; `roleOf(ORG_F3, bUser)` | false; `NotFoundException` | Unit | §4, B3 |
| TC-ADM-RBAC-019 | Deactivated user has no capabilities | `dct1` | `can(org, dct1, VIEW_INCIDENTS)`; request with old session | false; 401 | Integration | §3.2 |
| TC-ADM-RBAC-020 | VIEWER API key denied declare | VIEWER key | `can(..., DECLARE_INCIDENT)` | false → 403 on guarded endpoint | Unit | §4, AC12 |

#### 2.5.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-RBAC-021 | Cache invalidated by own events | Cached `AccessPolicy` for `rsp1` | Demote `rsp1` to VIEWER; immediately `can(DECLARE_INCIDENT)` | false on next call on every node | Integration | NFR-03 |
| TC-ADM-RBAC-022 | Role change reaches open session within 2 s | `rsp1` open web session | Admin demotes `rsp1` | `OrgRoleChanged` pushed; permissions refreshed ≤ 2 s; next guarded call 403 | E2E | NFR-03, §5 |
| TC-ADM-RBAC-023 | Promoted Admin without TOTP must enrol | `rsp1` (no TOTP) promoted to ADMIN | `rsp1` next request / login | Session usable only for TOTP enrolment until enrolled | Integration | B1, §3.1 LocalCredential |
| TC-ADM-RBAC-024 | ADMIN-role API key on Admin endpoints | ADMIN key | `POST /users`, `POST /api-keys` with key | **Assumption:** allowed per role; audit actor `IntegrationActor("api-key:<id>")` (G-17) | API | §4, AC12 |
| TC-ADM-RBAC-025 | Paged seatless column of matrix | `vw1` with grant for X | `DECLARE_INCIDENT`, `EDIT_PIR`, `VIEW_REPORTS`; act on X and Y | false, false, true; act on X only | Unit | §3.5 |
| TC-ADM-RBAC-026 | `Capability` enum matches matrix and TS mirror | — | Compare Java enum, §3.5 and `@firebreak/shared` | Same 16 values, same names | Contract | §3.5, §8 |
| TC-ADM-RBAC-027 | `SystemActor` capability resolution | `SystemActor("scheduler")` | `can(org, sys, X)` | **Assumption:** unspecified (G-18); test pins chosen behaviour | Unit | §4 |

### 2.6 Seats and seat rules (SEAT)

#### 2.6.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-SEAT-001 | Seats used = ACTIVE + INVITED Admin/Responder | 2 ACTIVE Admin, 1 ACTIVE + 1 INVITED Responder, 3 Viewers, 1 DEACTIVATED Responder | `GET /seats` | `used=4`; `byRole` correct; Viewers and deactivated not in `used` | API | AC3, S2 |
| TC-ADM-SEAT-002 | Free: invite reaching exactly 5 succeeds | 4/5 Free | `POST /users {RESPONDER}` | 201; `used=5` | API | S3, D9 |
| TC-ADM-SEAT-003 | Free: Viewer → Responder within limit | `ORG_F3` | `PUT /users/{vw1}/role {RESPONDER}` | 200; `OrgRoleChanged{VIEWER→RESPONDER, actor}` pushed; Seat type RESPONDER | API | FR-ADM-06, §5 |
| TC-ADM-SEAT-004 | Demotion releases a seat at once | `ORG_F5` | `PUT /users/{rsp}/role {VIEWER}` | 200; old Seat `releasedAt` set; `used=4` immediately | API | S8 |
| TC-ADM-SEAT-005 | Paid within purchased: no warning | `ORG_P10` (4/10) | Viewer → Responder | 200; no `SEAT_WARNING_PURCHASED`; no `requestSeatQuantity` | API | S4 |
| TC-ADM-SEAT-006 | Paid at N: acknowledged role change | `ORG_P3` (3/3) | `PUT role {RESPONDER, acknowledgeSeatWarning:true}` | 200; `OrgRoleChanged`; `requestSeatQuantity(org, 4)` once; `purchasedSeats` still 3 | API | AC4, S4, A1 |
| TC-ADM-SEAT-007 | Paid at N: acknowledged invite | `ORG_P3` | `POST /users {RESPONDER, acknowledgeSeatWarning:true}` | 201; `requestSeatQuantity(4)`; `purchasedSeats=3` | API | S4 |
| TC-ADM-SEAT-008 | Paid at N: acknowledged reactivate | `ORG_P3` + DEACTIVATED Responder | `POST .../reactivate` with ack | 200; `requestSeatQuantity(4)` | API | S4 |
| TC-ADM-SEAT-009 | Provider confirms higher quantity | After SEAT-006 | `applySubscription(org, PAID, 4, ref, t)` | `purchasedSeats=4`; `PlanChanged{PAID,PAID,4}` | Integration | AC4, A1 |
| TC-ADM-SEAT-010 | `GET /seats` shape | `ORG_F3`; `ORG_P10` | `GET /seats` | `{plan, used, limit, purchased, byRole}` + seat list; FREE `limit=5`, `purchased=null`; PAID `purchased=10` | API | §7, FR-ADM-06 [v1] |
| TC-ADM-SEAT-011 | Seat history kept | `rsp1` | Deactivate, reactivate, demote | Three Seat rows; only latest open | Integration | §3.1 Seat |
| TC-ADM-SEAT-012 | Admin demotes self when another ACTIVE Admin exists | `ORG_P3` | adm1 demotes self to RESPONDER | 200; `OrgRoleChanged` | API | S9 |
| TC-ADM-SEAT-013 | Seat invariants (property) | Random invites, role changes, deactivations, reactivations | Check after each step | `Seat.type == orgRole`; exactly one open seat per non-deactivated user | Unit | §3.1 Seat |
| TC-ADM-SEAT-014 | `SeatThresholdReached` on Free limit | 4/5 Free | Invite Responder (→ 5/5) | `SeatThresholdReached{used:5, limit:5, kind:FREE_LIMIT}` pushed to admins. **Assumption:** fires on reaching limit (G-19) | Integration | §5 |
| TC-ADM-SEAT-015 | `SeatThresholdReached` on purchased limit | `ORG_P10` with 9 used | Invite Responder | `SeatThresholdReached{kind:PURCHASED, used:10, limit:10}` (same Assumption) | Integration | §5, S4 |
| TC-ADM-SEAT-016 | Admin ↔ Responder swap never hits seat errors | `ORG_F5` (5/5) | Responder → ADMIN | 200; `used` = 5 | API | S1, S3 |

#### 2.6.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-SEAT-017 | Free 5/5: invite Responder blocked | `ORG_F5` | `POST /users {RESPONDER}` | 409 `SEAT_LIMIT_FREE`; no user, no invite email, no `UserCreated`, no `AuditEvent` | API | AC2, S3 |
| TC-ADM-SEAT-018 | Free 5/5: invite Admin blocked | `ORG_F5` | `POST /users {ADMIN}` | 409 `SEAT_LIMIT_FREE` | API | S3 |
| TC-ADM-SEAT-019 | Free 5/5: Viewer → Responder blocked | `ORG_F5` | `PUT /users/{vw1}/role {RESPONDER}` | 409 `SEAT_LIMIT_FREE`; role VIEWER; no `OrgRoleChanged` | API | AC2 |
| TC-ADM-SEAT-020 | Free 5/5: reactivate blocked | `ORG_F5`, `dct1` | `POST /users/{dct1}/reactivate` | 409 `SEAT_LIMIT_FREE`; stays DEACTIVATED | API | S3 |
| TC-ADM-SEAT-021 | Pending invite counts toward the limit | 4 ACTIVE + 1 INVITED | Invite Responder | 409 `SEAT_LIMIT_FREE` | API | AC3, S2 |
| TC-ADM-SEAT-022 | Ack does not bypass Free limit | `ORG_F5` | `PUT role {RESPONDER, acknowledgeSeatWarning:true}` | 409 `SEAT_LIMIT_FREE`; no billing call | API | S3 |
| TC-ADM-SEAT-023 | Paid at N without ack | `ORG_P3` | `PUT role {RESPONDER}` | 409 `SEAT_WARNING_PURCHASED`; nothing changes; no `requestSeatQuantity` | API | AC4, S4 |
| TC-ADM-SEAT-024 | Paid at N with `acknowledgeSeatWarning:false` | `ORG_P3` | Explicit false | 409 `SEAT_WARNING_PURCHASED` | API | S4 |
| TC-ADM-SEAT-025 | Deactivate last ACTIVE Admin | `ORG_F3` | `POST /users/{adm1}/deactivate` | 409 `LAST_ADMIN`; nothing changes | API | AC9, S9 |
| TC-ADM-SEAT-026 | Demote last ACTIVE Admin | `ORG_F3` | `PUT /users/{adm1}/role` RESPONDER and VIEWER | 409 `LAST_ADMIN` each | API | AC9, S9 |
| TC-ADM-SEAT-027 | INVITED Admin is not an ACTIVE Admin | `adm1` ACTIVE, `adm2` INVITED | Demote `adm1` | 409 `LAST_ADMIN` | API | S9 |
| TC-ADM-SEAT-028 | Unknown role | Admin | `PUT role {orgRole:"SUPER"}` | 400 | API | §7 |
| TC-ADM-SEAT-029 | Role change on DEACTIVATED user | `dct1` | `PUT role {ADMIN}` | **Assumption:** 409; unchanged (G-10) | API | §3.2 |

#### 2.6.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-SEAT-030 | Free org above limit after subscription end | `ORG_F6` | Viewer → Responder; then Responder → Viewer | 409 `SEAT_LIMIT_FREE`; then 200 (`used=5`) | API | S11, S3 |
| TC-ADM-SEAT-031 | Free above limit: Responder → Admin | `ORG_F6` | `PUT role {ADMIN}` | **Assumption:** 200, count unchanged (G-20) | API | S3 |
| TC-ADM-SEAT-032 | Concurrent invites at 4/5 | 4/5 Free | Two parallel invites | One 201, one 409 `SEAT_LIMIT_FREE`; `used=5` | Integration | S3 invariant |
| TC-ADM-SEAT-033 | Concurrent demotion of last two Admins | `adm1`, `adm2` | Parallel demotions of each other | One succeeds, one 409 `LAST_ADMIN`; ≥ 1 ACTIVE Admin | Integration | S9 invariant |
| TC-ADM-SEAT-034 | Concurrent ack'd over-quantity changes | `ORG_P3` | Two parallel ack'd role changes | Both applied; final requested quantity 5. **Assumption** (G-21) | Integration | S4 |
| TC-ADM-SEAT-035 | Role change to same role | Responder | `PUT role {RESPONDER}` | **Assumption:** 200 no-op; no event | API | §5 |
| TC-ADM-SEAT-036 | Seat rules never revoke in-incident access | `ORG_F6` | Hit limit repeatedly; downgrade | Existing Responders keep `ACT_IN_INCIDENT`; no auto-demotion | Integration | S7, §11.1 |
| TC-ADM-SEAT-037 | Billing failure on seat increase | `ORG_P3`, provider fails | Ack'd role change | 200 applied; `requestSeatQuantity` retried; `purchasedSeats` unchanged | Integration | NFR-02, A1 |
| TC-ADM-SEAT-038 | Deactivating INVITED user releases pending seat | `inv1` | `POST .../deactivate` | `used` −1. **Assumption:** INVITED → DEACTIVATED allowed (G-10) | API | S8 |
| TC-ADM-SEAT-039 | Provisional upgrade obeys Free limit | `ORG_F5`, `prov1` | `PUT role {RESPONDER}` | 409 `SEAT_LIMIT_FREE` | API | S12, S3 |
| TC-ADM-SEAT-040 | API keys never count | `ORG_F5` | Create ADMIN and RESPONDER keys | 201; `used` = 5 | API | AC24, A3 |

### 2.7 Plans, billing and entitlements (PLAN)

#### 2.7.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-PLAN-001 | Checkout returns provider URL; plan unchanged | `ORG_F3` | `POST /org/billing/checkout {plan:PAID, seats:6}` | 200 URL from `checkoutUrl(org,PAID,6)`; `plan=FREE`; no `PlanChanged` | API | §7, A1 |
| TC-ADM-PLAN-002 | Checkout with 1 seat | `ORG_F3` | `{plan:PAID, seats:1}` | 200 | API | AC23, A4 |
| TC-ADM-PLAN-003 | Billing portal URL | `ORG_P10` | `GET /org/billing/portal` | 200 with `portalUrl(org)` | API | §7 |
| TC-ADM-PLAN-004 | Subscription confirmation upgrades | `ORG_F3` | `applySubscription(org, PAID, 10, "sub_1", t)` | `plan=PAID`, `purchasedSeats=10`, ref stored; `PlanChanged{FREE,PAID,10}` pushed; `AuditEvent` | Integration | §4, A1 |
| TC-ADM-PLAN-005 | `applySubscription` idempotent | After PLAN-004 | Same call again | No change; no second `PlanChanged` | Integration | §4 |
| TC-ADM-PLAN-006 | Seat count change only | `ORG_P10` | `applySubscription(PAID, 12)` | `purchasedSeats=12`; `PlanChanged{PAID,PAID,12}` | Integration | §4 |
| TC-ADM-PLAN-007 | Downgrade with 5 seats used | PAID, 5 used | `PUT /org/plan {plan:FREE}` | Accepted; `requestPlanChange(org,FREE)` once; still PAID until sync | API | AC22, S11 |
| TC-ADM-PLAN-008 | Downgrade confirmed keeps Paid config | After PLAN-007 with `SsoConfig` | `applySubscription(FREE, null)` | `plan=FREE`, `purchasedSeats=null`; `has(SSO_SCIM)=false`; `SsoConfig` unchanged | Integration | AC22, A2 |
| TC-ADM-PLAN-009 | Re-upgrade turns features back on | After PLAN-008 | `applySubscription(PAID, 6)` | `has(SSO_SCIM)=true`; stored SSO usable without re-entry | Integration | AC22, A2 |
| TC-ADM-PLAN-010 | Entitlement table | FREE, PAID | `has()` for `SSO_SCIM`, `STATUS_PAGE_CUSTOM_DOMAIN`, `STATUS_PAGE_BRANDING`, `EXTERNAL_MESSAGE_APPROVALS`, `REPORTING_DASHBOARDS`, `EXTENDED_AUDIT_RETENTION` | All false on FREE; all true on PAID | Unit | §3.4, §11.1 |
| TC-ADM-PLAN-011 | `maxStatusPages` = 1 on both plans | FREE, PAID | `maxStatusPages(org)` | 1, 1 | Unit | AC23, A5 |
| TC-ADM-PLAN-012 | `planOf` | FREE, PAID | `planOf(org)` | FREE, PAID | Unit | §4 |
| TC-ADM-PLAN-013 | Paid org with 1 purchased seat | `ORG_P1` | `GET /seats` | `purchased=1`, `plan=PAID` | Integration | AC23, A4 |
| TC-ADM-PLAN-014 | Subscription ended with 6 used | PAID, 6 used | `applySubscription(FREE, null)` | `plan=FREE`; nobody demoted; next paid-seat action 409 `SEAT_LIMIT_FREE` until ≤ 5 | Integration | S11, S7 |
| TC-ADM-PLAN-015 | `require` passes on PAID | `ORG_P10` | `require(org, SSO_SCIM)` | No exception | Unit | §4 |
| TC-ADM-PLAN-016 | Core features not gated | — | Inspect `Feature` enum | Only the 6 Paid features exist; no flags for core features, connectors, Viewers | Contract | §3.4, A8 |

#### 2.7.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-PLAN-017 | Downgrade with 6 used | PAID, 6 used | `PUT /org/plan {plan:FREE}` | 409 `DOWNGRADE_SEAT_LIMIT`; no `requestPlanChange`; nothing changes | API | AC22, S11 |
| TC-ADM-PLAN-018 | Pending invite counts in downgrade | 5 ACTIVE + 1 INVITED | `PUT /org/plan {plan:FREE}` | **Assumption:** 409 `DOWNGRADE_SEAT_LIMIT` (S2 definition) | API | S2, S11 |
| TC-ADM-PLAN-019 | `require` on FREE | `ORG_F3` | `require(org, SSO_SCIM)` | `ForbiddenException` `PLAN_REQUIRED` → 403 | Unit | AC11 |
| TC-ADM-PLAN-020 | Checkout with 0, negative, missing seats | Admin | `seats:0`, `-1`, absent | 400; no provider call | API | A4 |
| TC-ADM-PLAN-021 | Checkout for plan FREE | Admin | `{plan:FREE, seats:1}` | 400 | API | §7 |
| TC-ADM-PLAN-022 | `PUT /org/plan` to PAID | Admin | `{plan:PAID}` | **Assumption:** 400 (Paid only via checkout) | API | §7, A1 |
| TC-ADM-PLAN-023 | `SubscriptionSync` PAID with null/0 seats | — | `(PAID,null)`, `(PAID,0)` | `ValidationException`; no change; no event | Integration | §3.1 |
| TC-ADM-PLAN-024 | Only `SubscriptionSync` writes plan/seats | — | Scan REST routes and `admin.api` | No other write path; no webhook endpoint in admin | Contract | A1, §7 |
| TC-ADM-PLAN-025 | Downgrade when already FREE | `ORG_F3` | `PUT /org/plan {plan:FREE}` | **Assumption:** 409 or no-op; no `requestPlanChange` (G-22) | API | §7 |

#### 2.7.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-PLAN-026 | Provider down during checkout | Provider throws | Checkout | **Assumption:** 503 `ApiError`; plan unchanged | API | NFR-02 |
| TC-ADM-PLAN-027 | Billing outage never changes plan/seats | PAID, provider down 24 h | No sync calls | Plan, seats, entitlements unchanged | Integration | NFR-02 |
| TC-ADM-PLAN-028 | Out-of-order subscription updates | PAID 10 | Apply `(PAID,12,t2)` then `(PAID,11,t1)`, t1<t2 | **Assumption:** older ignored; seats 12 (G-23) | Integration | §4 |
| TC-ADM-PLAN-029 | Entitlement cache invalidated on `PlanChanged` | Cached FREE | Upgrade sync; immediately `has(SSO_SCIM)` | true on every node | Integration | NFR-03 |
| TC-ADM-PLAN-030 | Provider reduces purchased below used | PAID 10, 8 used | `applySubscription(PAID,5)` | Stored 5; nobody demoted; next paid-seat action 409 `SEAT_WARNING_PURCHASED` (G-24) | Integration | S4, S7 |
| TC-ADM-PLAN-031 | Downgrade with extended audit retention | PAID, audit 730 | Downgrade confirmed | **Assumption:** effective audit retention 365 while FREE, stored value kept (G-25) | Integration | §3.4, S11 |
| TC-ADM-PLAN-032 | `PlanChanged` pushed to clients | Web session | Plan change sync | `useEntitlements()` updates without reload | E2E | §5 |

### 2.8 Paged participation and provisional users (PAGE)

#### 2.8.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-PAGE-001 | Viewer paged on FREE 5/5 acts only in that incident | `ORG_F5`, `vw1` | `grantPagedParticipation(org, vw1, X, t)` | `GRANTED`; `canActInIncident(X)=true`; `(Y)=false` | Integration | AC5, S5, FR-ADM-06 |
| TC-ADM-PAGE-002 | Grant publishes event once | As PAGE-001 | Inspect events | One `SeatlessParticipationRecorded{orgId,userId,incidentId:X,grantedAt,adminNotified:true}` pushed to admins | Integration | AC6, S6 |
| TC-ADM-PAGE-003 | Repeat grant idempotent | After PAGE-001 | Same call | `ALREADY_GRANTED`; no new row; no event | Integration | AC6 |
| TC-ADM-PAGE-004 | Grant listed as NEW | After PAGE-001 | `GET /seats/seatless-participation?status=NEW` | Item with `grantId`, `userId`, `incidentId` | API | AC6 [v1] |
| TC-ADM-PAGE-005 | Second incident same month: listed, not notified | After PAGE-001 | Grant for Z same month | `GRANTED`; listed; `adminNotified=false`; no `AdminNotifier` call; not pushed | Integration | AC6, A6 |
| TC-ADM-PAGE-006 | Next calendar month notifies again | After PAGE-005 | Advance clock a month; grant W | `adminNotified=true`; notifier called | Integration | S6 [v1] |
| TC-ADM-PAGE-007 | Responder: NOT_NEEDED | `rsp1` | Grant | `NOT_NEEDED`; no row; no event; not listed | Integration | AC7 |
| TC-ADM-PAGE-008 | Admin: NOT_NEEDED | `adm1` | Grant | `NOT_NEEDED` | Integration | AC7 |
| TC-ADM-PAGE-009 | End participation | OPEN grant | `endPagedParticipation(org, vw1, X)` | ENDED, `endedAt` set; `canActInIncident(X)=false` | Integration | §3.2 |
| TC-ADM-PAGE-010 | Mark notice seen | NEW grant | `POST .../{grantId}/seen` | 200; `SEEN`; absent from `status=NEW` | API | §7 [v1] |
| TC-ADM-PAGE-011 | Digest + push once per person per month | 2 users, 3 incidents | Run month | Each user notified once; push only for `adminNotified=true` | Integration | S6, A6 [v1] |
| TC-ADM-PAGE-012 | Provision unknown email | `ORG_F3` | `provisionPagedUser(org,"new@x.io","New Person",X)` | One ACTIVE VIEWER PAGED_PROVISIONAL, no password; `sendLoginLink(...,X)` once; `UserCreated{source:PAGED_PROVISIONAL}` | Integration | AC25, S12, A7 |
| TC-ADM-PAGE-013 | Provision same email again | After PAGE-012 | Same call | Same `UserId`; no new user or `UserCreated` | Integration | AC25 |
| TC-ADM-PAGE-014 | Provision existing normal user | `rsp1` email | `provisionPagedUser` | Returns `rsp1`; nothing created; no link | Integration | §4 |
| TC-ADM-PAGE-015 | Provisional user acts only where granted | PAGE-012 + grant X | `canActInIncident(X)`, `(Y)` | true, false | Integration | AC25 |
| TC-ADM-PAGE-016 | Every paged person counted | Grant, no activity | List | Listed and notified | Integration | S6, A6 |
| TC-ADM-PAGE-017 | Paid over purchased: no seat check | `ORG_P3` 3/3 | Grant Viewer | `GRANTED`; no warning; no billing call | Integration | S5 |

#### 2.8.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-PAGE-018 | No grant, no action | `vw1` | `canActInIncident(X)` | false | Unit | §4 |
| TC-ADM-PAGE-019 | Grant for other org's user | `ORG_B` user | Grant in `ORG_F3` | `NotFoundException`; nothing recorded | Integration | §4 |
| TC-ADM-PAGE-020 | Responder cannot read seatless list | Responder | `GET /seats/seatless-participation` | 403 | API | AC10 |
| TC-ADM-PAGE-021 | Seen on unknown/foreign grant | Admin | Random id; `ORG_B` grant | 404 | API | §7 |
| TC-ADM-PAGE-022 | Provision invalid email | — | `provisionPagedUser(org,"bad",...)` | `ValidationException`; nothing created | Integration | §4 |
| TC-ADM-PAGE-023 | Ended grant does not allow action | ENDED grant | `canActInIncident(X)` | false | Unit | §4 |

#### 2.8.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-PAGE-024 | No seat/plan rule removes an open grant (property) | OPEN grant for X | Random: invites, limit hits, downgrade, subscription end, purchased reduced | `canActInIncident(X)` stays true | Unit | AC8, S7 |
| TC-ADM-PAGE-025 | Month boundary in org time zone | `ORG_TZ` (IST); grant A 2026-11-15 | Grant B at `2026-11-30T19:00Z` (1 Dec 00:30 IST) | B `adminNotified=true` | Unit | S6 |
| TC-ADM-PAGE-026 | Different UTC month, same org-TZ month | `ORG_TZ`; A at `2026-11-30T19:00Z` | B at `2026-12-01T10:00Z` | B `adminNotified=false` | Unit | S6 |
| TC-ADM-PAGE-027 | Concurrent grants same (user, incident) | `vw1` | Parallel grants for X | One `GRANTED`, one `ALREADY_GRANTED`; one row/event | Integration | §3.1 |
| TC-ADM-PAGE-028 | Concurrent first grants in a month | `vw1` | Parallel grants X, Z | Exactly one `adminNotified=true` | Integration | S6 |
| TC-ADM-PAGE-029 | `grantedAt` / month from `pagedAt` | Clock 2 Dec, `pagedAt` 30 Nov | Grant | **Assumption:** `grantedAt=pagedAt`, bucket November (G-26) | Unit | §4 |
| TC-ADM-PAGE-030 | Viewer upgraded while grant open | OPEN grant, room on Free | Viewer → Responder | Still acts in X; grant unaffected | Integration | S7 |
| TC-ADM-PAGE-031 | Re-grant after ENDED | ENDED for X | Grant X again | **Assumption:** can act again (G-27) | Integration | §3.1 |
| TC-ADM-PAGE-032 | End with no grant | — | `endPagedParticipation` | **Assumption:** no-op (G-27) | Unit | §4 |
| TC-ADM-PAGE-033 | Grant for DEACTIVATED user | `dct1` Viewer | Grant | **Assumption:** rejected or no effect (G-28) | Integration | §3.2 |
| TC-ADM-PAGE-034 | Provision email in different case | provisional `new@x.io` | `provisionPagedUser("NEW@X.IO")` | **Assumption:** same user (G-04) | Integration | §4 |
| TC-ADM-PAGE-035 | Concurrent provisioning same email | — | Two parallel calls | One user, same id; one `UserCreated` | Integration | §4 |
| TC-ADM-PAGE-036 | Seatless list paging and isolation | 120 grants; grants in `ORG_B` | Cursor paging, `status=NEW` | Correct pages; no foreign grants | API | §7, NFR-05 [v1] |
| TC-ADM-PAGE-037 | Notifier failure does not block grant | Notifier throws | Grant | `GRANTED`; can act; notification retried | Integration | NFR-02 |
| TC-ADM-PAGE-038 | Grant path makes no seat check | Seat-service spy | Grant on `ORG_F5`, `ORG_F6` | Seat counting not invoked | Unit | S5 |
| TC-ADM-PAGE-039 | Blank display name | — | `provisionPagedUser(org,"b@x.io","",X)` | **Assumption:** non-blank fallback name (G-29) | Integration | §4 |
| TC-ADM-PAGE-040 | Provision DEACTIVATED user's email | `dct1` | `provisionPagedUser` | Returns `dct1`; **Assumption:** no link, no reactivation (G-28) | Integration | §4 |

### 2.9 Local login, TOTP, password reset and one-time links (AUTH)

#### 2.9.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-AUTH-001 | Responder without TOTP signs in with email + password | `rsp1` | `POST /auth/login {email,password}` | Session issued; no TOTP step | API | AC21, B1 |
| TC-ADM-AUTH-002 | Viewer without TOTP signs in with email + password | `vw1` | `POST /auth/login` | Session issued | API | AC21 |
| TC-ADM-AUTH-003 | Responder with TOTP enrolled must give code | `rsp2` | Password, then valid TOTP | Session after TOTP step only | API | §7.1, B1 |
| TC-ADM-AUTH-004 | Admin signs in with password + TOTP | `adm1` | Password, then valid TOTP | Session issued | API | AC21, B1 |
| TC-ADM-AUTH-005 | Admin without TOTP must enrol before session is usable | Admin with no TOTP | Login; call `GET /users` | Only enrolment allowed (other calls 403); after `enroll` + `verify`, full session | Integration | §3.1 LocalCredential, B1 |
| TC-ADM-AUTH-006 | TOTP enrolment | `rsp1` | `POST /auth/totp/enroll`, `POST /auth/totp/verify {code}` | `totpEnrolledAt` set; secret stored only as KMS ref (`totpSecretRef`) | Integration | §7.1, NFR-06 |
| TC-ADM-AUTH-007 | Non-admin removes TOTP | `rsp2` | `DELETE /auth/totp` | 200; next login password-only | API | §7.1 |
| TC-ADM-AUTH-008 | Logout ends session | Any session | `POST /auth/logout`; reuse session | 401 after logout | API | §7.1 |
| TC-ADM-AUTH-009 | Password reset flow | `rsp1` | `POST /auth/password-reset {email}`; `confirm {token,newPassword}` | `sendPasswordReset` once; new password works; old fails | Integration | §7.1, B1 |
| TC-ADM-AUTH-010 | Request login link as provisional user | `prov1` | `POST /auth/login-link {email}` | 202; `sendLoginLink` once; `OneTimeLoginLink` stored with `tokenHash`, `expiresAt=createdAt+15min` | API | §7.1, A7 |
| TC-ADM-AUTH-011 | Use login link naming an incident | Link for incident X | `GET /auth/login-link/{token}` | Session started; redirect to incident X; `usedAt` set | API | §7.1, AC25 |
| TC-ADM-AUTH-012 | Use login link without incident | Link with no `incidentId` | `GET /auth/login-link/{token}` | Session; redirect to default page | API | §7.1 |
| TC-ADM-AUTH-013 | Login works with all integrations down | `AuthEmailSender`, `AdminNotifier`, `BillingProvider`, Slack stubs failing | Local login as Admin and Responder | Success; no outbound call made | Integration | NFR-01, NFR-02 |

#### 2.9.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-AUTH-014 | Wrong password | `rsp1` | Wrong password | **Assumption:** 401 generic message; `failedAttempts` +1 | API | §3.1 LocalCredential |
| TC-ADM-AUTH-015 | Unknown email gives same response | — | Unknown email | Same status, body and comparable timing as wrong password (no enumeration) | API | NFR-06 OWASP |
| TC-ADM-AUTH-016 | Admin with wrong or missing TOTP | `adm1` | Correct password, wrong code; and no code | No session | API | AC21 |
| TC-ADM-AUTH-017 | Admin cannot remove TOTP | `adm1` | `DELETE /auth/totp` | Rejected (**Assumption:** 403, G-30); TOTP still enrolled | API | §7.1 |
| TC-ADM-AUTH-018 | DEACTIVATED user cannot sign in | `dct1` | Correct password | No session | API | §3.2 |
| TC-ADM-AUTH-019 | ANONYMISED user cannot sign in | `anon1` | Any credentials | No session (credentials removed) | API | B4 [v1] |
| TC-ADM-AUTH-020 | INVITED user cannot sign in before accepting | `inv1` | Login | No session | API | §3.2 |
| TC-ADM-AUTH-021 | Provisional user has no password login | `prov1` | `POST /auth/login` any password | No session | API | §3.1 LocalCredential |
| TC-ADM-AUTH-022 | Login link for non-provisional email | `rsp1` email | `POST /auth/login-link` | 202; no email sent | API | A7 |
| TC-ADM-AUTH-023 | Login link for unknown email | — | `POST /auth/login-link` | 202; no email; same timing | API | A7 |
| TC-ADM-AUTH-024 | Used link rejected | Used link | `GET /auth/login-link/{token}` again | Rejected; no session | API | AC25 |
| TC-ADM-AUTH-025 | Expired link rejected | Link created at T | Use at T+15 min+1 s | Rejected; no session | API | AC25 |
| TC-ADM-AUTH-026 | Tampered or random token | — | Modified / random token | Rejected | API | NFR-06 |
| TC-ADM-AUTH-027 | Bad password-reset token | — | Used, expired (G-31), tampered tokens | Rejected; password unchanged | API | §7.1 |
| TC-ADM-AUTH-028 | Login rate limit | — | Burst of logins from one source / for one account | **Assumption:** 429 after threshold (thresholds G-32) | API | NFR-06 |
| TC-ADM-AUTH-029 | Account lockout | `rsp1` | Exceed failed-attempt threshold, then correct password | `lockedUntil` set; correct password rejected until then (threshold G-32) | Integration | §3.1 LocalCredential |

#### 2.9.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-AUTH-030 | Link just inside expiry | Link at T | Use at T+14:59 | Session | API | AC25 |
| TC-ADM-AUTH-031 | Link exactly at expiry | Link at T | Use at T+15:00 | **Assumption:** rejected (G-33) | Unit | §3.1 |
| TC-ADM-AUTH-032 | TOTP time window and replay | `adm1` | Code from previous / next 30 s step; same code reused | **Assumption:** ±1 step accepted; replay rejected (G-34) | Unit | B1 |
| TC-ADM-AUTH-033 | Lock expiry and reset | Locked account | Advance clock past `lockedUntil`; login correctly | Session; `failedAttempts` reset to 0 | Integration | §3.1 |
| TC-ADM-AUTH-034 | Concurrent use of same link | Valid link | Two parallel `GET` | Exactly one session | Integration | §3.1 single use |
| TC-ADM-AUTH-035 | New link requested while previous valid | Link L1 valid | Request L2; use L1 | **Assumption:** L1 still valid until expiry (G-35) | API | A7 |
| TC-ADM-AUTH-036 | Login email case | `alice@acme.io` | Login with `ALICE@acme.io` | **Assumption:** succeeds (G-04) | API | §3.1 |
| TC-ADM-AUTH-037 | Password reset for unknown email | — | `POST /auth/password-reset` | **Assumption:** same response as known; no email | API | NFR-06 |
| TC-ADM-AUTH-038 | Provisional user converted to Responder: login methods | `prov1` → RESPONDER | Request login link; password reset | **Assumption:** must set password via reset/invite; login link no longer sent (G-36) | Integration | S12 |
| TC-ADM-AUTH-039 | Link token stored only as hash | After AUTH-010 | Inspect DB | Only `tokenHash`; raw token absent from DB and logs | Integration | NFR-06 |
| TC-ADM-AUTH-040 | Provisional user scope after link sign-in | `prov1` with grant X | Act in X; act in Y; `DECLARE_INCIDENT` | Allowed in X only; others 403 | E2E | AC25 |

### 2.10 API keys (KEY)

#### 2.10.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-KEY-001 | Create key returns secret once | Admin | `POST /api-keys {name:"ci", role:RESPONDER}` | 201 with raw secret; `prefix` = first 8 chars; only `secretHash` stored; `ApiKeyCreated{orgId,apiKeyId,name,role}`; `AuditEvent` without secret | API | AC12, FR-ADM-05 |
| TC-ADM-KEY-002 | List never returns secrets | Keys exist | `GET /api-keys` | name, prefix, role, createdBy, createdAt, lastUsedAt, expiresAt, revokedAt; no secret or hash | API | AC12, §7 |
| TC-ADM-KEY-003 | Authenticate valid key | Active key | `ApiKeyAuthenticator.authenticate(raw)` | `ApiKeyPrincipal(orgId, apiKeyId, role)`; `lastUsedAt` updated | Integration | §4 |
| TC-ADM-KEY-004 | Requests act as `IntegrationActor` | Active key | Call any endpoint that writes | Actor `IntegrationActor("api-key:<id>")` in events and audit | API | AC12 |
| TC-ADM-KEY-005 | Revoke key (soft) | Active key | `DELETE /api-keys/{id}` | `revokedAt` set; still listed; `ApiKeyRevoked`; authentication fails | API | §7, AC12 |
| TC-ADM-KEY-006 | Key roles follow matrix | Keys ADMIN, RESPONDER, VIEWER | Check capabilities | Same as matching user role column | Unit | §3.5, §4 |
| TC-ADM-KEY-007 | Keys never use seats | `ORG_F5` 5/5 | Create keys of every role | 201; `used=5` | API | AC24, A3 |
| TC-ADM-KEY-008 | Future `expiresAt` accepted | Admin | `expiresAt` = now + 30 d | 201; works until expiry | API | §3.1 ApiKey |

#### 2.10.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-KEY-009 | Revoked key fails | Revoked key | Authenticate; call API | `Optional.empty()`; 401 | API | AC12 |
| TC-ADM-KEY-010 | Expired key fails | Expired key | Authenticate | empty; 401 | API | AC12 |
| TC-ADM-KEY-011 | Unknown or malformed key | — | Random string, empty string, prefix only | empty; 401 | Unit | §4 |
| TC-ADM-KEY-012 | Non-admin cannot manage keys | Responder, Viewer | `GET`/`POST`/`DELETE /api-keys` | 403 | API | AC10 |
| TC-ADM-KEY-013 | Invalid create payload | Admin | Missing name; role `"ROOT"` | 400 | API | §7 |
| TC-ADM-KEY-014 | Revoke unknown / foreign key | Admin | Random id; `ORG_B` key | 404 | API | §4 |
| TC-ADM-KEY-015 | Key scoped to its org | `ORG_B` key | `GET /users/{ORG_F3 user}` | 404; only `ORG_B` data visible | API | §4 |
| TC-ADM-KEY-016 | `expiresAt` in the past at creation | Admin | `expiresAt` = now − 1 d | **Assumption:** 400 (G-37) | API | §3.1 |

#### 2.10.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-KEY-017 | Expiry boundary | `expiresAt=T` | Authenticate at T−1 s and T | Success; **Assumption:** fails at T | Unit | §3.1 |
| TC-ADM-KEY-018 | Revoke twice | Revoked key | `DELETE` again | **Assumption:** 200/204, `revokedAt` unchanged, no second event | API | §7 |
| TC-ADM-KEY-019 | Prefix collision | Two keys with same first 8 chars (seeded) | Authenticate each | Each resolves to its own key via hash | Integration | §3.1 |
| TC-ADM-KEY-020 | Secret never logged | Log capture | Create and authenticate | Raw secret absent from logs, events, audit | Integration | NFR-06 |
| TC-ADM-KEY-021 | Key auth rate limit | — | Burst of bad keys from one source | **Assumption:** 429 after threshold (G-32) | API | NFR-06 |
| TC-ADM-KEY-022 | Creator deactivated | Key created by `adm2`; `adm2` deactivated | Authenticate | **Assumption:** key still valid (G-38) | Integration | §3.1 |
| TC-ADM-KEY-023 | Duplicate and unicode names | Admin | Two keys "ci"; name "部署 🔑" | **Assumption:** both allowed; name round-trips | API | §3.1 |

### 2.11 SSO, SCIM and break-glass (SSO) [v1]

#### 2.11.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-SSO-001 | Save SAML config on Paid | PAID, Admin | `PUT /sso` SAML `idpEntityId`, `idpSsoUrl`, `idpCertificate`, `enforced`, `jitProvisioning`, `breakGlassEnabled`, mappings | 200; `SsoSettingsChanged{protocol:SAML,enforced}`; `AuditEvent` | API | FR-ADM-03 [v1] |
| TC-ADM-SSO-002 | OIDC secret stored as KMS ref | PAID | `PUT /sso` OIDC with client secret; `GET /sso` | Stored as `clientSecretRef`; `GET` never returns secret | API | NFR-06 [v1] |
| TC-ADM-SSO-003 | `breakGlassEnabled` defaults to false | PAID, new config | `PUT /sso` without the field | `breakGlassEnabled=false` | API | §3.1, B2 [v1] |
| TC-ADM-SSO-004 | SP metadata | PAID | `GET /auth/saml/{orgId}/metadata` | Valid SP metadata XML | API | §7.1 [v1] |
| TC-ADM-SSO-005 | SSO start redirects to IdP | PAID | `GET /auth/sso/{orgSlug}/start` | 302 to configured IdP | API | §7.1 [v1] |
| TC-ADM-SSO-006 | Valid SAML assertion signs in | ACTIVE user | `POST /auth/saml/{orgId}/acs` | Session | Integration | §7.1 [v1] |
| TC-ADM-SSO-007 | Valid OIDC callback signs in | OIDC org | `GET /auth/oidc/{orgId}/callback?code&state` | Session | Integration | §7.1 [v1] |
| TC-ADM-SSO-008 | JIT creates user with mapped role | `jitProvisioning=true` | Assertion for unknown user in `fb-resp`, room in seats | User ACTIVE, `source=SSO_JIT`, RESPONDER; `UserCreated` | Integration | S10 [v1] |
| TC-ADM-SSO-009 | JIT default role Viewer | No matching group | Assertion | User VIEWER | Integration | S10 [v1] |
| TC-ADM-SSO-010 | First SSO login activates an invite | `inv1` | Assertion for `inv1` | `ACTIVE` | Integration | §3.2 [v1] |
| TC-ADM-SSO-011 | SCIM token create and rotate | PAID | `POST /sso/scim-token` twice | Raw token returned once each; stored as hash; old token fails after rotation; one active | API | §3.1 ScimToken [v1] |
| TC-ADM-SSO-012 | SCIM create user | Valid token | `POST /scim/v2/Users` | ACTIVE, `source=SCIM`, mapped role, SCIM id in `externalIds`; `UserCreated` | API | FR-ADM-03 [v1] |
| TC-ADM-SSO-013 | SCIM DELETE deactivates | SCIM user Responder | `DELETE /scim/v2/Users/{id}` | DEACTIVATED; record kept; seat released; `UserDeactivated` | API | AC17 [v1] |
| TC-ADM-SSO-014 | SCIM `active=false` deactivates | SCIM user | `PATCH ... active=false` | DEACTIVATED, as SSO-013 | API | §7.1 [v1] |
| TC-ADM-SSO-015 | SCIM groups map to teams | Valid token | `POST /scim/v2/Groups`; `DELETE /scim/v2/Groups/{id}` | Team created (`TeamCreated`); then archived (`TeamArchived`) | API | §7.1 [v1] |
| TC-ADM-SSO-016 | SCIM discovery | Valid token | `GET ServiceProviderConfig`, `ResourceTypes`, `Schemas` | RFC 7644-compliant responses | API | §7.1 [v1] |
| TC-ADM-SSO-017 | Break-glass Admin | `enforced=true`, `breakGlassEnabled=true` | `adm1` `POST /auth/login` password + TOTP | Session; `AuditEvent` for break-glass use; `AdminNotifier.notifyAdmins` | Integration | AC19, B2 [v1] |
| TC-ADM-SSO-018 | Break-glass Responder with TOTP | Same | `rsp2` password + TOTP | Session; audited; admins notified | Integration | AC19, B2 [v1] |

#### 2.11.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-SSO-019 | `PUT /sso` on FREE | FREE, Admin | `PUT /sso` | 403 `PLAN_REQUIRED`; `has(SSO_SCIM)=false` | API | AC11 |
| TC-ADM-SSO-020 | SCIM on FREE | FREE | Any `/scim/v2/*` | 403 `PLAN_REQUIRED` | API | AC11 |
| TC-ADM-SSO-021 | SCIM token on FREE | FREE | `POST /sso/scim-token` | 403 `PLAN_REQUIRED` | API | §7 |
| TC-ADM-SSO-022 | Responder cannot configure SSO | PAID, Responder | `GET`/`PUT /sso` | 403 | API | AC10 |
| TC-ADM-SSO-023 | Enforced SSO without break-glass blocks local login | `enforced=true`, `breakGlassEnabled=false` | Admin, Responder, Viewer local login | All rejected | API | AC19 [v1] |
| TC-ADM-SSO-024 | Viewer never gets break-glass | `breakGlassEnabled=true` | `vw1` local login | Rejected | API | AC19 [v1] |
| TC-ADM-SSO-025 | Break-glass needs TOTP | `breakGlassEnabled=true`, `rsp1` no TOTP | Password only | Rejected | API | §7.1 [v1] |
| TC-ADM-SSO-026 | Invalid SAML signature | — | Unsigned / wrong-key assertion | Rejected; no session | Integration | NFR-06 [v1] |
| TC-ADM-SSO-027 | SAML replay | Used assertion | Post same assertion again | Rejected | Integration | NFR-06 [v1] |
| TC-ADM-SSO-028 | SAML wrong audience or expired | — | Wrong `Audience`; past `NotOnOrAfter` | Rejected | Integration | NFR-06 [v1] |
| TC-ADM-SSO-029 | OIDC bad state or issuer | — | State mismatch; wrong `iss` | Rejected | Integration | NFR-06 [v1] |
| TC-ADM-SSO-030 | JIT off, unknown user | `jitProvisioning=false` | Assertion for unknown user | Rejected; no user created | Integration | §3.1 [v1] |
| TC-ADM-SSO-031 | SSO for DEACTIVATED user | `dct1` | Valid assertion | No session; not reactivated | Integration | §3.2 [v1] |
| TC-ADM-SSO-032 | Bad SCIM token | — | Missing, wrong, rotated-out token | 401 | API | §7.1 [v1] |
| TC-ADM-SSO-033 | SCIM token scoped to org | `ORG_B` token | `GET /scim/v2/Users/{ORG_SSO user}` | 404 | API | §4 [v1] |
| TC-ADM-SSO-034 | Malformed SCIM payload | Valid token | Invalid schema, oversized, script in `displayName` | 400 SCIM error; stored values escaped | API | NFR-06 [v1] |
| TC-ADM-SSO-035 | SCIM DELETE never hard-deletes | SCIM user deleted | `GET /users/{id}` as Admin | 200, status DEACTIVATED | API | §3.1 [v1] |

#### 2.11.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-SSO-036 | SCIM-created user over seat limit becomes Viewer | `ORG_SSO` at purchased limit | SCIM create user in `fb-resp` | Created VIEWER; `AdminNotifier` seat warning; no `requestSeatQuantity` | Integration | AC18, S10 [v1] |
| TC-ADM-SSO-037 | JIT user over seat limit becomes Viewer | Same | JIT login, group `fb-admins` | VIEWER; admins warned | Integration | S10 [v1] |
| TC-ADM-SSO-038 | User in several mapped groups | Groups `fb-admins` and `fb-resp` | SCIM/JIT create | **Assumption:** highest role wins (G-39) | Integration | S10 [v1] |
| TC-ADM-SSO-039 | SCIM create with existing manual user's email | `rsp1` MANUAL | `POST /scim/v2/Users` same email | **Assumption:** links existing user (sets SCIM id) or 409 uniqueness (G-40) | API | §3.1 [v1] |
| TC-ADM-SSO-040 | SCIM deactivates last ACTIVE Admin | One Admin, SCIM-managed | `DELETE /scim/v2/Users/{admin}` | **Assumption:** 409 `LAST_ADMIN` honoured (G-41) | API | S9 [v1] |
| TC-ADM-SSO-041 | SCIM DELETE twice | Deactivated SCIM user | DELETE again | Idempotent; no second `UserDeactivated` | API | §7.1 [v1] |
| TC-ADM-SSO-042 | Each break-glass use audited | Break-glass on | Two logins | Two audit entries; two notices | Integration | B2 [v1] |
| TC-ADM-SSO-043 | Notifier down during break-glass | Notifier throws | Break-glass login | Login succeeds; audit written; notice retried | Integration | NFR-02, B2 [v1] |
| TC-ADM-SSO-044 | Downgraded org with enforced SSO | `ORG_SSO` downgraded to FREE | Local login; SSO login | **Assumption:** local login allowed (SSO entitlement off), config kept (G-42) | Integration | S11, A2 |
| TC-ADM-SSO-045 | SCIM group membership change alters role | Mapped groups | Move user `fb-resp` → `fb-admins` | `OrgRoleChanged`; seat rules S10 apply | Integration | S10 [v1] |
| TC-ADM-SSO-046 | Provisional login link under enforced SSO | `ORG_SSO` enforced, provisional user | `POST /auth/login-link` | **Assumption:** still allowed so paged people can act (G-43) | API | A7, S5 |
| TC-ADM-SSO-047 | SAML clock skew | — | `NotBefore` 30 s in future | **Assumption:** small skew tolerated (G-34) | Integration | NFR-06 [v1] |
| TC-ADM-SSO-048 | SSO session not stretched for IdP outage | IdP down | Existing SSO session at normal expiry | Expires normally; break-glass is the fallback | Integration | NFR-01 [v1] |

### 2.12 Audit log (AUD)

#### 2.12.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-AUD-001 | Other module's `AuditEvent` stored | — | Publish `AuditEvent` from a stub `incident` module | Entry with `actor`, `entityType`, `entityId`, `action`, `before`, `after`, `occurredAt`, `recordedAt`, `prevHash`, `hash`; visible in `/audit-events` | Integration | AC13, NFR-07 |
| TC-ADM-AUD-002 | Listing order and filters | 200 entries | `GET /audit-events` with each filter `entityType`, `entityId`, `actorId`, `action`, `from`, `to`; cursor | Newest first; only matching entries; cursor paging | API | §7 |
| TC-ADM-AUD-003 | Hash chain verifies | Many entries | Run verifier | Each `prevHash` = previous `hash`; all hashes recompute | Integration | AC13, NFR-07 |
| TC-ADM-AUD-004 | Chains are per org | Entries in two orgs | Verify each | Independent chains; both valid | Integration | NFR-07 |
| TC-ADM-AUD-005 | Personal fields pseudonymised | Change user name/email/contacts | Inspect stored entry; view via API | Stored as tokens; API shows real values via `PersonalDataVault` | Integration | B4 |
| TC-ADM-AUD-006 | Restricted-incident entries filtered | `FakeAuditVisibilityFilter` hides R | Admin non-member lists | Entries about R hidden | Integration | NFR-08 |
| TC-ADM-AUD-007 | No filter bean → Admins see all | No implementation | List | All entries shown | Integration | §4 SPI |
| TC-ADM-AUD-008 | Every admin change audited | — | Run each admin write (org, user, role, team, key, SSO, retention, plan, grant) | One `AuditEvent` each with correct before/after | Integration | NFR-07, §5 |
| TC-ADM-AUD-009 | Entries refer to people by id | — | Inspect entries | Actor/user refs are ids only | Unit | §3.1 AuditEntry |

#### 2.12.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-AUD-010 | No update/delete endpoint | Admin | `PUT`/`PATCH`/`DELETE /audit-events/{id}` | 404/405; entry unchanged | API | AC13 |
| TC-ADM-AUD-011 | DB role is insert/select only | App DB role | `UPDATE`/`DELETE` on audit table | Permission denied | Integration | NFR-07 |
| TC-ADM-AUD-012 | Non-admin cannot read audit | Responder, Viewer | `GET /audit-events` | 403 | API | AC10 |
| TC-ADM-AUD-013 | Cross-org audit isolation | Admin A | Filter by entityId from org B | Empty | API | §4 |
| TC-ADM-AUD-014 | Tampering detected | Superuser edits an entry | Run verifier | Fails at that entry | Integration | NFR-07 |
| TC-ADM-AUD-015 | Invalid filters | Admin | `from > to`; `action=FOO`; bad date | 400 | API | §7 |
| TC-ADM-AUD-016 | No plain personal data in audit table | Seeded changes | Scan table for known names/emails/phones | None found | Integration | B4 |

#### 2.12.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-AUD-017 | Redelivered `AuditEvent` | Same `eventId` twice | Deliver twice | **Assumption:** stored once (G-44) | Integration | common §2 |
| TC-ADM-AUD-018 | Out-of-order delivery | Event with older `occurredAt` arrives last | Deliver | Appended in arrival order in chain; listed by `occurredAt` (G-45) | Integration | NFR-07 |
| TC-ADM-AUD-019 | Concurrent appends | 50 parallel events in one org | Deliver | Chain linear (no fork); verifier passes | Integration | NFR-07 |
| TC-ADM-AUD-020 | Large before/after | 1 MB JSON | Deliver | Stored intact or rejected per documented limit (G-05) | Integration | NFR-07 |
| TC-ADM-AUD-021 | Pagination stable under inserts | Reading pages | Insert during paging | No duplicates/skips among older entries | API | NFR-05 |
| TC-ADM-AUD-022 | Empty result | Filter matches nothing | `GET` | 200 empty list | API | §7 |
| TC-ADM-AUD-023 | `from`/`to` boundary | Entry at exactly `from` and `to` | Query | **Assumption:** both inclusive, UTC | API | common §3.6 |
| TC-ADM-AUD-024 | All actor types rendered | User, System, Integration actors | List | Each actor type shown correctly | API | common §2 |

### 2.13 Anonymisation (ANON) [v1]

#### 2.13.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-ANON-001 | Anonymise DEACTIVATED user | `dct1` | `POST /users/{dct1}/anonymise` | Name "Former user #N"; email cleared; contact methods deleted; external ids and credentials removed; vault rows deleted; `ANONYMISED`; id kept; `UserAnonymised{displayName}` | API | AC26, B4 |
| TC-ADM-ANON-002 | Old audit entries still verify, show pseudonyms | `dct1` with audit history | Anonymise; verify; list | Chain verifies unchanged; entries show tokens, not data | Integration | AC26, NFR-07 |
| TC-ADM-ANON-003 | Per-org counter | Two orgs | Anonymise 2 users in A, 1 in B | A: #1, #2; B: #1 (**Assumption:** starts at 1) | Integration | B4 |
| TC-ADM-ANON-004 | References survive | Anonymised user in teams, old grants | `Directory.user`, team members | Same id; summary shows "Former user #N" | Integration | B4 |
| TC-ADM-ANON-005 | Email reusable after anonymisation | `old@acme.io` anonymised | Invite `old@acme.io` | **Assumption:** 201 new user | API | §3.1 |

#### 2.13.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-ANON-006 | ACTIVE user | `rsp1` | Anonymise | 409 `USER_NOT_DEACTIVATED`; unchanged | API | AC26 |
| TC-ADM-ANON-007 | INVITED user | `inv1` | Anonymise | 409 `USER_NOT_DEACTIVATED` | API | §3.2 |
| TC-ADM-ANON-008 | Already anonymised | `anon1` | Anonymise | 409 | API | §3.2 terminal |
| TC-ADM-ANON-009 | Non-admin | Responder | Anonymise | 403 | API | AC10 |
| TC-ADM-ANON-010 | Other org's user | Admin A | Anonymise B user | 404 | API | §4 |

#### 2.13.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-ANON-011 | Concurrent anonymisation of two users | Two DEACTIVATED | Parallel | Distinct N values | Integration | B4 |
| TC-ADM-ANON-012 | Concurrent anonymisation of same user | `dct1` | Two parallel calls | One success, one 409; one event | Integration | §3.2 |
| TC-ADM-ANON-013 | Anonymisation's own audit entry | — | Anonymise | Entry contains no plaintext personal data | Integration | B4 |
| TC-ADM-ANON-014 | Anonymised team lead / escalation contact | `dct1` was lead of `T_FULL` | Anonymise; `escalationContacts` | Excluded (not ACTIVE); team invariants hold (G-46) | Integration | D1 |
| TC-ADM-ANON-015 | Allowed on both plans | FREE and PAID | Anonymise | Works on both | API | B4 |

### 2.14 Retention (RET)

#### 2.14.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-RET-001 | New org defaults | After sign-up | `GET /org/retention`; `OrgSettingsQuery.retention` | `incidentDataRetention=INDEFINITE`; **Assumption:** `auditRetentionDays=365` | API | AC15, NFR-11 |
| TC-ADM-RET-002 | Set incident retention N days | Admin | `PUT /org/retention {incidentDataRetention:730}` | 200; `RetentionPolicyChanged{...}`; `retention()` returns 730 | API | NFR-11 |
| TC-ADM-RET-003 | Audit 365 on FREE | FREE | `auditRetentionDays:365` | 200 | API | AC14 |
| TC-ADM-RET-004 | Audit above 365 on PAID | PAID | `auditRetentionDays:730` | 200 | API | AC14, §3.4 |
| TC-ADM-RET-005 | Audit purge | Entries 400 d and 300 d old, policy 365 | Run purge job | 400 d entries deleted; 300 d kept; verifier passes from first retained entry | Integration | NFR-07, NFR-11 |
| TC-ADM-RET-006 | Back to INDEFINITE | Policy 730 | `PUT {incidentDataRetention:"INDEFINITE"}` | 200; `RetentionPolicyChanged` | API | NFR-11 |

#### 2.14.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-RET-007 | Audit below 365 | Any plan | `auditRetentionDays:364`, `0`, `-1` | 400; unchanged | API | AC14 |
| TC-ADM-RET-008 | Audit above 365 on FREE | FREE | `auditRetentionDays:366` | Rejected (**Assumption:** 403 `PLAN_REQUIRED`, G-47); unchanged | API | AC14 |
| TC-ADM-RET-009 | Non-admin | Responder | `GET`/`PUT /org/retention` | 403 | API | AC10 |
| TC-ADM-RET-010 | Invalid incident retention | Admin | `0`, `-5`, `"forever"` | **Assumption:** 400 | API | §3.1 |
| TC-ADM-RET-011 | Purge never deletes newer entries | Policy 365 | Entry 364 d old | Kept | Integration | NFR-07 |

#### 2.14.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-RET-012 | Purge boundary | Entry exactly 365 d old | Purge | **Assumption:** kept until strictly older (G-48) | Unit | NFR-07 |
| TC-ADM-RET-013 | Admin does not purge other modules' data | Policy 30 d | Purge job | Only audit entries touched; others notified via event | Integration | NFR-11 |
| TC-ADM-RET-014 | Unchanged PUT | Same values | `PUT` | **Assumption:** no `RetentionPolicyChanged` | API | §5 |
| TC-ADM-RET-015 | Exactly 365 boundary on FREE | FREE | 365 and 366 | 200; rejected | API | AC14 |

### 2.15 Frontend and Admin UI shell (UI)

#### 2.15.1 Positive

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-UI-001 | Nav lists every hosted screen | Admin | Open `/admin` | Entries for severities, incident types, roles, checklists, templates, cadences, catalog, integrations plus admin pages | E2E | AC20, FR-ADM-01 |
| TC-ADM-UI-002 | Hosted routes render owning feature components | Admin | Visit each hosted route | Renders the `adminRoutes` element from the owning feature's `index.ts` | E2E | AC20 |
| TC-ADM-UI-003 | Seat warning dialog | `ORG_P3` | `ChangeRoleDialog` → 409 `SEAT_WARNING_PURCHASED` → confirm | Warning shown; resubmits with `acknowledgeSeatWarning=true`; success | E2E | AC4, FR-ADM-06 [v1] |
| TC-ADM-UI-004 | Upgrade prompt on Free limit | `ORG_F5` | Invite Responder | `UpgradePrompt` shown; user list unchanged | E2E | AC2 |
| TC-ADM-UI-005 | Key secret shown once | Admin | `CreateKeyDialog` create, close, reopen list | Secret shown once; not retrievable afterwards | E2E | AC12 |
| TC-ADM-UI-006 | SSO page gated on FREE | FREE | `/admin/sso` | `PaidFeatureGate` with upgrade message | E2E | AC11 |
| TC-ADM-UI-007 | Plan page | FREE / PAID | Checkout and portal buttons | Redirects to provider URLs | E2E | §8 |
| TC-ADM-UI-008 | Seats page | Grants exist | `/admin/seats` | `SeatUsageMeter` shows used/limit; seatless list; mark seen | E2E | §8 [v1] |
| TC-ADM-UI-009 | Login page flows | — | Email+password, TOTP step, SSO button, "email me a sign-in link" | Each flow works | E2E | §8 |
| TC-ADM-UI-010 | Profile page | Responder | Edit name, phone E.164, enrol TOTP | Saved; invalid phone shows field error | E2E | AC30, §8 |
| TC-ADM-UI-011 | Audit log page | Admin | Filters, cursor paging, diff view | Before/after diff rendered | E2E | §8 |
| TC-ADM-UI-012 | Org settings page shows working days read-only | Admin | `/admin/organisation` | MON–FRI shown, not editable | E2E | AC29 |

#### 2.15.2 Negative

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-UI-013 | Responder opens admin routes | Responder | Navigate to `/admin/users` | Admin nav hidden via `useAccess()`; forbidden view; API 403 | E2E | AC10 |
| TC-ADM-UI-014 | LAST_ADMIN error shown | Single Admin | Demote self | Clear error message; role unchanged | E2E | AC9 |
| TC-ADM-UI-015 | Downgrade blocked message | PAID, 6 used | Downgrade on `PlanPage` | `DOWNGRADE_SEAT_LIMIT` explained | E2E | AC22 |
| TC-ADM-UI-016 | Expired login link page | Expired link | Open `/login/link/:token` | Error with option to request a new link | E2E | AC25 |

#### 2.15.3 Edge cases

| ID | Title | Preconditions | Steps / Input | Expected result | Level | Ref |
|----|-------|---------------|---------------|-----------------|-------|-----|
| TC-ADM-UI-017 | Role change pushed without reload | Responder session | Admin demotes them | UI capabilities update ≤ 2 s | E2E | NFR-03 |
| TC-ADM-UI-018 | Phone width | 375 px viewport | Every admin page | No horizontal scroll; actions usable | E2E | NFR-09 |
| TC-ADM-UI-019 | Accessibility | — | axe-core on every admin and login page; keyboard-only flow | No WCAG 2.1 AA violations | E2E | NFR-10 |
| TC-ADM-UI-020 | Retention page on FREE | FREE | `/admin/retention` | Audit > 365 disabled with paid badge | E2E | AC14 |
| TC-ADM-UI-021 | Shared types | — | Compile `@firebreak/shared` usage | `OrgRole`, `Plan`, `Feature`, `Capability` exported and used by admin and other features | Contract | §8 |

---

## 3. Event contract tests (published + consumed)

Every published event: Java `record` in `com.firebreak.admin.api.events`, implements `DomainEvent` (`eventId`, `orgId`, `occurredAt`), carries ids and changed values only, is published after commit, and is matched by an `AuditEvent` for the same change. "Pushed" = relayed by `app` to clients (common §3.6).

### 3.1 Published events

| ID | Event | Trigger | Expected payload / delivery | Level | Ref |
|----|-------|---------|-----------------------------|-------|-----|
| TC-ADM-EVT-001 | `OrganisationCreated` | `POST /orgs` | `orgId, name, plan=FREE`; not pushed; once per org | Contract | §5 |
| TC-ADM-EVT-002 | `OrganisationSettingsChanged` | `PATCH /org` | `orgId`, changed fields only (name/timezone); never working days | Contract | §5, G4 |
| TC-ADM-EVT-003 | `PlanChanged` | `applySubscription` changing plan or seats | `orgId, oldPlan, newPlan, purchasedSeats`; pushed; not published on idempotent repeat | Contract | §5, §4 |
| TC-ADM-EVT-004 | `UserCreated` | Invite, sign-up, SCIM, JIT, provisioning | `orgId, userId, name, email, orgRole, source` with correct `source` per path; not pushed | Contract | §5 |
| TC-ADM-EVT-005 | `UserUpdated` | `PATCH /users/{id}`, `PATCH /me` | `orgId, userId, name?` (only if changed), `contactMethodsChanged` | Contract | §5 |
| TC-ADM-EVT-006 | `UserDeactivated` | Deactivate, SCIM DELETE / `active=false` | `orgId, userId`; pushed (ends sessions) | Contract | §5, AC17 |
| TC-ADM-EVT-007 | `UserReactivated` | Reactivate | `orgId, userId`; pushed | Contract | §5 |
| TC-ADM-EVT-008 | `UserAnonymised` | Anonymise | `orgId, userId, displayName="Former user #N"`; contains no old name/email | Contract | §5, B4 [v1] |
| TC-ADM-EVT-009 | `OrgRoleChanged` | Role change, invite conversion, SCIM group change | `orgId, userId, oldRole, newRole, actor`; pushed; not published on rejected change | Contract | §5, AC4 |
| TC-ADM-EVT-010 | `TeamCreated` / `TeamUpdated` | Team create/patch, SCIM group | `orgId, teamId, name, onCallScheduleRef` | Contract | §5 |
| TC-ADM-EVT-011 | `TeamArchived` | Archive, SCIM group DELETE | `orgId, teamId` | Contract | §5, A3 |
| TC-ADM-EVT-012 | `TeamMembershipChanged` | `PUT /teams/{id}/members` | `orgId, teamId, addedUserIds, removedUserIds` (exact diff) | Contract | §5 |
| TC-ADM-EVT-013 | `SeatThresholdReached` | Seat use reaching limit | `orgId, used, limit, kind ∈ {FREE_LIMIT, PURCHASED}`; pushed to admins only | Contract | §5 |
| TC-ADM-EVT-014 | `SeatlessParticipationRecorded` | `GRANTED` grant | `orgId, userId, incidentId, grantedAt, adminNotified`; pushed to admins only when `adminNotified=true`; none for `ALREADY_GRANTED` / `NOT_NEEDED` | Contract | §5, S6, AC6 |
| TC-ADM-EVT-015 | `SeatlessParticipationRecorded` is not an `IncidentEvent` | ArchUnit rule | Rule passes with this single listed exception; event never reaches timeline | Contract | K3, common §3.3 |
| TC-ADM-EVT-016 | `ApiKeyCreated` / `ApiKeyRevoked` | Key create / revoke | `orgId, apiKeyId, name, role`; no secret, no hash | Contract | §5, NFR-06 |
| TC-ADM-EVT-017 | `SsoSettingsChanged` | `PUT /sso` | `orgId, protocol, enforced`; no secrets or certificates | Contract | §5 [v1] |
| TC-ADM-EVT-018 | `RetentionPolicyChanged` | `PUT /org/retention` | `orgId, incidentDataRetention, auditRetentionDays` | Contract | §5, NFR-11 |
| TC-ADM-EVT-019 | No admin event implements `IncidentEvent` | ArchUnit over `admin.api.events` | None implement `IncidentEvent` | Contract | §5, K3 |
| TC-ADM-EVT-020 | `eventId` unique, `orgId` set | Generate 1,000 events | All `eventId`s distinct; `orgId` non-null | Contract | common §2 |
| TC-ADM-EVT-021 | No event on rolled-back or rejected command | Force exception after write; 409 commands | No `DomainEvent`, no `AuditEvent` published | Integration | common §3.3 |
| TC-ADM-EVT-022 | Every state change has a matching `AuditEvent` | Each event trigger above | `AuditEvent` with entity, before/after for each | Integration | §5, NFR-07 |
| TC-ADM-EVT-023 | No `OrganisationDeleted` event exists | Scan event package | Absent | Contract | §13 A5 |
| TC-ADM-EVT-024 | Personal data in events | `UserCreated`, `UserUpdated` | Carry name/email as specified; JSON snapshot matches `@firebreak/shared` mirror | Contract | §5, common §6 |
| TC-ADM-EVT-025 | Push relay only for marked events | Publish each event | Only `PlanChanged`, `UserDeactivated`, `UserReactivated`, `OrgRoleChanged`, `SeatThresholdReached`, `SeatlessParticipationRecorded` (conditional) are pushed | Integration | §5 |

### 3.2 Consumed events

| ID | Event | Scenario | Expected result | Level | Ref |
|----|-------|----------|-----------------|-------|-----|
| TC-ADM-EVT-026 | `AuditEvent` | Published by each module stub | Appended with hash chain; never updated | Integration | §6, AC13 |
| TC-ADM-EVT-027 | `AuditEvent` redelivery | Same `eventId` delivered twice | **Assumption:** stored once (G-44) | Integration | §6 |
| TC-ADM-EVT-028 | `AuditEvent` out of order | Older `occurredAt` after newer | Stored; chain valid; listing by `occurredAt` (G-45) | Integration | §6 |
| TC-ADM-EVT-029 | `AuditEvent` with unknown org | `orgId` not existing | **Assumption:** rejected to dead-letter, not stored (G-44) | Integration | §6 |
| TC-ADM-EVT-030 | Admin listens to no other module event | ArchUnit / Modulith verify | Only `AuditEvent` listener; no dependency beyond common | Contract | §6, common §3.2 |

---

## 4. Non-functional tests

| ID | Title | Method | Pass criterion | Ref |
|----|-------|--------|----------------|-----|
| TC-ADM-NFR-001 | Login has no external dependency | Block egress to all integrations, IdPs, email; run local login + TOTP | 100% success; no outbound call | NFR-01, B1 |
| TC-ADM-NFR-002 | Login survives region failover | Fail primary region in staging | Login works from secondary region; sessions/credentials replicated | NFR-01 |
| TC-ADM-NFR-003 | Access checks never call integrations | Spy on outbound HTTP during `AccessPolicy`/`Entitlements` calls | Zero calls | NFR-02 |
| TC-ADM-NFR-004 | SPI failures retried and non-blocking | `AdminNotifier`, `AuthEmailSender`, `BillingProvider` fail 5 times then succeed | Admin action and response succeed; calls retried until success | NFR-02 |
| TC-ADM-NFR-005 | Access check latency | 1,000 rps `can()` on warm cache | p95 < 5 ms (**Assumption**, cache in memory) | NFR-03 |
| TC-ADM-NFR-006 | Role change push latency | 100 role changes with open sessions | p95 ≤ 2 s from commit to client refresh | NFR-03 |
| TC-ADM-NFR-007 | User search at scale | `ORG_5K`; `GET /users?query=` | First page p95 < 500 ms | AC16, NFR-05 |
| TC-ADM-NFR-008 | Batch directory at scale | `users(org, 5,000 ids)` | Bounded queries; p95 < 500 ms (**Assumption**) | NFR-05 |
| TC-ADM-NFR-009 | Audit indexes | `EXPLAIN` on audit queries by (orgId, occurredAt) and (orgId, entityType, entityId) | Index scans used | NFR-05 |
| TC-ADM-NFR-010 | TLS | Scan endpoints | TLS 1.2+ only; TLS 1.0/1.1 refused | NFR-06 |
| TC-ADM-NFR-011 | Secrets hashed | Inspect DB | Passwords, API keys, SCIM tokens, login links stored only as salted hashes | NFR-06 |
| TC-ADM-NFR-012 | KMS for secrets | Inspect DB | OIDC client secrets, SAML keys, TOTP secrets only as KMS refs | NFR-06 |
| TC-ADM-NFR-013 | No secrets in logs | Log capture across all auth/key/SCIM tests | No passwords, raw keys, tokens, TOTP secrets, link tokens | NFR-06 |
| TC-ADM-NFR-014 | OWASP scan | ZAP baseline + authenticated scan of admin and auth endpoints | No High findings; CSRF, injection, XSS, IDOR checks pass | NFR-06 |
| TC-ADM-NFR-015 | IDOR / cross-org sweep | For every `{id}` endpoint, use ids from `ORG_B` | 404 for all; no data leaked | NFR-06, B3 |
| TC-ADM-NFR-016 | Rate limits on login and key auth | Load test bad credentials | Throttled per documented limits (G-32) | NFR-06 |
| TC-ADM-NFR-017 | SAML hardening suite | XML signature wrapping, XXE, replay, audience, expiry | All rejected | NFR-06 [v1] |
| TC-ADM-NFR-018 | Audit immutability | App DB role privileges | INSERT/SELECT only on audit tables | NFR-07 |
| TC-ADM-NFR-019 | Hash chain verification over 1 year of data | 100k entries | Verifier passes; detects any single altered byte | NFR-07, AC13 |
| TC-ADM-NFR-020 | Audit retention ≥ 1 year | Purge with default policy | No entry < 365 days old removed | NFR-07 |
| TC-ADM-NFR-021 | Restricted-incident audit filtering at API level | Direct API calls (no UI) | Filtered entries never returned | NFR-08 |
| TC-ADM-NFR-022 | Mobile layout | All admin pages at 375 px | Usable, no horizontal scroll | NFR-09 |
| TC-ADM-NFR-023 | WCAG 2.1 AA | axe + manual screen-reader pass | No AA violations | NFR-10 |
| TC-ADM-NFR-024 | Retention defaults | New org | INDEFINITE incident retention | NFR-11, AC15 |
| TC-ADM-NFR-025 | Module dependencies | `ModuleStructureTest` / ArchUnit | admin depends only on common; no `RequestContext` implementation in admin | common §3.2, K2 |
| TC-ADM-NFR-026 | Clock usage | ArchUnit | No `Instant.now()` in admin; `Clock` injected | common §2 |
| TC-ADM-NFR-027 | Cache consistency across nodes | Two app nodes; change role/plan on node A | Node B sees change on next request | NFR-03 |

---

## 5. Acceptance criteria traceability

| AC | Summary | Test IDs |
|----|---------|----------|
| 1 | Sign-up creates FREE org, creator ACTIVE Admin with one seat | ORG-001, ORG-002 |
| 2 | Free 5/5: invite / Viewer→Responder → 409 `SEAT_LIMIT_FREE`, upgrade prompt | SEAT-017, SEAT-019, UI-004 |
| 3 | Pending paid invites count | SEAT-001, SEAT-021, USR-001 |
| 4 | Paid at N: warning, ack → `OrgRoleChanged` + `requestSeatQuantity(N+1)`, seats unchanged until sync | SEAT-006, SEAT-009, SEAT-023, UI-003 |
| 5 | Paged Viewer acts in X not Y on Free 5/5 | PAGE-001 |
| 6 | Event once, `ALREADY_GRANTED`, NEW list, second incident not notified | PAGE-002, PAGE-003, PAGE-004, PAGE-005 |
| 7 | Responder → `NOT_NEEDED` | PAGE-007, PAGE-008 |
| 8 | No seat/plan rule removes open grant | PAGE-024, SEAT-036 |
| 9 | Last Admin → `LAST_ADMIN` | SEAT-025, SEAT-026, SEAT-033, UI-014 |
| 10 | Viewer 403 on declare; Responder 403 on Admin endpoints | RBAC-012, RBAC-015, RBAC-016, USR-023, ORG-013 |
| 11 | SSO_SCIM false on FREE; `/sso`, `/scim` 403 `PLAN_REQUIRED` | PLAN-019, SSO-019, SSO-020, UI-006 |
| 12 | Key secret once; revoked/expired fail; `IntegrationActor` | KEY-001, KEY-002, KEY-004, KEY-009, KEY-010, RBAC-008 |
| 13 | AuditEvents listed; no update/delete; chain verifies | AUD-001, AUD-003, AUD-010, AUD-011, AUD-014, EVT-026 |
| 14 | Audit < 365 rejected; > 365 rejected on FREE | RET-007, RET-008, RET-015 |
| 15 | New org INDEFINITE | RET-001, NFR-024 |
| 16 | `GET /users?query=` p95 < 500 ms at 5,000 users | NFR-007 |
| 17 | SCIM DELETE deactivates | SSO-013, EVT-006 |
| 18 | SCIM user over limit → VIEWER + admins notified | SSO-036 |
| 19 | Enforced SSO / break-glass rules | SSO-017, SSO-018, SSO-023, SSO-024, SSO-042 |
| 20 | Admin UI nav for hosted screens | UI-001, UI-002 |
| 21 | Admin needs TOTP; others password only | AUTH-001, AUTH-002, AUTH-004, AUTH-016 |
| 22 | Downgrade 6 → 409; 5 → FREE, SSO off, config kept, re-upgrade | PLAN-007, PLAN-008, PLAN-009, PLAN-017 |
| 23 | Paid with 1 seat; `maxStatusPages`=1 | PLAN-002, PLAN-011, PLAN-013 |
| 24 | API keys never change seats | KEY-007, SEAT-040 |
| 25 | Provisional user, one link, idempotent, single use, 15 min, scoped | PAGE-012, PAGE-013, PAGE-015, AUTH-024, AUTH-025, AUTH-030, AUTH-040 |
| 26 | Anonymisation effects; ACTIVE → 409 | ANON-001, ANON-002, ANON-006 |
| 27 | Catalog capabilities (B5) | RBAC-007, RBAC-014 |
| 28 | Escalation contacts fallback (D1) | DIR-010, DIR-011, DIR-012 |
| 29 | Working days fixed MON–FRI | ORG-007, ORG-012, UI-012 |
| 30 | PUSH rejected; E.164 accepted | USR-013, USR-027, USR-028 |

All 30 acceptance criteria are covered (IDs abbreviated without the `TC-ADM-` prefix).

---

## 6. Requirement traceability

| Requirement | Test IDs |
|-------------|----------|
| FR-ADM-01 | UI-001, UI-002, RBAC-017, ORG-013 |
| FR-ADM-02 | USR-001…050, TEAM-001…028, DIR-001…024 |
| FR-ADM-03 [v1] | SSO-001…048 |
| FR-ADM-04 | RBAC-001…027, SEAT-001, USR-002 |
| FR-ADM-05 | KEY-001…023 |
| FR-ADM-06 | SEAT-003, SEAT-006, SEAT-010, PAGE-001…040, UI-003, UI-008 |
| §11.1 / D7 / D9 | SEAT-002, SEAT-017…022, SEAT-036, PLAN-010, PLAN-016, PAGE-017, PAGE-038 |
| Decisions A1–A8 | A1 PLAN-001, PLAN-024, SEAT-006; A2 PLAN-008, PLAN-009; A3 KEY-007, SEAT-040; A4 PLAN-002, PLAN-013; A5 PLAN-011; A6 PAGE-005, PAGE-011, PAGE-016; A7 PAGE-012, AUTH-010, AUTH-022; A8 PLAN-016 |
| Decisions B1–B5 | B1 AUTH-001…005, NFR-001; B2 SSO-017, SSO-018, SSO-042; B3 USR-036, USR-050, ORG-022; B4 ANON-001…015, AUD-005, AUD-016; B5 RBAC-007 |
| D1, G4, H2, I3, K2, K3 | D1 DIR-010…012; G4 ORG-007, ORG-012; H2 USR-012, USR-030; I3 USR-013, USR-027; K2 NFR-025; K3 EVT-015 |
| NFR-01 | AUTH-013, NFR-001, NFR-002, SSO-048 |
| NFR-02 | SEAT-037, PLAN-026, PLAN-027, PAGE-037, SSO-043, NFR-003, NFR-004 |
| NFR-03 | RBAC-021, RBAC-022, PLAN-029, UI-017, NFR-005, NFR-006, NFR-027 |
| NFR-05 | USR-004, USR-041, DIR-021, TEAM-027, NFR-007…009 |
| NFR-06 | AUTH-015, AUTH-039, KEY-020, SSO-026…029, NFR-010…017 |
| NFR-07 | AUD-001…024, RET-005, NFR-018…020 |
| NFR-08 | AUD-006, NFR-021, ORG-023 [Later] |
| NFR-09 / NFR-10 | UI-018, UI-019, NFR-022, NFR-023 |
| NFR-11 | RET-001…015, EVT-018, NFR-024 |

---

## 7. Gaps, ambiguities and assumptions

| # | Gap / ambiguity | Tests affected | Suggested resolution |
|---|-----------------|----------------|----------------------|
| G-01 | Common has no `UnauthorizedException`; 401 mapping for unauthenticated/invalid key is not specified. | ORG-017, KEY-009…011, AUTH-008 | Add 401 mapping to common §3.6. |
| G-02 | No REST endpoint for accepting an invite (setting the first password) is listed in §7.1. | USR-003 | Add `POST /auth/invite/accept` or document reuse of password-reset confirm. |
| G-03 | Email is unique **per org**, but B3 says one org per user and login is by email only. Same email in two orgs makes `/auth/login` ambiguous. | ORG-022, USR-036 | Make login email globally unique, or add org selection. |
| G-04 | Case sensitivity of emails (invite, `findByEmail`, `provisionPagedUser`, login) and team names not specified. | USR-019, DIR-022, PAGE-034, AUTH-036, TEAM-022 | Specify case-insensitive comparison. |
| G-05 | No max lengths for org/user/team/key names, or audit payload size. | ORG-019, USR-038, AUD-020 | Define limits. |
| G-06 | `/auth/sso/{orgSlug}/start` uses an `orgSlug` that is not an Organisation attribute. | SSO-005 | Add `slug` to Organisation. |
| G-07 | `POST /orgs` request body is not defined. | ORG-001 | Define payload (org name, creator name, email, password). |
| G-08 | Response status for `PUT /org/plan` (accepted pending provider) not stated (200 vs 202). | PLAN-007 | State 202. |
| G-10 | Allowed transitions not listed for: deactivate already-DEACTIVATED, reactivate ACTIVE, deactivate INVITED (cancel invite), role change on DEACTIVATED. | USR-042, USR-043, SEAT-029, SEAT-038 | Complete the User state machine. |
| G-11 | No optimistic locking/versioning specified for concurrent edits. | USR-044 | Add `version` / ETag. |
| G-12 | Team create body has `leadIds` but no `memberIds`, contradicting "leads must be members"; behaviour when `PUT members` drops a lead unspecified. | TEAM-012, TEAM-018 | Allow `memberIds` on create; auto-remove leads/contacts or reject. |
| G-13 | Removing a user from their `primaryTeamId` team: clear or reject unspecified. | TEAM-023 | Clear `primaryTeamId`. |
| G-14 | Whether archived teams can be edited or unarchived is not stated. | TEAM-028 | Specify read-only and whether unarchive exists. |
| G-15 | D1 fallback when escalation contacts are set but none is ACTIVE. | DIR-018 | Fall back to leads, then members. |
| G-16 | Whether anonymised users appear in `Directory.search`. | DIR-024 | Exclude them. |
| G-17 | Whether ADMIN-role API keys may call Admin endpoints (e.g. create keys, change roles). | RBAC-024 | Specify allowed or restrict. |
| G-18 | `AccessPolicy` behaviour for `SystemActor`. | RBAC-027 | Define. |
| G-19 | Exact trigger for `SeatThresholdReached` (reaching vs exceeding, once vs every time). | SEAT-014, SEAT-015 | Define. |
| G-20 | On FREE with > 5 used (after S11), whether Responder→Admin swaps are allowed. | SEAT-031 | Allow (count unchanged). |
| G-21 | Quantity passed to `requestSeatQuantity` under concurrent acknowledged changes. | SEAT-034 | Always pass current `used`. |
| G-22 | `PUT /org/plan {FREE}` on an already-FREE org. | PLAN-025 | 409 or no-op. |
| G-23 | `SubscriptionSync` ordering by `effectiveAt` not specified ("idempotent" only). | PLAN-028 | Ignore updates older than the last applied. |
| G-24 | Provider lowering `purchasedSeats` below `used`. | PLAN-030 | Keep users, warn admins. |
| G-25 | Effect of downgrade on `auditRetentionDays` > 365. | PLAN-031 | Keep value, apply 365 while FREE. |
| G-26 | Whether `grantedAt` and the S6 month use `pagedAt` or the clock. | PAGE-029 | Use `pagedAt`. |
| G-27 | Re-grant after ENDED, and `endPagedParticipation` with no grant. | PAGE-031, PAGE-032 | Re-open; no-op. |
| G-28 | Grant / provisioning for DEACTIVATED users. | PAGE-033, PAGE-040 | Specify (likely reject and tell the caller). |
| G-29 | Blank `displayName` in `provisionPagedUser`. | PAGE-039 | Fallback to email local part. |
| G-30 | Status code when an Admin tries `DELETE /auth/totp`. | AUTH-017 | 403. |
| G-31 | Password-reset and invite link expiry not specified (only login links: 15 min). | AUTH-027 | Define expiry. |
| G-32 | Rate-limit and lockout thresholds/durations (`failedAttempts`, `lockedUntil`) not specified. | AUTH-028, AUTH-029, KEY-021, NFR-016 | Define numbers. |
| G-33 | Whether a link is valid at exactly `expiresAt`. | AUTH-031 | Exclusive. |
| G-34 | TOTP step tolerance and replay; SAML clock skew. | AUTH-032, SSO-047 | ±1 step, no replay; ≤ 60 s skew. |
| G-35 | Whether requesting a new login link invalidates earlier ones. | AUTH-035 | Specify. |
| G-36 | After a provisional user is converted, does `source` change and how do they get a password? | USR-016, AUTH-038 | Send invite; set `source=MANUAL`. |
| G-37 | `expiresAt` in the past at key creation. | KEY-016 | Reject. |
| G-38 | Keys created by a later-deactivated Admin. | KEY-022 | Specify. |
| G-39 | User in several mapped groups (S10). | SSO-038 | Highest role wins. |
| G-40 | SCIM create for an email that already exists (manual user). | SSO-039 | Link existing user. |
| G-41 | SCIM deactivation of the last ACTIVE Admin vs S9. | SSO-040 | Enforce S9 and notify admins. |
| G-42 | After downgrade, is `SsoConfig.enforced` still enforced while `SSO_SCIM` is off? | SSO-044 | Not enforced; local login allowed. |
| G-43 | Provisional login links when SSO is enforced. | SSO-046 | Allow (S5 never block a response). |
| G-44 | `AuditEvent` dedupe by `eventId` and handling of unknown org are not specified. | AUD-017, EVT-027, EVT-029 | Dedupe on `eventId`. |
| G-45 | Audit list order: `occurredAt` vs `recordedAt`; filter field for `from`/`to`. | AUD-018, AUD-023, EVT-028 | Specify. |
| G-46 | Anonymising a user who is a team lead / escalation contact. | ANON-014 | Remove from leads/contacts. |
| G-47 | Error code for audit > 365 on FREE (400 vs 403 `PLAN_REQUIRED`). | RET-008 | 403 `PLAN_REQUIRED`. |
| G-48 | Purge boundary (exactly N days) and verifying the chain after older entries are purged (needs a stored anchor hash). | RET-005, RET-012 | Strictly older; keep a checkpoint hash. |
| G-49 | Default `auditRetentionDays` for a new org is not stated (only "≥ 365"). | RET-001 | Default 365. |
| G-50 | `AdminNotifier` digest cadence (daily? weekly?) for S6 is not defined. | PAGE-011 | Define cadence. |
| G-51 | Seat warnings and the seats page are v1, yet `SEAT_LIMIT_FREE` and the upgrade prompt are MVP (AC2); which UI shows the prompt in MVP is unclear. | UI-004 | Show `UpgradePrompt` in the invite / role dialogs in MVP. |
