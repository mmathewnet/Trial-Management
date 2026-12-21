// Fixture server for the console's page tests (test spec section 2): serves the built console with the BFF's own
// security headers and answers /api/v1/* from typed fixtures, so pages run without Java or Keycloak (plan D13).
// Run with Node's type stripping: node tests/e2e/fixture-server.ts
import { readFile } from "node:fs/promises";
import { createServer } from "node:http";
import { extname, join, normalize } from "node:path";
import { fileURLToPath } from "node:url";

import { securityHeaders } from "../../../admin-bff/src/security-headers.ts";
import {
  HISTORY, IDENTITY, JOB_ID, JOB_LIST, MIGRATION_STATUS, NO_PERMISSION, PLATFORM_ADMIN, PLATFORM_SUPPORT, SUMMARIES,
  TENANT_BY_STATUS, WAVE_BY_STATUS, job, tenant, wave,
} from "../../src/test/fixtures.ts";

const PORT = Number(process.env["FIXTURE_PORT"] ?? "4173");
const DIST = fileURLToPath(new URL("../../dist/", import.meta.url));
const USERS = { admin: PLATFORM_ADMIN, support: PLATFORM_SUPPORT, nobody: NO_PERMISSION } as const;
const TYPES: Record<string, string> = { ".html": "text/html; charset=utf-8", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml" };

/** Which fixture user is signed in: cookie fixture-user=admin|support|nobody (admin by default). */
function userOf(cookie: string | undefined): (typeof USERS)[keyof typeof USERS] {
  const name = /(?:^|;\s*)fixture-user=([a-z]+)/.exec(cookie ?? "")?.[1] as keyof typeof USERS | undefined;
  return USERS[name ?? "admin"] ?? PLATFORM_ADMIN;
}

/** A stand-in for Keycloak on another origin (localhost, the console being 127.0.0.1), as in the real sign-out. */
const IDENTITY_PROVIDER = `http://localhost:${PORT}`;
const HEADERS = securityHeaders(IDENTITY_PROVIDER);

const server = createServer(async (request, response) => {
  for (const [name, value] of Object.entries(HEADERS)) {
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
  const body = await new Promise<string>((resolve) => {
    let text = "";
    request.on("data", (chunk: Buffer) => (text += chunk.toString("utf8")));
    request.on("end", () => resolve(text));
  });
  const etag = "\"4\"";
  if (url.pathname === "/api/v1/tenants" && request.method === "GET") {
    const query = url.searchParams.get("query") ?? "";
    if (query === "error") {
      return json(503, { type: "/problems/service-unavailable", title: "Service temporarily unavailable", status: 503, detail: "Try again later." });
    }
    return json(200, { items: query === "none" ? [] : SUMMARIES, page: {} });
  }
  if (url.pathname === "/api/v1/tenants" && request.method === "POST") {
    const slug = (JSON.parse(body || "{}") as { slug?: string }).slug;
    if (slug === "taken-labs") {
      return json(422, { type: "/problems/validation-error", title: "Request is not valid", status: 422, errors: [{ field: "slug", message: "is already in use" }] });
    }
    return json(202, { tenantId: TENANT_BY_STATUS["PROVISIONING"], jobId: JOB_ID, status: "REQUESTED" });
  }
  const tenantPath = /^\/api\/v1\/tenants\/([0-9a-f-]{36})(\/history|\/identity|\/identity:repair|:suspend|:reactivate|\/users\/[0-9a-f-]{36}:reset-credentials)?$/.exec(url.pathname);
  if (tenantPath !== null) {
    const id = tenantPath[1] ?? "";
    const status = Object.entries(TENANT_BY_STATUS).find(([, value]) => value === id)?.[0];
    if (status === undefined) return json(404, { type: "/problems/not-found", title: "Resource not found", status: 404 });
    const sub = tenantPath[2];
    if (sub === undefined) {
      const detail = { ...tenant(status, id), ...(status === "PROVISIONING" ? { currentJob: { id: JOB_ID, type: "PROVISION", status: "RUNNING" } } : {}) };
      response.setHeader("ETag", etag);
      return json(200, detail);
    }
    if (sub === "/history") return json(200, HISTORY);
    if (sub === "/identity") return json(200, IDENTITY);
    if (sub === "/identity:repair") return json(202, job("QUEUED"));
    if (sub.endsWith(":reset-credentials")) return json(202, {});
    if (request.headers["if-match"] !== etag) {
      return json(412, { type: "/problems/precondition-failed", title: "Resource changed since it was read", status: 412 });
    }
    response.setHeader("ETag", "\"5\"");
    return json(200, tenant(sub === ":suspend" ? "SUSPENDED" : "ACTIVE", id));
  }
  if (url.pathname === "/api/v1/jobs") {
    return json(200, JOB_LIST);
  }
  if (url.pathname === `/api/v1/jobs/${JOB_ID}:retry` && request.method === "POST") {
    return json(202, job("QUEUED"));
  }
  if (url.pathname.startsWith("/api/v1/jobs/")) {
    return json(200, job("FAILED"));
  }
  if (url.pathname === "/api/v1/migrations/status") {
    return json(200, MIGRATION_STATUS);
  }
  if (url.pathname === "/api/v1/migrations/waves" && request.method === "POST") {
    return json(202, wave("RUNNING"));
  }
  const wavePath = /^\/api\/v1\/migrations\/waves\/([0-9a-f-]{36})(:pause|:resume)?$/.exec(url.pathname);
  if (wavePath !== null) {
    const status = Object.entries(WAVE_BY_STATUS).find(([, value]) => value === wavePath[1])?.[0];
    if (status === undefined) return json(404, { type: "/problems/not-found", title: "Resource not found", status: 404 });
    if (wavePath[2] === ":pause") return json(200, { ...wave("PAUSED"), id: wavePath[1] });
    if (wavePath[2] === ":resume") return json(200, { ...wave("RUNNING"), id: wavePath[1] });
    return json(200, { ...wave(status), id: wavePath[1] });
  }
  if (url.pathname.startsWith("/api/")) {
    return json(404, { type: "/problems/not-found", title: "Resource not found", status: 404, detail: "No fixture for this call." });
  }
  // As the BFF (CSRF, plan D12): sign-out must come from the console's own origin. A browser sends "Origin: null" if
  // the referrer policy forbids it, so this catches a policy that breaks the sign-out form.
  if (url.pathname === "/auth/logout" && request.method === "POST" && request.headers.origin !== `http://127.0.0.1:${PORT}`) {
    return json(403, { type: "/problems/forbidden", title: "Not allowed", status: 403 });
  }
  if (url.pathname === "/auth/logout") {
    // As the BFF: to the identity provider's end-session page (another origin), which sends the browser back.
    response.writeHead(303, { location: `${IDENTITY_PROVIDER}/fake-idp/logout` });
    return response.end();
  }
  if (url.pathname === "/fake-idp/logout") {
    response.writeHead(302, { location: `http://127.0.0.1:${PORT}/signed-out` });
    return response.end();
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
