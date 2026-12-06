# Alerting runbook

Prometheus evaluates `monitoring/prometheus/alerts.yml` every 15 seconds. The thresholds below are development defaults. Tune each expression and hold period from deployment baselines and business impact. Grafana displays firing alerts. External notification delivery requires an Alertmanager and a deployment-specific receiver.

| Alert | Development threshold | Hold |
| --- | --- | --- |
| Target unavailable | Configured scrape returns `up == 0` | 45 seconds |
| HTTP error rate | Service 5xx ratio over 5%, with at least 20 requests in 5 minutes | 2 minutes |
| HTTP latency | Service p95 over 750 ms, with at least 20 requests in 5 minutes | 2 minutes |
| Queue backlog | Business queue with more than 100 ready or unacknowledged messages | 2 minutes |
| Dead letter | Nonempty DLQ or a dead-letter disposition in the previous 5 minutes | Immediate |
| Stuck Saga | At least one overdue or manually blocked workflow | 1 minute |
| Outbox publication | Failed attempt during the previous 5 minutes | 30 seconds |
| Database pool exhaustion | Pool at least 95% active with waiting borrowers | 1 minute |
| Open breaker | Open or forced open | Immediate |
| Snapshot unavailable | Sampler cannot read durable state | 1 minute |
| Redis unavailable | Auth cannot ping shared Redis | 1 minute |

### Target unavailable

Check Prometheus target errors, Java process health and host routing. A 401 indicates a scrape authentication problem. Confirm that the recovered target has `up == 1`.

### HTTP errors

Inspect the Microservice Performance dashboard and follow a correlation ID into gateway and downstream logs. Check deployment changes and dependency failures. Confirm the 5xx ratio falls below threshold at representative traffic.

### HTTP latency

Check p50, p95 and p99 together. Compare queue pressure, GC and HikariCP usage before adjusting timeouts. Confirm recovery at a representative request rate.

### Queue backlog

Compare ready and unacknowledged counts. Excess ready messages can indicate a stalled consumer. High unacknowledged depth warrants looking at active handlers and dependency latency. Confirm the backlog drains after recovery.

### Dead letter

Inspect event type and delivery attempts using the Event Monitor. Use existing audited replay only after correcting the cause. Confirm the DLQ drains and allow the disposition lookback to expire.

### Stuck Saga

Check workflow step, timestamps, related incident and current state. Use the existing audited recovery actions for the affected transition. Confirm the workflow resumes or reaches its expected terminal state.

### Outbox publication

Check broker health, virtual host permissions and downstream queue bindings. Compare the durable backlog with retry and terminal rows. Confirm repeated failures cease through the five-minute lookback.

### Pool exhaustion

Check database connections, locks and transaction duration. Recover the dependency or reduce pressure before changing pool size. Confirm borrowers no longer wait.

### Breaker open

Inspect downstream errors and timeout rates. Confirm the breaker progresses through half-open to closed on healthy calls and the corresponding incident is reviewed.

### Snapshot unavailable

Check PostgreSQL connectivity and schema migrations. Confirm sampler health and values resume after the next sampling interval.

### Redis unavailable

Check connectivity, credentials and Redis health. Confirm `orderflow_redis_up == 1` and verify normal authentication. Keep existing token revocation behavior intact.

## Exercising the rules

`alerts.test.yml` tests firing and recovery with controlled input series. To exercise target availability against a live deployment, stop one **isolated** Java instance, wait for the unavailable alert, start it again, then confirm the target and alert recover. Perform broker and business-workflow checks only in a dedicated fixture virtual host and database.
