CREATE TABLE payment_attempts (
    id UUID PRIMARY KEY,
    order_id BIGINT NOT NULL REFERENCES customer_orders(id) ON DELETE CASCADE,
    provider VARCHAR(20) NOT NULL CHECK (provider IN ('STRIPE_TEST', 'WECHAT_SIMULATED')),
    amount_cents BIGINT NOT NULL CHECK (amount_cents > 0),
    status VARCHAR(15) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'EXPIRED')),
    provider_reference TEXT UNIQUE,
    checkout_url TEXT,
    UNIQUE (order_id, provider)
);
