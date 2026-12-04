# OrderFlow Enterprise Phase 7 Verification Report

Phase 7 hardens concurrency, inter-service failure handling, and recovery for the distributed order workflow. Checkpoint `a902401` is the Phase 6 baseline and `a0b22dd` is the verified Phase 7 implementation. This report records the December 4, 2026 verification on Windows with Java 21 and Docker Desktop.

## Takeover checkpoint

The working tree contained 44 tracked modifications and 31 untracked files at takeover. The Phase 7 implementation already covered Resilience4j clients and gateway routes, incident management, compensation retry, an operations workspace, and a benchmark script. The latest saved Maven reports ran from 16:22 to 16:33 IST and recorded **86 tests passed across 36 classes**, including PostgreSQL and RabbitMQ Testcontainers. The saved Vite bundle predated that run. The latest Windows boot was at 20:49 IST after the reported BSOD. The workspace had no recorded Phase 7 browser run, benchmark result, completion report, or local Phase 7 commit.

Docker Desktop initially had no Linux engine listener. After startup, Engine `29.10.1` reported Linux and the existing PostgreSQL, RabbitMQ, and Redis containers were healthy. Verification used sequential builds, capped JVM memory, and staggered service startup. The live checks used five new `phase7dec04_*` databases, the `phase7dec04` RabbitMQ vhost, and Redis logical database 15. The existing databases, queues, and volumes were preserved.

## Implementation

- **Gateway and HTTP resilience.** Reactive gateway circuit breakers return a structured `503` on downstream failures. Service clients apply bounded retries with jitter, connection and read deadlines, and semaphore bulkheads. Expected business `4xx` responses are excluded from breaker failure counts.
- **Outbox.** A publisher claims the next due row with PostgreSQL `FOR UPDATE SKIP LOCKED`, releases the database lock before calling RabbitMQ, and fences completion with the claimed row version. Mandatory routing and publisher confirms are tied to each publish attempt. Broker connection, handshake, and channel operations have deadlines. Failed deliveries back off with jitter and exhausted rows remain available for audited replay.
- **Inbox.** PostgreSQL claims event IDs atomically and serializes concurrent delivery by row. The handler and processed marker commit before the broker ACK. On failure the consumer persists the attempt count and requeues the original delivery. Terminal failures move to the service DLQ. Redelivery after ACK loss reads the committed inbox marker.
- **Saga recovery.** Overlapping recovery sweeps recheck due compensations under the owning order lock. Attempts count dispatched commands and exhausted work escalates to a persistent incident. Manual compensation recovery rejects in-flight and terminal work. The Redis lease reduces concurrent sweeps and PostgreSQL protects transitions during a Redis outage.
- **Incidents.** Idempotent event ingestion, active-incident deduplication, operator notes, acknowledgement and resolution, and a role-gated audit trail are backed by PostgreSQL. Workers persist their incident reports in local outboxes. Successful Order Service recovery and its audit record commit together. Replay of an Order Service DLQ entry requires a RabbitMQ confirm. The console surfaces worker-owned record IDs for triage.
- **Event data validation.** The guard validates timestamp exceptions at the v1 envelope `timestamp` and the inventory reply `payload.items[].expiresAt` paths. Generated order and payment references require the expected field, complete format, and valid calendar date. The scanner checks free text and unrecognized fields for credential values and Luhn-valid PANs.

## Reproduction

Run the Maven and frontend checks against the local Java 21, Node, and Docker environment. From the repository root, use `mvnw.cmd -B package` on Windows and `npm test`, `npx tsc -b --noEmit`, `npm run lint`, and `npm run build` from `frontend/`.

Run `node scripts/load-test/orderflow-benchmark.mjs` from the repository root against an isolated `dev` stack with asynchronous Saga enabled. The script creates uniquely named fixtures and returns a nonzero exit status when stock or Saga assertions fail. It reports HTTP status counts, throughput, p50/p95/p99 request latency, and observed Saga convergence. Latency includes full HTTP response reads. Convergence includes the polling delay. The benchmark uses one local workstation and its seeded dataset.

## Automated regression

The final Maven reactor completed in **8m 49s** with **89 passed, zero failed, zero errors, and zero skipped**. All nine reactor projects packaged successfully. The real database and broker integration tests used `postgres:16-alpine` and `rabbitmq:3.13.7-management-alpine`. Surefire ended the Inventory test JVM after a 30-second shutdown timeout following the completed test suite.

| Module | Tests passed |
| --- | ---: |
| Common Contract | 10 |
| Common Web | 9 |
| API Gateway | 14 |
| Auth | 12 |
| Order | 18 |
| Inventory | 12 |
| Payment | 9 |
| Notification | 5 |

Frontend verification passed all **5 tests** with zero failures or skips. TypeScript, ESLint, and the production Vite build succeeded. The build emitted 471.01 kB of JavaScript and 28.42 kB of CSS before gzip.

## Failure injection

