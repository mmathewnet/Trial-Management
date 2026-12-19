--liquibase formatted sql

-- Spec 002 schema provisioning and tenant migrations, task T01 (plan 002 section 5).
-- Runs as cp_migrator. cp_app gets SELECT, INSERT, UPDATE on the new tables, no DELETE; cp_provisioner nothing.

--changeset cip:002-jobs-lease
--comment: Leases for crash recovery and the step list fixed at job creation (plan 002 D7, section 4).
ALTER TABLE control.jobs
  ADD COLUMN locked_by   varchar(100),
  ADD COLUMN lease_until timestamptz,
  ADD COLUMN steps       jsonb NOT NULL DEFAULT '[]';
CREATE UNIQUE INDEX jobs_one_active_per_tenant ON control.jobs (tenant_id) WHERE status IN ('QUEUED', 'RUNNING');
CREATE INDEX jobs_lease_idx ON control.jobs (lease_until) WHERE status = 'RUNNING';
--rollback DROP INDEX control.jobs_lease_idx;
--rollback DROP INDEX control.jobs_one_active_per_tenant;
--rollback ALTER TABLE control.jobs DROP COLUMN steps, DROP COLUMN lease_until, DROP COLUMN locked_by;

--changeset cip:002-provisioning-job-steps
--comment: Status, attempts, times and redacted error of every step (FR-002-2, plan 002 D13).
CREATE TABLE control.provisioning_job_steps (
  job_id      uuid          NOT NULL REFERENCES control.jobs (id),
  step        varchar(40)   NOT NULL,
  position    smallint      NOT NULL,
  status      varchar(12)   NOT NULL,
  attempts    int           NOT NULL DEFAULT 0,
  error       varchar(2000),
  started_at  timestamptz,
  finished_at timestamptz,
  CONSTRAINT provisioning_job_steps_pk PRIMARY KEY (job_id, step),
  CONSTRAINT provisioning_job_steps_status_chk
    CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'SKIPPED'))
);
--rollback DROP TABLE control.provisioning_job_steps;

--changeset cip:002-tenant-schema-versions
--comment: Tenant schema version and migration flag; MIGRATION_FAILED is a flag, not a lifecycle state (FR-002-7).
CREATE TABLE control.tenant_schema_versions (
  tenant_id  uuid          PRIMARY KEY REFERENCES control.tenants (id),
  version    int           NOT NULL,
  status     varchar(20)   NOT NULL,
  applied_at timestamptz   NOT NULL,
  last_error varchar(2000),
  wave_id    uuid,
  CONSTRAINT tenant_schema_versions_status_chk CHECK (status IN ('CURRENT', 'MIGRATING', 'MIGRATION_FAILED'))
);
CREATE INDEX tenant_schema_versions_version_idx ON control.tenant_schema_versions (version, status);
--rollback DROP TABLE control.tenant_schema_versions;

--changeset cip:002-migration-waves
--comment: Migration waves (FR-002-6, plan 002 D11); one RUNNING or PAUSED wave at a time.
CREATE TABLE control.migration_waves (
  id                uuid          PRIMARY KEY,
  target_version    int           NOT NULL,
  status            varchar(12)   NOT NULL,
  batch_size        int           NOT NULL DEFAULT 50,
  parallelism       int           NOT NULL DEFAULT 5,
  failure_threshold numeric(4, 3) NOT NULL DEFAULT 0.05,
  pause_reason      varchar(200),
  created_by        varchar(200)  NOT NULL,
  created_at        timestamptz   NOT NULL,
  finished_at       timestamptz,
  CONSTRAINT migration_waves_status_chk CHECK (status IN ('RUNNING', 'PAUSED', 'COMPLETED')),
  CONSTRAINT migration_waves_batch_chk CHECK (batch_size BETWEEN 1 AND 500),
  CONSTRAINT migration_waves_parallelism_chk CHECK (parallelism BETWEEN 1 AND 5)
);
CREATE UNIQUE INDEX migration_waves_one_active ON control.migration_waves ((true)) WHERE status IN ('RUNNING', 'PAUSED');
--rollback DROP TABLE control.migration_waves;

--changeset cip:002-migration-wave-tenants
--comment: Per-tenant result of a wave; batch 0 is the canary (FR-002-6).
CREATE TABLE control.migration_wave_tenants (
  wave_id   uuid        NOT NULL REFERENCES control.migration_waves (id),
  tenant_id uuid        NOT NULL REFERENCES control.tenants (id),
  batch     int         NOT NULL,
  job_id    uuid        REFERENCES control.jobs (id),
  result    varchar(12) NOT NULL,
  CONSTRAINT migration_wave_tenants_pk PRIMARY KEY (wave_id, tenant_id),
  CONSTRAINT migration_wave_tenants_result_chk CHECK (result IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED'))
);
--rollback DROP TABLE control.migration_wave_tenants;

--changeset cip:002-grants-cp-app
--comment: Least privilege for the runtime role (plan 002 section 5): no DELETE, no DDL.
GRANT SELECT, INSERT, UPDATE ON control.provisioning_job_steps, control.tenant_schema_versions,
  control.migration_waves, control.migration_wave_tenants TO cp_app;
--rollback REVOKE ALL ON control.provisioning_job_steps, control.tenant_schema_versions, control.migration_waves, control.migration_wave_tenants FROM cp_app;

--changeset cip:002-wave-checked-batch
--comment: The last batch the pause rule has judged; resuming a paused wave continues past it (task T07).
ALTER TABLE control.migration_waves ADD COLUMN checked_batch int NOT NULL DEFAULT -1;
--rollback ALTER TABLE control.migration_waves DROP COLUMN checked_batch;
