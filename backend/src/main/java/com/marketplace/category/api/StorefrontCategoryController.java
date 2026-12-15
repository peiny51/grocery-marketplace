package com.marketplace.category.api;

import com.marketplace.category.service.CategoryService;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposes the two-level category directory for shopping pages. */
@RestController
@RequestMapping("/api/categories")
public class StorefrontCategoryController {
    private final CategoryService service;

    /** Supplies the category service used to read the shopping directory. */
    public StorefrontCategoryController(CategoryService service) {
        this.service = service;
    }

    /** Returns visible departments and subcategories in name order. */
    @GetMapping
    public List<CategoryLink> list() {
        return service.listForStorefront().stream()
                // Use only the fields the storefront needs to display links.
                .map(category -> new CategoryLink(category.getId(), category.getName(), category.getParentId()))
                .toList();
    }

    /** Describes a storefront category and its optional parent. */
    public record CategoryLink(long id, String name, Long parentId) {
    }
}
