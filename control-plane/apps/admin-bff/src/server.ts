import { randomUUID } from "node:crypto";
import { existsSync } from "node:fs";
import type { Writable } from "node:stream";

import fastifyStatic from "@fastify/static";
import Fastify, { type FastifyInstance, type FastifyReply, type FastifyRequest } from "fastify";

import type { BffConfig } from "./config.js";
import {
  LOGIN_COOKIE,
  SESSION_COOKIE,
  clearCookie,
  clearSplitCookie,
  parseCookies,
  readSplitCookie,
  setCookie,
  setSplitCookie,
} from "./cookies.js";
import { Oidc, type Tokens } from "./oidc.js";
import { seal, unseal } from "./seal.js";
import { securityHeaders } from "./security-headers.js";

// Backend-for-frontend of the Platform Admin Console (spec 010 FR-010-4, plan D3, D4, D12): operator sign-in with
// PKCE, tokens in an encrypted HTTP-only cookie, /api/v1/* forwarded to the control-plane API with the operator's
// access token, security headers, the built console as static files. No business logic, no database (ADR-012).

export const SERVICE_NAME = "admin-bff";

const SESSION_PURPOSE = "session";
const LOGIN_PURPOSE = "login";
const LOGIN_SECONDS = 300;
/** Refresh the access token if it expires within this many seconds (plan section 5). */
const REFRESH_MARGIN_SECONDS = 30;
const BODY_LIMIT = 1024 * 1024;
const REQUEST_ID = /^[A-Za-z0-9-]{1,64}$/;
const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

/** Request headers passed to the API; everything else (cookies, the browser's own Authorization) stays here. */
const FORWARDED_REQUEST_HEADERS = ["accept", "content-type", "if-match", "if-none-match", "idempotency-key", "traceparent", "tracestate"];
/** Response headers passed back to the browser. */
const FORWARDED_RESPONSE_HEADERS = ["content-type", "etag", "location", "retry-after", "cache-control"];


export interface ServerOptions {
  /** Where JSON logs go; standard output by default. */
  logStream?: Writable;
  /** Prepared relying party; discovered from the issuer by default. */
  oidc?: Oidc;
}

interface LoginState {
  verifier: string;
  state: string;
  nonce: string;
  returnTo: string;
}

