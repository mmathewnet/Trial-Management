# 008 Observability and job tracking

Every service emits traces, metrics and logs tagged with the tenant, so operators can see health, errors and service levels per tenant and follow every provisioning and migration job.

**v1 scope (basic control plane, decided 19 Dec 2026):** v1 = FR-008-1, FR-008-2, FR-008-3, FR-008-6, and from FR-008-7 the alerts "provisioning job failed after retries", "migration wave paused" and "Keycloak realm unreachable"; AC-008-1, AC-008-2, AC-008-3, AC-008-5.
**v2:** per-tenant SLIs and objectives (FR-008-4), per-tenant health (FR-008-5), the SLO-burn and usage alerts, Grafana dashboards as code (FR-008-8); AC-008-4, AC-008-6.

## User stories

- As platform support, I open a tenant and see its health, error rate and latency for the last 24 hours.
- As platform support, I follow a provisioning or migration job step by step and see why it failed.
- As an on-call engineer, I am alerted when a tenant breaches its service level or a job fails.

## Functional requirements

1. **FR-008-1** All Java, Node and Python services use OpenTelemetry for traces and metrics, exported to an OpenTelemetry Collector, then Prometheus (metrics) and a trace backend (Tempo or Jaeger).
2. **FR-008-2** Every span, log line and request metric carries `tenant_id` (never names or emails). For metrics, `tenant_id` is a label only on a defined set of per-tenant metrics, to control cardinality (under 1,000 tenants is acceptable).
3. **FR-008-3** Logs are structured JSON with `timestamp`, `level`, `service`, `trace_id`, `tenant_id`, `request_id`, `message`; personal data is masked.
4. **FR-008-4** Per-tenant service level indicators: availability (non-5xx share), p95 latency, error rate. Default objectives: 99.9% availability and p95 under 500 ms per 30 days (placeholders).
5. **FR-008-5** Health per tenant combines: tenant status, last migration result, SLI status, realm reachability. Shown as Healthy, Degraded or Down.
6. **FR-008-6** Job tracking: every job and step (spec 002) exposes status, duration, attempts and error; a job's trace id links to its full trace.
7. **FR-008-7** Alerts (to the on-call channel): provisioning job failed after retries; migration wave paused; tenant SLO burn rate high; Keycloak realm unreachable; usage anomaly (spec 006, informational).
8. **FR-008-8** Grafana dashboards, versioned as code: platform overview, tenant detail (templated by `tenant_id`), jobs and migrations.

## API

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/api/v1/tenants/{id}/health` | Health summary and SLIs |
| GET | `/api/v1/jobs?status=&type=&tenant=` | Search jobs |
| GET | `/api/v1/jobs/{id}` | Job detail with steps and trace link |

## Acceptance criteria

- [ ] AC-008-1 Given any request, then its trace spans all services it touches and carries the tenant id.
- [ ] AC-008-2 Given a log scan of a full test run, then no email address or personal name appears.
- [ ] AC-008-3 Given a provisioning job that fails after retries, then an alert fires within 2 minutes.
- [ ] AC-008-4 Given a tenant with 5% errors for 10 minutes, then its health shows Degraded and an alert fires.
- [ ] AC-008-5 Given a job id, then the Admin Console shows every step with timing and a link to its trace.
- [ ] AC-008-6 Dashboards load from the repo on a fresh Grafana.

## Out of scope (v1)

Tenant-facing status pages, per-tenant SLA credits.

## Open questions

- Final service level objectives per plan (Enterprise may need stricter targets).
- Which on-call tool receives alerts (PagerDuty, Opsgenie, Slack, Teams)?
  - Deferred 23 Dec 2026 (OPEN-QUESTIONS 18): ignored for now; alert metrics are in place, rules come with the tool.
