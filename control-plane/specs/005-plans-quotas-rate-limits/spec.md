# 005 Plans, quotas and rate limits

Each tenant is on a plan that sets four limits (users, storage, API calls per month, request rate); tenants are warned at 80% and blocked at 100%, and operators can override a limit per tenant.

**v1 scope (basic control plane, decided 19 Dec 2026):** the whole spec moves to v2. In v1 a tenant only carries a `plan_code` from a configured list (spec 001, plan D3); no limits are enforced.

## Plan catalogue (placeholder numbers — product to confirm)

| Limit | Starter | Growth | Enterprise |
| --- | --- | --- | --- |
| Active users | \[25\] | \[250\] | \[Unlimited, contract\] |
| Storage (GB) | \[10\] | \[100\] | \[1,000\] |
| API calls per month | \[100,000\] | \[1,000,000\] | \[10,000,000\] |
| Rate limit (requests/second, burst) | \[10 / 20\] | \[50 / 100\] | \[200 / 400\] |

## Functional requirements

1. **FR-005-1** Plans are versioned records in `control.plans`; changing a plan's limits creates a new version and does not alter tenants on the old version until migrated by an admin.
2. **FR-005-2** A tenant's effective limit = its plan limit, unless a per-tenant override exists (with reason, actor and optional expiry date).
3. **FR-005-3** Users: inviting or enabling a user beyond the limit is refused with a problem type `quota-exceeded`.
4. **FR-005-4** Storage: measured hourly per schema (`pg_total_relation_size` across the schema) plus object storage if used; at 100%, writes that add data are refused, reads and deletes continue.
5. **FR-005-5** API calls per month: counted by metering (spec 006); at 100%, further calls return 429 until the next calendar month or an override.
6. **FR-005-6** Rate limit: token bucket per tenant in a Spring filter backed by Redis (decided 15 Dec 2026), returning 429 with a `Retry-After` header.
7. **FR-005-7** At 80% and 100% of any limit, notify the tenant admins (email and portal banner) and raise an event for operators; each threshold notifies once per period.
8. **FR-005-8** Changing a tenant's plan applies new limits within 1 minute and is audit-logged.
9. **FR-005-9** Data-plane services read effective limits through a cached `entitlements` endpoint or library (cache 60 seconds); they do not query `control` tables directly.

## Data model (`control` schema)

- `plans` — `code`, `version`, `name`, `limits` (JSON), `active`
- `tenant_plans` — `tenant_id`, `plan_code`, `plan_version`, `since`
- `tenant_limit_overrides` — `tenant_id`, `limit_key`, `value`, `reason`, `actor`, `expires_at`
- `quota_notifications` — `tenant_id`, `limit_key`, `threshold`, `period`, `sent_at`

## API

| Method | Path | Purpose |
| --- | --- | --- |
| GET / POST | `/api/v1/plans` | List and create plan versions |
| PUT | `/api/v1/tenants/{id}/plan` | Change a tenant's plan |
| POST / DELETE | `/api/v1/tenants/{id}/overrides` | Manage overrides |
| GET | `/api/v1/tenants/{id}/entitlements` | Effective limits and current usage |
| GET | `/api/v1/tenant/usage` | Own usage vs limits (Tenant admin) |

## Acceptance criteria

- [ ] AC-005-1 Given a Starter tenant with 25 active users, when a 26th is invited, then the request is refused with `quota-exceeded`.
- [ ] AC-005-2 Given usage crosses 80%, then tenant admins are notified once, and again only on crossing 100%.
- [ ] AC-005-3 Given a tenant over its rate limit, then requests get 429 with `Retry-After`, and other tenants are unaffected.
- [ ] AC-005-4 Given an override with an expiry date, then the plan limit applies again after expiry.
- [ ] AC-005-5 Given a plan change, then new limits apply within 1 minute and the change is audit-logged.
- [ ] AC-005-6 Given storage at 100%, then inserts are refused while reads and deletes still work.

## Out of scope (v1)

Self-service plan upgrades, prices and invoices, feature flags per plan (may be added as a later spec).

## Open questions

- Final plan names and numbers.
- Should Enterprise tenants get a grace margin (e.g. 110%) before blocking?
- Resolved 15 Dec 2026: Redis is added for per-tenant rate limits.
