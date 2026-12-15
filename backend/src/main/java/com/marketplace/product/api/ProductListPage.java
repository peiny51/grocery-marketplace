package com.marketplace.product.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** Returns one page of administrative product summaries. */
@Schema(requiredProperties = {"items", "hasNext"})
public record ProductListPage(List<Item> items, boolean hasNext) {
    /** Identifies an existing product with its existing purchasable variants. */
    @Schema(name = "ProductListItem", requiredProperties = {"id", "categoryId", "name", "status", "imageUrl", "skus"})
    public record Item(long id, long categoryId, String name,
                       @Schema(allowableValues = {"DRAFT", "PUBLISHED", "ARCHIVED"}) String status,
                       @Schema(types = {"string", "null"}) String imageUrl, List<ProductDetail.SkuDetail> skus) {
    }
}
