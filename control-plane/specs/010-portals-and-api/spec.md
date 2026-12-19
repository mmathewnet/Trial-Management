# 010 Tenant Admin Portal, Platform Admin Console and control-plane API

Two React apps sit on one versioned REST API: the Platform Admin Console for our operators and the Tenant Admin Portal for customers' admins; CRM and sales tools use the same API to provision tenants automatically.

**v1 scope (basic control plane, decided 19 Dec 2026):** v1 = the Platform Admin Console and the API: FR-010-1 (one app; the shared component library comes with the second app), FR-010-2 limited to v1 features (tenants: list, search, create, detail, suspend, reactivate, history; jobs; migrations; operators), FR-010-4 for the console, FR-010-5 to FR-010-8, FR-010-9 with scopes `tenants:read` and `tenants:write`; AC-010-2, AC-010-4, AC-010-5.
**v2:** Tenant Admin Portal (FR-010-3), webhooks (FR-010-10), rate limits for machine clients (FR-010-11), scopes `usage:read` and `audit:read`, console screens for plans, overrides, settings, identity providers, health and usage; AC-010-1, AC-010-3, AC-010-6.

## User stories

- As a tenant admin, I manage my users and roles, connect SSO, set branding and locale, and see usage and the audit log, without contacting support.
- As a platform operator, I do every operation in specs 001–009 from the Admin Console.
- As a CRM integration, I create a tenant when a deal closes and poll until it is active.
- As a developer, I read accurate API documentation and generate a client from it.

## Functional requirements

**Apps**

1. **FR-010-1** Two React + TypeScript + Vite apps, sharing a component library (`@cp/ui`) and an API client generated from the OpenAPI spec.
2. **FR-010-2** Platform Admin Console (`admin.cip.<tld>`, `platform` realm): tenant list and search, create tenant, tenant detail (status, plan, overrides, settings, identity, health, usage, audit), jobs, migrations, plans, operators.
3. **FR-010-3** Tenant Admin Portal (`<slug>.cip.<tld>/admin`, tenant realm): Users and roles, Single sign-on (OIDC setup with test step), Branding and regional settings, Usage vs plan, Audit log.
4. **FR-010-4** Each app has a thin Node.js BFF: OIDC code flow with PKCE, session in an HTTP-only secure cookie, forwarding to the Java API with the access token. No business logic in the BFF.
5. **FR-010-5** Accessibility: WCAG 2.1 AA. Supported browsers: latest two versions of Chrome, Edge, Firefox, Safari. Layouts usable down to 1024 px wide.
6. **FR-010-6** UI shows only actions the user's role allows, but the API still enforces every check (spec 004).

**API**

7. **FR-010-7** REST under `/api/v1`, described in one OpenAPI 3.1 document generated from the Java code and published with the docs; a CI check fails if the published spec and the implementation differ.
8. **FR-010-8** Conventions: JSON, cursor pagination (`page[size]`, `page[after]`), RFC 9457 errors, `Idempotency-Key` on all POSTs that create, `ETag` / `If-Match` on updates to prevent lost changes, long-running operations return 202 with a job resource.
9. **FR-010-9** Machine clients use OAuth2 client credentials (spec 003) with scopes: `tenants:read`, `tenants:write`, `usage:read`, `audit:read`.
10. **FR-010-10** Webhooks for integrations: `tenant.created`, `tenant.active`, `tenant.failed`, `tenant.suspended`, signed with HMAC-SHA256, retried with backoff for 24 hours.
11. **FR-010-11** Rate limits apply to machine clients too (spec 005).

## Acceptance criteria

- [ ] AC-010-1 Given a CRM client with `tenants:write`, when it creates a tenant and polls the job, then it sees `ACTIVE` and receives a `tenant.active` webhook.
- [ ] AC-010-2 Every action in the two apps maps to a documented API call; no endpoint is used by the UI that is missing from the OpenAPI spec.
- [ ] AC-010-3 Given a Tenant admin, then they can complete invite user, change role, set up OIDC with test, change branding, view usage and export audit, with no operator involvement.
- [ ] AC-010-4 Given an update with a stale `ETag`, then the API returns 412 and nothing changes.
- [ ] AC-010-5 Automated accessibility checks (axe) pass with no serious issues on every page.
- [ ] AC-010-6 Given a webhook endpoint that is down, then deliveries retry for 24 hours and each attempt is visible to operators.

## Out of scope (v1)

Public developer portal, SDKs beyond the generated TypeScript client, GraphQL, mobile apps.

## Open questions

- Which CRM goes first (Salesforce, HubSpot, other), and does it call us directly or through middleware?
- Should the Tenant Admin Portal live at `<slug>.cip.<tld>/admin` or a separate host?
