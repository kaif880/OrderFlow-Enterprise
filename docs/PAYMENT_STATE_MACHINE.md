# OrderFlow Enterprise — Payment Lifecycle State Machine & Recovery Mechanics

## 1. Payment Lifecycle State Machine (`PaymentStatus.java`)

Every state transition passes through `PaymentStatus.canTransitionTo(target)` and `Payment.transitionTo(...)`:

```mermaid
stateDiagram-v2
    [*] --> PENDING: Initiate Payment (authorize / capture)
    PENDING --> AUTHORIZED: Provider AUTH succeeded
    PENDING --> CAPTURED: Provider AUTH+CAPTURE succeeded
    PENDING --> FAILED: Declined / Insufficient Funds / Terminal Error
    PENDING --> CANCELLED: Order declined lock / Explicit Cancel

    AUTHORIZED --> CAPTURED: Capture succeeded
    AUTHORIZED --> VOIDED: Void succeeded (order lock released)
    AUTHORIZED --> FAILED: Capture declined terminally

    CAPTURED --> PARTIALLY_REFUNDED: Partial refund < remaining balance
    CAPTURED --> REFUNDED: Full refund OR automatic compensation refund

    PARTIALLY_REFUNDED --> PARTIALLY_REFUNDED: Additional partial refund
    PARTIALLY_REFUNDED --> REFUNDED: Remaining balance reaches zero

    FAILED --> PENDING: Manual Retry Payment
    CANCELLED --> [*]
    VOIDED --> [*]
    REFUNDED --> [*]
```

## 2. Order Payment Synchronization (`PaymentOrderSyncStatus.java`)

Independent from `PaymentStatus`, `order_sync_status` tracks coordination with `order-service` (`V3__extend_order_payment_lifecycle.sql`):

| `order_sync_status` | Meaning | Recovery Action |
| --- | --- | --- |
| `NONE` | Payment record created before order lock | Initial state |
| `LOCKED` | `order-service` locked order against concurrent cancellation | Proceeds to provider operation |
| `CONFIRM_PENDING` | Provider settled `CAPTURED`, awaiting `order-service` inventory confirmation | Reconciler retries `payment-captured-confirm` |
| `SYNCHRONIZED` | Order confirmed/updated cleanly and inventory settled | Terminal happy state |
| `COMPENSATION_PENDING` | Inventory confirmation failed/expired; automatic refund triggered | Reconciler finishes refund & `payment-compensated` sync |
| `COMPENSATED` | Automatic compensation refund settled and order updated (`EXPIRED` / `COMPENSATION_REQUIRED`) | Safe compensated terminal state |
| `SYNC_FAILED` | Sync failed terminally | Requires operator inspection |

## 3. Order Lifecycle Extensions (`OrderStatus.java` — Phase 5)

`V3__extend_order_payment_lifecycle.sql` extends `order-service` cleanly from 8 to 14 statuses to coordinate payment holds and compensation without losing Phase 4 guarantees:

- `AWAITING_PAYMENT` → `PAYMENT_PENDING` (when payment attempt locks order)
- `PAYMENT_PENDING` → `PAYMENT_AUTHORIZED` | `PAYMENT_FAILED` | `AWAITING_PAYMENT` (void/cancel unlock) | `PAYMENT_CAPTURED`
- `PAYMENT_AUTHORIZED` → `PAYMENT_CAPTURED` | `AWAITING_PAYMENT` (void)
- `PAYMENT_CAPTURED` → `CONFIRMING_INVENTORY` → `CONFIRMED` (or `CONFIRMATION_FAILED` → `COMPENSATION_REQUIRED` → `EXPIRED` / `REFUNDED`)
- `CONFIRMED` → `PARTIALLY_REFUNDED` | `REFUNDED`
- Concurrent `POST /api/v1/orders/{id}/cancel` while in `PAYMENT_PENDING` or `PAYMENT_AUTHORIZED` is rejected with `409 CONFLICT` so a held/in-flight payment cannot race with cancellation.

## 4. Failure Injection, Lost Response & Compensation Mechanics

| Failure Mode | System Behavior | Invariant Verified |
| --- | --- | --- |
| **`DECLINED` / `INSUFFICIENT_FUNDS`** | Recorded in `payment_attempts` (`FAILED_TERMINAL`) and failed transaction entry; payment moves to `FAILED`, order syncs to `PAYMENT_FAILED` leaving inventory reservation intact for retry. | Returns HTTP `402`; zero funds captured. |
| **`TIMEOUT` / `TEMPORARY_FAILURE`** | Persists retryable attempt (`FAILED_RETRYABLE`) with exponential backoff (`next_retry_at`); recovers via inline sync retries (`sync-max-attempts`), `POST /api/v1/payments/{id}/retry`, or `PaymentReconciliationJob`. | Idempotent `providerRequestKey` prevents duplicate settlement. |
| **`LOST_RESPONSE`** | Simulated provider commits settlement under `providerRequestKey` in Redis/in-memory ledger before dropping response. Retry/reconciler queries provider state via `lookupByRequestKey` and reconciles `PENDING -> CAPTURED`. | Exactly **1** `SUCCEEDED` `CAPTURE` transaction recorded. |
| **Partial / Expired Inventory Confirmation** | If any order line item expires or fails confirmation after payment capture, `order-service` atomically calls `/reverse-confirmation` on any already-confirmed lines and returns `COMPENSATION_REQUIRED`. `payment-service` executes an automatic full `COMPENSATION` refund and notifies `payment-compensated`. | No stranded inventory or unrefunded money. |
| **Over-Refund Concurrency** | `PaymentStateStore` locks the payment row (`PESSIMISTIC_WRITE`), checks `refundedAmount + amount <= capturedAmount`, and rejects excess/concurrent over-refunds with `409 CONFLICT` plus SQL `chk_payments_refunded_bounds`. | `refunded_amount` can never exceed `captured_amount`. |
