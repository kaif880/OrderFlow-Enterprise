# OrderFlow Enterprise

OrderFlow coordinates fulfillment across warehouses, inventory, orders, and payments. It gives operations teams a single console to see available stock, identify orders ready for fulfillment, and resolve failures. The platform persists each workflow step so a broker interruption or repeated request can be recovered without double-reserving stock or applying a payment twice.

**Stack** · Java 21, Spring Boot 3.5.16, Spring Cloud Gateway 4.3.5, Spring Security, PostgreSQL 16, Redis 7.4, RabbitMQ, React 18, TypeScript, Vite, Tailwind CSS, Nginx, Docker Compose, Prometheus, and Grafana.

## Operations console

The screenshots show the app running against isolated fixture data. The desktop capture comes from the Phase 8 run. The tablet and mobile captures come from the final audit.

![Desktop operations overview with order, inventory, and service health panels](docs/screenshots/phase08-overview-desktop.png)

| Tablet payment ledger | Mobile dark overview |
| --- | --- |
| ![Payment ledger on a tablet viewport](docs/screenshots/phase12-payments-tablet.png) | ![Operations overview in dark mode on a mobile viewport](docs/screenshots/phase12-overview-mobile.png) |

[Design system](docs/DESIGN_SYSTEM.md) · [Frontend architecture](docs/FRONTEND_ARCHITECTURE.md) · [Grafana overview](docs/screenshots/phase09-grafana-overview.png)

## Architecture

```mermaid
flowchart LR
    UI["React console"] --> EDGE["Nginx reverse proxy"]
    EDGE --> GW["Spring Cloud Gateway"]
    GW --> AUTH["Auth"]
    GW --> ORD["Order"]
    GW --> INV["Inventory"]
    GW --> PAY["Payment"]
    GW --> NOTIF["Notification"]
    AUTH --> AUTHDB[("Auth DB")]
    ORD --> ORDDB[("Order DB")]
    INV --> INVDB[("Inventory DB")]
    PAY --> PAYDB[("Payment DB")]
    NOTIF --> NOTIFDB[("Notification DB")]
    AUTH --> REDIS[("Redis sessions and revocation")]
    GW --> REDIS
    ORD <--> MQ["RabbitMQ"]
    INV <--> MQ
    PAY <--> MQ
    MQ --> NOTIF
    PROM["Prometheus, optional"] -.->|Actuator and broker metrics| GW
    PROM -.-> MQ
    GRAF["Grafana, optional"] --> PROM
```

| Application | Responsibility | Data ownership |
| --- | --- | --- |
| API Gateway | Routing, JWT and role checks, correlation IDs, circuit-breaker fallbacks | Stateless |
| Auth | User and role administration, signing, session rotation, service credentials, audit | Auth database |
| Order | Customers, order ledger, authoritative Saga state, incident recovery | Order database |
| Inventory | Catalog, warehouses, stock, reservation expiry, stock movements | Inventory database |
| Payment | Simulated authorization and capture, idempotent refunds, transaction ledger | Payment database |
| Notification | Event-driven fulfillment notifications and delivery history | Notification database |

One PostgreSQL instance hosts five databases with distinct service roles. Flyway manages each schema. Inventory takes pessimistic locks on stock rows and applies quantity changes transactionally. Order and Payment use idempotency keys, uniqueness constraints, persisted intents, and explicit state transitions for duplicate requests and recovery.

## Order lifecycle

```mermaid
sequenceDiagram
    actor Operator
    participant Order as Order and Saga
    participant Inventory
    participant Payment
    participant Notify as Notification
    Operator->>Order: Create order with idempotency key
    Order-->>Inventory: Reserve stock via outbox and RabbitMQ
    Inventory-->>Order: Reserved or rejected
    alt Stock reserved
        Operator->>Payment: Capture simulated payment
        Payment-->>Order: Payment captured
        Order-->>Inventory: Confirm reservation
        alt Inventory confirmed
            Inventory-->>Order: Confirmation complete
            Order-->>Notify: Order confirmed
        else Confirmation cannot complete
            Inventory-->>Order: Confirmation failed
            Order-->>Payment: Request compensating refund
            Payment-->>Order: Refund outcome
        end
    else Stock rejected
        Order->>Order: Record inventory failure
    end
```

Outbox writes commit with business state. Publishers use broker confirms, and inbox records deduplicate deliveries alongside consumer processing. State guards handle late events. Exhausted retries go to dead-letter queues. Operators can inspect incidents, replay eligible work, and verify the audit history.

