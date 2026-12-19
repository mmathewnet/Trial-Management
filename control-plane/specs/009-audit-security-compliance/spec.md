# 009 Audit, security and compliance

Every control-plane action is recorded in a tamper-evident audit log that operators and tenant admins can search, secrets live only in Vault with scheduled rotation, and an automated suite proves on every release that tenants cannot reach each other's data.

**v1 scope (basic control plane, decided 19 Dec 2026):** v1 = FR-009-1, FR-009-2, FR-009-3 without the hash chain (append-only by grants), FR-009-7, FR-009-9, FR-009-10, FR-009-11; AC-009-1, AC-009-2, AC-009-5, AC-009-6.
**v2:** hash chain and its daily check (rest of FR-009-3), retention and archive (FR-009-4), Keycloak events in the audit log (FR-009-5), tenant-visible audit log (FR-009-6), rotation schedule (FR-009-8), controls register and evidence (FR-009-12, FR-009-13); AC-009-3, AC-009-4, AC-009-7.

## User stories

- As a platform admin, I search who did what, to which tenant, and when.
- As a tenant admin, I see and export the audit log for my own tenant only.
- As a security officer, I hand auditors evidence for SOC 2 and ISO 27001 controls without manual collection.
- As an engineer, I know a release cannot ship if tenant isolation is broken.

## Functional requirements

**Audit log**

1. **FR-009-1** Event fields: `id`, `occurred_at`, `actor` (user id, realm, or service client), `actor_ip`, `tenant_id`, `action` (e.g. `tenant.suspend`), `target`, `before`, `after`, `result`, `request_id`, `trace_id`.
2. **FR-009-2** Events are written in the same transaction as the change they record (outbox pattern), so no change happens without its event.
3. **FR-009-3** The `audit_events` table is append-only: the application role has INSERT and SELECT only. Each row stores a hash chained to the previous row's hash per day; a daily job verifies the chain.
4. **FR-009-4** Retention: 1 year in Postgres (partitioned by month), then archived to object storage with write-once retention for 7 years.
5. **FR-009-5** Keycloak admin and login events (sign-in, failed sign-in, role change) are forwarded into the same audit log.
6. **FR-009-6** Tenant-visible audit log: tenant admins search and export (CSV, JSON) events where `tenant_id` is their own; platform-internal fields (operator IPs, internal notes) are hidden.

**Secrets and keys**

7. **FR-009-7** Secrets (DB credentials, Keycloak admin credentials, IdP client secrets, API client secrets) are stored in Vault; services fetch them at start-up and on rotation. Database credentials use Vault dynamic secrets (lifetime 24 hours).
8. **FR-009-8** Rotation: IdP and API client secrets at least every 90 days, signing keys in Keycloak every 90 days with overlap; rotation is audit-logged.
9. **FR-009-9** Data encrypted in transit (TLS 1.2+ everywhere, including to Postgres) and at rest (disk or cloud encryption).

**Isolation proof**

10. **FR-009-10** An automated isolation suite runs in CI on every merge and nightly against staging. It provisions two tenants and, for every API endpoint and data-plane repository method, tries to read or change tenant B's data with tenant A's token and context. Any success fails the build.
11. **FR-009-11** Database-level check (tested directly): the application login role with no tenant role set can read no tenant schema; with tenant A's role set (`SET LOCAL ROLE`), a fully qualified query on tenant B's schema is refused; no tenant role or data-plane role can read the `control` schema.

**Compliance evidence**

12. **FR-009-12** A controls register maps SOC 2 and ISO 27001 controls to evidence produced automatically: CI isolation results, access reviews (quarterly export of operator roles), audit-chain verification results, secret rotation logs, change history (pull requests linked to specs).
13. **FR-009-13** Evidence reports are generated monthly and stored with the audit archive.

## API

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/api/v1/audit?tenant=&actor=&action=&from=&to=` | Search (Platform admin, support) |
| GET | `/api/v1/tenant/audit?…` | Own tenant's events (Tenant admin) |
| GET | `/api/v1/audit/export?format=csv` | Export |
| GET | `/api/v1/compliance/evidence?period=` | Evidence reports |

## Acceptance criteria

- [ ] AC-009-1 Given any control-plane write, then exactly one audit event exists with all fields filled.
- [ ] AC-009-2 Given the application role, when it runs UPDATE or DELETE on `audit_events`, then Postgres refuses.
- [ ] AC-009-3 Given a row altered directly in the database, then the next chain verification reports it.
- [ ] AC-009-4 Given a tenant admin, then the audit search returns only that tenant's events, without internal fields.
- [ ] AC-009-5 Given the isolation suite, then it covers 100% of API endpoints (checked against the OpenAPI spec) and blocks merge on any failure.
- [ ] AC-009-6 Given a scan of the repo, config and database, then no plain-text secret is found.
- [ ] AC-009-7 Given a rotated IdP secret, then sign-ins keep working without downtime.

## Out of scope (v1)

Customer-managed encryption keys, SIEM integration (events can be exported), a formal audit itself.

## Open questions

- Which SIEM, if any, should receive audit events later?
- Must tenant admins see operator actions on their tenant (e.g. "suspended by platform") with the operator's name, or only "platform"?
