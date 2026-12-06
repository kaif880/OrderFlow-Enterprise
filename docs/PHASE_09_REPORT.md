# Phase 9 verification report

Phase 9 adds an optional Prometheus and Grafana stack, bounded metrics on all six Java services, seven Grafana dashboards, and an Admin monitoring page in the Operations Console. The work resumed from `f08bba5`, with endpoint scrape access and HTTP histogram settings already saved locally. The monitoring profile, service instrumentation, dashboards, and verification were completed from that working tree.

## Regression and configuration

| Check | Result |
| --- | --- |
| Backend tests | 91 passed across the final per-module runs, zero failures and zero skips |
| Backend breakdown | Common Contract 11, Common Web 9, Gateway 14, Auth 13, Order 18, Inventory 12, Payment 9, Notification 5 |
| Testcontainers | Real PostgreSQL and RabbitMQ integration tests passed in the relevant modules |
| Frontend tests | 12 passed, zero failed or skipped |
| TypeScript and ESLint | Both passed |
| Production build | Passed. Monitoring page chunk 2.84 kB, 1.28 kB gzip. Entry JavaScript 233.20 kB, 76.55 kB gzip |
| Docker Compose and Prometheus | Compose profile validated. Pinned `promtool` accepted scrape configuration, web authentication configuration, and 11 alert rules |
| Alert rule tests | 11 controlled firing cases and 11 recovery cases passed |

The initial Inventory run exposed a timing race in a Phase 7 test that asserted an asynchronously published reply immediately after the inbox committed. The rerun retained the broker-confirmed publication assertion and waited for it with a 15-second bound. Auth and Order completed on the first reactor run. Gateway, Inventory, Payment and Notification completed on the second reactor run with the final instrumentation. Maven reported `BUILD SUCCESS` before the Windows wrapper emitted a shell lookup error at its exit handler. A separate Windows wrapper validation with `MAVEN_TERMINATE_CMD=on` exited 0. Vite initially hit the workspace sandbox's directory traversal restriction and built successfully with the required workspace access.

Live verification found that Auth's existing development DEBUG formatter logged unredacted login DTOs. Auth records carrying passwords, service credentials, and session tokens now have redacted log representations. The complete Auth suite passed again with the added redaction test. Two live DEBUG login records were redacted after restart, and the Phase 9 QA log was sanitized. Sampled logs contained no tested password, JWT, scrape key, payment token reference, or raw rejected RabbitMQ body.

## Live monitoring verification

The live run used five isolated `phase9dec06_*` PostgreSQL databases, RabbitMQ virtual host `phase9dec06`, and Redis database 13, confirmed empty before use. The original business databases, Docker volumes, and unrelated projects were preserved.

- Prometheus scraped the API Gateway, Auth, Order, Inventory, Payment, Notification, and RabbitMQ. All seven durable sampling sources were healthy. Grafana 13.2.0 provisioned the seven dashboard files and queried Prometheus v3.13.3 through its authenticated data source.
- The browser-facing monitoring API enforced Admin access. Six direct Actuator endpoints rejected anonymous, invalid-key, and Viewer requests. The scrape key could read metrics only. The existing Admin JWT continued to work. Prometheus returned 401 without authentication and had no published port. Grafana was bound to loopback.
- The controlled workload reserved stock, captured a simulated payment, confirmed the Saga, and rejected a second order for insufficient stock. Metrics recorded one completed and one failed Saga outcome, one inventory rejection, and an increase from 20 to 22 successful payment attempts. Thirty order summary requests produced a finite HTTP p95 from real histogram buckets.
- One correlation ID reached the HTTP response, Saga record, and RabbitMQ inventory-confirmation history. Proxied HTTP responses still carry two identical correlation header values. Metrics labels contained neither sampled credentials nor order, customer, user, or correlation identifiers.
- Grafana executed all 40 provisioned PromQL panel queries. The verification run had live finite samples in 36 panels. Panels without matching data retain their empty state.
- A deliberately malformed message in the QA virtual host increased the inbox dead-letter count and the real RabbitMQ DLQ depth to one. The queue alert fired. Acknowledging that one fixture message reduced the queue depth to zero and cleared the queue alert. The independent consumer-event alert follows its five-minute lookback.
- Stopping only the QA Notification instance produced 30 HTTP 503 fallbacks during the controlled load. Both the open-breaker and unavailable-target alerts fired. After restart, the Notification API returned 200, Prometheus reported its target up and the breaker closed, and both firing alerts cleared.
- Repeated browser timeouts in Grafana's SQLite metadata path prompted moving Grafana metadata to a dedicated PostgreSQL container. The Grafana role has neither superuser, role-creation, nor database-creation privileges. The database has no published port. Before shutdown the final profile used 111 MiB for Prometheus, 114.5 MiB for Grafana, and 49.51 MiB for its metadata database, with limits of 220, 320, and 180 MiB respectively.

## Browser evidence

Microsoft Edge 158.0.4370.61 rendered the Admin Monitoring page, its Grafana link, and the results of a manual live health refresh. It authenticated to Grafana and rendered two dashboards at 1440 × 980 with zero browser runtime exceptions in the successful captures. The Grafana screenshots use stored Prometheus data from the controlled workload. The RabbitMQ screenshot records the one-message DLQ spike and its subsequent recovery.

- [OrderFlow Monitoring](screenshots/phase09-monitoring-console.png)
- [Grafana platform overview](screenshots/phase09-grafana-overview.png)
- [Grafana RabbitMQ messaging](screenshots/phase09-grafana-messaging.png)

The temporary Java processes and the monitoring containers were stopped after verification, leaving the monitoring volumes intact. The original PostgreSQL, RabbitMQ, and Redis containers remained healthy. The final host sample recorded 8.70 GiB free on C:, 11.85 GiB free on D:, and 728 MiB of available RAM.

## Remaining audit items

- The Linux Maven Wrapper permission failure remains recorded as exit 126. Windows Surefire emitted the bounded fork shutdown message after otherwise completed suites, including Inventory.
- The redacted history scan reproduced two Gitleaks findings in the documented idempotency-key examples in `docs/ORDER_API.md` and `docs/PAYMENT_API.md`. Historical finding verification remains an audit item. The staged Phase 9 scan found zero leaks. The repository secret hygiene check found zero tracked `.env` files and zero pattern matches.
- Earlier ignored Auth logs contain 11 matching bootstrap credential records across the Phase 7 and Phase 8 runs. The preserved local logs are a separate credential-handling audit item.
- Thresholds are development defaults. External alert delivery, deployment TLS and identity integration, and long-term retention require environment-specific configuration.
- The console reports Grafana reachability and Java service health. Prometheus target and alert status are available in Grafana.
