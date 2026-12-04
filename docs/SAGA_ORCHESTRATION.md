# OrderFlow Enterprise — Distributed Saga Orchestration

`order-service` acts as the **orchestrator** via `OrderSagaCoordinator` (`orderflow.order.async-saga-enabled=true`), maintaining durable state in `saga_instances`, `saga_steps`, `saga_history`, and `saga_compensations` (`V4__create_saga_and_outbox_schema.sql`).

## Authoritative Workflow Guard

Each order has **one authoritative workflow** enforced by `uk_saga_order_active` / step idempotency keys (`saga:{orderId}:reserve`, `saga:{orderId}:confirm`, `saga:{orderId}:release`) and `OrderStatus` state-machine validation:
- Duplicate or late out-of-order events against terminal orders (`CONFIRMED`, `CANCELLED`, `EXPIRED`) are recorded in `saga_history` and safely ignored without corrupting state.
- `OrderStatus` allows `AWAITING_PAYMENT` / `PAYMENT_AUTHORIZED` / `PAYMENT_FAILED` / `PAYMENT_PENDING` -> `PAYMENT_CONFIRMING_INVENTORY` on `payment.captured`, preventing split-brain double confirmations.

## End-to-End Saga State Flow

```mermaid
sequenceDiagram
    participant Client
    participant Order as Order Service (Saga)
    participant Inv as Inventory Service
    participant Pay as Payment Service
    participant Notif as Notification Service

    Client->>Order: POST /api/v1/orders
    Order-->>Client: 201 INVENTORY_PENDING
    Order->>Inv: order.reserve.inventory.requested
    alt Stock Available
        Inv->>Order: inventory.reservation.completed
        Order->>Order: AWAITING_PAYMENT
        Client->>Pay: POST /api/v1/payments (capture)
        Pay->>Order: payment.captured
        Order->>Inv: order.confirm.inventory.requested
        alt Reservation Active
            Inv->>Order: inventory.confirmation.completed
            Order->>Order: CONFIRMED (Saga COMPLETED)
            Order->>Notif: notification.order.event (ORDER_CONFIRMED)
        else Reservation Expired / Partial Failure
            Inv->>Order: inventory.confirmation.failed (expiredDetected)
            Order->>Order: COMPENSATION_REQUIRED
            Order->>Pay: order.refund.payment.requested
            Pay->>Order: payment.refunded
            Order->>Order: EXPIRED (Saga COMPENSATED)
            Order->>Notif: notification.order.event (PAYMENT_REFUNDED)
        end
    else Insufficient Stock
        Inv->>Order: inventory.reservation.rejected
        Order->>Order: INVENTORY_FAILED (Saga FAILED)
        Order->>Notif: notification.order.event (SAGA_RECOVERY_ALERT)
    end
```

## Cancellation Flow

When `POST /api/v1/orders/{id}/cancel` is called on a cancellable pre-confirmation order, `OrderSagaCoordinator.requestOrderCancellation` transitions the order to `CANCELLATION_PENDING` and dispatches `order.release.inventory.requested` via outbox. Upon `inventory.reservation.released`, the order transitions to `CANCELLED`, the Saga completes as `COMPENSATED`, and `ORDER_CANCELLED` notification is emitted.
