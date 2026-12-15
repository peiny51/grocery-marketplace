package com.marketplace.commerce.persistence;

import com.marketplace.commerce.api.DeliveryView;
import com.marketplace.commerce.api.AdminDeliverySlotsController.ManagedSlot;
import com.marketplace.customer.api.CustomerAccountView.Address;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Reads schedules and persists the delivery data used to allocate order capacity. */
@Mapper
public interface DeliveryMapper {
    String ACTIVE = """
            FROM order_deliveries booking JOIN customer_orders orders ON orders.id = booking.order_id
            WHERE booking.slot_id = slot.id AND (orders.status = 'PAID'
                OR (orders.status = 'PENDING_PAYMENT' AND booking.hold_until > statement_timestamp()))
            """;

    String MANAGED_SLOTS = """
            SELECT slot.id, slot.zone_code, zone.name AS zone_name, slot.starts_at, slot.ends_at, slot.cutoff_at,
                   slot.capacity, slot.fee, slot.enabled, slot.revision, counts.paid, counts.held,
                   CASE WHEN slot.enabled AND slot.cutoff_at > statement_timestamp()
                       THEN GREATEST(0, slot.capacity - counts.paid - counts.held) ELSE 0 END AS remaining,
                   slot.cutoff_at > statement_timestamp() AS editable
            FROM delivery_slots slot JOIN delivery_zones zone ON zone.code = slot.zone_code
            CROSS JOIN LATERAL (
                SELECT COUNT(*) FILTER (WHERE orders.status = 'PAID')::int AS paid,
                       COUNT(*) FILTER (WHERE orders.status = 'PENDING_PAYMENT')::int AS held
            """ + ACTIVE + ") counts ";

    /** Supplies the service areas recognized by the admin's date filter. */
    @Select("SELECT code, name FROM delivery_zones ORDER BY name, code")
    List<Zone> zones();

    /** Finds the first date with a window the manager can still edit. */
    @Select("""
            SELECT (starts_at AT TIME ZONE #{timeZone})::date FROM delivery_slots
            WHERE cutoff_at > statement_timestamp() AND (#{zone,jdbcType=VARCHAR} IS NULL OR zone_code = #{zone})
            ORDER BY starts_at LIMIT 1
            """)
    LocalDate firstEditableDate(String timeZone, String zone);

    /** Shows the capacity breakdown for a store-local date and optional delivery zone. */
    @Select("<script>" + MANAGED_SLOTS + """
            WHERE slot.starts_at &gt;= #{start} AND slot.starts_at &lt; #{end}
            <if test="zone != null">AND slot.zone_code = #{zone}</if>
            ORDER BY slot.starts_at, zone.name, slot.id
            </script>
            """)
    List<ManagedSlot> managedSlots(OffsetDateTime start, OffsetDateTime end, String zone);

    /** Reloads a single slot immediately after a manager updates it. */
    @Select(MANAGED_SLOTS + "WHERE slot.id = #{id}")
    ManagedSlot managedSlot(long id);

    /** Updates the settings under the shared reservation lock and advances the edit revision. */
    @Update("""
            UPDATE delivery_slots SET capacity = #{capacity}, fee = #{fee}, enabled = #{enabled}, revision = revision + 1
            WHERE id = #{id}
            """)
    void updateSlot(long id, int capacity, BigDecimal fee, boolean enabled);

    /** Resolves the most specific delivery prefix for a validated province and postal code. */
    @Select("""
            SELECT zone.code, zone.name FROM delivery_postal_prefixes prefix
            JOIN delivery_zones zone ON zone.code = prefix.zone_code
            WHERE zone.province = #{province} AND left(#{postalCode}, length(prefix.prefix)) = prefix.prefix
            ORDER BY length(prefix.prefix) DESC LIMIT 1
            """)
    Zone zone(String province, String postalCode);

