# 002 Schema provisioning and tenant migrations — Test specification

**Spec:** [spec.md](spec.md) · **Plan:** [plan.md](plan.md) · **Tasks:** [tasks.md](tasks.md)
**Status:** Approved 19 Dec 2026 · **Date:** 2026-12-19

This document lists every automated test for spec 002, written before the code (constitution 7.1). Each acceptance criterion has exactly one acceptance test (TS-002-01 … 07); the other tests cover functional requirements, security, design rules from the plan and the decisions D1–D14.

---

## 1. Test levels and tools

Same levels and tools as spec 001 (test spec 001 section 1): unit (plain Java), integration and API (Spring Boot Test, real PostgreSQL via Testcontainers, real Keycloak where tokens are needed), architecture (ArchUnit), performance (tag `performance`). No mocks for PostgreSQL in any test that touches schemas, roles or grants (constitution 7.4).

## 2. Test environment and fixtures

- **PostgreSQL** container bootstrapped by `local/db/bootstrap.sql` (spec 001 T02); the service connects as `cp_app` and, for provisioning, as `cp_provisioner` (plan D5).
- **Tenant changelog:** the real `libs/tenant-schema` artifact (`v1`). Wave tests add a test-only changelog `v2` (one new nullable column on `tenant_schema_info`, one reference-data changeset). A forced failure is a marker table `force_migration_failure` created in the tenant's schema by the test; a precondition of `v2` refuses to run while it exists (a table, not a row, because Liquibase may evaluate preconditions before earlier changesets of the same run).
- **Fault injection:** a test-only `StepHandler` decorator that makes a named step fail N times, or forever, before delegating (plan section 10).
- **Fast retries:** tests set the backoff to 50 ms / 100 ms / 200 ms and the lease to 2 s; the production values (2 s / 8 s / 30 s, 60 s lease) are asserted separately (TS-002-21).
- **Tenant fixture:** tenants are created through spec 001's `TenantService.create` so jobs, history and audit rows are realistic.
- **Schema comparison helper:** a snapshot of one tenant schema (tables, columns, owner, grants, default privileges, `databasechangelog` ids) and of its control rows, used to compare "retried run" with "clean run".
- Each test class drops the tenant schemas and roles it created (as superuser) and truncates the control tables.
- Test classes that switch on the job worker or the wave orchestrator close their Spring context after the class (`@DirtiesContext`), so no background worker keeps running during other tests (found in T09). Superuser checks use a small connection pool: opening a connection per check overwhelms Docker Desktop's port forwarding on Windows.

## 3. Naming and conventions

As spec 001: test ids `TS-002-nn` in `@DisplayName`; acceptance tests tagged `acceptance`; Given / When / Then; one behaviour per test.

---

## 4. Acceptance tests (one per acceptance criterion)

### TS-002-01 · AC-002-1 · Provisioning makes a tenant ACTIVE with schema, grants and latest version
- **Level:** Integration (worker running)
- **Given** a tenant just created through the API (`REQUESTED`, one `PROVISION` job)
- **When** the worker runs the job
- **Then**, polled until 2 minutes: the job is `SUCCEEDED`; the tenant is `ACTIVE`; schema `tenant_<slug>` exists, owned by `cp_provisioner`; role `<schema>_rw` exists, `NOLOGIN`, with `USAGE` on the schema and DML on `tenant_schema_info`; `dp_app` holds the role with `INHERIT FALSE, SET TRUE`; `tenant_schema_versions` shows the latest version `CURRENT`; the schema's `databasechangelog` contains every changeset up to tag `v<latest>`; history shows `REQUESTED → PROVISIONING → ACTIVE`; step `identity` is `SKIPPED` with reason "identity not configured".
- **Spec 003 extends this test** with: realm `t-<slug>` exists with the first admin, and the invite was sent (plan D1). Latency (p95 under 2 minutes) is TS-002-60.

### TS-002-02 · AC-002-2 · A failed step is retried from where it failed; the end state equals a clean run
- **Level:** Integration, parameterised over every step (`validate`, `create-schema`, `create-role`, `migrate-schema`, `reference-data`, `activate`)
- **Given** the chosen step fails permanently (fault injection)
- **When** the job has exhausted its retries
- **Then** the job and that step are `FAILED`, earlier steps `SUCCEEDED`, later steps `PENDING`, the tenant `FAILED`
- **When** the fault is removed and `POST /jobs/{id}:retry` is called
- **Then** the job is `SUCCEEDED`, steps before the failed one were not run again (their `attempts` unchanged), and the schema snapshot and control rows equal those of a tenant provisioned without failures.

### TS-002-03 · AC-002-3 · Every step run twice gives the same result as once
- **Level:** Integration, parameterised over every step
- **Given** a tenant whose job has run up to and including the chosen step
- **When** the step's handler is run a second time directly
- **Then** it succeeds, and the schema snapshot and control rows are unchanged.

