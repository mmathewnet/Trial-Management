# 002 Schema provisioning and tenant migrations — Tasks

**Spec:** [spec.md](spec.md) · **Plan:** [plan.md](plan.md) · **Tests:** [test-spec.md](test-spec.md)
**Status:** Approved 19 Dec 2026 · **Date:** 2026-12-19

Tasks run in order. Each one is a single pull request named `002-Tnn: <title>`. In each task the listed tests are written first and fail, then the code makes them pass (constitution 7.1–7.3). The definition of done is the same as spec 001's (full build green, no secrets, personal data and schema names kept out of logs, trace, metrics and structured log for each new operation, plan or test spec updated if the task changed them).

---

## Foundation

### T01 · Control schema for jobs, steps, versions and waves
- Liquibase `control` changeset `002-provisioning-migrations.sql` (plan section 5): new `jobs` columns, one-active-job-per-tenant index, `provisioning_job_steps`, `tenant_schema_versions`, `migration_waves`, `migration_wave_tenants`, grants to `cp_app`.
- **Tests:** schema and grant tests in the style of TS-001-13 / 41 (tables owned by `cp_migrator`, `cp_app` rights, unique indexes), TS-002-32 (part: `cp_provisioner` has nothing in `control`).
- **AC:** supports AC-002-4 (index).

### T02 · Tenant changelog module
- Gradle module `libs/tenant-schema`: changelog layout one file per version, `v0001.yaml` with `tenant_schema_info` and tag `v1`; a small `TenantSchemaVersions` reader giving the latest version; lint test (plan D9).
- **Tests:** TS-002-23; latest-version reader unit test.
- **AC:** none directly (FR-002-5, FR-002-8).

### T03 · Provisioning data source and tenant Liquibase runner
- Second data source as `cp_provisioner` (plan D5), configuration and `.env.example`; `TenantLiquibase` runs `update-to-tag v<N>` on one schema with `lock_timeout 5s`, `statement_timeout 15min`, and releases a stale changelog lock.
- **Tests:** TS-002-14, TS-002-22, TS-002-28, TS-002-50.
- **AC:** none directly (FR-002-5).

## Job worker

### T04 · Worker, leases, steps and retries
- `JobWorker` (poll, `SKIP LOCKED` claim, lease and heartbeat, bounded pool of 5), `StepHandler`, step records, `RetryPolicy` (plan D7, D8), redaction of errors (D13). Test-only handlers for the tests.
- **Tests:** TS-002-10, TS-002-11, TS-002-12, TS-002-13, TS-002-21, TS-002-24 (part), TS-002-52.
- **AC:** supports AC-002-2, AC-002-4.

## Provisioning

### T05 · Provisioning steps
- Steps `validate`, `create-schema`, `create-role` (grants of plan D6), `migrate-schema`, `reference-data`, `identity` (`SKIPPED`, plan D1), `activate`; tenant status through `tenant.application`; `tenant_schema_versions` row.
- **Tests:** TS-002-01, TS-002-03, TS-002-05, TS-002-15, TS-002-16, TS-002-24, TS-002-30, TS-002-31, TS-002-33, TS-002-34, TS-002-51.
- **AC:** **AC-002-1** (v1 part, plan D1), **AC-002-3**, **AC-002-5**.

### T06 · Job API, retry and one job per tenant
- `GET /api/v1/jobs/{id}`, `POST /api/v1/jobs/{id}:retry` (resume at the failed step, tenant `FAILED → PROVISIONING`), problem types `job-in-progress`, `invalid-job-state`, permissions `job:read`, `job:retry`, audit `job.retry`.
- **Tests:** TS-002-02, TS-002-04, TS-002-25, TS-002-27 (part), TS-002-36 (part).
- **AC:** **AC-002-2**, **AC-002-4**.

## Migrations

### T07 · Migration runner and waves
- `MIGRATE` job step; wave orchestrator (canary, batches of 50, max 5 parallel, 5 % pause, failed canary pauses), selection of `ACTIVE` and `SUSPENDED` tenants, "one version behind" rule (plan D10, D11), `tenant_schema_versions` updates, audit of wave actions.
- **Tests:** TS-002-06 (10 tenants), TS-002-07, TS-002-18, TS-002-19, TS-002-27 (part), TS-002-29.
- **AC:** **AC-002-6**, **AC-002-7**.

### T08 · Migration API
- `GET /api/v1/migrations/status`, `POST /api/v1/migrations/waves`, `GET /migrations/waves/{id}`, `:pause`, `:resume`; problem types `tenants-behind`, `wave-in-progress`, `invalid-wave-state`; permissions `migration:read`, `migration:write`.
- **Tests:** TS-002-17, TS-002-20, TS-002-26, TS-002-36 (part).
- **AC:** supports AC-002-6, AC-002-7.

## Hardening

### T09 · Permission matrix, observability, OpenAPI
- Permission matrix for every 002 endpoint; spans, metrics and logs of plan section 9; log scan extended to schema and role names; regenerated `openapi.yaml`.
- **Tests:** TS-002-35, TS-002-40, TS-002-41, TS-002-42, TS-002-53, TS-001-62 (updated document).
- **AC:** none new (confirms all).

### T10 · Performance tests
- Tests with tag `performance`, run by `./gradlew performanceTest`, not by the normal build.
- **Tests:** TS-002-60 (provisioning latency), TS-002-61 (100-tenant wave).
- **AC:** **AC-002-1** (2-minute limit), **AC-002-6** (full size).

---

## Coverage check

| Acceptance criterion | Task(s) |
| --- | --- |
| AC-002-1 | T05, T10 (realm and invite parts: spec 003, plan D1) |
| AC-002-2 | T04, T06 |
| AC-002-3 | T05 |
| AC-002-4 | T01, T04, T06 |
| AC-002-5 | T05 |
| AC-002-6 | T07, T08, T10 (100 tenants) |
| AC-002-7 | T07, T08 |

Every test of the test spec is assigned to a task. TS-002-24, TS-002-27 and TS-002-36 are split across the tasks that add the behaviour they check.

## Progress (19 Dec 2026)

All tasks T01–T10 are implemented, each on its own branch `002-Tnn-…`. The full build (`./gradlew build`) passes, including the log scan for emails, tokens and tenant schema names. Performance tests (`./gradlew :services:control-plane-api:performanceTest`): TS-002-60 passes (first local run: p95 1.1 s from create to `ACTIVE`, limit 2 minutes); **TS-002-61 (100-tenant wave) has not yet completed on the development machine**: the run was stopped for low system memory, so it must be run on a machine with more memory or in CI. The realm and invite parts of AC-002-1 wait for spec 003 (plan D1). Nothing is merged or pushed yet.

## Not in these tasks

- Keycloak realm, first admin and invite in step 6 and step 8 (spec 003, plan D1); spec 003 also back-fills realms for tenants provisioned before it.
- Step 7, entitlements and default configuration (specs 005 and 007, v2; plan D2).
- Alert rules and routing (OPEN-QUESTIONS 18; the metrics exist after T09).