export async function buildServer(config: BffConfig, options: ServerOptions = {}): Promise<FastifyInstance> {
  const oidc = options.oidc ?? (await Oidc.discover(config));
  const app = Fastify({
    logger: {
      level: "info",
      messageKey: "message",
      base: { service: SERVICE_NAME },
      timestamp: () => `,"@timestamp":"${new Date().toISOString()}"`,
      ...(options.logStream === undefined ? {} : { stream: options.logStream }),
    },
    // Our own access log (onResponse) logs the route template, never the URL: query strings can hold codes.
    disableRequestLogging: true,
    requestIdHeader: false,
    genReqId: (request) => {
      const given = request.headers["x-request-id"];
      return typeof given === "string" && REQUEST_ID.test(given) ? given : randomUUID();
    },
    bodyLimit: BODY_LIMIT,
    trustProxy: true,
  });

  // Bodies are forwarded as they came: no parsing, any content type.
  app.removeAllContentTypeParsers();
  app.addContentTypeParser("*", { parseAs: "buffer" }, (_request, body, done) => done(null, body));

  app.addHook("onRequest", async (request, reply) => {
    reply.header("x-request-id", request.id);
    if (!SAFE_METHODS.has(request.method) && (request.url.startsWith("/api/") || request.url.startsWith("/auth/logout"))) {
      // CSRF (plan D12): besides SameSite=Strict, a changing request must come from the console's own origin.
      if (request.headers.origin !== config.publicUrl.origin) {
        request.log.warn({ route: routeOf(request) }, "Request refused: missing or foreign Origin");
        return problem(reply, 403, "forbidden", "Not allowed", "This request is not allowed.");
      }
    }
    return undefined;
  });

  const headers = securityHeaders(config.issuer.origin);
  app.addHook("onSend", async (_request, reply, payload) => {
    for (const [name, value] of Object.entries(headers)) {
      reply.header(name, value);
    }
    return payload;
  });

  app.addHook("onResponse", async (request, reply) => {
    request.log.info(
      { method: request.method, route: routeOf(request), status: reply.statusCode, duration_ms: Math.round(reply.elapsedTime), request_id: request.id },
      "request",
    );
  });

  app.get("/healthz", async (_request, reply) => reply.send({ status: "UP" }));

  app.get("/auth/login", async (request, reply) => {
    const login = await oidc.loginRequest();
    const returnTo = safeReturnPath((request.query as Record<string, unknown>)["returnTo"]);
    const state: LoginState = { verifier: login.verifier, state: login.state, nonce: login.nonce, returnTo };
    reply.header("set-cookie", setCookie(LOGIN_COOKIE, seal(config.sessionKey, LOGIN_PURPOSE, state), LOGIN_SECONDS, "Lax"));
    reply.header("cache-control", "no-store");
    return reply.redirect(login.url.toString(), 302);
  });

  app.get("/auth/callback", async (request, reply) => {
    const cookies = parseCookies(request.headers.cookie);
    const login = unseal<LoginState>(config.sessionKey, LOGIN_PURPOSE, cookies.get(LOGIN_COOKIE));
    reply.header("cache-control", "no-store");
    if (login === undefined) {
      return problem(reply, 400, "sign-in-failed", "Sign-in failed", "The sign-in has expired. Start again.");
    }
    let tokens: Tokens;
    try {
      tokens = await oidc.callback(new URL(request.url, config.publicUrl), login);
    } catch (error) {
      // The reason (state, nonce, code) is logged by name only: no code or token text.
      request.log.warn({ reason: error instanceof Error ? error.name : "unknown" }, "Sign-in callback refused");
      reply.header("set-cookie", clearCookie(LOGIN_COOKIE));
      return problem(reply, 400, "sign-in-failed", "Sign-in failed", "The sign-in could not be completed. Start again.");
    }
    reply.header("set-cookie", [clearCookie(LOGIN_COOKIE), ...sessionCookies(config, tokens)]);
    request.log.info("Operator signed in");
    return reply.redirect(login.returnTo, 302);
  });

  app.post("/auth/logout", async (request, reply) => {
    const session = readSession(config, request);
    reply.header("set-cookie", clearSplitCookie(SESSION_COOKIE));
    reply.header("cache-control", "no-store");
    const signedOut = new URL("/signed-out", config.publicUrl).toString();
    const target = session === undefined ? signedOut : oidc.endSessionUrl(session.idToken, signedOut).toString();
    request.log.info("Operator signed out");
    return reply.redirect(target, 303);
  });

  // The operator page's links into Keycloak (plan D9): the console does not know Keycloak's address, the BFF does.
  app.get("/auth/account", async (_request, reply) => reply.redirect(new URL(`${config.issuer.pathname.replace(/\/$/, "")}/account`, config.issuer).toString(), 302));
  app.get("/auth/keycloak-admin", async (_request, reply) => {
    const realm = config.issuer.pathname.split("/").filter((part) => part !== "").at(-1) ?? "platform";
    return reply.redirect(new URL(`/admin/${encodeURIComponent(realm)}/console/`, config.issuer).toString(), 302);
  });

  app.all("/api/v1/*", async (request, reply) => {
    let session = readSession(config, request);
    if (session === undefined) {
      return unauthenticated(reply);
    }
    if (session.accessExpiresAt - nowSeconds() < REFRESH_MARGIN_SECONDS) {
      try {
        session = await oidc.refresh(session.refreshToken, session.idToken);
        reply.header("set-cookie", sessionCookies(config, session));
      } catch (error) {
        request.log.info({ reason: error instanceof Error ? error.name : "unknown" }, "Session refresh failed");
        return unauthenticated(reply);
      }
    }
    return forward(config, request, reply, session.accessToken);
  });

  app.all("/api/*", async (_request, reply) => problem(reply, 404, "not-found", "Resource not found", "No such endpoint."));
  app.all("/auth/*", async (_request, reply) => problem(reply, 404, "not-found", "Resource not found", "No such endpoint."));

  if (config.staticDir !== undefined && existsSync(config.staticDir)) {
    await app.register(fastifyStatic, { root: config.staticDir, index: ["index.html"], wildcard: false });
    // Client-side routes (deep links) get the console's index page; a missing file (a path with an extension, such as
    // a stale /assets/... after a release) gets 404, never the HTML page in its place.
    app.setNotFoundHandler((request, reply) =>
      request.method === "GET" && !/\.[A-Za-z0-9]+$/.test(request.url.split("?")[0] ?? "")
        ? reply.type("text/html").sendFile("index.html")
        : problem(reply, 404, "not-found", "Resource not found", "No such file."),
    );
  }

  return app;
}

