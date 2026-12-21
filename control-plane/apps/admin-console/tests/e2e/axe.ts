import AxeBuilder from "@axe-core/playwright";
import { expect, type Page } from "@playwright/test";

/** AC-010-5: WCAG 2.1 A and AA rules; no serious or critical violation. Reports rule ids and their elements. */
export async function expectAccessible(page: Page, what: string): Promise<void> {
  const results = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"]).analyze();
  const serious = results.violations
    .filter((v) => v.impact === "serious" || v.impact === "critical")
    .map((v) => `${v.id} (${v.impact}): ${v.nodes.map((n) => n.target.join(" ")).join(", ")}`);
  expect(serious, `${what}: axe found serious or critical issues`).toEqual([]);
}

/** Collects Content-Security-Policy violations and page errors: a page that needs inline script would show here. */
export function watchForErrors(page: Page): string[] {
  const errors: string[] = [];
  page.on("console", (message) => {
    if (message.type() === "error") errors.push(message.text());
  });
  page.on("pageerror", (error) => errors.push(error.message));
  return errors;
}

export async function signInAs(page: Page, user: "admin" | "support" | "nobody"): Promise<void> {
  await page.context().addCookies([{ name: "fixture-user", value: user, url: "http://127.0.0.1:4173" }]);
}
