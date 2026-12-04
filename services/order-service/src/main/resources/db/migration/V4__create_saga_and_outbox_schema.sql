-- Phase 6: Persistent Saga Orchestration, Transactional Outbox & Idempotent Inbox (Order Service)

CREATE TABLE IF NOT EXISTS saga_instances (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    order_number VARCHAR(64) NOT NULL,
    saga_type VARCHAR(40) NOT NULL,
    current_state VARCHAR(48) NOT NULL,
    status VARCHAR(32) NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    current_step VARCHAR(64),
    failure_reason VARCHAR(1000),
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_saga_type CHECK (saga_type IN ('ORDER_FULFILLMENT', 'ORDER_CANCELLATION')),
    CONSTRAINT chk_saga_status CHECK (status IN ('STARTED', 'IN_PROGRESS', 'COMPENSATING', 'COMPLETED', 'COMPENSATED', 'FAILED'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_saga_active_order
    ON saga_instances (order_id)
    WHERE status IN ('STARTED', 'IN_PROGRESS', 'COMPENSATING');

CREATE INDEX IF NOT EXISTS idx_saga_order_started ON saga_instances (order_id, started_at DESC);
CREATE INDEX IF NOT EXISTS idx_saga_status_updated ON saga_instances (status, updated_at DESC);

CREATE TABLE IF NOT EXISTS saga_steps (
    id UUID PRIMARY KEY,
    saga_id UUID NOT NULL,
    step_name VARCHAR(64) NOT NULL,
    step_order INTEGER NOT NULL,
    command_event_id UUID,
    idempotency_key VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL,
    request_payload TEXT,
    response_payload TEXT,
    error_message VARCHAR(1000),
    attempt_count INTEGER NOT NULL DEFAULT 0,
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_saga_steps_saga FOREIGN KEY (saga_id) REFERENCES saga_instances (id),
    CONSTRAINT uk_saga_steps_idem UNIQUE (idempotency_key),
    CONSTRAINT chk_saga_steps_status CHECK (status IN (
        'PENDING', 'DISPATCHED', 'SUCCEEDED', 'FAILED', 'COMPENSATING', 'COMPENSATED', 'SKIPPED'
    ))
);

CREATE INDEX IF NOT EXISTS idx_saga_steps_saga_order ON saga_steps (saga_id, step_order ASC);

CREATE TABLE IF NOT EXISTS saga_history (
    id UUID PRIMARY KEY,
    saga_id UUID NOT NULL,
    from_state VARCHAR(48),
    to_state VARCHAR(48) NOT NULL,
    event_id UUID,
    event_type VARCHAR(128),
    reason VARCHAR(1000),
    actor_email VARCHAR(255),
    correlation_id VARCHAR(128),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_saga_history_saga FOREIGN KEY (saga_id) REFERENCES saga_instances (id)
);

CREATE INDEX IF NOT EXISTS idx_saga_history_saga_time ON saga_history (saga_id, occurred_at ASC);

CREATE TABLE IF NOT EXISTS saga_compensations (
    id UUID PRIMARY KEY,
    saga_id UUID NOT NULL,
    step_name VARCHAR(64) NOT NULL,
    compensation_type VARCHAR(48) NOT NULL,
    target_service VARCHAR(48) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    max_attempts INTEGER NOT NULL DEFAULT 5,
    next_retry_at TIMESTAMPTZ,
    last_error VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_saga_comp_saga FOREIGN KEY (saga_id) REFERENCES saga_instances (id),
    CONSTRAINT uk_saga_comp_idem UNIQUE (idempotency_key),
    CONSTRAINT chk_saga_comp_type CHECK (compensation_type IN (
        'RELEASE_INVENTORY', 'REVERSE_INVENTORY_CONFIRMATION', 'REFUND_PAYMENT', 'VOID_PAYMENT'
    )),
    CONSTRAINT chk_saga_comp_status CHECK (status IN (
        'PENDING', 'DISPATCHED', 'SUCCEEDED', 'FAILED_RETRYABLE', 'FAILED_TERMINAL'
    ))
);

CREATE INDEX IF NOT EXISTS idx_saga_comp_saga ON saga_compensations (saga_id, created_at ASC);
CREATE INDEX IF NOT EXISTS idx_saga_comp_status_retry ON saga_compensations (status, next_retry_at);

CREATE TABLE IF NOT EXISTS outbox_events (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    event_type VARCHAR(128) NOT NULL,
    schema_version INTEGER NOT NULL DEFAULT 1,
    exchange_name VARCHAR(128) NOT NULL,
    routing_key VARCHAR(128) NOT NULL,
    saga_id UUID,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id VARCHAR(128) NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    causation_id VARCHAR(128),
    producer VARCHAR(64) NOT NULL,
    payload_json TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    max_attempts INTEGER NOT NULL DEFAULT 5,
    next_retry_at TIMESTAMPTZ,
    locked_until TIMESTAMPTZ,
    last_error VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    published_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_orders_outbox_event_id UNIQUE (event_id),
    CONSTRAINT chk_orders_outbox_status CHECK (status IN ('PENDING', 'IN_PROGRESS', 'PUBLISHED', 'FAILED_RETRYABLE', 'FAILED_TERMINAL'))
);

CREATE INDEX IF NOT EXISTS idx_orders_outbox_due ON outbox_events (status, next_retry_at, created_at);
CREATE INDEX IF NOT EXISTS idx_orders_outbox_saga ON outbox_events (saga_id, created_at ASC);

CREATE TABLE IF NOT EXISTS inbox_events (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    event_type VARCHAR(128) NOT NULL,
    consumer_name VARCHAR(64) NOT NULL,
    saga_id UUID,
    aggregate_id VARCHAR(128),
    correlation_id VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 1,
    max_attempts INTEGER NOT NULL DEFAULT 3,
    payload_json TEXT NOT NULL,
    last_error VARCHAR(1000),
    received_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    processed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_orders_inbox_event_id UNIQUE (event_id),
    CONSTRAINT chk_orders_inbox_status CHECK (status IN ('PROCESSING', 'PROCESSED', 'FAILED_RETRYABLE', 'DEAD_LETTERED'))
);

CREATE INDEX IF NOT EXISTS idx_orders_inbox_saga ON inbox_events (saga_id, received_at ASC);
CREATE INDEX IF NOT EXISTS idx_orders_inbox_status ON inbox_events (status, received_at DESC);
