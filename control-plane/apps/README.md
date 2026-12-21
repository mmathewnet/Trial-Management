# apps/ — Platform Admin Console and its BFF (spec 010)

One npm workspace, built and tested separately from the Gradle build (plan 010 D1). Needs Node.js 26 or later.

| Package | What |
| --- | --- |
| `admin-console` | React + TypeScript + Vite single-page app; UI only, never a security boundary (ADR-012) |
| `admin-bff` | Thin Node.js backend-for-frontend: operator sign-in, session cookie, forwarding to the API; no business logic, no database |

```sh
cd apps
npm ci                 # install exactly the versions in package-lock.json
npm run verify         # API types current, type check, tests, build, npm audit (high and critical)
npm run generate:api   # after regenerating services/control-plane-api/openapi.yaml (./gradlew build -PopenapiUpdate)
```

The console calls the API only through `admin-console/src/api/client.ts`, typed from `openapi.yaml` (generated into `src/api/schema.d.ts`, committed). `npm run verify` fails if those types are older than `openapi.yaml` (TS-010-02).

TypeScript is pinned to 5.9: `openapi-typescript` uses the TypeScript 5 compiler API.