[Order state machine](docs/ORDER_STATE_MACHINE.md) · [Saga orchestration](docs/SAGA_ORCHESTRATION.md) · [Outbox and inbox](docs/OUTBOX_INBOX_PATTERN.md) · [Failure recovery](docs/FAILURE_RECOVERY.md)

## Security and observability

- Auth issues short-lived RS256 JWTs. Refresh sessions rotate through HttpOnly cookies with CSRF verification, and Redis enforces revocation. Gateway and services check permissions independently. Order and Payment receive scoped service tokens for internal requests.
- The console supports Admin, Operations Manager, Inventory Manager, Finance Manager, and Viewer. The API remains authoritative for every read, mutation, export, and recovery action.
- Metrics use a dedicated scrape credential and private networking. The release proxy keeps Actuator, internal APIs, and broker management off public routes. Seven Grafana dashboards cover service health, resources, messaging, Sagas, payment, and recovery. Alert thresholds are development defaults.

[Role matrix](docs/RBAC_MATRIX.md) · [Security architecture](docs/SECURITY_ARCHITECTURE.md) · [Metrics catalog](docs/METRICS_CATALOG.md) · [Alerting runbook](docs/ALERTING_RUNBOOK.md)

## Verified results

| Evidence | Result |
| --- | --- |
| Linux backend regression | 94 passed, including real PostgreSQL and RabbitMQ Testcontainers, with zero skips |
| Frontend regression | 13 passed. TypeScript, ESLint, and production build passed |
| Java coverage | 69.36% lines and 42.41% branches across the measured modules |
| Monitoring | Seven live scrape targets, seven provisioned dashboards, 22 alert firing and recovery cases |
| Recovery drill | Five PostgreSQL databases restored to an isolated project and checked against the source |
| Historical local benchmark | 295 timed requests succeeded. Order listing at 15 concurrent clients reached 106.13 requests/s with 290.14 ms p95 |
| Historical stock contention | Ten of 20 competing orders reserved stock and ten reached inventory failure. Available stock ended at zero with no oversell |

The benchmark used local fixtures in Phase 7. The verification report identifies reused evidence, test scope, and figures from the final audit.

[Benchmark workload and results](docs/PHASE_07_REPORT.md#live-performance-benchmark) · [Phase 11 evidence](docs/PHASE_11_REPORT.md) · [Final audit](docs/PHASE_12_REPORT.md)

## Run locally

Install Docker with Compose 2.24.4 or later and PowerShell 7. Allow at least 3 GiB of Docker memory for the stack with monitoring. Run from the repository root.

```powershell
pwsh -NoProfile -File scripts/init-env.ps1 -AppendMissing
$env:ORDERFLOW_DEPLOY_COOKIE_SECURE = 'false'
pwsh -NoProfile -File scripts/validate-deployment.ps1
docker compose -f docker-compose.yml -f docker-compose.deploy.yml up -d --build --wait --wait-timeout 240
```

Open the console at **http://127.0.0.1:8074** and use the bootstrap account from the generated local environment. The insecure-cookie setting above applies to HTTP loopback only. For external use, follow the deployment guide for HTTPS and secure cookies.

Run the backend tests with Java 21 and an available Docker engine using `./mvnw -B -ntp verify` on Linux or `.\mvnw.cmd -B -ntp verify` on Windows. For the frontend, use Node 22 and run `npm ci`, `npm run test:coverage`, `npm exec -- tsc -b --noEmit`, `npm run lint`, and `npm run build` in `frontend/`.

[Host development](docs/LOCAL_SETUP.md) · [Deployment and optional monitoring](docs/DEPLOYMENT_GUIDE.md) · [Backup and restore](docs/BACKUP_RESTORE.md)

## Delivery and limits

GitHub Actions checks the Linux wrapper, runs Java and frontend tests, produces JaCoCo and sanitized JUnit reports, checks secrets and runtime dependencies, then builds seven images and prepares a checksummed archive. The deployment was verified locally. [Hosted workflow runs](https://github.com/kaif880/OrderFlow-Enterprise/actions)

Payments and notification delivery use simulated providers. The deployment runs on one Docker host with local volumes. External HTTPS, alert delivery, retention, and capacity planning need environment-specific setup. CSV export covers the current authorized page, and global record search covers order references. A supported Spring upgrade, external provider integration, and high-availability deployment are future work.

[CI/CD architecture](docs/CI_CD_ARCHITECTURE.md) · [Operations runbook](docs/OPERATIONS_RUNBOOK.md) · [Release checklist](docs/RELEASE_CHECKLIST.md) · [Phase reports](docs/ROADMAP.md)

Copyright is reserved. See [LICENSE](LICENSE).
