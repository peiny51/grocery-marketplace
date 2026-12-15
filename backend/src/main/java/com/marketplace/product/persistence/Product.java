package com.marketplace.product.persistence;

import com.marketplace.common.persistence.JsonbTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Getter;
import lombok.Setter;

/** Maps a row in the products table. */
@Getter
@Setter
@TableName(value = "products", autoResultMap = true)
public class Product {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long categoryId;
    private String name;
    private String description;
    private String imageKey;
    private String status;
    @TableField(typeHandler = JsonbTypeHandler.class)
    private JsonNode attributes;

    /** Allows MyBatis to instantiate a product when reading a database row. */
    public Product() {
    }

    /**
     * Initializes a draft product before the database assigns its ID.
     *
     * @param categoryId the selected category ID
     * @param name the normalized product name
     * @param description the optional plain-text description
     * @param attributes the validated product attributes
     */
    public Product(Long categoryId, String name, String description, JsonNode attributes) {
        this.categoryId = categoryId;
        this.name = name;
        this.description = description;
        this.status = "DRAFT";
        this.attributes = attributes;
    }
}
