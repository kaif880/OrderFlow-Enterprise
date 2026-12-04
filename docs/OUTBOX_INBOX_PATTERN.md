# OrderFlow Enterprise — Transactional Outbox & Idempotent Inbox Pattern

## Transactional Outbox (`outbox_events`)

Every service (`order-service`, `inventory-service`, `payment-service`) owns its own `outbox_events` table. Business state changes and `OutboxEventRecorder.record(...)` execute inside the **same local PostgreSQL ACID transaction** — no remote RabbitMQ calls happen while holding database row locks.

```mermaid
flowchart LR
    TX["Local ACID Transaction<br/>1. Mutate domain tables<br/>2. INSERT outbox_events (PENDING)"] --> POLLER["OutboxPublisherService<br/>FOR UPDATE SKIP LOCKED<br/>Lease: IN_PROGRESS + locked_until"]
    POLLER -->|"RabbitTemplate + Publisher Confirms<br/>+ Mandatory Returns"| RMQ["RabbitMQ orderflow.events.exchange"]
    RMQ -->|"ACK"| PUB["Mark PUBLISHED"]
    RMQ -->|"NACK / Unroutable"| RETRY["FAILED_RETRYABLE + Exponential Backoff<br/>or FAILED_TERMINAL"]
```

### Multi-Instance Safety
`OutboxPublisherService` claims due rows (`PENDING`, `FAILED_RETRYABLE` with `next_retry_at <= NOW()`, or expired `IN_PROGRESS` leases) using PostgreSQL `FOR UPDATE SKIP LOCKED`, transitions them to `IN_PROGRESS` with `locked_until`, releases the DB connection, publishes to RabbitMQ awaiting publisher confirm + mandatory return check, and marks `PUBLISHED` or schedules bounded retry.

## Idempotent Inbox (`inbox_events`)

Every consumer (`OrderSagaRabbitListener`, `InventoryCommandListener`, `PaymentCommandListener`, `NotificationEventListener`) delegates to `InboxMessageProcessor` (`libs/common-web`) with **manual AMQP acknowledgements** (`AcknowledgeMode.MANUAL`):
1. Inserts `inbox_events` row with `UNIQUE(event_id)` (`status = PROCESSING`).
2. If `event_id` already exists with `status = PROCESSED`, the duplicate delivery is acknowledged (`basicAck`) and ignored idempotently without re-mutating domain state.
3. Inner domain calls that catch `BusinessException` (`InventoryCommandListener` reserve/confirm/release, `PaymentCommandListener` refund compensation) run inside `PROPAGATION_REQUIRES_NEW` so domain rejections never poison the outer inbox/outbox transaction as `rollbackOnly`.
4. Unparseable JSON or exhausted retries (`attempt_count >= consumer_max_retries`) are `basicNack(..., requeue=false)` routed to `orderflow.dlx.exchange` -> service DLQ and recorded as `DEAD_LETTER` in `inbox_events`.
