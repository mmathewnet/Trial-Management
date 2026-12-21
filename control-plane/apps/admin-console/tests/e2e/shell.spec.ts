import { expect, test } from "@playwright/test";

import { expectAccessible, signInAs, watchForErrors } from "./axe";

// Spec 010, task T06: TS-010-05 for the shell's pages (operator, signed-out, not-found, placeholders), under the
// BFF's Content-Security-Policy.

for (const user of ["admin", "support", "nobody"] as const) {
  test(`TS-010-05 operator page as ${user}: accessible, no CSP violation`, async ({ page }) => {
    const errors = watchForErrors(page);
    await signInAs(page, user);

    await page.goto("/operator");

    await expect(page.getByRole("heading", { level: 1, name: "Operator" })).toBeVisible();
    await expect(page).toHaveTitle("Operator · Platform Admin Console");
    await expectAccessible(page, `operator page (${user})`);
    expect(errors).toEqual([]);
  });
}

for (const [path, heading] of [
  ["/signed-out", "Signed out"],
  ["/somewhere/else", "Page not found"],
  ["/tenants", "Tenants"],
  ["/jobs", "Jobs"],
  ["/migrations", "Migrations"],
] as const) {
  test(`TS-010-05 ${path}: accessible, no CSP violation`, async ({ page }) => {
    const errors = watchForErrors(page);
    await signInAs(page, "admin");

    await page.goto(path);

    await expect(page.getByRole("heading", { level: 1, name: heading })).toBeVisible();
    await expectAccessible(page, path);
    expect(errors).toEqual([]);
  });
}

test("TS-010-05 the skip link is the first Tab stop on arrival and leads to the content", async ({ page }) => {
  await signInAs(page, "admin");
  await page.goto("/operator");
  await expect(page.getByRole("heading", { level: 1, name: "Operator" })).toBeVisible();

  await page.keyboard.press("Tab");
  await expect(page.getByRole("link", { name: "Skip to content" })).toBeFocused();
  await page.keyboard.press("Enter");

  await expect(page).toHaveURL(/#main$/);
});

test("TS-010-05 after navigating inside the console, focus is on the new page's heading", async ({ page }) => {
  await signInAs(page, "admin");
  await page.goto("/operator");
  await expect(page.getByRole("heading", { level: 1, name: "Operator" })).toBeVisible();

  await page.getByRole("navigation", { name: "Main" }).getByRole("link", { name: "Jobs" }).click();

  await expect(page.getByRole("heading", { level: 1, name: "Jobs" })).toBeFocused();
  await expect(page).toHaveTitle("Jobs · Platform Admin Console");
});

test("TS-010-05 navigation marks the current page", async ({ page }) => {
  await signInAs(page, "admin");
  await page.goto("/jobs");

  await expect(page.getByRole("navigation", { name: "Main" }).getByRole("link", { name: "Jobs" })).toHaveAttribute("aria-current", "page");
});

test("TS-010-27 the sign-out form passes the BFF's Origin check in a real browser (found by the smoke test)", async ({ page }) => {
  await signInAs(page, "admin");
  await page.goto("/operator");
  await expect(page.getByRole("heading", { level: 1, name: "Operator" })).toBeVisible();

  await page.getByRole("button", { name: "Sign out" }).click();

  await expect(page.getByRole("heading", { level: 1, name: "Signed out" })).toBeVisible();
});
