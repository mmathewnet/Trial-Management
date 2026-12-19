# 001 Tenant registry and lifecycle

The control plane keeps one authoritative record per tenant and moves it through a fixed set of states: requested, provisioning, active, suspended, failed. Offboarding is out of v1.

## User stories

- As a platform admin, I create a tenant with a name, slug, plan and first admin email, so a customer can start using the product.
- As a sales or CRM system, I create a tenant through the API with the same inputs, so onboarding needs no manual step.
- As a platform admin, I suspend a tenant (non-payment, security incident) and later reactivate it, with a reason recorded.
- As platform support, I find any tenant by name, slug or admin email and see its status and history.

## Functional requirements

1. **FR-001-1** A tenant has: `id` (UUID), `slug` (unique, `^[a-z][a-z0-9-]{2,30}$`, immutable, no leading/trailing or double hyphen), `display_name`, `plan_code`, `status`, `schema_name` (`tenant_` + slug with `-` → `_`), `db_role` (`<schema_name>_rw`), `realm_name` (`t-<slug>`), `subdomain` (= slug), `created_at`, `created_by`, `updated_at`.
2. **FR-001-2** Reserved slugs (`platform`, `admin`, `api`, `www`, `app`, `control`, `public`, `keycloak`) are rejected.
3. **FR-001-3** States and allowed transitions:
   - `REQUESTED → PROVISIONING` (job starts)
   - `PROVISIONING → ACTIVE` (all steps done) or `→ FAILED` (a step fails)
   - `FAILED → PROVISIONING` (retry)
   - `ACTIVE → SUSPENDED` and `SUSPENDED → ACTIVE` (with reason)
   - Any other transition is rejected with HTTP 409.
   - These five states are the whole v1 lifecycle. `CREATED` (ADR-003) is merged into `REQUESTED`; `DEACTIVATED` and the offboarding states of root `CLAUDE.md` §7.21 come with offboarding, after v1. A failed schema migration is not a tenant state: it is a separate flag (spec 002, FR-002-7).
4. **FR-001-4** Creating a tenant returns `202 Accepted` with the tenant id and a job id; provisioning runs asynchronously (spec 002, 003).
5. **FR-001-5** Suspension makes the tenant read-only for all its users. Within 60 seconds, data-plane requests that change data (any HTTP method other than `GET`, `HEAD` or `OPTIONS`) return 403 with a "tenant suspended" problem type. Users can still log in, read and export data; the realm stays enabled and sessions are kept. Data is untouched. Every suspension is read-only in v1, including suspension for a security incident.
6. **FR-001-6** Reactivation restores write access in the data plane; no data is lost.
7. **FR-001-7** Every status change writes a `tenant_status_history` row (from, to, reason, actor, time) and an audit event (spec 009).
8. **FR-001-8** Create requests accept an `Idempotency-Key` header; a repeat with the same key returns the original result.

## Data model (`control` schema)

- `tenants` — fields in FR-001-1
- `tenant_status_history` — `tenant_id`, `from_status`, `to_status`, `reason`, `actor`, `at`
- `idempotency_keys` — `key`, `request_hash`, `response`, `expires_at` (24 h)

## API

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/api/v1/tenants` | Create (202 + job id) |
| GET | `/api/v1/tenants?query=&status=&page=` | Search and list |
| GET | `/api/v1/tenants/{id}` | Details, including current job |
| POST | `/api/v1/tenants/{id}:suspend` | Suspend, body `{reason}` |
| POST | `/api/v1/tenants/{id}:reactivate` | Reactivate, body `{reason}` |
| GET | `/api/v1/tenants/{id}/history` | Status history |

## Acceptance criteria

- [ ] AC-001-1 Given a valid request, when it is submitted, then a tenant in `REQUESTED` and a job id are returned within 500 ms.
- [ ] AC-001-2 Given an existing slug or a reserved slug, when a tenant is created with it, then the API returns 409 or 422 and nothing is written.
- [ ] AC-001-3 Given an `ACTIVE` tenant, when it is suspended, then within 60 s data-plane write calls return 403 `tenant-suspended`, while its users can still log in and data-plane read calls still succeed.
- [ ] AC-001-4 Given a `SUSPENDED` tenant, when it is reactivated, then data-plane write calls succeed again and all data is intact.
- [ ] AC-001-5 Given any transition not in FR-001-3, when requested, then the API returns 409 and the state is unchanged.
- [ ] AC-001-6 Given the same `Idempotency-Key` twice, then only one tenant is created.
- [ ] AC-001-7 Every status change appears in the tenant's history and in the audit log.

## Out of scope (v1)

Offboarding (export, retention, schema drop), renaming slugs, moving tenants between clusters or regions.

## Open questions

- Resolved 19 Dec 2026 (001-1): suspension blocks writes only. All users of a suspended tenant keep read-only access (log in, read, export). The same applies to suspension for a security incident; there is no full lockout in v1 (OPEN-QUESTIONS 27, decided 19 Dec 2026).
- Resolved 19 Dec 2026: Platform admin only; Platform support can view.
- Resolved 19 Dec 2026 (001-3): `first_admin_email` is stored on the tenant record; exact-match search only; masked in logs; shown in the detail view only.
- Resolved 19 Dec 2026 (001-4): until spec 005, `plan_code` must be one of a configured list (`starter`, `growth`, `enterprise`).
- Resolved 19 Dec 2026 (001-5): one database `ctms` holding schema `control` and all tenant schemas (ADR-013).
