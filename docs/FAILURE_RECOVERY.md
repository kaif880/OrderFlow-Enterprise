# OrderFlow Enterprise — Failure Recovery, DLQs & Audited Replay

## Bounded Retries & Dead-Letter Queues

| Queue | Dead-Letter Queue | Consumer |
| --- | --- | --- |
| `orderflow.order.saga.queue` | `orderflow.order.saga.dlq` | `OrderSagaRabbitListener` |
| `orderflow.inventory.command.queue` | `orderflow.inventory.command.dlq` | `InventoryCommandListener` |
| `orderflow.payment.command.queue` | `orderflow.payment.command.dlq` | `PaymentCommandListener` |
| `orderflow.notification.event.queue` | `orderflow.notification.event.dlq` | `NotificationEventListener` |

- Consumers lock the inbox row by event ID. They commit domain changes and the `PROCESSED` marker before acknowledging delivery. When handling fails, the consumer persists a retry count and requeues the original delivery. After the configured `consumer-max-retries`, RabbitMQ routes the event to the service DLQ via `orderflow.dlx.exchange`.
- Outbox publishers claim rows with `FOR UPDATE SKIP LOCKED` and use the row version to fence completion of expired claims. Unroutable or unconfirmed publishes back off with jitter and become `FAILED_TERMINAL` after `max_attempts`. RabbitMQ delivery is at least once, with consumers deduplicating by event ID.

## Compensation Flows

- **Inventory Reservation Partial Failure**: If line 2 fails during `ORDER_RESERVE_INVENTORY_REQUESTED`, `InventoryCommandListener` releases all previously reserved lines in the batch and emits `inventory.reservation.rejected`.
- **Inventory Confirmation Partial/Expired Failure**: If confirmation fails (e.g. expired reservation after payment capture), `InventoryCommandListener` reverses any confirmed lines and emits `inventory.confirmation.failed` (`expiredDetected=true`). `OrderSagaCoordinator` transitions the order to `COMPENSATION_REQUIRED`, records `SagaCompensation(REFUND_PAYMENT)`, and dispatches `order.refund.payment.requested`. `PaymentCommandListener` executes `compensatePaymentInternal` and emits `payment.refunded`, closing the order as `EXPIRED` and Saga as `COMPENSATED`.
- Order Service checks compensation deadlines under the order lock and records a critical incident when the retry budget runs out. The Redis lease reduces overlapping sweeps. PostgreSQL locking and current-state checks protect the workflow during Redis outages.

## Guarded, Audited Manual Replay

`ADMIN` and `OPERATIONS_MANAGER` can recover incidents from `/incidents`, or replay an Order Service event from `/events/outbox` or `/events/dlq`. `INVENTORY_MANAGER` can view, acknowledge, annotate, and resolve incidents.

- Published events, active outbox leases, in-flight compensation, and events linked to completed or compensated Sagas return `409 Conflict` on replay.
- Order Service inbox replay requires a `DEAD_LETTERED` record and a mandatory RabbitMQ publisher confirmation. A failed confirmation rolls back the replay so the source record remains eligible.
- Incident recovery requires a reason. The action timeline records actor, target, correlation ID, timestamp, and outcome. A successful action and its audit record commit together.
- Inventory, Payment, and Notification services persist incident reports to their local outboxes. Order Service stores the incident and marks its delivery processed in the same transaction. Replay from the console targets Order Service records.
