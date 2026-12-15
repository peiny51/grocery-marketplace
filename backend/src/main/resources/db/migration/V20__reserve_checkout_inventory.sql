ALTER TABLE customer_orders ADD COLUMN stock_hold_until TIMESTAMPTZ;

-- Active reservations protect catalog variants until payment or cancellation settles their stock.
CREATE TABLE order_stock_reservations (
    order_id BIGINT NOT NULL REFERENCES customer_orders(id) ON DELETE RESTRICT,
    sku_id BIGINT NOT NULL REFERENCES product_skus(id) ON DELETE RESTRICT,
    quantity INTEGER NOT NULL CHECK (quantity BETWEEN 1 AND 99),
    PRIMARY KEY (order_id, sku_id)
);

CREATE INDEX order_stock_reservations_sku_idx ON order_stock_reservations (sku_id);
CREATE INDEX pending_order_stock_deadline_idx ON customer_orders (stock_hold_until, id)
    WHERE status = 'PENDING_PAYMENT' AND stock_hold_until IS NOT NULL;
