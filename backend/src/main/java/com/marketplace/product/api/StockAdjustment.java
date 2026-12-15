package com.marketplace.product.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** Carries the stock originally seen by the operator and the proposed replacement. */
public record StockAdjustment(@NotNull @PositiveOrZero Integer expectedAvailableStock,
                              @NotNull @PositiveOrZero Integer availableStock) { }
