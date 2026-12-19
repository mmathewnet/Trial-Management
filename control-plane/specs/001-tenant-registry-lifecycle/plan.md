# 001 Tenant registry and lifecycle — Plan

**Spec:** [spec.md](spec.md) · **Tests:** [test-spec.md](test-spec.md)
**Status:** Decisions settled 19 Dec 2026 (D1 one database, ADR-013; D2–D9 as proposed) · **Date:** 2026-12-19
**Governing documents:** constitution (000), ADR-001, ADR-002, ADR-003, ADR-005, ADR-006, ADR-007, ADR-008, ADR-009, ADR-010, ADR-011, ADR-012, ADR-013

This plan says how spec 001 will be built. It adds no new requirements. Where the spec is silent or conflicts with an ADR, the point is listed in section 1 with a proposed default; nothing is built on those points until they are answered.

---

## 1. Decisions (settled 19 Dec 2026)

D1 was decided differently from the original proposal (see the D1 row); D2–D9 were accepted as proposed.

| # | Question | Decision | Source |
| --- | --- | --- | --- |
| D1 | **Where does control-plane data live?** ADR-002 says a separate control-plane database (`control_plane_db`, schema `public`); the specs say schema `control` in the same cluster. | **One database `ctms`** holding schema **`control`** and every tenant schema. Planes are kept apart by schema grants (ADR-013, which amends ADR-002). | ADR-002 vs spec 001 / constitution 1.1 · open question 001-5 |
| D2 | **First admin email:** the create request takes it and support searches by it, but FR-001-1 does not list it as a field. | Store `first_admin_email` (lower-cased) on `tenants`; exact-match search only (no partial match on email); never logged (masked). It is the invite address only; Keycloak owns the user afterwards (spec 003). | open question 001-3 |
| D3 | **Plan code check before spec 005 exists.** | Accept only codes from a configured list (`starter`, `growth`, `enterprise`); spec 005 replaces the list with the `plans` table. | open question 001-4 |
| D4 | **Who may suspend and reactivate** (existing open question 6). | Platform admin only in v1; Platform support can read. Easy to widen later; hard to take back. | spec 001 open question 2 |
| D5 | **Pagination:** spec 001 shows `page=`; spec 010 sets cursor pagination for all APIs. | Follow spec 010: `page[size]` (default 25, max 100) and `page[after]` (opaque cursor). | spec 010 FR-010-8 |
| D6 | **Suspend / reactivate response.** Suspension is read-only (open question 001-1, resolved 19 Dec 2026): Keycloak is not changed, so there is no multi-step operation. | Return **200** with the tenant. The status, history and audit event change in one transaction; no job. The data plane reads the status from the tenant directory and refuses writes for a suspended tenant. | FR-001-5, FR-001-6 |
| D7 | **Idempotency key scope.** | Keys are scoped to the caller (`client_id` or user id); the same key with a different body returns 422 `idempotency-key-reused`; a repeat while the first is still running returns 409 `request-in-progress`. Keys expire after 24 h. | FR-001-8 |
| D8 | **Parts owned by later specs that 001 needs now:** the `jobs` table (spec 002), audit events (spec 009), token checks and permissions (specs 003, 004), tenant directory (ADR-010). | Build a minimal version of each in 001, designed so the later spec extends it without rework (section 8). | — |
| D9 | **Java package and Gradle group.** | `com.cip.controlplane` (group `com.cip`). | — |

---

## 2. Scope

**In:** tenant registry, slug rules and derived names, the five-state lifecycle, create / search / get / suspend / reactivate / history APIs, idempotent create, status history, audit events for every status change, the tenant directory API and client library the data plane will use to see a suspension.

**Not in 001:** the job worker and provisioning steps (spec 002, FR-002-4), any Keycloak change on suspension (suspension is read-only), realm creation (spec 003), the full permission matrix (spec 004), plans (005), hash-chained audit and retention (009), webhooks and the outbox deliverer (010), offboarding (out of v1).

---

## 3. Architecture

A modular monolith (ADR-008): one Spring Boot service, `control-plane-api`, with one package per module. Each module is layered as API → application → domain ← infrastructure (root `CLAUDE.md` §4.2, §5.3). Modules call each other only through their `application` interfaces; ArchUnit tests enforce this.

