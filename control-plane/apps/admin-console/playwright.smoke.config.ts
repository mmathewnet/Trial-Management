import { defineConfig, devices } from "@playwright/test";

// TS-010-60 against the running local stack (tests/smoke/smoke.spec.ts lists the settings). Not part of npm run
// verify: run with npm run smoke -w @cp/admin-console.
export default defineConfig({
  testDir: "tests/smoke",
  timeout: 5 * 60_000,
  workers: 1,
  reporter: [["list"]],
  use: { viewport: { width: 1280, height: 900 } },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"], viewport: { width: 1280, height: 900 } } }],
});
