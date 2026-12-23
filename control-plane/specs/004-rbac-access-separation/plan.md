# 004 RBAC and access separation (v1) — Plan

**Spec:** [spec.md](spec.md) · **Tests:** test-spec.md (after this plan is approved) · **Tasks:** tasks.md (after this plan is approved)
**Status:** Draft for review · **Date:** 2026-12-23
**Governing documents:** constitution (000, Articles 1.2, 2.3, 2.4, 3.3, 4.1, 4.4), ADR-004, ADR-009, ADR-011; plans 001 (permissions, section 8; locks; masking D2), 003 (D2 Keycloak admin access, D3 realm template, D4 invites, D8 `TenantTokenVerifier`) and 010 (D9 operators screen)

This plan covers the whole of spec 004, which is all v1 (decided 19 Dec 2026): FR-004-1 to FR-004-7, AC-004-1 to AC-004-6. The tenant user API ships without screens; the Tenant Admin Portal comes in v2 (spec 010). The plan adds no new requirements. Where the spec is silent, the point is listed in section 1 with a proposed default.

**Already done in earlier specs:** the `@RequiresPermission` annotation, the run-time interceptor and the build-time check (TS-001-53, which covers AC-004-5); the role-to-permission map for the `platform` realm; Platform API paths that accept only `platform` tokens (TS-001-32); the realm role `tenant-admin` and the flat `roles` claim in tenant tokens (plan 003 D3).

---

## 1. Decisions (for review)

