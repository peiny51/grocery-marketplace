package com.marketplace.commerce.persistence;

import com.marketplace.commerce.api.AdminOrderView;
import com.marketplace.commerce.api.CartView;
import com.marketplace.commerce.api.ShopOrder;
import com.marketplace.commerce.api.ProductReview;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Queries persisted cart and order state, and performs atomic inventory changes. */
@Mapper
public interface CommerceMapper {
    String CART_COLUMNS = """
            sku.id AS sku_id, product.id AS product_id, product.name AS product_name, sku.code AS sku_code, sku.specifications::text,
            COALESCE(sku.sale_price, sku.price) AS unit_price, cart.quantity, sku.available_stock,
            (product.status = 'PUBLISHED' AND child.enabled AND COALESCE(parent.enabled, false)) AS visible,
            (product.status = 'PUBLISHED' AND child.enabled AND COALESCE(parent.enabled, false)
             AND sku.available_stock >= cart.quantity) AS purchasable,
            CASE WHEN product.image_key IS NOT NULL THEN '/products/' || product.id || '/image?v=' || product.image_key END AS image_url
            """;
    String CART_JOINS = """
            JOIN product_skus sku ON sku.id = cart.sku_id
            JOIN products product ON product.id = sku.product_id
            JOIN categories child ON child.id = product.category_id
            LEFT JOIN categories parent ON parent.id = child.parent_id
            """;
    String ORDER_COLUMNS = """
            id, status, total, created_at, paid_at, pickup_status,
            EXISTS (SELECT 1 FROM order_deliveries delivery WHERE delivery.order_id = customer_orders.id) AS home_delivery,
            (SELECT delivery_status FROM order_deliveries delivery WHERE delivery.order_id = customer_orders.id) AS delivery_status, stock_hold_until
            """;

    /** Resolves the signed-in shopper's stable ID from their account email. */
    @Select("SELECT id FROM customers WHERE email = #{email}")
    Long customerId(String email);

    /** Serializes mutations that read and consume the same shopper's cart. */
    @Select("SELECT id FROM customers WHERE email = #{email} FOR UPDATE")
    Long lockCustomer(String email);

    /** Reads current cart prices, available quantities, and product visibility. */
    @Select("SELECT " + CART_COLUMNS + " FROM customer_cart_items cart " + CART_JOINS
            + " WHERE cart.customer_id = #{customerId} ORDER BY sku.id")
    List<CartView.Line> cart(long customerId);

    /** Returns available stock only for a SKU currently visible in the store. */
    @Select("""
            SELECT sku.available_stock FROM product_skus sku
            JOIN products product ON product.id = sku.product_id AND product.status = 'PUBLISHED'
            JOIN categories child ON child.id = product.category_id AND child.enabled
            JOIN categories parent ON parent.id = child.parent_id AND parent.enabled
            WHERE sku.id = #{skuId}
            """)
    Integer availableStock(long skuId);

    /** Returns the current quantity for a specific shopper and SKU, if present. */
    @Select("SELECT quantity FROM customer_cart_items WHERE customer_id = #{customerId} AND sku_id = #{skuId}")
    Integer quantity(long customerId, long skuId);

    /** Writes the total number of units selected for a SKU. */
    @Insert("""
            INSERT INTO customer_cart_items (customer_id, sku_id, quantity)
            VALUES (#{customerId}, #{skuId}, #{quantity})
            ON CONFLICT (customer_id, sku_id) DO UPDATE SET quantity = EXCLUDED.quantity
            """)
    void saveQuantity(long customerId, long skuId, int quantity);

    /** Removes one selected SKU from the signed-in customer's cart. */
    @Delete("DELETE FROM customer_cart_items WHERE customer_id = #{customerId} AND sku_id = #{skuId}")
    void remove(long customerId, long skuId);

    /** Removes only the nonempty set of SKUs saved to this customer's order. */
    @Delete("""
            <script>
            DELETE FROM customer_cart_items WHERE customer_id = #{customerId} AND sku_id IN
            <foreach collection="skuIds" item="skuId" open="(" separator="," close=")">#{skuId}</foreach>
            </script>
            """)
    void removeCheckedOut(long customerId, List<Long> skuIds);

