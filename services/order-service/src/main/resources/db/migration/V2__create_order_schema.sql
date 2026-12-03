-- Phase 4: Enterprise Order Processing, Customer Catalog, Immutable Snapshots, Status Timeline & Operation Intents

CREATE TABLE IF NOT EXISTS customers (
    id UUID PRIMARY KEY,
    customer_code VARCHAR(64) NOT NULL,
    full_name VARCHAR(150) NOT NULL,
    email VARCHAR(255) NOT NULL,
    phone VARCHAR(40),
    company_name VARCHAR(200),
    shipping_address VARCHAR(500),
    billing_address VARCHAR(500),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_customers_code UNIQUE (customer_code),
    CONSTRAINT uk_customers_email UNIQUE (email)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_customers_code_lower ON customers (LOWER(customer_code));
CREATE UNIQUE INDEX IF NOT EXISTS idx_customers_email_lower ON customers (LOWER(email));
CREATE INDEX IF NOT EXISTS idx_customers_active ON customers (active);

CREATE TABLE IF NOT EXISTS orders (
    id UUID PRIMARY KEY,
    order_number VARCHAR(64) NOT NULL,
    customer_id UUID NOT NULL,
    warehouse_id UUID NOT NULL,
    warehouse_code VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
    subtotal_amount NUMERIC(19, 4) NOT NULL,
    tax_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    shipping_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    total_amount NUMERIC(19, 4) NOT NULL,
    failure_reason VARCHAR(1000),
    cancellation_reason VARCHAR(500),
    notes VARCHAR(1000),
    reservation_expires_at TIMESTAMPTZ,
    created_by_user_id VARCHAR(64),
    created_by_email VARCHAR(255),
    correlation_id VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_orders_number UNIQUE (order_number),
    CONSTRAINT fk_orders_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
    CONSTRAINT chk_orders_status CHECK (status IN (
        'CREATED',
        'INVENTORY_PENDING',
        'INVENTORY_RESERVED',
        'INVENTORY_FAILED',
        'AWAITING_PAYMENT',
        'CANCELLATION_PENDING',
        'CANCELLED',
        'EXPIRED'
    )),
    CONSTRAINT chk_orders_subtotal_nonneg CHECK (subtotal_amount >= 0),
    CONSTRAINT chk_orders_tax_nonneg CHECK (tax_amount >= 0),
    CONSTRAINT chk_orders_shipping_nonneg CHECK (shipping_amount >= 0),
    CONSTRAINT chk_orders_total_nonneg CHECK (total_amount >= 0),
    CONSTRAINT chk_orders_total_invariant CHECK (total_amount = subtotal_amount + tax_amount + shipping_amount)
);

CREATE INDEX IF NOT EXISTS idx_orders_customer_created ON orders (customer_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_orders_status_created ON orders (status, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_orders_warehouse ON orders (warehouse_id);
CREATE INDEX IF NOT EXISTS idx_orders_res_expires ON orders (reservation_expires_at);

CREATE TABLE IF NOT EXISTS order_items (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    line_number INTEGER NOT NULL,
    product_id UUID NOT NULL,
    warehouse_id UUID NOT NULL,
    warehouse_code VARCHAR(64) NOT NULL,
    sku_snapshot VARCHAR(64) NOT NULL,
    product_name_snapshot VARCHAR(200) NOT NULL,
    unit_price_snapshot NUMERIC(19, 4) NOT NULL,
    currency_snapshot VARCHAR(3) NOT NULL DEFAULT 'USD',
    quantity INTEGER NOT NULL,
    line_total_amount NUMERIC(19, 4) NOT NULL,
    reservation_idempotency_key VARCHAR(128) NOT NULL,
    reservation_id UUID,
    reservation_status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    reservation_expires_at TIMESTAMPTZ,
    failure_reason VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_order_items_line UNIQUE (order_id, line_number),
    CONSTRAINT uk_order_items_product_wh UNIQUE (order_id, product_id, warehouse_id),
    CONSTRAINT uk_order_items_res_idem_key UNIQUE (reservation_idempotency_key),
    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT chk_order_items_line_pos CHECK (line_number > 0),
    CONSTRAINT chk_order_items_qty_pos CHECK (quantity > 0),
    CONSTRAINT chk_order_items_unit_price_nonneg CHECK (unit_price_snapshot >= 0),
    CONSTRAINT chk_order_items_line_total_nonneg CHECK (line_total_amount >= 0),
    CONSTRAINT chk_order_items_res_status CHECK (reservation_status IN (
        'PENDING',
        'RESERVED',
        'RELEASE_PENDING',
        'RELEASED',
        'FAILED',
        'EXPIRED'
    ))
);

CREATE INDEX IF NOT EXISTS idx_order_items_order ON order_items (order_id, line_number ASC);
CREATE INDEX IF NOT EXISTS idx_order_items_reservation ON order_items (reservation_id);
CREATE INDEX IF NOT EXISTS idx_order_items_res_status ON order_items (reservation_status);

CREATE TABLE IF NOT EXISTS order_status_history (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL,
    reason VARCHAR(1000),
    actor_user_id VARCHAR(64),
    actor_email VARCHAR(255),
    correlation_id VARCHAR(128),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_order_history_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT chk_order_history_to_status CHECK (to_status IN (
        'CREATED',
        'INVENTORY_PENDING',
        'INVENTORY_RESERVED',
        'INVENTORY_FAILED',
        'AWAITING_PAYMENT',
        'CANCELLATION_PENDING',
        'CANCELLED',
        'EXPIRED'
    ))
);

CREATE INDEX IF NOT EXISTS idx_order_history_order_time ON order_status_history (order_id, occurred_at ASC);

CREATE TABLE IF NOT EXISTS order_idempotency_keys (
    id UUID PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    order_id UUID NOT NULL,
    created_by_user_id VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_order_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_order_idem_order FOREIGN KEY (order_id) REFERENCES orders (id)
);

CREATE INDEX IF NOT EXISTS idx_order_idem_order ON order_idempotency_keys (order_id);

CREATE TABLE IF NOT EXISTS order_operation_intents (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    order_item_id UUID,
    operation_type VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    target_product_id UUID,
    target_warehouse_id UUID,
    target_reservation_id UUID,
    requested_quantity INTEGER,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    max_attempts INTEGER NOT NULL DEFAULT 5,
    next_retry_at TIMESTAMPTZ,
    last_http_status INTEGER,
    last_error_code VARCHAR(64),
    last_error_message VARCHAR(1000),
    correlation_id VARCHAR(128),
    locked_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_order_intent_idem_key UNIQUE (idempotency_key),
    CONSTRAINT fk_order_intents_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_order_intents_item FOREIGN KEY (order_item_id) REFERENCES order_items (id),
    CONSTRAINT chk_order_intents_type CHECK (operation_type IN ('RESERVE_ITEM', 'RELEASE_ITEM', 'RECONCILE_EXPIRY')),
    CONSTRAINT chk_order_intents_status CHECK (status IN (
        'PENDING',
        'IN_PROGRESS',
        'SUCCEEDED',
        'FAILED_RETRYABLE',
        'FAILED_TERMINAL',
        'COMPENSATED'
    )),
    CONSTRAINT chk_order_intents_attempts_nonneg CHECK (attempt_count >= 0),
    CONSTRAINT chk_order_intents_max_attempts_pos CHECK (max_attempts > 0)
);

CREATE INDEX IF NOT EXISTS idx_order_intents_order ON order_operation_intents (order_id, created_at ASC);
CREATE INDEX IF NOT EXISTS idx_order_intents_status_retry ON order_operation_intents (status, next_retry_at);