| # | Question | Proposed default | Source |
| --- | --- | --- | --- |
| D1 | **Permissions to add** (FR-004-1). | Four new permissions: `tenant.users:read` and `tenant.users:write` (role `tenant-admin`, tenant realms only), and `operators:read` and `operators:write` (role `platform-admin` only). `PermissionMap` gets one role map **per realm kind**. A `platform` token is looked up only in the platform map; a tenant token only in the tenant map, using its `roles` claim. A role named `tenant-admin` in `platform` therefore grants nothing, and neither does `platform-admin` in a tenant realm. Machine-client scopes never grant tenant permissions. `self:read` (`GET /me`) stays platform-only. | FR-004-1, constitution 2.4 |
| D2 | **Which realm may call which paths** (FR-004-3). | Every path under `/api/v1/` belongs to exactly one realm group. **Platform:** `/tenants/**`, `/jobs/**`, `/migrations/**`, `/platform/**`, `/me`, and `/internal/**`. **Tenant:** `/tenant/**`. A valid token from the other group gets 403. An architecture test fails the build if a controller path falls in neither group. This extends TS-001-53 next to AC-004-5. | FR-004-3, AC-004-2 |
| D3 | **Tenant context for the Tenant API** (constitution 1.2: resolved from the token *and* the subdomain, which must agree). | The tenant comes from the token's issuer realm `t-<slug>`, looked up in the registry through the existing `TenantRealmTrust` (only `ACTIVE` or `SUSPENDED`). Two checks follow: the `tenant_id` claim must equal that tenant's id, and the request's `Host` must be `<slug>.<CP_TENANT_DOMAIN>`. Any mismatch returns **403**: the token is valid, but not for this tenant. The Tenant API is reached at `https://<slug>.cip.com/api/v1/tenant/...` through the ingress (spec 007), and the service is reachable only through the ingress (network policy), so `Host` is trusted. Locally and in tests, `CP_TENANT_DOMAIN=cip.localhost`. The context is resolved once per request into a request-scoped `TenantContext`. Tenant API paths carry **no tenant id**, and the body is never read for one. *Note:* the data-plane verifier answers 401 for the same mismatch (plan 003, TS-003-32). The control plane answers 403 because the token has already been authenticated. | Constitution 1.2, FR-004-3 |
| D4 | **Keycloak access for tenant users.** | Reuse `cp-identity` (plan 003 D2). Keycloak made it the administrator of every tenant realm it created. No new credential. Tenants provisioned before spec 003 get their realm from `:repair` (plan 003 D6). | Least privilege |
| D5 | **Keycloak access for operators** (`/api/v1/platform/operators`). Plan 010 D9 kept operator management in Keycloak's console to avoid a second credential, but spec 004's API table includes it. | A second master-realm user, **`cp-operators`**, with only the client roles `query-users`, `view-users` and `manage-users` of `platform-realm`. Like `cp-identity`, it signs in through `admin-cli`: Keycloak 26 refuses client-credentials tokens on its Admin API (plan 003 D2). Secret from Vault (local: `.env`), created by the same bootstrap script. It has no access to tenant realms, clients, realm settings or `master`. T01 verifies this on a real Keycloak, including which roles it can map. `cp-identity` keeps no access to `platform`. | FR-004-1 (manage operators), constitution 4.3 |
| D6 | **Tenant user API in detail** (spec API table). | **`GET /tenant/users`:** `id`, `email`, `firstName`, `lastName`, `enabled`, `tenantAdmin`, `invitePending` (the user has not yet set a password), `createdAt`. Optional `query` is a Keycloak prefix search on username, email or name, at most 200 characters. Cursor paging `page[size]` (default 25, max 100) / `page[after]` as in plan 001 D5; the cursor wraps Keycloak's offset. **`POST /tenant/users`:** `{email, firstName?, lastName?, tenantAdmin=false}` with `Idempotency-Key` (existing mechanism). Creates the user (username = email, as plan 003 D4) and sends the execute-actions email (`UPDATE_PASSWORD`, 72 h, redirect to `data-plane-web`). Returns 201 with the user; an email already in the realm returns 409 `user-exists`. **`PUT /tenant/users/{id}/roles`:** `{tenantAdmin: true|false}` → 200 with the user. **`POST /tenant/users/{id}:disable`:** disables the user and ends their sessions → 200 with the user. A request that changes nothing (already admin, already disabled) returns 200 and writes no audit event. An unknown id returns 404. | Spec API, FR-004-5, FR-004-6 |
| D7 | **Endpoints the spec does not list:** re-enable a user, delete a user, resend an invite, edit a profile, change an operator's role, disable an operator. | **Not in v1**, to stay with the spec's API table. Consequences: a user disabled by mistake cannot be re-enabled through the API, and operator role changes and disabling stay in Keycloak's admin console (as plan 010 D9). Those console changes are not in our audit log until Keycloak events arrive (spec 009 v2). **Please confirm**, or approve adding `POST /tenant/users/{id}:enable` (small; same rules as `:disable`). | Spec API table |
| D8 | **Last Tenant admin** (FR-004-5, AC-004-4). | An *active* Tenant admin is an **enabled** user with `tenant-admin`; a pending invite counts. Before revoking `tenant-admin` from an admin, or disabling one, the service opens a control-database transaction and takes the tenant's advisory lock (the same `pg_advisory_xact_lock` on the tenant id that status changes use; constitution 3.3). It then counts the enabled members of `tenant-admin` in Keycloak. If this user is the last one, it refuses with **409 `last-tenant-admin`** (audited as `DENIED`). Otherwise it makes the Keycloak change and writes the audit event, then commits. The lock serialises concurrent demotions, so two admins demoting each other cannot leave none. Changes made directly in Keycloak bypass the rule; nobody administers tenant realms that way in v1. | FR-004-5, AC-004-4 |
| D9 | **When role changes take effect** (FR-004-6). | A grant takes effect at the user's next token refresh (access tokens last 5 minutes; plan 003 D3). A revoke of `tenant-admin`, and a disable, also call Keycloak's user logout, which ends every session and invalidates refresh tokens immediately. An access token already issued stays valid until it expires (at most 5 minutes). The spec accepts this ("next token refresh, max 5 minutes"). Asking Keycloak on every request was rejected: it costs latency and adds load on Keycloak for a 5-minute window. | FR-004-6 |
| D10 | **Suspended tenants** (spec 001 FR-001-5: read-only for all users). | Tenant API writes for a `SUSPENDED` tenant return **403 `tenant-suspended`**, the same problem type the data plane uses (`TenantStatusFilter`). Reads still work. | FR-001-5 |
| D11 | **Operators API in detail.** | **`GET /platform/operators`** (`operators:read`): `id`, `email`, `firstName`, `lastName`, `enabled`, `roles` (known platform roles only), `createdAt`; same paging as D6. Service-account users of machine clients are excluded. **`POST /platform/operators`** (`operators:write`): `{email, firstName?, lastName?, role: platform-admin \| platform-support}` with `Idempotency-Key`. Creates the user with that role and sends the execute-actions email (`UPDATE_PASSWORD`, 72 h, redirect to `admin-console`). TOTP is already forced at first sign-in (plan 003 D9). An existing email returns 409 `user-exists`. Both permissions belong to Platform admin only; Platform support and machine clients get 403. | Spec API, role catalogue |
| D12 | **Console screens.** | **None in 004.** The Admin Console's operator screen stays as plan 010 D9 left it. An operators list and invite screen can follow as a small change to spec 010 once this API exists. Tenant user screens are the Tenant Admin Portal (v2). | Spec v1 scope |
| D13 | **Audit** (FR-004-7, AC-004-6; constitution 4.1). | Actions: `tenant.user.invite`, `tenant.user.role.grant`, `tenant.user.role.revoke`, `tenant.user.disable`, `operator.invite` (records the granted role). Each event records the actor (`user:<id>` and realm), the tenant (none for operators), target `user:<keycloak id>`, before and after (`{"tenantAdmin":false}` → `{"tenantAdmin":true}`, or `{"enabled":true}` → `{"enabled":false}`), the result and the request id. **No email or name in audit events or logs**; the target is the Keycloak id only. Refusals (409 last admin, 403 suspended) are recorded as `DENIED`; Keycloak failures as `FAILED`. | FR-004-7, constitution 4.1, 4.4 |
| D14 | **Matrix test** (AC-004-1). | One table-driven test **discovers every endpoint** from Spring's handler mappings, with its method, path template, required permission and realm group. It calls each endpoint as each caller: `platform-admin`, `platform-support`, `crm-writer`, `crm-reader`, `dp-service`, Tenant admin of A, a plain user of A (no role), and Tenant admin of B on A's subdomain. Tokens are real, from Keycloak in Testcontainers. Expected outcome = realm group (D2) + `PermissionMap`. Allowed calls must not return 401 or 403; all others must return 403. A new endpoint is in the matrix automatically, so it cannot be missed. It replaces `PermissionMatrixTest`, `JobPermissionMatrixTest` and `IdentityPermissionMatrixTest`; `ConsolePermissionMatrixTest` (the BFF) stays. | AC-004-1, AC-004-2 |
| D15 | **Platform token at a data-plane endpoint** (AC-004-3 expects 403). The data plane does not exist yet, and `TenantTokenVerifier` answers **401** for a `platform` token (TS-003-32). | Change the verifier: a token whose issuer is the `platform` realm is checked against `platform`'s keys. If valid, it is refused with **403** (new `WrongRealmTokenException`, answered by `TenantTokenFilter`); if not valid, 401. Tested with a stub data-plane endpoint, as in spec 003. This changes one expectation in the approved test spec 003 (TS-003-32, the platform case: 401 → 403). **Please approve** that change together with this plan. | AC-004-3, FR-004-3 |

