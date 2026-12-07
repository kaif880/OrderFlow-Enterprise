# PostgreSQL backup and restore

OrderFlow uses five business databases. Use the same PostgreSQL major version on both sides of a recovery drill. The helper runs `pg_dump` and `pg_restore` in the target project's PostgreSQL container so the client version can follow the server image. The archive contains application records, including Auth password hashes, and requires encrypted transport, storage, and controlled access.

## Create an archive

On the release host, quiesce the environment so sequential database snapshots represent the same business cut. Stop ingress, let active Sagas and outboxes drain, and stop the Java application containers while PostgreSQL stays available. Record the release image IDs, migration history, and the snapshot time. Use Bash from the repository root.

```bash
scripts/postgres-backup.sh backup .local/backups/2026-12-07 --project-name orderflow-release
```

The destination directory must be new and its parent must exist. The helper creates five PostgreSQL custom-format dumps and then writes a SHA-256 manifest. An interrupted operation leaves an incomplete directory that cannot pass the restore preflight. Protect the archive and manifest together in independently controlled storage.

## Restore into a new project

Create an isolated PostgreSQL project with the database names and roles that will own the restored schema. Use a protected environment file appropriate to that project. Keep application containers stopped before the restore.

```bash
docker compose --project-name orderflow-restore --env-file .local/restore.env \
  -f docker-compose.yml -f docker-compose.deploy.yml up -d --wait postgres
scripts/postgres-backup.sh restore .local/backups/2026-12-07 \
  --project-name orderflow-restore --env-file .local/restore.env
```

The helper validates all five checksums and refuses a restore if any target already has public schema objects. Each `pg_restore` is atomic within its database and applies the destination service role. Five databases remain five separate transactions. On a partial restore, create another empty target project and repair the cause before trying again.

Inspect Flyway history and table ownership, check committed business records in the restored databases, and then start the matching application versions against the isolated stack. Rehearse cutover using a separate endpoint. Preserve the previous volumes through the agreed retention period.

This helper covers PostgreSQL. Capture the RabbitMQ broker volumes and Redis session state separately when a coordinated recovery requires them. Preserve signing material and runtime configuration through a separate secret backup procedure. A database-only restore requires reconciliation of orders, payments, messaging position, and session policy before serving traffic.
