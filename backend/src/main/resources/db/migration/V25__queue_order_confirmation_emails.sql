CREATE TABLE order_payment_emails (
    order_id BIGINT PRIMARY KEY REFERENCES customer_orders(id) ON DELETE CASCADE,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp(),
    sent_at TIMESTAMPTZ
);

-- Keep the polling index small as delivered emails accumulate.
CREATE INDEX order_payment_emails_pending_idx ON order_payment_emails (next_attempt_at, order_id)
    WHERE sent_at IS NULL AND attempts < 5;
