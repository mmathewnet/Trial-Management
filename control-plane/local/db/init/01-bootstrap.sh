#!/bin/sh
# Runs local/db/bootstrap.sql inside the official PostgreSQL image on first start
# (/docker-entrypoint-initdb.d). Used by local/docker-compose.yml and by the test containers.
# Passwords come from environment variables; none is stored in this repository.
set -e

for name in CP_MIGRATOR_PASSWORD CP_APP_PASSWORD CP_PROVISIONER_PASSWORD DP_APP_PASSWORD; do
    eval "value=\${$name:-}"
    if [ -z "$value" ]; then
        echo "01-bootstrap.sh: environment variable $name is required" >&2
        exit 1
    fi
done

psql -v ON_ERROR_STOP=1 --no-psqlrc --quiet \
    --username "${POSTGRES_USER:-postgres}" --dbname postgres \
    -v cp_migrator_password="$CP_MIGRATOR_PASSWORD" \
    -v cp_app_password="$CP_APP_PASSWORD" \
    -v cp_provisioner_password="$CP_PROVISIONER_PASSWORD" \
    -v dp_app_password="$DP_APP_PASSWORD" \
    -f /bootstrap/bootstrap.sql
