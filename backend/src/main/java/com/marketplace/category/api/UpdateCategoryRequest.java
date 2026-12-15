package com.marketplace.category.api;

import jakarta.validation.constraints.*;

/** Replaces editable category fields without changing its parent. */
public record UpdateCategoryRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull Boolean enabled) {
}
