import type { Me } from "../api/client";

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
