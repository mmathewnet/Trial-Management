import { createHash } from "node:crypto";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";

import type { FastifyInstance, LightMyRequestResponse } from "fastify";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, test } from "vitest";

import type { BffConfig } from "../src/config.js";
import { MAX_COOKIE_VALUE } from "../src/cookies.js";
import { buildServer, safeReturnPath } from "../src/server.js";
import { CLIENT_ID, CLIENT_SECRET, FakeApi, FakeOidcProvider, LogCapture, OPERATOR_EMAIL } from "./fakes.js";

// Spec 010, task T05: TS-010-20 … TS-010-29, TS-010-51.

const CONSOLE = "https://admin.console.test";

let provider: FakeOidcProvider;
let api: FakeApi;
let logs: LogCapture;
let app: FastifyInstance;

beforeAll(async () => {
  provider = await new FakeOidcProvider().start();
  api = await new FakeApi().start();
});

afterAll(async () => {
  await provider.stop();
  await api.stop();
});

beforeEach(async () => {
  provider.accessLifetime = 300;
  provider.tokenPadding = 0;
  provider.failRefresh = false;
  api.requests.length = 0;
  api.answer = { status: 200, headers: { "content-type": "application/json" }, body: "{\"ok\":true}" };
  logs = new LogCapture();
  app = await buildServer(config(), { logStream: logs });
});

afterEach(async () => {
  await app.close();
});

function config(): BffConfig {
  return {
    publicUrl: new URL(CONSOLE),
    issuer: new URL(provider.issuer),
    clientId: CLIENT_ID,
    clientSecret: CLIENT_SECRET,
    sessionKey: Buffer.alloc(32, 7),
    apiUrl: new URL(api.url),
    port: 0,
  };
}

/** Set-Cookie headers of a response as name → full header. */
function setCookies(response: LightMyRequestResponse): Map<string, string> {
  const raw = response.headers["set-cookie"];
  const list = raw === undefined ? [] : Array.isArray(raw) ? raw : [raw];
  return new Map(list.map((header) => [header.slice(0, header.indexOf("=")), header]));
}

/** Cookie request header from the cookies a response sets (skipping cleared ones). */
function cookieHeader(...responses: LightMyRequestResponse[]): string {
  const jar = new Map<string, string>();
  for (const response of responses) {
    for (const [name, header] of setCookies(response)) {
      const value = header.slice(name.length + 1, header.indexOf(";"));
      if (value === "" || header.includes("Max-Age=0")) jar.delete(name);
      else jar.set(name, value);
    }
  }
  return [...jar].map(([name, value]) => `${name}=${value}`).join("; ");
}

async function login(returnTo = "/tenants"): Promise<LightMyRequestResponse> {
  return app.inject({ method: "GET", url: `/auth/login?returnTo=${encodeURIComponent(returnTo)}` });
}

/** Full sign-in; returns the session cookie header and the callback response. */
async function signIn(returnTo = "/tenants"): Promise<{ cookie: string; callback: LightMyRequestResponse }> {
  const start = await login(returnTo);
  const { code, state } = provider.approve(start.headers.location as string);
  const callback = await app.inject({
    method: "GET",
    url: `/auth/callback?code=${code}&state=${state}`,
    headers: { cookie: cookieHeader(start) },
  });
  expect(callback.statusCode, callback.body).toBe(302);
  return { cookie: cookieHeader(callback), callback };
}