```mermaid
flowchart LR
  C[Admin Console / CRM] -->|platform-realm token| API[tenant.api<br/>REST controllers]
  API --> APP[tenant.application<br/>TenantService]
  APP --> DOM[tenant.domain<br/>Tenant, TenantStatus, Slug]
  APP --> REPO[(database ctms<br/>schema control)]
  APP --> JOBS[job.application<br/>JobQueue]
  APP --> AUD[audit.application<br/>AuditRecorder]
  W[job worker] --> IDJ[identity.application<br/>RealmAccess job]
  IDJ --> KC[Keycloak Admin API]
  DP[Data plane] -->|service token| DIR[directory.api<br/>tenant directory]
  DIR --> APP
```

**Modules in 001**

| Module | Owns | Extended by |
| --- | --- | --- |
| `tenant` | Tenant registry, lifecycle, slug rules, history, search | 002 (status changes from provisioning), 005, 007 |
| `job` | `jobs` table, enqueue | 002 (worker loop with `FOR UPDATE SKIP LOCKED`, retries, provisioning steps, migration waves) |
| `audit` | `AuditRecorder`, `audit_events` table (append-only) | 009 (hash chain, retention, Keycloak events, search API) |
| `directory` | Internal tenant directory API for the data plane | 003 (issuer mapping), 005, 007 |
| `shared` | Problem details, request id, security config, `@RequiresPermission` | 004 (full matrix) |

**Repository layout**

```text
control-plane/
├── settings.gradle.kts, build.gradle.kts, gradle/libs.versions.toml, gradlew
├── services/control-plane-api/
│   └── src/main/java/com/cip/controlplane/{tenant,job,audit,directory,shared}/…
│       src/main/resources/db/changelog/control/…   (Liquibase control track)
├── libs/tenant-directory-client/                   (Java library for data-plane services)
├── local/docker-compose.yml                        (Postgres 16+, Keycloak for local runs)
└── specs/…
```

---

## 4. Domain model

**`Slug`** (value object)
- Matches `^[a-z][a-z0-9-]{2,30}$`, does not end with `-`, contains no `--`.
- Not in the reserved list (FR-001-2). The list lives in code, in one place.
- Derives: `schemaName()` = `tenant_` + slug with `-` → `_`; `dbRole()` = schema name + `_rw`; `realmName()` = `t-` + slug; `subdomain()` = slug.
- The derived schema and role names are checked again against `^[a-z][a-z0-9_]{2,40}$` (constitution 1.4) as a guard.

**`TenantStatus`** and transitions (FR-001-3), held in one table in code:

```text
REQUESTED    → PROVISIONING
PROVISIONING → ACTIVE | FAILED
FAILED       → PROVISIONING
ACTIVE       → SUSPENDED
SUSPENDED    → ACTIVE
```

`Tenant.transitionTo(target, reason, actor)` returns a `StatusChange` or throws `InvalidTransitionException`. The domain has no Spring or database dependencies. `Tenant.transitionFrom(expectedFrom, target, …)` (T12) also pins the source status, because an action means one transition: reactivate is `SUSPENDED → ACTIVE` only, although `PROVISIONING → ACTIVE` is legal for `markActive`; `markActive` and `markFailed` require `PROVISIONING`, suspend requires `ACTIVE`; `markProvisioning` relies on the table alone (`REQUESTED` or `FAILED`).

**`Tenant`** (aggregate): `id`, `slug`, `displayName`, `planCode`, `firstAdminEmail` (D2), `status`, derived names, `createdAt`, `createdBy`, `updatedAt`, `version`.

---

## 5. Data model (Liquibase `control` track, database `ctms`, schema `control`)

