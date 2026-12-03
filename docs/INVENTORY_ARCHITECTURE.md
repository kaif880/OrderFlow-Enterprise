# OrderFlow Enterprise — Inventory Service Architecture (Phase 3)

The **Inventory Service** (`services/inventory-service`, port `8083`) is the authoritative bounded context for multi-warehouse catalog management, inventory balances, stock movements, warehouse transfers, and pessimistic-locked stock reservations.

---

## 1. Service Boundaries & Ownership

- **Runtime:** Java 21, Spring Boot `3.4.5`, Spring Data JPA + Hibernate `6.6`, Flyway, Spring Data Redis.
- **Database Ownership:** Exclusively owns PostgreSQL database `orderflow_inventory` (`:5434` via `orderflow_inventory_user`). Cross-database queries against `orderflow_auth`, `orderflow_orders`, `orderflow_payments`, or `orderflow_notifications` are blocked at PostgreSQL privilege boundaries.
- **Zero-Trust Security:** Enforces independent stateless RS256 JWT validation, Redis token/session revocation fail-closed checks, untrusted identity header stripping (`X-User-*`, `X-Session-Id`), and method-level `@PreAuthorize` RBAC via `common-web` (`SecurityExceptionAdvice` returns canonical `403 FORBIDDEN` envelopes).
- **Future Saga Readiness:** Exposes `com.orderflow.inventory.port.InventoryReservationPort` as the clean contract boundary for Phase 4 Order Service orchestration without premature RabbitMQ Saga coupling.

---

## 2. Relational Schema & Invariants (`orderflow_inventory`)

Migrations:
- `V1__phase1_baseline_check.sql` — preserved untouched baseline (`SELECT 1;`).
- `V2__create_inventory_schema.sql` — creates 7 tables, foreign keys, `CHECK` constraints, optimistic `version` columns, case-insensitive unique indexes, and query indexes.
- `V3__seed_product_categories.sql` — seeds 4 initial catalog categories (`ELECTRONICS`, `INDUSTRIAL`, `PACKAGING`, `ACCESSORIES`; zero synthetic stock rows).

```mermaid
erDiagram
    product_categories ||--o{ products : "categorizes"
    products ||--o{ inventory_stock : "stocked as"
    warehouses ||--o{ inventory_stock : "holds"
    products ||--o{ stock_reservations : "reserved for"
    warehouses ||--o{ stock_reservations : "allocated from"
    products ||--o{ stock_movements : "tracked by"
    warehouses ||--o{ stock_movements : "primary hub"
    stock_reservations ||--o{ stock_movements : "traces"
    products ||--o{ inventory_adjustments : "adjusted for"
    warehouses ||--o{ inventory_adjustments : "source hub"

    product_categories {
        uuid id PK
        varchar code UK
        varchar name UK
        boolean active
        bigint version
    }
    products {
        uuid id PK
        varchar sku UK
        varchar name
        uuid category_id FK
        numeric unit_price
        varchar currency
        int reorder_threshold
        boolean active
        bigint version
    }
    warehouses {
        uuid id PK
        varchar code UK
        varchar name
        varchar region
        varchar city
        varchar country
        varchar status
        int capacity_units
        bigint version
    }
    inventory_stock {
        uuid id PK
        uuid product_id FK
        uuid warehouse_id FK
        int on_hand_quantity
        int reserved_quantity
        int available_quantity
        bigint version
    }
    stock_reservations {
        uuid id PK
        varchar idempotency_key UK
        varchar request_hash
        varchar order_reference
        uuid product_id FK
        uuid warehouse_id FK
        int quantity
        varchar status
        timestamptz expires_at
        bigint version
    }
    stock_movements {
        uuid id PK
        varchar movement_type
        uuid product_id FK
        uuid warehouse_id FK
        uuid related_warehouse_id FK
        uuid reservation_id FK
        int quantity_delta
        int on_hand_after
        int reserved_after
        int available_after
        varchar reference_code
        varchar actor_user_id
        varchar actor_email
        varchar correlation_id
    }
    inventory_adjustments {
        uuid id PK
        varchar idempotency_key UK
        varchar operation_type
        uuid product_id FK
        uuid warehouse_id FK
        uuid target_warehouse_id FK
        int quantity_change
        int previous_on_hand
        int new_on_hand
        varchar reason
    }
```

### Mandatory Database-Level Invariants (`inventory_stock`)
Every stock balance row enforces the following constraints at both domain-entity and PostgreSQL SQL levels:
- `on_hand_quantity >= 0` (`chk_inventory_on_hand_nonneg`)
- `reserved_quantity >= 0` (`chk_inventory_reserved_nonneg`)
- `available_quantity >= 0` (`chk_inventory_available_nonneg`)
- `reserved_quantity <= on_hand_quantity` (`chk_inventory_reserved_lte_on_hand`)
- `available_quantity = on_hand_quantity - reserved_quantity` (`chk_inventory_available_invariant`)

Warehouse decommissioning checks:
- Deactivating or putting a warehouse into `INACTIVE` is blocked with `409 CONFLICT` whenever active `RESERVED` rows exist for that warehouse.
- Receiving, adjusting in, or transferring into a warehouse validates `capacity_units` against the warehouse's locked total `on_hand_quantity`.

### PostgreSQL-Safe Dynamic Criteria Queries
All 7 repositories implement `JpaSpecificationExecutor` via typed Criteria `Specification` predicates (`SpecificationPredicates`), avoiding untyped `NULL` JDBC bindings (`LOWER(:nullableParam)` -> `ERROR: function lower(bytea) does not exist` under PostgreSQL + Hibernate 6).

---

## 3. Caching Architecture (Redis Read-Through + Versioned Invalidation)

PostgreSQL is the **only authoritative source of stock quantities**. Mutations (`receive`, `adjust`, `transfer`, `reserve`, `confirm`, `release`, `expire`) **never** read cached quantities to authorize stock availability.

- **Key Structure (`InventoryCacheService`):**
  - Version tokens: `orderflow:inventory:cache:ver:catalog` and `orderflow:inventory:cache:ver:stock`
  - Read keys embed the active namespace version and filter hash, e.g.:
    - `orderflow:inventory:cache:summary:v<stockVer>` (TTL: `orderflow.inventory.cache.stock-ttl-seconds = 60s`)
    - `orderflow:inventory:cache:categories:v<catalogVer>:<filterHash>` (TTL: `orderflow.inventory.cache.catalog-ttl-seconds = 300s`)
    - `orderflow:inventory:cache:products:v<catalogVer>:<filterHash>` (`300s`)
    - `orderflow:inventory:cache:product:v<catalogVer>:<productId>` (`300s`)
    - `orderflow:inventory:cache:warehouses:v<stockVer>:<filterHash>` (`60s`)
- **Commit-Safe Invalidation:** Cache invalidation increments namespace version tokens (`INCR`) **only inside `TransactionSynchronization.afterCommit()`** (`evictCatalogAfterCommit()`, `evictStockAfterCommit()`), preventing rolled-back transactions from invalidating valid caches and avoiding non-atomic/blocking wildcard `KEYS` deletes.
- **Outage Tolerance:** Any Redis exception during `currentCatalogVersion()`, `currentStockVersion()`, `get()`, `put()`, or version bump logs a warning and falls back directly to PostgreSQL without failing API requests.
