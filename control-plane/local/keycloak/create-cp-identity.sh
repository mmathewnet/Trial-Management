#!/bin/sh
# Creates the control plane's Keycloak admin user (spec 003, plan D2) in the local Keycloak:
#   user cp-identity in realm master with role create-realm only; it signs in through admin-cli (Keycloak 26 refuses
#   client-credentials tokens on its Admin API). Keycloak makes the creator of a realm its administrator, so
#   cp-identity manages the tenant realms it creates and nothing else. Password: CP_KEYCLOAK_ADMIN_PASSWORD from .env.
# Safe to run again.
#
# Run from control-plane/ after "docker compose ... up -d":
#   sh local/keycloak/create-cp-identity.sh
set -e

ENV_FILE=${ENV_FILE:-.env}
[ -f "$ENV_FILE" ] || { echo "create-cp-identity: $ENV_FILE not found" >&2; exit 1; }
# shellcheck disable=SC1090
. "./$ENV_FILE"
for name in KC_BOOTSTRAP_ADMIN_USERNAME KC_BOOTSTRAP_ADMIN_PASSWORD CP_KEYCLOAK_ADMIN_USERNAME CP_KEYCLOAK_ADMIN_PASSWORD; do
    eval "value=\${$name:-}"
    [ -n "$value" ] || { echo "create-cp-identity: $name must be set in $ENV_FILE" >&2; exit 1; }
done

# MSYS_NO_PATHCONV: stops Git Bash on Windows from rewriting container paths; no effect elsewhere.
kcadm() {
    MSYS_NO_PATHCONV=1 docker compose -f local/docker-compose.yml --env-file "$ENV_FILE" exec -T keycloak /opt/keycloak/bin/kcadm.sh "$@"
}

kcadm config credentials --server http://localhost:8080 --realm master \
    --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null 2>&1

if kcadm get users -r master -q username="$CP_KEYCLOAK_ADMIN_USERNAME" -q exact=true --fields username | grep -q "\"$CP_KEYCLOAK_ADMIN_USERNAME\""; then
    echo "user $CP_KEYCLOAK_ADMIN_USERNAME: exists"
else
    kcadm create users -r master -s username="$CP_KEYCLOAK_ADMIN_USERNAME" -s enabled=true -s emailVerified=true \
        -s email="$CP_KEYCLOAK_ADMIN_USERNAME@cip.local" -s firstName=Control -s lastName=Plane >/dev/null 2>&1
    echo "user $CP_KEYCLOAK_ADMIN_USERNAME: created"
fi
kcadm set-password -r master --username "$CP_KEYCLOAK_ADMIN_USERNAME" --new-password "$CP_KEYCLOAK_ADMIN_PASSWORD" >/dev/null 2>&1
kcadm add-roles -r master --uusername "$CP_KEYCLOAK_ADMIN_USERNAME" --rolename create-realm >/dev/null 2>&1
echo "user $CP_KEYCLOAK_ADMIN_USERNAME: role create-realm, password from .env"
