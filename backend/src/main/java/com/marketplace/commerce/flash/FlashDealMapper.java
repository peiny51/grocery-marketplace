package com.marketplace.commerce.flash;

import com.marketplace.commerce.api.CartView;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface FlashDealMapper {
    String SKU_JOIN = """
            FROM product_skus sku JOIN products product ON product.id = sku.product_id
            JOIN categories child ON child.id = product.category_id
            JOIN categories parent ON parent.id = child.parent_id
            """;
    String PUBLIC = "product.status = 'PUBLISHED' AND child.enabled AND parent.enabled";
    String DEAL_FIELDS = """
            deal.id, deal.sku_id, product.id AS product_id, product.name AS product_name,
            sku.code AS sku_code, sku.specifications::text, sku.price AS regular_price,
            deal.price, deal.starts_at, deal.ends_at, deal.remaining, deal.enabled,
            CASE WHEN product.image_key IS NOT NULL THEN '/products/' || product.id || '/image?v=' || product.image_key END AS image_url
            """;
    String DEAL_JOIN = SKU_JOIN + "JOIN flash_deals deal ON deal.sku_id = sku.id ";
    String REQUEST_FIELDS = "id::text AS id, deal_id, customer_id, order_id, status, message";

    /** Lists active and upcoming deals visible to shoppers. */
    @Select("SELECT " + DEAL_FIELDS + DEAL_JOIN
            + "WHERE " + PUBLIC + " AND deal.enabled AND deal.ends_at > statement_timestamp() ORDER BY deal.starts_at, deal.id LIMIT 50")
    List<Deal> storefront();

    /** Lists recent and currently scheduled campaigns for catalog staff. */
    @Select("SELECT " + DEAL_FIELDS + DEAL_JOIN + "ORDER BY deal.id DESC LIMIT 100")
    List<Deal> admin();

    /** Reads a current deal by its ID. */
    @Select("SELECT " + DEAL_FIELDS + DEAL_JOIN + "WHERE deal.id = #{id}")
    Deal findDeal(long id);

    /** Locks one campaign to serialize quota checks and reservations. */
    @Select("SELECT " + DEAL_FIELDS + DEAL_JOIN + "WHERE deal.id = #{id} FOR UPDATE OF deal")
    Deal lockDeal(long id);

    /** Reads the current visible SKU and shapes it as the existing order-line snapshot input. */
    @Select("""
            SELECT sku.id AS sku_id, product.id AS product_id, product.name AS product_name,
            sku.code AS sku_code, sku.specifications::text, COALESCE(#{price}::numeric, sku.sale_price, sku.price) AS unit_price, 1 AS quantity,
            sku.available_stock, true AS visible, sku.available_stock > 0 AS purchasable, NULL::text AS image_url
            """ + SKU_JOIN + "WHERE sku.id = #{skuId} AND " + PUBLIC)
    CartView.Line visibleLine(long skuId, BigDecimal price);

    /** Creates the selected SKU campaign with its full allocation. */
    @Select(value = """
            INSERT INTO flash_deals (sku_id, price, starts_at, ends_at, quantity, remaining)
            VALUES (#{skuId}, #{price}, #{startsAt}, #{endsAt}, #{quantity}, #{quantity}) RETURNING id
            """, affectData = true)
    long create(long skuId, BigDecimal price, OffsetDateTime startsAt, OffsetDateTime endsAt, int quantity);

    /** Pauses or resumes new reservations without disturbing existing orders. */
    @Update("UPDATE flash_deals SET enabled = #{enabled} WHERE id = #{id}")
    int toggle(long id, boolean enabled);

    /** Writes one idempotent purchase request that also acts as the publisher's durable work record. */
    @Insert("""
            INSERT INTO flash_requests (id, deal_id, customer_id)
            VALUES (#{id}::uuid, #{dealId}, #{customerId}) ON CONFLICT (id) DO NOTHING
            """)
    int enqueue(String id, long dealId, long customerId);

    /** Returns a purchase result owned by the requesting customer. */
    @Select("SELECT " + REQUEST_FIELDS + " FROM flash_requests WHERE id = #{id}::uuid AND customer_id = #{customerId}")
    Ticket owned(String id, long customerId);

    /** Locks the purchase request before processing a RabbitMQ delivery. */
    @Select("SELECT " + REQUEST_FIELDS + " FROM flash_requests WHERE id = #{id}::uuid FOR UPDATE")
    Ticket lockTicket(String id);

    /** Locks the shopper in the same order as standard checkout and cancellation. */
    @Select("SELECT id FROM customers WHERE id = #{id} FOR UPDATE")
    Long lockCustomer(long id);

    /** Checks the per-shopper limit against pending and paid orders from this campaign. */
    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM flash_requests request JOIN customer_orders orders ON orders.id = request.order_id
                WHERE request.deal_id = #{dealId} AND request.customer_id = #{customerId}
                  AND orders.status IN ('PENDING_PAYMENT', 'PAID')
            )
            """)
    boolean activePurchase(long dealId, long customerId);

    /** Records the campaign reservation after ordinary inventory has been held. */
    @Update("UPDATE flash_deals SET remaining = remaining - 1 WHERE id = #{dealId}")
    void reserve(long dealId);

    /** Releases campaign capacity for a cancelled order before releasing its ordinary SKU lock. */
    @Update("""
            UPDATE flash_deals deal SET remaining = deal.remaining + 1
            FROM flash_requests request WHERE request.order_id = #{orderId} AND request.deal_id = deal.id
            """)
    int restoreCancelled(long orderId);

    /** Associates the durable order with its purchase request. */
    @Update("UPDATE flash_requests SET status = 'ACCEPTED', order_id = #{orderId} WHERE id = #{id}::uuid")
    void accept(String id, long orderId);

    /** Saves a terminal business failure so clients stop polling. */
    @Update("UPDATE flash_requests SET status = 'REJECTED', message = #{message} WHERE id = #{id}::uuid")
    void reject(String id, String message);

    /** Claims one eligible outbox row and releases the lock before contacting RabbitMQ. */
    @Select(value = """
            WITH pending AS (
                SELECT id FROM flash_requests WHERE status = 'QUEUED' AND next_attempt_at <= statement_timestamp()
                ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
            )
            UPDATE flash_requests request SET next_attempt_at = statement_timestamp() + INTERVAL '30 seconds'
            FROM pending WHERE request.id = pending.id RETURNING request.id::text
            """, affectData = true)
    String claim();

    /** Extends the delivery window after a confirmed publication, allowing recovery if processing stalls. */
    @Update("""
            UPDATE flash_requests SET next_attempt_at = statement_timestamp() + INTERVAL '60 seconds'
            WHERE id = #{id}::uuid AND status = 'QUEUED'
            """)
    void deferConfirmed(String id);

    /** Represents a flash campaign and its associated catalog item. */
    record Deal(long id, long skuId, long productId, String productName, String skuCode, String specifications,
                BigDecimal regularPrice, BigDecimal price, OffsetDateTime startsAt, OffsetDateTime endsAt,
                int remaining, boolean enabled, String imageUrl) { }

    /** Carries the durable queue result and its ownership. */
    record Ticket(String id, long dealId, long customerId, Long orderId, String status, String message) { }
}