    /** Finds an existing order for a repeated checkout request. */
    @Select("SELECT " + ORDER_COLUMNS + " FROM customer_orders WHERE customer_id = #{customerId} AND request_key = #{requestKey}::uuid")
    ShopOrder.Summary findByKey(long customerId, UUID requestKey);

    /** Creates the pending order with its server-calculated total. */
    @Select(value = """
            INSERT INTO customer_orders (customer_id, request_key, total, stock_hold_until)
            VALUES (#{customerId}, #{requestKey}::uuid, #{total}, #{holdUntil}) RETURNING id
            """, affectData = true)
    long insertOrder(long customerId, UUID requestKey, BigDecimal total, OffsetDateTime holdUntil);

    /** Saves an order-line snapshot including the product identity even if this SKU is later removed. */
    @Insert("""
            INSERT INTO customer_order_lines (order_id, sku_id, product_id, product_name, sku_code, specifications, unit_price, quantity)
            VALUES (#{id}, #{line.skuId}, #{line.productId}, #{line.productName}, #{line.skuCode}, #{line.specifications}::jsonb,
                    #{line.unitPrice}, #{line.quantity})
            """)
    void insertOrderLine(long id, CartView.Line line);

    /** Reads an order by its owner and public order ID. */
    @Select("SELECT " + ORDER_COLUMNS + " FROM customer_orders WHERE customer_id = #{customerId} AND id = #{id}")
    ShopOrder.Summary findOrder(long customerId, long id);

    /** Locks an owned order before confirming payment or returning its previous result. */
    @Select("SELECT " + ORDER_COLUMNS + " FROM customer_orders WHERE customer_id = #{customerId} AND id = #{id} FOR UPDATE")
    ShopOrder.Summary lockOrder(long customerId, long id);

    /** Reads order snapshots in stable SKU order. */
    @Select("""
            SELECT line.sku_id, line.product_name, line.sku_code, line.specifications::text, line.unit_price,
                   line.quantity, sku.product_id, review.order_id IS NOT NULL
            FROM customer_order_lines line
            LEFT JOIN product_skus sku ON sku.id = line.sku_id
            LEFT JOIN product_reviews review ON review.order_id = line.order_id AND review.product_id = sku.product_id
            WHERE line.order_id = #{id} ORDER BY line.sku_id
            """)
    List<ShopOrder.Line> orderLines(long id);

    /** Returns the customer's newest orders, excluding any other account's data. */
    @Select("<script> SELECT " + ORDER_COLUMNS + " " + """
            FROM customer_orders WHERE customer_id = #{customerId}
            <choose>
                <when test="filter == 'UNPAID'">AND status = 'PENDING_PAYMENT'</when>
                <when test="filter == 'PROCESSING'">AND status = 'PAID' AND pickup_status != 'COLLECTED'
                    AND NOT EXISTS (SELECT 1 FROM order_deliveries WHERE order_id = customer_orders.id
                        AND delivery_status IN ('DELIVERED', 'FAILED', 'RETURNED'))
                </when>
                <when test="filter == 'COMPLETED'">AND status = 'PAID' AND (pickup_status = 'COLLECTED'
                    OR EXISTS (SELECT 1 FROM order_deliveries WHERE order_id = customer_orders.id AND delivery_status = 'DELIVERED'))
                </when>
                <when test="filter == 'DELIVERY_ISSUES'">AND status = 'PAID'
                    AND EXISTS (SELECT 1 FROM order_deliveries WHERE order_id = customer_orders.id
                        AND delivery_status IN ('FAILED', 'RETURNED'))
                </when>
                <when test="filter == 'CANCELLED'">AND status = 'CANCELLED'</when>
            </choose>
            ORDER BY id DESC LIMIT 21 OFFSET #{offset}
            </script>
            """)
    List<ShopOrder.Summary> orders(long customerId, long offset, String filter);

