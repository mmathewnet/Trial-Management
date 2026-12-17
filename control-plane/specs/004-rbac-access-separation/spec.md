# 004 RBAC and access separation

v1 ships five fixed roles: two for our operators in the `platform` realm and three for customers in each tenant realm, and every API endpoint declares which permissions it needs.

## Role catalogue

| Role | Realm | Can | Cannot |
| --- | --- | --- | --- |
| Platform admin | `platform` | Everything in the control plane: create, suspend, reactivate tenants; change plans; run migrations; manage operators | Read tenant business data |
| Platform support | `platform` | View tenants, jobs, health, audit; retry failed jobs | Create, suspend or change tenants; see secrets |
| Tenant admin | `t-<slug>` | Manage own users and roles, SSO, settings, branding; view own usage and audit log | Anything outside own tenant; change plan or quotas |
| Tenant member | `t-<slug>` | Use the product (data plane) | Tenant administration |
| Read-only | `t-<slug>` | View data and own tenant's settings | Any write |

## Functional requirements

1. **FR-004-1** Roles are realm roles defined by the realm template; permissions are defined in code as a fixed role-to-permission map (e.g. `tenant:suspend`, `tenant.users:write`, `audit:read`).
2. **FR-004-2** Every endpoint declares its required permission with an annotation (`@RequiresPermission`); a build-time test fails if any endpoint lacks one.
3. **FR-004-3** The Platform API (`/api/v1/tenants/**`, `/api/v1/migrations/**`) accepts only `platform` realm tokens. The Tenant API (`/api/v1/tenant/**`, scoped to the caller's own tenant) accepts only tenant realm tokens. A token from the wrong realm gets 403.
4. **FR-004-4** Platform roles grant no access to tenant business data. Support access to tenant data (impersonation, break-glass) is out of v1.
5. **FR-004-5** A tenant must keep at least one active Tenant admin; removing or demoting the last one is refused.
6. **FR-004-6** Role changes take effect at the next token refresh (max 5 minutes); revoking Tenant admin also revokes that user's sessions immediately.
7. **FR-004-7** Every role grant and revoke is audit-logged with actor and target.

## API

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/api/v1/tenant/users` | List own tenant's users with roles |
| POST | `/api/v1/tenant/users` | Invite a user with a role |
| PUT | `/api/v1/tenant/users/{id}/roles` | Change roles |
| POST | `/api/v1/tenant/users/{id}:disable` | Disable a user |
| GET / POST | `/api/v1/platform/operators` | Manage operators (Platform admin) |

## Acceptance criteria

- [ ] AC-004-1 For every endpoint and every role, an automated matrix test confirms allowed calls succeed and all others return 403.
- [ ] AC-004-2 Given a Tenant admin token, when it calls any Platform API, then 403.
- [ ] AC-004-3 Given a Platform admin token, when it calls a data-plane business endpoint, then 403.
- [ ] AC-004-4 Given the last Tenant admin, when someone removes their admin role, then the request is refused with 409.
- [ ] AC-004-5 Given an endpoint with no declared permission, then the build fails.
- [ ] AC-004-6 Every grant and revoke appears in the audit log.

## Out of scope (v1)

Custom roles, fine-grained permissions per record, support impersonation, delegated admin across tenants.

## Open questions

- Does Platform support need time-boxed, customer-approved access to tenant data in v1 for troubleshooting, or is that safe to defer?
