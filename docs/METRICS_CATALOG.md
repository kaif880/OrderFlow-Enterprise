# Metrics catalog

Prometheus attaches `service`, `job`, and `instance` from static scrape targets. An HTTP URI label uses a framework route template and each registry admits up to 75 distinct URI label values. Business labels come from source-code enums or the fixed queue names. Metrics do not label requests with account identities, order or payment references, request headers, credentials, event content, or correlation IDs.

| Metric or series family | Meaning and unit |
| --- | --- |
| `up` | Prometheus target scrape result. 1 is successful, 0 is unavailable. |
| `http_server_requests_seconds_count`, `_bucket`, `_sum` | HTTP latency histogram and request counts. Dimensions include method, route template, and response status. Use rates over counters and aggregate histogram buckets before calculating p50, p95 or p99. Filter Actuator requests for API traffic views. |
| `jvm_memory_used_bytes`, `jvm_gc_pause_seconds_*`, `jvm_threads_live_threads` | JVM used memory in bytes, pause duration and frequency, and live threads. |
| `hikaricp_connections_active`, `_max`, `_pending` | Active connections, configured capacity and threads waiting, by pool. |
| `orderflow_redis_up` | Shared Redis ping from Auth Service. 1 is reachable, 0 is down, and NaN indicates unavailable observation. |
| `rabbitmq_detailed_queue_messages`, `_ready`, `_unacked` | RabbitMQ per-queue message counts. Queue depth includes ready and unacknowledged messages. |
| `orderflow_outbox_backlog`, `orderflow_outbox_terminal` | Durable pending, in-progress and retryable rows, plus a separate count of terminal failures. |
| `orderflow_outbox_publish_failures_total` | Failed publication attempts, which can include multiple attempts for one event. |
| `orderflow_inbox_retries_total`, `orderflow_inbox_dead_letters_total` | Retry and dead-letter dispositions requested and submitted to RabbitMQ. These counters can include repeat deliveries. DLQ gauges measure actual broker depth. |
| `orderflow_saga_workflows`, `orderflow_saga_stuck` | Durable workflow counts by status and workflows over the configured recovery age or requiring manual intervention. Customer payment waits are excluded from the stuck count. |
| `orderflow_saga_execution_seconds_count`, `_sum` | Committed terminal or manual outcomes and elapsed time from Saga start. Includes time waiting for the customer where applicable. A workflow that resumes after manual intervention may later produce a different outcome. |
| `orderflow_payment_attempts`, `orderflow_payment_compensations` | Durable payment attempt counts by operation and status and compensating refunds by status. These are record counts, so query them as gauges. |
| `orderflow_inventory_reservation_rejections_total` | Reserve operations rejected by business rules, grouped by stable error code. |
| `resilience4j_circuitbreaker_state` | One-hot state from each existing breaker. `open` or `forced_open` indicates protection. |
| `orderflow_incidents_active` | Open and acknowledged persistent incidents by severity. |
| `orderflow_snapshot_up` | Sampler's latest successful snapshot status. Missing snapshot values are NaN until the sampler succeeds. |

Per-service database gauges represent the same durable data across replicas. If running multiple replicas against the same database, use `max by(...)` to de-duplicate those gauges. Counters and histogram buckets can be added across replicas. Rack or zone topology and external log shipping are deployment concerns.
