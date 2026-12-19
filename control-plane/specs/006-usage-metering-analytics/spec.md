# 006 Usage metering and analytics

The control plane records four usage measures per tenant (seats, API calls, storage, compute), keeps hourly and daily totals, and exposes them for reports, export and a later billing hook; a Python service analyses them off the critical path.

**v1 scope (basic control plane, decided 19 Dec 2026):** the whole spec moves to v2. v1 records no usage.

## User stories

- As a platform admin, I see each tenant's usage over time and export it as CSV.
- As a tenant admin, I see my own usage against my plan limits.
- As finance (later), I receive monthly usage per tenant through a billing hook.
- As a product manager, I see trends and unusual usage spikes across tenants.

## Functional requirements

1. **FR-006-1** Measures: `active_seats` (distinct users signed in during the day), `api_calls` (count of authenticated API requests), `storage_bytes` (hourly snapshot), `compute_seconds` (CPU time attributed per tenant, where services can attribute it).
2. **FR-006-2** Services emit usage events `{tenant_id, measure, quantity, occurred_at, event_id}` asynchronously; emission must never slow or fail a user request.
3. **FR-006-3** Data-plane services send events to a control-plane usage ingestion API (buffered and retried on their side; ADR-010), which writes them to `control.usage_events` (partitioned by day) and de-duplicates by `event_id`. Data-plane roles have no access to `control`.
4. **FR-006-4** A rollup job builds hourly and daily totals in `usage_hourly` and `usage_daily`; raw events are kept 35 days, daily totals 3 years.
5. **FR-006-5** Monthly API-call totals feed quota enforcement (spec 005) with a delay under 5 minutes.
6. **FR-006-6** CSV export per tenant and date range; JSON through the API.
7. **FR-006-7** Billing hook: at month close, a `usage.period.closed` event with per-tenant totals is written to the control-plane outbox (ADR-010, ADR-012); nothing consumes it in v1.
8. **FR-006-8** Python usage-analytics service (FastAPI or batch job, read-only database role) produces: daily trend per tenant and measure, and an anomaly flag when a day exceeds 3x the trailing 14-day median. Results go to a separate `analytics` schema, shown in the Admin Console.

## Data model

- `control.usage_events` — `event_id`, `tenant_id`, `measure`, `quantity`, `occurred_at`, `received_at`
- `control.usage_hourly`, `control.usage_daily` — `tenant_id`, `measure`, `period_start`, `quantity`
- `analytics.usage_anomalies` — `tenant_id`, `measure`, `day`, `value`, `baseline`, `score`

## API

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/api/v1/tenants/{id}/usage?measure=&from=&to=&granularity=` | Usage series |
| GET | `/api/v1/usage/export?from=&to=` | CSV for all tenants (Platform admin) |
| GET | `/api/v1/tenant/usage` | Own usage (Tenant admin) |
| GET | `/api/v1/analytics/anomalies` | Flagged anomalies |

## Acceptance criteria

- [ ] AC-006-1 Given 10,000 API calls for a tenant in an hour, then the hourly total equals 10,000 within 5 minutes of the hour's end.
- [ ] AC-006-2 Given a duplicated event, then it is counted once.
- [ ] AC-006-3 Given the metering store is unavailable, then user requests still succeed and events are retried later.
- [ ] AC-006-4 Given a month closes, then a `usage.period.closed` event with totals per tenant is published.
- [ ] AC-006-5 Given a seeded spike of 5x normal API calls, then the Python service flags it the next day.
- [ ] AC-006-6 Given a Tenant admin, then they can see only their own tenant's usage.

## Out of scope (v1)

Pricing, invoicing, payment, forecasting.

## Open questions

- Do we need `compute_seconds` in v1, given it is hard to attribute per tenant in shared services?
- Should usage events go through a message broker (Kafka) from day one, or is a database table enough for under 1,000 tenants?
