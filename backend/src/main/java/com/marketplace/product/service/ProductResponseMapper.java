package com.marketplace.product.service;

import com.marketplace.product.api.ProductDetail;
import com.marketplace.product.api.ProductListPage;
import com.marketplace.product.persistence.Product;
import com.marketplace.product.persistence.ProductSku;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;

/** Converts the catalog rows and their already loaded variants to API responses. */
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface ProductResponseMapper {
    /** Builds product details with the supplied image URL and SKU rows. */
    ProductDetail detail(Product product, String imageUrl, List<ProductDetail.SkuDetail> skus);

    /** Builds the summary row for administrative lists and public offers. */
    ProductListPage.Item item(Product product, String imageUrl, List<ProductDetail.SkuDetail> skus);

    /** Copies the stored variant fields shared by the list and detail responses. */
    ProductDetail.SkuDetail sku(ProductSku sku);
}
