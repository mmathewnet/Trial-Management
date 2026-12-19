# 007 Tenant configuration

Tenant admins set their branding, locale and time zone in the portal; every tenant gets the subdomain `<slug>.cip.<tld>` automatically, and custom domains are planned for phase 2.

**v1 scope (basic control plane, decided 19 Dec 2026):** v1 = subdomain routing only: FR-007-6; AC-007-1 (with default settings), AC-007-6.
**v2:** settings, branding, locale and time zone, logos (FR-007-1 to FR-007-5, FR-007-7); AC-007-2 to AC-007-5.

## User stories

- As a tenant admin, I upload my logo and pick a primary colour, and my users see them in the app and on the sign-in page.
- As a tenant admin, I set the default locale, time zone and date format for my organisation.
- As a platform admin, I see and correct any tenant's configuration.

## Functional requirements

1. **FR-007-1** Settings with defaults: `display_name`, `logo` (PNG or SVG, max 512 KB, SVG sanitised), `primary_color` (hex, must reach 4.5:1 contrast on white), `default_locale` (BCP 47, default `en-US`), `time_zone` (IANA, default `UTC`), `date_format`, `support_contact_email`.
2. **FR-007-2** Settings are validated against a JSON Schema versioned in the repo; unknown keys are rejected.
3. **FR-007-3** Every change keeps the previous value (history) and is audit-logged.
4. **FR-007-4** Branding is pushed to the tenant's Keycloak realm login theme (logo and colour) within 1 minute.
5. **FR-007-5** Data-plane services read configuration through a cached endpoint (cache 60 seconds) and pick up changes without a restart.
6. **FR-007-6** Subdomain routing: the ingress maps `<slug>.cip.<tld>` to the apps; a wildcard TLS certificate covers all subdomains. Unknown or non-active subdomains show a neutral "not found" page that does not reveal whether the tenant exists.
7. **FR-007-7** Logos are stored in object storage under a tenant-prefixed path and served through the CDN.

## Data model (`control` schema)

- `tenant_settings` — `tenant_id`, `settings` (JSON), `schema_version`, `updated_by`, `updated_at`
- `tenant_settings_history` — `tenant_id`, `settings`, `changed_by`, `changed_at`

## API

| Method | Path | Purpose |
| --- | --- | --- |
| GET / PATCH | `/api/v1/tenant/settings` | Own settings (Tenant admin) |
| POST | `/api/v1/tenant/settings/logo` | Upload logo |
| GET / PATCH | `/api/v1/tenants/{id}/settings` | Any tenant (Platform admin) |
| GET | `/api/v1/tenant/settings/history` | Change history |

## Acceptance criteria

- [ ] AC-007-1 Given a new tenant, then `<slug>.cip.<tld>` serves the app over HTTPS with default settings.
- [ ] AC-007-2 Given a logo and colour change, then the app and the sign-in page show them within 1 minute.
- [ ] AC-007-3 Given an SVG logo with a script, then the script is stripped or the upload refused.
- [ ] AC-007-4 Given a colour with contrast below 4.5:1, then the change is refused with a clear message.
- [ ] AC-007-5 Given an invalid time zone or unknown key, then the request returns 422.
- [ ] AC-007-6 Given a non-existent subdomain, then the response is the same neutral page as for a suspended tenant.

## Out of scope (v1, planned phase 2)

Custom domains with automatic certificates (e.g. `app.customer.com` via cert-manager and DNS validation), custom email sender domains, per-tenant CSS.

## Open questions

- Resolved 15 Dec 2026: the product domain is cip; the full registered domain (cip.\<tld>) is still to confirm.
- Which settings must data-plane features honour in v1 (e.g. does every date shown respect the tenant time zone)?
