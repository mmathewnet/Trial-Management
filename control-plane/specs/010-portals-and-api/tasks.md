# 010 Platform Admin Console and control-plane API (v1) — Tasks

**Spec:** [spec.md](spec.md) · **Plan:** [plan.md](plan.md) · **Tests:** [test-spec.md](test-spec.md)
**Status:** Approved 21 Dec 2026 · **Date:** 2026-12-21

Tasks run in order; each is a single pull request `010-Tnn: <title>`, tests first. Definition of done as for specs 001–003; for tasks with TypeScript code also `npm --prefix apps run verify` (type check, tests, audit) passes.

---

### T01 · Keycloak client `admin-console`
- Client in `local/keycloak/platform-realm.json` (plan D5) with the redirect URI from an import placeholder — first verified on a throwaway Keycloak; local-only script adding `http://localhost:5173/*`; configuration names `CP_BFF_*` in `.env.example`.
- **Tests:** TS-010-10.
- **AC:** none directly (FR-010-4).

### T02 · API: `GET /me` and `GET /jobs`
- `GET /api/v1/me` (plan D6) and the job list (plan D7a); OpenAPI regenerated.
- **Tests:** TS-010-11, TS-010-12, TS-010-13, TS-010-15 (part).
- **AC:** supports FR-010-6, FR-010-2.

### T03 · API: `ETag` and `If-Match`
- `ETag` on tenant detail; `If-Match` on `:suspend` and `:reactivate`; problem type `precondition-failed` (plan D8); OpenAPI regenerated.
- **Tests:** TS-010-04, TS-010-14, TS-010-15.
- **AC:** **AC-010-4**.

### T04 · `apps/` workspace and generated API types
- npm workspace, TypeScript settings, `verify` script (type check, Vitest, `npm audit`), types generated from `openapi.yaml` and the up-to-date check; empty console and BFF packages that build.
- **Tests:** TS-010-02 (generated-types part), TS-010-53.
- **AC:** supports AC-010-2.

### T05 · BFF
- Fastify server: sign-in with PKCE, encrypted session cookie, refresh, logout, forwarding to the API, CSRF origin check, security headers, health, JSON logs, static files (plan D3, D4, D12).
- **Tests:** TS-010-20 … TS-010-29, TS-010-51.
- **AC:** none directly (FR-010-4).

### T06 · Console shell
- Layout, navigation, routing, typed client through the BFF, `GET /me` and permission-aware rendering, problem rendering, 401 → sign-in, operator page, signed-out and not-found pages; the fixture server and the Playwright + axe harness.
- **Tests:** TS-010-40 (shell part), TS-010-44, TS-010-52, TS-010-05 (these pages).
- **AC:** supports AC-010-5.

### T07 · Tenant screens
- Tenant list and search, create, detail with history, jobs and identity status, suspend and reactivate (with `If-Match`), repair and reset-credentials (plan D11).
- **Tests:** TS-010-40, TS-010-41, TS-010-42, TS-010-43, TS-010-45, TS-010-46, TS-010-05 (these pages).
- **AC:** supports AC-010-4, AC-010-5.

### T08 · Job and migration screens
- Job list and detail with retry; migration status; waves: start, detail, pause, resume (plan D11).
- **Tests:** TS-010-40 (rest), TS-010-43 (rest), TS-010-05 (these pages).
- **AC:** supports AC-010-5.

### T09 · Contract check, accessibility sweep, packaging
- Contract test over the whole console; accessibility run over every page and dialog; 1024 px check; container image (BFF serving the SPA, non-root); `local/README.md` section for running the console; the full-stack smoke test as a separate script.
- **Tests:** TS-010-02, TS-010-05 (complete), TS-010-47, TS-010-60 (manual / nightly).
- **Status (21 Dec 2026):** done. TS-010-60 run and passed against the local stack (Keycloak with the current `platform` realm, the API, the BFF serving the console): a new operator signed in with password and TOTP, created a tenant, saw it `ACTIVE`, signed out. The run found and fixed: `Referrer-Policy: no-referrer` made sign-out send `Origin: null` (now `same-origin`); `form-action 'self'` blocked the sign-out redirect to Keycloak (issuer origin allowed); missing static files were answered with `index.html` (now 404); form fields filled in quick succession lost values (functional state updates; focus not taken from a field).
- **AC:** **AC-010-2**, **AC-010-5**.
