# OrderFlow Enterprise — Delivery Roadmap

## Phase 1: Project Foundation (Implemented)

- Maven multi-module structure (`common-contract`, `common-web`, `gateway`, and 5 microservices) on Java 21 & Spring Boot `3.4.5`
- Environment-driven YAML configuration (`dev`, `standalone`, `test` profiles)
- Canonical `ApiResponse<T>` envelope, `GlobalExceptionHandler`, `X-Correlation-Id` MDC propagation, structured logging (`logstash-logback-encoder`), Actuator + Prometheus endpoints, and OpenAPI (`springdoc`)
- Isolated Docker Compose stack (PostgreSQL 16, Redis 7, RabbitMQ 4 Management) with 5 isolated service databases
- React + TypeScript + Tailwind CSS operations console with live Gateway health probing and zero synthetic business metrics
- GitHub Actions CI pipeline (`backend`, `frontend`, `compose-validate`)

## Phase 2: Identity, Security & Flyway Schema Foundations (Planned)

- Flyway baseline migrations across all 5 service databases
- `auth-service`: Users, roles (`ADMIN`, `OPERATOR`, `WAREHOUSE_MANAGER`, `AUDITOR`), BCrypt password hashing, RS256/HS256 JWT issuance, refresh rotation, Redis token revocation
- API Gateway JWT verification and downstream identity header propagation
- Frontend authentication flow and live `Users & Roles` + security `Audit Logs`

## Phase 3: Multi-Warehouse Inventory & Order Core (Planned)

- `inventory-service`: Warehouses, SKUs, stock balances, pessimistic/optimistic locking, Redis distributed lock guards, idempotent stock reservations
- `order-service`: Order aggregates, line items, idempotency keys, initial order submission APIs
- Live `Orders`, `Inventory`, and `Warehouses` dashboard views

## Phase 4: Simulated Payments, RabbitMQ & Saga Orchestration (Planned)

- `payment-service`: Simulated payment authorization/capture/refund with idempotency keys and configurable failure injection for chaos testing
- Transactional Outbox pattern (`outbox_events` table + reliable relay) in Order, Inventory, and Payment services
- Saga orchestration (`OrderCreated -> ReserveStock -> ProcessPayment -> ConfirmOrder`) and compensating rollbacks (`RefundPayment`, `ReleaseStock`)
- Live `Payments`, `Transactions`, and `Event Monitor` dashboard views

## Phase 5: Resilience, Retries, DLQs & Incident Management (Planned)

- Exponential backoff retries, RabbitMQ dead-letter exchanges/queues (`*.dlq`), and poison-message isolation
- `notification-service`: Persistent operational alerts and DLQ incident escalation
- Concurrency and failure-injection Testcontainers integration test suite

## Phase 6: Observability, Hardening & Production Packaging (Planned)

- Prometheus and Grafana observability moved to Phase 9. Grafana uses loopback port 3001 and Prometheus has no published host port.
- Multi-stage service Dockerfiles and end-to-end Docker Compose runtime verification
- Comprehensive load testing and final interview readiness audit

## Delivery Status After the Phase 6 Checkpoint

The [Phase 1](PHASE_01_REPORT.md), [Phase 2](PHASE_02_REPORT.md), [Phase 3](PHASE_03_REPORT.md),
[Phase 4](PHASE_04_REPORT.md), [Phase 5](PHASE_05_REPORT.md), and [Phase 6](PHASE_06_REPORT.md) reports
record the delivered scope. Checkpoint `a902401` completed Phase 6 with RabbitMQ and distributed Saga orchestration.

- **Phase 7 — Advanced Concurrency and Reliability.** See the [Phase 7 verification report](PHASE_07_REPORT.md).
- **Phase 8 — Premium Enterprise Dashboard.** See the [Phase 8 verification report](PHASE_08_REPORT.md).
- **Phase 9 — Prometheus and Grafana Observability.** See the [Phase 9 verification report](PHASE_09_REPORT.md).
- **Phase 10 — Advanced Automated Testing.** See the [Phase 10 verification report](PHASE_10_REPORT.md).
- **Phase 11 — DevOps and CI/CD.** GitHub Actions' Linux backend job reports `./mvnw: Permission denied` (exit 126). The Git index records `mvnw` as `100644`. Verify the executable mode, Linux line endings and wrapper invocation with `./mvnw -B verify` during Phase 11. The frontend and Compose validation jobs previously passed.
- **Phase 12 — Final Enterprise Audit.** Pending.