---

## 2. Scope

**In:** the four permissions and per-realm role maps (D1); realm groups for every `/api/v1` path, enforced at run time and by an architecture test (D2); `TenantContext` from token and `Host` (D3); the tenant user API (D6) with the last-admin rule (D8), session revocation (D9) and the suspension check (D10); the operators API (D11) with the `cp-operators` Keycloak user (D5); audit events (D13); the endpoint matrix test (D14); `TenantTokenVerifier` refusing platform tokens with 403 (D15).

**Not in 004 v1:** the endpoints of D7; console screens (D12); custom roles, per-record permissions, support impersonation, cross-tenant delegated admin (spec "Out of scope"); application roles such as member, read-only or study roles (data plane, ADR-004); Keycloak admin events in the audit log (spec 009 v2).

---

## 3. Architecture

| Module | Owns in 004 |
| --- | --- |
| `shared.security` | `Permission` (4 new), per-realm `PermissionMap`, realm groups in `SecurityConfig` (D2), `TenantContext` and its resolver (D3) |
| `identity` | `TenantUserService` and `OperatorService` (application); tenant user and operator calls in the Keycloak admin adapter; a second admin login for `cp-operators` (infrastructure); `TenantUserController` (`/api/v1/tenant/users`) and `OperatorController` (`/api/v1/platform/operators`) |
| `tenant` | The existing advisory lock, exposed to `identity` through an application interface (no direct repository access across modules) |
| `audit` | Unchanged; called with the new actions |
| `libs/tenant-directory-client` | `TenantTokenVerifier` and `TenantTokenFilter`: 403 for a valid `platform` token (D15) |

