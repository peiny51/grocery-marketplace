ALTER TABLE products ADD COLUMN image_key VARCHAR(36);

ALTER TABLE product_skus ADD COLUMN sale_price NUMERIC(12, 2)
    CHECK (sale_price > 0 AND sale_price < price);
