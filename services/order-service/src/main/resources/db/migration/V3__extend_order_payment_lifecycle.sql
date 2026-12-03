-- Phase 5: Extend orders lifecycle with payment processing, confirmation, and compensation states

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS payment_id UUID,
    ADD COLUMN IF NOT EXISTS payment_status VARCHAR(32),
    ADD COLUMN IF NOT EXISTS paid_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    ADD COLUMN IF NOT EXISTS refunded_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    ADD COLUMN IF NOT EXISTS payment_updated_at TIMESTAMPTZ;

ALTER TABLE orders DROP CONSTRAINT IF EXISTS chk_orders_paid_nonneg;
ALTER TABLE orders ADD CONSTRAINT chk_orders_paid_nonneg CHECK (paid_amount >= 0);

ALTER TABLE orders DROP CONSTRAINT IF EXISTS chk_orders_refunded_nonneg;
ALTER TABLE orders ADD CONSTRAINT chk_orders_refunded_nonneg CHECK (refunded_amount >= 0 AND refunded_amount <= paid_amount);

CREATE INDEX IF NOT EXISTS idx_orders_payment_id ON orders (payment_id);

ALTER TABLE orders DROP CONSTRAINT IF EXISTS chk_orders_status;
ALTER TABLE orders ADD CONSTRAINT chk_orders_status CHECK (status IN (
    'CREATED',
    'INVENTORY_PENDING',
    'INVENTORY_RESERVED',
    'INVENTORY_FAILED',
    'AWAITING_PAYMENT',
    'PAYMENT_PENDING',
    'PAYMENT_AUTHORIZED',
    'PAYMENT_FAILED',
    'PAYMENT_CONFIRMING_INVENTORY',
    'CONFIRMED',
    'COMPENSATION_REQUIRED',
    'CANCELLATION_PENDING',
    'CANCELLED',
    'EXPIRED'
));

ALTER TABLE order_status_history DROP CONSTRAINT IF EXISTS chk_order_history_to_status;
ALTER TABLE order_status_history ADD CONSTRAINT chk_order_history_to_status CHECK (to_status IN (
    'CREATED',
    'INVENTORY_PENDING',
    'INVENTORY_RESERVED',
    'INVENTORY_FAILED',
    'AWAITING_PAYMENT',
    'PAYMENT_PENDING',
    'PAYMENT_AUTHORIZED',
    'PAYMENT_FAILED',
    'PAYMENT_CONFIRMING_INVENTORY',
    'CONFIRMED',
    'COMPENSATION_REQUIRED',
    'CANCELLATION_PENDING',
    'CANCELLED',
    'EXPIRED'
));

ALTER TABLE order_items DROP CONSTRAINT IF EXISTS chk_order_items_res_status;
ALTER TABLE order_items ADD CONSTRAINT chk_order_items_res_status CHECK (reservation_status IN (
    'PENDING',
    'RESERVED',
    'RELEASE_PENDING',
    'RELEASED',
    'CONFIRMED',
    'REVERSED',
    'FAILED',
    'EXPIRED'
));

ALTER TABLE order_operation_intents DROP CONSTRAINT IF EXISTS chk_order_intents_type;
ALTER TABLE order_operation_intents ADD CONSTRAINT chk_order_intents_type CHECK (operation_type IN (
    'RESERVE_ITEM',
    'RELEASE_ITEM',
    'RECONCILE_EXPIRY',
    'CONFIRM_ITEM',
    'REVERSE_CONFIRMATION'
));
