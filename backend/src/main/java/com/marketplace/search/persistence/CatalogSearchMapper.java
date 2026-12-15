package com.marketplace.search.persistence;

import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** Reads committed catalog snapshots and coordinates the durable Elasticsearch update queue. */
@Mapper
public interface CatalogSearchMapper {
    /** Claims the oldest jobs until this transaction completes, skipping other workers' jobs. */
    @Select("""
            SELECT product_id FROM catalog_search_updates
            ORDER BY queued_at, product_id LIMIT 50 FOR UPDATE SKIP LOCKED
            """)
    List<Long> claim();

    /** Queues the current catalog when an empty Elasticsearch index is created. */
    @Insert("INSERT INTO catalog_search_updates (product_id) SELECT id FROM products ON CONFLICT DO NOTHING")
    void enqueueAll();

    /** Returns one shopper-visible product using its lowest in-stock price, or lowest price when sold out. */
    @Select("""
            SELECT product.id, child.id AS "categoryId", parent.id AS "departmentId", product.name,
                   product.name AS "nameSuggest",
                   product.description, product.image_key AS "imageKey",
                   (COALESCE(chosen.sale_price, chosen.price) * 100)::bigint AS "priceInCents",
                   (chosen.price * 100)::bigint AS "regularPriceInCents",
                   (chosen.available_stock > 0) AS "inStock"
            FROM products product
            JOIN categories child ON child.id = product.category_id AND child.enabled
            JOIN categories parent ON parent.id = child.parent_id AND parent.enabled
            JOIN LATERAL (
                SELECT sku.price, sku.sale_price, sku.available_stock FROM product_skus sku
                WHERE sku.product_id = product.id
                ORDER BY (sku.available_stock > 0) DESC, COALESCE(sku.sale_price, sku.price), sku.id
                LIMIT 1
            ) chosen ON true
            WHERE product.id = #{id} AND product.status = 'PUBLISHED'
            """)
    CatalogSearchDocument findVisibleProduct(long id);

    /** Checks public visibility during the brief gap between a catalog write and an index update. */
    @Select("""
            <script>
            SELECT product.id FROM products product
            JOIN categories child ON child.id = product.category_id AND child.enabled
            JOIN categories parent ON parent.id = child.parent_id AND parent.enabled
            WHERE product.status = 'PUBLISHED' AND product.id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> findVisibleIds(List<Long> ids);

    /** Removes acknowledged jobs only after Elasticsearch accepts and refreshes the batch. */
    @Delete("""
            <script>
            DELETE FROM catalog_search_updates WHERE product_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    void acknowledge(List<Long> ids);
}
