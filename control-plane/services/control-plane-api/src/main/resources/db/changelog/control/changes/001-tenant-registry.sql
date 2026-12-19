--liquibase formatted sql

-- Spec 001 tenant registry and lifecycle, task T05 (plan section 5).
-- Runs as cp_migrator, the owner of schema control. cp_app gets only the rights granted at the end.

--changeset cip:001-tenants
--comment: Tenant registry (FR-001-1). Derived names are checked against the slug so they cannot drift.
CREATE TABLE control.tenants (
  id                uuid         PRIMARY KEY,
  slug              varchar(31)  NOT NULL,
  display_name      varchar(200) NOT NULL,
  plan_code         varchar(50)  NOT NULL,
  first_admin_email varchar(320) NOT NULL,
  status            varchar(20)  NOT NULL,
  schema_name       varchar(41)  NOT NULL,
  db_role           varchar(41)  NOT NULL,
  realm_name        varchar(33)  NOT NULL,
  subdomain         varchar(31)  NOT NULL,
  created_at        timestamptz  NOT NULL,
  created_by        varchar(200) NOT NULL,
  updated_at        timestamptz  NOT NULL,
  version           bigint       NOT NULL DEFAULT 0,
  CONSTRAINT tenants_slug_uk        UNIQUE (slug),
  CONSTRAINT tenants_schema_name_uk UNIQUE (schema_name),
  CONSTRAINT tenants_db_role_uk     UNIQUE (db_role),
  CONSTRAINT tenants_realm_name_uk  UNIQUE (realm_name),
  CONSTRAINT tenants_subdomain_uk   UNIQUE (subdomain),
  CONSTRAINT tenants_slug_chk
    CHECK (slug ~ '^[a-z][a-z0-9-]{2,30}$' AND slug !~ '--' AND slug !~ '-$'),
  CONSTRAINT tenants_status_chk
    CHECK (status IN ('REQUESTED', 'PROVISIONING', 'ACTIVE', 'SUSPENDED', 'FAILED')),
  CONSTRAINT tenants_derived_names_chk
    CHECK (schema_name = 'tenant_' || replace(slug, '-', '_')
       AND db_role     = 'tenant_' || replace(slug, '-', '_') || '_rw'
       AND realm_name  = 't-' || slug
       AND subdomain   = slug)
);
CREATE INDEX tenants_status_idx       ON control.tenants (status);
CREATE INDEX tenants_display_name_idx ON control.tenants (lower(display_name) text_pattern_ops);
CREATE INDEX tenants_admin_email_idx  ON control.tenants (first_admin_email);
--rollback DROP TABLE control.tenants;

--changeset cip:001-tenant-status-history
--comment: Append-only status history (FR-001-7). cp_app may only INSERT and SELECT.
CREATE TABLE control.tenant_status_history (
  id          bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  tenant_id   uuid         NOT NULL REFERENCES control.tenants (id),
  from_status varchar(20),
  to_status   varchar(20)  NOT NULL,
  reason      varchar(500),
  actor       varchar(200) NOT NULL,
  at          timestamptz  NOT NULL,
  request_id  varchar(64)
);
CREATE INDEX tenant_status_history_tenant_idx ON control.tenant_status_history (tenant_id, at);
--rollback DROP TABLE control.tenant_status_history;

--changeset cip:001-idempotency-keys
--comment: Idempotency keys per caller (FR-001-8, plan D7). Expired rows are deleted hourly.
CREATE TABLE control.idempotency_keys (
  caller          varchar(200) NOT NULL,
  key             varchar(100) NOT NULL,
  request_hash    char(64)     NOT NULL,
  state           varchar(12)  NOT NULL,
  response_status int,
  response_body   jsonb,
  created_at      timestamptz  NOT NULL,
  expires_at      timestamptz  NOT NULL,
  CONSTRAINT idempotency_keys_pk        PRIMARY KEY (caller, key),
  CONSTRAINT idempotency_keys_state_chk CHECK (state IN ('IN_PROGRESS', 'DONE'))
);
CREATE INDEX idempotency_keys_expires_idx ON control.idempotency_keys (expires_at);
--rollback DROP TABLE control.idempotency_keys;

--changeset cip:001-jobs
--comment: Minimal job table (plan D8); spec 002 adds the worker, steps and job types.
CREATE TABLE control.jobs (
  id          uuid          PRIMARY KEY,
  type        varchar(40)   NOT NULL,
  tenant_id   uuid          NOT NULL REFERENCES control.tenants (id),
  status      varchar(20)   NOT NULL,
  payload     jsonb         NOT NULL DEFAULT '{}',
  attempts    int           NOT NULL DEFAULT 0,
  last_error  varchar(2000),
  run_after   timestamptz   NOT NULL,
  created_at  timestamptz   NOT NULL,
  started_at  timestamptz,
  finished_at timestamptz,
  trace_id    varchar(32),
  CONSTRAINT jobs_status_chk CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED'))
);
CREATE INDEX jobs_ready_idx ON control.jobs (run_after) WHERE status = 'QUEUED';
--rollback DROP TABLE control.jobs;

--changeset cip:001-audit-events
--comment: Minimal append-only audit log (plan D8); spec 009 adds the hash chain, partitions and retention.
CREATE TABLE control.audit_events (
  id          uuid         PRIMARY KEY,
  occurred_at timestamptz  NOT NULL,
  actor       varchar(200) NOT NULL,
  actor_realm varchar(40)  NOT NULL,
  actor_ip    varchar(45),
  tenant_id   uuid,
  action      varchar(60)  NOT NULL,
  target      varchar(200) NOT NULL,
  before      jsonb,
  after       jsonb,
  result      varchar(20)  NOT NULL,
  request_id  varchar(64),
  trace_id    varchar(32)
);
--rollback DROP TABLE control.audit_events;

--changeset cip:001-grants-cp-app
--comment: Least-privilege rights for the runtime role (plan section 5, ADR-013). No DDL, no TRUNCATE.
GRANT SELECT, INSERT, UPDATE ON control.tenants, control.jobs, control.idempotency_keys TO cp_app;
GRANT DELETE ON control.idempotency_keys TO cp_app;
GRANT SELECT, INSERT ON control.tenant_status_history, control.audit_events TO cp_app;
--rollback REVOKE ALL ON control.tenants, control.jobs, control.idempotency_keys, control.tenant_status_history, control.audit_events FROM cp_app;

--changeset cip:001-jobs-tenant-idx
--comment: Finds a tenant's current job for the tenant detail view (task T09).
CREATE INDEX jobs_tenant_idx ON control.jobs (tenant_id, created_at);
--rollback DROP INDEX control.jobs_tenant_idx;

--changeset cip:001-tenants-created-idx
--comment: Keyset paging of the tenant list in creation order (task T11).
CREATE INDEX tenants_created_idx ON control.tenants (created_at, id);
--rollback DROP INDEX control.tenants_created_idx;
