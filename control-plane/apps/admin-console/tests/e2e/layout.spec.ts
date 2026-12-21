import { readFileSync } from "node:fs";

import { expect, test } from "@playwright/test";

import { JOB_ID, TENANT_BY_STATUS, WAVE_BY_STATUS } from "../../src/test/fixtures.ts";
import { signInAs } from "./axe";

// Spec 010, task T09: TS-010-47 (no horizontal scrolling at 1024 px) and the completeness of the accessibility sweep
// (TS-010-05): every route of the console has a page here and in the axe tests.

/** One address per route, with the routes they stand for (App.tsx). */
const PAGES: { route: string; path: string }[] = [
  { route: "/signed-out", path: "/signed-out" },
  { route: "/tenants", path: "/tenants" },
  { route: "/tenants/new", path: "/tenants/new" },
  ...Object.values(TENANT_BY_STATUS).map((id) => ({ route: "/tenants/:id", path: `/tenants/${id}` })),
  { route: "/jobs", path: "/jobs" },
  { route: "/jobs/:id", path: `/jobs/${JOB_ID}` },
  { route: "/migrations", path: "/migrations" },
  ...Object.values(WAVE_BY_STATUS).map((id) => ({ route: "/migrations/waves/:id", path: `/migrations/waves/${id}` })),
  { route: "/operator", path: "/operator" },
  { route: "*", path: "/no/such/page" },
];

test("TS-010-05 every route of the console has a page in the layout and axe tests", () => {
  const app = readFileSync(new URL("../../src/app/App.tsx", import.meta.url), "utf8");
  const routes = [...app.matchAll(/<Route\s+path="([^"]+)"/g)].map((m) => m[1]);
  expect(routes.length).toBeGreaterThan(8);
  const covered = new Set(PAGES.map((p) => p.route));
  expect(routes.filter((r) => !covered.has(r ?? ""))).toEqual([]);

  const axeSpecs = ["shell.spec.ts", "tenants.spec.ts", "operations.spec.ts"].map((f) => readFileSync(new URL(f, import.meta.url), "utf8")).join("\n");
  for (const route of ["/signed-out", "/tenants", "/tenants/new", "/jobs", "/migrations", "/operator", "/somewhere/else", "TENANT_BY_STATUS", "WAVE_BY_STATUS", "JOB_ID"]) {
    expect(axeSpecs, `axe tests cover ${route}`).toContain(route);
  }
});

for (const { path } of PAGES) {
  test(`TS-010-47 ${path}: no horizontal scrolling at 1024 px`, async ({ page }) => {
    await signInAs(page, "admin");
    await page.setViewportSize({ width: 1024, height: 768 });
    await page.goto(path);
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    await page.waitForLoadState("networkidle");

    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    expect(overflow, `${path} is ${overflow}px wider than the window`).toBeLessThanOrEqual(0);
  });
}
