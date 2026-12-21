// Fixture server for the console's page tests (test spec section 2): serves the built console with the BFF's own
// security headers and answers /api/v1/* from typed fixtures, so pages run without Java or Keycloak (plan D13).
// Run with Node's type stripping: node tests/e2e/fixture-server.ts
import { readFile } from "node:fs/promises";
import { createServer } from "node:http";
import { extname, join, normalize } from "node:path";
import { fileURLToPath } from "node:url";

import { SECURITY_HEADERS } from "../../../admin-bff/src/security-headers.ts";
import { NO_PERMISSION, PLATFORM_ADMIN, PLATFORM_SUPPORT } from "../../src/test/fixtures.ts";

const PORT = Number(process.env["FIXTURE_PORT"] ?? "4173");
const DIST = fileURLToPath(new URL("../../dist/", import.meta.url));
const USERS = { admin: PLATFORM_ADMIN, support: PLATFORM_SUPPORT, nobody: NO_PERMISSION } as const;
const TYPES: Record<string, string> = { ".html": "text/html; charset=utf-8", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml" };

/** Which fixture user is signed in: cookie fixture-user=admin|support|nobody (admin by default). */
function userOf(cookie: string | undefined): (typeof USERS)[keyof typeof USERS] {
  const name = /(?:^|;\s*)fixture-user=([a-z]+)/.exec(cookie ?? "")?.[1] as keyof typeof USERS | undefined;
  return USERS[name ?? "admin"] ?? PLATFORM_ADMIN;
}

const server = createServer(async (request, response) => {
  for (const [name, value] of Object.entries(SECURITY_HEADERS)) {
    response.setHeader(name, value);
  }
  const url = new URL(request.url ?? "/", `http://localhost:${PORT}`);
  const json = (status: number, body: unknown) => {
    response.writeHead(status, { "content-type": status >= 400 ? "application/problem+json" : "application/json" });
    response.end(JSON.stringify(body));
  };
  if (url.pathname === "/api/v1/me") {
    return json(200, userOf(request.headers.cookie));
  }
  if (url.pathname.startsWith("/api/")) {
    return json(404, { type: "/problems/not-found", title: "Resource not found", status: 404, detail: "No fixture for this call." });
  }
  if (url.pathname.startsWith("/auth/")) {
    response.writeHead(302, { location: "/signed-out" });
    return response.end();
  }
  const file = normalize(join(DIST, url.pathname === "/" ? "index.html" : url.pathname));
  const inDist = file.startsWith(normalize(DIST));
  try {
    const body = await readFile(inDist ? file : join(DIST, "index.html"));
    response.writeHead(200, { "content-type": TYPES[extname(file)] ?? "application/octet-stream" });
    response.end(body);
  } catch {
    // Client-side routes (deep links) get the console's index page, as from the BFF.
    response.writeHead(200, { "content-type": TYPES[".html"] });
    response.end(await readFile(join(DIST, "index.html")));
  }
});

server.listen(PORT, "127.0.0.1", () => console.log(`fixture server on http://127.0.0.1:${PORT}`));
