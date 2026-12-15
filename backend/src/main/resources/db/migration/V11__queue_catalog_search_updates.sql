CREATE TABLE catalog_search_updates (
    product_id BIGINT PRIMARY KEY,
    queued_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

-- Record each changed product in the same transaction as its catalog write.
CREATE FUNCTION queue_catalog_product_update() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target_product_id BIGINT;
BEGIN
    IF TG_TABLE_NAME = 'products' THEN
        target_product_id := COALESCE(NEW.id, OLD.id);
    ELSE
        target_product_id := COALESCE(NEW.product_id, OLD.product_id);
    END IF;

    INSERT INTO catalog_search_updates (product_id) VALUES (target_product_id)
    ON CONFLICT (product_id) DO UPDATE SET queued_at = clock_timestamp();
    RETURN NULL;
END;
$$;

CREATE TRIGGER products_queue_search_update
    AFTER INSERT OR UPDATE OR DELETE ON products
    FOR EACH ROW EXECUTE FUNCTION queue_catalog_product_update();

CREATE TRIGGER product_skus_queue_search_update
    AFTER INSERT OR UPDATE OR DELETE ON product_skus
    FOR EACH ROW EXECUTE FUNCTION queue_catalog_product_update();

-- A department visibility change also affects products in its direct subcategories.
CREATE FUNCTION queue_category_search_updates() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO catalog_search_updates (product_id)
    SELECT product.id FROM products product
    JOIN categories category ON category.id = product.category_id
    WHERE category.id = NEW.id OR category.parent_id = NEW.id
    ORDER BY product.id
    ON CONFLICT (product_id) DO UPDATE SET queued_at = clock_timestamp();
    RETURN NULL;
END;
$$;

CREATE TRIGGER categories_queue_search_update
    AFTER UPDATE OF enabled ON categories
    FOR EACH ROW WHEN (OLD.enabled IS DISTINCT FROM NEW.enabled)
    EXECUTE FUNCTION queue_category_search_updates();

INSERT INTO catalog_search_updates (product_id) SELECT id FROM products ON CONFLICT DO NOTHING;
