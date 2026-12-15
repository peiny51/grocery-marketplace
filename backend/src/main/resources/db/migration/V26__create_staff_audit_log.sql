CREATE TABLE staff_audit_log (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor TEXT NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('SKU_PRICE', 'SKU_STOCK', 'DELIVERY_ASSIGNMENT')),
    target_id BIGINT NOT NULL,
    before_value TEXT,
    after_value TEXT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp()
);
