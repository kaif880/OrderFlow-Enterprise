#!/usr/bin/env bash
set -euo pipefail
umask 077

if [[ $# -lt 2 || ( $1 != backup && $1 != restore ) ]]; then
    echo 'Usage: scripts/postgres-backup.sh backup|restore DIRECTORY [Compose project options]' >&2
    exit 2
fi

operation=$1
archive=$2
shift 2
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
compose=(docker compose --project-directory "$root" -f "$root/docker-compose.yml" -f "$root/docker-compose.deploy.yml" "$@")
services=(AUTH ORDER INVENTORY PAYMENT NOTIFICATION)
dumps=(AUTH.dump ORDER.dump INVENTORY.dump PAYMENT.dump NOTIFICATION.dump)

database_command() {
    "${compose[@]}" exec -T postgres sh -eu -c '
        action=$1
        service=$2
        dbvar=ORDERFLOW_${service}_DB
        rolevar=ORDERFLOW_${service}_DB_USER
        database=$(printenv "$dbvar")
        role=$(printenv "$rolevar")
        case $action in
            backup)
                exec pg_dump --username "$POSTGRES_USER" --dbname "$database" --format=custom
                ;;
            empty)
                count=$(psql --username "$POSTGRES_USER" --dbname "$database" --tuples-only --no-align \
                    --set ON_ERROR_STOP=1 --command "SELECT count(*) FROM pg_class JOIN pg_namespace n ON n.oid = relnamespace WHERE n.nspname = '\''public'\''")
                test "$count" -eq 0
                ;;
            restore)
                exec pg_restore --username "$POSTGRES_USER" --dbname "$database" --no-owner --no-privileges \
                    --role "$role" --exit-on-error --single-transaction
                ;;
        esac
    ' orderflow-backup "$@"
}

if [[ $operation == backup ]]; then
    mkdir -- "$archive" || { echo 'Backup requires a new archive directory.' >&2; exit 1; }
    for service in "${services[@]}"; do
        database_command backup "$service" > "$archive/$service.dump"
        printf 'Backed up %s.\n' "$service"
    done
    (cd -- "$archive" && sha256sum "${dumps[@]}" > SHA256SUMS)
else
    (cd -- "$archive" && sha256sum "${dumps[@]}" | cmp -s - SHA256SUMS) || {
        echo 'Backup manifest does not match all five database dumps.' >&2
        exit 1
    }
    for service in "${services[@]}"; do
        database_command empty "$service" || {
            printf 'Restore refused. The %s database is unavailable or its public schema is occupied.\n' "$service" >&2
            exit 1
        }
    done
    for service in "${services[@]}"; do
        database_command restore "$service" < "$archive/$service.dump"
        printf 'Restored %s.\n' "$service"
    done
fi
