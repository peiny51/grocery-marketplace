CREATE TABLE categories (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code VARCHAR(40) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    attribute_template VARCHAR(30) NOT NULL,
    sort_order INTEGER NOT NULL DEFAULT 0,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT categories_code_format CHECK (code ~ '^[A-Z][A-Z0-9_]{0,39}$'),
    CONSTRAINT categories_name_not_blank CHECK (name = btrim(name) AND length(name) > 0),
    CONSTRAINT categories_sort_order_nonnegative CHECK (sort_order >= 0),
    CONSTRAINT categories_template_supported CHECK (
        attribute_template IN ('GENERAL', 'FOOTWEAR', 'CLOTHING', 'BACKPACKS', 'TENTS')
    )
);

-- Keep display names unique regardless of letter case.
CREATE UNIQUE INDEX categories_name_unique ON categories (lower(name));