Request path for the Tenant API: bearer token → issuer resolved to a trusted tenant realm (existing) → permissions from the tenant role map (D1) → realm group check (D2) → `TenantContext` from realm, `tenant_id` claim and `Host` (D3) → `@RequiresPermission` → controller → `TenantUserService` (suspension check, lock, Keycloak, audit) → response.

---

## 4. Data model

No new tables and no changeset. Keycloak is the source of truth for users and their roles; the control database holds only the audit events and the existing lock. No personal data about tenant users or operators is stored in `control`.

---

## 5. Flows

**Invite a tenant user:** check the tenant is `ACTIVE` (otherwise 403 `tenant-suspended`) → idempotency key → create the user in `t-<slug>` (409 if the email exists) → add `tenant-admin` if asked → send the execute-actions email → audit `tenant.user.invite` (plus `tenant.user.role.grant` if admin) → 201.

**Grant or revoke Tenant admin:** suspension check → if nothing changes, 200 → for a revoke: lock the tenant, count enabled admins, refuse the last one with 409 → change the role mapping → for a revoke, log the user out (D9) → audit → 200.

**Disable a user:** suspension check → if already disabled, 200 → if the user is an admin: lock and count as above → disable → log out → audit → 200.

**Invite an operator:** create the user in `platform` with the role → execute-actions email → audit `operator.invite` → 201.

If Keycloak cannot be reached, the request returns 503 `service-unavailable` and the result is audited as `FAILED`. An invite that created the user but could not send the email returns 503; a retry with the same `Idempotency-Key` finds the user and sends the email again.

---

## 6. API

Paths are under `/api/v1`. Errors use RFC 9457 problem details (constitution 5.3). Every endpoint can return 401, 403 and 422.

| Method | Path | Permission | Realm | Success | Other errors |
| --- | --- | --- | --- | --- | --- |
| GET | `/tenant/users` | `tenant.users:read` | tenant | 200 `{items, page: {next}}` | — |
| POST | `/tenant/users` | `tenant.users:write` | tenant | 201 user | 403 `tenant-suspended`, 409 `user-exists`, 409 `request-in-progress` |
| PUT | `/tenant/users/{id}/roles` | `tenant.users:write` | tenant | 200 user | 403 `tenant-suspended`, 404, 409 `last-tenant-admin` |
| POST | `/tenant/users/{id}:disable` | `tenant.users:write` | tenant | 200 user | 403 `tenant-suspended`, 404, 409 `last-tenant-admin` |
| GET | `/platform/operators` | `operators:read` | platform | 200 `{items, page: {next}}` | — |
| POST | `/platform/operators` | `operators:write` | platform | 201 operator | 409 `user-exists`, 409 `request-in-progress` |

New problem types: `last-tenant-admin` (409), `user-exists` (409) and `tenant-suspended` (403, the same type as the data plane). All are documented in the OpenAPI 3.1 spec with request and response examples.

---

## 7. Security

