-- Phase 5: Support confirmation reversal on partial/failed order confirmation compensation

ALTER TABLE stock_reservations
    ADD COLUMN IF NOT EXISTS reversed_at TIMESTAMPTZ;

ALTER TABLE stock_reservations DROP CONSTRAINT IF EXISTS chk_stock_reservations_status;
ALTER TABLE stock_reservations ADD CONSTRAINT chk_stock_reservations_status CHECK (
    status IN ('RESERVED', 'CONFIRMED', 'RELEASED', 'EXPIRED', 'REVERSED')
);

ALTER TABLE stock_movements DROP CONSTRAINT IF EXISTS chk_stock_movements_type;
ALTER TABLE stock_movements ADD CONSTRAINT chk_stock_movements_type CHECK (
    movement_type IN (
        'RECEIVE', 'ADJUSTMENT_IN', 'ADJUSTMENT_OUT', 'TRANSFER_OUT', 'TRANSFER_IN',
        'RESERVE', 'CONFIRM', 'RELEASE', 'EXPIRE', 'CONFIRM_REVERSAL'
    )
);