async function forward(config: BffConfig, request: FastifyRequest, reply: FastifyReply, accessToken: string): Promise<FastifyReply> {
  const target = new URL(request.url, config.apiUrl);
  if (target.origin !== config.apiUrl.origin || !target.pathname.startsWith("/api/v1/")) {
    return problem(reply, 404, "not-found", "Resource not found", "No such endpoint.");
  }
  const headers = new Headers({ authorization: `Bearer ${accessToken}`, "x-request-id": request.id });
  for (const name of FORWARDED_REQUEST_HEADERS) {
    const value = request.headers[name];
    if (typeof value === "string") {
      headers.set(name, value);
    }
  }
  const init: RequestInit = { method: request.method, headers, redirect: "manual" };
  if (!SAFE_METHODS.has(request.method) && request.body instanceof Buffer) {
    init.body = new Uint8Array(request.body);
  }
  let response: Response;
  try {
    response = await fetch(target, init);
  } catch (error) {
    request.log.error({ reason: error instanceof Error ? error.name : "unknown" }, "Control-plane API unreachable");
    return problem(reply, 503, "service-unavailable", "Service temporarily unavailable", "The service is temporarily unavailable. Try again later.");
  }
  reply.status(response.status);
  for (const name of FORWARDED_RESPONSE_HEADERS) {
    const value = response.headers.get(name);
    if (value !== null) {
      reply.header(name, name === "location" ? relativeLocation(value, config.apiUrl) : value);
    }
  }
  return reply.send(Buffer.from(await response.arrayBuffer()));
}

/** The API's own absolute URLs become paths on the console's origin; other locations pass unchanged. */
function relativeLocation(location: string, apiUrl: URL): string {
  try {
    const url = new URL(location, apiUrl);
    return url.origin === apiUrl.origin ? url.pathname + url.search : location;
  } catch {
    return location;
  }
}

function readSession(config: BffConfig, request: FastifyRequest): Tokens | undefined {
  const cookies = parseCookies(request.headers.cookie);
  const session = unseal<Tokens>(config.sessionKey, SESSION_PURPOSE, readSplitCookie(cookies, SESSION_COOKIE));
  return session !== undefined && session.sessionExpiresAt > nowSeconds() ? session : undefined;
}

function sessionCookies(config: BffConfig, tokens: Tokens): string[] {
  return setSplitCookie(SESSION_COOKIE, seal(config.sessionKey, SESSION_PURPOSE, tokens), tokens.sessionExpiresAt - nowSeconds());
}

function unauthenticated(reply: FastifyReply): FastifyReply {
  reply.header("set-cookie", clearSplitCookie(SESSION_COOKIE));
  return problem(reply, 401, "unauthenticated", "Authentication required", "Sign in to continue.");
}

/** RFC 9457 problem with fixed texts only: nothing from the request is echoed. */
function problem(reply: FastifyReply, status: number, type: string, title: string, detail: string): FastifyReply {
  return reply
    .status(status)
    .type("application/problem+json")
    .send(JSON.stringify({ type: `/problems/${type}`, title, status, detail, requestId: reply.request.id }));
}

/**
 * Where to go after sign-in: a path on the console's own origin only (no open redirect, plan section 5). Absolute
 * and protocol-relative URLs, backslashes and control characters fall back to "/".
 */
export function safeReturnPath(value: unknown): string {
  if (typeof value !== "string" || value.length > 512) {
    return "/";
  }
  return /^\/(?![/\\])[^\\\s\u0000-\u001f]*$/.test(value) ? value : "/";
}

function routeOf(request: FastifyRequest): string {
  return request.routeOptions.url ?? "unmatched";
}

function nowSeconds(): number {
  return Math.floor(Date.now() / 1000);
}
