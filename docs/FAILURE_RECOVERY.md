# OrderFlow Enterprise — Failure Recovery, DLQs & Audited Replay

## Bounded Retries & Dead-Letter Queues

| Queue | Dead-Letter Queue | Consumer |
| --- | --- | --- |
| `orderflow.order.saga.queue` | `orderflow.order.saga.dlq` | `OrderSagaRabbitListener` |
| `orderflow.inventory.command.queue` | `orderflow.inventory.command.dlq` | `InventoryCommandListener` |
| `orderflow.payment.command.queue` | `orderflow.payment.command.dlq` | `PaymentCommandListener` |
| `orderflow.notification.event.queue` | `orderflow.notification.event.dlq` | `NotificationEventListener` |

- Transient consumer failures increment `attempt_count` and republish with `x-orderflow-retry-count + 1` until `consumer_max_retries` is reached, then route to the service DLQ via `orderflow.dlx.exchange`.
- Unroutable or unconfirmed outbox events transition to `FAILED_RETRYABLE` with exponential backoff and finally `FAILED_TERMINAL` after `max_attempts`.

## Compensation Flows

- **Inventory Reservation Partial Failure**: If line 2 fails during `ORDER_RESERVE_INVENTORY_REQUESTED`, `InventoryCommandListener` releases all previously reserved lines in the batch and emits `inventory.reservation.rejected`.
- **Inventory Confirmation Partial/Expired Failure**: If confirmation fails (e.g. expired reservation after payment capture), `InventoryCommandListener` reverses any confirmed lines and emits `inventory.confirmation.failed` (`expiredDetected=true`). `OrderSagaCoordinator` transitions the order to `COMPENSATION_REQUIRED`, records `SagaCompensation(REFUND_PAYMENT)`, and dispatches `order.refund.payment.requested`. `PaymentCommandListener` executes `compensatePaymentInternal` and emits `payment.refunded`, closing the order as `EXPIRED` and Saga as `COMPENSATED`.

## Guarded, Audited Manual Replay

Restricted to `ADMIN` and `OPERATIONS_MANAGER` via `EventMonitorController` (`/api/v1/events/**`) and the Operations Console (`/events/outbox`, `/events/dlq`):
- **Safety Guards (`409 Conflict`)**:
  - Outbox events already in `PUBLISHED` status cannot be replayed.
  - Events linked to terminal Sagas (`COMPLETED`, `COMPENSATED`) are rejected to prevent duplicate financial/stock side effects.
  - Inbox replay only resets `FAILED_RETRYABLE` or `DEAD_LETTER` rows to `RECEIVED` and republishes to the service queue.
- **Audit Trail**: Every manual replay requires an operator `reason` (`@NotBlank`), confirmed via modal dialog in the UI, and writes a `SagaHistory` / replay audit entry recording actor email, timestamp, and reason.
