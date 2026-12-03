# OrderFlow Enterprise — Order Processing & Orchestration Architecture (Phase 4)

## 1. Architectural Responsibilities & Boundaries

`services/order-service` owns customer profiles, order headers, immutable price/SKU snapshots, explicit order lifecycle state transitions, idempotency enforcement, status timelines, and persistent inventory orchestration intents in its dedicated PostgreSQL database (`orderflow_orders`).

Key Phase 4 architectural invariants:
- **Database-Per-Service Isolation:** `order-service` connects solely to `orderflow_orders` using dedicated credentials (`orderflow_order_user`). Cross-database access to `orderflow_inventory` or `orderflow_auth` is denied at PostgreSQL level (`FATAL: permission denied`).
- **Server-Side Authority:** Product SKUs, product names, unit prices, currencies, and warehouse active status are loaded server-side from `inventory-service` on every `createOrder` call. Client-supplied pricing is never accepted.
- **BigDecimal Financial Precision:** Monetary fields (`unit_price_snapshot`, `line_total_amount`, `subtotal_amount`, `tax_amount`, `shipping_amount`, `total_amount`) use `NUMERIC(19, 4)` in PostgreSQL and `BigDecimal` (`scale=4, RoundingMode.HALF_UP`) in Java, guarded by SQL `CHECK (total_amount = subtotal_amount + tax_amount + shipping_amount)`.
- **No Long Transactions Across Remote Calls:** `OrderStateStore` encapsulates short, local `@Transactional` boundaries. HTTP calls to `inventory-service` and `auth-service` run in `OrderOrchestrationService` strictly outside database locks/transactions.
- **Phase Boundary:** Orders terminate at `AWAITING_PAYMENT` (when inventory is held), `INVENTORY_FAILED` (compensated), `CANCELLED`, or `EXPIRED`. Payment capture and RabbitMQ Saga workflows are deferred to Phase 5.

---

## 2. Database Schema (`V2__create_order_schema.sql`)

Preserving `V1__phase1_baseline_check.sql` intact, `V2__create_order_schema.sql` establishes six normalized tables:

```mermaid
erDiagram
    customers ||--o{ orders : "places"
    orders ||--|{ order_items : "contains"
    orders ||--o{ order_status_history : "audits"
    orders ||--o{ order_idempotency_keys : "deduplicates"
    orders ||--o{ order_operation_intents : "orchestrates"
    order_items ||--o{ order_operation_intents : "tracks_item"

    customers {
        uuid id PK
        varchar customer_code UK
        varchar full_name
        varchar email UK
        varchar company_name
        boolean active
        bigint version
    }

    orders {
        uuid id PK
        varchar order_number UK
        uuid customer_id FK
        uuid warehouse_id
        varchar warehouse_code
        varchar status
        varchar currency
        numeric subtotal_amount
        numeric tax_amount
        numeric shipping_amount
        numeric total_amount
        timestamptz reservation_expires_at
        bigint version
    }

    order_items {
        uuid id PK
        uuid order_id FK
        integer line_number
        uuid product_id
        uuid warehouse_id
        varchar sku_snapshot
        varchar product_name_snapshot
        numeric unit_price_snapshot
        integer quantity
        numeric line_total_amount
        varchar reservation_idempotency_key UK
        uuid reservation_id
        varchar reservation_status
    }

    order_status_history {
        uuid id PK
        uuid order_id FK
        varchar from_status
        varchar to_status
        varchar reason
        varchar actor_user_id
        varchar actor_email
        timestamptz occurred_at
    }

    order_idempotency_keys {
        uuid id PK
        varchar idempotency_key UK
        varchar request_hash
        uuid order_id FK
    }

    order_operation_intents {
        uuid id PK
        uuid order_id FK
        uuid order_item_id FK
        varchar operation_type
        varchar status
        varchar idempotency_key UK
        uuid target_reservation_id
        integer attempt_count
        integer max_attempts
        timestamptz next_retry_at
    }
```

### Constraint & Query Highlights
- `customers`: Case-insensitive unique indexes `idx_customers_code_lower` and `idx_customers_email_lower`.
- `order_items`: Unique `(order_id, line_number)`, unique `(order_id, product_id, warehouse_id)` preventing split-line ambiguity, unique `reservation_idempotency_key`, positive line/quantity checks, and `reservation_status` constrained to `PENDING`, `RESERVED`, `RELEASE_PENDING`, `RELEASED`, `FAILED`, `EXPIRED`.
- `orders`: `status` checked against the 8 Phase 4 enum values plus non-negative money checks and the exact sum invariant.
- **PostgreSQL-Safe Queries:** `OrderRepository` and `CustomerRepository` use typed JPA Criteria `Specification` predicates (`OrderSpecificationPredicates`) rather than untyped nullable `:param IS NULL` JPQL bindings.