describe("sign-in", () => {
  test("TS-010-20 /auth/login redirects with code flow, PKCE S256, state and nonce; the login cookie is encrypted", async () => {
    const response = await login();

    expect(response.statusCode).toBe(302);
    const location = new URL(response.headers.location as string);
    expect(location.origin + location.pathname).toBe(`${provider.issuer}/protocol/openid-connect/auth`);
    expect(location.searchParams.get("response_type")).toBe("code");
    expect(location.searchParams.get("client_id")).toBe(CLIENT_ID);
    expect(location.searchParams.get("redirect_uri")).toBe(`${CONSOLE}/auth/callback`);
    expect(location.searchParams.get("code_challenge_method")).toBe("S256");
    expect(location.searchParams.get("code_challenge")).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(location.searchParams.get("state")?.length).toBeGreaterThan(20);
    expect(location.searchParams.get("nonce")?.length).toBeGreaterThan(20);
    const loginCookie = setCookies(response).get("__Host-cp_login") ?? "";
    expect(loginCookie).toMatch(/Max-Age=300; Path=\/; Secure; HttpOnly; SameSite=Lax/);
    expect(loginCookie).not.toContain(location.searchParams.get("state") as string);
    expect(response.headers["cache-control"]).toBe("no-store");

    const second = new URL((await login()).headers.location as string);
    expect(second.searchParams.get("state")).not.toBe(location.searchParams.get("state"));
  });

  test("TS-010-21 a valid callback sets the session and returns to the saved path", async () => {
    const { callback } = await signIn("/tenants?status=ACTIVE");

    expect(callback.headers.location).toBe("/tenants?status=ACTIVE");
    expect(setCookies(callback).get("__Host-cp_login")).toContain("Max-Age=0");
    expect(setCookies(callback).get("__Host-cp_session")).toBeDefined();
    const exchange = provider.tokenRequests.at(-1);
    expect(exchange?.grantType).toBe("authorization_code");
    expect(createHash("sha256").update(exchange?.form.get("code_verifier") ?? "").digest("base64url")).toMatch(/^[A-Za-z0-9_-]{43}$/);
  });

  test("TS-010-21 a wrong or missing state, or no login cookie → 400 and no session", async () => {
    const start = await login();
    const { code } = provider.approve(start.headers.location as string);

    for (const url of [`/auth/callback?code=${code}&state=forged`, `/auth/callback?code=${code}`]) {
      const response = await app.inject({ method: "GET", url, headers: { cookie: cookieHeader(start) } });
      expect(response.statusCode).toBe(400);
      expect(JSON.parse(response.body).type).toBe("/problems/sign-in-failed");
      expect(setCookies(response).get("__Host-cp_session")).toBeUndefined();
    }
    const noCookie = await app.inject({ method: "GET", url: `/auth/callback?code=${code}&state=x` });
    expect(noCookie.statusCode).toBe(400);
  });

  test.each([
    ["https://evil.example/x", "/"],
    ["//evil.example/x", "/"],
    ["/\\evil.example", "/"],
    ["javascript:alert(1)", "/"],
    ["/tenants/1?tab=jobs", "/tenants/1?tab=jobs"],
    ["/ok\nSet-Cookie: x", "/"],
  ])("TS-010-21 return path %j → %j (no open redirect)", (given, expected) => {
    expect(safeReturnPath(given)).toBe(expected);
  });
});

describe("session cookie", () => {
  test("TS-010-22 HttpOnly, Secure, SameSite=Strict, Path=/; no token text visible", async () => {
    const { callback, cookie } = await signIn();
    const header = setCookies(callback).get("__Host-cp_session") ?? "";

    expect(header).toMatch(/; Path=\/; Secure; HttpOnly; SameSite=Strict$/);
    for (const token of provider.issuedTokens) {
      expect(cookie).not.toContain(token);
      expect(cookie).not.toContain(token.slice(0, 12));
    }
  });

  test("TS-010-22 a tampered or foreign-key cookie counts as signed out", async () => {
    const { cookie } = await signIn();
    const tampered = cookie.replace(/(__Host-cp_session=)(.)/, (_m, name: string, first: string) => name + (first === "A" ? "B" : "A"));

    const response = await app.inject({ method: "GET", url: "/api/v1/me", headers: { cookie: tampered } });
    expect(response.statusCode).toBe(401);

    const other = await buildServer({ ...config(), sessionKey: Buffer.alloc(32, 9) }, { logStream: new LogCapture() });
    const foreign = await other.inject({ method: "GET", url: "/api/v1/me", headers: { cookie } });
    expect(foreign.statusCode).toBe(401);
    await other.close();
    expect(api.requests).toHaveLength(0);
  });

  test("TS-010-22 tokens larger than one cookie are split and read back", async () => {
    provider.tokenPadding = 6000;
    const { callback, cookie } = await signIn();

    expect(setCookies(callback).get("__Host-cp_session.1")).toBeDefined();
    for (const header of setCookies(callback).values()) {
      expect(header.indexOf(";")).toBeLessThanOrEqual(MAX_COOKIE_VALUE + 30);
    }
    const response = await app.inject({ method: "GET", url: "/api/v1/me", headers: { cookie } });
    expect(response.statusCode).toBe(200);
    expect(api.requests[0]?.headers.authorization).toMatch(/^Bearer at\d+-[0-9a-f]{32}x{6000}$/);
  });
});

