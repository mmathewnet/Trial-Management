# 003 Authentication: Keycloak realms (v1) — Test specification

**Spec:** [spec.md](spec.md) · **Plan:** [plan.md](plan.md) · **Tasks:** [tasks.md](tasks.md)
**Status:** Approved 19 Dec 2026 · **Date:** 2026-12-19

Every automated test for the v1 scope of spec 003, written before the code (constitution 7.1). Each v1 acceptance criterion has one acceptance test, numbered after it (TS-003-01, -02, -06); v2 criteria (AC-003-3, -4, -5, -7) get their tests with v2.

---

## 1. Test levels and tools

As specs 001 and 002: unit, integration and API tests with Spring Boot Test, real PostgreSQL and real Keycloak (Testcontainers), architecture tests (ArchUnit). No mocks for Keycloak or PostgreSQL in any test touching identity or isolation (constitution 7.4).

## 2. Test environment and fixtures

- **Keycloak** (`KeycloakTestServer`): the existing container and `platform` realm, plus a confidential client `cp-identity` in `master` with only the role `create-realm`, created at start like the production bootstrap script (plan D2).
- **Mailpit** container (one per JVM) as the SMTP server of tenant realms; tests read messages through its HTTP API (plan D4).
- **Tenant fixture:** tenants provisioned through the real provisioning job (worker on) or the identity steps run directly.
- **Realm snapshot helper:** a realm read through the Admin API (settings, clients, client scopes and mappers, roles, users and their roles) for comparing runs.
- Test classes delete the tenant realms they created (as Keycloak admin) and, as in spec 002, drop tenant schemas and roles.
- Worker-enabled test classes close their Spring context after the class (spec 002 T09).
- The invite is sent after the tenant becomes `ACTIVE`, so provisioning tests wait for the job's `SUCCEEDED`, not only for `ACTIVE` (T04). Tests that provision delete tenant realms and empty Mailpit before they start.

## 3. Naming and conventions

As specs 001 and 002; test ids `TS-003-nn` in `@DisplayName`.

---

## 4. Acceptance tests

### TS-003-01 · AC-003-1 · A provisioned tenant has its realm, client, role and an invited admin
- **Level:** Integration (worker on)
- **Given** a tenant created through the API
- **When** provisioning completes
- **Then** realm `t-<slug>` exists and matches template v1 (password policy, brute-force protection, access token 5 min, SSO idle 30 min, registration off); client `data-plane-web` is public, standard flow only, PKCE S256 required, redirect URI `https://<slug>.<tenant-domain>/*`; client scope `tenant` maps `tenant_id` and `tenant_slug` to this tenant and realm roles to `roles`; role `tenant-admin` exists; a user with the first admin's email has `tenant-admin` and the required action `UPDATE_PASSWORD`; exactly one invite email to that address is in Mailpit, with a link valid for 72 hours; `tenant_identity` has template version 1 and `invite_sent_at`; the provisioning step `identity` is `SUCCEEDED` (no longer `SKIPPED`).
- Spec 002's TS-002-01 is re-run and now expects the realm and invite too (plan 002 D1).

### TS-003-02 · AC-003-2 · A token from tenant A is refused for tenant B
- **Level:** Integration (stub data plane with `TenantTokenVerifier`, control plane)
- **Given** two provisioned tenants A and B, each with a user who has signed in (test-only password login client in each realm)
- **Then** A's token on B's subdomain in the stub data plane → 401 and nothing returned; A's token on A's subdomain → passes; A's token on any Platform API endpoint → 403 (spec 001 TS-001-32 with a provisioned realm).

### TS-003-06 · AC-003-6 · A suspended tenant's realm stays enabled
- **Level:** End-to-end (worker on, stub data plane)
- **Given** a provisioned tenant with a signed-in user
- **When** a Platform admin suspends the tenant
- **Then** within 60 s data-plane writes get 403 `tenant-suspended` and reads pass; the realm is still enabled; a new sign-in and a token refresh work; after reactivation writes work again.

---

## 5. Functional tests

