CREATE TABLE staff_accounts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username VARCHAR(60) NOT NULL UNIQUE,
    display_name VARCHAR(100) NOT NULL CHECK (btrim(display_name) <> ''),
    password_hash TEXT NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('CATALOG', 'ORDERS', 'DRIVER')),
    enabled BOOLEAN NOT NULL DEFAULT true
);

ALTER TABLE order_deliveries
    ADD COLUMN driver_id BIGINT REFERENCES staff_accounts(id),
    ADD COLUMN delivery_status VARCHAR(20) NOT NULL DEFAULT 'BOOKED',
    ADD COLUMN dispatched_at TIMESTAMPTZ,
    ADD COLUMN delivered_at TIMESTAMPTZ,
    ADD CONSTRAINT delivery_status_timestamps CHECK (
        (delivery_status = 'BOOKED' AND dispatched_at IS NULL AND delivered_at IS NULL)
        OR (delivery_status = 'OUT_FOR_DELIVERY' AND driver_id IS NOT NULL AND dispatched_at IS NOT NULL AND delivered_at IS NULL)
        OR (delivery_status = 'DELIVERED' AND driver_id IS NOT NULL AND dispatched_at IS NOT NULL AND delivered_at >= dispatched_at AND delivered_at IS NOT NULL)
    );

CREATE INDEX delivery_staff_queue_idx ON order_deliveries (driver_id, starts_at, order_id);
CREATE INDEX delivery_dispatch_date_idx ON order_deliveries (starts_at, order_id);