```sql
CREATE TABLE control.tenants (
  id                uuid PRIMARY KEY,
  slug              varchar(31)  NOT NULL UNIQUE
                    CHECK (slug ~ '^[a-z][a-z0-9-]{2,30}$' AND slug !~ '--' AND slug !~ '-$'),
  display_name      varchar(200) NOT NULL,
  plan_code         varchar(50)  NOT NULL,
  first_admin_email varchar(320) NOT NULL,                       -- D2
  status            varchar(20)  NOT NULL
                    CHECK (status IN ('REQUESTED','PROVISIONING','ACTIVE','SUSPENDED','FAILED')),
  schema_name       varchar(41)  NOT NULL UNIQUE,
  db_role           varchar(41)  NOT NULL UNIQUE,
  realm_name        varchar(33)  NOT NULL UNIQUE,
  subdomain         varchar(31)  NOT NULL UNIQUE,
  created_at        timestamptz  NOT NULL,
  created_by        varchar(200) NOT NULL,
  updated_at        timestamptz  NOT NULL,
  version           bigint       NOT NULL DEFAULT 0,
  -- Derived names must match the slug (FR-001-1), so they cannot drift even if the application is bypassed (T05)
  CHECK (schema_name = 'tenant_' || replace(slug, '-', '_') AND db_role = schema_name || '_rw'
         AND realm_name = 't-' || slug AND subdomain = slug)
);
CREATE INDEX tenants_status_idx       ON control.tenants (status);
CREATE INDEX tenants_display_name_idx ON control.tenants (lower(display_name) text_pattern_ops);
CREATE INDEX tenants_admin_email_idx  ON control.tenants (first_admin_email);
CREATE INDEX tenants_created_idx      ON control.tenants (created_at, id);   -- keyset paging (T11)

CREATE TABLE control.tenant_status_history (
  id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  tenant_id   uuid NOT NULL REFERENCES control.tenants(id),
  from_status varchar(20),                 -- NULL for the creation row
  to_status   varchar(20) NOT NULL,
  reason      varchar(500),
  actor       varchar(200) NOT NULL,
  at          timestamptz NOT NULL,
  request_id  varchar(64)
);
CREATE INDEX tenant_status_history_tenant_idx ON control.tenant_status_history (tenant_id, at);

CREATE TABLE control.idempotency_keys (
  caller          varchar(200) NOT NULL,   -- D7
  key             varchar(100) NOT NULL,
  request_hash    char(64)     NOT NULL,   -- SHA-256 of method + path + canonical body
  state           varchar(12)  NOT NULL CHECK (state IN ('IN_PROGRESS','DONE')),
  response_status int,
  response_body   jsonb,
  created_at      timestamptz  NOT NULL,
  expires_at      timestamptz  NOT NULL,
  PRIMARY KEY (caller, key)
);
CREATE INDEX idempotency_keys_expires_idx ON control.idempotency_keys (expires_at);   -- hourly cleanup (T05)

-- Minimal versions; spec 002 and spec 009 extend them (D8)
CREATE TABLE control.jobs (
  id          uuid PRIMARY KEY,
  type        varchar(40) NOT NULL,        -- PROVISION (spec 002 adds MIGRATE)
  tenant_id   uuid NOT NULL REFERENCES control.tenants(id),
  status      varchar(20) NOT NULL CHECK (status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
  payload     jsonb NOT NULL DEFAULT '{}',
  attempts    int NOT NULL DEFAULT 0,
  last_error  varchar(2000),
  run_after   timestamptz NOT NULL,
  created_at  timestamptz NOT NULL,
  started_at  timestamptz,
  finished_at timestamptz,
  trace_id    varchar(32)
);
CREATE INDEX jobs_ready_idx ON control.jobs (run_after) WHERE status = 'QUEUED';
CREATE INDEX jobs_tenant_idx ON control.jobs (tenant_id, created_at);   -- current job in the tenant detail (T09)

CREATE TABLE control.audit_events (
  id          uuid PRIMARY KEY,
  occurred_at timestamptz NOT NULL,
  actor       varchar(200) NOT NULL,
  actor_realm varchar(40)  NOT NULL,
  actor_ip    varchar(45),
  tenant_id   uuid,
  action      varchar(60)  NOT NULL,       -- tenant.create, tenant.suspend, …
  target      varchar(200) NOT NULL,
  before      jsonb,
  after       jsonb,
  result      varchar(20)  NOT NULL,
  request_id  varchar(64),
  trace_id    varchar(32)
);
```

**Database roles** (ADR-013; created by a bootstrap script run by operators, not by the application):
- `cp_migrator`: owns schema `control`, runs Liquibase at start-up (`spring.liquibase.user`); Liquibase's own `databasechangelog` tables live in `control`, with no rights for `cp_app`.
- `cp_app`: `SELECT, INSERT, UPDATE` on `tenants`, `idempotency_keys`, `jobs`; `SELECT, INSERT` on `tenant_status_history` and `audit_events`; `DELETE` on `idempotency_keys` only. No DDL. No access to any tenant schema.
- `dp_app` (data plane): no `USAGE` on schema `control`.
- `REVOKE ALL ON SCHEMA public FROM PUBLIC` and `REVOKE CREATE ON DATABASE ctms FROM PUBLIC`.
- `cp_provisioner` (tenant schema DDL) is created now but used only from spec 002.

