# 003 Authentication: Keycloak realms (v1) — Plan

**Spec:** [spec.md](spec.md) · **Tests:** [test-spec.md](test-spec.md) · **Tasks:** [tasks.md](tasks.md)
**Status:** Decisions D1–D12 approved as proposed, 19 Dec 2026 (D1: corporate identity provider to be named later) · **Date:** 2026-12-19
**Governing documents:** constitution (000, Article 2), ADR-004, ADR-010, ADR-011, ADR-013; plans 001 (authentication, T07) and 002 (provisioning step `identity`, D1)

This plan covers the **v1 scope** of spec 003 only (decided 19 Dec 2026): FR-003-1, FR-003-2 (client `data-plane-web`), FR-003-3, FR-003-4, FR-003-8, FR-003-9; AC-003-1, AC-003-2, AC-003-6. Customers sign in with local Keycloak accounts. OIDC federation, the local-login switch, the `tenant-portal` client and the drift job are v2. It adds no new requirements; where the spec is silent or depends on something undecided, the point is in section 1 with a proposed default.

---

## 1. Decisions (approved 19 Dec 2026)

| # | Question | Proposed default | Source |
| --- | --- | --- | --- |
| D1 | **How operators sign in until the corporate identity provider is named** (OPEN-QUESTIONS 9 says "corporate IdP", but no provider is named). | v1: **local accounts in the `platform` realm with mandatory TOTP** (FR-003-8's MFA). When the provider is named, it is added as a Keycloak identity provider of the `platform` realm by configuration (realm file and Vault secret), with local accounts kept only for a break-glass operator. No control-plane code depends on which. **Please name the provider** (Entra ID, Okta, Google, other) so it can be added. | FR-003-8, OPEN-QUESTIONS 9 |
| D2 | **How the control plane administers Keycloak** with least privilege. | A dedicated user `cp-identity` in Keycloak's `master` realm with only the role `create-realm`, signing in through Keycloak's `admin-cli` client (changed in T01 from a service-account client: Keycloak 26 refuses client-credentials tokens on its Admin API even with full admin rights; verified on a throwaway Keycloak). Keycloak makes the creator of a realm its administrator, so `cp-identity` can manage the tenant realms it created and nothing else (no access to `platform` or `master` settings). Secret from Vault (local: `.env`); created by a bootstrap script like `local/db/bootstrap.sql`. Calls use the Keycloak Admin REST API through the JDK HTTP client and Jackson: **no Keycloak admin-client library** (it brings a JAX-RS stack; root §10.7). | FR-003-1, constitution 4.3 |
| D3 | **What a tenant realm contains** (FR-003-1, FR-003-2, FR-003-3). | A versioned realm template in the repo (`identity/realm-template-v1.json`), rendered per tenant: realm `t-<slug>`; password policy (12+ characters, not the username, not the email), brute-force protection, token lifetimes (access 5 min, SSO idle 30 min); MFA policy present but not required (OPEN-QUESTIONS 10); realm role `tenant-admin`; public client `data-plane-web` (PKCE S256 only, standard flow only, redirect URI `https://<slug>.<tenant-domain>/*`); a default client scope `tenant` with hard-coded claim mappers `tenant_id` and `tenant_slug` and a realm-role mapper to the flat claim `roles`; SMTP settings for invites. Registration, implicit flow and direct grants are off. The template version is stored per tenant in `control.tenant_identity` (spec data model). | FR-003-1 … 3 |
| D4 | **Invite of the first admin** (FR-003-2: one-time link, 72 hours). | Create the user with `first_admin_email` (email verified, username = email), give it `tenant-admin`, then Keycloak "execute actions" email with `UPDATE_PASSWORD` and lifespan 72 h, redirecting to `data-plane-web`. Keycloak sends the email through the realm's SMTP settings (from configuration: `CP_SMTP_*`). Local and test runs use a **Mailpit** container that captures email; tests read the invite from Mailpit's API. | FR-003-2, AC-003-1 |
| D5 | **Provisioning step 6** (plan 002 D1 left it `SKIPPED`). | Step `identity` creates or updates the realm from the template, the role, client and scope, the first admin, and records `tenant_identity`; the invite is sent by step `activate` once the tenant is `ACTIVE` (spec 002 step 8). Both idempotent: an existing realm is updated to the template, an existing user is reused, and an invite is sent only once (recorded in `tenant_identity.invite_sent_at`). | FR-002-1 steps 6 and 8, AC-002-1 |
| D6 | **Tenants provisioned before spec 003** (promised by plan 002 D1). | `POST /api/v1/tenants/{id}/identity:repair` (Platform admin) enqueues an `IDENTITY` job running the same two steps for one `ACTIVE` or `SUSPENDED` tenant. It also repairs a realm that drifted or was deleted. A one-off script calls it for every tenant without `tenant_identity`. | plan 002 D1 |
| D7 | **Trusted issuers in the control plane** (FR-003-4). T07 trusts any realm named like `t-<slug>` on our Keycloak. | Narrow it: a tenant realm is trusted only if the tenant exists and is `ACTIVE` or `SUSPENDED` (looked up through `tenant.application`, cached 60 s); otherwise 401. JWKS per realm cached 10 minutes. `shared` defines the lookup as an interface implemented by `tenant`, so `shared` does not depend on `tenant`. | FR-003-4, ADR-011 |
| D8 | **Token checks in the data plane** (FR-003-4, AC-003-2). The data plane does not exist yet. | Add `TenantTokenVerifier` to `libs/tenant-directory-client`: resolves the issuer `…/realms/t-<slug>` to a tenant through the directory (its 60 s cache), checks the signature against that realm's JWKS (cached 10 min), the expiry, and that `tenant_id` equals the tenant of the request's subdomain; any mismatch → 401. Adds one dependency to the library: `nimbus-jose-jwt` (already used by the service through Spring Security). | FR-003-4, AC-003-2, ADR-010 |
| D9 | **Operators' MFA** (FR-003-8). | `platform` realm: required action `CONFIGURE_TOTP` for every operator, OTP required in the browser flow; direct grants off for operator clients. The local development login (`cp-dev-login`, password grant) stays local-only and is never in the production realm file. | FR-003-8 |
| D10 | **Machine clients** (FR-003-9). | One service-account client per integration in the `platform` realm with only its scopes (as today: `crm-writer`, `crm-reader`, `dp-service`). Secret rotation: Keycloak's client-secret rotation policy with a 90-day expiry and an overlap period, configured in the realm file; secrets distributed through Vault. Alerting on expiry comes with spec 009 v2. | FR-003-9 |
| D11 | **Suspension** (AC-003-6, read-only). | Nothing in Keycloak changes on suspend or reactivate. AC-003-6 is tested again against a realm created by provisioning (spec 001 TS-001-03 used a hand-made realm). | AC-003-6, spec 001 FR-001-5 |
| D12 | **Endpoints from the spec's API table that are in v1.** | v1: `GET /api/v1/tenants/{id}/identity` (template version, realm status, invite status; no realm or schema names, plan 001 section 9) and `POST /api/v1/tenants/{id}/users/{userId}:reset-credentials` (operator sends a password-reset email). Plus `:repair` (D6). `PUT …/identity` (local-login switch) and the identity-provider endpoints are v2. Permissions: new `identity:read` (Platform admin and Platform support only) for `GET`, new `identity:manage` (Platform admin) for the others. *Changed in T09 (decided 20 Dec 2026): `GET` needed `tenant:read`, which the machine client `crm-reader` has; identity status is for operators only, as TS-003-37 states.* | spec 003 API, v1 scope |

---

## 2. Scope

**In:** realm template v1 and its rendering; Keycloak admin access through `cp-identity`; provisioning steps `identity` (realm, client, scope, role, first admin) and the invite in `activate`; `IDENTITY` repair job and endpoint; `tenant_identity`; trusted tenant realms narrowed to known tenants; `TenantTokenVerifier` in the client library; `platform` realm hardening (TOTP, client-secret rotation policy); identity and reset-credentials endpoints; Mailpit for local and test email.

**Not in 003 v1:** OIDC federation and `tenant_idp_configs`, `local_login_allowed`, client `tenant-portal`, realm drift job (all v2); the corporate identity provider itself (D1, configuration once named); the 1,000-realm load test (a release gate, ADR-011 — run on a release environment, not in the build).

---

## 3. Architecture

| Module | Owns in 003 |
| --- | --- |
| `identity` (new) | Realm template rendering, Keycloak admin client (`cp-identity`), `tenant_identity`, identity steps used by provisioning and by the `IDENTITY` job, identity API |
| `provisioning` | Step `identity` and the invite in `activate` now call `identity.application` instead of being skipped |
| `shared.security` | Trusted tenant realms through an interface (D7) |
| `libs/tenant-directory-client` | `TenantTokenVerifier` (D8) |

Keycloak admin calls: obtain a token for `cp-identity` (client credentials on `master`, cached until near expiry), then Admin REST calls. Every call is idempotent: `PUT` where Keycloak allows it, otherwise "look up, then create or update".

---

## 4. Data model (control track, changeset `003-identity.sql`)

```sql
CREATE TABLE control.tenant_identity (
  tenant_id              uuid PRIMARY KEY REFERENCES control.tenants(id),
  realm_template_version int          NOT NULL,
  first_admin_user_id    uuid,                         -- Keycloak user id
  invite_sent_at         timestamptz,
  created_at             timestamptz  NOT NULL,
  updated_at             timestamptz  NOT NULL
);
```

`realm_name` from the spec's data model is not repeated here: it is already `control.tenants.realm_name`. `local_login_allowed` comes with v2. `cp_app`: `SELECT, INSERT, UPDATE`; no `DELETE`.

---

## 5. Flows

**Provisioning** (spec 002, steps 6 and 8)

1. `identity`: render the template for the tenant → create the realm, or update it if it exists → ensure role, client scope `tenant` (claim values = this tenant's id and slug) and client `data-plane-web` → ensure the first admin user (by email) with `tenant-admin` → upsert `tenant_identity`.
2. `activate`: `markActive` → if `invite_sent_at` is empty, send the execute-actions email (72 h) and set `invite_sent_at`.

**Repair** (D6): the same two calls in an `IDENTITY` job; the invite is sent again only if the first admin has never set a password.

**Token checks**: control plane (D7) and data plane (D8) as in section 1. A token from realm A on tenant B's subdomain fails the `tenant_id` check (AC-003-2).

---

## 6. API

| Method | Path | Permission | Success | Errors |
| --- | --- | --- | --- | --- |
| GET | `/tenants/{id}/identity` | `tenant:read` | 200 `{templateVersion, realmStatus, inviteSentAt, firstAdminSetUp}` | 401, 403, 404 |
| POST | `/tenants/{id}/identity:repair` | `identity:manage` | 202 job | 401, 403, 404, 409 `job-in-progress`, 409 `invalid-transition` (tenant not `ACTIVE`/`SUSPENDED`) |
| POST | `/tenants/{id}/users/{userId}:reset-credentials` | `identity:manage` | 202 | 401, 403, 404 |

No realm name, Keycloak URL or user email in these responses beyond what plan 001 already shows.

---

## 7. Security

- `cp-identity` has `create-realm` only (D2); its secret, the SMTP password and the Keycloak admin password are never in the repo, logs or API.
- Tenant realms: no registration, no implicit flow, no direct grants, PKCE required, exact redirect URIs (D3).
- Trusted issuers narrowed to known `ACTIVE`/`SUSPENDED` tenants (D7); a deleted or unknown tenant's realm cannot authenticate.
- The invite email address is personal data: never logged; masked in audit (spec 001 D2).
- Audit: `identity.realm.create | update`, `identity.invite.send`, `identity.repair`, `identity.reset-credentials`.

---

## 8. Observability

Spans for each Keycloak admin call (`identity.keycloak` with the HTTP method and a path template, no realm name); metrics `cp_identity_calls_total{operation,result}`, `cp_identity_invites_total{result}`; Keycloak's own health is already checked (plan 001 section 11).

---

## 9. Testing approach (detailed in test-spec.md)

- Real Keycloak (Testcontainers, the existing `KeycloakTestServer`) with a `cp-identity` client created like in production, and a **Mailpit** container for invites. No mocks for Keycloak (constitution 7.4).
- AC-003-1: provision a tenant, then check the realm, client, scope, role and admin through the Admin API, and the invite in Mailpit; follow the link far enough to see it is valid.
- AC-003-2: tokens from two provisioned tenants' realms against the stub data plane with `TenantTokenVerifier` and against the control plane.
- AC-003-6: suspension of a provisioned tenant (spec 001 TS-001-03 again, with a real realm).
- Idempotency of the identity steps (run twice, compare realm export).
- The test runs register their containers once per JVM; memory stays within today's budget plus one small Mailpit container.

---

## 10. Dependencies (root §10.7)

| Dependency | Use | New? |
| --- | --- | --- |
| Keycloak Admin REST API | Realms, clients, users, emails | No library: JDK HTTP client + Jackson (D2) |
| `nimbus-jose-jwt` | `TenantTokenVerifier` in the client library (D8) | New to the library; already in the service through Spring Security |
| Mailpit (container image) | Captures email locally and in tests | New, test and local only |

---

## 11. Risks

| Risk | Impact | Mitigation |
| --- | --- | --- |
| Keycloak performance at many realms | Slow sign-in or admin calls | ADR-011 release gate: 1,000-realm load test before v1 release |
| `cp-identity` secret leaked | Attacker creates or changes tenant realms | `create-realm` only; Vault; rotation; audit of identity actions |
| Invite email not delivered | Tenant cannot start | `GET …/identity` shows invite status; `:repair` resends; alert on `cp_identity_invites_total{result="failed"}` |
| Corporate IdP still unnamed | Operators use local accounts with TOTP longer | D1: adding the provider is configuration only |

---

## 12. Traceability

| Requirement | Plan section |
| --- | --- |
| FR-003-1, FR-003-2, FR-003-3 | 1 (D3, D4, D5), 5 |
| FR-003-4 | 1 (D7, D8), 5 |
| FR-003-8 | 1 (D1, D9) |
| FR-003-9 | 1 (D10) |
| AC-003-1 | 5, 9 |
| AC-003-2 | 5, 9 |
| AC-003-6 | 1 (D11), 9 |
