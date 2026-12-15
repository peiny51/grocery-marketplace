package com.marketplace.product.api;

import io.swagger.v3.oas.annotations.media.Schema;

/** Describes the scalar values accepted for product attributes and SKU specifications. */
@Schema(type = "object", additionalPropertiesSchema = ProductValuesSchema.Value.class)
interface ProductValuesSchema {
    /** Documents the set of JSON types validated by the catalog service. */
    @Schema(oneOf = {String.class, Double.class, Boolean.class})
    interface Value { }
}
