# OrderFlow Enterprise — Distributed Order & Inventory Management System

OrderFlow Enterprise is a production-oriented distributed microservices platform built with **Java 21**, **Spring Boot 3.4**, **Spring Cloud Gateway**, **PostgreSQL**, **Redis**, **RabbitMQ**, and a **React + TypeScript + Tailwind CSS** operational console.

> **Current stage:** Phase 8 — Enterprise Operations Dashboard. The console presents live orders, inventory, payment, Saga, incident, and service data according to the operator’s role. It includes responsive navigation, light and dark themes, authorized search, notifications, configurable ledgers, and audited recovery.

## Architecture Overview

```mermaid
flowchart LR
    UI["Operations Console (React + TS :5174)"] --> GW["API Gateway (Spring Cloud Gateway :8080)"]
    GW --> AUTH["Auth Service (:8081)"]
    GW --> ORDER["Order Service (:8082)"]
    GW --> INV["Inventory Service (:8083)"]
    GW --> PAY["Payment Service (:8084)"]
    GW --> NOTIF["Notification Service (:8085)"]

    AUTH --> DB_AUTH[("PostgreSQL orderflow_auth :5434")]
    ORDER --> DB_ORDER[("PostgreSQL orderflow_orders :5434")]
    INV --> DB_INV[("PostgreSQL orderflow_inventory :5434")]
    PAY --> DB_PAY[("PostgreSQL orderflow_payments :5434")]
    NOTIF --> DB_NOTIF[("PostgreSQL orderflow_notifications :5434")]

    GW --> REDIS[("Redis :6380")]
    AUTH --> REDIS
    ORDER --> REDIS
    INV --> REDIS
    PAY --> REDIS
    NOTIF --> REDIS

    ORDER -.-> RMQ["RabbitMQ (:5673 / UI :15673)"]
    INV -.-> RMQ
    PAY -.-> RMQ
    NOTIF -.-> RMQ
```

## Service & Port Matrix (Isolated from NexusRAG)

| Component | Technology | Host Port | Data Ownership |
| --- | --- | --- | --- |
| Operations Console | React 18, TypeScript, Vite, Tailwind | `5174` | Stateless UI |
| API Gateway | Spring Cloud Gateway (WebFlux) | `8080` | Stateless Edge |
| Auth Service | Spring Boot MVC, Security, JPA, Redis | `8081` | `orderflow_auth` |
| Order Service | Spring Boot MVC, JPA, Redis, RabbitMQ | `8082` | `orderflow_orders` |
| Inventory Service | Spring Boot MVC, JPA, Redis, RabbitMQ | `8083` | `orderflow_inventory` |
| Payment Service | Spring Boot MVC, JPA, RabbitMQ | `8084` | `orderflow_payments` |
| Notification Service | Spring Boot MVC, JPA, RabbitMQ | `8085` | `orderflow_notifications` |
| PostgreSQL 16 | `postgres:16.8-alpine` | `5434` | 5 isolated DBs & roles |
| Redis 7 | `redis:7.4.2-alpine` | `6380` | Cache & distributed locks |
| RabbitMQ 3.13 | `rabbitmq:3.13.7-management-alpine` | `5673` / `15673` | Durable async Saga & domain events |

## Repository Structure

```text
orderflow-enterprise/
├── .github/workflows/ci.yml
├── docs/
│   ├── API_CONVENTIONS.md
│   ├── ARCHITECTURE.md
│   ├── AUTHENTICATION_FLOW.md
│   ├── EVENT_ARCHITECTURE.md
│   ├── EVENT_CONTRACTS.md
│   ├── FAILURE_RECOVERY.md
│   ├── INVENTORY_API.md
│   ├── INVENTORY_ARCHITECTURE.md
│   ├── LOCAL_SETUP.md
│   ├── ORDER_API.md
│   ├── ORDER_ARCHITECTURE.md
│   ├── ORDER_STATE_MACHINE.md
│   ├── OUTBOX_INBOX_PATTERN.md
│   ├── PAYMENT_API.md
│   ├── PAYMENT_ARCHITECTURE.md
│   ├── PAYMENT_STATE_MACHINE.md
│   ├── PHASE_01_REPORT.md
│   ├── PHASE_02_REPORT.md
│   ├── PHASE_03_REPORT.md
│   ├── PHASE_04_REPORT.md
│   ├── PHASE_05_REPORT.md
│   ├── PHASE_06_REPORT.md
│   ├── RBAC_MATRIX.md
│   ├── ROADMAP.md
│   ├── SAGA_ORCHESTRATION.md
│   ├── SECURITY_ARCHITECTURE.md
│   └── STOCK_RESERVATION_FLOW.md
├── frontend/
├── gateway/
├── infrastructure/
│   ├── postgres/init-databases.sh
│   └── README.md
├── libs/
│   ├── common-contract/
│   └── common-web/
├── monitoring/
│   ├── prometheus/prometheus.yml
│   └── README.md
├── scripts/
│   ├── check-secrets.ps1
│   ├── init-env.ps1
│   ├── start-infra.ps1
│   └── verify-health.ps1
├── services/
│   ├── auth-service/
│   ├── inventory-service/
│   ├── notification-service/
│   ├── order-service/
│   └── payment-service/
├── .env.example
├── .gitignore
├── docker-compose.yml
└── pom.xml
```

