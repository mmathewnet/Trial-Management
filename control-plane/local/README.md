# Local environment

PostgreSQL and Keycloak for running the control plane on a developer machine (spec 001, plan section 13). Tests do not use it; they start their own containers with Testcontainers.

Requires JDK 21 and Docker Desktop (WSL 2 backend).

## Start

From `control-plane/`:

```sh
cp .env.example .env          # then fill in every value
docker compose -f local/docker-compose.yml --env-file .env up -d
./gradlew :services:control-plane-api:bootRun
```

| Service | Address | Notes |
| --- | --- | --- |
| PostgreSQL 17 | `localhost:5432`, database `ctms` | The service connects as `cp_app` |
| Keycloak 26 | `http://localhost:8180` | Realm `platform` imported on first start; admin console login from `.env` |

## Database bootstrap

[`db/bootstrap.sql`](db/bootstrap.sql) creates database `ctms`, the roles `cp_migrator`, `cp_app`, `cp_provisioner` and `dp_app`, and schema `control`, and revokes the PostgreSQL defaults (ADR-013). The same script is used in three places:

- **Production:** an operator runs it with `psql`, passing the four passwords as `-v` variables (see the header of the script).
- **Local:** [`db/init/01-bootstrap.sh`](db/init/01-bootstrap.sh) runs it on the container's first start, with passwords from `.env`.
- **Tests:** `PostgresTestDatabase` runs it in a Testcontainers PostgreSQL with random passwords. `DatabaseGrantsTest` (TS-001-40, -42, -44) checks the grants.

The script is safe to run again. It only runs on its own when the data volume is empty; to start from scratch, run `docker compose -f local/docker-compose.yml down -v`.

## Keycloak realm

[`keycloak/platform-realm.json`](keycloak/platform-realm.json) defines realm `platform` with:

- realm roles `platform-admin` (Platform admin) and `platform-support` (Platform support)
- client scopes `basic` (puts `sub` in tokens) and `roles` (puts realm roles in `realm_access.roles`), defined here because a realm file with its own scopes gets none of Keycloak's built-in ones
- client scopes `tenants:write`, `tenants:read` and `directory:read`
- service-account clients `crm-writer`, `crm-reader` and `dp-service`, none allowing the password grant
- operators' one-time codes (spec 003 D9): every new user must set up TOTP (an authenticator app) at first sign-in, and the browser flow `browser-otp` always asks for the code after the password
- client `admin-console` for the Platform Admin Console's BFF (spec 010): code flow with PKCE only; its redirect, web-origin and sign-out URLs come from `CP_ADMIN_CONSOLE_URL` in `.env` (local: `http://localhost:5173`) — Keycloak refuses to start without it
- client-secret rotation (spec 003 D10): every confidential client's secret expires after 90 days; a regenerated secret leaves the old one valid for 14 days

The file has no users and no client secrets. Keycloak generates the secrets on import; read them in the admin console under *Clients → Credentials*. Create operator users by hand in the admin console; they set up TOTP at their first sign-in. Tests add their own users and a password-login client through the admin API.

Keycloak imports this file only when realm `platform` does not exist yet. After a change to the file, an existing local Keycloak keeps the old realm: delete realm `platform` in the admin console and restart Keycloak (`docker compose -f local/docker-compose.yml --env-file .env restart keycloak`), then run the scripts below again.

## Signing in as an operator (local only)

There is no login screen yet (the Platform Admin Portal is spec 010). To call the API as a person:

```sh
sh local/keycloak/create-dev-login.sh        # once, after the containers are up
```

This adds the public client `cp-dev-login` (password grant, for developer machines only) and the users `dev-admin` (`platform-admin`) and `dev-support` (`platform-support`), with the passwords from `.env`. Then:

```sh
TOKEN=$(curl -s -d grant_type=password -d client_id=cp-dev-login -d username=dev-admin \
  --data-urlencode "password=$DEV_ADMIN_PASSWORD" \
  http://localhost:8180/realms/platform/protocol/openid-connect/token | jq -r .access_token)

curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/tenants
```

Tokens last 5 minutes; sign in again when you get 401. `dev-support` can read but gets 403 on create, suspend and reactivate.

## Control plane's Keycloak admin user and email (spec 003)

```sh
sh local/keycloak/create-cp-identity.sh      # once, after the containers are up
```

Creates the user `cp-identity` in realm `master` with only the role `create-realm` (plan 003 D2); its password comes from `.env`. Tenant realms send invites and password resets to **Mailpit**: read them at http://localhost:8025.

## Platform Admin Console (spec 010)

The console runs on your machine against the local API and Keycloak. Operators sign in through Keycloak's `platform` realm with password and a one-time code (TOTP).

1. Your Keycloak must have the current realm file: client `admin-console`, scope `profile`, the TOTP flow. If the realm was imported before spec 010, reload it as described under *Keycloak realm*.
2. In `.env`: `CP_ADMIN_CONSOLE_URL=http://localhost:5173`, `CP_BFF_ISSUER=http://localhost:8180/realms/platform`, `CP_BFF_CLIENT_ID=admin-console`, `CP_BFF_CLIENT_SECRET` (Keycloak admin console: *Clients → admin-console → Credentials*), `CP_BFF_SESSION_KEY` (`openssl rand -base64 32`), `CP_API_URL=http://localhost:8080`.
3. Start the stack and the API (*Start* above), then the BFF and the console's dev server:

```sh
cd apps && npm ci
set -a; . ../.env; set +a
CP_BFF_PUBLIC_URL=$CP_ADMIN_CONSOLE_URL npm run build -w @cp/admin-bff && CP_BFF_PUBLIC_URL=$CP_ADMIN_CONSOLE_URL node admin-bff/dist/main.js &
npm run dev -w @cp/admin-console     # http://localhost:5173 (forwards /api and /auth to the BFF on :3000)
```

4. Create an operator in Keycloak (realm `platform`, role `platform-admin` or `platform-support`); at the first sign-in they set up TOTP. The local `dev-admin` and `dev-support` users have no TOTP and work only with the password grant (`cp-dev-login`), not in the console.

**Container image.** `docker build -t cip/admin-console:dev apps` builds the BFF with the console (non-root, health check `GET /healthz`). Run it with the same `CP_BFF_*` and `CP_API_URL` settings and `CP_BFF_PUBLIC_URL` set to the address operators open.

**Smoke test (TS-010-60).** With the stack, the API and the console running, `npm run smoke -w @cp/admin-console` (from `apps/`) creates a fresh operator, signs in with password and TOTP through the real Keycloak pages, creates a tenant, waits for it to be `ACTIVE` and signs out. Settings: `SMOKE_CONSOLE_URL`, `SMOKE_KEYCLOAK_URL`, `SMOKE_KEYCLOAK_ADMIN`, `SMOKE_KEYCLOAK_ADMIN_PASSWORD` (see `apps/admin-console/tests/smoke/smoke.spec.ts`). Not part of `npm run verify`.
