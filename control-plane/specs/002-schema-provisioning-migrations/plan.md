# 002 Schema provisioning and tenant migrations — Plan

**Spec:** [spec.md](spec.md) · **Tests:** [test-spec.md](test-spec.md) · **Tasks:** [tasks.md](tasks.md)
**Status:** Decisions D1–D14 approved as proposed, 19 Dec 2026 · **Date:** 2026-12-19
**Governing documents:** constitution (000), ADR-001, ADR-006, ADR-009, ADR-010, ADR-012, ADR-013; spec 001 plan (jobs table, status changes, audit, permissions)

This plan says how spec 002 will be built. It adds no new requirements. Where the spec is silent, depends on a spec that is not built yet, or conflicts with the v1 scope of 19 Dec 2026, the point is listed in section 1; all were approved as proposed on 19 Dec 2026.

---

## 1. Decisions (approved 19 Dec 2026)

| # | Question | Proposed default | Source |
| --- | --- | --- | --- |
| D1 | **Step 6 (Keycloak realm and first admin) needs spec 003, which is not built.** AC-002-1 expects a realm and an admin invite. | Build the step framework with all v1 steps. Step 6 and the invite in step 8 are a registered step that spec 003 implements; until then the step is recorded as `SKIPPED` with reason "identity not configured". AC-002-1 is accepted in two parts: schema, grants, version and `ACTIVE` in spec 002; realm and invite when spec 003 lands (its tasks re-run TS-002-01 in full). | FR-002-1, AC-002-1, spec 003 |
| D2 | **Step 7 (plan entitlements, default configuration) belongs to specs 005 and 007, both v2.** | Step 7 is not in the v1 step list. Spec 005/007 add it in v2 as a new step; the framework allows adding steps without changing existing jobs. | FR-002-1, v1 scope |
| D3 | **Who owns the `tenant` Liquibase track?** The tables are the data plane's business tables (studies, sites…), but the control plane runs the migrations, and the data plane does not exist yet. | A separate Gradle module `libs/tenant-schema` holds the tenant changelog as a versioned artifact. The control plane depends on it; the data-plane team owns its content and will later move it to the data-plane build and publish it. v1 baseline (`v1`) creates only a marker table `tenant_schema_info` (schema version, provisioned at); business tables are added by the data-plane specs through the same track. | FR-002-5, ADR-012, constitution 6.3 |
| D4 | **What is a "tenant version"?** Liquibase has changesets, not version numbers. | An integer. The tenant changelog is split into one file per version (`v0001.yaml`, `v0002.yaml`, …), each ending with a `tagDatabase` changeset `v<N>`. Migrating a tenant to version N runs Liquibase `update-to-tag v<N>`. The latest version is the highest tag in the artifact. | FR-002-6, FR-002-9 |
| D5 | **Which database role runs DDL?** | A second data source in the service, logged in as `cp_provisioner`, used only by the job module's provisioning and migration steps. `cp_app` keeps no access to tenant schemas (TS-001-44 stays true). `cp_provisioner` still has no access to `control`. | constitution 4.3, ADR-013 |
| D6 | **Grants in a tenant schema** (step 3). | Schema owned by `cp_provisioner`. Tenant role `<schema>_rw` (`NOLOGIN`) gets `USAGE` on the schema and `SELECT, INSERT, UPDATE, DELETE` on tables, `USAGE, SELECT` on sequences, through `ALTER DEFAULT PRIVILEGES FOR ROLE cp_provisioner IN SCHEMA …` so tables added by later migrations are covered. `dp_app` (data-plane login) gets the tenant role `WITH INHERIT FALSE, SET TRUE`. No grant to `PUBLIC`, nothing to `cp_app`. | ADR-009 §4.2 |
| D7 | **One job per tenant at a time** (AC-002-4) for jobs that run for minutes. | A partial unique index allows one `QUEUED` or `RUNNING` job per tenant: a second provisioning or migration request for the same tenant is rejected (409 `job-in-progress`). Steps that change the tenant's status take the tenant advisory lock through spec 001's `changeStatus` (constitution 3.3); the DDL and Liquibase steps are kept exclusive by the one-active-job index (changed in T05). A running job holds a lease (`lease_until`, renewed every 15 s); a job whose lease expired (worker crashed) is picked up again and resumes from its current step. | AC-002-4, constitution 3.3, FR-002-4 |
| D8 | **Retries** (FR-002-3). | A failing step is retried up to 3 times with backoff 2 s, 8 s, 30 s (with jitter). After the third failure the job is `FAILED`; for provisioning the tenant becomes `FAILED` (`markFailed`). `POST /jobs/{id}:retry` puts the job back to `QUEUED`; it resumes at the failed step, and the tenant goes `FAILED → PROVISIONING`. | FR-002-2, FR-002-3, AC-002-2 |
| D9 | **Online migrations: the lock-time limit** (answer to OPEN-QUESTIONS 7). | Every tenant migration runs with `lock_timeout = 5s` and `statement_timeout = 15min`. A statement that cannot get its lock in 5 s fails and the step retries (D8), so a migration never blocks users for more than 5 s. Changesets follow expand/contract: add nullable columns or columns with constant defaults; `CREATE INDEX CONCURRENTLY` (in a changeset with `runInTransaction: false`); backfills in batches of at most 10,000 rows per transaction; no column type changes, table rewrites or `NOT NULL` without a default on existing tables. A lint test in `libs/tenant-schema` refuses the forbidden patterns at build time. | OPEN-QUESTIONS 7, FR-002-8 |
| D10 | **Old and new version side by side** (answer to OPEN-QUESTIONS 8). | Every application release must work with tenant versions N−1 and N. The runner refuses a wave to N+1 while any `ACTIVE` or `SUSPENDED` tenant is below N (409 `tenants-behind`), so tenants are never more than one version apart. A `MIGRATION_FAILED` tenant stays usable on N−1 and blocks the next wave until fixed. Contract changesets (dropping old columns) ship only after every tenant is on the version that stopped using them. | OPEN-QUESTIONS 8, FR-002-7, FR-002-8 |
| D11 | **How a wave runs** (FR-002-6). | Each tenant's migration is its own `MIGRATE` job (same worker, retries and lease). A wave orchestrator (a scheduled task) enqueues the canary first; when it succeeds, batches of 50; the worker runs at most 5 migrations at once. A wave request may set `batchSize` (1–500) and `parallelism` (1–5) for smaller rollouts and tests; the defaults stay 50 and 5. After each batch it checks failures: more than 5% failed pauses the wave (FR-002-7) and raises the alert. Per-tenant results are in `migration_wave_tenants` and `tenant_schema_versions`. | FR-002-6, FR-002-7, AC-002-6, AC-002-7 |
| D12 | **Permissions for the new endpoints.** | `job:read` (Platform admin, Platform support), `job:retry` (Platform admin), `migration:read` (Platform admin, Platform support), `migration:write` (Platform admin). No machine-client scope in v1. | spec 004, plan 001 section 8 |
| D13 | **Error text shown to operators.** Liquibase and PostgreSQL errors can contain the schema or role name, which must not appear in API responses (ADR-009 §4.1). | A step's `error` is stored as: exception type, SQLSTATE and the first line of the message, at most 2,000 characters, with the tenant's schema and role names replaced by `<schema>` and `<role>`. The full error with its stack trace goes to the log only, with the same redaction. | ADR-009 §4.1, constitution 4.4 |
| D14 | **Alerts in v1** (spec 008 v1 scope). | Metrics `cp_jobs_total{type,result}`, `cp_job_attempts{type}`, `cp_job_duration_seconds{type}`, `cp_migration_waves_paused` (gauge), and an `ERROR` log event per failed job and paused wave. Alert rules on these metrics are written when the on-call tool is chosen (OPEN-QUESTIONS 18); the metrics are in place now. | FR-008-7 (v1 part), AC-002-7 |

