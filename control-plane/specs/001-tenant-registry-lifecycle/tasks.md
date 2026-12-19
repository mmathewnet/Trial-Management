# 001 Tenant registry and lifecycle — Tasks

**Spec:** [spec.md](spec.md) · **Plan:** [plan.md](plan.md) · **Tests:** [test-spec.md](test-spec.md)
**Status:** Draft for review · **Date:** 2026-12-19

Tasks run in order. Each one is a single pull request named `001-Tnn: <title>`. In each task the listed tests are written first and fail, then the code makes them pass (constitution 7.1–7.3).

**Definition of done for every task**
- Listed tests written first, now passing; the full build (`./gradlew build`) is green.
- No secret in code or config; personal data masked in logs.
- New operations emit a trace, metrics and a structured log (constitution 7.5).
- The plan or test spec is updated if the task changed anything in them.

---

## Foundation

### T01 · Project skeleton
- Gradle multi-module build under `control-plane/`: `services/control-plane-api`, `libs/tenant-directory-client`; Gradle wrapper; Java 21 toolchain; version catalog `gradle/libs.versions.toml`.
- Spring Boot application with actuator health; JSON logging; `.gitignore`; `.env.example` (names only, no values).
- **Tests:** application context starts; `/actuator/health` returns `UP`.
- **AC:** none (foundation).

### T02 · Database bootstrap, local environment, test base
- `local/db/bootstrap.sql`: database `ctms`; roles `cp_migrator`, `cp_app`, `cp_provisioner`, `dp_app`; schema `control` owned by `cp_migrator`; `REVOKE` on `public` and database `CREATE` (ADR-013).
- `local/docker-compose.yml`: PostgreSQL 16+ running the bootstrap script; Keycloak with `platform` realm import.
- Testcontainers base class: PostgreSQL with the same bootstrap script; service connects as `cp_app`.
- **Tests:** TS-001-40, TS-001-42, TS-001-44.
- **AC:** supports all (isolation gate).

### T03 · Architecture rules
- ArchUnit rules for layers and modules.
- **Tests:** TS-001-50, TS-001-51, TS-001-52, TS-001-54.
- **AC:** none (ADR-008 enforcement).

## Domain and persistence

### T04 · Domain model
- `Slug` (rules, reserved list, derived names), `TenantStatus` transition table, `Tenant` aggregate, `StatusChange`, `InvalidTransitionException`. No Spring.
- **Tests:** TS-001-10, TS-001-11, TS-001-12, TS-001-14, TS-001-15.
- **AC:** AC-001-2 (slug part), AC-001-5 (rule part).

### T05 · Control schema
- Liquibase `control` track: `tenants`, `tenant_status_history`, `idempotency_keys`, `jobs`, `audit_events`, indexes, grants to `cp_app` (plan section 5). Applied at start-up by `cp_migrator`.
- **Tests:** TS-001-13, TS-001-41.
- **AC:** AC-001-2 (database guard), AC-001-7 (append-only history and audit).

## Cross-cutting

### T06 · Errors and request ids
- RFC 9457 problem details for all errors; problem types from plan section 9; `X-Request-Id` echo or generate; mapping of unknown and malformed ids to the same 404.
- **Tests:** TS-001-35, TS-001-37 (malformed vs unknown id, using a test endpoint until T11).
- **AC:** none directly (used by all).

### T07 · Authentication and permissions
- OAuth2 resource server accepting `platform`-realm tokens only; `@RequiresPermission` with the 001 role and scope map (plan section 8); Keycloak Testcontainer with the `platform` realm fixture (test spec section 2).
- **Tests:** TS-001-30, TS-001-31, TS-001-32, TS-001-53.
- **AC:** none directly (guards all endpoints).

### T08 · Audit recorder and job queue (minimal)
- `AuditRecorder.record(…)` writing in the caller's transaction; `JobQueue.enqueue(…)`; no worker yet.
- **Tests:** integration tests that an audit row and a job row are written inside the calling transaction and roll back with it.
- **AC:** AC-001-7 (mechanism).

## Features