describe("refresh", () => {
  test("TS-010-23 an access token expiring within 30 s is refreshed before forwarding, and the new session stored", async () => {
    provider.accessLifetime = 10;
    const { cookie } = await signIn();
    provider.accessLifetime = 300;

    const response = await app.inject({ method: "GET", url: "/api/v1/me", headers: { cookie } });

    expect(response.statusCode).toBe(200);
    expect(provider.tokenRequests.at(-1)?.grantType).toBe("refresh_token");
    const refreshed = provider.issuedTokens.filter((t) => t.startsWith("at")).at(-1);
    expect(api.requests[0]?.headers.authorization).toBe(`Bearer ${refreshed}`);
    expect(setCookies(response).get("__Host-cp_session")).toMatch(/Max-Age=[1-9]/);
  });

  test("TS-010-23 a failed refresh → 401 and the session cookie cleared, the API not called", async () => {
    provider.accessLifetime = 10;
    const { cookie } = await signIn();
    provider.failRefresh = true;

    const response = await app.inject({ method: "GET", url: "/api/v1/me", headers: { cookie } });

    expect(response.statusCode).toBe(401);
    expect(JSON.parse(response.body).type).toBe("/problems/unauthenticated");
    expect(setCookies(response).get("__Host-cp_session")).toContain("Max-Age=0");
    expect(api.requests).toHaveLength(0);
  });
});

