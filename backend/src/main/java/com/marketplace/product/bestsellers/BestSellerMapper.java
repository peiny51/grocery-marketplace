package com.marketplace.product.bestsellers;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** Aggregates actual paid quantities for the public best-seller ranking. */
@Mapper
public interface BestSellerMapper {
    /** Returns visible products ordered by the summed quantity across their SKUs during the last 168 hours. */
    @Select("""
            SELECT product.id AS product_id, SUM(line.quantity) AS sold_units
            FROM customer_orders orders
            JOIN customer_order_lines line ON line.order_id = orders.id
            JOIN products product ON product.id = line.product_id AND product.status = 'PUBLISHED'
            JOIN categories child ON child.id = product.category_id AND child.enabled
            JOIN categories parent ON parent.id = child.parent_id AND parent.enabled
            WHERE orders.status = 'PAID'
              AND orders.paid_at >= statement_timestamp() - INTERVAL '168 hours'
              AND orders.paid_at <= statement_timestamp()
            GROUP BY product.id
            ORDER BY sold_units DESC, product.id ASC
            LIMIT 10
            """)
    List<Sale> findTopPaidProducts();

    /** Carries one product's paid quantity in the current ranking window. */
    record Sale(long productId, long soldUnits) { }
}
