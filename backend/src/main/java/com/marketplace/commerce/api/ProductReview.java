package com.marketplace.commerce.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** Contains a verified purchase review without exposing the buyer's email. */
public record ProductReview(int rating, String comment, OffsetDateTime createdAt) {
    /** Summarizes all reviews and includes the latest published entries. */
    public record Page(long count, BigDecimal average, List<ProductReview> reviews) { }

    /** Stores the total rating and average for a visible product. */
    public record Summary(long count, BigDecimal average) { }
}
