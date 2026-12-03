-- Phase 3: Seed Reference Product Categories (Zero synthetic stock or quantities)

INSERT INTO product_categories (id, code, name, description, active)
VALUES
    ('22222222-2222-4222-8222-222222222201', 'ELECTRONICS', 'Electronics & Hardware', 'Compute boards, sensors, controllers, and electronic subassemblies', TRUE),
    ('22222222-2222-4222-8222-222222222202', 'INDUSTRIAL', 'Industrial Equipment', 'Robotics actuators, power units, and heavy-duty automation spares', TRUE),
    ('22222222-2222-4222-8222-222222222203', 'PACKAGING', 'Packaging & Fulfillment', 'Corrugated cartons, thermal labels, pallets, and protective dunnage', TRUE),
    ('22222222-2222-4222-8222-222222222204', 'ACCESSORIES', 'Cables & Accessories', 'Power harnesses, connectors, mounting brackets, and peripherals', TRUE)
ON CONFLICT (code) DO NOTHING;
