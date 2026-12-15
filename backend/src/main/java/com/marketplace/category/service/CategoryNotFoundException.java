package com.marketplace.category.service;

public class CategoryNotFoundException extends RuntimeException {
    /** Describes an absent category without exposing database details. */
    public CategoryNotFoundException() {
        super("Category not found.");
    }
}
