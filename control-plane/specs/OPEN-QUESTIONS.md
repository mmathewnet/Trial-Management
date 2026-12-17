# Open questions and out of scope

The four blocking questions were answered on 15 Dec 2026, so the build can start; the other 18 can be settled while earlier specs are built.

## Open questions

| # | Spec | Question | Blocks build? |
| --- | --- | --- | --- |
| 1 | 003 | Keycloak version and hosting (self-managed on Kubernetes or managed)? | Answered: self-managed, latest secure release |
| 2 | 003 | Realm per tenant: run a 1,000-realm load test before committing; fall back to Keycloak Organizations if it fails? | Answered: realm per tenant |
| 3 | 007 | Product domain name for tenant subdomains | Answered: cip |
| 4 | 005 | Redis for rate limiting, or limits in the API gateway (which gateway)? | Answered: Redis |
| 5 | 001 | Does suspension also block read-only access and exports? | No |
| 6 | 001 | Can Platform support suspend, or Platform admin only? | No |
| 7 | 002 | Maintenance window per tenant for long migrations? | No |
| 8 | 002 | Is a tenant whose migration failed kept live on the old version, or read-only? | No |
| 9 | 003 | Operators sign in via our corporate IdP? | No |
| 10 | 003 | MFA mandatory for tenant admins by default? | No |
| 11 | 004 | Support access to tenant data in v1, or deferred? | No |
| 12 | 005 | Final plan names and limit numbers | No |
| 13 | 005 | Grace margin above 100% for Enterprise? | No |
| 14 | 006 | Is `compute_seconds` needed in v1? | No |
| 15 | 006 | Message broker (Kafka) for usage events from day one? | No |
| 16 | 007 | Which data-plane features must honour tenant time zone and locale in v1? | No |
| 17 | 008 | Service level objectives per plan | No |
| 18 | 008 | On-call tool for alerts | No |
| 19 | 009 | SIEM target for audit events later | No |
| 20 | 009 | Show operator names to tenant admins in their audit log? | No |
| 21 | 010 | First CRM and how it connects | No |
| 22 | 010 | Tenant Admin Portal path or separate host | No |

## Decisions of 16 Dec 2026 (review of specs against root CLAUDE.md and ADRs)

| # | Question | Decision |
| --- | --- | --- |
| A | Schema naming: `tenant_<internal_id>` or `tenant_<slug>`? | `tenant_<slug>` (hyphens as underscores); recorded exception to root `CLAUDE.md` §7.7 in ADR-001 |
| B | Tenant states: spec 001, ADR-003 or root §7.21? | Spec 001's five states for v1; `MIGRATION_FAILED` is a flag; ADR-003 amended |
| C | Slug pattern (underscores invalid in subdomains, length clash) | `^[a-z][a-z0-9-]{2,30}$` |
| D | Database-level isolation between tenant schemas | One non-login role per tenant, `SET LOCAL ROLE` per transaction (ADR-001) |
| E | Missing ADRs 001, 002, 004, 005 | Written as Proposed drafts for review |
| F | Main programming language | Java (ADR-005) |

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
