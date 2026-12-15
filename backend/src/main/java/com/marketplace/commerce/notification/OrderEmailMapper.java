package com.marketplace.commerce.notification;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Stores one payment confirmation per order and coordinates retries across app instances. */
@Mapper
public interface OrderEmailMapper {
    /** Enqueues a confirmation in the payment transaction, ignoring repeated requests for the same order. */
    @Insert("""
            INSERT INTO order_payment_emails (order_id) VALUES (#{orderId})
            ON CONFLICT (order_id) DO NOTHING
            """)
    void enqueuePaymentConfirmation(long orderId);

    /** Claims one email for up to two minutes and advances its attempt number. */
    @Select(value = """
            WITH due AS (
                SELECT order_id FROM order_payment_emails
                WHERE sent_at IS NULL AND attempts < 5 AND next_attempt_at <= statement_timestamp()
                ORDER BY next_attempt_at, order_id
                LIMIT 1 FOR UPDATE SKIP LOCKED
            )
            UPDATE order_payment_emails email
            SET attempts = email.attempts + 1,
                next_attempt_at = statement_timestamp() + INTERVAL '2 minutes'
            FROM due WHERE email.order_id = due.order_id
            RETURNING email.order_id, email.attempts
            """, affectData = true)
    Pending claimDue();

    /** Marks the current attempt sent after SMTP accepts it. */
    @Update("""
            UPDATE order_payment_emails SET sent_at = statement_timestamp()
            WHERE order_id = #{orderId} AND attempts = #{attempts} AND sent_at IS NULL
            """)
    void markSent(long orderId, int attempts);

    /** Makes a failed attempt eligible for retry after a short delay. */
    @Update("""
            UPDATE order_payment_emails SET next_attempt_at = statement_timestamp() + INTERVAL '30 seconds'
            WHERE order_id = #{orderId} AND attempts = #{attempts} AND sent_at IS NULL
            """)
    void retryLater(long orderId, int attempts);

    /** Identifies an email and the attempt allowed to update its delivery state. */
    record Pending(long orderId, int attempts) { }
}
