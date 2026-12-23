# Control Plane v1 — Overview

This document defines v1 of the control plane for our multitenant enterprise SaaS product: one constitution and 10 specs, ready for review and then for implementation with Claude Code. Each spec states what and why, its acceptance criteria and its open questions. Implementation plans and task lists come after the specs are approved.

The control plane manages tenants. The data plane is the business application each tenant uses; it is built alongside and lives in the same Postgres cluster.

## Decisions taken (requirements Q&A, 3 Dec 2026)

| Area | Decision |
| --- | --- |
| Tenant data isolation | One Postgres schema per tenant (`tenant_<slug>`, hyphens as underscores) and one non-login database role per tenant, assumed with `SET LOCAL ROLE`; control plane in its own `control` schema; same cluster as the data plane (ADR-009, 16 Dec 2026) |
| Tenant slug | `^[a-z][a-z0-9-]{2,30}$`, immutable; also the subdomain and realm suffix (16 Dec 2026) |
| Tenant states v1 | `REQUESTED`, `PROVISIONING`, `ACTIVE`, `SUSPENDED`, `FAILED`; migration failure is a separate flag (16 Dec 2026) |
| Main language | Java 21 for all backend services and business logic; Node.js BFF and Python analytics in limited roles only (ADR-012, 16 Dec 2026) |
| Database layout | One database `ctms`: schema `control` plus one schema per tenant; planes separated by schema grants (ADR-013, 19 Dec 2026) |
| Plane boundary | Data plane never touches `control`; uses tenant-directory, entitlements, configuration and usage APIs; events through an outbox (ADR-010) |
| Identity | Keycloak (self-managed, latest secure release), one realm per tenant, plus a `platform` realm for our operators |
| Login in v1 | Local users in each realm, and per-tenant OIDC federation (tenant's own IdP brokered by Keycloak); tested with Keycloak, compatible with Azure Entra ID and Okta |
| Later | SAML, SCIM, custom roles, offboarding, billing integration, data residency |
| Roles | Predefined: Platform admin, Platform support, Tenant admin, Tenant member, Read-only |
| Migrations | Liquibase |
| Scale target | Under 1,000 tenants; single region |
| Quotas | Warn at 80%, block at 100% of a hard limit; plan numbers are placeholders |
| Metering | Reporting and export only; billing hook defined, not connected |
| Domains | Subdomains (`acme.cip.com`) in v1; custom domains phase 2 (domain `cip.com`, 23 Dec 2026) |
| Runtime | Kubernetes, cloud-neutral; HashiCorp Vault for secrets (cloud KMS as alternative) |
| Observability | OpenTelemetry, Prometheus, Grafana, structured JSON logs |
| Compliance | Audit-ready for SOC 2 and ISO 27001; audit logs 1 year in database, 7 years archived |
| API | REST with OpenAPI 3.1; machine clients use OAuth2 client credentials |

## Technology stack

| Layer | Choice |
| --- | --- |
| Control-plane services | Java 21, Spring Boot 4, Spring Security, Gradle |
| Database | PostgreSQL 16+, Liquibase |
| Identity | Keycloak (realm per tenant) |
| Web apps | React + TypeScript + Vite: Platform Admin Console and Tenant Admin Portal, sharing a component library |
| Backend-for-frontend | Node.js, thin, no business logic |
| Analytics | Python usage-analytics service, off the critical path |
| Platform | Kubernetes, Vault, Redis (rate limits), OpenTelemetry, Prometheus, Grafana |

```mermaid
flowchart TB
  AC[Platform Admin Console] --> BFF[Node.js BFF<br/>sign-in sessions, no business logic]
  TP[Tenant Admin Portal] --> BFF
  BFF --> API[Control-plane API + job worker<br/>Java 21, Spring Boot, REST /api/v1, Liquibase]
  CRM[CRM and sales tools] -- OAuth2 client credentials --> API
  API --> KC[Keycloak, self-managed<br/>platform + t-slug realms]
  API --> PG[(PostgreSQL<br/>control + tenant_* schemas)]
  API --> VA[Vault<br/>secrets and rotation]
  API --> RD[(Redis<br/>per-tenant rate limits)]
  DP[Data-plane services] -- verifies tokens --> KC
  DP -- own tenant schema --> PG
  PY[Python usage analytics<br/>read-only] -- reads usage --> PG
```

The two portals and CRM tools all reach the control plane through one Java API; the data plane trusts Keycloak tokens and works only in its own tenant schema.

## v1 scope: basic control plane (decided 19 Dec 2026)

v1 delivers only what is needed to onboard a tenant and let its users sign in: the tenant registry and lifecycle (001), schema provisioning and migrations (002), sign-in with local Keycloak accounts (003), the three coarse roles (004), subdomain routing (007), core observability with job tracking and key alerts (008), the append-only audit log, secrets and tenant-isolation tests (009), and the Platform Admin Console with the REST API (010).

Moved to v2: customer SSO federation, plans with quotas and rate limits (005), usage metering and analytics (006), tenant branding and regional settings, per-tenant SLIs and dashboards, the tamper-evident audit chain, archive and compliance evidence, the Tenant Admin Portal, webhooks and CRM integration. Each spec starts with a "v1 scope" note naming its v1 and v2 requirements; nothing was deleted.

## Spec index

| Spec | Title | Depends on | Release |
| --- | --- | --- | --- |
| 000 | Constitution | — | v1 |
| 001 | Tenant registry and lifecycle | 000 | v1 |
| 002 | Schema provisioning and tenant migrations | 001 | v1 |
| 003 | Authentication: Keycloak realms and OIDC federation | 001 | v1 (local accounts); federation v2 |
| 004 | RBAC and access separation | 003 | v1 |
| 005 | Plans, quotas and rate limits | 001, 004 | v2 |
| 006 | Usage metering and analytics | 005 | v2 |
| 007 | Tenant configuration | 001, 004 | v1 (subdomain only); settings v2 |
| 008 | Observability and job tracking | 001, 002 | v1 (core); SLIs, dashboards v2 |
| 009 | Audit, security and compliance | all | v1 (core); hash chain, archive, evidence v2 |
| 010 | Tenant Admin Portal and control-plane API | all | v1 (Admin Console, API); Tenant Portal, webhooks v2 |