### TS-002-04 · AC-002-4 · Two provisioning requests for one tenant: only one job runs
- **Level:** Integration
- **Cases:** (a) two `POST /jobs/{id}:retry` at the same moment on a `FAILED` job → one 202, the other 409 `job-in-progress` or `invalid-job-state`; (b) enqueuing a second `PROVISION` job while one is `QUEUED` or `RUNNING` → refused by the unique index; (c) two worker instances polling at once → the job is claimed by exactly one (`locked_by`), and each step's `attempts` is 1.
- **Then** in every case the tenant ends with one successful run and one set of history rows.

### TS-002-05 · AC-002-5 · Application and tenant roles cannot create tables in a tenant schema
- **Level:** Integration
- **Given** a provisioned tenant
- **Then** `CREATE TABLE "<schema>".x (id int)` is refused (SQLSTATE 42501) for: `cp_app`; `dp_app`; `dp_app` after `SET LOCAL ROLE "<role>"`; also `ALTER TABLE` and `DROP TABLE` on `tenant_schema_info` under the tenant role.

### TS-002-06 · AC-002-6 · A wave migrates every tenant; a forced failure is flagged without stopping the others
- **Level:** Integration (tag `acceptance`)
- **Size (decided 19 Dec 2026, to limit memory on developer machines):** 10 tenants, wave with `batchSize 3`, `parallelism 2`. The full size of AC-002-6, 100 tenants with the default batches of 50 and parallelism 5, is TS-002-61 (tag `performance`).
- **Given** 10 provisioned tenants at `v1`, the test changelog `v2`, and one tenant (not the canary) forced to fail
- **When** a wave to `v2` is started and runs to the end
- **Then** the wave is `COMPLETED`; 9 tenants are `CURRENT` at version 2 with the new column present; the forced tenant is `MIGRATION_FAILED` at version 1, its schema unchanged and still usable (a read under its role works); `migration_wave_tenants` has 10 rows (batch 0 the canary, then batches of at most 3); at most 2 `MIGRATE` jobs were `RUNNING` at any moment.

### TS-002-07 · AC-002-7 · Failures above 5 % of a batch pause the wave and raise the alert
- **Level:** Integration
- **Given** 10 tenants, a wave with `batchSize 4` (canary, then batches of 4, 4 and 1), and 1 tenant of batch 1 forced to fail (25 %)
- **When** the wave runs
- **Then** after batch 1 the wave is `PAUSED` with reason "failure threshold exceeded"; batch 2 was not started; gauge `cp_migration_waves_paused` is 1 and an `ERROR` log line with the wave id was written (alert source, plan D14)
- **When** the fault is removed, the failed tenant is retried and `:resume` is called
- **Then** the wave completes.
- The boundary (exactly 5 % does not pause, more than 5 % does) is checked by TS-002-29 on the threshold calculation, since batches this small cannot show it.

---

## 5. Functional tests

| Id | Covers | Level | Test |
| --- | --- | --- | --- |
| TS-002-10 | FR-002-4, D7 | Integration | A job whose worker stopped (lease expired) is claimed again and resumes at its current step; finished steps are not re-run |
| TS-002-11 | FR-002-4 | Integration | The worker claims only `QUEUED` jobs whose `run_after` has passed, oldest first, with `SKIP LOCKED` (two claimers never get the same job) |
| TS-002-12 | FR-002-3, D8 | Integration | A step that fails twice then succeeds: job `SUCCEEDED`, step `attempts = 3`, waits between attempts follow the configured backoff |
| TS-002-13 | FR-002-2 | Integration | Each step row records status, attempts, start, end and redacted error |
| TS-002-14 | FR-002-5 | Integration | Each tenant schema has its own `databasechangelog`; the `control` changelog is untouched by tenant runs |
| TS-002-15 | FR-002-9 | Integration | With a test changelog `v2` installed, a newly created tenant is provisioned straight to version 2 |
| TS-002-16 | D1 | Integration | Step `identity` is `SKIPPED` with its reason; the job still succeeds |
| TS-002-17 | D10 | API | A wave to version N+1 while a tenant is below N → 409 `tenants-behind`; a second wave while one is running or paused → 409 `wave-in-progress`; an unknown version → 422 |
| TS-002-18 | D11 | Integration | A failed canary pauses the wave before any batch starts |
| TS-002-19 | FR-002-6 | Integration | Only `ACTIVE` and `SUSPENDED` tenants are selected; `REQUESTED`, `PROVISIONING` and `FAILED` tenants are left out |
| TS-002-20 | D11 | API | `:pause` stops new batches while running jobs finish; `:resume` continues; pause on a `COMPLETED` wave → 409 `invalid-wave-state` |
| TS-002-21 | D8, D7 | Unit | Production config: 3 retries, backoff 2 s / 8 s / 30 s with jitter, lease 60 s renewed every 15 s, 5 parallel jobs |
| TS-002-22 | D9 | Integration | A migration whose statement waits for a lock held by a test transaction fails after 5 s (`lock_timeout`), is retried, and succeeds once the lock is released |
| TS-002-23 | D9 | Unit | Lint test of `libs/tenant-schema`: changesets with `ALTER COLUMN … TYPE`, `ADD COLUMN … NOT NULL` without a default, or `CREATE INDEX` without `CONCURRENTLY` are refused; the real changelog passes |
| TS-002-24 | D13 | Integration | A step failing with an error that names the schema and role stores, logs and returns the error with `<schema>` and `<role>` instead |
| TS-002-25 | API | API | `GET /jobs/{id}`: ordered steps, statuses, attempts, times, trace id; unknown or malformed id → the same 404 |
| TS-002-26 | API | API | `GET /migrations/status`: latest version, count per version, paged items; filter by version and status |
| TS-002-27 | Audit | Integration | `job.retry`, `migration.wave.start`, `.pause`, `.resume` each write one audit event; tenant status changes keep their spec 001 history and audit |
| TS-002-28 | Stale lock | Integration | A `databasechangeloglock` left locked in a tenant schema by a crashed run is released at step start and the migration completes |
| TS-002-29 | FR-002-7 | Unit | Pause rule: 2 failures in a batch of 40 (5 %) does not pause; 3 of 40 (7.5 %) pauses; a failed canary always pauses; `batchSize` 1–500 and `parallelism` 1–5 are enforced |

