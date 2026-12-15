package com.marketplace.commerce.persistence;

import com.marketplace.commerce.api.DriverDelivery;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Scopes driver queries to the signed-in staff member and persists delivery transitions. */
@Mapper
public interface FulfilmentMapper {
    String DRIVER_SCOPE = """
            FROM order_deliveries booking JOIN customer_orders orders ON orders.id = booking.order_id
            JOIN staff_accounts staff ON staff.id = booking.driver_id
            """;
    String ASSIGNED = """
            WHERE staff.username = #{username} AND staff.role = 'DRIVER' AND staff.enabled AND orders.status = 'PAID'
            """;

    /** Lists assigned work in scheduled order, with unfinished stops first. */
    @Select("""
            SELECT booking.order_id, booking.starts_at, booking.ends_at, booking.time_zone, booking.delivery_status,
                booking.recipient, booking.city, booking.province, booking.postal_code
            """ + DRIVER_SCOPE + ASSIGNED + """
            ORDER BY booking.delivery_status IN ('DELIVERED', 'FAILED', 'RETURNED'), booking.starts_at, booking.order_id LIMIT 21 OFFSET #{offset}
            """)
    List<DriverDelivery.Stop> assigned(String username, long offset);

    /** Reads one paid stop without exposing orders assigned to coworkers. */
    @Select("""
            SELECT booking.order_id, booking.starts_at, booking.ends_at, booking.time_zone, booking.delivery_status,
                booking.recipient, booking.city, booking.province, booking.postal_code
            """ + DRIVER_SCOPE + ASSIGNED + " AND booking.order_id = #{id}")
    DriverDelivery.Stop stop(String username, long id);

    /** Reads only the contact details of the same assigned stop. */
    @Select("SELECT booking.phone, booking.line_one, booking.line_two " + DRIVER_SCOPE + ASSIGNED + " AND booking.order_id = #{id}")
    Contact contact(String username, long id);

    /** Reads item names, pack options and quantities for the assigned driver. */
    @Select("SELECT line.product_name, line.specifications::text, line.quantity "
            + DRIVER_SCOPE + " JOIN customer_order_lines line ON line.order_id = booking.order_id " + ASSIGNED
            + " AND booking.order_id = #{id} ORDER BY line.sku_id")
    List<DriverDelivery.Item> items(String username, long id);

    /** Locks the assigned delivery before allowing an update. */
    @Select("SELECT booking.driver_id, booking.delivery_status " + DRIVER_SCOPE + ASSIGNED
            + " AND booking.order_id = #{id} FOR UPDATE OF booking")
    DriverDelivery.Assignment lockDriverStop(String username, long id);

    /** Locks the delivery when a dispatcher changes assignments. */
    @Select("SELECT driver_id, delivery_status FROM order_deliveries WHERE order_id = #{id} FOR UPDATE")
    DriverDelivery.Assignment lockAssignment(long id);

    /** Updates the assigned driver on a locked delivery. */
    @Update("UPDATE order_deliveries SET driver_id = #{driverId} WHERE order_id = #{id}")
    void assign(long id, long driverId);

    /** Stores the assigned employee's display name for the dispatch team. */
    @Select("""
            SELECT staff.id, staff.display_name FROM order_deliveries booking
            JOIN staff_accounts staff ON staff.id = booking.driver_id WHERE booking.order_id = #{id}
            """)
    DriverDelivery.Driver currentDriver(long id);

    /** Updates the next status and records its first transition time. */
    @Update("""
            UPDATE order_deliveries SET delivery_status = #{status},
                dispatched_at = CASE WHEN #{status} = 'OUT_FOR_DELIVERY' THEN clock_timestamp() ELSE dispatched_at END,
                delivered_at = CASE WHEN #{status} = 'DELIVERED' THEN clock_timestamp() ELSE delivered_at END
            WHERE order_id = #{id}
            """)
    void advance(long id, String status);

    /** Reads the private failure report for a delivery assigned to this driver. */
    @Select("SELECT booking.failure_reason, booking.failure_note, booking.failed_at, booking.returned_at "
            + DRIVER_SCOPE + ASSIGNED + " AND booking.order_id = #{id} AND booking.failed_at IS NOT NULL")
    DriverDelivery.Failure driverFailure(String username, long id);

    /** Reads the report for an order opened by authorized store staff. */
    @Select("""
            SELECT failure_reason, failure_note, failed_at, returned_at
            FROM order_deliveries WHERE order_id = #{id} AND failed_at IS NOT NULL
            """)
    DriverDelivery.Failure storeFailure(long id);

    /** Records the first unsuccessful handoff while the delivery row is locked. */
    @Update("""
            UPDATE order_deliveries SET delivery_status = 'FAILED', failure_reason = #{reason},
                failure_note = #{note,jdbcType=VARCHAR}, failed_at = clock_timestamp()
            WHERE order_id = #{id}
            """)
    void fail(long id, String reason, String note);

    /** Records the actual return separately from the driver's failed attempt. */
    @Update("UPDATE order_deliveries SET delivery_status = 'RETURNED', returned_at = clock_timestamp() WHERE order_id = #{id}")
    void returnToStore(long id);

    /** Contains only the address fields needed on a driver detail page. */
    record Contact(String phone, String lineOne, String lineTwo) { }
}
