# OrderFlow Enterprise — System Architecture

## 1. Architectural Style & Core Principles

OrderFlow Enterprise is structured as an independently deployable microservices monorepo following strict bounded-context and database-per-service principles:

1. **Edge Entry & Aggregation (`gateway`)**: Built on reactive Spring Cloud Gateway (Netty/WebFlux) so edge routing, correlation ID propagation, CORS policy, and live downstream health aggregation never block on servlet threads.
2. **Database-Per-Service Isolation**: Each business service connects exclusively to its own PostgreSQL database using a dedicated least-privilege database user. Cross-service SQL joins or shared tables are prohibited.
3. **Shared Platform Contracts (`libs/common-contract`, `libs/common-web`)**: Prevents copy-pasted boilerplate for `ApiResponse<T>`, `ApiError`, correlation MDC logging, global exception mapping, security JSON error formatting, and OpenAPI configuration while cleanly separating reactive DTOs (`common-contract`) from Servlet MVC filters (`common-web`).
4. **Profile-Driven Infrastructure Isolation**:
   - `dev`: Full PostgreSQL, Redis, and RabbitMQ connectivity configured strictly via environment variables.
   - `standalone`: Infrastructure-optional Phase 1 runtime profile allowing service skeletons, Actuator, OpenAPI, and Gateway probes to run when Docker Desktop is stopped, without mocking business data.
   - `test`: Fast isolated H2 (PostgreSQL compatibility mode) tests plus `@Testcontainers(disabledWithoutDocker = true)` smoke coverage when Docker is operational.

## 2. System Topology

```mermaid
flowchart TB
    Client["Operations Console (Vite + React :5174)"] -->|HTTP /api/v1 & /services/*| Gateway["API Gateway (Spring Cloud Gateway :8080)"]

    subgraph Microservices["Spring Boot 3.4 Microservices (Java 21)"]
        Auth["Auth Service (:8081)"]
        Order["Order Service (:8082)"]
        Inventory["Inventory Service (:8083)"]
        Payment["Payment Service (:8084)"]
        Notification["Notification Service (:8085)"]
    end

    Gateway --> Auth
    Gateway --> Order
    Gateway --> Inventory
    Gateway --> Payment
    Gateway --> Notification

    subgraph DataLayer["Isolated Data Layer (Docker Network: orderflow-network)"]
        PG[("PostgreSQL 16 (:5434)")]
        Redis[("Redis 7 (:6380)")]
        RMQ["RabbitMQ 4 (:5673 / UI :15673)"]
    end

    Auth -->|orderflow_auth| PG
    Order -->|orderflow_orders| PG
    Inventory -->|orderflow_inventory| PG
    Payment -->|orderflow_payments| PG
    Notification -->|orderflow_notifications| PG

    Auth --> Redis
    Order --> Redis
    Inventory --> Redis

    Order -.->|Phase 4+ Events| RMQ
    Inventory -.->|Phase 4+ Events| RMQ
    Payment -.->|Phase 4+ Events| RMQ
    Notification -.->|Phase 4+ Events| RMQ
```

## 3. Phase 1 Live Health & Correlation Flow

```mermaid
sequenceDiagram
    participant UI as "Frontend (:5174)"
    participant GW as "API Gateway (:8080)"
    participant SVC as "Downstream Services (:8081-:8085)"

    UI->>GW: "GET /api/v1/platform/services-health"
    Note over GW: "CorrelationWebFilter assigns or forwards X-Correlation-Id"
    par Concurrent Non-Blocking Probes (2000ms timeout)
        GW->>SVC: "GET /actuator/health (X-Correlation-Id)"
        GW->>SVC: "GET /api/v1/system/info (X-Correlation-Id)"
    end
    SVC-->>GW: "Real status (UP/DOWN) or TCP Connection Refused"
    GW-->>UI: "ApiResponse<PlatformHealthSnapshot> (honest probe metrics)"
```

## 4. Service Responsibilities

| Service | Port | Database & User | Future Business Responsibilities |
| --- | --- | --- | --- |
| `gateway` | `8080` | None | Edge routing, JWT verification filter, rate limiting, live health aggregation |
| `auth-service` | `8081` | `orderflow_auth` / `orderflow_auth_user` | User accounts, RBAC roles, JWT issuance/refresh, Redis token revocation |
| `order-service` | `8082` | `orderflow_orders` / `orderflow_order_user` | Order state machine, Saga orchestrator, transactional outbox, idempotency |
| `inventory-service` | `8083` | `orderflow_inventory` / `orderflow_inventory_user` | Multi-warehouse stock, optimistic/pessimistic locks, reservation expiry |
| `payment-service` | `8084` | `orderflow_payments` / `orderflow_payment_user` | Simulated payment intents, deterministic failure modes, refund compensation |
| `notification-service` | `8085` | `orderflow_notifications` / `orderflow_notification_user` | Domain event consumer, delivery audit log, retry & dead-letter queue alerts |

## 5. Coexistence & Port Isolation Strategy

The workstation runs an independent project (`NexusRAG-Enterprise`) on ports `5173`, `8000`, `5432`/`55432`, and `11434`. OrderFlow Enterprise strictly avoids every port, volume name, and network name used by NexusRAG:

- **Frontend:** `5174` (NexusRAG uses `5173`)
- **Backend HTTP:** `8080`–`8085` (NexusRAG uses `8000`)
- **PostgreSQL:** `5434` (NexusRAG uses `5432` and `55432`)
- **Redis:** `6380`
- **RabbitMQ:** `5673` (AMQP), `15673` (Management UI)
- **Monitoring (Phase 6):** `9091` (Prometheus), `3001` (Grafana)
- **Docker Resources:** Network `orderflow-network`; volumes `orderflow_postgres_data`, `orderflow_redis_data`, `orderflow_rabbitmq_data`.
