# OrderFlow Enterprise — Versioned Event Contracts

All asynchronous events are wrapped in `OrderFlowEventEnvelope<T>` (`libs/common-contract`) and validated against sensitive data leakage before outbox persistence.

## Envelope Structure

| Field | Type | Description |
| --- | --- | --- |
| `eventId` | `UUID` | Globally unique event identifier used for inbox deduplication |
| `eventType` | `String` | Canonical dot-delimited event name (e.g., `order.reserve.inventory.requested`) |
| `schemaVersion` | `int` | Explicit schema version (`1` for Phase 6 contracts) |
| `correlationId` | `String` | Distributed request/trace correlation ID |
| `causationId` | `String` | Upstream `eventId` that triggered this event (nullable) |
| `sagaId` | `UUID` | Persistent Saga execution identifier (`saga_instances.id`) |
| `aggregateId` | `String` | Business aggregate identifier (typically `orderId`) |
| `producer` | `String` | Originating service name (`order-service`, `inventory-service`, `payment-service`) |
| `occurredAt` | `Instant` | UTC timestamp when the event was created |
| `payload` | `T` | Strongly typed, Bean-Validated domain payload |

## Routing Keys & Event Types (`MessagingTopology` & `EventTypes`)

### Order Commands -> Inventory (`order.command.inventory.*`)
- `order.reserve.inventory.requested` (`RK_INV_CMD_RESERVE`)
- `order.confirm.inventory.requested` (`RK_INV_CMD_CONFIRM`)
- `order.release.inventory.requested` (`RK_INV_CMD_RELEASE`)
- `order.reverse-confirmation.inventory.requested` (`RK_INV_CMD_REVERSE_CONFIRM`)

### Inventory Replies -> Order (`inventory.reply.*`)
- `inventory.reservation.completed` (`RK_INV_REPLY_RESERVED`)
- `inventory.reservation.rejected` (`RK_INV_REPLY_REJECTED`)
- `inventory.confirmation.completed` (`RK_INV_REPLY_CONFIRMED`)
- `inventory.confirmation.failed` (`RK_INV_REPLY_CONFIRM_FAILED`)
- `inventory.reservation.released` (`RK_INV_REPLY_RELEASED`)
- `inventory.confirmation.reversed` (`RK_INV_REPLY_REVERSED`)

### Order Commands -> Payment (`order.command.payment.*`)
- `order.refund.payment.requested` (`RK_PAY_CMD_REFUND`)
- `order.void.payment.requested` (`RK_PAY_CMD_VOID`)

### Payment Lifecycle Events -> Order & Notification (`payment.event.*`)
- `payment.authorized` (`RK_PAY_EVENT_AUTHORIZED`)
- `payment.captured` (`RK_PAY_EVENT_CAPTURED`)
- `payment.failed` (`RK_PAY_EVENT_FAILED`)
- `payment.voided` (`RK_PAY_EVENT_VOIDED`)
- `payment.refunded` (`RK_PAY_EVENT_REFUNDED`)
- `payment.refund.failed` (`RK_PAY_EVENT_REFUND_FAILED`)

### Notification Events (`notification.#`)
- `notification.order.event` (`RK_NOTIF_ORDER_EVENT`) carrying `NotificationEventPayload` (`ORDER_CONFIRMED`, `ORDER_CANCELLED`, `SAGA_RECOVERY_ALERT`, `PAYMENT_REFUNDED`, etc.).

## Sensitive Data Guardrail

`EventSensitiveDataGuard.assertSafePayload(json)` blocks:
- Bearer JWT tokens (`Bearer ...`)
- Secret/credential JSON fields (`password`, `clientSecret`, `secretKey`, `privateKey`, `cvv`, `cvc`, `cardNumber`, `pan`) and PEM key headers
- Card PAN-like Luhn-valid 13–19 digit sequences (excluding UUIDs, ISO-8601 timestamps, and `202*` reference timestamps)
