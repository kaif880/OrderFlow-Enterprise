-- Phase 6: Event-Driven Notifications, Delivery Audit, Outbox & Idempotent Inbox

CREATE TABLE IF NOT EXISTS notifications (
    id UUID PRIMARY KEY,
    notification_number VARCHAR(64) NOT NULL,
    event_id UUID NOT NULL,
    saga_id UUID,
    order_id UUID NOT NULL,
    order_number VARCHAR(64) NOT NULL,
    payment_id UUID,
    recipient_user_id VARCHAR(64),
    recipient_email VARCHAR(255) NOT NULL,
    notification_type VARCHAR(48) NOT NULL,
    channel VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    severity VARCHAR(24) NOT NULL DEFAULT 'INFO',
    subject VARCHAR(255) NOT NULL,
    message_body VARCHAR(2000) NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    delivered_at TIMESTAMPTZ,
    read_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_notifications_number UNIQUE (notification_number),
    CONSTRAINT uk_notifications_event_id UNIQUE (event_id),
    CONSTRAINT chk_notifications_type CHECK (notification_type IN (
        'ORDER_CONFIRMED', 'PAYMENT_FAILED', 'ORDER_CANCELLED', 'PAYMENT_REFUNDED', 'SAGA_RECOVERY_ALERT'
    )),
    CONSTRAINT chk_notifications_channel CHECK (channel IN ('IN_APP', 'SIMULATED_EMAIL')),
    CONSTRAINT chk_notifications_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_notifications_order ON notifications (order_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_notifications_recipient ON notifications (recipient_email, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_notifications_status ON notifications (status, created_at DESC);

CREATE TABLE IF NOT EXISTS notification_delivery_attempts (
    id UUID PRIMARY KEY,
    notification_id UUID NOT NULL,
    provider_name VARCHAR(64) NOT NULL,
    channel VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    provider_message_ref VARCHAR(128),
    error_message VARCHAR(1000),
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_notif_attempts_notif FOREIGN KEY (notification_id) REFERENCES notifications (id)
);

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
    CONSTRAINT uk_notif_outbox_event_id UNIQUE (event_id),
    CONSTRAINT chk_notif_outbox_status CHECK (status IN ('PENDING', 'IN_PROGRESS', 'PUBLISHED', 'FAILED_RETRYABLE', 'FAILED_TERMINAL'))
);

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
    CONSTRAINT uk_notif_inbox_event_id UNIQUE (event_id),
    CONSTRAINT chk_notif_inbox_status CHECK (status IN ('PROCESSING', 'PROCESSED', 'FAILED_RETRYABLE', 'DEAD_LETTERED'))
);
