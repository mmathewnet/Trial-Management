# 002 Schema provisioning and tenant migrations

A provisioning job turns a `REQUESTED` tenant into a working, isolated schema in under 2 minutes, and a migration runner keeps every tenant schema on the same Liquibase version.

## User stories

- As a platform admin, I watch a new tenant's provisioning step by step and retry it if a step fails.
- As an engineer, I ship a tenant schema change once and the runner applies it to every tenant safely, in waves.
- As platform support, I see which tenants are behind the latest schema version and why.

## Functional requirements

1. **FR-002-1** Provisioning job steps, in order, each idempotent:
   1. Validate the tenant record and take the tenant advisory lock
   2. `CREATE SCHEMA IF NOT EXISTS` the tenant's `schema_name` (quoted) with the provisioning DB role
   3. Create the tenant role `<schema_name>_rw` (`NOLOGIN`) if missing; grant it usage and DML on its schema only, no DDL; grant it to the application login role `WITH INHERIT FALSE, SET TRUE` (ADR-009)
   4. Run the Liquibase `tenant` track against the schema
   5. Load reference data
   6. Create the Keycloak realm and first admin (spec 003)
   7. Apply plan entitlements (spec 005) and default configuration (spec 007)
   8. Set the tenant `ACTIVE` and send the admin invite
2. **FR-002-2** Each step's status, start, end, attempt count and error are stored in `provisioning_job_steps`. A failure sets the tenant `FAILED`; retry restarts from the failed step.
3. **FR-002-3** A step retries automatically up to 3 times with exponential backoff before the job fails.
4. **FR-002-4** Jobs are executed by a worker in the Java service, picking jobs from a `control.jobs` table with `SELECT … FOR UPDATE SKIP LOCKED`. No external queue in v1.
5. **FR-002-5** Liquibase has two tracks: `control` (applied at service start-up) and `tenant` (applied per schema). Each tenant schema keeps its own `databasechangelog` table.
6. **FR-002-6** The migration runner applies a new `tenant` version to all `ACTIVE` and `SUSPENDED` tenants in waves (default: 1 canary tenant, then batches of 50, max 5 in parallel), recording per-tenant results.
7. **FR-002-7** A failed tenant migration stops only that tenant, which is flagged `MIGRATION_FAILED` in `tenant_schema_versions.status` (a flag, not a tenant lifecycle state; the tenant stays `ACTIVE` or `SUSPENDED`); the wave continues. The wave pauses automatically if more than 5% of a batch fails.
8. **FR-002-8** Tenant migrations must be backward-compatible with the previous application version (expand/contract), so services and schemas can be upgraded independently.
9. **FR-002-9** New tenants are always provisioned at the latest `tenant` version.

## Data model (`control` schema)

- `jobs` — `id`, `type` (PROVISION, MIGRATE), `tenant_id`, `status`, `payload`, `created_at`, `started_at`, `finished_at`
- `provisioning_job_steps` — `job_id`, `step`, `status`, `attempts`, `error`, `started_at`, `finished_at`
- `tenant_schema_versions` — `tenant_id`, `version`, `applied_at`, `status`
- `migration_waves` — `id`, `target_version`, `status`, `batch_size`, `failure_threshold`, `created_by`

## API

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/api/v1/jobs/{id}` | Job with steps and log |
| POST | `/api/v1/jobs/{id}:retry` | Retry from the failed step |
| GET | `/api/v1/migrations/status` | Version per tenant |
| POST | `/api/v1/migrations/waves` | Start a wave to a target version |
| POST | `/api/v1/migrations/waves/{id}:pause` / `:resume` | Control a wave |

## Acceptance criteria

- [ ] AC-002-1 Given a `REQUESTED` tenant, when provisioning runs, then the tenant is `ACTIVE` with schema, grants, latest version, realm and admin invite in under 2 minutes (p95).
- [ ] AC-002-2 Given a failure injected at any step, when the job is retried, then it resumes from that step and the end state equals a clean run.
- [ ] AC-002-3 Given any step run twice, then the result is the same as running it once.
- [ ] AC-002-4 Given two provisioning requests for one tenant at the same time, then only one job runs; the other waits or is rejected.
- [ ] AC-002-5 Given the application login role or a tenant role, when it attempts `CREATE TABLE` in a tenant schema, then Postgres refuses.
- [ ] AC-002-6 Given 100 tenants and a new version, when a wave runs, then all succeed and each tenant's version is recorded; a tenant forced to fail is flagged without stopping the others.
- [ ] AC-002-7 Given failures above 5% of a batch, then the wave pauses and an alert fires (spec 008).

## Out of scope (v1)

Automatic rollback of tenant migrations (we fix forward), migrations of the data plane's non-schema stores.

## Open questions

- Resolved 19 Dec 2026 (OPEN-QUESTIONS 7): no per-tenant maintenance window. Migrations must run online, without long locks on tenant tables; the plan for spec 002 proposes the lock-time limit and how long changes are split up.
- Resolved 19 Dec 2026 (OPEN-QUESTIONS 8): a tenant whose migration failed stays live on the old schema version, flagged for operators to retry. The application must therefore work with both the old and the new schema version during a migration wave.
