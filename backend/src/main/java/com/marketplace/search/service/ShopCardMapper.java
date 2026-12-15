package com.marketplace.search.service;

import com.marketplace.search.api.ShopSearchPage;
import com.marketplace.search.persistence.CatalogSearchDocument;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface ShopCardMapper {
    /** Converts a search hit to the public product card without exposing index-only fields. */
    @Mapping(target = "imageUrl", expression = "java(imageUrl(document))")
    ShopSearchPage.Card toCard(CatalogSearchDocument document);

    /** Derives the public image endpoint from the product ID and current image version. */
    default String imageUrl(CatalogSearchDocument document) {
        return document.imageKey() == null ? null : "/products/" + document.id() + "/image?v=" + document.imageKey();
    }
}
