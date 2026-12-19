# 003 Authentication: Keycloak realms and OIDC federation

Every tenant gets its own Keycloak realm at provisioning; its users sign in with local Keycloak accounts or through the tenant's own OIDC provider, and every service trusts only Keycloak-issued tokens.

**v1 scope (basic control plane, decided 19 Dec 2026):** v1 = FR-003-1, FR-003-2 (client `data-plane-web`; the `tenant-portal` client comes with the Tenant Admin Portal in v2), FR-003-3, FR-003-4, FR-003-8, FR-003-9; AC-003-1, AC-003-2, AC-003-6. Customers sign in with local Keycloak accounts only.
**v2:** OIDC federation with the tenant's own provider (FR-003-5, FR-003-6, FR-003-7, `tenant_idp_configs`), realm drift job (FR-003-10); AC-003-3, AC-003-4, AC-003-5, AC-003-7.

## User stories

- As a tenant admin, I sign in on `acme.cip.<tld>` with a local account created from my invite.
- As a tenant admin, I connect my company's OIDC provider (Azure Entra ID, Okta, Keycloak) so my users sign in with company SSO.
- As a tenant admin, I choose whether local accounts stay allowed once SSO is on.
- As a platform operator, I sign in to the Platform Admin Console through the `platform` realm, never a tenant realm.
- As a CRM integration, I call the control-plane API with OAuth2 client credentials.

## Functional requirements

1. **FR-003-1** Realm per tenant, named `t-<slug>`, created by provisioning (spec 002, step 6) through the Keycloak Admin REST API, from a versioned realm template (password policy, token lifetimes, brute-force protection, required MFA policy default off).
2. **FR-003-2** Each realm gets: client `data-plane-web` (public, PKCE), client `tenant-portal` (public, PKCE), the realm role Tenant admin (spec 004; application roles live in the data plane, ADR-004), and the first admin with a one-time invite link valid 72 hours.
3. **FR-003-3** Tokens carry the claims `tenant_id`, `tenant_slug`, `roles`; issuer = the realm URL. Access token lifetime 5 minutes, refresh 30 minutes idle.
4. **FR-003-4** Services validate a token by mapping its issuer to a known `ACTIVE` or `SUSPENDED` tenant (a suspended tenant is read-only, so its users keep signing in; spec 001 FR-001-5) (control-plane services read `control.tenants`; data-plane services use the control-plane tenant directory API through a cached Java library, never the `control` schema; ADR-010), fetching that realm's JWKS (cached 10 minutes), and checking that `tenant_id` matches the subdomain. Unknown or mismatched issuers get 401.
5. **FR-003-5** OIDC federation: a tenant admin enters issuer URL, client id, client secret, scopes and claim mappings. The control plane validates discovery, stores the secret in Vault, and configures a Keycloak identity provider in the tenant's realm. A "test connection" sign-in must succeed before the provider can be enabled.
6. **FR-003-6** First sign-in through a federated provider creates or links the Keycloak user by verified email (just-in-time), with no Keycloak role by default (application roles are assigned in the data plane, ADR-004); a group-to-role mapping may grant Tenant admin.
7. **FR-003-7** A tenant setting `local_login_allowed` (default true); when false, only federated sign-in works, except one break-glass local Tenant admin account.
8. **FR-003-8** `platform` realm: operators only, MFA mandatory, sign-in through our corporate identity provider (decided 19 Dec 2026, OPEN-QUESTIONS 9; which provider is settled in the plan).
9. **FR-003-9** Machine clients: a service-account client in the `platform` realm per integration, scopes limited (e.g. `tenants:write`), secret in Vault, rotated at least every 90 days.
10. **FR-003-10** Realm configuration drift: a nightly job compares each realm against its template version and reports differences.

## Data model (`control` schema)

- `tenant_identity` — `tenant_id`, `realm_name`, `realm_template_version`, `local_login_allowed`
- `tenant_idp_configs` — `tenant_id`, `alias`, `type` (OIDC), `issuer`, `client_id`, `secret_ref` (Vault path), `claim_mappings`, `status` (DRAFT, TESTED, ENABLED, DISABLED)

## API

| Method | Path | Purpose |
| --- | --- | --- |
| GET / PUT | `/api/v1/tenants/{id}/identity` | Realm settings, local login toggle |
| POST | `/api/v1/tenants/{id}/identity-providers` | Add OIDC provider (DRAFT) |
| POST | `/api/v1/tenants/{id}/identity-providers/{alias}:test` | Start a test sign-in |
| POST | `…/{alias}:enable` / `:disable` | Switch provider on or off |
| POST | `/api/v1/tenants/{id}/users/{userId}:reset-credentials` | Send reset link |

## Acceptance criteria

- [ ] AC-003-1 Given a newly provisioned tenant, then realm `t-<slug>` exists with both clients, the Tenant admin role and an invited admin.
- [ ] AC-003-2 Given a token from tenant A's realm, when it calls tenant B's subdomain or data, then the response is 401/403 and nothing is returned.
- [ ] AC-003-3 Given a tenant with an OIDC provider configured against a test Keycloak, when a user signs in, then a Keycloak user is created just in time and the token carries the right `tenant_id` and roles.
- [ ] AC-003-4 Given a provider that has not passed a test sign-in, then enabling it is refused.
- [ ] AC-003-5 Given `local_login_allowed = false`, then a local user cannot sign in, except the break-glass admin.
- [ ] AC-003-6 Given a suspended tenant, then its realm stays enabled: its users can still sign in and refresh tokens, and data-plane writes are refused (read-only suspension, spec 001 FR-001-5; changed 19 Dec 2026).
- [ ] AC-003-7 No IdP client secret appears in the database, logs or API responses.

## Out of scope (v1)

SAML, SCIM provisioning, custom login themes per tenant beyond logo and colours, passwordless login.

## Risks

Keycloak performance is known to degrade as realm count grows into the hundreds. Load-test with 1,000 realms before committing; the fallback is Keycloak Organizations (one realm, one organization per tenant). Decision 15 Dec 2026: realm per tenant is confirmed; the 1,000-realm load test stays a release gate.

## Open questions

- Resolved 19 Dec 2026 (OPEN-QUESTIONS 28): AC-003-6 and FR-003-4 changed to match read-only suspension: a suspended tenant's realm stays enabled and its users keep signing in.
- Resolved 19 Dec 2026 (OPEN-QUESTIONS 26): Keycloak holds only the coarse roles (Platform admin, Platform support, Tenant admin); application roles stay in the data plane (ADR-004, ADR-011). FR-003-2, FR-003-6 and AC-003-1 changed accordingly.
- Resolved 19 Dec 2026 (OPEN-QUESTIONS 9): yes, operators sign in to the `platform` realm through the corporate identity provider. Which provider, and how it connects, is settled in the plan for spec 003.
- Resolved 19 Dec 2026 (OPEN-QUESTIONS 10): not for now. MFA for tenant admins stays off by default and is left to each tenant's policy (as in FR-003-1); to be revisited later.
- Resolved 15 Dec 2026: self-managed Keycloak on Kubernetes, on the latest secure release, patched as security releases ship.
