CREATE TABLE products (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    category_id BIGINT NOT NULL REFERENCES categories(id) ON DELETE RESTRICT,
    name VARCHAR(150) NOT NULL CHECK (btrim(name) <> ''),
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    attributes JSONB NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(attributes) = 'object')
);

CREATE INDEX products_category_id_idx ON products (category_id);

CREATE TABLE product_skus (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id BIGINT NOT NULL REFERENCES products(id) ON DELETE RESTRICT,
    code VARCHAR(60) NOT NULL UNIQUE,
    specifications JSONB NOT NULL CHECK (jsonb_typeof(specifications) = 'object'),
    price NUMERIC(12, 2) NOT NULL CHECK (price > 0),
    available_stock INTEGER NOT NULL DEFAULT 0 CHECK (available_stock >= 0),
    UNIQUE (product_id, specifications)
);
