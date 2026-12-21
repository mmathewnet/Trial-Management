// @vitest-environment node
import { existsSync, readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

import { describe, expect, test } from "vitest";

// Spec 010, task T06: TS-010-52. The console never touches tokens and calls only its own origin's /api and /auth.

const SRC = fileURLToPath(new URL(".", import.meta.url));
const DIST = fileURLToPath(new URL("../dist", import.meta.url));

function files(dir: string, pattern: RegExp): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? files(path, pattern) : pattern.test(name) ? [path] : [];
  });
}

const sources = files(SRC, /\.(ts|tsx)$/).filter((f) => !/\.test\.tsx?$/.test(f) && !f.includes(`${"test"}${process.platform === "win32" ? "\\" : "/"}`) && !f.endsWith("schema.d.ts"));

describe("architecture", () => {
  test("TS-010-52 no source stores or reads tokens (localStorage, sessionStorage, document.cookie)", () => {
    expect(sources.length).toBeGreaterThan(5);
    for (const file of sources) {
      expect(readFileSync(file, "utf8"), file).not.toMatch(/localStorage|sessionStorage|document\.cookie|indexedDB/);
    }
  });

  test("TS-010-52 API calls only through the typed client; no other fetch, no absolute URL", () => {
    for (const file of sources) {
      const text = readFileSync(file, "utf8");
      if (!file.endsWith(join("api", "client.ts"))) {
        expect(text, file).not.toMatch(/\bfetch\s*\(|XMLHttpRequest|axios/);
      }
      expect(text, file).not.toMatch(/https?:\/\/(?!www\.w3\.org)/);
    }
  });

  test("TS-010-52 the built console holds no Keycloak or API address", () => {
    if (!existsSync(DIST)) {
      return; // checked again after the build in npm run verify (TS-010-52 runs there with dist present)
    }
    for (const file of files(DIST, /\.(js|html|css)$/)) {
      const text = readFileSync(file, "utf8");
      // Our addresses or settings, not the word "Keycloak" in page text, and not library internals (React Router
      // parses URLs against a dummy http://localhost base): realm paths, Keycloak's or the API's port, CP_* names.
      // Absolute URLs in our own code are refused by the source check above.
      expect(text, file).not.toMatch(/\/realms\/|:8180\b|:8080\b|\bCP_[A-Z_]+/);
    }
  });
});
