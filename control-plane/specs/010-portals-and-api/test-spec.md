# 010 Platform Admin Console and control-plane API (v1) — Test specification

**Spec:** [spec.md](spec.md) · **Plan:** [plan.md](plan.md) · **Tasks:** [tasks.md](tasks.md)
**Status:** Approved 21 Dec 2026 · **Date:** 2026-12-21

Every automated test for the v1 scope of spec 010, written before the code (constitution 7.1). Each v1 acceptance criterion has one acceptance test, numbered after it (TS-010-02, -04, -05); v2 criteria (AC-010-1, -3, -6) get their tests with v2.

---

## 1. Test levels and tools

| Part | Level | Tools |
| --- | --- | --- |
| Java API additions | Integration and API tests | Spring Boot Test, real PostgreSQL and Keycloak (Testcontainers), as specs 001–003 |
| BFF | Unit and HTTP tests | Vitest; Fastify's `inject` for requests; a fake OIDC provider (local HTTP server issuing signed tokens from a test key) |
| Console | Component tests | Vitest, Testing Library, jsdom |
| Console | Page and accessibility tests | Playwright (Chromium) + `@axe-core/playwright`, against the built console served by the BFF with `/api/*` answered from fixtures |
| Full stack | Smoke (separate, manual / nightly) | Playwright against local Keycloak, BFF and API |

No Keycloak or PostgreSQL mock in any Java test touching identity (constitution 7.4). The BFF's fake OIDC provider stands in for Keycloak only in BFF unit tests; the realm client itself is tested against real Keycloak (TS-010-10) and the whole chain in the smoke test (TS-010-60).

## 2. Test environment and fixtures

- **API fixtures** (`apps/admin-console/tests/fixtures`): JSON responses for every operation the console calls, typed with the generated OpenAPI types, so a fixture that no longer matches the API fails to compile.
- **Fixture server** (`admin-console/tests/e2e/fixture-server.ts`): serves the built console with the BFF's own security headers (`admin-bff/src/security-headers.ts`, so pages are tested under the real Content-Security-Policy) and answers `/api/v1/*` from the typed fixtures; the signed-in fixture user is chosen by a test cookie. No Java, no Keycloak. *Changed in T06 from "the BFF in test mode": the BFF's sign-in is tested on its own (section 7), the page tests need only its headers.*
- **Fake OIDC provider** (BFF tests): discovery, authorization, token (code and refresh grants) and end-session endpoints; records the requests it receives.
- **Users:** fixture `GET /me` responses for a Platform admin, a Platform support user and a user with no permission.
- Java tests: as spec 003 (`KeycloakTestServer`, `TestDb.seedTenant`).

## 3. Naming and conventions

Test ids `TS-010-nn` in the test name (`@DisplayName` in Java, `test('TS-010-nn …')` in TypeScript).

---

## 4. Acceptance tests

### TS-010-02 · AC-010-2 · Every console action uses a documented API call
- **Level:** Contract (TypeScript)
- **Given** the committed `openapi.yaml`
- **Then** the generated types are current (regenerating them gives no change); every API call in the console goes through the typed client; a scan of the console sources finds no `fetch` to `/api` outside the client; every path and method the console calls is an operation in `openapi.yaml`.

### TS-010-04 · AC-010-4 · A stale ETag gets 412 and nothing changes
- **Level:** API (Java)
- **Given** an `ACTIVE` tenant and its `ETag` from `GET /api/v1/tenants/{id}`
- **When** the tenant is changed by another request (suspend, then reactivate) and the first `ETag` is sent with `If-Match` on `:suspend`
- **Then** 412 `/problems/precondition-failed`; status, version, history, audit and jobs are unchanged; with the current `ETag` the same call succeeds (200) and returns the new `ETag`.

### TS-010-05 · AC-010-5 · No serious accessibility issue on any page
- **Level:** Page (Playwright + axe)
- **Given** the fixture server
- **Then** for every page — tenant list (with results, empty, error), create tenant (empty, with field errors), tenant detail (each status), suspend and reactivate dialogs, repair and reset-credentials dialogs, job list, job detail, migration status, wave detail, start-wave dialog, operator page, signed-out page, not-found page — axe reports no `serious` or `critical` violation (WCAG 2.1 A and AA rules).

---

## 5. Keycloak client

| Id | Test |
| --- | --- |
| TS-010-10 | Client `admin-console` in the `platform` realm file and in the test Keycloak: confidential, standard flow only, PKCE S256 required, no direct grants, no implicit flow, no service account, redirect URIs and web origins only from the configured console URL (placeholder resolved at import), the secret-rotation policy applies (secret expiry set) |

## 6. Java API tests

