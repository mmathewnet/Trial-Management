# 001 Tenant registry and lifecycle — Test specification

**Spec:** [spec.md](spec.md) · **Plan:** [plan.md](plan.md)
**Status:** Ready (decisions of 19 Dec 2026 applied) · **Date:** 2026-12-19

This document lists every automated test for spec 001, written before the code (constitution 7.1). Each acceptance criterion has exactly one acceptance test (TS-001-01 … 07); the other tests cover functional requirements, security and design rules from the plan.

---

## 1. Test levels and tools

| Level | What it proves | Runs against | Tools |
| --- | --- | --- | --- |
| Unit | Domain rules: slug, derived names, transitions | Plain Java, no Spring | JUnit 5, AssertJ |
| Integration | Repositories, transactions, locks, idempotency, grants | Real PostgreSQL 16+ (Testcontainers) | Spring Boot Test, Testcontainers |
| API | HTTP contract, status codes, problem details, authentication, authorization | Full service + real PostgreSQL + real Keycloak (Testcontainers) | Spring Boot Test, JDK `HttpClient`, Testcontainers (`GenericContainer` with the Keycloak image; no extra library) |
| End-to-end identity | Read-only suspension: sign-in still works, data-plane writes blocked, reads allowed | Real Keycloak + stub data-plane app using `tenant-directory-client` | Same, plus a test-only Spring app |
| Architecture | Module and layer boundaries | Compiled classes | ArchUnit |
| Performance | AC-001-1 latency | Dedicated environment | JUnit, tag `performance` |

No mocks for PostgreSQL or Keycloak in any test that touches identity or isolation (constitution 7.4). Mocks are allowed only in unit tests of the application layer.

## 2. Test environment and fixtures

- **PostgreSQL** container (16+), database `ctms`, Liquibase control track applied at start; roles `cp_migrator`, `cp_app`, `cp_provisioner` and `dp_app` created by the same bootstrap script as production (ADR-013); the service connects as `cp_app`.
- **Keycloak** container (`KeycloakTestServer`) importing the same realm file as the local environment, `local/keycloak/platform-realm.json`:
  - realm roles `platform-admin` and `platform-support`
  - clients `crm-writer` (scope `tenants:write`), `crm-reader` (scope `tenants:read`), `dp-service` (scope `directory:read`)
  - added through the admin API at start, with random passwords (no credential in the repository): users `pa-user` (role `platform-admin`) and `ps-user` (role `platform-support`), the public login client `cp-test`, and `cp-test-short-lived` (5 s tokens, for TS-001-31)
- **Tenant realm fixture**: for identity tests, realm `t-<slug>` with one user `member1` is created directly through the Keycloak admin API (realm creation belongs to spec 003).
- **Tenant fixture** helper `givenTenant(status)`: inserts a tenant in the requested status through the application service (not raw SQL), so history and audit rows are realistic.
- **Clock**: an injectable `Clock`; tests that wait for the 60 s window shorten the directory cache to 2 s and assert the configured production value separately (TS-001-21).
- Each test class uses a fresh schema state (Liquibase drop-all + update, or truncate between tests); tests do not depend on order.

## 3. Naming and conventions

- Test ids `TS-001-nn` appear in the test method's `@DisplayName`, e.g. `@DisplayName("TS-001-02 duplicate or reserved slug is refused and nothing is written")`.
- Acceptance tests live in `…/tenant/acceptance/`, tagged `acceptance`.
- Given / When / Then in the test body, one behaviour per test.
- "Nothing is written" is checked by counting rows in `tenants`, `tenant_status_history`, `jobs`, `audit_events` before and after.

---

## 4. Acceptance tests (one per acceptance criterion)

### TS-001-01 · AC-001-1 · Create returns REQUESTED and a job id
- **Level:** API
- **Given** a `crm-writer` token and a valid body
- **When** `POST /api/v1/tenants`
- **Then** 202; body has `tenantId`, `jobId`, `status = REQUESTED`; `Location` header points to the tenant; one `tenants` row in `REQUESTED`; one `PROVISION` job `QUEUED` for that tenant; derived names are `tenant_<slug with _>`, `<schema>_rw`, `t-<slug>`, `<slug>`.
- The 500 ms limit is measured by TS-001-60, not here (see plan risk on CI timing).

### TS-001-02 · AC-001-2 · Duplicate or reserved slug is refused, nothing written
- **Level:** API, parameterised
- **Cases:** existing slug → 409 `slug-taken`; each reserved slug (`platform`, `admin`, `api`, `www`, `app`, `control`, `public`, `keycloak`) → 422 `slug-reserved`
- **Then** row counts in all four tables are unchanged.

