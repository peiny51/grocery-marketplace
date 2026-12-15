CREATE TABLE order_expiry_outbox (
    order_id BIGINT PRIMARY KEY REFERENCES customer_orders(id) ON DELETE CASCADE,
    due_at TIMESTAMPTZ NOT NULL,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    sent_at TIMESTAMPTZ
);

CREATE INDEX order_expiry_outbox_pending_idx
    ON order_expiry_outbox (next_attempt_at, order_id) WHERE sent_at IS NULL;

-- Include pending inventory holds created before RabbitMQ was introduced.
INSERT INTO order_expiry_outbox (order_id, due_at, next_attempt_at)
SELECT id, stock_hold_until, stock_hold_until FROM customer_orders
WHERE status = 'PENDING_PAYMENT' AND stock_hold_until IS NOT NULL;
