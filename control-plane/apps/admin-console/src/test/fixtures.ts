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

// Jobs and migrations (TS-010-40, -43 rest; TS-010-05 job and migration pages).
export const WAVE_ID = "7b3c2bd3-bbcc-4b8c-9b3c-abc3bbbcab4c";

export const MIGRATION_STATUS: components["schemas"]["MigrationStatus"] = {
  latestVersion: 3,
  counts: { "3": 12, "2": 4 },
  items: [
    { tenantId: ACME_ID, slug: "acme-labs", version: 3, status: "CURRENT", appliedAt: "2026-12-10T08:00:00Z" },
    { tenantId: GLOBEX_ID, slug: "globex", version: 2, status: "MIGRATION_FAILED", appliedAt: "2026-11-30T08:00:00Z" },
  ],
  page: {},
};

export function wave(status: string): components["schemas"]["WaveView"] {
  return {
    id: WAVE_ID, targetVersion: 3, status, batchSize: 10, parallelism: 4, failureThreshold: 5,
    createdBy: "user:8f7e4c1a", createdAt: "2026-12-20T09:00:00Z",
    ...(status === "PAUSED" ? { pauseReason: "Canary failed" } : {}),
    ...(status === "COMPLETED" ? { finishedAt: "2026-12-20T09:30:00Z" } : {}),
    batches: [
      { batch: 0, total: 1, succeeded: 1, failed: 0, running: 0, pending: 0 },
      { batch: 1, total: 10, succeeded: status === "COMPLETED" ? 10 : 6, failed: 0, running: status === "RUNNING" ? 4 : 0, pending: status === "PAUSED" ? 4 : 0 },
    ],
  };
}

export const JOB_LIST: components["schemas"]["JobListResponse"] = {
  items: [
    { id: JOB_ID, type: "PROVISION", tenantId: ACME_ID, status: "FAILED", attempts: 4, createdAt: "2026-12-01T10:00:00Z", finishedAt: "2026-12-01T10:05:00Z", lastError: "step migrate-schema failed on <schema>" },
  ],
  page: {},
};

/** One wave per status, for page tests of the wave screen (TS-010-05). */
export const WAVE_BY_STATUS: Record<string, string> = {
  RUNNING: WAVE_ID,
  PAUSED: "8c2b1ac4-ccbb-4c9b-8c2b-bcb4ccab9c5b",
  COMPLETED: "9d1a0bd5-ddaa-4daa-9d1a-cda5ddba0d6a",
};
