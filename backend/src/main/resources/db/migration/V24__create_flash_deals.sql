CREATE TABLE flash_deals (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sku_id BIGINT NOT NULL REFERENCES product_skus(id) ON DELETE RESTRICT,
    price NUMERIC(12, 2) NOT NULL CHECK (price > 0),
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL CHECK (ends_at > starts_at),
    quantity INTEGER NOT NULL CHECK (quantity BETWEEN 1 AND 100000),
    remaining INTEGER NOT NULL CHECK (remaining BETWEEN 0 AND quantity),
    enabled BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE flash_requests (
    id UUID PRIMARY KEY,
    deal_id BIGINT NOT NULL REFERENCES flash_deals(id),
    customer_id BIGINT NOT NULL REFERENCES customers(id),
    order_id BIGINT UNIQUE REFERENCES customer_orders(id) ON DELETE CASCADE,
    status VARCHAR(12) NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED', 'ACCEPTED', 'REJECTED')),
    message TEXT,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp(),
    CHECK ((status = 'ACCEPTED') = (order_id IS NOT NULL))
);

CREATE INDEX flash_requests_dispatch_idx ON flash_requests (next_attempt_at, id) WHERE status = 'QUEUED';
CREATE INDEX flash_requests_purchases_idx ON flash_requests (deal_id, customer_id) WHERE order_id IS NOT NULL;
