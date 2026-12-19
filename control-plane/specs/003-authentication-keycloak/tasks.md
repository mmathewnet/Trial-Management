# 003 Authentication: Keycloak realms (v1) — Tasks

**Spec:** [spec.md](spec.md) · **Plan:** [plan.md](plan.md) · **Tests:** [test-spec.md](test-spec.md)
**Status:** Approved 19 Dec 2026 · **Date:** 2026-12-19

Tasks run in order; each is a single pull request `003-Tnn: <title>`, tests first. Definition of done as for specs 001 and 002.

---

### T01 · Keycloak admin client and Mailpit
- Bootstrap of `cp-identity` (`master` realm, role `create-realm` only): local script next to `create-dev-login.sh`, the same setup in `KeycloakTestServer`; Mailpit in `local/docker-compose.yml` and as a test container; configuration `CP_KEYCLOAK_ADMIN_*`, `CP_SMTP_*`, tenant domain.
- **Tests:** TS-003-30.
- **AC:** none directly (plan D2, D4).

### T02 · Control schema `tenant_identity`
- Changeset `003-identity.sql` and grants (plan section 4).
- **Tests:** schema and grant tests in the style of spec 002 T01.
- **AC:** supports AC-003-1.

### T03 · Keycloak admin adapter and realm template
- `identity.infrastructure`: token for `cp-identity`, Admin REST calls (create or update realm, client, client scope with mappers, role, user, execute-actions email); `realm-template-v1.json` and its rendering (plan D3).
- **Tests:** TS-003-10, TS-003-12, TS-003-33, TS-003-50.
- **AC:** supports AC-003-1.

### T04 · Identity in provisioning
- Step `identity` and the invite in `activate` (plan D5); `tenant_identity`; audit; TS-002-01 updated to expect realm and invite.
- **Tests:** TS-003-01, TS-003-11, TS-003-13, TS-003-18, TS-003-19 (part).
- **AC:** **AC-003-1**; completes AC-002-1.

### T05 · Identity API and repair job
- `GET …/identity`, `POST …/identity:repair` (`IDENTITY` job), `POST …/users/{userId}:reset-credentials`; permission `identity:manage`.
- **Tests:** TS-003-14, TS-003-15, TS-003-16, TS-003-17, TS-003-19 (part).
- **AC:** none new (plan D6, D12).

### T06 · Trusted tenant realms
- Control plane trusts a tenant realm only for known `ACTIVE` or `SUSPENDED` tenants (cached 60 s), JWKS cached 10 minutes; lookup interface in `shared` (plan D7).
- **Tests:** TS-003-31, TS-003-51.
- **AC:** supports AC-003-2.

### T07 · Token verification for the data plane
- `TenantTokenVerifier` in `libs/tenant-directory-client` (plan D8); the stub data plane uses it.
- **Tests:** TS-003-02, TS-003-32, TS-003-52.
- **AC:** **AC-003-2**.

### T08 · Platform realm hardening
- TOTP required for operators, direct grants off for operator clients, client-secret rotation policy (plan D9, D10); test fixtures adjusted (test users without required actions, test-only password client).
- **Tests:** TS-003-34, TS-003-35.
- **AC:** none directly (FR-003-8, FR-003-9).

### T09 · Suspension, permissions, observability, OpenAPI
- AC-003-6 against a provisioned realm; permission matrix; spans and metrics; log scan for identity secrets; regenerated `openapi.yaml`.
- **Tests:** TS-003-06, TS-003-36, TS-003-37, TS-003-40.
- **AC:** **AC-003-6**.

---

## Coverage check

| Acceptance criterion | Task(s) |
| --- | --- |
| AC-003-1 | T03, T04 |
| AC-003-2 | T06, T07 |
| AC-003-6 | T09 |

Every test of the test spec is assigned to a task; TS-003-19 is split between T04 and T05.

## Not in these tasks

- v2: OIDC federation, `tenant_idp_configs`, `local_login_allowed`, client `tenant-portal`, realm drift job (AC-003-3, -4, -5, -7).
- The corporate identity provider for operators (OPEN-QUESTIONS 32; configuration once named).
- The 1,000-realm load test (ADR-011 release gate, on a release environment).
