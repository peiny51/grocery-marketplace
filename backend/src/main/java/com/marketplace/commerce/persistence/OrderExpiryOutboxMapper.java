package com.marketplace.commerce.persistence;

import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface OrderExpiryOutboxMapper {
    /** Schedules an expiry message in the same transaction that creates the order. */
    @Insert("""
            INSERT INTO order_expiry_outbox (order_id, due_at, next_attempt_at)
            VALUES (#{orderId}, #{dueAt}, #{dueAt})
            """)
    void enqueue(long orderId, OffsetDateTime dueAt);

    /** Counts expired events still waiting for broker confirmation, including scheduled retries. */
    @Select("""
            SELECT count(*) FROM order_expiry_outbox
            WHERE sent_at IS NULL AND due_at <= statement_timestamp()
            """)
    long countDueUnconfirmed();

    /** Claims one due message and makes it eligible again after thirty seconds if confirmation is lost. */
    @Select(value = """
            WITH due AS (
                SELECT order_id FROM order_expiry_outbox
                WHERE sent_at IS NULL AND next_attempt_at <= statement_timestamp()
                ORDER BY next_attempt_at, order_id
                LIMIT 1 FOR UPDATE SKIP LOCKED
            )
            UPDATE order_expiry_outbox event
            SET next_attempt_at = statement_timestamp() + INTERVAL '30 seconds'
            FROM due WHERE event.order_id = due.order_id
            RETURNING event.order_id
            """, affectData = true)
    Long claimDue();

    /** Stops retrying after the broker has accepted and routed the persistent message. */
    @Update("""
            UPDATE order_expiry_outbox SET sent_at = statement_timestamp()
            WHERE order_id = #{orderId} AND sent_at IS NULL
            """)
    void markSent(long orderId);
}
