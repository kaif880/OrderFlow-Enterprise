-- Phase 5: Enterprise Payment Processing, Idempotency Keys, Operation Attempts, Immutable Transactions & Refunds

CREATE TABLE IF NOT EXISTS payments (
    id UUID PRIMARY KEY,
    payment_number VARCHAR(64) NOT NULL,
    order_id UUID NOT NULL,
    order_number VARCHAR(64) NOT NULL,
    customer_id UUID NOT NULL,
    customer_code VARCHAR(64),
    customer_email VARCHAR(255),
    status VARCHAR(32) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
    amount NUMERIC(19, 4) NOT NULL,
    authorized_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    captured_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    refunded_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    payment_method_label VARCHAR(64) NOT NULL DEFAULT 'SIMULATED_CARD',
    payment_token_ref VARCHAR(64) NOT NULL,
    provider_name VARCHAR(64) NOT NULL DEFAULT 'ORDERFLOW_SIM_GATEWAY',
    provider_authorization_ref VARCHAR(128),
    provider_capture_ref VARCHAR(128),
    order_sync_status VARCHAR(32) NOT NULL DEFAULT 'NONE',
    simulation_scenario VARCHAR(40) NOT NULL DEFAULT 'SUCCESS',
    failure_code VARCHAR(64),
    failure_reason VARCHAR(1000),
    created_by_user_id VARCHAR(64),
    created_by_email VARCHAR(255),
    correlation_id VARCHAR(128),
    authorized_at TIMESTAMPTZ,
    captured_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_payments_number UNIQUE (payment_number),
    CONSTRAINT chk_payments_status CHECK (status IN (
        'PENDING',
        'AUTHORIZED',
        'CAPTURED',
        'FAILED',
        'CANCELLED',
        'VOIDED',
        'PARTIALLY_REFUNDED',
        'REFUNDED'
    )),
    CONSTRAINT chk_payments_order_sync CHECK (order_sync_status IN (
        'NONE',
        'LOCKED',
        'CONFIRM_PENDING',
        'SYNCHRONIZED',
        'COMPENSATION_PENDING',
        'COMPENSATED',
        'SYNC_FAILED'
    )),
    CONSTRAINT chk_payments_amount_pos CHECK (amount > 0),
    CONSTRAINT chk_payments_authorized_bounds CHECK (authorized_amount >= 0 AND authorized_amount <= amount),
    CONSTRAINT chk_payments_captured_bounds CHECK (captured_amount >= 0 AND captured_amount <= amount),
    CONSTRAINT chk_payments_refunded_bounds CHECK (refunded_amount >= 0 AND refunded_amount <= captured_amount)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_payments_active_order
    ON payments (order_id)
    WHERE status IN ('PENDING', 'AUTHORIZED', 'CAPTURED', 'PARTIALLY_REFUNDED');

CREATE INDEX IF NOT EXISTS idx_payments_order_created ON payments (order_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_payments_status_created ON payments (status, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_payments_customer_created ON payments (customer_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_payments_sync_updated ON payments (order_sync_status, updated_at);

CREATE TABLE IF NOT EXISTS payment_attempts (
    id UUID PRIMARY KEY,
    payment_id UUID NOT NULL,
    refund_id UUID,
    operation_type VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    provider_request_key VARCHAR(128) NOT NULL,
    simulation_scenario VARCHAR(40),
    requested_amount NUMERIC(19, 4) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    max_attempts INTEGER NOT NULL DEFAULT 5,
    next_retry_at TIMESTAMPTZ,
    provider_response_code VARCHAR(64),
    provider_transaction_ref VARCHAR(128),
    error_code VARCHAR(64),
    error_message VARCHAR(1000),
    correlation_id VARCHAR(128),
    locked_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_payment_attempts_idem_key UNIQUE (idempotency_key),
    CONSTRAINT uk_payment_attempts_provider_key UNIQUE (provider_request_key),
    CONSTRAINT fk_payment_attempts_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT chk_payment_attempts_type CHECK (operation_type IN (
        'AUTHORIZE',
        'AUTHORIZE_AND_CAPTURE',
        'CAPTURE',
        'VOID',
        'CANCEL',
        'REFUND',
        'ORDER_CONFIRM',
        'COMPENSATING_REFUND'
    )),
    CONSTRAINT chk_payment_attempts_status CHECK (status IN (
        'PENDING',
        'IN_PROGRESS',
        'SUCCEEDED',
        'FAILED_RETRYABLE',
        'FAILED_TERMINAL',
        'COMPENSATED'
    )),
    CONSTRAINT chk_payment_attempts_amount_nonneg CHECK (requested_amount >= 0),
    CONSTRAINT chk_payment_attempts_count_nonneg CHECK (attempt_count >= 0),
    CONSTRAINT chk_payment_attempts_max_pos CHECK (max_attempts > 0)
);

CREATE INDEX IF NOT EXISTS idx_payment_attempts_payment ON payment_attempts (payment_id, created_at ASC);
CREATE INDEX IF NOT EXISTS idx_payment_attempts_status_retry ON payment_attempts (status, next_retry_at);

CREATE TABLE IF NOT EXISTS payment_transactions (
    id UUID PRIMARY KEY,
    transaction_reference VARCHAR(96) NOT NULL,
    payment_id UUID NOT NULL,
    order_id UUID NOT NULL,
    refund_id UUID,
    transaction_type VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
    idempotency_key VARCHAR(128) NOT NULL,
    provider_transaction_ref VARCHAR(128),
    provider_response_code VARCHAR(64),
    failure_reason VARCHAR(1000),
    actor_user_id VARCHAR(64),
    actor_email VARCHAR(255),
    correlation_id VARCHAR(128),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_payment_tx_ref UNIQUE (transaction_reference),
    CONSTRAINT fk_payment_tx_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT chk_payment_tx_type CHECK (transaction_type IN (
        'AUTHORIZATION',
        'CAPTURE',
        'VOID',
        'CANCELLATION',
        'REFUND',
        'COMPENSATION_REFUND'
    )),
    CONSTRAINT chk_payment_tx_status CHECK (status IN ('SUCCEEDED', 'FAILED')),
    CONSTRAINT chk_payment_tx_amount_nonneg CHECK (amount >= 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_payment_tx_type_idem_succeeded
    ON payment_transactions (payment_id, transaction_type, idempotency_key)
    WHERE status = 'SUCCEEDED';

CREATE INDEX IF NOT EXISTS idx_payment_tx_payment_time ON payment_transactions (payment_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_payment_tx_order_time ON payment_transactions (order_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_payment_tx_type_status ON payment_transactions (transaction_type, status, occurred_at DESC);

CREATE TABLE IF NOT EXISTS refunds (
    id UUID PRIMARY KEY,
    refund_number VARCHAR(64) NOT NULL,
    payment_id UUID NOT NULL,
    order_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    refund_type VARCHAR(32) NOT NULL,
    amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
    reason VARCHAR(500) NOT NULL,
    provider_refund_ref VARCHAR(128),
    failure_code VARCHAR(64),
    failure_reason VARCHAR(1000),
    requested_by_user_id VARCHAR(64),
    requested_by_email VARCHAR(255),
    correlation_id VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_refunds_number UNIQUE (refund_number),
    CONSTRAINT uk_refunds_idem_key UNIQUE (idempotency_key),
    CONSTRAINT fk_refunds_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT chk_refunds_status CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    CONSTRAINT chk_refunds_type CHECK (refund_type IN ('PARTIAL', 'FULL', 'COMPENSATION')),
    CONSTRAINT chk_refunds_amount_pos CHECK (amount > 0)
);

CREATE INDEX IF NOT EXISTS idx_refunds_payment_created ON refunds (payment_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_refunds_order_created ON refunds (order_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_refunds_status_created ON refunds (status, created_at DESC);

CREATE TABLE IF NOT EXISTS payment_idempotency_keys (
    id UUID PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL,
    operation_scope VARCHAR(32) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    payment_id UUID NOT NULL,
    refund_id UUID,
    created_by_user_id VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_payment_idem_key UNIQUE (idempotency_key),
    CONSTRAINT fk_payment_idem_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT chk_payment_idem_scope CHECK (operation_scope IN ('CREATE_PAYMENT', 'CAPTURE_PAYMENT', 'REFUND_PAYMENT'))
);

CREATE INDEX IF NOT EXISTS idx_payment_idem_payment ON payment_idempotency_keys (payment_id);

CREATE TABLE IF NOT EXISTS payment_status_history (
    id UUID PRIMARY KEY,
    payment_id UUID NOT NULL,
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL,
    reason VARCHAR(1000),
    actor_user_id VARCHAR(64),
    actor_email VARCHAR(255),
    correlation_id VARCHAR(128),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_payment_history_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT chk_payment_history_to_status CHECK (to_status IN (
        'PENDING',
        'AUTHORIZED',
        'CAPTURED',
        'FAILED',
        'CANCELLED',
        'VOIDED',
        'PARTIALLY_REFUNDED',
        'REFUNDED'
    ))
);

CREATE INDEX IF NOT EXISTS idx_payment_history_payment_time ON payment_status_history (payment_id, occurred_at ASC);
