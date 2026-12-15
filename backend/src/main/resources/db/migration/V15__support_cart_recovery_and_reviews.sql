ALTER TABLE customer_orders DROP CONSTRAINT customer_orders_status_check,
    ADD CONSTRAINT customer_orders_status_check CHECK (status IN ('PENDING_PAYMENT', 'PAID', 'CANCELLED'));

CREATE TABLE customer_cart_imports (
    customer_id BIGINT NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
    batch_id UUID NOT NULL,
    PRIMARY KEY (customer_id, batch_id)
);

CREATE TABLE product_reviews (
    order_id BIGINT NOT NULL REFERENCES customer_orders(id) ON DELETE CASCADE,
    product_id BIGINT NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    rating SMALLINT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment VARCHAR(1000) NOT NULL CHECK (btrim(comment) <> ''),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (order_id, product_id)
);

CREATE INDEX product_reviews_recent_idx ON product_reviews (product_id, created_at DESC, order_id DESC);