describe("forwarding", () => {
  test("TS-010-24 /api/v1/* goes to the API unchanged with the operator's token; browser cookies and Authorization stay", async () => {
    const { cookie } = await signIn();
    api.answer = { status: 412, headers: { "content-type": "application/problem+json", etag: "\"7\"" }, body: "{\"type\":\"/problems/precondition-failed\"}" };

    const response = await app.inject({
      method: "POST",
      url: "/api/v1/tenants/abc:suspend?x=1",
      headers: {
        cookie, origin: CONSOLE, authorization: "Bearer from-the-browser", "content-type": "application/json",
        "if-match": "\"6\"", "idempotency-key": "k-1", traceparent: "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01",
        "x-request-id": "req-123",
      },
      payload: "{\"reason\":\"Unpaid\"}",
    });

    expect(response.statusCode).toBe(412);
    expect(response.headers.etag).toBe("\"7\"");
    expect(response.headers["content-type"]).toBe("application/problem+json");
    expect(response.body).toBe("{\"type\":\"/problems/precondition-failed\"}");
    const forwarded = api.requests[0];
    expect(forwarded?.method).toBe("POST");
    expect(forwarded?.url).toBe("/api/v1/tenants/abc:suspend?x=1");
    expect(forwarded?.headers.authorization).toBe(`Bearer ${provider.issuedTokens.filter((t) => t.startsWith("at")).at(-1)}`);
    expect(forwarded?.headers.cookie).toBeUndefined();
    expect(forwarded?.headers["if-match"]).toBe("\"6\"");
    expect(forwarded?.headers["idempotency-key"]).toBe("k-1");
    expect(forwarded?.headers.traceparent).toBe("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
    expect(forwarded?.headers["x-request-id"]).toBe("req-123");
    expect(forwarded?.body.toString("utf8")).toBe("{\"reason\":\"Unpaid\"}");
    expect(response.headers["x-request-id"]).toBe("req-123");
  });

  test("TS-010-24 a request id is created when absent; the API's own Location becomes a console path", async () => {
    const { cookie } = await signIn();
    api.answer = { status: 202, headers: { location: `${api.url}/api/v1/jobs/j-1`, "content-type": "application/json" }, body: "{}" };

    const response = await app.inject({ method: "GET", url: "/api/v1/jobs", headers: { cookie } });

    expect(api.requests[0]?.headers["x-request-id"]).toMatch(/^[0-9a-f-]{36}$/);
    expect(response.headers.location).toBe("/api/v1/jobs/j-1");
  });

  test("TS-010-24 no session → 401 without calling the API; unknown /api paths → 404; API down → 503", async () => {
    expect((await app.inject({ method: "GET", url: "/api/v1/tenants" })).statusCode).toBe(401);
    expect(api.requests).toHaveLength(0);
    const { cookie } = await signIn();
    expect((await app.inject({ method: "GET", url: "/api/v2/x", headers: { cookie } })).statusCode).toBe(404);

    const down = await buildServer({ ...config(), apiUrl: new URL("http://127.0.0.1:1") }, { logStream: new LogCapture() });
    const response = await down.inject({ method: "GET", url: "/api/v1/tenants", headers: { cookie } });
    expect(response.statusCode).toBe(503);
    expect(JSON.parse(response.body).type).toBe("/problems/service-unavailable");
    await down.close();
  });
});

describe("browser security", () => {
  test.each([
    ["POST", "/api/v1/tenants", undefined],
    ["POST", "/api/v1/tenants", "https://evil.example"],
    ["DELETE", "/api/v1/x", "null"],
    ["POST", "/auth/logout", undefined],
    ["POST", "/auth/logout", "https://admin.console.test.evil.example"],
  ])("TS-010-25 %s %s with Origin %s → 403, nothing forwarded", async (method, url, origin) => {
    const { cookie } = await signIn();

    const response = await app.inject({
      method: method as "POST" | "DELETE", url, payload: "{}",
      headers: { cookie, "content-type": "application/json", ...(origin === undefined ? {} : { origin }) },
    });

    expect(response.statusCode).toBe(403);
    expect(api.requests).toHaveLength(0);
  });

  test("TS-010-26 every response has the security headers", async () => {
    for (const url of ["/healthz", "/api/v1/me", "/auth/login", "/nothing"]) {
      const response = await app.inject({ method: "GET", url });
      const csp = response.headers["content-security-policy"] as string;
      expect(csp, url).toContain("default-src 'self'");
      expect(csp).toContain("frame-ancestors 'none'");
      // Sign-out redirects the form to Keycloak: its origin, and only it, besides the console's own.
      expect(csp).toContain(`form-action 'self' ${new URL(provider.issuer).origin};`);
      expect(csp).not.toContain("unsafe-inline");
      expect(response.headers["strict-transport-security"]).toContain("max-age=");
      expect(response.headers["referrer-policy"]).toBe("same-origin");
      expect(response.headers["x-content-type-options"]).toBe("nosniff");
    }
  });

  test("TS-010-27 logout clears the session and goes to Keycloak's end-session with id_token_hint and the signed-out page", async () => {
    const { cookie } = await signIn();

    const response = await app.inject({ method: "POST", url: "/auth/logout", headers: { cookie, origin: CONSOLE } });

    expect(response.statusCode).toBe(303);
    const location = new URL(response.headers.location as string);
    expect(location.origin + location.pathname).toBe(`${provider.issuer}/protocol/openid-connect/logout`);
    expect(location.searchParams.get("id_token_hint")).toBe(provider.issuedTokens.filter((t) => t.startsWith("ey")).at(-1));
    expect(location.searchParams.get("post_logout_redirect_uri")).toBe(`${CONSOLE}/signed-out`);
    expect(setCookies(response).get("__Host-cp_session")).toContain("Max-Age=0");

    const withoutSession = await app.inject({ method: "POST", url: "/auth/logout", headers: { origin: CONSOLE } });
    expect(withoutSession.headers.location).toBe(`${CONSOLE}/signed-out`);
  });

  test("TS-010-28 logs of sign-in, call, refresh and logout hold no token, cookie, code, verifier or email", async () => {
    provider.accessLifetime = 10;
    const { cookie } = await signIn();
    await app.inject({ method: "GET", url: "/api/v1/me?query=secret-term", headers: { cookie } });
    await app.inject({ method: "POST", url: "/auth/logout", headers: { cookie, origin: CONSOLE } });

    const text = logs.text();
    expect(text).toContain("Operator signed in");
    expect(text).toContain("\"route\":\"/api/v1/*\"");
    const secrets = [
      ...provider.issuedTokens, ...provider.codes, OPERATOR_EMAIL, "secret-term",
      ...provider.tokenRequests.map((r) => r.form.get("code_verifier") ?? "").filter((v) => v !== ""),
      ...cookie.split("; ").map((c) => c.slice(c.indexOf("=") + 1)),
    ];
    for (const secret of secrets) {
      expect(text).not.toContain(secret);
    }
    for (const line of logs.lines) {
      expect(() => JSON.parse(line)).not.toThrow();
    }
  });

  test("010-T06 the operator page's Keycloak links go to the platform realm's account and admin consoles", async () => {
    const account = await app.inject({ method: "GET", url: "/auth/account" });
    const admin = await app.inject({ method: "GET", url: "/auth/keycloak-admin" });

    expect(account.headers.location).toBe(`${provider.issuer}/account`);
    expect(admin.headers.location).toBe(`${new URL(provider.issuer).origin}/admin/platform/console/`);
  });

  test("TS-010-29 /healthz answers 200 without a session and shows no configuration", async () => {
    const response = await app.inject({ method: "GET", url: "/healthz" });

    expect(response.statusCode).toBe(200);
    expect(JSON.parse(response.body)).toEqual({ status: "UP" });
    expect(response.body).not.toContain(provider.issuer);
  });
});

describe("static console", () => {
  test("010-T09 deep links get index.html; a missing asset gets 404, never the HTML page (found by the smoke test)", async () => {
    const { mkdtempSync, mkdirSync, writeFileSync } = await import("node:fs");
    const { tmpdir } = await import("node:os");
    const dir = mkdtempSync(join(tmpdir(), "console-"));
    mkdirSync(join(dir, "assets"));
    writeFileSync(join(dir, "index.html"), "<!doctype html><title>console</title>");
    writeFileSync(join(dir, "assets", "app-1.js"), "console.log(1)");
    const withConsole = await buildServer({ ...config(), staticDir: dir }, { logStream: new LogCapture() });

    const deep = await withConsole.inject({ method: "GET", url: "/tenants/42?tab=jobs" });
    expect(deep.statusCode).toBe(200);
    expect(deep.headers["content-type"]).toContain("text/html");
    const asset = await withConsole.inject({ method: "GET", url: "/assets/app-1.js" });
    expect(asset.statusCode).toBe(200);
    expect(asset.headers["content-type"]).toContain("javascript");
    const missing = await withConsole.inject({ method: "GET", url: "/assets/app-2.js" });
    expect(missing.statusCode).toBe(404);
    expect(missing.headers["content-type"]).toContain("application/problem+json");
    await withConsole.close();
  });
});

describe("architecture", () => {
  test("TS-010-51 no database driver, ORM or Keycloak admin client; nothing imported from the console", () => {
    const manifest = JSON.parse(readFileSync(new URL("../package.json", import.meta.url), "utf8")) as Record<string, Record<string, string> | undefined>;
    const dependencies = Object.keys({ ...manifest["dependencies"], ...manifest["devDependencies"] });
    const forbidden = /^(pg|postgres|mysql2?|mariadb|sqlite3|better-sqlite3|mongodb|mongoose|redis|ioredis|knex|typeorm|sequelize|prisma|@prisma\/client|drizzle-orm|@keycloak\/keycloak-admin-client)$/;
    expect(dependencies.filter((d) => forbidden.test(d))).toEqual([]);
    expect(dependencies.sort()).toEqual(["@fastify/static", "@types/node", "fastify", "openid-client"]);

    const sources = readdirSync(new URL("../src", import.meta.url));
    for (const file of sources) {
      const text = readFileSync(join(new URL("../src", import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, "$1"), file), "utf8");
      expect(text, file).not.toMatch(/from ["'][^"']*admin-console/);
    }
  });
});
