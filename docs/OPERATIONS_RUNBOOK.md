# Operations runbook

## Startup and health

Validate the resolved environment with `scripts/validate-deployment.ps1`. Start the selected Compose profile with `up -d --wait --wait-timeout 240`, then check `docker compose ps` and the console's `/healthz` endpoint. Investigate unhealthy services in startup order. PostgreSQL initializes isolated databases, RabbitMQ creates its four scoped users, and the Java services apply migrations before Gateway and Nginx start. Use the authorized console for downstream health and the optional Grafana dashboards.

Inspect only the affected service logs and correlate by request ID. The proxy access log records method, normalized path, status, and elapsed time. Keep tokens in authorization headers and credentials in the request body. Treat Docker daemon access, runtime environment files, and backups as privileged.

The release memory limits are development starting points. Gateway reserves 320 MiB by default and caps its Netty direct memory to leave room for native allocations. Tune `ORDERFLOW_GATEWAY_MEMORY` and `ORDERFLOW_GATEWAY_JAVA_OPTS` together for the workload. Size the other JVM containers for heap and native usage, reserve memory for PostgreSQL connections, and leave headroom for broker queue growth and Redis AOF rewrites. Redis rejects new allocations at its configured data limit so active session or revocation keys survive memory pressure. Keep that data limit below the Redis container limit.

Gateway uses a 12-second upstream response timeout and a 14-second circuit-breaker time limiter in the release profile. Nginx has a 30-second read deadline. Keep that ordering when setting `ORDERFLOW_RELEASE_HTTP_TIMEOUT` and `ORDERFLOW_RELEASE_CIRCUIT_TIMEOUT_MS` for a slower host.

## Graceful shutdown

Stop ingress first, then let accepted work and outbox publications drain. Stop the application services with `docker compose stop`; the Java runtime receives the termination signal and Spring gets its configured lifecycle deadline. Stop monitoring, the broker, Redis, and PostgreSQL after application shutdown if the host is being retired. Keep the existing named volumes available for restart.

## Upgrades and rollback

1. Record the previous verified image archive, its checksums, the running image IDs, and configuration revision.
2. Stop ingress for incompatible database changes and take a quiesced backup. Test the migration on a restored database project.
3. Load the verified release image archive and select its tag using `ORDERFLOW_IMAGE_TAG`. Run `docker compose up -d --no-build --wait`. Inspect health, sign in, and verify a representative order workflow plus monitoring.
4. For a compatible change, restore the previous image tag and deploy with `--no-build`. When a migration is irreversible, restore the previous database backup to a new project and cut over only after validating schema, messaging state, and the matching image set.

## Credential rotation

Replace service-client secrets in Auth and in the corresponding client together. Rotate persisted PostgreSQL users through PostgreSQL, update the appropriate runtime files, and restart affected clients. Broker service passwords are reconciled by the one-shot broker setup job. Signing-key rotation requires a planned session cutover. Mount replacement files with the minimum permissions needed by their runtime users.
