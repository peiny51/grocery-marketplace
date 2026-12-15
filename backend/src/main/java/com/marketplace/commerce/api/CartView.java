package com.marketplace.commerce.api;

import java.math.BigDecimal;
import java.util.List;

/** Contains the current cart, purchasable subtotal, and version to confirm at checkout. */
public record CartView(List<Line> items, BigDecimal subtotal, String checkoutVersion) {
    /** Shows the live SKU details and whether its selected quantity can be purchased. */
    public record Line(long skuId, long productId, String productName, String skuCode, String specifications,
                       BigDecimal unitPrice, int quantity, int availableStock, boolean visible, boolean purchasable,
                       String imageUrl) {
    }
}
