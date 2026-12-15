package com.marketplace.commerce.api;

import java.time.OffsetDateTime;
import java.util.List;

/** Provides a delivery work item with only the details needed for handoff. */
public record DriverDelivery(Stop stop, String phone, String lineOne, String lineTwo, List<Item> items, Failure failure) {
    /** Represents a scheduled stop shown in the driver's work queue. */
    public record Stop(long id, OffsetDateTime startsAt, OffsetDateTime endsAt, String timeZone, String status,
                       String recipient, String city, String province, String postalCode) { }

    /** Identifies the merchandise to deliver without order pricing. */
    public record Item(String productName, String specifications, int quantity) { }

    /** Pages work items for the current driver. */
    public record Page(List<Stop> items, boolean hasNext) { }

    /** Carries only the delivery fields required by the assignment and transition rules. */
    public record Assignment(Long driverId, String status) { }

    /** Carries staff-only failure details and the actual time the goods were received back. */
    public record Failure(FailureReason reason, String note, OffsetDateTime failedAt, OffsetDateTime returnedAt) { }

    /** Lists the reasons available when the assigned driver reports a failed handoff. */
    public enum FailureReason { RECIPIENT_UNAVAILABLE, ADDRESS_INACCESSIBLE, REFUSED, OTHER }

    /** Describes the assigned employee when a dispatcher opens a delivery. */
    public record Driver(long id, String displayName) { }
}
