import type { Me } from "../api/client";
import type { components } from "../api/schema";

// Signed-in users for component and page tests (test spec section 2): their permissions are exactly what the API
// grants (TS-010-11).

export const PLATFORM_ADMIN: Me = {
  subject: "8f7e4c1a-0000-4000-8000-000000000001",
  name: "Avery Admin",
  roles: ["platform-admin"],
  permissions: [
    "identity:manage", "identity:read", "job:read", "job:retry", "migration:read", "migration:write", "self:read",
    "tenant:create", "tenant:reactivate", "tenant:read", "tenant:suspend",
  ],
};

export const PLATFORM_SUPPORT: Me = {
  subject: "8f7e4c1a-0000-4000-8000-000000000002",
  name: "Sam Support",
  roles: ["platform-support"],
  permissions: ["identity:read", "job:read", "migration:read", "self:read", "tenant:read"],
};

export const NO_PERMISSION: Me = {
  subject: "8f7e4c1a-0000-4000-8000-000000000003",
  name: "Nina Nobody",
  roles: [],
  permissions: ["self:read"],
};

// Tenants for the tenant screens (TS-010-40 … 45), typed by the OpenAPI schema.

export const ACME_ID = "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed";
export const GLOBEX_ID = "2c8e7ade-ccfe-4c3e-8c6e-bc9eacce5cfe";
export const JOB_ID = "3d7f6bef-ddff-4d4f-9d7f-cdaf9ddf6d0f";

export function tenant(status: string, id = ACME_ID): components["schemas"]["TenantDetailResponse"] {
  return {
    id, slug: "acme-labs", displayName: "Acme Labs", planCode: "growth", status, subdomain: "acme-labs",
    firstAdminEmail: "admin@acme.example", createdAt: "2026-12-01T10:00:00Z", updatedAt: "2026-12-02T11:30:00Z",
  };
}

export const SUMMARIES: components["schemas"]["TenantSummary"][] = [
  { id: ACME_ID, slug: "acme-labs", displayName: "Acme Labs", planCode: "growth", status: "ACTIVE", subdomain: "acme-labs", createdAt: "2026-12-01T10:00:00Z" },
  { id: GLOBEX_ID, slug: "globex", displayName: "Globex", planCode: "starter", status: "SUSPENDED", subdomain: "globex", createdAt: "2026-11-20T09:00:00Z" },
];

export const IDENTITY: components["schemas"]["IdentityStatus"] = {
  templateVersion: 1, realmStatus: "PRESENT", inviteSentAt: "2026-12-01T10:02:00Z", firstAdminSetUp: false,
};

export const HISTORY: components["schemas"]["HistoryResponse"] = {
  items: [{ at: "2026-12-01T10:01:00Z", fromStatus: "PROVISIONING", toStatus: "ACTIVE", actor: "system", reason: "Provisioned" }],
};

export function job(status: string): components["schemas"]["JobDetails"] {
  return {
    id: JOB_ID, type: "PROVISION", tenantId: ACME_ID, status, attempts: 1, createdAt: "2026-12-01T10:00:00Z",
    steps: [
      { name: "validate", position: 1, status: "SUCCEEDED", attempts: 1 },
      { name: "identity", position: 6, status: status === "SUCCEEDED" ? "SUCCEEDED" : "RUNNING", attempts: 1 },
    ],
  };
}

/** One tenant per status, for page tests of the detail screen (TS-010-05). */
export const TENANT_BY_STATUS: Record<string, string> = {
  ACTIVE: ACME_ID,
  SUSPENDED: GLOBEX_ID,
  PROVISIONING: "4e6f5cf0-eeff-4e5f-8e6f-deb08eef7e1f",
  FAILED: "5f5e4df1-ffee-4f6e-9f5e-efc19ffe8f2e",
  REQUESTED: "6a4d3ce2-aadd-4a7d-8a4d-fad2aaad9a3d",
};
