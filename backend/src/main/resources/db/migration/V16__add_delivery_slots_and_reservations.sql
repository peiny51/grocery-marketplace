ALTER TABLE customer_addresses ADD COLUMN phone VARCHAR(30);

CREATE TABLE delivery_zones (
    code VARCHAR(30) PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    province VARCHAR(2) NOT NULL
);

CREATE TABLE delivery_postal_prefixes (
    prefix VARCHAR(3) PRIMARY KEY,
    zone_code VARCHAR(30) NOT NULL REFERENCES delivery_zones(code)
);

CREATE TABLE delivery_window_templates (
    zone_code VARCHAR(30) NOT NULL REFERENCES delivery_zones(code),
    starts_local TIME NOT NULL,
    ends_local TIME NOT NULL,
    capacity INTEGER NOT NULL CHECK (capacity > 0),
    fee NUMERIC(12, 2) NOT NULL CHECK (fee >= 0),
    PRIMARY KEY (zone_code, starts_local),
    CHECK (ends_local > starts_local)
);

CREATE TABLE delivery_slots (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    zone_code VARCHAR(30) NOT NULL REFERENCES delivery_zones(code),
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL,
    cutoff_at TIMESTAMPTZ NOT NULL,
    capacity INTEGER NOT NULL CHECK (capacity > 0),
    fee NUMERIC(12, 2) NOT NULL CHECK (fee >= 0),
    enabled BOOLEAN NOT NULL DEFAULT true,
    UNIQUE (zone_code, starts_at),
    CHECK (cutoff_at < starts_at AND starts_at < ends_at)
);

-- The delivery record exists only for delivery orders. Address fields are immutable order snapshots.
CREATE TABLE order_deliveries (
    order_id BIGINT PRIMARY KEY REFERENCES customer_orders(id) ON DELETE CASCADE,
    slot_id BIGINT NOT NULL REFERENCES delivery_slots(id),
    selected_address_id BIGINT NOT NULL,
    hold_until TIMESTAMPTZ NOT NULL,
    time_zone VARCHAR(80) NOT NULL,
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL,
    fee NUMERIC(12, 2) NOT NULL CHECK (fee >= 0),
    recipient VARCHAR(100) NOT NULL,
    phone VARCHAR(30) NOT NULL,
    line_one VARCHAR(150) NOT NULL,
    line_two VARCHAR(150),
    city VARCHAR(100) NOT NULL,
    province VARCHAR(50) NOT NULL,
    postal_code VARCHAR(20) NOT NULL
);

CREATE INDEX order_deliveries_slot_idx ON order_deliveries (slot_id);
CREATE INDEX order_deliveries_expiry_idx ON order_deliveries (hold_until, order_id);

INSERT INTO delivery_zones VALUES ('EDMONTON', 'Edmonton demo delivery area', 'AB');
INSERT INTO delivery_postal_prefixes VALUES ('T5', 'EDMONTON'), ('T6', 'EDMONTON');
INSERT INTO delivery_window_templates VALUES
    ('EDMONTON', '10:00', '12:00', 8, 4.99),
    ('EDMONTON', '14:00', '16:00', 8, 4.99);