### TS-001-03 · AC-001-3 · Suspension makes the tenant read-only within 60 s
- **Level:** End-to-end identity
- **Given** an `ACTIVE` tenant with realm `t-<slug>`, user `member1` signed in (holds access and refresh tokens), and the stub data-plane app returning 200 for that user's `GET` and `POST` calls
- **When** a Platform admin suspends the tenant
- **Then**, polled until 60 s:
  - the stub data-plane `POST` (and `PUT`, `PATCH`, `DELETE`) returns 403 with problem type `tenant-suspended`
- **And** after that point:
  - the stub data-plane `GET` still returns 200
  - a new password sign-in for `member1` succeeds and refreshing `member1`'s refresh token succeeds
  - the realm is still enabled
- **And** tenant data rows are unchanged (row count and checksum of the tenant's `control` record apart from status and timestamps).

### TS-001-04 · AC-001-4 · Reactivation restores sign-in, data intact
- **Level:** End-to-end identity
- **Given** the tenant suspended as in TS-001-03
- **When** a Platform admin reactivates it
- **Then** within 60 s the stub data-plane `POST` returns 200 again, and the tenant record (except status and timestamps) equals its pre-suspension copy.

### TS-001-05 · AC-001-5 · Every disallowed transition returns 409, state unchanged
- **Level:** API, parameterised over every (status, action) pair not allowed by FR-001-3
- **Cases include:** suspend a `REQUESTED`, `PROVISIONING`, `FAILED` or already `SUSPENDED` tenant; reactivate a `REQUESTED`, `PROVISIONING`, `FAILED` or `ACTIVE` tenant
- **Then** 409 `invalid-transition` with the current status in the body; status, history and jobs unchanged; one audit event with `result = DENIED`.
- Internal transitions (`markActive` from `REQUESTED`, etc.) are covered by TS-001-15.

### TS-001-06 · AC-001-6 · Same Idempotency-Key twice creates one tenant
- **Level:** API
- **When** the same body is posted twice with the same key by the same caller
- **Then** both responses are 202 with identical bodies (same `tenantId`, `jobId`); exactly one tenant and one job exist.

### TS-001-07 · AC-001-7 · Every status change is in history and in the audit log
- **Level:** Integration
- **Given** a tenant driven through every allowed transition: create → `PROVISIONING` → `FAILED` → `PROVISIONING` → `ACTIVE` → `SUSPENDED` → `ACTIVE`
- **Then** history has 7 rows in order (including `NULL → REQUESTED`), each with from, to, actor, time (and reason for suspend/reactivate); `audit_events` has one matching event per change with actor, tenant, action, target, before, after, time and request id filled.

---

## 5. Functional tests

| Id | Requirement | Level | Test |
| --- | --- | --- | --- |
| TS-001-10 | FR-001-1 | Unit | Valid slugs accepted: `abc`, `acme-labs`, `a1-b2`, 31-character slug |
| TS-001-11 | FR-001-1 | Unit | Invalid slugs refused: 2 characters, 32 characters, uppercase, leading digit, leading `-`, trailing `-`, `--`, `_`, spaces, non-ASCII, empty |
| TS-001-12 | FR-001-1 | Unit | Derived names: `acme-labs` → `tenant_acme_labs`, `tenant_acme_labs_rw`, `t-acme-labs`, `acme-labs`; longest slug gives a 38-character schema and 41-character role, both matching the identifier rule |
| TS-001-13 | FR-001-1 | Integration | Database `CHECK` and `UNIQUE` constraints refuse a bad slug or duplicate derived name even if application validation is bypassed |
| TS-001-14 | FR-001-2 | Unit | Reserved list is case-insensitive and complete (all eight names) |
| TS-001-15 | FR-001-3 | Unit | Transition table: all 25 (from, to) pairs; exactly the 6 allowed pairs succeed |
| TS-001-16 | FR-001-8 | API | Same key, different body → 422 `idempotency-key-reused`; no second tenant |
| TS-001-17 | FR-001-8 | Integration | Two concurrent requests with the same key → one 202, the other 409 `request-in-progress` or the replayed 202; never two tenants |
| TS-001-18 | FR-001-8 | Integration | Key from caller A reused by caller B creates a separate tenant (keys are per caller); keys older than 24 h are deleted by the cleanup task |
| TS-001-19 | FR-001-4 | API | Create, then `GET /tenants/{id}` shows `currentJob` with the `PROVISION` job |
| TS-001-20 | — | — | Removed 19 Dec 2026: suspension no longer runs an identity job (open question 001-1). The id is not reused. |
| TS-001-21 | FR-001-5 | Unit | Production config sets the directory cache to at most 60 s |
| TS-001-22 | FR-001-7 | Integration | If the audit insert fails, the status change and history row roll back (one transaction) |
| TS-001-23 | Search | API | Search by slug prefix, name prefix (case-insensitive), exact admin email, and `status`; partial email does not match; cursor pagination returns every tenant once across pages |
| TS-001-24 | History | API | `GET /tenants/{id}/history` newest first; unknown id → 404 |
| TS-001-25 | Validation | API | Missing or too-long fields, bad email, unknown plan code, unknown JSON property, body over 16 KB → 422 / 413 with field-level problem details |
| TS-001-26 | Concurrency | Integration | Suspend and reactivate sent at the same moment for one tenant: the advisory lock serialises them; final state is consistent with history; no lost update |

## 6. Security tests (root `CLAUDE.md` §8.3–8.5)

| Id | Test |
| --- | --- |
| TS-001-30 | Every endpoint without a token → 401 problem details |
| TS-001-31 | Expired token, wrong signature, and token from an unknown issuer → 401 |
| TS-001-32 | Token from a tenant realm (`t-<slug>`, even a Tenant admin) on any `/api/v1/tenants/**` endpoint → 403 |
| TS-001-33 | Permission matrix for the 001 endpoints: Platform admin all; Platform support read only (suspend, reactivate, create → 403); `crm-writer` create only; `crm-reader` read only; `dp-service` directory only |
| TS-001-34 | Public tenant responses never contain `schemaName`, `dbRole` or `realmName`; list responses never contain the admin email |
| TS-001-35 | Error responses contain no stack trace, SQL, class name or internal hostname (checked on forced 500, 409, 422) |
| TS-001-36 | Injection payloads in slug, display name and search query (`'; DROP …`, `tenant_x; SET ROLE`, unicode look-alikes) are refused or treated as plain text; no SQL error |
| TS-001-37 | Malformed UUID and unknown UUID both return the same 404 |
| TS-001-38 | Log scan over the full test run finds no admin email in clear text and no token (spec 008 AC-008-2) |
| TS-001-39 | Directory API rejects end-user tokens (even Platform admin) → 403; accepts only `directory:read` |

## 7. Boundary and isolation tests

| Id | Test |
| --- | --- |
| TS-001-40 | `cp_app` cannot run DDL in `control` (`CREATE TABLE`, `ALTER TABLE`) → refused |
| TS-001-41 | `cp_app` cannot `UPDATE` or `DELETE` `audit_events` or `tenant_status_history` → refused |
| TS-001-42 | `dp_app` can connect to `ctms` but has no `USAGE` on schema `control`: any read of `control.tenants` is refused (ADR-001, ADR-013) |
| TS-001-43 | Stub data-plane app learns status only through the directory API; it has no credentials that can read `control` |
| TS-001-44 | `cp_app` has no access to a fixture tenant schema (`tenant_fixture`): `SELECT` and `CREATE` are refused; nobody but `cp_migrator` can create objects in `public` (ADR-001 rule 2, ADR-013) |

## 8. Architecture tests (ArchUnit)

| Id | Rule |
| --- | --- |
| TS-001-50 | `..domain..` depends on no Spring, JDBC or `..infrastructure..` class |
| TS-001-51 | Controllers (`..api..`) call only `..application..`; never repositories |
| TS-001-52 | A module uses another module only through its `..application..` package |
| TS-001-53 | Every controller method has `@RequiresPermission` (preview of spec 004 AC-004-5) |
| TS-001-54 | No class outside `tenant.domain` writes `TenantStatus` |

## 9. Non-functional tests

| Id | Test |
| --- | --- |
| TS-001-60 | AC-001-1 latency: 200 create requests at 10 per second; p95 under 500 ms. Tag `performance`; runs nightly on the staging-like environment, not on every merge |
| TS-001-61 | Each create, suspend and reactivate emits a trace with `tenant_id`, the transition metric, and a JSON log line with `request_id` and `trace_id` |
| TS-001-62 | Generated OpenAPI document equals the committed `openapi.yaml` (spec 010 FR-010-7) |

---

## 10. CI gates

| Stage | Runs | Blocks merge |
| --- | --- | --- |
| Every push | Unit, architecture | Yes |
| Every merge request | Integration, API, security, boundary, end-to-end identity, OpenAPI check | Yes |
| Nightly | Performance (TS-001-60), full log scan | Opens an issue; blocks release |

A failing isolation or boundary test (TS-001-40 … 44) blocks the release with no override (constitution 1.5).

## 11. Traceability

| Acceptance criterion | Acceptance test | Supporting tests |
| --- | --- | --- |
| AC-001-1 | TS-001-01 | TS-001-10 … 12, 19, 60 |
| AC-001-2 | TS-001-02 | TS-001-11, 13, 14 |
| AC-001-3 | TS-001-03 | TS-001-21, 42, 43, 44 |
| AC-001-4 | TS-001-04 | — |
| AC-001-5 | TS-001-05 | TS-001-15, 26 |
| AC-001-6 | TS-001-06 | TS-001-16 … 18 |
| AC-001-7 | TS-001-07 | TS-001-22, 41 |