---

## 2. Scope

**In:** the job worker (claim, lease, step runner, retries), the provisioning job with v1 steps 1–5 and 8 (step 6 as a placeholder for spec 003), the `libs/tenant-schema` module with the v1 baseline and its lint test, per-tenant Liquibase runs, grants per ADR-009, the migration runner with waves, canary, pause and resume, job and migration APIs, metrics.

**Not in 002:** the Keycloak realm and invite (spec 003, D1), entitlements and default configuration (specs 005/007, v2, D2), automatic rollback of migrations (out of v1), the data plane's business tables (data-plane specs, D3), alert routing (OPEN-QUESTIONS 18, D14).

---

## 3. Architecture

**Modules** (extending plan 001 section 3)

| Module | Owns in 002 | Notes |
| --- | --- | --- |
| `job` | Worker loop, leases, step runner, retries, job and step records, `GET /jobs/{id}`, `:retry` | Generic: knows steps, not what they do |
| `provisioning` (new) | The provisioning steps: schema, role and grants, Liquibase, reference data, activation; `tenant_schema_versions` (moved here in T05 so `migration` can depend on `provisioning` without a cycle) | Calls `tenant.application` for status changes; uses the `cp_provisioner` connection |
| `migration` (new) | Waves, canary and batches, migration APIs, the `MIGRATE` job step | Uses `provisioning.application` (Liquibase runner, schema versions) |
| `tenant` | Unchanged API; `markProvisioning / markActive / markFailed` already exist (T12) | Spec 001 |
| `libs/tenant-schema` (new Gradle module) | Tenant changelog `v0001…`, lint test | No Java business code |

