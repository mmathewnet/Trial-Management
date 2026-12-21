// @vitest-environment node
import { readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

import { describe, expect, test } from "vitest";

// Spec 010, task T09: TS-010-02 (AC-010-2). Every API call in the console is an operation of the committed
// openapi.yaml. The typed client already refuses undocumented paths at compile time; this test states it directly.

const SRC = fileURLToPath(new URL(".", import.meta.url));
const OPENAPI = fileURLToPath(new URL("../../../services/control-plane-api/openapi.yaml", import.meta.url));
const METHODS = ["get", "put", "post", "delete", "patch"];

/** "METHOD /path" for every operation in openapi.yaml (paths at two spaces, methods at four). */
function documentedOperations(): Set<string> {
  const operations = new Set<string>();
  let path: string | undefined;
  for (const line of readFileSync(OPENAPI, "utf8").split(/\r?\n/)) {
    // A path key is everything up to the line's last colon: paths contain colons themselves (":suspend").
    const pathMatch = /^ {2}(\/\S*):\s*$/.exec(line) ?? /^ {2}"(\/[^"]+)":\s*$/.exec(line);
    if (pathMatch !== null) {
      path = pathMatch[1];
      continue;
    }
    if (/^\S/.test(line)) path = undefined;
    const method = /^ {4}([a-z]+):\s*$/.exec(line)?.[1];
    if (path !== undefined && method !== undefined && METHODS.includes(method)) {
      operations.add(`${method.toUpperCase()} ${path}`);
    }
  }
  return operations;
}

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return name === "test" ? [] : sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) && name !== "schema.d.ts" ? [path] : [];
  });
}

/** "METHOD /path" for every api.GET/POST/... call in the console's sources. */
function consoleCalls(): Map<string, string> {
  const calls = new Map<string, string>();
  for (const file of sources(SRC)) {
    for (const match of readFileSync(file, "utf8").matchAll(/\bapi\.(GET|PUT|POST|DELETE|PATCH)\(\s*"([^"]+)"/g)) {
      calls.set(`${match[1]} ${match[2]}`, file);
    }
  }
  return calls;
}

describe("contract", () => {
  test("TS-010-02 every API call in the console is an operation in openapi.yaml", () => {
    const documented = documentedOperations();
    const calls = consoleCalls();

    expect(documented.size).toBeGreaterThan(15);
    expect(calls.size).toBeGreaterThan(15);
    const undocumented = [...calls.keys()].filter((call) => !documented.has(call));
    expect(undocumented).toEqual([]);
  });

  test("TS-010-02 the console covers the v1 operations its screens need", () => {
    const calls = new Set(consoleCalls().keys());
    for (const operation of [
      "GET /api/v1/me", "GET /api/v1/tenants", "POST /api/v1/tenants", "GET /api/v1/tenants/{id}",
      "GET /api/v1/tenants/{id}/history", "POST /api/v1/tenants/{id}:suspend", "POST /api/v1/tenants/{id}:reactivate",
      "GET /api/v1/tenants/{id}/identity", "POST /api/v1/tenants/{id}/identity:repair",
      "POST /api/v1/tenants/{id}/users/{userId}:reset-credentials", "GET /api/v1/jobs", "GET /api/v1/jobs/{id}",
      "POST /api/v1/jobs/{id}:retry", "GET /api/v1/migrations/status", "POST /api/v1/migrations/waves",
      "GET /api/v1/migrations/waves/{id}", "POST /api/v1/migrations/waves/{id}:pause", "POST /api/v1/migrations/waves/{id}:resume",
    ]) {
      expect(calls, operation).toContain(operation);
    }
  });
});
