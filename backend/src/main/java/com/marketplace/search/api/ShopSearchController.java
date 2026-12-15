package com.marketplace.search.api;

import com.marketplace.search.service.ShopSearchService;
import jakarta.validation.constraints.Max;
import java.util.List;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/products")
public class ShopSearchController {
    private final ShopSearchService search;

    /** Connects the product listing endpoint to the Elasticsearch-backed search service. */
    public ShopSearchController(ShopSearchService search) {
        this.search = search;
    }

    /** Accepts storefront filters while keeping requests within the index result window. */
    @GetMapping("/search")
    public ShopSearchPage search(@RequestParam(defaultValue = "") @Size(max = 150) String q,
                                 @RequestParam(required = false) @Positive Long categoryId,
                                 @RequestParam(defaultValue = "false") boolean inStock,
                                 @RequestParam(defaultValue = "RELEVANCE") ShopSearchService.Sort sort,
                                 @RequestParam(defaultValue = "1") @Positive @Max(499) int page) {
        return search.search(q, categoryId, inStock, sort, page);
    }

    /** Provides product names, images and prices for the header's live suggestions. */
    @GetMapping("/suggestions")
    public List<ShopSearchPage.Card> suggest(@RequestParam(defaultValue = "") @Size(max = 150) String q) {
        return search.suggest(q);
    }
}