**Two data sources** (D5): `cp_app` (default, everything in `control`) and `cp_provisioner` (bean qualified `provisioningDataSource`, small pool of 5, used only in `provisioning.infrastructure`). An architecture test enforces that nothing else uses it.

**Worker** (FR-002-4): `JobWorker` polls every second (configurable). In a short transaction it claims up to `free slots` jobs:

```sql
SELECT id FROM control.jobs
WHERE (status = 'QUEUED' AND run_after <= now())
   OR (status = 'RUNNING' AND lease_until < now())       -- crashed worker
ORDER BY run_after
FOR UPDATE SKIP LOCKED
LIMIT ?;
-- then: status = 'RUNNING', locked_by = <instance>, lease_until = now() + 60 s, started_at = coalesce(started_at, now())
```

Each claimed job runs on a bounded thread pool (5 threads, D11). A heartbeat renews `lease_until` every 15 s. Steps run in order from the first step not `SUCCEEDED`; each step records its own status, attempts and error (FR-002-2).

---

## 4. Domain model

- `Job` (extends plan 001): adds `lockedBy`, `leaseUntil`, transitions `QUEUED → RUNNING → SUCCEEDED | FAILED`, `FAILED → QUEUED` (retry).
- `JobStep`: `name`, `status` (`PENDING`, `RUNNING`, `SUCCEEDED`, `FAILED`, `SKIPPED`), `attempts`, `error`, times.
- `StepHandler` interface: `name()`, `run(JobContext)`; must be idempotent (constitution 3.2). The provisioning job is an ordered list of handlers; adding a handler later (spec 003, specs 005/007 in v2) does not change existing jobs: a job records its step list when it is created.
- `RetryPolicy`: 3 retries, backoff 2 s / 8 s / 30 s with ±20 % jitter (D8).
- `MigrationWave`: `targetVersion`, `status` (`RUNNING`, `PAUSED`, `COMPLETED`), `batchSize` 50, `parallelism` 5, `failureThreshold` 5 %, transitions `RUNNING ↔ PAUSED`, `RUNNING → COMPLETED`.
- `TenantSchemaVersion`: `version`, `status` (`CURRENT`, `MIGRATING`, `MIGRATION_FAILED`), `lastError`.

---

## 5. Data model (Liquibase `control` track, new changeset file `002-provisioning-migrations.sql`)