| Id | Covers | Level | Test |
| --- | --- | --- | --- |
| TS-003-10 | D5 | Integration | Running step `identity` twice leaves the realm snapshot and `tenant_identity` unchanged |
| TS-003-11 | D5 | Integration | Running step `activate` twice sends one invite only |
| TS-003-12 | D5 | Integration | An existing realm that differs from the template (a setting changed by hand) is brought back to the template by step `identity` |
| TS-003-13 | FR-003-3 | Integration | A token of the first admin (after setting a password through the invite link) carries `tenant_id`, `tenant_slug`, `roles = ["tenant-admin"]`, issuer `…/realms/t-<slug>`, lifetime 5 minutes |
| TS-003-14 | D6 | API | `POST …/identity:repair` on a tenant provisioned without identity (realm deleted) recreates the realm; the invite is resent only if the admin never set a password |
| TS-003-15 | D6 | API | Repair of a `REQUESTED`, `PROVISIONING` or `FAILED` tenant → 409 `invalid-transition`; while another job runs → 409 `job-in-progress` |
| TS-003-16 | D12 | API | `GET …/identity` shows template version, realm status and invite status; no realm name, email or Keycloak URL |
| TS-003-17 | D12 | API | `POST …/users/{userId}:reset-credentials` sends a reset email (Mailpit); unknown user → 404 |
| TS-003-18 | D4 | Integration | If Mailpit is down, step `activate` fails and retries (spec 002 retry policy); the tenant is not left with `invite_sent_at` set |
| TS-003-19 | Audit | Integration | Realm create and update, invite, repair and reset-credentials each write one audit event; no email in clear text |

## 6. Security tests

| Id | Test |
| --- | --- |
| TS-003-30 | `cp-identity` can create a realm and manage realms it created, but cannot read the settings of, or change, the `platform` or `master` realm: users, clients and changes → 403. Keycloak still answers `GET /admin/realms/platform` with a minimal summary (name, display name, a few flags), which the test checks contains no configuration (found in T01) |
| TS-003-31 | Trusted issuers (D7): a token from a realm `t-<slug>` whose tenant does not exist, or is `REQUESTED`, `PROVISIONING` or `FAILED`, gets 401 from the control plane; a `SUSPENDED` tenant's token is accepted for authentication |
| TS-003-32 | `TenantTokenVerifier` (D8): wrong signature, expired token, unknown issuer, issuer of another Keycloak, and `tenant_id` not matching the subdomain all → 401 |
| TS-003-33 | Tenant realm settings: registration off, implicit flow off, direct grants off on `data-plane-web`, PKCE required, no wildcard redirect beyond the tenant's own subdomain |
| TS-003-34 | Operators (D9): a new operator must configure TOTP; after that a password-only browser sign-in is refused; direct grants are off on operator clients in the production realm file |
| TS-003-35 | Machine clients (D10): the client-secret rotation policy (90 days) is present in the `platform` realm file and active in the test Keycloak |
| TS-003-36 | No `cp-identity` secret, SMTP password or Keycloak admin password in logs, API responses or the database (log scan extended) |
| TS-003-37 | Permission matrix for the 003 endpoints: Platform admin all; Platform support `GET …/identity` only; machine clients and tenant tokens → 403 |

## 7. Architecture tests

| Id | Test |
| --- | --- |
| TS-003-50 | Only `identity.infrastructure` calls the Keycloak Admin API |
| TS-003-51 | `shared` does not depend on `tenant` (the trusted-realm lookup is an interface, D7) |
| TS-003-52 | `libs/tenant-directory-client` still has no database access and no Spring dependency |

## 8. Observability tests

| Id | Test |
| --- | --- |
| TS-003-40 | Each Keycloak admin call emits a span with method and path template, no realm name; `cp_identity_calls_total{operation,result}` and `cp_identity_invites_total{result}` change as expected |

## 9. Traceability

| Acceptance criterion | Acceptance test | Supporting tests |
| --- | --- | --- |
| AC-003-1 | TS-003-01 | TS-003-10 … 13, 18, 19, 33 |
| AC-003-2 | TS-003-02 | TS-003-31, 32 |
| AC-003-6 | TS-003-06 | — |