- Realms stay separate (constitution 2.4): tenant tokens never reach Platform paths, platform tokens never reach Tenant paths, and roles are never read across realms (D1, D2).
- The tenant is taken only from the verified token and the trusted `Host`, and the two must agree (D3). There is no tenant id in Tenant API paths or bodies, so one tenant's admin cannot name another tenant.
- `cp-operators` gets the narrowest roles that work (D5). Its residual risk: `manage-users` lets it grant `platform-admin`. That is bounded by `operators:write` (Platform admin only), the audit log, and the secret held in Vault.
- Personal data: emails and names appear only in Tenant API responses to that tenant's admins and in operator responses to Platform admins. They are never in logs, metric labels, error details or audit events (D13; constitution 4.4).
- Input: bean validation, the 16 KB body limit and unknown properties rejected, as everywhere else (plan 001). `query` is passed to Keycloak as a parameter, never built into a URL path.

---

## 8. Observability

Spans `tenant.users.<action>` and `operators.<action>`, with the existing Keycloak admin-call spans beneath them. Metric `cp_user_admin_total{area=tenant|platform, action, result}`; tenant id only through the existing `TenantTelemetry` span attribute, never a user id or email as a label. Structured logs carry the request id and the Keycloak user id, never an email. Covered by the log scan for personal data (AC-008-2).

---

## 9. Testing approach (detailed in test-spec.md)

- Real Keycloak and Postgres (Testcontainers, the existing `KeycloakTestServer` and Mailpit); tenant realms created by provisioning, not by hand (constitution 7.4).
- **AC-004-1:** the discovered endpoint matrix (D14).
- **AC-004-2:** a Tenant admin token on every Platform path → 403. This is part of the matrix and also a named test.
- **AC-004-3:** a valid `platform` token on a stub data-plane endpoint behind `TenantTokenFilter` → 403; a forged one → 401 (D15).
- **AC-004-4:** demote the last admin → 409; disable the last admin → 409; two admins demote each other concurrently → exactly one succeeds and one admin remains; a pending-invite admin counts.
- **AC-004-5:** existing TS-001-53, extended with the realm-group check (D2).
- **AC-004-6:** every grant, revoke, disable and invite writes exactly one audit event with actor and target; no email in it.
- Also: tenant A's admin on tenant B's subdomain → 403; a token whose `tenant_id` disagrees with its realm → 403; a suspended tenant's writes → 403 and reads → 200; a revoked admin's refresh token fails at once (D9); the idempotent invite retry; `cp-operators` refused on a tenant realm and on `platform` realm settings.

---

## 10. Dependencies (root §10.7)

No new dependency. Keycloak Admin REST calls use the existing JDK HTTP client adapter (plan 003 D2).

---

## 11. Risks

| Risk | Impact | Mitigation |
| --- | --- | --- |
| `cp-operators` secret leaked | Attacker creates operators, including Platform admins | Narrowest roles (D5); Vault; rotation; every invite audited; the release checklist reviews operators |
| A revoked admin's access token works up to 5 minutes | Short window with old rights | Sessions and refresh tokens end immediately (D9); access token lifetime stays 5 minutes |
| Keycloak role changes made outside the API | Last-admin rule bypassed; changes missing from the audit log | Nobody administers tenant realms by hand in v1; Keycloak events in the audit log come with spec 009 v2 |
| `Host` trusted while the service is reachable without the ingress | Tenant check bypassed | Network policy: the API is reachable only through the ingress; the `Host` check runs together with the realm and `tenant_id` checks, never alone |
| Offset paging over Keycloak shifts when users are added | A user shown twice or skipped across pages | Acceptable for admin lists; documented in the OpenAPI description |

---

## 12. Traceability

| Requirement | Plan section |
| --- | --- |
| FR-004-1 | 1 (D1, D5) |
| FR-004-2 | Done (TS-001-53); 1 (D2) |
| FR-004-3 | 1 (D2, D3, D15), 3 |
| FR-004-4 | 1 (D1, D15); nothing in 004 grants tenant business data |
| FR-004-5 | 1 (D8), 5 |
| FR-004-6 | 1 (D9) |
| FR-004-7 | 1 (D13) |
| AC-004-1 | 1 (D14), 9 |
| AC-004-2 | 1 (D2, D14), 9 |
| AC-004-3 | 1 (D15), 9 |
| AC-004-4 | 1 (D8), 9 |
| AC-004-5 | Done (TS-001-53); extended in 9 |
| AC-004-6 | 1 (D13), 9 |