Expired idempotency keys are deleted hourly by a scheduled task.

---

## 6. Application flows

All writes run in one transaction that changes the tenant, writes history, writes the audit event and enqueues any job, so they succeed or fail together (FR-001-7; outbox pattern of spec 009).

**Create** (`POST /api/v1/tenants`, FR-001-1, -2, -4, -8)
1. Idempotency check (section 7). A completed repeat returns the stored response.
2. Validate the body: slug rules, reserved list, plan code (D3), email format, display name length. Errors → 422.
3. Insert the tenant as `REQUESTED`, plus a history row (`NULL → REQUESTED`), an audit event `tenant.create`, and a `PROVISION` job (`QUEUED`).
4. A unique-constraint violation on slug (or any derived name) → 409 `slug-taken`; the transaction rolls back, so nothing is written.
5. Return 202, `Location: /api/v1/tenants/{id}`, body `{ tenantId, jobId, status }`.

The provisioning worker that runs `PROVISION` jobs is spec 002. 001 provides `TenantService.markProvisioning / markActive / markFailed`, the only way spec 002 changes a status.

**Suspend** (`POST /api/v1/tenants/{id}:suspend`, FR-001-5, D6)
1. Lock the tenant: `pg_advisory_xact_lock` on a 64-bit hash of the tenant id (constitution 3.3), then `SELECT … FOR UPDATE`.
2. `ACTIVE → SUSPENDED` with reason, history and audit `tenant.suspend`. No job: Keycloak is not changed, so users keep signing in.
3. Return 200 with the tenant.
4. Data plane: the tenant directory reports `SUSPENDED`; the client library's cache is at most 60 s old, so within 60 s its filter returns 403 `tenant-suspended` for every request whose method is not `GET`, `HEAD` or `OPTIONS`. Reads and exports keep working.

**Reactivate**: the same flow, `SUSPENDED → ACTIVE`; writes are allowed again once the cache refreshes. No data is touched (FR-001-6).

**Invalid transition** (FR-001-3, AC-001-5): the domain throws, the transaction rolls back, the API returns 409 `invalid-transition` with the current status; nothing is written except a `result=DENIED` audit event in a separate transaction (security-relevant attempts are audited, root §6.6).

