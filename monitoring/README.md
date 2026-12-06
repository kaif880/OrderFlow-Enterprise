# OrderFlow monitoring

The optional monitoring Compose overlay runs Prometheus, Grafana, and Grafana's private PostgreSQL metadata store. Grafana is available on loopback port 3001 and provides seven provisioned dashboards. Prometheus is reachable on the Docker network and requires authentication.

See the [setup and security model](../docs/OBSERVABILITY_ARCHITECTURE.md), [metrics catalog](../docs/METRICS_CATALOG.md), and [alerting runbook](../docs/ALERTING_RUNBOOK.md).