## Quick Start (Windows PowerShell)

See [LOCAL_SETUP.md](docs/LOCAL_SETUP.md) for complete setup instructions, Maven Wrapper usage, Docker prerequisites, and coexistence details alongside NexusRAG.

```powershell
# 1. Generate local gitignored .env credentials, RS256 keypair (.local/keys/), and bootstrap admin env
pwsh ./scripts/init-env.ps1

# 2. Validate & run all backend tests (including Testcontainers PostgreSQL integration tests)
$env:JAVA_HOME = "C:\OpenJDK-21"
.\mvnw.cmd -B test

# 3. Install, test, lint & build frontend
Set-Location frontend
npm install
npm test
npx tsc -b --noEmit
npm run lint
npm run build
```

## Optional monitoring

Phase 9 provisions Prometheus and seven Grafana dashboards with the optional `monitoring` Compose profile. Grafana uses loopback port **3001** and Prometheus remains private. The Admin **Monitoring** workspace links to Grafana and shows live service health. Follow the [observability setup](docs/OBSERVABILITY_ARCHITECTURE.md) to generate local credentials and enable scraping.

## Container deployment

The release Compose stack builds all six Java services and serves the React console behind the loopback Nginx proxy on port **8074**. It uses separate named volumes and supports optional private monitoring. See the [deployment guide](docs/DEPLOYMENT_GUIDE.md) for environment validation and external HTTPS configuration.

## Documentation Index

- [Architecture Specification](docs/ARCHITECTURE.md)
- [Payment Architecture (Phase 5)](docs/PAYMENT_ARCHITECTURE.md)
- [Payment State Machine & Recovery (Phase 5)](docs/PAYMENT_STATE_MACHINE.md)
- [Payment & Refund REST API Reference (Phase 5)](docs/PAYMENT_API.md)
- [Order Processing Architecture (Phase 4)](docs/ORDER_ARCHITECTURE.md)
- [Order State Machine & Orchestration Flows](docs/ORDER_STATE_MACHINE.md)
- [Order & Customer REST API Reference](docs/ORDER_API.md)
- [Inventory Architecture (Phase 3)](docs/INVENTORY_ARCHITECTURE.md)
- [Concurrent Stock Reservation Flow](docs/STOCK_RESERVATION_FLOW.md)
- [Inventory REST API Reference](docs/INVENTORY_API.md)
- [Security Architecture (Phase 2)](docs/SECURITY_ARCHITECTURE.md)
- [RBAC Permission Matrix](docs/RBAC_MATRIX.md)
- [Authentication & Session Flows](docs/AUTHENTICATION_FLOW.md)
- [Delivery Roadmap](docs/ROADMAP.md)
- [Failure Recovery and Audited Replay](docs/FAILURE_RECOVERY.md)
- [Local Setup Guide](docs/LOCAL_SETUP.md)
- [API & Error Conventions](docs/API_CONVENTIONS.md)
- [Phase 1 Verification Report](docs/PHASE_01_REPORT.md)
- [Phase 2 Verification Report](docs/PHASE_02_REPORT.md)
- [Phase 3 Verification Report](docs/PHASE_03_REPORT.md)
- [Phase 4 Verification Report](docs/PHASE_04_REPORT.md)
- [Phase 5 Verification Report](docs/PHASE_05_REPORT.md)
- [Phase 6 Verification Report](docs/PHASE_06_REPORT.md)
- [Phase 7 Verification Report](docs/PHASE_07_REPORT.md)
- [Design System](docs/DESIGN_SYSTEM.md)
- [Frontend Architecture](docs/FRONTEND_ARCHITECTURE.md)
- [Phase 8 Verification Report](docs/PHASE_08_REPORT.md)
- [Observability Architecture and Setup](docs/OBSERVABILITY_ARCHITECTURE.md)
- [Metrics Catalog](docs/METRICS_CATALOG.md)
- [Alerting Runbook](docs/ALERTING_RUNBOOK.md)
- [Phase 9 Verification Report](docs/PHASE_09_REPORT.md)
- [Testing Strategy](docs/TESTING_STRATEGY.md)
- [Test Coverage Report](docs/TEST_COVERAGE_REPORT.md)
- [Security Verification](docs/SECURITY_VERIFICATION.md)
- [Phase 10 Verification Report](docs/PHASE_10_REPORT.md)
- [Deployment Guide](docs/DEPLOYMENT_GUIDE.md)
- [CI/CD Architecture](docs/CI_CD_ARCHITECTURE.md)
- [PostgreSQL Backup and Restore](docs/BACKUP_RESTORE.md)
- [Operations Runbook](docs/OPERATIONS_RUNBOOK.md)
- [Phase 11 Verification Report](docs/PHASE_11_REPORT.md)
