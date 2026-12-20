#!/bin/sh
# Local development only: lets a person sign in to the control-plane API with a username and password.
#
# Creates in realm "platform" of the local Keycloak (local/docker-compose.yml):
#   - client  cp-dev-login  public, password grant only (never use this client outside a developer machine)
#   - user    dev-admin     role platform-admin   (password: DEV_ADMIN_PASSWORD in .env)
#   - user    dev-support   role platform-support (password: DEV_SUPPORT_PASSWORD in .env)
# Safe to run again: existing client and users are kept, passwords are reset to the .env values.
#
# Run from control-plane/ after "docker compose ... up -d":
#   sh local/keycloak/create-dev-login.sh
set -e

ENV_FILE=${ENV_FILE:-.env}
if [ ! -f "$ENV_FILE" ]; then
    echo "create-dev-login: $ENV_FILE not found (copy .env.example and fill it in)" >&2
    exit 1
fi
# shellcheck disable=SC1090
. "./$ENV_FILE"
for name in KC_BOOTSTRAP_ADMIN_USERNAME KC_BOOTSTRAP_ADMIN_PASSWORD DEV_ADMIN_PASSWORD DEV_SUPPORT_PASSWORD; do
    eval "value=\${$name:-}"
    if [ -z "$value" ]; then
        echo "create-dev-login: $name must be set in $ENV_FILE" >&2
        exit 1
    fi
done

# MSYS_NO_PATHCONV: stops Git Bash on Windows from rewriting container paths such as /opt/...; no effect elsewhere.
kcadm() {
    MSYS_NO_PATHCONV=1 docker compose -f local/docker-compose.yml --env-file "$ENV_FILE" exec -T keycloak /opt/keycloak/bin/kcadm.sh "$@"
}

kcadm config credentials --server http://localhost:8080 --realm master \
    --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null

if kcadm get clients -r platform -q clientId=cp-dev-login --fields clientId | grep -q cp-dev-login; then
    echo "client cp-dev-login: exists"
else
    kcadm create clients -r platform -s clientId=cp-dev-login -s name="Local development login" \
        -s publicClient=true -s directAccessGrantsEnabled=true -s standardFlowEnabled=false \
        -s implicitFlowEnabled=false -s serviceAccountsEnabled=false -s fullScopeAllowed=true \
        -s 'defaultClientScopes=["basic","roles"]' >/dev/null
    echo "client cp-dev-login: created"
fi

dev_user() {
    username=$1 role=$2 password=$3 last=$4
    if kcadm get users -r platform -q username="$username" -q exact=true --fields username | grep -q "\"$username\""; then
        echo "user $username: exists"
    else
        kcadm create users -r platform -s username="$username" -s enabled=true -s emailVerified=true \
            -s email="$username@cip.local" -s firstName=Dev -s lastName="$last" >/dev/null
        echo "user $username: created"
    fi
    kcadm set-password -r platform --username "$username" --new-password "$password" >/dev/null
    kcadm add-roles -r platform --uusername "$username" --rolename "$role" >/dev/null
    # Local only: no TOTP set-up, so the password grant works (real operators must set up TOTP, spec 003 D9).
    user_id=$(kcadm get users -r platform -q username="$username" -q exact=true --fields id --format csv --noquotes)
    kcadm update "users/$user_id" -r platform -s 'requiredActions=[]' >/dev/null
    echo "user $username: role $role, password from .env"
}

dev_user dev-admin platform-admin "$DEV_ADMIN_PASSWORD" Admin
dev_user dev-support platform-support "$DEV_SUPPORT_PASSWORD" Support