### T09 · Create tenant
- `POST /api/v1/tenants`: validation (slug, reserved, plan code list, email, lengths, unknown properties, 16 KB limit), insert `REQUESTED` + history + audit + `PROVISION` job in one transaction, 409 on duplicate, 202 with `Location`.
- **Tests:** TS-001-01, TS-001-02, TS-001-19, TS-001-25, TS-001-36 (slug and display name; the search part comes with T11).
- Done 19 Dec 2026: `GET /tenants/{id}` (with `currentJob`) was built in full here instead of as a temporary read.
- **AC:** **AC-001-1** (function), **AC-001-2**.

### T10 · Idempotent create
- Per-caller keys, request hash, `IN_PROGRESS` / `DONE`, replay, 422 on reuse with a different body, 409 while in progress, hourly cleanup of expired keys.
- **Tests:** TS-001-06, TS-001-16, TS-001-17, TS-001-18.
- **AC:** **AC-001-6**.

### T11 · Read APIs
- `GET /tenants` (search, status filter, cursor paging), `GET /tenants/{id}/history`. `GET /tenants/{id}` already exists (T09). Email only in the detail view; no infrastructure names in public responses.
- **Tests:** TS-001-23, TS-001-24, TS-001-34, TS-001-36 (search query), TS-001-37 (real endpoint).
- **AC:** supports AC-001-7 (history visible).

### T12 · Status changes
- `markProvisioning / markActive / markFailed` (for spec 002); `POST :suspend` and `POST :reactivate` returning 200 with the tenant (no job); advisory lock + row lock; history and audit in the same transaction; 409 `invalid-transition` with a `DENIED` audit event.
- **Tests:** TS-001-05, TS-001-07, TS-001-22, TS-001-26.
- **AC:** **AC-001-5**, **AC-001-7**.

### T13 · Removed
- Removed 19 Dec 2026. Suspension is read-only (open question 001-1), so there are no identity jobs, and the job worker moves to spec 002 (FR-002-4), its first user. The number is kept so later task numbers do not change.

### T14 · Tenant directory API and client library
- `GET /internal/v1/tenant-directory/{slug}` (scope `directory:read` only); `libs/tenant-directory-client` with 60 s cache, last-known-good fallback and a servlet filter returning 403 `tenant-suspended` for write methods (reads pass); test-only stub data-plane app using the library.
- **Tests:** TS-001-21, TS-001-39, TS-001-43.
- **AC:** supports AC-001-3, AC-001-4.

### T15 · End-to-end suspension and reactivation
- Wire T12 and T14 together; no new production code expected beyond fixes.
- **Tests:** TS-001-03, TS-001-04.
- **AC:** **AC-001-3**, **AC-001-4**.

## Hardening

### T16 · Permission matrix, observability, OpenAPI
- Full role and scope matrix for every 001 endpoint; metrics, trace attributes and log fields from plan section 11; springdoc OpenAPI 3.1 generation and the committed `openapi.yaml`.
- **Tests:** TS-001-33, TS-001-38, TS-001-61, TS-001-62.
- **AC:** none new (confirms all).

### T17 · Latency test
- Performance test with tag `performance`, excluded from the default build, run by a separate Gradle task.
- **Tests:** TS-001-60.
- **AC:** **AC-001-1** (500 ms limit).

---

## Coverage check

| Acceptance criterion | Task(s) |
| --- | --- |
| AC-001-1 | T09, T17 |
| AC-001-2 | T04, T05, T09 |
| AC-001-3 | T14, T15 |
| AC-001-4 | T14, T15 |
| AC-001-5 | T04, T12 |
| AC-001-6 | T10 |
| AC-001-7 | T05, T08, T12 |

All 46 tests in the test spec are assigned to a task (TS-001-20 was removed with T13). Only TS-001-37 appears twice: T06 tests it on a temporary endpoint, and T11 moves it to the real one.

## Progress (19 Dec 2026)

All tasks are implemented, each on its own branch `001-Tnn-…` with one commit; T13 was removed. The full build (`./gradlew build`) passes with 373 tests, plus the TS-001-38 log scan. `./gradlew :services:control-plane-api:performanceTest` runs TS-001-60 (first local run: p95 26 ms over 200 creates). Every acceptance criterion AC-001-1 … 7 has its passing acceptance test. Nothing is merged or pushed yet.

## Not in these tasks

- **CI pipeline:** the test spec's CI gates need a CI system. No git remote or CI is set up yet; pick one (for example GitHub Actions) and it becomes task T18.
- Provisioning steps (spec 002), realm creation (spec 003).
