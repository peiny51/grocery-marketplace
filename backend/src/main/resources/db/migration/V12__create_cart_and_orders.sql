CREATE TABLE customer_cart_items (
    customer_id BIGINT NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
    sku_id BIGINT NOT NULL REFERENCES product_skus(id) ON DELETE CASCADE,
    quantity INTEGER NOT NULL CHECK (quantity BETWEEN 1 AND 99),
    PRIMARY KEY (customer_id, sku_id)
);

CREATE TABLE customer_orders (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id BIGINT NOT NULL REFERENCES customers(id),
    request_key UUID NOT NULL,
    total NUMERIC(18, 2) NOT NULL CHECK (total > 0),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING_PAYMENT' CHECK (status IN ('PENDING_PAYMENT', 'PAID')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    paid_at TIMESTAMPTZ,
    UNIQUE (customer_id, request_key),
    CHECK ((status = 'PAID') = (paid_at IS NOT NULL))
);

CREATE INDEX customer_orders_history_idx ON customer_orders (customer_id, id DESC);

-- Line snapshots remain readable even after an administrator removes a catalog item.
CREATE TABLE customer_order_lines (
    order_id BIGINT NOT NULL REFERENCES customer_orders(id) ON DELETE CASCADE,
    sku_id BIGINT NOT NULL,
    product_name VARCHAR(150) NOT NULL,
    sku_code VARCHAR(60) NOT NULL,
    specifications JSONB NOT NULL,
    unit_price NUMERIC(12, 2) NOT NULL CHECK (unit_price > 0),
    quantity INTEGER NOT NULL CHECK (quantity BETWEEN 1 AND 99),
    PRIMARY KEY (order_id, sku_id)
);
