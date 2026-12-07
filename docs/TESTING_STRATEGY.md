# Testing strategy

The Maven reactor runs unit, HTTP, PostgreSQL, and RabbitMQ checks in a single verification path. Testcontainers tests are mandatory. A missing Docker engine, unavailable image, or failed container startup fails the suite. Run tests serially on development laptops with constrained memory.

```powershell
$env:JAVA_HOME = 'C:/OpenJDK-21'
$env:MAVEN_TERMINATE_CMD = 'on'
.\mvnw.cmd -B -ntp verify
Set-Location frontend
npm run test:coverage
npm exec -- tsc -b --noEmit
npm run lint
npm run build
```

## Regression matrix

| Boundary | Primary checks |
| --- | --- |
| Login and authorization | Auth HTTP login, refresh rotation and replay, CSRF, password changes, revocation, scoped service tokens, and gateway role matrices |
| HTTP and event contracts | Canonical response envelopes, validation errors without rejected values, schema-v1 serialization, sensitive event fields, retry and dead-letter handling |
| PostgreSQL | Existing v2 order migrated through the latest schema, allocation and stock invariants, concurrent state changes, payment and refund uniqueness |
| RabbitMQ workflows | Transactional outbox publication, inbox de-duplication, Saga reservation and completion, failure recovery, and compensation |
| Frontend | Role-aware action availability, refund and settlement state, forms and filters, CSV escaping, search, and preferences |
| Observability | Metrics scrape isolation, Admin Monitoring route, actual Grafana queries, and alert rules |

## Lifecycle and evidence

Spring container-backed tests register Testcontainers before Spring’s JUnit extension and mark the context dirty after the class. The Spring context closes before JUnit stops the database and broker, giving listeners, schedulers, connection pools, and metrics samplers a live dependency while they stop. The suite keeps the default Surefire exit window. Check newly dated Surefire dumps and the final process exit if shutdown regresses.

JaCoCo writes module reports to `target/site/jacoco`. The frontend uses Node’s V8 test coverage over modules loaded by its test runner. Live browser coverage is separate and is excluded from that percentage. See the [coverage report](TEST_COVERAGE_REPORT.md) for measured gaps and the [Phase 10 report](PHASE_10_REPORT.md) for run evidence.

Do live state-changing verification against isolated fixture databases, a dedicated RabbitMQ virtual host, and an unused Redis database. Preserve the existing PostgreSQL, Redis, and RabbitMQ volumes. Keep generated credentials and logs in Git-ignored local paths.