    /** Loads the offerable windows, retaining full windows so checkout can mark them unavailable. */
    @Select("SELECT slot.id, slot.starts_at, slot.ends_at, slot.fee, "
            + "GREATEST(0, slot.capacity - (SELECT COUNT(*) " + ACTIVE + "))::int AS remaining "
            + "FROM delivery_slots slot WHERE slot.zone_code = #{zone} AND slot.enabled "
            + "AND slot.cutoff_at > statement_timestamp() ORDER BY slot.starts_at LIMIT 50")
    List<DeliveryView.Slot> availability(String zone);

    /** Serializes reservation and payment for this specific window until transaction commit. */
    @Select("SELECT id, zone_code, starts_at, ends_at, cutoff_at, capacity, fee, enabled, revision FROM delivery_slots WHERE id = #{id} FOR UPDATE")
    Window lockSlot(long id);

    /** Counts paid orders and currently unexpired holds after the slot lock has been acquired. */
    @Select("SELECT (SELECT COUNT(*) " + ACTIVE + ") FROM delivery_slots slot WHERE slot.id = #{id}")
    long occupancy(long id);

    /** Supplies the database clock after any wait for a reservation lock. */
    @Select("SELECT clock_timestamp()")
    OffsetDateTime databaseTime();

    /** Stores the address and price as order snapshots and the temporary payment deadline. */
    @Insert("""
            INSERT INTO order_deliveries (order_id, slot_id, selected_address_id, hold_until, time_zone, starts_at, ends_at, fee,
                recipient, phone, line_one, line_two, city, province, postal_code)
            VALUES (#{orderId}, #{window.id}, #{address.id}, #{holdUntil}, #{timeZone}, #{window.startsAt}, #{window.endsAt}, #{window.fee},
                #{address.recipient}, #{phone}, #{address.lineOne}, #{address.lineTwo}, #{address.city},
                #{address.province}, #{postalCode})
            """)
    void save(long orderId, Window window, OffsetDateTime holdUntil, String timeZone, Address address, String phone, String postalCode);

    /** Returns the order's delivery agreement, if it has one. */
    @Select("""
            SELECT slot_id, selected_address_id, hold_until, time_zone, starts_at, ends_at, fee, recipient, phone, line_one, line_two, city, province, postal_code
            FROM order_deliveries WHERE order_id = #{id}
            """)
    DeliveryView.Snapshot snapshot(long id);

    /** Finds expired pending orders for the worker; each order is rechecked under lock. */
    @Select("""
            SELECT orders.id, customer.email FROM order_deliveries delivery
            JOIN customer_orders orders ON orders.id = delivery.order_id
            JOIN customers customer ON customer.id = orders.customer_id
            WHERE orders.status = 'PENDING_PAYMENT' AND orders.stock_hold_until IS NULL
                AND delivery.hold_until <= statement_timestamp()
            ORDER BY delivery.hold_until, orders.id LIMIT 50
            """)
    List<CommerceMapper.ExpiredOrder> expired();

    /** Materializes the next seven calendar days from the store's local schedule templates. */
    @Insert("""
            INSERT INTO delivery_slots (zone_code, starts_at, ends_at, cutoff_at, capacity, fee)
            SELECT template.zone_code,
                ((timezone(#{timeZone}, statement_timestamp())::date + calendar.day_offset) + template.starts_local) AT TIME ZONE #{timeZone},
                ((timezone(#{timeZone}, statement_timestamp())::date + calendar.day_offset) + template.ends_local) AT TIME ZONE #{timeZone},
                (((timezone(#{timeZone}, statement_timestamp())::date + calendar.day_offset) + template.starts_local)
                  AT TIME ZONE #{timeZone}) - INTERVAL '2 hours',
                template.capacity, template.fee
            FROM delivery_window_templates template CROSS JOIN generate_series(1, 7) AS calendar(day_offset)
            ON CONFLICT (zone_code, starts_at) DO NOTHING
            """)
    int generateWindows(String timeZone);

    /** Identifies a configured service area. */
    record Zone(String code, String name) { }

    /** Holds the rules borrowed from a locked slot row during checkout. */
    record Window(long id, String zoneCode, OffsetDateTime startsAt, OffsetDateTime endsAt, OffsetDateTime cutoffAt,
                  int capacity, BigDecimal fee, boolean enabled, long revision) { }

}