| Scenario | Verified result |
| --- | --- |
| Downstream `503` and business `4xx` | Gateway and service breakers opened on infrastructure failures, returned `503` during open state, and excluded expected client errors. |
| RabbitMQ container pause | Two failed publish attempts left the event retryable and produced one persisted broker incident. After unpause, audited replay transitioned the row to `PUBLISHED`. |
| ACK loss after commit | Redelivery read the processed inbox row, acknowledged it, and left the handler execution count at one. |
| Persistent handler failure | The inbox recorded four attempts, including the original delivery, then marked the event `DEAD_LETTERED`. |
| Redis outage and overlapping sweeps | A simulated Redis connection failure ran the fallback. Two overlapping recovery calls against PostgreSQL advanced the compensation attempt once and emitted one command. |
| Incident-report race | Ten concurrent reports with one deduplication key produced one active incident with ten occurrences. |
| Order payment versus cancellation | PostgreSQL serialization allowed one transition and rejected the conflicting operation. |
| Partial inventory confirmation | Following simulated interruption after confirmation of the first line, redelivery completed the second line. Concurrent confirm, release, and expiry preserved stock invariants. |
| Stalled Saga and exhausted compensation | Order Service persisted a critical incident. Authorized retry succeeded and attempts against a terminal Saga were rejected and audited. |

## Live performance benchmark

Run `8BB67F43` completed at 21:31 IST against the six `dev` applications. The host had 7.78 GiB RAM. Each service JVM used a 144 MiB heap limit and two reported processors. All **295 timed HTTP requests** succeeded. The separate contention stage accepted 20 requests and verified all 20 Saga outcomes.

| Workload | Concurrency | Requests | Requests/s | p50 ms | p95 ms | p99 ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Order list | 5 | 40 | 83.59 | 48.37 | 125.00 | 126.23 |
| Order list | 15 | 75 | 106.13 | 107.33 | 290.14 | 339.52 |
| Platform resilience snapshot | 10 | 30 | 8.82 | 887.75 | 1848.87 | 1849.35 |
| Inventory stock list | 30 | 120 | 90.99 | 255.87 | 668.73 | 684.24 |
| Create order | 10 | 20 | 6.91 | 1056.53 | 1991.74 | 2058.85 |
| Capture payment | 5 | 10 | 4.86 | 587.17 | 1471.56 | 1471.56 |

All 20 single-unit orders reached `AWAITING_PAYMENT` with observed convergence of **3968.38 ms p50 / 4797.19 ms p95**. All 10 capture requests reached `CONFIRMED` with **3341.61 ms p50 / 4630.11 ms p95** from payment submission. Of the 20 competing ten-unit orders, 10 reserved and 10 reached `INVENTORY_FAILED`. The final stock was **110 on hand, 110 reserved, 0 available** with no oversell. The Order Service summary showed zero pending or failed outbox rows and zero dead-lettered inbox rows after the burst.

## Live browser verification

Headless Microsoft Edge `158.0.4370.45` passed **14 browser and companion API assertions** with zero JavaScript errors or unexpected API failures. The browser used the built Vite UI against the real Gateway and five downstream services. An intentionally unroutable notification produced an `OUTBOX_EXHAUSTED` incident. The administrator acknowledged it, added a note, replayed the event after routing repair, and resolved it. RabbitMQ confirmed the replay and the outbox reached `PUBLISHED`. Reload preserved the resolution and audit. A viewer lacked the navigation entry and was denied direct access. The initial headless Chrome launcher exited before opening its debugging listener, so the run used Edge with a separate profile.

A restart of the isolated Order Service preserved the `RESOLVED` incident, the `PUBLISHED` outbox row, and exactly one successful replay audit entry. Temporary service and browser processes were stopped. Compose validation passed and all three existing infrastructure containers remained healthy. The isolated fixtures were retained. Final host measurements were **17.56 GiB free on C:**, **15.64 GiB free on D:**, and **1881 MiB available RAM**.

## Security and CI

The repository's secret hygiene check passed. Redacted Gitleaks scans of Git history and the working source tree flagged only the two documented idempotency keys in `docs/ORDER_API.md` and `docs/PAYMENT_API.md`. An exact-value scan checked 15 local credential values across 474 source paths and found zero matches. The local `.env`, JWT files, and logs are ignored.

Git records `mvnw` as `100644`. The Linux backend job's `./mvnw: Permission denied` and exit code `126` are recorded in the Phase 11 backlog. The earlier frontend and Compose jobs passed.

## Remaining scope

- Console replay and compensation recovery act on Order Service records. The other services own their outbox and inbox entries and DLQs.
- RabbitMQ delivery remains at least once. Workers use inbox event IDs and domain idempotency to prevent duplicate effects after redelivery.
- Circuit breaker and bulkhead samples describe the running process instances. Historical dashboards and cross-instance aggregation belong to later observability work.

The Phase 7 verification gates passed. Phase 8 is ready to begin after explicit approval.
