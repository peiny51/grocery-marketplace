package com.marketplace.search.api;

import java.util.List;

/** Returns one page of storefront cards in the order supplied by Elasticsearch. */
public record ShopSearchPage(List<Card> items, boolean hasNext) {
    /** Contains only the fields needed by a public catalog card. */
    public record Card(long id, long categoryId, String name, String imageUrl,
                       long priceInCents, long regularPriceInCents, boolean inStock) {
    }
}
