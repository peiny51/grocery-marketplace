package com.marketplace.category.api;

import com.marketplace.category.persistence.Category;
import com.marketplace.category.service.CategoryService;

import jakarta.validation.Valid;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.List;

/** Administrative endpoints for managing the category directory. */
@RestController
@RequestMapping("/api/admin/categories")
public class CategoryController {
    private final CategoryService service;

    /** Supplies the category business service through constructor injection. */
    public CategoryController(CategoryService service) {
        this.service = service;
    }

    /** Returns categories ordered by name and then ID. */
    @GetMapping
    public List<Category> list() {
        return service.list();
    }

    /** Returns one category, or HTTP 404 if it is absent. */
    @GetMapping("/{id}")
    public Category get(@PathVariable long id) {
        return service.get(id);
    }

    /** Creates a validated category and returns HTTP 201 with its resource location. */
    @PostMapping
    public ResponseEntity<Category> create(@Valid @RequestBody CreateCategoryRequest request) {
        Category category = service.create(request);
        return ResponseEntity.created(URI.create("/api/admin/categories/" + category.getId())).body(category);
    }

    /** Replaces name and enabled status after input validation. */
    @PutMapping("/{id}")
    public Category update(@PathVariable long id, @Valid @RequestBody UpdateCategoryRequest request) {
        return service.update(id, request);
    }

    /** Removes an existing category and returns HTTP 204 without a response body. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    /** Reports a conflicting category name for writes handled by this controller. */
    @ExceptionHandler(DuplicateKeyException.class)
    public ProblemDetail duplicateName(DuplicateKeyException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Category name already exists.");
    }
}