    /** Deducts inventory only when the SKU is still for sale and enough units remain. */
    @Update("""
            UPDATE product_skus sku SET available_stock = sku.available_stock - #{quantity}
            FROM products product
            JOIN categories child ON child.id = product.category_id AND child.enabled
            JOIN categories parent ON parent.id = child.parent_id AND parent.enabled
            WHERE sku.id = #{skuId} AND sku.product_id = product.id AND product.status = 'PUBLISHED'
              AND sku.available_stock >= #{quantity}
            """)
    int deductStock(long skuId, int quantity);

    /** Records the stock taken out of availability while the order awaits payment. */
    @Insert("""
            INSERT INTO order_stock_reservations (order_id, sku_id, quantity)
            VALUES (#{orderId}, #{skuId}, #{quantity})
            """)
    void recordReservation(long orderId, long skuId, int quantity);

    /** Reads reserved quantities in the same SKU lock order used by checkout. */
    @Select("SELECT sku_id, quantity FROM order_stock_reservations WHERE order_id = #{id} ORDER BY sku_id")
    List<StockHold> stockHolds(long id);

    /** Removes holds once payment has consumed them or cancellation has returned them. */
    @Delete("DELETE FROM order_stock_reservations WHERE order_id = #{id}")
    void settleReservations(long id);

    /** Returns units to the reserved SKU even when it has since been unpublished. */
    @Update("UPDATE product_skus SET available_stock = available_stock + #{quantity} WHERE id = #{skuId}")
    void releaseStock(long skuId, int quantity);

    /** Reads the database clock for payment holds. */
    @Select("SELECT clock_timestamp()")
    OffsetDateTime databaseTime();

    /** Resolves ownership for an internal expiry event without including account data in the message. */
    @Select("""
            SELECT customer.email FROM customer_orders orders JOIN customers customer ON customer.id = orders.customer_id
            WHERE orders.id = #{orderId}
            """)
    String orderOwner(long orderId);

    /** Finds a bounded batch of expired holds that have passed the messaging grace period. */
    @Select("""
            SELECT orders.id, customer.email
            FROM customer_orders orders JOIN customers customer ON customer.id = orders.customer_id
            WHERE orders.status = 'PENDING_PAYMENT'
              AND orders.stock_hold_until <= statement_timestamp() - make_interval(secs => #{graceSeconds})
            ORDER BY orders.stock_hold_until, orders.id LIMIT 50
            """)
    List<ExpiredOrder> expiredStockOrders(int graceSeconds);

    /** Carries the reserved units of a single SKU. */
    record StockHold(long skuId, int quantity) { }

    /** Identifies a pending checkout for the transactional expiry worker. */
    record ExpiredOrder(long id, String email) { }

    /** Records a completed simulated payment using the database clock. */
    @Update("UPDATE customer_orders SET status = 'PAID', paid_at = now() WHERE id = #{id}")
    void markPaid(long id);

    /** Lists merchant orders across shoppers with an optional payment or pickup filter. */
    @Select("""
            <script>
            SELECT orders.id, customer.email, orders.status, orders.pickup_status, orders.total, orders.created_at,
                   delivery.order_id IS NOT NULL AS home_delivery, delivery.delivery_status, delivery.starts_at
            FROM customer_orders orders JOIN customers customer ON customer.id = orders.customer_id
            LEFT JOIN order_deliveries delivery ON delivery.order_id = orders.id
            <choose>
                <when test="filter == 'UNPAID'">WHERE orders.status = 'PENDING_PAYMENT'</when>
                <when test="filter == 'PREPARING'">WHERE orders.status = 'PAID' AND orders.pickup_status = 'WAITING' AND delivery.order_id IS NULL</when>
                <when test="filter == 'DELIVERY'">
                    WHERE delivery.order_id IS NOT NULL AND orders.status = 'PAID'
                    <if test="dayStart != null">AND delivery.starts_at &gt;= #{dayStart} AND delivery.starts_at &lt; #{nextStart}</if>
                    <if test="deliveryStatus != null">AND delivery.delivery_status = #{deliveryStatus}</if>
                </when>
                <when test="filter == 'DELIVERY_EXCEPTIONS'">WHERE orders.status = 'PAID' AND delivery.delivery_status = 'FAILED'</when>
                <when test="filter == 'CANCELLED'">WHERE orders.status = 'CANCELLED'</when>
                <when test="filter != 'ALL'">WHERE orders.status = 'PAID' AND orders.pickup_status = #{filter}</when>
            </choose>
            ORDER BY
                <if test="filter == 'DELIVERY'">delivery.starts_at,</if>
                <if test="filter == 'DELIVERY_EXCEPTIONS'">delivery.failed_at,</if>
                orders.id DESC LIMIT 21 OFFSET #{offset}
            </script>
            """)
    List<AdminOrderView.Row> adminOrders(String filter, long offset, java.time.OffsetDateTime dayStart,
                                        java.time.OffsetDateTime nextStart, String deliveryStatus);

