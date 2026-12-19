# 000 Constitution

These rules bind every spec, plan, task and line of code. Claude Code reads this section before any work; a change to it needs explicit approval from the product owner and the tech lead.

## Article 1 — Tenant isolation

1. Every tenant's business data lives only in its own Postgres schema, named `tenant_` + the slug with `-` replaced by `_` (e.g. slug `acme-labs` → `tenant_acme_labs`), read from `control.tenants.schema_name` (ADR-009). Control-plane data lives only in the `control` schema.
2. The tenant is resolved once per request, from the verified token (realm issuer and `tenant_id` claim) and the subdomain; the two must agree, or the request is rejected.
3. Database access sets the tenant inside a transaction with `SET LOCAL ROLE <tenant role>` and `SET LOCAL search_path`. Session-level `SET ROLE` or `SET search_path` is forbidden. Each tenant has its own non-login role with rights on its own schema only; the application login role inherits no tenant rights (ADR-009).
4. No application code builds SQL from a tenant name. Schema identifiers are validated against `^[a-z][a-z0-9_]{2,40}$` and always quoted.
5. Every release passes the automated cross-tenant isolation suite (spec 009). A failing isolation test blocks the release; there is no override.

## Article 2 — Identity

1. Keycloak is the only identity provider for people. Each tenant has its own realm; our operators use the `platform` realm. No service stores passwords.
2. Services trust only tokens issued by Keycloak, validated against the issuing realm's keys. Tokens from a tenant's external IdP are never accepted directly; Keycloak brokers them.
3. Roles come from a fixed v1 catalogue (spec 004). Authorization checks happen in the service, never only in the UI.
4. Platform-operator access and tenant-admin access are separate realms, separate apps and separate API scopes.

## Article 3 — Reliability of control-plane operations

1. Every multi-step operation (provisioning, migration, realm setup) is an asynchronous job with recorded steps.
2. Every step is idempotent and can be retried; a retry resumes from the failed step.
3. Concurrent operations on one tenant are prevented with a Postgres advisory lock keyed on the tenant id.

## Article 4 — Security and audit

1. Every control-plane write is audit-logged: actor, tenant, action, target, before/after, time, request id. Audit records are append-only.
2. Secrets live only in Vault (or cloud KMS). No secret in code, config files, logs or the database in plain text.
3. Least privilege: the provisioning role may run DDL; application and tenant roles may not. A tenant role can reach only its own schema.
4. Personal data is never written to logs or metrics labels.

## Article 5 — API and contracts

1. Everything the portals do is available through the versioned REST API (`/api/v1`), described in OpenAPI 3.1. The UIs have no private back door.
2. Breaking API changes need a new version; the old one is kept for at least 6 months.
3. Every error uses RFC 9457 problem details.

## Article 6 — Technology boundaries

1. Java is the main programming language. All backend services and business logic are Java 21 (Spring Boot). The Node.js BFF only aggregates, shapes responses and handles sessions for the React apps (ADR-012).
2. Python services read data and write only to their own `analytics` schema; they never write to `control` or tenant schemas and are never on a request's critical path.
3. Schema changes only through Liquibase changesets, separated into a `control` track and a `tenant` track.

## Article 7 — How we build

1. No code without an approved spec. Each spec's acceptance criteria map one-to-one to automated tests, written first.
2. Claude Code implements one task at a time and stops when a spec is ambiguous: it records an open question instead of guessing.
3. Every pull request names the spec and task it implements.
4. Tests run against a real Postgres and a real Keycloak (Testcontainers), not mocks, for anything touching isolation or identity.
5. Observability is part of done: each new operation emits a trace, metrics and structured logs (spec 008).
