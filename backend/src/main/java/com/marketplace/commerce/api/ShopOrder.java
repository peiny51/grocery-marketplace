package com.marketplace.commerce.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** Contains the order state and the original checkout snapshots. */
public record ShopOrder(Summary summary, List<Line> items, DeliveryView.Snapshot delivery) {
    /** Identifies an order and the amount fixed when checkout was submitted. */
    public record Summary(long id, String status, BigDecimal total, OffsetDateTime createdAt, OffsetDateTime paidAt, String pickupStatus, boolean homeDelivery, String deliveryStatus, OffsetDateTime stockHoldUntil) {
    }

    /** Captures the product name, variant and unit price selected at checkout. */
    public record Line(long skuId, String productName, String skuCode, String specifications,
                       BigDecimal unitPrice, int quantity, Long productId, boolean reviewed) {
    }
}
