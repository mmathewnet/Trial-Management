# apps/ — Platform Admin Console and its BFF (spec 010)

One npm workspace, built and tested separately from the Gradle build (plan 010 D1). Needs Node.js 26 or later.

| Package | What |
| --- | --- |
| `admin-console` | React + TypeScript + Vite single-page app; UI only, never a security boundary (ADR-012) |
| `admin-bff` | Thin Node.js backend-for-frontend: operator sign-in, session cookie, forwarding to the API; no business logic, no database |

```sh
cd apps
npm ci                          # install exactly the versions in package-lock.json
npx playwright install chromium # once per machine: the browser for the page and accessibility tests
npm run verify                  # API types current, type check, build, unit tests, page + axe tests, npm audit
npm run generate:api   # after regenerating services/control-plane-api/openapi.yaml (./gradlew build -PopenapiUpdate)
```

The console calls the API only through `admin-console/src/api/client.ts`, typed from `openapi.yaml` (generated into `src/api/schema.d.ts`, committed). `npm run verify` fails if those types are older than `openapi.yaml` (TS-010-02).

TypeScript is pinned to 5.9: `openapi-typescript` uses the TypeScript 5 compiler API.

## BFF

`admin-bff` needs `CP_BFF_PUBLIC_URL`, `CP_BFF_ISSUER`, `CP_BFF_CLIENT_ID`, `CP_BFF_CLIENT_SECRET`, `CP_BFF_SESSION_KEY` and `CP_API_URL` (see `../.env.example`); optional `CP_BFF_STATIC_DIR` (the built console) and `PORT` (3000). Plain `http` is accepted only for an issuer on `localhost`.

Routes: `GET /auth/login`, `GET /auth/callback`, `POST /auth/logout`, `/api/v1/*` forwarded unchanged to the API with the operator's access token, `GET /healthz`, and the console's files. Its tests run against a fake OIDC provider and a fake API (`admin-bff/tests/fakes.ts`).

## Console page tests

`npm run e2e` (part of `verify`, after `npm run build`) runs Playwright with axe against the built console served by `admin-console/tests/e2e/fixture-server.ts`: the BFF's own security headers, API answers from typed fixtures, no Java or Keycloak needed. Each page must have no serious or critical WCAG 2.1 A/AA issue and no Content-Security-Policy violation (AC-010-5).

## Container image and smoke test

`docker build -t cip/admin-console:dev .` (from `apps/`) builds one image: the BFF with the built console, Node 26 on Alpine pinned by digest, only the BFF's runtime dependencies, user `node`, health check `GET /healthz`. The full-stack smoke test (`npm run smoke -w @cp/admin-console`, TS-010-60) runs against the local stack; see `../local/README.md`.
