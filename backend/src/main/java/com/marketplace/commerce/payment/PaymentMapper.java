package com.marketplace.commerce.payment;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface PaymentMapper {
    String COLUMNS = "id::text AS id, order_id, provider, amount_cents, status, provider_reference, checkout_url";

    /** Creates one stable attempt for a provider and order, even when two tabs start together. */
    @Insert("""
            INSERT INTO payment_attempts (id, order_id, provider, amount_cents)
            VALUES (#{id}::uuid, #{orderId}, #{provider}, #{amountCents})
            ON CONFLICT (order_id, provider) DO NOTHING
            """)
    void create(String id, long orderId, String provider, long amountCents);

    /** Finds an existing attempt for a repeated payment start. */
    @Select("SELECT " + COLUMNS + " FROM payment_attempts WHERE order_id = #{orderId} AND provider = #{provider}")
    Attempt find(long orderId, String provider);

    /** Locks the attempt while applying a verified outcome. */
    @Select("SELECT " + COLUMNS + " FROM payment_attempts WHERE id = #{id}::uuid FOR UPDATE")
    Attempt lock(String id);

    /** Stores the Stripe Checkout Session and its hosted redirect together. */
    @Update("""
            UPDATE payment_attempts SET provider_reference = #{reference}, checkout_url = #{url}
            WHERE id = #{id}::uuid AND provider_reference IS NULL
            """)
    void bindCheckout(String id, String reference, String url);

    /** Restarts a local simulation after a cancelled or failed test. */
    @Update("""
            UPDATE payment_attempts SET status = 'PENDING'
            WHERE id = #{id}::uuid AND status IN ('FAILED', 'CANCELLED')
            """)
    void restartSimulation(String id);

    /** Records what the provider reported or that its payment arrived after the order closed. */
    @Update("UPDATE payment_attempts SET status = #{status} WHERE id = #{id}::uuid")
    void updateStatus(String id, String status);

    /** Stores an order's server-priced test payment attempt and remote session. */
    record Attempt(String id, long orderId, String provider, long amountCents, String status,
                   String providerReference, String checkoutUrl) { }
}
