#!/bin/sh
set -eu

create_isolated_service_db() {
  db_name="$1"
  db_user="$2"
  db_pass="$3"

  psql -v ON_ERROR_STOP=1 \
    --username "$POSTGRES_USER" \
    --dbname "$POSTGRES_DB" \
    -v target_db="$db_name" \
    -v target_user="$db_user" \
    -v target_pass="$db_pass" <<'EOSQL'
SELECT format('CREATE ROLE %I WITH LOGIN PASSWORD %L', :'target_user', :'target_pass')
WHERE NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = :'target_user')
\gexec

SELECT format('CREATE DATABASE %I OWNER %I', :'target_db', :'target_user')
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = :'target_db')
\gexec

SELECT format('REVOKE ALL ON DATABASE %I FROM PUBLIC', :'target_db')
\gexec

SELECT format('GRANT ALL PRIVILEGES ON DATABASE %I TO %I', :'target_db', :'target_user')
\gexec
EOSQL

  psql -v ON_ERROR_STOP=1 \
    --username "$POSTGRES_USER" \
    --dbname "$db_name" \
    -v target_user="$db_user" <<'EOSQL'
SELECT format('ALTER SCHEMA public OWNER TO %I', :'target_user')
\gexec
EOSQL
}

create_isolated_service_db "$ORDERFLOW_AUTH_DB" "$ORDERFLOW_AUTH_DB_USER" "$ORDERFLOW_AUTH_DB_PASSWORD"
create_isolated_service_db "$ORDERFLOW_ORDER_DB" "$ORDERFLOW_ORDER_DB_USER" "$ORDERFLOW_ORDER_DB_PASSWORD"
create_isolated_service_db "$ORDERFLOW_INVENTORY_DB" "$ORDERFLOW_INVENTORY_DB_USER" "$ORDERFLOW_INVENTORY_DB_PASSWORD"
create_isolated_service_db "$ORDERFLOW_PAYMENT_DB" "$ORDERFLOW_PAYMENT_DB_USER" "$ORDERFLOW_PAYMENT_DB_PASSWORD"
create_isolated_service_db "$ORDERFLOW_NOTIFICATION_DB" "$ORDERFLOW_NOTIFICATION_DB_USER" "$ORDERFLOW_NOTIFICATION_DB_PASSWORD"
