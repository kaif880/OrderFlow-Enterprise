# Phase 10 verification report

Work resumed from local Phase 9 checkpoint `cd108bd`. Environment preparation preserved the OrderFlow business databases and infrastructure volumes.

## Backend gate

`mvnw.cmd -B -ntp verify` completed successfully in **10 minutes 44 seconds**. **94 tests passed**, with zero failures, errors, or skips. The module totals were Common Contract 12, Common Web 9, Gateway 15, Auth 14, Order 18, Inventory 12, Payment 9, and Notification 5.

The PostgreSQL and RabbitMQ suites exercised inventory and payment concurrency, outbox outage recovery, inbox ACK loss and retry exhaustion, Saga compensation, duplicate and out-of-order delivery, and audited replay. A pre-payment v2 order survived the real PostgreSQL migration to the current schema with safe payment defaults. The original PostgreSQL role grants allowed five intended database connections and denied all 20 cross-service connection combinations.

The Inventory fork exited normally with no new Surefire dump or forced-shutdown warning. The prior dump showed Spring shutting down while a scheduled database job waited on a connection after the dependency teardown had begun. The test extension order now closes the Spring context before stopping Testcontainers. The verification retained the standard Surefire shutdown timeout.

## Frontend gate

All **13 frontend tests passed**, with zero failures or skips. TypeScript, ESLint, and the Vite production build passed. The build completed in 14.71 seconds and reported 233.20 kB of entry JavaScript, 76.55 kB gzip.

## Live workflows

**Seven live HTTP and monitoring checks passed** against dedicated Phase 10 databases, RabbitMQ virtual host, and Redis database. Six Java services and RabbitMQ scraped successfully. A stock receipt added four units. The two-line order reserved both products, and replaying the create request returned the same order. Capture completed the Saga, refund replay applied exactly 1.00 in the captured currency, and a separate reserved order cancelled successfully. Notification delivery was observed on the actual fulfillment record.

A deliberately malformed message went to the fixture DLQ, opened an incident, and triggered the Prometheus queue alert. Acknowledging just that fixture message cleared the queue condition. The authorized operator acknowledged and resolved the incident, and its resolution appeared in the audit history. A sample of the resulting application logs contained none of the tested credentials, JWT, or malformed RabbitMQ body.

The `promtool` suite passed all 11 alert firing cases and all 11 recovery cases.

**31 Edge checks passed** across the Admin, Operations Manager, Finance Manager, Inventory Manager, and Viewer sessions. The first run passed 26 checks before the inventory form re-rendered while the harness was selecting a warehouse. The resumed run waited for the field to render and passed the remaining five checks, including persisted stock receipt and Viewer navigation boundaries. The final two browser sessions reported zero JavaScript exceptions.

## Credential remediation

The bootstrap password was changed and verified in four OrderFlow Auth databases. Two exposed service-client secrets were replaced, and the old values were denied. Eight identified test identities accounted for eleven scoped password resets across QA database copies. The cleanup sanitized 32 records in eight existing logs. The repository history scan independently reproduced only the two documented idempotency examples. See the [security verification](SECURITY_VERIFICATION.md) for the session invalidation and dependency review.

## Grafana no-data analysis

The retained Phase 9 Prometheus data reproduced 40 valid queries, with 36 finite results. The historical window contained 22 business HTTP sample series and zero matching business 5xx series. The empty **HTTP 5xx ratio** and **5xx responses per second** panels correctly represented that observation window.

The **Mean elapsed time by outcome** and **Failed or manual outcome ratio** panels showed a measurement gap. Two outcomes were recorded, but the timer series appeared only after their first observations, leaving a zero observed rate in the panel window. The Order Service now registers its four Saga outcome timers at zero on startup. The PostgreSQL and RabbitMQ test checks the initial zero and verifies that the first committed completion is counted once when duplicate and late events arrive. The Order Service and its shared modules passed all 39 tests in the final targeted run. A live scrape of the rebuilt Order Service exposed all four zero baselines, and an anonymous request returned HTTP 401.

## Environment and remaining limitations

At the end of live verification, PostgreSQL, RabbitMQ, and Redis reported healthy. C: had 15.93 GiB free, D: had 12.09 GiB free, and Windows reported 1,047 MiB of available RAM. The runs used existing Docker volumes and separate Phase 10 fixture data.

JaCoCo measured **69.41% line coverage** and **42.41% branch coverage** across the Java modules. Frontend coverage applies to the production logic loaded by Node. Gap areas include shared messaging and resilience code, alternate notification paths, and recovery state-machine branches. The targeted dependency scan retained three advisory matches for features absent from the inspected configuration.

See the [testing strategy](TESTING_STRATEGY.md), [coverage report](TEST_COVERAGE_REPORT.md), and [security verification](SECURITY_VERIFICATION.md).

The Linux Maven Wrapper execute-bit issue, exit 126, remains a Phase 11 item.