```sql
ALTER TABLE control.jobs
  ADD COLUMN locked_by   varchar(100),
  ADD COLUMN lease_until timestamptz,
  ADD COLUMN steps       jsonb NOT NULL DEFAULT '[]';      -- ordered step names fixed at creation (section 4)
ALTER TABLE control.jobs DROP CONSTRAINT jobs_status_chk,
  ADD CONSTRAINT jobs_status_chk CHECK (status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED'));
CREATE UNIQUE INDEX jobs_one_active_per_tenant ON control.jobs (tenant_id)
  WHERE status IN ('QUEUED','RUNNING');                    -- D7
CREATE INDEX jobs_lease_idx ON control.jobs (lease_until) WHERE status = 'RUNNING';

CREATE TABLE control.provisioning_job_steps (               -- FR-002-2
  job_id      uuid         NOT NULL REFERENCES control.jobs(id),
  step        varchar(40)  NOT NULL,
  position    smallint     NOT NULL,
  status      varchar(12)  NOT NULL CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','FAILED','SKIPPED')),
  attempts    int          NOT NULL DEFAULT 0,
  error       varchar(2000),                               -- redacted (D13)
  started_at  timestamptz,
  finished_at timestamptz,
  PRIMARY KEY (job_id, step)
);

CREATE TABLE control.tenant_schema_versions (
  tenant_id  uuid PRIMARY KEY REFERENCES control.tenants(id),
  version    int          NOT NULL,
  status     varchar(20)  NOT NULL CHECK (status IN ('CURRENT','MIGRATING','MIGRATION_FAILED')),
  applied_at timestamptz  NOT NULL,
  last_error varchar(2000),
  wave_id    uuid
);
CREATE INDEX tenant_schema_versions_version_idx ON control.tenant_schema_versions (version, status);

CREATE TABLE control.migration_waves (
  id                uuid PRIMARY KEY,
  target_version    int          NOT NULL,
  status            varchar(12)  NOT NULL CHECK (status IN ('RUNNING','PAUSED','COMPLETED')),
  batch_size        int          NOT NULL DEFAULT 50,
  parallelism       int          NOT NULL DEFAULT 5,
  failure_threshold numeric(4,3) NOT NULL DEFAULT 0.05,
  pause_reason      varchar(200),
  checked_batch     int          NOT NULL DEFAULT -1,     -- last batch judged by the pause rule (T07)
  created_by        varchar(200) NOT NULL,
  created_at        timestamptz  NOT NULL,
  finished_at       timestamptz
);
CREATE UNIQUE INDEX migration_waves_one_active ON control.migration_waves ((true))
  WHERE status IN ('RUNNING','PAUSED');                    -- one wave at a time

CREATE TABLE control.migration_wave_tenants (
  wave_id   uuid        NOT NULL REFERENCES control.migration_waves(id),
  tenant_id uuid        NOT NULL REFERENCES control.tenants(id),
  batch     int         NOT NULL,                          -- 0 = canary
  job_id    uuid        REFERENCES control.jobs(id),
  result    varchar(12) NOT NULL CHECK (result IN ('PENDING','RUNNING','SUCCEEDED','FAILED')),
  PRIMARY KEY (wave_id, tenant_id)
);
```

**Grants to `cp_app`:** `SELECT, INSERT, UPDATE` on the four new tables; no `DELETE`. `cp_provisioner` gets nothing in `control`.

**Tenant schema (Liquibase `tenant` track, `libs/tenant-schema`, D3/D4):** `v0001.yaml` creates `tenant_schema_info (id smallint PRIMARY KEY CHECK (id = 1), provisioned_at timestamptz)` and the tag `v1`. Each schema keeps its own `databasechangelog` and `databasechangeloglock` (FR-002-5).

---

## 6. Application flows

