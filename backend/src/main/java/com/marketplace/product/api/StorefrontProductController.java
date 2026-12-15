package com.marketplace.product.api;

import com.marketplace.product.service.ProductService;
import com.marketplace.product.bestsellers.BestSellerService;
import com.marketplace.commerce.api.ProductReview;
import com.marketplace.commerce.service.CommerceService;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/** Reads only published catalog products and their images for the storefront. */
@RestController
@RequestMapping("/api/products")
public class StorefrontProductController {
    private final ProductService service;
    private final CommerceService commerce;
    private final BestSellerService bestSellers;

    /** Supplies the catalog service used to enforce storefront visibility. */
    public StorefrontProductController(ProductService service, CommerceService commerce, BestSellerService bestSellers) {
        this.service = service;
        this.commerce = commerce;
        this.bestSellers = bestSellers;
    }

    /** Returns a page of published products for the selected category. */
    @GetMapping
    public ProductListPage list(@RequestParam @Positive long categoryId,
                                @RequestParam(defaultValue = "1") @Positive int page) {
        return service.listPublished(categoryId, page);
    }

    /** Returns the currently available product offers for the home page. */
    @GetMapping("/offers")
    public List<ProductListPage.Item> listOffers() {
        return service.listOffers();
    }

    /** Returns the recent best sellers with their current storefront cards. */
    @GetMapping("/best-sellers")
    public List<BestSellerService.Item> bestSellers() {
        return bestSellers.list();
    }

    /** Returns one published product and its purchase options. */
    @GetMapping("/{id}")
    public ProductDetail get(@PathVariable long id) {
        return service.getPublished(id);
    }

    /** Reads ratings and reviews only for a product visible in the storefront. */
    @GetMapping("/{id}/reviews")
    public ProductReview.Page reviews(@PathVariable @Positive long id) {
        service.getPublished(id);
        return commerce.reviews(id);
    }

    /** Reads the compressed JPEG for a product visible to shoppers. */
    @GetMapping(value = "/{id}/image", produces = MediaType.IMAGE_JPEG_VALUE)
    public Resource image(@PathVariable long id) {
        return service.readPublishedImage(id);
    }
}
