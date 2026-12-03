# OrderFlow Enterprise — Payment Processing Architecture (Phase 5)

## 1. Architectural Responsibilities & Boundaries

`services/payment-service` owns simulated payment lifecycle orchestration, provider attempt tracking, append-only financial transactions, partial/full/compensating refunds, idempotency enforcement, and asynchronous reconciliation recovery in its dedicated PostgreSQL database (`orderflow_payments`), backed by Redis ledger state (`orderflow-redis`).

Key Phase 5 architectural invariants:
- **Database-Per-Service Isolation:** `payment-service` connects solely to `orderflow_payments` as `orderflow_payment_user`. PostgreSQL denies cross-database connections from `orderflow_payment_user` to `orderflow_orders`, `orderflow_inventory`, or `orderflow_auth`, and denies `orderflow_order_user` on `orderflow_payments`.
- **Simulated Payments Only (PCI-Safe Boundary):** No real money, external PSPs, raw card numbers (PANs), CVVs, or bank credentials are accepted or persisted. `PaymentOrchestrationService.rejectSensitivePaymentMaterial` rejects numeric card-like PAN/CVV inputs and restricts accepted methods to non-sensitive simulated methods with opaque reference tokens (`paymentTokenRef`).
- **Authoritative Server-Side Order Pricing:** `payment-service` ignores any client price/total input and loads `subtotalAmount`, `taxAmount`, `shippingAmount`, `totalAmount`, `currency`, and reservation metadata directly from `order-service` (`/api/v1/orders/internal/{orderId}/payment-context`) over authenticated `SCOPE_PAYMENT_ORCHESTRATION` service tokens.
- **No Long Transactions Across Remote HTTP Calls:** `PaymentStateStore` keeps PostgreSQL transactions short and local. Provider calls (`SimulatedPaymentProvider`) and `HttpOrderClient` HTTP calls (`payment-lock`, `payment-captured-confirm`, `payment-refund-sync`, `payment-compensated`) run outside `@Transactional` database locks, bridged by persistent `payment_attempts` intent records.
- **Dev/Test Simulation Controls Guard:** Failure/latency injection scenarios (`DECLINED`, `INSUFFICIENT_FUNDS`, `TIMEOUT`, `TEMPORARY_FAILURE`, `LOST_RESPONSE`, `DUPLICATE_REQUEST`) default to disabled (`orderflow.payment.simulation.controls-enabled: false`) in base `application.yml` and are enabled explicitly only in `application-dev.yml` and `application-test.yml`.

---

## 2. Database Schema (`V2__create_payment_schema.sql`)

Preserving `V1__phase1_baseline_check.sql`, `V2__create_payment_schema.sql` provisions six relational tables with SQL `CHECK` constraints, optimistic locking (`version`), partial unique indexes, and foreign-key integrity:

```mermaid
erDiagram
    payments ||--o{ payment_attempts : "executes"
    payments ||--o{ payment_transactions : "appends_ledger"
    payments ||--o{ refunds : "issues"
    payments ||--o{ payment_idempotency_keys : "deduplicates"
    payments ||--o{ payment_status_history : "audits"

    payments {
        uuid id PK
        varchar payment_number UK
        uuid order_id
        varchar order_number
        uuid customer_id
        varchar status
        varchar order_sync_status
        varchar currency
        numeric amount
        numeric authorized_amount
        numeric captured_amount
        numeric refunded_amount
        varchar payment_method_label
        varchar payment_token_ref
        varchar provider_authorization_ref
        varchar provider_capture_ref
        bigint version
    }

    payment_attempts {
        uuid id PK
        uuid payment_id FK
        uuid refund_id
        varchar operation_type
        varchar status
        varchar idempotency_key UK
        varchar provider_request_key UK
        numeric requested_amount
        integer attempt_count
        integer max_attempts
        timestamptz next_retry_at
        varchar provider_transaction_ref
    }

    payment_transactions {
        uuid id PK
        varchar transaction_reference UK
        uuid payment_id FK
        uuid order_id
        uuid refund_id
        varchar transaction_type
        varchar status
        numeric amount
        varchar idempotency_key
        timestamptz occurred_at
    }

    refunds {
        uuid id PK
        varchar refund_number UK
        uuid payment_id FK
        uuid order_id
        varchar idempotency_key UK
        varchar request_hash
        varchar status
        varchar refund_type
        numeric amount
        varchar reason
    }

    payment_idempotency_keys {
        uuid id PK
        varchar idempotency_key UK
        varchar operation_scope
        varchar request_hash
        uuid payment_id FK
        uuid refund_id
    }

    payment_status_history {
        uuid id PK
        uuid payment_id FK
        varchar from_status
        varchar to_status
        varchar reason
        varchar actor_email
        timestamptz occurred_at
    }
```

