#!/usr/bin/env bash
set -euo pipefail

create_isolated_db() {
    local db_name="$1"
    local db_user="$2"
    local db_pass="$3"

    if [[ -z "${db_user}" || -z "${db_pass}" ]]; then
        echo "ERROR: Missing user/password for database ${db_name}" >&2
        exit 1
    fi

    psql -v ON_ERROR_STOP=1 --username "${POSTGRES_USER}" --dbname "${POSTGRES_DB:-postgres}" \
        -v db_name="${db_name}" \
        -v db_user="${db_user}" \
        -v db_pass="${db_pass}" <<'EOSQL'
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'db_user', :'db_pass')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'db_user')\gexec

SELECT format('CREATE DATABASE %I OWNER %I', :'db_name', :'db_user')
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = :'db_name')\gexec

SELECT format('REVOKE CONNECT ON DATABASE %I FROM PUBLIC', :'db_name')\gexec
SELECT format('GRANT CONNECT ON DATABASE %I TO %I', :'db_name', :'db_user')\gexec
EOSQL
}

create_isolated_db "catalog_db" "${CATALOG_DB_USER}" "${CATALOG_DB_PASS}"
create_isolated_db "member_db" "${MEMBER_DB_USER}" "${MEMBER_DB_PASS}"
create_isolated_db "circulation_db" "${CIRCULATION_DB_USER}" "${CIRCULATION_DB_PASS}"
create_isolated_db "inventory_db" "${INVENTORY_DB_USER}" "${INVENTORY_DB_PASS}"
create_isolated_db "fine_db" "${FINE_DB_USER}" "${FINE_DB_PASS}"
create_isolated_db "notification_db" "${NOTIFICATION_DB_USER}" "${NOTIFICATION_DB_PASS}"

echo "Initialized 6 isolated PostgreSQL databases successfully."
