package com.marketplace.commerce.api;

import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** Represents delivery availability and snapshots exposed to authorized shoppers or staff. */
public final class DeliveryView {
    /** Groups the delivery API records. */
    private DeliveryView() { }

    /** Selects how the customer will receive the order. */
    public enum Method { PICKUP, DELIVERY }

    /** Carries the fulfilment selection; pickup does not require delivery fields. */
    public record Selection(Method method, @Positive Long addressId, @Positive Long slotId,
                            @Size(max = 30) String phone, @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal quotedFee) { }

    /** Reports the store time zone and current slots for an owned address. */
    public record Availability(String zone, String timeZone, List<Slot> slots) { }

    /** Identifies a window, fee and current number of bookable places. */
    public record Slot(long id, OffsetDateTime startsAt, OffsetDateTime endsAt, BigDecimal fee, int remaining) { }

    /** Preserves the address, contact and agreed delivery terms for an order. */
    public record Snapshot(long slotId, long selectedAddressId, OffsetDateTime holdUntil, String timeZone, OffsetDateTime startsAt, OffsetDateTime endsAt,
                           BigDecimal fee, String recipient, String phone, String lineOne, String lineTwo,
                           String city, String province, String postalCode) { }
}
