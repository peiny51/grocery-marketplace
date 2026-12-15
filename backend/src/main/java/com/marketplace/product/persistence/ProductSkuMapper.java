package com.marketplace.product.persistence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** Provides persistence operations for product_skus. */
@Mapper
public interface ProductSkuMapper extends BaseMapper<ProductSku> {
}
