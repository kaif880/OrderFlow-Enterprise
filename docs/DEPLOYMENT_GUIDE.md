# Deployment guide

The release stack adds six Linux Java images and a React image served by an unprivileged Nginx reverse proxy. The original infrastructure-only Compose command and its named volumes remain available for host-run development. The release stack uses its own project-scoped volumes.

## Start a local deployment

Use Docker with BuildKit and Docker Compose 2.24.4 or newer. Use PowerShell 7 for the environment bootstrap and validation commands. Run commands from the repository root. For the release stack with monitoring, plan for at least 3 GiB of Docker memory and allow space for the build cache, containers, and persistent databases.

```powershell
pwsh -NoProfile -File scripts/init-env.ps1 -AppendMissing
$env:ORDERFLOW_DEPLOY_COOKIE_SECURE = 'false'
pwsh -NoProfile -File scripts/validate-deployment.ps1
docker compose -f docker-compose.yml -f docker-compose.deploy.yml build
docker compose -f docker-compose.yml -f docker-compose.deploy.yml up -d --wait --wait-timeout 240
```

Open the console at `http://127.0.0.1:8074`. Sign in with the bootstrap account from the ignored environment file. The Compose service health checks use the local Actuator health endpoint, and `/healthz` is the reverse proxy health check. Run `docker compose ... config -q` for structural validation without emitting the resolved environment.

The first startup creates the five PostgreSQL databases, configures separate RabbitMQ application accounts, runs Flyway, and waits for downstream services before exposing the console. Changing a PostgreSQL bootstrap variable after the volume has been initialized does not rotate its credential. Follow the runbook to rotate a persisted account.

The release stack pins PostgreSQL 16.16, Redis 7.4.12, and RabbitMQ 4.4.1. Use fresh release volumes for the independent deployment. Migrate an existing broker with a planned RabbitMQ upgrade or an isolated cutover after draining queues and reconciling outbox state. [RabbitMQ upgrade paths](https://www.rabbitmq.com/docs/upgrade)

On Linux, provision the two JWT key files before startup. UID 10001 needs read access to the public key and the Auth private key, which is mounted only in Auth. Restrict private key and environment-file access to their operators. Keep staging and production environment files and signing keys independent. On Docker Desktop, confirm bind mounts map to readable regular files.

## Optional monitoring

```powershell
pwsh -NoProfile -File scripts/init-monitoring.ps1 -ContainerTargets -RuntimeDirectory .local/release-monitoring
$env:ORDERFLOW_MONITORING_RUNTIME = './.local/release-monitoring'
pwsh -NoProfile -File scripts/validate-deployment.ps1 -Monitoring
docker compose -f docker-compose.yml -f docker-compose.deploy.yml -f docker-compose.monitoring.yml -f docker-compose.deploy-monitoring.yml --profile monitoring up -d --wait --wait-timeout 240
```

Use the same broker virtual host for `-VirtualHost` and the deployed environment. Grafana is at `http://127.0.0.1:3001` by default and requires authentication. Prometheus, RabbitMQ management, metrics, Actuator, PostgreSQL, Redis, and the five downstream applications have no published ports. Grafana's provisioning files and Prometheus's key and Basic Auth files are generated under the ignored runtime directory. The authorized console shows the public Grafana origin, while Gateway probes Grafana on its private network.

On Linux, restrict the monitoring runtime directory to deployment operators (for example, mode `0700` on a rootful Docker host). Ensure the mounted files remain readable by the Prometheus, Grafana, and Java container users. The Docker daemon reads these files on behalf of the isolated containers.

## External HTTPS

Keep the proxy bound to loopback and configure a host TLS reverse proxy or private load balancer in front of it. Enforce HTTPS, add HSTS to the public HTTPS listener, and block direct network access to Docker service ports. Use one public origin for the SPA and API, set `ORDERFLOW_PUBLIC_ORIGIN=https://console.example.com`, and keep `ORDERFLOW_DEPLOY_COOKIE_SECURE=true`. Serve Grafana on a separate authenticated HTTPS endpoint if operators require external access. Set `ORDERFLOW_GRAFANA_PUBLIC_ORIGIN` to that origin and restrict access through your operator network. Revalidate the authenticated observability routes whenever the perimeter changes.

The stack runs on a single Docker host with local volumes. It uses the OrderFlow simulated payment and notification providers. External production operation requires provider integration, independent encrypted backups, and a monitored capacity plan.

## Disposable smoke test

Start a separate Compose project on an unused loopback port with a dedicated ignored environment file and bootstrap credentials. Then run the following command. It creates stock, customer, order, payment, and notification fixture records.

```powershell
$env:ORDERFLOW_DEPLOY_SMOKE_FIXTURE = '1'
node --env-file .local/deployment-fixture.env scripts/smoke-deployment.mjs
```

For a monitoring-enabled fixture, set `ORDERFLOW_EXPECT_MONITORING=true` and include the chosen `ORDERFLOW_GRAFANA_PUBLIC_ORIGIN` in its environment file.
