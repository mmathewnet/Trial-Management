import { defineConfig, devices } from "@playwright/test";

// Page and accessibility tests (spec 010 plan D13, AC-010-5) against the built console on the fixture server.
// Build first: npm run build (npm run verify does it in order).
export default defineConfig({
  testDir: "tests/e2e",
  timeout: 30_000,
  fullyParallel: true,
  workers: 2,
  reporter: [["list"]],
  use: {
    baseURL: "http://127.0.0.1:4173",
    viewport: { width: 1024, height: 768 },
  },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"], viewport: { width: 1024, height: 768 } } }],
  webServer: {
    command: "node tests/e2e/fixture-server.ts",
    url: "http://127.0.0.1:4173/signed-out",
    reuseExistingServer: false,
    timeout: 30_000,
  },
});
