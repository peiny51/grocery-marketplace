ALTER TABLE customer_orders
    ADD COLUMN pickup_status VARCHAR(20) NOT NULL DEFAULT 'WAITING',
    ADD CONSTRAINT customer_orders_pickup_status_check CHECK (pickup_status IN ('WAITING', 'READY', 'COLLECTED')),
    ADD CONSTRAINT customer_orders_paid_pickup_check CHECK (pickup_status = 'WAITING' OR status = 'PAID');
