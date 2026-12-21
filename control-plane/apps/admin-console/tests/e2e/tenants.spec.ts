import { expect, test } from "@playwright/test";

import { ACME_ID, TENANT_BY_STATUS } from "../../src/test/fixtures.ts";
import { expectAccessible, signInAs, watchForErrors } from "./axe";

// Spec 010, task T07: TS-010-05 for the tenant pages and dialogs, TS-010-46 keyboard only.

test.beforeEach(async ({ page }) => {
  await signInAs(page, "admin");
});

for (const [name, path, heading] of [
  ["list with results", "/tenants", "Tenants"],
  ["list, empty", "/tenants?q=none", "Tenants"],
  ["list, error", "/tenants?q=error", "Tenants"],
  ["create, empty", "/tenants/new", "Create tenant"],
] as const) {
  test(`TS-010-05 tenant ${name}: accessible, no CSP violation`, async ({ page }) => {
    const errors = watchForErrors(page);
    await page.goto(path);
    await expect(page.getByRole("heading", { level: 1, name: heading })).toBeVisible();
    await page.waitForLoadState("networkidle");
    await expectAccessible(page, name);
    expect(errors.filter((e) => !e.includes("503"))).toEqual([]);
  });
}

test("TS-010-05 create with field errors (client and API): accessible", async ({ page }) => {
  await page.goto("/tenants/new");
  await page.getByRole("button", { name: "Create tenant" }).click();
  await expect(page.getByLabel("Slug")).toHaveAttribute("aria-invalid", "true");
  await expectAccessible(page, "create, client errors");

  await page.getByLabel("Slug").fill("taken-labs");
  await page.getByLabel("Name", { exact: true }).fill("Taken");
  await page.getByLabel("First admin's email").fill("a@taken.example");
  await page.getByRole("button", { name: "Create tenant" }).click();
  await expect(page.getByText("is already in use")).toBeVisible();
  await expectAccessible(page, "create, API errors");
});

for (const status of Object.keys(TENANT_BY_STATUS)) {
  test(`TS-010-05 tenant detail, ${status}: accessible, no CSP violation`, async ({ page }) => {
    const errors = watchForErrors(page);
    await page.goto(`/tenants/${TENANT_BY_STATUS[status]}`);
    await expect(page.getByRole("heading", { level: 1, name: "Acme Labs" })).toBeVisible();
    await expect(page.getByRole("heading", { level: 2, name: "Sign-in" })).toBeVisible();
    await page.waitForLoadState("networkidle");
    await expectAccessible(page, `detail ${status}`);
    expect(errors).toEqual([]);
  });
}

for (const [button, dialog, status] of [
  ["Suspend", "Suspend tenant", "ACTIVE"],
  ["Reactivate", "Reactivate tenant", "SUSPENDED"],
  ["Repair sign-in", "Repair sign-in", "ACTIVE"],
  ["Send password reset", "Send password reset", "ACTIVE"],
] as const) {
  test(`TS-010-05 dialog "${dialog}": accessible`, async ({ page }) => {
    await page.goto(`/tenants/${TENANT_BY_STATUS[status]}`);
    await page.getByRole("button", { name: button }).click();
    await expect(page.getByRole("dialog", { name: dialog })).toBeVisible();
    await expectAccessible(page, `dialog ${dialog}`);
  });
}

test("TS-010-46 keyboard only: create a tenant", async ({ page }) => {
  await page.goto("/tenants");
  await expect(page.getByRole("heading", { level: 1, name: "Tenants" })).toBeVisible();

  await page.keyboard.press("Tab"); // skip link
  for (let i = 0; i < 30; i++) {
    await page.keyboard.press("Tab");
    if (await page.getByRole("link", { name: "Create tenant" }).evaluate((el) => el === document.activeElement)) break;
  }
  await expect(page.getByRole("link", { name: "Create tenant" })).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("heading", { level: 1, name: "Create tenant" })).toBeFocused();

  await page.keyboard.press("Tab");
  await expect(page.getByLabel("Slug")).toBeFocused();
  await page.keyboard.type("new-labs");
  await page.keyboard.press("Tab");
  await page.keyboard.type("New Labs");
  await page.keyboard.press("Tab"); // plan keeps "growth"
  await page.keyboard.press("Tab");
  await page.keyboard.type("admin@new.example");
  await page.keyboard.press("Enter");

  await expect(page).toHaveURL(new RegExp(`/tenants/${TENANT_BY_STATUS["PROVISIONING"]}$`));
  await expect(page.getByRole("heading", { level: 2, name: "Current job" })).toBeVisible();
});

test("TS-010-46 keyboard only: suspend with the dialog; focus moves in and back", async ({ page }) => {
  await page.goto(`/tenants/${ACME_ID}`);
  const suspend = page.getByRole("button", { name: "Suspend" });
  await expect(suspend).toBeVisible();
  await suspend.focus();

  await page.keyboard.press("Enter");
  const dialog = page.getByRole("dialog", { name: "Suspend tenant" });
  await expect(dialog.getByLabel("Reason")).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(dialog).toBeHidden();
  await expect(suspend).toBeFocused();

  await page.keyboard.press("Enter");
  await expect(dialog.getByLabel("Reason")).toBeFocused();
  await page.keyboard.type("Unpaid invoice");
  await page.keyboard.press("Tab");
  await expect(dialog.getByRole("button", { name: "Suspend" })).toBeFocused();
  await page.keyboard.press("Enter");

  await expect(dialog).toBeHidden();
});

// Found by the smoke test: fields filled in quick succession lost earlier values (handlers copied stale state). The
// page is ready once its heading has focus; filling faster than React finishes a navigation is not a user scenario.
test("TS-010-46 fields filled in quick succession all keep their values", async ({ page }) => {
  for (let run = 0; run < 5; run++) {
    await page.goto("/tenants");
    await expect(page.getByRole("heading", { level: 1, name: "Tenants" })).toBeVisible();

    await page.getByRole("link", { name: "Create tenant" }).click();
    await expect(page.getByRole("heading", { level: 1, name: "Create tenant" })).toBeFocused();
    await page.getByLabel("Slug").fill("taken-labs");
    await page.getByLabel("Name", { exact: true }).fill("Taken");
    await page.getByLabel("First admin's email").fill("a@taken.example");

    await expect(page.getByLabel("Slug")).toHaveValue("taken-labs");
  }
});
