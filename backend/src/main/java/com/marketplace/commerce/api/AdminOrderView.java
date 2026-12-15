package com.marketplace.commerce.api;

import java.util.List;

/** Supplies the order and customer identity for an authorized store employee. */
public record AdminOrderView(String customerEmail, ShopOrder order, DriverDelivery.Driver driver, DriverDelivery.Failure deliveryFailure) {
    /** Lists order summaries and whether the next page exists. */
    public record Page(List<Row> items, boolean hasNext) { }

    /** Selects the status filter used in the management list. */
    public enum Filter { ALL, UNPAID, PREPARING, READY, COLLECTED, CANCELLED, DELIVERY, DELIVERY_EXCEPTIONS }

    /** Identifies one merchant order and its fulfilment progress. */
    public record Row(long id, String customerEmail, String status, String pickupStatus,
                      java.math.BigDecimal total, java.time.OffsetDateTime createdAt, boolean homeDelivery, String deliveryStatus, java.time.OffsetDateTime deliveryStartsAt) { }
}