| Id | Test |
| --- | --- |
| TS-010-11 | `GET /api/v1/me`: Platform admin and Platform support get subject, name, roles and exactly the permissions of `PermissionMap`; a machine client gets its scopes' permissions and no name; a tenant-realm token → 403; no token → 401 |
| TS-010-12 | `GET /api/v1/jobs`: newest first; filters `tenantId`, `type`, `status` (alone and combined); cursor paging (`page[size]` 1–100, default 25, `page[after]`); invalid filter or cursor → 422 `validation-error` with field errors (the API's convention for invalid parameters, as the tenant list; corrected in T02); items carry no schema, role or realm name |
| TS-010-13 | Permission matrix for `GET /me` and `GET /jobs` (every caller of TS-002-35 and TS-003-37) |
| TS-010-14 | `ETag` on `GET /tenants/{id}` changes with every change of the tenant; `:suspend`/`:reactivate` with the current `If-Match` succeed; without `If-Match` they behave as before (spec 001 tests still pass); a malformed `If-Match` → 412 |
| TS-010-15 | OpenAPI document regenerated: the new operations, the `ETag` header and the 412 response are described (TS-001-62 drift test) |

## 7. BFF tests

| Id | Test |
| --- | --- |
| TS-010-20 | `GET /auth/login` redirects to the issuer's authorization endpoint with `response_type=code`, `code_challenge_method=S256`, a random `state` and `nonce`; verifier, `state`, `nonce` and return path are in a short-lived encrypted cookie |
| TS-010-21 | `/auth/callback` with a wrong or missing `state` → 400 and no session; a valid callback sets the session and redirects to the saved return path; an absolute or protocol-relative return path is replaced by `/` (no open redirect) |
| TS-010-22 | Session cookie: `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/`; contents are encrypted (no token text visible); a tampered or foreign-key cookie → treated as signed out; tokens larger than one cookie are split and read back |
| TS-010-23 | An access token expiring within 30 s is refreshed before forwarding; the new tokens are stored; a failed refresh → 401 to the browser and the session cookie cleared |
| TS-010-24 | Forwarding: `/api/v1/x?y` → `<API>/api/v1/x?y` unchanged (corrected in T04/T05: the console calls the documented paths as they are, so every call is an operation in `openapi.yaml`) with `Authorization: Bearer <access token>`; the browser's `Cookie` and any `Authorization` it sent are not forwarded; `X-Request-Id` forwarded (created if absent) and `traceparent` forwarded; status, `ETag`, `Location`, `Content-Type` and body returned unchanged (including problem JSON); no session → 401 without calling the API |
| TS-010-25 | CSRF: a non-GET `/api/*` or `/auth/logout` without an `Origin` header, or with another origin → 403, nothing forwarded |
| TS-010-26 | Security headers on every response: Content-Security-Policy (`default-src 'self'`, no `unsafe-inline` for scripts), HSTS, `frame-ancestors 'none'`, `Referrer-Policy: same-origin` (changed from `no-referrer` in T09: with it browsers send `Origin: null` on the sign-out form post, which the CSRF check refuses; other sites still get no referrer), `X-Content-Type-Options: nosniff` |
| TS-010-27 | `POST /auth/logout` clears the session cookie and redirects to the end-session endpoint with `id_token_hint` and the console's signed-out URL |
| TS-010-28 | Logs of a full sign-in, call, refresh and logout contain no token, cookie value, code, verifier or email address |
| TS-010-29 | `GET /healthz` answers 200 without a session and shows no configuration |

## 8. Console tests

| Id | Test |
| --- | --- |
| TS-010-40 | Actions shown by permission (from `GET /me`): Platform admin sees create, suspend, reactivate, retry, repair, reset, start/pause/resume wave; Platform support sees none of them; the pages still load for both |
| TS-010-41 | Create tenant: client-side checks mirror the API (slug pattern, required fields, email format); API field errors (RFC 9457 `errors[]`) shown next to their fields; one `Idempotency-Key` per submission, the same key when the same submission is retried after a network error |
| TS-010-42 | Suspend and reactivate: reason required; `If-Match` sent with the detail's `ETag`; 412 → "changed by someone else, reload" and the data reloaded; 409 → the problem's `detail` shown |
| TS-010-43 | A 202 (create, repair, retry, start wave) shows its job and polls it until it ends; the tenant detail refreshes when the job succeeds |
| TS-010-44 | Problem responses are shown by `title`/`detail` only; no stack trace or raw body; a 401 from any call sends the browser to `/auth/login` with the current relative path |
| TS-010-45 | Tenant list: search and status filter are reflected in the URL (deep link), cursor paging forwards and back, empty and error states |
| TS-010-46 | Keyboard only: create a tenant, open a tenant, suspend it with the dialog (focus moves into the dialog and back), reach every action; visible focus |
| TS-010-47 | At 1024 px wide no page scrolls horizontally |

## 9. Architecture tests

| Id | Test |
| --- | --- |
| TS-010-51 | The BFF has no database driver, no ORM and no Keycloak admin client among its dependencies, and imports nothing from the console (ADR-012: no business logic, no database) |
| TS-010-52 | The console never stores or reads tokens (`localStorage`, `sessionStorage`, `document.cookie`), and calls only relative `/api` and `/auth` paths (no Keycloak or API host in its code or build output) |
| TS-010-53 | `npm audit --omit=dev` reports no high or critical issue |

## 10. Smoke test (separate task, not in every build)

| Id | Test |
| --- | --- |
| TS-010-60 | Local stack (Keycloak with the `platform` realm, API, BFF): a new operator signs in with password and TOTP, sees the tenant list, creates a tenant, sees its job end and the tenant `ACTIVE`, signs out |

## 11. Traceability

| Acceptance criterion | Acceptance test | Supporting tests |
| --- | --- | --- |
| AC-010-2 | TS-010-02 | TS-010-15, TS-010-52 |
| AC-010-4 | TS-010-04 | TS-010-14, TS-010-42 |
| AC-010-5 | TS-010-05 | TS-010-46, TS-010-47 |
| FR-010-4 | — | TS-010-10, TS-010-20 … 29 |
| FR-010-6 | — | TS-010-11, TS-010-40 |
