package com.marketplace.search.persistence;

/** Holds the searchable snapshot of one visible product and its displayed SKU price. */
public record CatalogSearchDocument(long id, long categoryId, long departmentId, String name, String nameSuggest, String description,
                                    String imageKey, long priceInCents, long regularPriceInCents, boolean inStock) {
}
