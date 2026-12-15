ALTER TABLE customer_order_lines ADD COLUMN product_id BIGINT;

-- Historical lines with a surviving SKU can still be attributed to a product.
UPDATE customer_order_lines line SET product_id = sku.product_id
FROM product_skus sku WHERE sku.id = line.sku_id;

CREATE INDEX customer_orders_paid_period_idx ON customer_orders (paid_at, id) WHERE status = 'PAID';