---

## 3. Least-Privilege Service-to-Service Security

Instead of forwarding end-user credentials or disabling security between internal services, `order-service` authenticates to `inventory-service` using dedicated short-lived client-credentials RS256 tokens:

```mermaid
flowchart LR
    EXT["External Caller / UI"] -->|RS256 User JWT| GW["API Gateway :8080"]
    GW -->|"/api/v1/auth/internal/** denied (403)"| BLOCK["Edge Blocked"]
    GW -->|"/api/v1/orders/** (stripped identity headers)"| ORD["Order Service :8082"]

    ORD -->|"POST /api/v1/auth/internal/service-token (clientId + secret)"| AUTH["Auth Service :8081"]
    AUTH -->|"Constant-time check + audit; returns token_type=SERVICE, scopes=[INVENTORY_ORCHESTRATION]"| ORD
    ORD -->|"Bearer SERVICE JWT (SCOPE_INVENTORY_ORCHESTRATION)"| INV["Inventory Service :8083"]
```

1. **Gateway Edge Defense:** Gateway `SecurityConfig` explicitly denies `/api/v1/auth/internal/**` (`denyAll()`).
2. **Constant-Time Verification:** `ServiceTokenController` validates `clientId` and `clientSecret` via `MessageDigest.isEqual(...)`, logs `SERVICE_TOKEN_ISSUED` / `SERVICE_TOKEN_REJECTED` to `security_audit_events`, and issues an RS256 token carrying `token_type=SERVICE` and `scopes=[INVENTORY_ORCHESTRATION]`.
3. **Token Validation & Least Privilege:** `OrderFlowJwtValidators` accepts tokens having either valid `roles` (user tokens) or valid `scopes` (`SCOPE_*` authorities). On `inventory-service`, `SCOPE_INVENTORY_ORCHESTRATION` is granted access **only** to:
   - `GET /api/v1/inventory/products/{id}`
   - `GET /api/v1/inventory/warehouses/{id}`
   - `GET /api/v1/inventory/reservations/{id}`
   - `GET /api/v1/inventory/reservations/by-key/{idempotencyKey}`
   - `POST /api/v1/inventory/reservations`
   - `POST /api/v1/inventory/reservations/{id}/release`
   Stock adjustments, receiving, transfers, manual `confirm`, and `expire-due` remain blocked (`403 FORBIDDEN`) for service tokens.
4. **In-Memory Caching:** `ServiceTokenClient` caches the short-lived token in memory behind a `ReentrantLock` with configurable `early-refresh-seconds` (default `30s`) and forces refresh once if `inventory-service` responds `401`.

---

## 4. Configuration Properties (`orderflow.order.*`)

Configured in `services/order-service/src/main/resources/application.yml` (`OrderProperties`):

| Property | Default | Purpose |
| --- | --- | --- |
| `orderflow.order.tax-rate` | `0.00` (`ORDERFLOW_ORDER_TAX_RATE`) | Proportional tax rate applied to subtotal |
| `orderflow.order.shipping-fee` | `0.00` | Flat shipping fee when subtotal > 0 |
| `orderflow.order.reservation-ttl-minutes` | `15` | TTL requested on `inventory-service` stock reservations |
| `orderflow.order.reconciliation-enabled` | `true` (`false` in `test` profile) | Enables `OrderReconciliationJob` scheduled sweeps |
| `orderflow.order.reconciliation-interval-ms` | `30000` | Interval between scheduled reconciliation sweeps |
| `orderflow.order.inventory.connect-timeout-ms` | `2000` | TCP connect timeout for inventory HTTP calls |
| `orderflow.order.inventory.read-timeout-ms` | `4000` | Socket read timeout for inventory HTTP calls |
| `orderflow.order.inventory.sync-max-attempts` | `3` | Bounded synchronous retries on transient `HttpInventoryClient` failures |
| `orderflow.order.inventory.intent-max-attempts` | `6` | Maximum persisted attempts before an order intent exhausts retries |
| `orderflow.order.inventory.intent-retry-backoff-seconds` | `10` | Linear attempt backoff between persisted retries |
| `orderflow.order.service-auth.client-id` | `order-service` | Configured via `ORDERFLOW_SERVICE_CLIENT_ID` |
| `orderflow.order.service-auth.early-refresh-seconds` | `30` | Refresh buffer before service token expiry |
