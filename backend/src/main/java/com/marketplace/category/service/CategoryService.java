package com.marketplace.category.service;

import com.marketplace.category.persistence.Category;
import com.marketplace.category.persistence.CategoryMapper;
import com.marketplace.category.api.CreateCategoryRequest;
import com.marketplace.category.api.UpdateCategoryRequest;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class CategoryService {
    private final CategoryMapper mapper;

    /** Supplies the database mapper through constructor injection. */
    public CategoryService(CategoryMapper mapper) {
        this.mapper = mapper;
    }

    /** Lists all categories by name and then ID using the database collation. */
    public List<Category> list() {
        return mapper.selectList(Wrappers.<Category>lambdaQuery()
                .orderByAsc(Category::getName, Category::getId));
    }

    /** Returns enabled departments and enabled subcategories of those departments. */
    public List<Category> listForStorefront() {
        List<Category> enabled = mapper.selectList(Wrappers.<Category>lambdaQuery()
                .eq(Category::getEnabled, true)
                .orderByAsc(Category::getName, Category::getId));

        // Use the same result set for parent and child visibility.
        Set<Long> departmentIds = enabled.stream()
                .filter(category -> category.getParentId() == null)
                .map(Category::getId)
                .collect(Collectors.toSet());
        return enabled.stream()
                .filter(category -> category.getParentId() == null || departmentIds.contains(category.getParentId()))
                .toList();
    }

    /** Finds a category or reports a missing resource. */
    public Category get(long id) {
        Category category = mapper.selectById(id);
        if (category == null) throw new CategoryNotFoundException();
        return category;
    }

    /** Trims the name and creates a root category or subcategory. */
    @Transactional
    public Category create(CreateCategoryRequest request) {
        if (request.parentId() != null && get(request.parentId()).getParentId() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The parent must be a top-level category.");
        }
        Category category = new Category(
                request.name().strip(),
                request.parentId(),
                request.enabled());
        mapper.insert(category);
        // AUTO fills the generated ID; reread database defaults for the API response.
        return get(category.getId());
    }

    /** Replaces display fields; product-dependent restrictions are added with products. */
    @Transactional
    public Category update(long id, UpdateCategoryRequest request) {
        int updated = mapper.update(null, Wrappers.<Category>lambdaUpdate()
                .eq(Category::getId, id)
                .set(Category::getName, request.name().strip())
                .set(Category::getEnabled, request.enabled())
                // Constant SQL preserves the existing database-generated update time behavior.
                .setSql("updated_at = clock_timestamp()"));
        if (updated == 0) throw new CategoryNotFoundException();
        return get(id);
    }

    /** Deletes an existing category; PostgreSQL protects categories referenced by children or products. */
    @Transactional
    public void delete(long id) {
        if (mapper.deleteById(id) == 0) throw new CategoryNotFoundException();
    }
}
