# OrderFlow Enterprise — Concurrent Stock Reservation & Expiration Flow

The Stock Reservation Engine (`ReservationService` & `ReservationExpirationJob`) guarantees zero overselling across concurrent requests and multiple service instances using PostgreSQL transactional row-level locking (`SELECT ... FOR UPDATE`), deterministic lock ordering, and SHA-256 request idempotency.

---

## 1. Reservation Lifecycle State Machine

```mermaid
stateDiagram-v2
    [*] --> RESERVED: POST /reservations (available >= qty)
    RESERVED --> CONFIRMED: POST /confirm (expires_at > now)
    RESERVED --> RELEASED: POST /release (explicit release)
    RESERVED --> EXPIRED: Expiration Job or late confirm (expires_at <= now)
    CONFIRMED --> [*]
    RELEASED --> [*]
    EXPIRED --> [*]
```

### State Transition Semantics
1. **`reserve` (`[*] -> RESERVED`):**
   - Decrements `available_quantity` by `qty` and increments `reserved_quantity` by `qty` (`on_hand_quantity` unchanged).
   - Default TTL: `orderflow.inventory.reservation.default-ttl-minutes = 15` (configurable per request up to `max-ttl-minutes = 1440`).
   - Appends `RESERVE` movement (`quantityDelta = -qty`).
2. **`confirm` (`RESERVED -> CONFIRMED`):**
   - Verifies reservation has not expired; if `expires_at <= now`, converts the row to `EXPIRED`, releases reserved units, logs an `EXPIRE` movement, and returns `409 CONFLICT` (`noRollbackFor = BusinessException.class` preserves the expiration transition cleanly).
   - Otherwise decrements both `on_hand_quantity` and `reserved_quantity` by `qty` (`available_quantity` unchanged) and appends `CONFIRM` movement (`quantityDelta = -qty`).
3. **`release` (`RESERVED -> RELEASED`):**
   - Decrements `reserved_quantity` by `qty` and restores `available_quantity` by `qty` (`on_hand_quantity` unchanged).
   - Appends `RELEASE` movement (`quantityDelta = +qty`).
4. **`expire` (`RESERVED -> EXPIRED`):**
   - Executed by `ReservationExpirationJob` (`@Scheduled(fixedDelayString = "${orderflow.inventory.reservation.expiration-interval-ms:60000}")`) or manual `POST /api/v1/inventory/reservations/expire-due`.
   - Processes batches of `100` due IDs, each in its own short `TransactionTemplate` unit.

---

## 2. Concurrency Control, Lock Ordering & Idempotency

```mermaid
sequenceDiagram
    autonumber
    participant Client
    participant ResSvc as ReservationService
    participant PG as PostgreSQL (inventory_stock / stock_reservations)
    participant Redis as Redis Cache

    Client->>ResSvc: POST /reservations (idempotencyKey, payload)
    ResSvc->>ResSvc: Compute SHA-256 requestHash
    ResSvc->>PG: Check idempotencyKey (replay or 409 payload mismatch)
    ResSvc->>PG: Lock Warehouse FOR UPDATE (verify ACTIVE)
    ResSvc->>PG: Lock InventoryStock (product_id, warehouse_id) FOR UPDATE
    alt available_quantity < quantity
        ResSvc-->>Client: 409 INSUFFICIENT_STOCK (tx rolled back)
    else available_quantity >= quantity
        ResSvc->>PG: Update stock (reserved += qty, available -= qty)
        ResSvc->>PG: Save StockReservation (RESERVED, expires_at) + StockMovement (RESERVE)
        PG-->>ResSvc: Commit (uk_stock_reservations_idempotency_key prevents duplicate insert races)
        ResSvc->>Redis: afterCommit -> INCR ver:stock
        ResSvc-->>Client: 201 Created ReservationResponse
    end
```

### Deadlock-Prevention Lock Order
1. **Reserve:** `Product` read -> `Warehouse` (`PESSIMISTIC_WRITE`) -> `InventoryStock` (`PESSIMISTIC_WRITE`).
2. **Confirm / Release / Expire:** `StockReservation` (`PESSIMISTIC_WRITE`) -> `InventoryStock` (`PESSIMISTIC_WRITE`).
   - Ensures competing `confirm()`, `release()`, and multi-instance `expireSingleReservation()` calls serialize on `StockReservation` first; only the winning transaction observes `status == RESERVED`, while losing transactions immediately see the terminal status (`CONFLICT` or no-op `false`).
3. **Warehouse Transfers (`StockOperationService.transferStock`):**
   - Locks `Warehouse` rows in ascending `UUID.compareTo` order (`firstWhId` -> `secondWhId`), then locks `InventoryStock` rows in the **same ascending UUID order**, preventing AB/BA deadlocks under concurrent bidirectional transfers (`WH-A -> WH-B` vs `WH-B -> WH-A`).

### Idempotency Race Handling
If two concurrent requests arrive with the exact same `idempotencyKey`, PostgreSQL unique constraint `uk_stock_reservations_idempotency_key` permits only one commit and raises `DataIntegrityViolationException` on the loser (`TransactionTemplate` rolls back the stock update cleanly). `ReservationService.reserve` catches the integrity violation outside the rolled-back transaction, fetches the committed record by `idempotencyKey`, replays it if `requestHash` matches, or throws `409 CONFLICT` if the payload differs.
