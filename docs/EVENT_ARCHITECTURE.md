# OrderFlow Enterprise — Event-Driven Architecture

## Overview

Phase 6 introduces **at-least-once** asynchronous event-driven communication across `order-service`, `inventory-service`, `payment-service`, and `notification-service` over **RabbitMQ** (`orderflow` vhost). Instead of relying on fragile distributed 2PC transactions or long-held database locks across HTTP calls, state mutations are persisted locally alongside transactional outbox rows and processed idempotently via service-owned inbox tables.

> **Delivery Guarantee:** RabbitMQ + Outbox/Inbox provides **at-least-once delivery** paired with **idempotent consumer deduplication** (`inbox_events.event_id` unique constraint and domain idempotency keys). OrderFlow explicitly avoids claiming "exactly-once" network delivery.

## RabbitMQ Durable Topology

```mermaid
flowchart LR
    PUB["Service OutboxPublisherService<br/>(Publisher Confirms + Mandatory)"] --> EX["orderflow.events.exchange<br/>(topic, durable)"]
    EX -->|"inventory.reply.*<br/>payment.event.*"| Q_ORD["orderflow.order.saga.queue<br/>(manual ACK)"]
    EX -->|"order.command.inventory.*"| Q_INV["orderflow.inventory.command.queue<br/>(manual ACK)"]
    EX -->|"order.command.payment.*"| Q_PAY["orderflow.payment.command.queue<br/>(manual ACK)"]
    EX -->|"notification.#<br/>payment.event.*"| Q_NOTIF["orderflow.notification.event.queue<br/>(manual ACK)"]

    Q_ORD -->|"nack / terminal failure"| DLX["orderflow.dlx.exchange<br/>(topic, durable)"]
    Q_INV -->|"nack / terminal failure"| DLX
    Q_PAY -->|"nack / terminal failure"| DLX
    Q_NOTIF -->|"nack / terminal failure"| DLX

    DLX -->|"orderflow.order.saga.dlq"| DLQ_ORD["orderflow.order.saga.dlq"]
    DLX -->|"orderflow.inventory.command.dlq"| DLQ_INV["orderflow.inventory.command.dlq"]
    DLX -->|"orderflow.payment.command.dlq"| DLQ_PAY["orderflow.payment.command.dlq"]
    DLX -->|"orderflow.notification.event.dlq"| DLQ_NOTIF["orderflow.notification.event.dlq"]
```

## Least-Privilege Broker Security

Each messaging microservice connects to vhost `orderflow` with its own scoped RabbitMQ account provisioned by `infrastructure/rabbitmq/setup-least-privilege.ps1`:

- `orderflow_order_mq`: configures/writes `orderflow.(events|dlx).exchange` and `orderflow.order.*`; reads `orderflow.order.*` and `orderflow.(events|dlx).exchange`.
- `orderflow_inventory_mq`: configures/writes `orderflow.(events|dlx).exchange` and `orderflow.inventory.*`; reads `orderflow.inventory.*` and `orderflow.(events|dlx).exchange`.
- `orderflow_payment_mq`: configures/writes `orderflow.(events|dlx).exchange` and `orderflow.payment.*`; reads `orderflow.payment.*` and `orderflow.(events|dlx).exchange`.
- `orderflow_notification_mq`: configures/writes `orderflow.(events|dlx).exchange` and `orderflow.notification.*`; reads `orderflow.notification.*` and `orderflow.(events|dlx).exchange`.

When `orderflow.messaging.declare-all-queues=false` (active in `dev`), `OrderFlowMessagingAutoConfiguration` restricts queue/DLQ bean declaration to each service's own queue (`orderflow.messaging.service-name`).