**Search** (`GET /api/v1/tenants`): `query` matches slug (prefix), display name (case-insensitive prefix) or admin email (exact, D2); optional `status`; cursor pagination (D5), ordered by `created_at, id`. A `query` containing `@` is an exact email match; otherwise it is a prefix of slug or display name, with `%`, `_` and `\` matched literally. `query` at most 200 characters. The cursor is opaque (base64url of creation time and id). Response `{items, page: {next}}`; `next` is `null` on the last page. Bad parameters → 422 naming each one.

---

## 7. Idempotency (FR-001-8, D7)

1. Required format: 1–100 characters, `[A-Za-z0-9_-]`. Missing header is allowed (no idempotency); malformed → 422.
2. In its own short transaction, `INSERT … ON CONFLICT DO NOTHING` a row `(caller, key, hash, IN_PROGRESS)`.
3. If the row already existed: hash differs → 422 `idempotency-key-reused`; `IN_PROGRESS` → 409 `request-in-progress`; `DONE` → replay the stored status and body.
4. The response is stored and the row set to `DONE` **in the create transaction itself** (changed in T10 from "after it commits"), so a committed tenant always has its stored answer. If create fails with a client error (a problem such as `slug-taken`), that problem is stored too, so a retry gets the same answer. On a server error the row is deleted so the caller can retry.
5. A row still `IN_PROGRESS` after 5 minutes (`cp.idempotency.in-progress-timeout`) is treated as abandoned and replaced; without this, a crash mid-request would block the key for 24 hours. Expired rows are likewise replaced on use.
6. Replays carry `Idempotent-Replayed: true` and, for a 202, the original `Location`. The request hash is SHA-256 of method, path and the body as JSON with keys sorted, so property order and whitespace do not matter.

---

## 8. Minimal pieces for later specs (D8)

| Piece | In 001 | Later spec adds |
| --- | --- | --- |
| `jobs` | Table and `JobQueue.enqueue(…)` in the caller's transaction (`MANDATORY`); create adds a `PROVISION` job | 002: worker loop with `SKIP LOCKED`, retry with backoff, `provisioning_job_steps`, provisioning handler, waves, `/jobs` API |
| Audit | `AuditRecorder.record(…)` writing `audit_events` in the caller's transaction (`MANDATORY`: refused outside one); app role INSERT/SELECT only. `actor` is `user:<keycloak user id>` for a token with a session (`sid`), `client:<client id>` for a client-credentials token, `system` (realm `internal`) for work without a caller; `request_id` and `trace_id` come from the log context | 009: hash chain, monthly partitions, archive, Keycloak events, search API |
| Authentication | Spring resource server accepting `platform`-realm tokens only for `/api/v1/tenants/**` | 003: per-tenant issuers via the directory |
| Authorization | `@RequiresPermission` with `tenant:create`, `tenant:read`, `tenant:suspend`, `tenant:reactivate`; role map (realm roles of realm `platform`, names decided 19 Dec 2026): `platform-admin` all, `platform-support` `tenant:read`; machine scopes `tenants:write` → create, `tenants:read` → read | 004: full matrix and build-time check across all endpoints |
| Tenant directory | `GET /internal/v1/tenant-directory/{slug}` → `{ tenantId, status, schemaName, dbRole, realmName }`, service-account tokens with scope `directory:read` only; `libs/tenant-directory-client` with 60 s cache, last-known-good fallback, and a servlet filter (T14): `ACTIVE` passes; `SUSPENDED` passes `GET`, `HEAD`, `OPTIONS` and answers other methods with 403 `tenant-suspended`; other statuses 403 `tenant-not-active`; unknown tenant 404 `tenant-not-found`; directory down with nothing cached 503. The library is plain Java (no Spring, no JDBC, checked by an architecture test), caches every answer, including "not found", for at most 60 s (a longer setting is refused), keeps the last known answer for when the directory is down, and gets `dp-service` tokens by client credentials. Malformed, reserved and unknown slugs all get the same 404 from the API | 003: lookup by issuer; 005 / 007: entitlements and settings |

---

## 9. API contract

All paths under `/api/v1`, JSON, errors as RFC 9457 problem details with `type` URIs under `/problems/`. Every response carries `X-Request-Id` (echoed or generated). OpenAPI 3.1 is generated from the code (springdoc); a test fails if the committed `openapi.yaml` differs from the generated document.

| Method | Path | Permission | Success | Errors |
| --- | --- | --- | --- | --- |
| POST | `/tenants` | `tenant:create` | 202 `{tenantId, jobId, status}` + `Location` | 401, 403, 409 `slug-taken`, 409 `request-in-progress`, 422 `validation-error`, 422 `slug-reserved`, 422 `idempotency-key-reused` |
| GET | `/tenants?query=&status=&page[size]=&page[after]=` | `tenant:read` | 200 `{items, page:{next}}` | 401, 403, 422 |
| GET | `/tenants/{id}` | `tenant:read` | 200 tenant + `currentJob {id, type, status}` | 401, 403, 404 |
| POST | `/tenants/{id}:suspend` | `tenant:suspend` | 200 tenant | 401, 403, 404, 409 `invalid-transition`, 422 (reason missing, 1–500 chars) |
| POST | `/tenants/{id}:reactivate` | `tenant:reactivate` | 200 tenant | same as suspend |
| GET | `/tenants/{id}/history` | `tenant:read` | 200 list, newest first | 401, 403, 404 |
| GET | `/internal/v1/tenant-directory/{slug}` | scope `directory:read` | 200 entry | 401, 403, 404 |

**Problem types** (task T06; `com.cip.controlplane.shared.error.ProblemType`). Every problem has `type` (`/problems/<name>`), a fixed `title`, `status`, a fixed `detail`, `instance` (the request path) and `requestId`; validation problems add `errors: [{field, message}]` without the rejected values. Exception messages are logged on the server and never returned.

| Type | Status | Raised by |
| --- | --- | --- |
| `validation-error` | 422 | Invalid or unreadable body, bad query parameter (framework 400s are answered as 422) |
| `not-found` | 404 | Unknown id, malformed id in the path, unknown path |
| `method-not-allowed` / `not-acceptable` / `unsupported-media-type` / `payload-too-large` | 405 / 406 / 415 / 413 | Framework |
| `unauthenticated` / `forbidden` | 401 / 403 | Security (T07) |
| `slug-taken`, `request-in-progress`, `invalid-transition` | 409 | Tenant registry (T09, T10, T12) |
| `slug-reserved`, `idempotency-key-reused` | 422 | Tenant registry (T09, T10) |
| `service-unavailable` | 503 | Framework |
| `internal-error` | 500 | Anything unexpected |

`tenant-suspended` (403) is returned by the data-plane filter in `libs/tenant-directory-client` (T14), not by this service.

**Request id**: a caller's `X-Request-Id` is kept if it matches `[A-Za-z0-9._-]{1,64}`; otherwise a UUID is generated. It is echoed in the response, logged as `request_id` and stored with audit and history rows.

**Create request**

```json
{
  "slug": "acme-labs",
  "displayName": "Acme Labs",
  "planCode": "growth",
  "firstAdminEmail": "admin@acme.example"
}
```

**Tenant response** (no email in list responses; full email in detail only)

```json
{
  "id": "4f1c…",
  "slug": "acme-labs",
  "displayName": "Acme Labs",
  "planCode": "growth",
  "status": "REQUESTED",
  "subdomain": "acme-labs",
  "createdAt": "2026-12-19T10:00:00Z",
  "currentJob": { "id": "9a2e…", "type": "PROVISION", "status": "QUEUED" }
}
```

`schemaName`, `dbRole` and `realmName` are infrastructure metadata: returned only by the internal directory API, never by the public API (root §7.2).

A 404 is returned for an unknown id, and also for a malformed UUID, so ids cannot be probed.

---

## 10. Security

- Authentication: OAuth2 resource server (T07). Trusted issuers are realms of our own Keycloak (`cp.security.keycloak-url`): `platform` and `t-<slug>`; anything else, including `master`, gets 401. Each token is checked against its realm's keys, issuer and expiry (clock skew 30 s). `/api/v1/tenants/**` and `/internal/**` accept only `platform`-realm tokens; a valid tenant-realm token gets 403 (constitution 2.4, spec 004 FR-004-3).
- Authorization: `@RequiresPermission` on every controller method, enforced by an interceptor before the method runs, never only in the UI. Permissions come only from `platform`-realm roles (`realm_access.roles`) and client scopes (`scope`). An `/api` or `/internal` endpoint without the annotation is refused at run time, and TS-001-53 fails the build.
- Input: bean validation on every field; request body size limit 16 KB; unknown JSON properties rejected.
- SQL: Spring JDBC with bound parameters only. No SQL is built from slugs or names; schema names are never used in SQL in this spec.
- Secrets: database and Keycloak admin credentials from Vault (local dev: environment variables from an untracked `.env`).
- Personal data: `first_admin_email` is masked in logs (`a***@acme.example`), never a metric label, never in error messages.
- Errors: no stack traces, SQL or internal names in responses (root §5.6).

---

## 11. Observability (constitution 7.5, spec 008)

- Traces: one span per request and per job run, with `tenant_id` and `job_id` attributes; the job stores its `trace_id`.
- Metrics: `cp_tenant_transitions_total{from,to}`, `cp_tenant_create_seconds` (histogram), `cp_jobs_total{type,result}`, `cp_job_attempts`, `cp_directory_cache_age_seconds` (client). No tenant name, slug or email as a label.
- Logs: JSON with `timestamp, level, service, trace_id, tenant_id, request_id, message`.
- Health: `/actuator/health` with database and Keycloak checks.
- Built in T16: OpenTelemetry through Micrometer (`spring-boot-starter-opentelemetry`); every request is a span, and tenant operations tag it and the log context with `tenant_id`. Export is off unless configured: traces with `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT`, metrics with `CP_OTLP_METRICS_ENABLED=true` and `CP_OTLP_METRICS_URL`. Log JSON fields: `@timestamp`, `level`, `service`, `trace_id`, `span_id`, `tenant_id`, `request_id`, `message`. `cp_tenant_transitions_total{from,to}` (`from=none` for creation) and `cp_tenant_create_seconds` are recorded; `cp_jobs_total` and `cp_job_attempts` come with the worker in spec 002; the library offers `TenantDirectory.oldestCacheAge()` for data-plane services to publish `cp_directory_cache_age_seconds`. TS-001-38 is a Gradle task (`scanTestLogs`, part of `check`) that scans all test logs for email addresses and tokens.
- OpenAPI (T16): springdoc generates OpenAPI 3.1; the document endpoint is off in production (`CP_API_DOCS_ENABLED`). The committed `services/control-plane-api/openapi.yaml` must equal it (TS-001-62); regenerate with `./gradlew test -PopenapiUpdate` after an intended API change.

---

## 12. Dependencies (root §10.7)

| Dependency | Why | Already in the stack? |
| --- | --- | --- |
| Spring Boot 4 (web, validation, security, oauth2-resource-server, jdbc, actuator) | Service framework | Yes (ADR-012) |
| Liquibase | Control-track migrations | Yes (ADR-012). Note: version 5 (managed by Spring Boot 4.2) is licensed FSL-1.1-ALv2, not Apache 2.0; internal use is permitted, only a product competing with Liquibase is not. Confirm with whoever approves licences. |
| PostgreSQL JDBC driver | Database access | Yes |
| springdoc-openapi | OpenAPI 3.1 generated from code (spec 010 FR-010-7) | New |
| Micrometer + OpenTelemetry | Metrics and traces (spec 008) | Yes |
| Testcontainers (PostgreSQL) + `testcontainers-keycloak` | Real Postgres and Keycloak in tests (constitution 7.4) | Testcontainers yes; the Keycloak module is new (community-maintained, Apache 2.0) |
| ArchUnit | Enforce module and layer boundaries (ADR-008) | New |

Spring Data JPA is deliberately not used: plain Spring JDBC keeps SQL explicit, which suits the later `SET LOCAL ROLE` work.

---

## 13. Local development

`local/docker-compose.yml` runs PostgreSQL 16+ (one database `ctms`, roles from section 5) and Keycloak with an imported `platform` realm and test clients. `./gradlew bootRun` starts the service against it. Tests do not use docker-compose; they start their own containers.

Requires JDK 21 and Docker Desktop (WSL 2 backend).

---

## 14. Risks

| Risk | Impact | Mitigation |
| --- | --- | --- |
| Read-only suspension during a security incident | A compromised account can still sign in and read data | Accepted for v1 (open question 001-1); full lockout is OPEN-QUESTIONS 27; Keycloak admins can still disable a user by hand |
| Directory cache delay | Suspended tenant usable up to 60 s | Accepted by FR-001-5; cache age is a metric |
| Minimal job/audit pieces clash with 002/009 designs | Rework | Tables designed from the 002/009 data models; reviewed with those plans |
| First admin email is personal data in the control plane | Privacy exposure | Exact search only, masked logs, detail view only (D2) |
| AC-001-1 latency on shared CI runners | Flaky test | Latency test tagged `performance`, run against a dedicated environment; functional tests have no timing assertions |
| One database for both planes (ADR-013): a grant mistake exposes `control` to the data plane | Plane boundary broken | Grant tests TS-001-42 and TS-001-44 on every merge; bootstrap script reviewed |
| Advisory-lock key is a hash of a UUID | Rare collisions serialise two tenants | Harmless (only waits); documented |

---

## 15. Traceability

| Requirement | Plan section | Tests ([test-spec.md](test-spec.md)) |
| --- | --- | --- |
| FR-001-1 | 4, 5 | TS-001-10 … 13 |
| FR-001-2 | 4 | TS-001-02, TS-001-14 |
| FR-001-3 | 4, 6 | TS-001-05, TS-001-15 |
| FR-001-4 | 6, 9 | TS-001-01 |
| FR-001-5 | 6, 8 | TS-001-03, TS-001-21 |
| FR-001-6 | 6 | TS-001-04 |
| FR-001-7 | 5, 6 | TS-001-07, TS-001-22 |
| FR-001-8 | 7 | TS-001-06, TS-001-16 … 18 |

Each acceptance criterion AC-001-n maps to exactly one acceptance test TS-001-0n (constitution 7.1).
