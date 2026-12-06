# Observability architecture

OrderFlow exports Micrometer metrics from the gateway and five Spring Boot services. Prometheus also scrapes the RabbitMQ native exporter for the selected virtual host. Grafana queries Prometheus through its server-side data source. The OrderFlow **Monitoring** page shows the existing live service health check and a short-lived Grafana availability check. It refreshes on navigation or operator request and leaves time-series visualization and rule evaluation to Prometheus and Grafana.

## Start the optional stack

1. Start the existing OrderFlow PostgreSQL, Redis, and RabbitMQ stack with `docker compose up -d`.
2. Run `pwsh -File scripts/init-monitoring.ps1` from the repository root. Use `-VirtualHost` to select the actual OrderFlow RabbitMQ virtual host and `-ApplicationHost` if services have a different private address. The script generates independent scrape, Grafana, and database credentials and persists its runtime configuration in ignored `.local/monitoring/`. The first run uses a pinned Apache HTTP Server image to hash the Prometheus reader credential. Keep the directory accessible only to the operator and Docker.
3. Enable the native exporter on the running OrderFlow broker with `docker compose exec -T rabbitmq rabbitmq-plugins enable rabbitmq_prometheus`. The exporter stays on the Docker network and does not publish a host port.
4. Set `ORDERFLOW_MONITORING_SCRAPE_KEY` from `.local/monitoring/metrics-scrape-key` in the environment of each Java service. Set `ORDERFLOW_MONITORING_GRAFANA_URL=http://127.0.0.1:3001` for the gateway if the console should offer Grafana. Restart the Java applications with those settings. On Docker Desktop, Prometheus uses `host.docker.internal` and the standard service ports 8080–8085. On Linux, give Prometheus an explicit private application hostname or address reachable from its Docker network.
5. Start monitoring with `docker compose -f docker-compose.yml -f docker-compose.monitoring.yml --profile monitoring up -d prometheus grafana`. Provisioned dashboards appear in the **OrderFlow** Grafana folder. Log in at `http://127.0.0.1:3001` using the configured Grafana admin username and the generated password file.

The overlay keeps Prometheus data for up to seven days or 512 MB of TSDB blocks, whichever limit is reached first. Allow additional space for the Prometheus WAL and Grafana's persistent files and database. Grafana stores metadata in a dedicated PostgreSQL container. Its login role can own and migrate that database, and the database administrator credential is available only to the database container. The overlay's `stop grafana prometheus grafana-db` command stops monitoring and retains the volumes and business dependencies. [Grafana database settings](https://grafana.com/docs/grafana/latest/setup-grafana/configure-grafana/#database)

| Component | Network and access |
| --- | --- |
| Grafana | Published only on loopback by default through a dedicated ingress bridge. Anonymous access and signup are disabled. Queries its provisioned server-side data source on the private monitoring network. |
| Grafana metadata database | No host port. Private monitoring network and a dedicated data volume. |
| Prometheus | No host port. Basic authentication with a dedicated reader credential. Lifecycle and administrative APIs stay disabled. Its data network attachment is used to scrape the host and RabbitMQ. |
| RabbitMQ exporter | Native broker metrics on TCP 15692 inside the OrderFlow Docker network. Restrict membership to trusted services. Prometheus retains only the eight named OrderFlow queues and queries only the selected virtual host. |
| Actuator | Existing JWT Admin access is unchanged. Optional machine key authorizes exactly one direct GET to `/actuator/prometheus`. It grants no business, other Actuator, or proxied access. The gateway strips the scrape header from upstream routes. |
| Operations console | The Monitoring page and gateway probe require the existing OrderFlow Admin role. Grafana has its own login and permissions. Use a Grafana Viewer account for routine dashboard access. |

Local Docker traffic uses HTTP. In a shared environment use TLS, a secret manager, and infrastructure ACLs for the monitoring plane and the application endpoints. The file bootstrap is intended for a trusted local host. Grafana sets its bootstrap admin password on the first start with a fresh volume. Rotate existing accounts using Grafana and update the matching secret files and data source when rotating machine credentials.

## Data collection

The applications publish Micrometer's route-template HTTP metrics and histogram buckets. Prometheus computes request and error rates and aggregates buckets by service before calculating percentiles. Each Java service has JVM metrics. Five database-owning services expose HikariCP utilization. Auth Service measures the shared Redis dependency with a ping.

Business state snapshots run every 30 seconds outside the request and business scheduler threads. Scraping reads the cached snapshot. When database sampling fails, values are marked unavailable and the sampler health metric becomes 0. Saga timing records after the business transaction commits. Inbox and outbox counters describe delivery dispositions and publication attempts. Existing correlation IDs and structured logs remain independent of metric labels.

## Validation commands

```powershell
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml --profile monitoring config --quiet
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml --profile monitoring exec -T prometheus promtool check config /etc/prometheus/prometheus.yml
docker run --rm --entrypoint /bin/promtool -v "${PWD}/monitoring/prometheus:/rules:ro" -w /rules prom/prometheus:v3.13.3 test rules alerts.test.yml
```

See the [metric catalog](METRICS_CATALOG.md) and [alert runbook](ALERTING_RUNBOOK.md).
