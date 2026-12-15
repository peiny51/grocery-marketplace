package com.marketplace.category.persistence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** Provides standard CRUD for categories. */
@Mapper
public interface CategoryMapper extends BaseMapper<Category> {
}
