package com.marketplace.product.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** Changes a SKU's selling prices. */
public record UpdateSkuRequest(
        @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal price,
        @Schema(types = {"number", "null"}) @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal salePrice) {
}