### Key Database Guards
- **Single Active Payment Per Order:** Partial unique index `uk_payments_active_order` on `payments (order_id)` where `status IN ('PENDING', 'AUTHORIZED', 'CAPTURED', 'PARTIALLY_REFUNDED')` guarantees atomic database-level mutual exclusion under concurrent payment initiation.
- **Monetary & Refund Balance Integrity:**
  - `chk_payments_amount_pos`: `amount > 0`
  - `chk_payments_authorized_bounds`: `authorized_amount >= 0 AND authorized_amount <= amount`
  - `chk_payments_captured_bounds`: `captured_amount >= 0 AND captured_amount <= amount`
  - `chk_payments_refunded_bounds`: `refunded_amount >= 0 AND refunded_amount <= captured_amount`
- **No Duplicate Ledger Settlements:** Partial unique index `uk_payment_tx_type_idem_succeeded` on `payment_transactions (payment_id, transaction_type, idempotency_key)` where `status = 'SUCCEEDED'` prevents double-charging even under retries or lost-response reconciliation.

---

## 3. Cross-Service Coordination & Least-Privilege Security

```mermaid
sequenceDiagram
    actor Fin as Finance Manager / Console
    participant GW as API Gateway (:8080)
    participant AUTH as Auth Service (:8081)
    participant PAY as Payment Service (:8084)
    participant SIM as Simulated Provider + Redis
    participant ORD as Order Service (:8082)
    participant INV as Inventory Service (:8083)

    Fin->>GW: POST /api/v1/payments (Bearer User JWT)
    GW->>PAY: Forward with Correlation-Id
    PAY->>AUTH: POST /api/v1/auth/internal/service-token
    AUTH-->>PAY: JWT (SCOPE_PAYMENT_ORCHESTRATION)
    PAY->>ORD: GET /api/v1/orders/internal/{orderId}/payment-context
    ORD-->>PAY: Authoritative total, currency, order status
    PAY->>ORD: POST /api/v1/orders/internal/{orderId}/payment-lock
    Note over ORD: Blocks concurrent order cancel (409 Conflict)
    PAY->>SIM: Authorize / Capture (providerRequestKey)
    SIM-->>PAY: Capture ref (persisted in provider ledger)
    PAY->>ORD: POST /api/v1/orders/internal/{orderId}/payment-captured-confirm
    ORD->>INV: Confirm item stock reservations (SCOPE_INVENTORY_ORCHESTRATION)
    alt All items confirmed
        INV-->>ORD: CONFIRMED (onHand deducted)
        ORD-->>PAY: outcome = CONFIRMED
    else Reservation expired or partial confirmation failed
        ORD->>INV: Reverse any confirmed items (reverse-confirmation)
        ORD-->>PAY: outcome = COMPENSATION_REQUIRED
        PAY->>SIM: Automatic compensation refund
        PAY->>ORD: POST /api/v1/orders/internal/{orderId}/payment-compensated
    end
```

- **Gateway Edge Isolation:** `gateway/SecurityConfig.java` explicitly denies external requests matching `/api/v1/auth/internal/**`, `/api/v1/inventory/internal/**`, `/api/v1/orders/internal/**`, and `/api/v1/payments/internal/**` with HTTP `403`.
- **Least-Privilege Service Scopes:** `payment-service` receives only `PAYMENT_ORCHESTRATION` (`ServiceTokenController`) and cannot call `inventory-service` directly; `order-service` receives `[INVENTORY_ORCHESTRATION, ORDER_ORCHESTRATION]` for internal inventory confirmation and compensation callbacks.
- **Role-Based Access Control:** `ADMIN` and `FINANCE_MANAGER` can initiate, capture, void, cancel, retry, reconcile, and refund payments. `OPERATIONS_MANAGER` is restricted to `GET` reads via API and read-only `/transactions` UI access (`403` on mutations; `/payments*` routes redirect to `/unauthorized` per frontend RBAC matrix). `VIEWER` is denied access to payment endpoints and routes.