## 6. Security tests

| Id | Test |
| --- | --- |
| TS-002-30 | `dp_app` alone (no `SET ROLE`) cannot read `tenant_schema_info` of any tenant (42501) |
| TS-002-31 | Under tenant A's role, a fully qualified query on tenant B's schema is refused (prepares spec 009 FR-009-11) |
| TS-002-32 | `cp_provisioner` cannot read or write any `control` table |
| TS-002-33 | No grant on tenant schemas or tables to `PUBLIC`; `cp_app` has no privilege on any tenant schema (extends TS-001-44 to provisioned tenants) |
| TS-002-34 | Invalid or mismatched schema and role names fail step `validate` before any SQL. Unit level (changed in T05): the database constraints of spec 001 (derived-name CHECK) make an invalid stored name unreachable even for a superuser update |
| TS-002-35 | Permission matrix for the 002 endpoints: Platform admin all; Platform support `GET` only (retry, wave start, pause, resume → 403); machine clients and tenant-realm tokens → 403 |
| TS-002-36 | Job and migration responses never contain a schema or role name |

## 7. Architecture tests (ArchUnit)

| Id | Test |
| --- | --- |
| TS-002-50 | Only `provisioning.infrastructure` uses the `provisioningDataSource` bean |
| TS-002-51 | `migration` and `provisioning` change a tenant's status only through `tenant.application` |
| TS-002-52 | Every step handler class implements `StepHandler` and lives in `provisioning` or `migration` |
| TS-002-53 | Spec 001 rules (TS-001-50 … 54) still pass with the new modules |

## 8. Observability tests

| Id | Test |
| --- | --- |
| TS-002-40 | A provisioning job emits one span per job and per step with `job_id`, `step` and `tenant_id`; the job row stores the trace id |
| TS-002-41 | `cp_jobs_total{type,result}`, `cp_job_attempts`, `cp_job_duration_seconds` and `cp_tenant_schema_versions` change as expected; no slug or name in labels |
| TS-002-42 | The test-log scan (TS-001-38) also finds no schema or role name in logs outside redacted placeholders |

## 9. Performance test

| Id | Test |
| --- | --- |
| TS-002-60 | AC-002-1 latency: 10 tenants created at 1 per second; p95 from create to `ACTIVE` under 2 minutes. Tag `performance` |
| TS-002-61 | AC-002-6 at full size: 100 tenants, a wave with the default batches of 50 and parallelism 5, one tenant forced to fail; same checks as TS-002-06. Tag `performance` (not in the normal build, to limit memory) |

## 10. CI gates

Same as spec 001 section 10. A failing isolation or grant test (TS-002-05, TS-002-30 … 34) blocks the release with no override (constitution 1.5).

## 11. Traceability

| Acceptance criterion | Acceptance test | Supporting tests |
| --- | --- | --- |
| AC-002-1 | TS-002-01 | TS-002-13 … 16, 60 |
| AC-002-2 | TS-002-02 | TS-002-12, 13, 24 |
| AC-002-3 | TS-002-03 | TS-002-28 |
| AC-002-4 | TS-002-04 | TS-002-10, 11 |
| AC-002-5 | TS-002-05 | TS-002-30 … 34 |
| AC-002-6 | TS-002-06 | TS-002-17 … 20, 22, 61 |
| AC-002-7 | TS-002-07 | TS-002-18, 29, 41 |