**Provisioning** (job `PROVISION`, created by spec 001's create)

| # | Step | What it does (each idempotent, AC-002-3) |
| --- | --- | --- |
| 1 | `validate` | Tenant exists and is `REQUESTED`, `PROVISIONING` or `FAILED`; names pass the identifier rule; `markProvisioning` if not already `PROVISIONING` (advisory lock) |
| 2 | `create-schema` | `CREATE SCHEMA IF NOT EXISTS "<schema>"` as `cp_provisioner`; identifier validated and quoted (constitution 1.4) |
| 3 | `create-role` | Create `"<role>"` `NOLOGIN` if missing; `GRANT USAGE ON SCHEMA`; default privileges (D6); `GRANT "<role>" TO dp_app WITH INHERIT FALSE, SET TRUE`; `REVOKE ALL ON SCHEMA … FROM PUBLIC` |
| 4 | `migrate-schema` | Liquibase `update-to-tag v<latest>` on the schema, with the timeouts of D9; revokes the tenant role's access to Liquibase's own tables (they would otherwise get the schema's default privileges); writes `tenant_schema_versions` (FR-002-9) |
| 5 | `reference-data` | Liquibase changesets with context `reference` (empty in v1; the data plane adds them) |
| 6 | `identity` | Spec 003: realm and first admin. In 002: `SKIPPED` (D1) |
| 8 | `activate` | `markActive`; invite e-mail (spec 003, D1); job `SUCCEEDED` |

Status, history and audit of every tenant status change come from spec 001's `changeStatus`. The job itself is audited: `job.retry` (by an operator), `migration.wave.start | pause | resume`.

**Failure and retry** (FR-002-2, FR-002-3, D8): a step fails → retried up to 3 times → job `FAILED`, step `FAILED`, tenant `FAILED`. `POST /jobs/{id}:retry` → job `QUEUED`, failed step `PENDING`, tenant `FAILED → PROVISIONING` at step 1; steps already `SUCCEEDED` are skipped.

**Migration wave** (FR-002-6, FR-002-7, D10, D11)

1. `POST /migrations/waves {targetVersion}`: refused with 409 `tenants-behind` if a tenant is below `targetVersion − 1`, 409 `wave-in-progress` if a wave is running or paused, 422 if the version is not in the artifact.
2. Selected tenants: `ACTIVE` and `SUSPENDED`, below the target, not already `MIGRATION_FAILED` at the target. Batch 0 is one canary tenant; the rest are cut into batches of 50.
3. The orchestrator enqueues a `MIGRATE` job per tenant of the current batch; the worker runs at most 5 at a time; each sets `MIGRATING`, runs `update-to-tag`, then `CURRENT` or `MIGRATION_FAILED`.
4. When a batch finishes, before the next one starts, the pause rule judges it once: failures above 5 % → wave `PAUSED`, alert (D14); a failed canary always pauses. Failures in the last batch complete the wave with the failed tenants flagged, since pausing would protect no one (decided in T07). The judged batch is recorded (`migration_waves.checked_batch`), so a resumed wave continues past it.
5. `:pause` stops new batches (running jobs finish); `:resume` continues. When no batch is left the wave is `COMPLETED`.
6. A `MIGRATION_FAILED` tenant stays usable on its old version (D10); after a fix it is retried with `POST /jobs/{id}:retry`.

---

## 7. API contract

All under `/api/v1`, problem details and request ids as in plan 001 section 9.

| Method | Path | Permission | Success | Errors |
| --- | --- | --- | --- | --- |
| GET | `/jobs/{id}` | `job:read` | 200 job with ordered steps (status, attempts, times, redacted error) and trace id | 401, 403, 404 |
| POST | `/jobs/{id}:retry` | `job:retry` | 202 job | 401, 403, 404, 409 `invalid-job-state` (not `FAILED`), 409 `job-in-progress` |
| GET | `/migrations/status?version=&status=&page[size]=&page[after]=` | `migration:read` | 200 `{latestVersion, counts{version→n}, items[{tenantId, slug, version, status, appliedAt}], page}` | 401, 403, 422 |
| POST | `/migrations/waves` | `migration:write` | 202 wave; body `{targetVersion, batchSize?, parallelism?}` | 401, 403, 409 `tenants-behind`, 409 `wave-in-progress`, 422 |
| GET | `/migrations/waves/{id}` | `migration:read` | 200 wave with per-batch counts | 401, 403, 404 |
| POST | `/migrations/waves/{id}:pause`, `:resume` | `migration:write` | 200 wave | 401, 403, 404, 409 `invalid-wave-state` |

New problem types: `job-in-progress`, `invalid-job-state`, `tenants-behind`, `wave-in-progress`, `invalid-wave-state`. The `GET /jobs/{id}` endpoint is the one plan 001's `currentJob` links to. Schema and role names never appear in these responses (D13).

---

## 8. Security

- DDL only as `cp_provisioner`, only in `provisioning.infrastructure` (architecture test). `cp_app` and `dp_app` cannot create objects in a tenant schema (AC-002-5).
- Schema and role names come only from `control.tenants`, are re-validated against `^[a-z][a-z0-9_]{2,40}$` before use, and are always quoted with `"`; no other identifier is ever built (constitution 1.4).
- `dp_app` holds each tenant role with `INHERIT FALSE`: on its own it reads no tenant schema (ADR-009); TS tests check a fully qualified query on tenant B under tenant A's role is refused (prepares spec 009 FR-009-11).
- `cp_provisioner` credentials from Vault (local: `.env`), never logged.
- Error texts redacted before storage, logs and API (D13).

---

## 9. Observability (spec 008 v1 part)

- Spans: one per job run and one per step, attributes `job_id`, `job_type`, `step`, `tenant_id`; the job keeps its `trace_id` (FR-008-6).
- Metrics (D14): `cp_jobs_total{type,result}`, `cp_job_attempts{type}`, `cp_job_duration_seconds{type}` (histogram; AC-002-1 p95), `cp_migration_waves_paused`, `cp_tenant_schema_versions{version}` (gauge: tenants per version). No slug or name as a label.
- Logs: one `INFO` line per step start and end, `ERROR` per failed job and paused wave, all with `job_id` and `tenant_id`. Liquibase's own logging is set to `WARN`: its `INFO` messages name tenant schemas (T09). A job's failure handling (for example tenant `FAILED`) runs before the job is marked `FAILED`, so whoever sees a failed job also sees its consequences (T09).

---

## 10. Testing approach (detailed in test-spec.md)

- Real PostgreSQL (Testcontainers, bootstrap script) for every step, grant and migration test; no mocks for isolation (constitution 7.4).
- Fault injection for AC-002-2: a test-only `StepHandler` decorator fails a chosen step N times; the end state after retry is compared with a clean run (schemas, roles, grants, `databasechangelog`, control rows).
- Idempotency (AC-002-3): each step run twice in a row, compared with once.
- Concurrency (AC-002-4): two retries or two jobs for one tenant at once; the unique index lets one through.
- Waves (AC-002-6): 10 tenants with small batches in the normal build (decided 19 Dec 2026, to limit memory); the full 100-tenant run is a `performance` test. AC-002-7 with 10 tenants and one forced failure in a batch of 4; the 5 % boundary as a unit test.
- Lint test for forbidden changeset patterns (D9) in `libs/tenant-schema`.
- AC-002-1 latency: tagged `performance` like TS-001-60.

---

## 11. Dependencies (root §10.7)

| Dependency | Use | New? |
| --- | --- | --- |
| Liquibase (already used for `control`) | `tenant` track, run per schema through its Java API | No (licence question OPEN-QUESTIONS 30 applies) |
| PostgreSQL JDBC, Spring JDBC | Second data source | No |

No new library.

---

## 12. Risks

| Risk | Impact | Mitigation |
| --- | --- | --- |
| Step 6 not built until spec 003 | Tenants become `ACTIVE` without a realm in between | D1: step recorded `SKIPPED`; spec 003 back-fills realms for existing tenants with a one-off job |
| Long-running Liquibase run on a big tenant | Users blocked | D9 lock timeout 5 s, lint rules, batched backfills |
| Worker crash mid-step | Job stuck `RUNNING` | Lease expiry and resume (D7); steps idempotent |
| 1,000 tenant roles granted to `dp_app` | Slow role checks, large catalogue | Accepted by ADR-009; measured in the wave test |
| Liquibase lock left in a tenant schema after a crash | Next run waits | Release stale `databasechangeloglock` older than the lease at step start |
| Tenant changelog owned by another team later | Versions drift | Versioned artifact, lint test and the "one version behind" rule (D10) |

---

## 13. Traceability

| Requirement | Plan section | Tests (test-spec.md) |
| --- | --- | --- |
| FR-002-1 | 6 | AC-002-1, AC-002-3 tests |
| FR-002-2, FR-002-3 | 3, 6 (D8) | AC-002-2 tests |
| FR-002-4 | 3 (D7) | AC-002-4 tests, lease-expiry test |
| FR-002-5 | 5 (D3, D4) | per-schema `databasechangelog` test |
| FR-002-6, FR-002-7 | 6 (D10, D11) | AC-002-6, AC-002-7 tests |
| FR-002-8 | 1 (D9, D10) | lint test, two-version test |
| FR-002-9 | 6 step 4 | new tenant at latest version test |
| AC-002-5 | 8 (D6) | grant tests |
