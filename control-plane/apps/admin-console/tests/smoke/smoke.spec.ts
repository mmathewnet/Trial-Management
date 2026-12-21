import { createHmac, randomBytes } from "node:crypto";

import { expect, test, type APIRequestContext } from "@playwright/test";

// Spec 010, task T09: TS-010-60, the full-stack smoke test (separate, manual or nightly; not part of npm run verify).
// Needs the local stack running (Keycloak with the current platform realm, the control-plane API, the BFF serving the
// console) and these settings:
//   SMOKE_CONSOLE_URL               the console as operators open it, e.g. http://localhost:5173
//   SMOKE_KEYCLOAK_URL              e.g. http://localhost:8180
//   SMOKE_KEYCLOAK_ADMIN            Keycloak's admin user (KC_BOOTSTRAP_ADMIN_USERNAME in .env)
//   SMOKE_KEYCLOAK_ADMIN_PASSWORD   its password (KC_BOOTSTRAP_ADMIN_PASSWORD in .env)
// A new operator is created for the run (random name and password, role platform-admin, TOTP set up during the run)
// and deleted afterwards. The tenant it creates stays: v1 has no tenant deletion.

const env = (name: string): string => {
  const value = process.env[name];
  if (value === undefined || value === "") throw new Error(`${name} is not set (see tests/smoke/smoke.spec.ts)`);
  return value;
};

const KEYCLOAK = (process.env["SMOKE_KEYCLOAK_URL"] ?? "").replace(/\/$/, "");
const RUN = randomBytes(3).toString("hex");
const OPERATOR = `smoke-op-${RUN}`;
const PASSWORD = randomBytes(18).toString("base64url");
const SLUG = `smoke-${RUN}`;
let operatorId: string | undefined;

async function adminToken(request: APIRequestContext): Promise<string> {
  const response = await request.post(`${KEYCLOAK}/realms/master/protocol/openid-connect/token`, {
    form: { grant_type: "password", client_id: "admin-cli", username: env("SMOKE_KEYCLOAK_ADMIN"), password: env("SMOKE_KEYCLOAK_ADMIN_PASSWORD") },
  });
  expect(response.ok(), "Keycloak admin sign-in").toBeTruthy();
  return ((await response.json()) as { access_token: string }).access_token;
}

/** RFC 6238 TOTP, SHA-1, 6 digits, 30 s; Keycloak's key is the bytes of the totpSecret form field. */
function totp(secret: string): string {
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 1000 / 30)));
  const hash = createHmac("sha1", Buffer.from(secret, "utf8")).update(counter).digest();
  const offset = hash[hash.length - 1]! & 0x0f;
  const binary = ((hash[offset]! & 0x7f) << 24) | (hash[offset + 1]! << 16) | (hash[offset + 2]! << 8) | hash[offset + 3]!;
  return String(binary % 1_000_000).padStart(6, "0");
}

test.beforeAll(async ({ request }) => {
  env("SMOKE_CONSOLE_URL");
  const token = await adminToken(request);
  const headers = { Authorization: `Bearer ${token}` };
  const created = await request.post(`${KEYCLOAK}/admin/realms/platform/users`, {
    headers,
    data: {
      username: OPERATOR, enabled: true, email: `${OPERATOR}@example.test`, emailVerified: true, firstName: "Smoke", lastName: "Operator",
      credentials: [{ type: "password", value: PASSWORD, temporary: false }],
    },
  });
  expect(created.status(), "operator created").toBe(201);
  operatorId = created.headers()["location"]?.split("/").pop();
  const role = await (await request.get(`${KEYCLOAK}/admin/realms/platform/roles/platform-admin`, { headers })).json();
  expect((await request.post(`${KEYCLOAK}/admin/realms/platform/users/${operatorId}/role-mappings/realm`, { headers, data: [role] })).ok()).toBeTruthy();
});

test.afterAll(async ({ request }) => {
  if (operatorId !== undefined) {
    const token = await adminToken(request);
    await request.delete(`${KEYCLOAK}/admin/realms/platform/users/${operatorId}`, { headers: { Authorization: `Bearer ${token}` }, timeout: 60_000 });
  }
});

test("TS-010-60 a new operator signs in with password and TOTP, creates a tenant, sees it ACTIVE, signs out", async ({ page }) => {
  test.setTimeout(5 * 60_000);
  await page.goto(`${env("SMOKE_CONSOLE_URL")}/tenants`);

  // Keycloak's sign-in page (realm platform): password first.
  await page.locator("#username").fill(OPERATOR);
  await page.locator("#password").fill(PASSWORD);
  await page.locator("#password").press("Enter");

  // First sign-in: TOTP set-up is required (spec 003 D9). Read the secret from the form, answer with a code.
  const secret = await page.locator("input[name=totpSecret]").inputValue();
  await page.locator("input[name=totp]").fill(totp(secret));
  await page.locator("input[name=userLabel]").fill("smoke");
  await page.locator("input[name=totp]").press("Enter");

  // Back in the console, signed in.
  await expect(page.getByRole("heading", { level: 1, name: "Tenants" })).toBeVisible({ timeout: 30_000 });
  await expect(page.getByText("Smoke Operator")).toBeVisible();

  await page.getByRole("link", { name: "Create tenant" }).click();
  // The page is ready once its heading has focus (fills faster than a navigation finishes can be lost).
  await expect(page.getByRole("heading", { level: 1, name: "Create tenant" })).toBeFocused();
  await page.getByLabel("Slug").fill(SLUG);
  await page.getByLabel("Name", { exact: true }).fill(`Smoke ${RUN}`);
  await page.getByLabel("First admin's email").fill(`admin@${SLUG}.example.test`);
  await page.getByRole("button", { name: "Create tenant" }).click();

  await expect(page.getByRole("heading", { level: 1, name: `Smoke ${RUN}` })).toBeVisible({ timeout: 30_000 });
  await expect(page.locator("dl.details").getByText("ACTIVE", { exact: true })).toBeVisible({ timeout: 3 * 60_000 });

  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page.getByRole("heading", { level: 1, name: "Signed out" })).toBeVisible({ timeout: 30_000 });
});
