-- Phase 2: Seed Canonical RBAC Roles (Zero default user credentials committed)

INSERT INTO roles (id, name, description)
VALUES
    ('11111111-1111-4111-8111-111111111101', 'ADMIN', 'Full platform, security, user, and operational administration'),
    ('11111111-1111-4111-8111-111111111102', 'OPERATIONS_MANAGER', 'Order, warehouse, incident, and operational event management'),
    ('11111111-1111-4111-8111-111111111103', 'INVENTORY_MANAGER', 'Warehouse and stock control operations'),
    ('11111111-1111-4111-8111-111111111104', 'FINANCE_MANAGER', 'Payment, settlement, and transaction ledger operations'),
    ('11111111-1111-4111-8111-111111111105', 'VIEWER', 'Read-only operational visibility')
ON CONFLICT (name) DO NOTHING;
