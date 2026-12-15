package com.marketplace.category.api;

import jakarta.validation.constraints.*;

/** Validated input for a new category; parent remains stable after creation. */
public record CreateCategoryRequest(
        @NotBlank @Size(max = 100) String name,
        @Positive Long parentId,
        @NotNull Boolean enabled) {
}
