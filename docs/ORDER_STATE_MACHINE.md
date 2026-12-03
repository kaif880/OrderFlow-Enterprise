# OrderFlow Enterprise — Order State Machine & Orchestration Flows

## 1. Explicit Order Lifecycle State Machine

`OrderStatus` enforces deterministic state transitions in `services/order-service` and is mirrored by PostgreSQL check constraints (`chk_orders_status`, `chk_order_history_to_status`). Every state change writes an immutable `order_status_history` audit record capturing `from_status`, `to_status`, `reason`, `actor_user_id`, `actor_email`, `correlation_id`, and timestamp.

```mermaid
stateDiagram-v2
    [*] --> CREATED: Order & RESERVE_ITEM intents persisted
    CREATED --> INVENTORY_PENDING: Orchestration begins
    CREATED --> CANCELLED: Immediate pre-reservation cancellation

    INVENTORY_PENDING --> INVENTORY_RESERVED: All item intents SUCCEEDED
    INVENTORY_RESERVED --> AWAITING_PAYMENT: Ready for Phase 5 payment

    INVENTORY_PENDING --> INVENTORY_FAILED: Terminal failure or retries exhausted (compensated)
    INVENTORY_FAILED --> INVENTORY_PENDING: Manual operator retry

    INVENTORY_PENDING --> CANCELLATION_PENDING: Cancel while release still failing
    INVENTORY_RESERVED --> CANCELLATION_PENDING: Cancel while release still failing
    AWAITING_PAYMENT --> CANCELLATION_PENDING: Cancel while release still failing

    INVENTORY_PENDING --> CANCELLED: All held items released
    INVENTORY_RESERVED --> CANCELLED: All held items released
    AWAITING_PAYMENT --> CANCELLED: All held items released
    INVENTORY_FAILED --> CANCELLED: Remaining holds released
    CANCELLATION_PENDING --> CANCELLED: All RELEASE_ITEM intents COMPENSATED

    INVENTORY_PENDING --> EXPIRED: Reservation TTL expired remotely
    INVENTORY_RESERVED --> EXPIRED: Reservation TTL expired remotely
    AWAITING_PAYMENT --> EXPIRED: Reservation TTL expired remotely

    CANCELLED --> [*]
    EXPIRED --> [*]
```

- **Allowed Self/Invalid Rules:** `OrderStatus.canTransitionTo(target)` explicitly rejects backwards jumps (e.g. `CANCELLED -> INVENTORY_PENDING`, `EXPIRED -> AWAITING_PAYMENT`, `AWAITING_PAYMENT -> INVENTORY_FAILED`), and `retryOrder` rejects orders in `AWAITING_PAYMENT`, `CANCELLED`, or `EXPIRED` with `409 CONFLICT`.

---

## 2. Successful Creation & Multi-Item Reservation Flow

```mermaid
sequenceDiagram
    participant UI as Operations Console / Client
    participant ORD as Order Service
    participant DB as PostgreSQL (orderflow_orders)
    participant INV as Inventory Service

    UI->>ORD: POST /api/v1/orders (idempotencyKey, customerId, warehouseId, items[])
    ORD->>DB: Check order_idempotency_keys & verify active customer
    ORD->>INV: GET /warehouses/{id} & GET /products/{id} (server-side validation)
    INV-->>ORD: Active status, SKU, name, unitPrice, currency
    ORD->>DB: TX1: Persist orders(CREATED->INVENTORY_PENDING), order_items(PENDING), idempotency key, RESERVE_ITEM intents
    loop For each RESERVE_ITEM intent (outside DB TX)
        ORD->>DB: Mark intent IN_PROGRESS
        ORD->>INV: POST /api/v1/inventory/reservations (reservationIdempotencyKey)
        INV-->>ORD: 201 RESERVED (reservationId, expiresAt)
        ORD->>DB: TX: Intent=SUCCEEDED, item=RESERVED, order.reservationExpiresAt=min(expiresAt)
    end
    ORD->>DB: TX: INVENTORY_PENDING -> INVENTORY_RESERVED -> AWAITING_PAYMENT
    ORD-->>UI: 201 Created (OrderDetailResponse)
```

- **Duplicate Request Handling:** Submitting the same `idempotencyKey` with an identical SHA-256 request digest returns the existing `OrderDetailResponse` without duplicating stock reservations. Reusing the key with a modified payload returns `409 CONFLICT`.

---

## 3. Partial-Failure Compensation & Lost-Response Recovery

```mermaid
sequenceDiagram
    participant ORD as Order Service
    participant DB as PostgreSQL (orderflow_orders)
    participant INV as Inventory Service

    Note over ORD,INV: Item 1 reserves successfully; Item 2 fails (e.g. INSUFFICIENT_STOCK) or times out
    ORD->>DB: Item 2 intent -> FAILED_TERMINAL (or FAILED_RETRYABLE on 5xx/timeout)
    ORD->>DB: Create RELEASE_ITEM intent(s) for RESERVED Item 1
    ORD->>INV: POST /api/v1/inventory/reservations/{res1}/release
    INV-->>ORD: 200 RELEASED
    ORD->>DB: Intent -> COMPENSATED, Item 1 -> RELEASED, Order -> INVENTORY_FAILED

    Note over ORD,INV: Crash / Lost HTTP Response Recovery (on retry, cancel, or OrderReconciliationJob)
    ORD->>DB: Load intents with attemptCount > 0 (IN_PROGRESS / FAILED_RETRYABLE)
    ORD->>INV: GET /api/v1/inventory/reservations/by-key/{reservationIdempotencyKey}
    alt Reservation already committed on Inventory side
        INV-->>ORD: 200 RESERVED (or RELEASED/EXPIRED)
        ORD->>DB: Record actual reservationId & continue without double-reserving
    else 404 Not Found
        INV-->>ORD: 404 RESOURCE_NOT_FOUND
        ORD->>INV: Safely re-issue POST /reservations with same idempotencyKey
    end
```

---

## 4. Cancellation & Expiration Reconciliation

- **Cancellation (`POST /api/v1/orders/{orderId}/cancel`):**
  1. Probes any `RESERVE_ITEM` intents with `attemptCount > 0` in `IN_PROGRESS` or `FAILED_RETRYABLE` via `/reservations/by-key/{key}` before cancelling so an in-flight timeout reservation cannot leak orphaned inventory.
  2. Transitions non-terminal orders into `CANCELLATION_PENDING` (or straight to `CANCELLED` if zero items hold reservations), persists `RELEASE_ITEM` intents, and invokes `inventoryClient.releaseReservation(...)` for each `RESERVED` item.
  3. Finalizes to `CANCELLED` only once zero `RESERVED` items remain. If inventory is temporarily unavailable, the order stays safely in `CANCELLATION_PENDING` and `OrderReconciliationJob` completes release automatically once inventory recovers.
- **Expiration Reconciliation (`OrderReconciliationJob` & `POST /api/v1/orders/reconcile`):**
  - Checks active non-terminal orders whose `reservation_expires_at <= now` against `GET /api/v1/inventory/reservations/{id}`, releases any remaining co-item holds when an item expired remotely, and transitions expired orders to terminal `EXPIRED`.
