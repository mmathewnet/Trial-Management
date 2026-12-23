# Open questions and out of scope

The four blocking questions were answered on 15 Dec 2026, so the build can start; the other 18 can be settled while earlier specs are built.

## Open questions

| # | Spec | Question | Blocks build? |
| --- | --- | --- | --- |
| 1 | 003 | Keycloak version and hosting (self-managed on Kubernetes or managed)? | Answered: self-managed, latest secure release |
| 2 | 003 | Realm per tenant: run a 1,000-realm load test before committing; fall back to Keycloak Organizations if it fails? | Answered: realm per tenant |
| 3 | 007 | Product domain name for tenant subdomains | Answered: cip |
| 4 | 005 | Redis for rate limiting, or limits in the API gateway (which gateway)? | Answered: Redis |
| 5 | 001 | Does suspension also block read-only access and exports? | Answered 19 Dec 2026: no; all users keep read-only access, writes are blocked |
| 6 | 001 | Can Platform support suspend, or Platform admin only? | Answered 19 Dec 2026: Platform admin only |
| 7 | 002 | Maintenance window per tenant for long migrations? | Answered 19 Dec 2026: no window; migrations run online without long locks (limit proposed in plan 002) |
| 8 | 002 | Is a tenant whose migration failed kept live on the old version, or read-only? | Answered 19 Dec 2026: stays live on the old version; app must support both versions during a wave |
| 9 | 003 | Operators sign in via our corporate IdP? | Answered 19 Dec 2026: yes (which IdP: plan 003) |
| 10 | 003 | MFA mandatory for tenant admins by default? | Answered 19 Dec 2026: not for now; off by default, tenant's choice |
| 11 | 004 | Support access to tenant data in v1, or deferred? | Answered 19 Dec 2026: deferred; none in v1 |
| 12 | 005 | Final plan names and limit numbers | Deferred: feature moved to v2 (19 Dec 2026) |
| 13 | 005 | Grace margin above 100% for Enterprise? | Deferred: feature moved to v2 (19 Dec 2026) |
| 14 | 006 | Is `compute_seconds` needed in v1? | Deferred: feature moved to v2 (19 Dec 2026) |
| 15 | 006 | Message broker (Kafka) for usage events from day one? | Deferred: feature moved to v2 (19 Dec 2026) |
| 16 | 007 | Which data-plane features must honour tenant time zone and locale in v1? | Deferred: feature moved to v2 (19 Dec 2026) |
| 17 | 008 | Service level objectives per plan | Deferred: feature moved to v2 (19 Dec 2026) |
| 18 | 008 | On-call tool for alerts | Deferred 23 Dec 2026: ignored for now; metrics and log events stay in place, alert rules are written once a tool is chosen |
| 19 | 009 | SIEM target for audit events later | Deferred: feature moved to v2 (19 Dec 2026) |
| 20 | 009 | Show operator names to tenant admins in their audit log? | Deferred: feature moved to v2 (19 Dec 2026) |
| 21 | 010 | First CRM and how it connects | Deferred: feature moved to v2 (19 Dec 2026) |
| 22 | 010 | Tenant Admin Portal path or separate host | Deferred: feature moved to v2 (19 Dec 2026) |
| 23 | 001 | Store first admin email on the tenant record (exact search only), or only in Keycloak? | Answered 19 Dec 2026: on the tenant record, exact search only |
| 24 | 001 | Validate `plan_code` before spec 005 exists: fixed configured list? | Answered 19 Dec 2026: configured list |
| 25 | 001 | Control-plane data: separate database (ADR-002) or `control` schema alongside tenant schemas? | Answered 19 Dec 2026: one database `ctms`, schema `control` (ADR-013) |
| 27 | 001 | Full lockout (realm disabled, sessions revoked) for suspension after a security incident? | Answered 19 Dec 2026: no; v1 suspension is read-only for every reason |
| 28 | 003 | AC-003-6 says a suspended tenant's realm refuses sign-in; spec 001 now keeps suspended tenants read-only with sign-in allowed. Change AC-003-6? | Answered 19 Dec 2026: yes; AC-003-6 and FR-003-4 changed |
| 26 | 003, 004 | ADR-004 keeps application roles in the data plane; specs 003/004 keep five roles in Keycloak. Align before planning 003 (see ADR-011) | Answered 19 Dec 2026: Keycloak holds only Platform admin, Platform support, Tenant admin; specs 003/004 aligned |
| 29 | 007 | Full registered domain for tenant subdomains (`cip.<tld>`): which TLD? | Answered 23 Dec 2026: `.com`; tenants at `<slug>.cip.com`, console at `admin.cip.com` |
| 30 | all | Liquibase 5 (managed by Spring Boot 4.2) is licensed FSL-1.1-ALv2, not Apache 2.0: acceptable, or stay on Liquibase 4.x / revisit ADR-012? | Answered 23 Dec 2026: accepted; stay on Liquibase 5 |
| 31 | all | CI system and git remote (for example GitHub Actions); needed for the CI gates of the test specs and the nightly latency test | Deferred 23 Dec 2026: ignored for now; CI gates and the nightly latency test are run by hand until a CI system is chosen |
| 32 | 003 | Which corporate identity provider do operators use (Entra ID, Okta, Google, other)? Until named, operators use local `platform` accounts with TOTP (plan 003 D1) | No (configuration only) |

## Decisions of 16 Dec 2026 (review of specs against root CLAUDE.md and ADRs)

| # | Question | Decision |
| --- | --- | --- |
| A | Schema naming: `tenant_<internal_id>` or `tenant_<slug>`? | `tenant_<slug>` (hyphens as underscores); recorded exception to root `CLAUDE.md` §7.7 in ADR-009 |
| B | Tenant states: spec 001, ADR-003 or root §7.21? | Spec 001's five states for v1; `MIGRATION_FAILED` is a flag; ADR-003 amended |
| C | Slug pattern (underscores invalid in subdomains, length clash) | `^[a-z][a-z0-9-]{2,30}$` |
| D | Database-level isolation between tenant schemas | One non-login role per tenant, `SET LOCAL ROLE` per transaction (ADR-009) |
| E | Missing ADRs | Decisions recorded as ADR-009 (schema naming, per-tenant roles), ADR-010 (cross-plane channels), ADR-011 (Keycloak), ADR-012 (Java, components); accepted 19 Dec 2026 |
| F | Main programming language | Java (ADR-012) |

## Out of scope for v1

- Offboarding (export, retention, schema drop)
- SAML and SCIM
- Custom roles and support impersonation
- Custom domains with automatic certificates (phase 2)
- Billing integration, pricing and invoicing
- Data residency and multiple regions
- Customer-managed encryption keys

## Next steps

1. Review this document and answer the four blocking questions.
2. Freeze the constitution and specs (tag `specs-v1.0`).
3. Claude Code generates `plan.md` and `tasks.md` per spec, in the order of the spec index, for review before any code.
