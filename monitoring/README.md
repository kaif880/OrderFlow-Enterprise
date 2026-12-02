# Monitoring & Observability (Scaffolding for Phase 6)

Every OrderFlow Spring Boot service exposes `/actuator/prometheus` via `micrometer-registry-prometheus`.

Planned isolated ports for Phase 6 observability stack:
- **Prometheus**: `9091` (scrape configuration prepared in `prometheus/prometheus.yml`)
- **Grafana**: `3001` (dashboards and alert rules to be added in Phase 6)
