package com.marketplace.product.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Describes the editable basic information for an existing product. */
public record UpdateProductBasicInfoRequest(
        @NotNull @Positive Long categoryId,
        @NotBlank @Size(max = 150) String name,
        @Size(max = 4000) String description,
        @Schema(implementation = ProductValuesSchema.class) JsonNode attributes) {
}
