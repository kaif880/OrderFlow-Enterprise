-- Phase 3: Multi-Warehouse Inventory, Catalog, Movements & Concurrent Reservation Schema

CREATE TABLE IF NOT EXISTS product_categories (
    id UUID PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(500),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_product_categories_code UNIQUE (code),
    CONSTRAINT uk_product_categories_name UNIQUE (name)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_product_categories_code_lower ON product_categories (LOWER(code));
CREATE INDEX IF NOT EXISTS idx_product_categories_active ON product_categories (active);

CREATE TABLE IF NOT EXISTS products (
    id UUID PRIMARY KEY,
    sku VARCHAR(64) NOT NULL,
    name VARCHAR(200) NOT NULL,
    description VARCHAR(2000),
    category_id UUID NOT NULL,
    unit_price NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
    reorder_threshold INTEGER NOT NULL DEFAULT 10,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_products_sku UNIQUE (sku),
    CONSTRAINT fk_products_category FOREIGN KEY (category_id) REFERENCES product_categories (id),
    CONSTRAINT chk_products_unit_price_nonneg CHECK (unit_price >= 0),
    CONSTRAINT chk_products_reorder_threshold_nonneg CHECK (reorder_threshold >= 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_products_sku_lower ON products (LOWER(sku));
CREATE INDEX IF NOT EXISTS idx_products_category_id ON products (category_id);
CREATE INDEX IF NOT EXISTS idx_products_active ON products (active);
CREATE INDEX IF NOT EXISTS idx_products_name ON products (name);

CREATE TABLE IF NOT EXISTS warehouses (
    id UUID PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(200) NOT NULL,
    region VARCHAR(100) NOT NULL,
    city VARCHAR(120) NOT NULL,
    country VARCHAR(100) NOT NULL,
    address VARCHAR(300),
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    capacity_units INTEGER,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_warehouses_code UNIQUE (code),
    CONSTRAINT chk_warehouses_status CHECK (status IN ('ACTIVE', 'MAINTENANCE', 'INACTIVE')),
    CONSTRAINT chk_warehouses_capacity_positive CHECK (capacity_units IS NULL OR capacity_units > 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_warehouses_code_lower ON warehouses (LOWER(code));
CREATE INDEX IF NOT EXISTS idx_warehouses_status ON warehouses (status);
CREATE INDEX IF NOT EXISTS idx_warehouses_region ON warehouses (region);

CREATE TABLE IF NOT EXISTS inventory_stock (
    id UUID PRIMARY KEY,
    product_id UUID NOT NULL,
    warehouse_id UUID NOT NULL,
    on_hand_quantity INTEGER NOT NULL DEFAULT 0,
    reserved_quantity INTEGER NOT NULL DEFAULT 0,
    available_quantity INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_inventory_stock_product_warehouse UNIQUE (product_id, warehouse_id),
    CONSTRAINT fk_inventory_stock_product FOREIGN KEY (product_id) REFERENCES products (id),
    CONSTRAINT fk_inventory_stock_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouses (id),
    CONSTRAINT chk_inventory_on_hand_nonneg CHECK (on_hand_quantity >= 0),
    CONSTRAINT chk_inventory_reserved_nonneg CHECK (reserved_quantity >= 0),
    CONSTRAINT chk_inventory_available_nonneg CHECK (available_quantity >= 0),
    CONSTRAINT chk_inventory_reserved_lte_on_hand CHECK (reserved_quantity <= on_hand_quantity),
    CONSTRAINT chk_inventory_available_invariant CHECK (available_quantity = on_hand_quantity - reserved_quantity)
);

CREATE INDEX IF NOT EXISTS idx_inventory_stock_warehouse ON inventory_stock (warehouse_id);
CREATE INDEX IF NOT EXISTS idx_inventory_stock_product ON inventory_stock (product_id);
CREATE INDEX IF NOT EXISTS idx_inventory_stock_available ON inventory_stock (available_quantity);

CREATE TABLE IF NOT EXISTS stock_reservations (
    id UUID PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    order_reference VARCHAR(128),
    product_id UUID NOT NULL,
    warehouse_id UUID NOT NULL,
    quantity INTEGER NOT NULL,
    status VARCHAR(32) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    confirmed_at TIMESTAMPTZ,
    released_at TIMESTAMPTZ,
    expired_at TIMESTAMPTZ,
    created_by VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_stock_reservations_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_stock_reservations_product FOREIGN KEY (product_id) REFERENCES products (id),
    CONSTRAINT fk_stock_reservations_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouses (id),
    CONSTRAINT chk_stock_reservations_quantity_pos CHECK (quantity > 0),
    CONSTRAINT chk_stock_reservations_status CHECK (status IN ('RESERVED', 'CONFIRMED', 'RELEASED', 'EXPIRED'))
);

CREATE INDEX IF NOT EXISTS idx_stock_reservations_status_expires ON stock_reservations (status, expires_at);
CREATE INDEX IF NOT EXISTS idx_stock_reservations_warehouse_status ON stock_reservations (warehouse_id, status);
CREATE INDEX IF NOT EXISTS idx_stock_reservations_product_warehouse ON stock_reservations (product_id, warehouse_id);
CREATE INDEX IF NOT EXISTS idx_stock_reservations_order_ref ON stock_reservations (order_reference);

CREATE TABLE IF NOT EXISTS stock_movements (
    id UUID PRIMARY KEY,
    movement_type VARCHAR(32) NOT NULL,
    product_id UUID NOT NULL,
    warehouse_id UUID NOT NULL,
    related_warehouse_id UUID,
    reservation_id UUID,
    quantity_delta INTEGER NOT NULL,
    on_hand_after INTEGER NOT NULL,
    reserved_after INTEGER NOT NULL,
    available_after INTEGER NOT NULL,
    reference_code VARCHAR(128),
    reason VARCHAR(500),
    actor_user_id VARCHAR(64),
    actor_email VARCHAR(255),
    correlation_id VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_stock_movements_product FOREIGN KEY (product_id) REFERENCES products (id),
    CONSTRAINT fk_stock_movements_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouses (id),
    CONSTRAINT fk_stock_movements_related_wh FOREIGN KEY (related_warehouse_id) REFERENCES warehouses (id),
    CONSTRAINT fk_stock_movements_reservation FOREIGN KEY (reservation_id) REFERENCES stock_reservations (id),
    CONSTRAINT chk_stock_movements_type CHECK (movement_type IN (
        'RECEIVE', 'ADJUSTMENT_IN', 'ADJUSTMENT_OUT', 'TRANSFER_OUT', 'TRANSFER_IN',
        'RESERVE', 'CONFIRM', 'RELEASE', 'EXPIRE'
    )),
    CONSTRAINT chk_stock_movements_on_hand_after_nonneg CHECK (on_hand_after >= 0),
    CONSTRAINT chk_stock_movements_reserved_after_nonneg CHECK (reserved_after >= 0),
    CONSTRAINT chk_stock_movements_available_after_nonneg CHECK (available_after >= 0)
);

CREATE INDEX IF NOT EXISTS idx_stock_movements_created_at ON stock_movements (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_stock_movements_product_created ON stock_movements (product_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_stock_movements_warehouse_created ON stock_movements (warehouse_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_stock_movements_type ON stock_movements (movement_type);
CREATE INDEX IF NOT EXISTS idx_stock_movements_reservation ON stock_movements (reservation_id);

CREATE TABLE IF NOT EXISTS inventory_adjustments (
    id UUID PRIMARY KEY,
    idempotency_key VARCHAR(128),
    operation_type VARCHAR(32) NOT NULL,
    product_id UUID NOT NULL,
    warehouse_id UUID NOT NULL,
    target_warehouse_id UUID,
    quantity_change INTEGER NOT NULL,
    previous_on_hand INTEGER NOT NULL,
    new_on_hand INTEGER NOT NULL,
    reason VARCHAR(500) NOT NULL,
    reference_code VARCHAR(128),
    actor_user_id VARCHAR(64),
    actor_email VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_inventory_adjustments_idempotency UNIQUE (idempotency_key),
    CONSTRAINT fk_inv_adj_product FOREIGN KEY (product_id) REFERENCES products (id),
    CONSTRAINT fk_inv_adj_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouses (id),
    CONSTRAINT fk_inv_adj_target_warehouse FOREIGN KEY (target_warehouse_id) REFERENCES warehouses (id),
    CONSTRAINT chk_inv_adj_type CHECK (operation_type IN ('RECEIVE', 'ADJUSTMENT', 'TRANSFER')),
    CONSTRAINT chk_inv_adj_prev_nonneg CHECK (previous_on_hand >= 0),
    CONSTRAINT chk_inv_adj_new_nonneg CHECK (new_on_hand >= 0)
);

CREATE INDEX IF NOT EXISTS idx_inv_adj_product_created ON inventory_adjustments (product_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_inv_adj_warehouse_created ON inventory_adjustments (warehouse_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_inv_adj_op_type ON inventory_adjustments (operation_type);
