import { expect, test } from "@playwright/test";

import { JOB_ID, WAVE_BY_STATUS } from "../../src/test/fixtures.ts";
import { expectAccessible, signInAs, watchForErrors } from "./axe";

// Spec 010, task T08: TS-010-05 for the job and migration pages and dialogs.

test.beforeEach(async ({ page }) => {
  await signInAs(page, "admin");
});

for (const [name, path, heading] of [
  ["job list", "/jobs", "Jobs"],
  ["job detail (failed)", `/jobs/${JOB_ID}`, "Job PROVISION"],
  ["migration status", "/migrations", "Migrations"],
  ...Object.entries(WAVE_BY_STATUS).map(([status, id]) => [`wave ${status}`, `/migrations/waves/${id}`, "Migration wave to version 3"] as const),
] as const) {
  test(`TS-010-05 ${name}: accessible, no CSP violation`, async ({ page }) => {
    const errors = watchForErrors(page);
    await page.goto(path);
    await expect(page.getByRole("heading", { level: 1, name: heading })).toBeVisible();
    await page.waitForLoadState("networkidle");
    await expectAccessible(page, name);
    expect(errors).toEqual([]);
  });
}

test("TS-010-05 start-wave dialog: accessible", async ({ page }) => {
  await page.goto("/migrations");
  await page.getByRole("button", { name: "Start wave" }).click();
  await expect(page.getByRole("dialog", { name: "Start migration wave" })).toBeVisible();
  await expectAccessible(page, "start-wave dialog");
});

test("TS-010-05 Platform support's job and migration pages: no write actions, accessible", async ({ page }) => {
  await signInAs(page, "support");
  await page.goto(`/jobs/${JOB_ID}`);
  await expect(page.getByRole("heading", { level: 2, name: "Steps" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Retry" })).toHaveCount(0);
  await page.goto("/migrations");
  await expect(page.getByRole("heading", { level: 1, name: "Migrations" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Start wave" })).toHaveCount(0);
  await expectAccessible(page, "migrations as support");
});
