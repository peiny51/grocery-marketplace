package com.marketplace.product.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;

/** Returns the draft fields and the SKU rows belonging to the product. */
@Schema(requiredProperties = {"id", "categoryId", "name", "description", "status", "imageUrl", "attributes", "skus"})
public record ProductDetail(long id, long categoryId, String name,
                            @Schema(types = {"string", "null"}) String description,
                            @Schema(allowableValues = {"DRAFT", "PUBLISHED", "ARCHIVED"}) String status,
                            @Schema(types = {"string", "null"}) String imageUrl,
                            @Schema(implementation = ProductValuesSchema.class) JsonNode attributes, List<SkuDetail> skus) {
    /** Exposes the public SKU fields used in a product detail response. */
    @Schema(requiredProperties = {"id", "productId", "code", "price", "salePrice", "availableStock", "specifications"})
    public record SkuDetail(Long id, Long productId, String code, BigDecimal price,
                            @Schema(types = {"number", "null"}) BigDecimal salePrice,
                            Integer availableStock, @Schema(implementation = ProductValuesSchema.class) JsonNode specifications) {
    }
}
