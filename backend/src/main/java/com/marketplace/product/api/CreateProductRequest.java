package com.marketplace.product.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;

/** Accepts a product draft and optionally the details of its first sellable SKU. */
public record CreateProductRequest(
        @NotNull @Positive Long categoryId,
        @NotBlank @Size(max = 150) String name,
        @Size(max = 4000) String description,
        @Schema(implementation = ProductValuesSchema.class) JsonNode attributes,
        @Valid InitialSku initialSku) {

    /** Describes the first SKU, with a generated code and defaults for omitted stock and specifications. */
    public record InitialSku(
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal price,
            @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal salePrice,
            @PositiveOrZero Integer availableStock,
            @Schema(implementation = ProductValuesSchema.class) JsonNode specifications) {
    }
}