    /** Returns a merchant order and prepares its row for a safe state transition. */
    @Select("SELECT " + ORDER_COLUMNS + " FROM customer_orders WHERE id = #{id} FOR UPDATE")
    ShopOrder.Summary lockAdminOrder(long id);

    /** Returns a merchant order without locking it for editing. */
    @Select("SELECT " + ORDER_COLUMNS + " FROM customer_orders WHERE id = #{id}")
    ShopOrder.Summary adminOrder(long id);

    /** Returns the email used to identify the buyer at the pickup counter. */
    @Select("SELECT customer.email FROM customer_orders orders JOIN customers customer ON customer.id = orders.customer_id WHERE orders.id = #{id}")
    String orderEmail(long id);

    /** Updates the pickup state after the service has checked the paid order's current state. */
    @Update("UPDATE customer_orders SET pickup_status = #{pickupStatus} WHERE id = #{id}")
    void updatePickup(long id, String pickupStatus);
    /** Registers a guest batch once, including when a successful response is retried. */
    @Insert("""
            INSERT INTO customer_cart_imports (customer_id, batch_id)
            VALUES (#{customerId}, #{batchId}::uuid) ON CONFLICT DO NOTHING
            """)
    int registerImport(long customerId, UUID batchId);

    /** Restores a variant into the cart with the normal quantity cap, even if it is out of stock. */
    @Insert("""
            INSERT INTO customer_cart_items (customer_id, sku_id, quantity)
            SELECT #{customerId}, id, #{quantity} FROM product_skus WHERE id = #{skuId}
            ON CONFLICT (customer_id, sku_id)
            DO UPDATE SET quantity = LEAST(99, customer_cart_items.quantity + EXCLUDED.quantity)
            """)
    int restoreLine(long customerId, long skuId, int quantity);

    /** Marks an unpaid order cancelled after obtaining its row lock. */
    @Update("UPDATE customer_orders SET status = 'CANCELLED' WHERE id = #{id}")
    void cancel(long id);

    /** Stores a verified review only for an item on the specified order. */
    @Insert("""
            INSERT INTO product_reviews (order_id, product_id, rating, comment)
            SELECT line.order_id, sku.product_id, #{rating}, #{comment}
            FROM customer_order_lines line JOIN product_skus sku ON sku.id = line.sku_id
            WHERE line.order_id = #{orderId} AND line.sku_id = #{skuId}
            ON CONFLICT DO NOTHING
            """)
    int review(long orderId, long skuId, int rating, String comment);

    /** Aggregates every verified rating for the requested product. */
    @Select("SELECT COUNT(*), ROUND(AVG(rating), 1) FROM product_reviews WHERE product_id = #{productId}")
    ProductReview.Summary reviewSummary(long productId);

    /** Returns the most recent verified purchase reviews for a product. */
    @Select("""
            SELECT rating, comment, created_at FROM product_reviews
            WHERE product_id = #{productId} ORDER BY created_at DESC, order_id DESC LIMIT 20
            """)
    List<ProductReview> reviews(long productId);
}
