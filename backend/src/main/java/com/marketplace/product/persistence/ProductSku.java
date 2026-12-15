package com.marketplace.product.persistence;

import com.marketplace.common.persistence.JsonbTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/** Maps a row in the product_skus table. */
@Getter
@Setter
@TableName(value = "product_skus", autoResultMap = true)
public class ProductSku {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long productId;
    private String code;
    private BigDecimal price;
    private BigDecimal salePrice;
    private Integer availableStock;
    @TableField(typeHandler = JsonbTypeHandler.class)
    private JsonNode specifications;

    /** Allows MyBatis to instantiate a SKU when reading a database row. */
    public ProductSku() {
    }

    /**
     * Initializes a SKU before the database assigns its ID and initial stock.
     *
     * @param productId the persisted parent product ID
     * @param code the normalized SKU code
     * @param specifications the validated variant specifications
     * @param price the validated SKU price
     */
    public ProductSku(Long productId, String code, JsonNode specifications, BigDecimal price) {
        this.productId = productId;
        this.code = code;
        this.specifications = specifications;
        this.price = price;
    }
}
