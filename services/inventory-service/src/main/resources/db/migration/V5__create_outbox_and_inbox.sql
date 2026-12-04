-- Phase 6: Transactional Outbox & Idempotent Inbox (Inventory Service)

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
    CONSTRAINT uk_inv_outbox_event_id UNIQUE (event_id),
    CONSTRAINT chk_inv_outbox_status CHECK (status IN ('PENDING', 'IN_PROGRESS', 'PUBLISHED', 'FAILED_RETRYABLE', 'FAILED_TERMINAL'))
);

CREATE INDEX IF NOT EXISTS idx_inv_outbox_due ON outbox_events (status, next_retry_at, created_at);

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
    CONSTRAINT uk_inv_inbox_event_id UNIQUE (event_id),
    CONSTRAINT chk_inv_inbox_status CHECK (status IN ('PROCESSING', 'PROCESSED', 'FAILED_RETRYABLE', 'DEAD_LETTERED'))
);
