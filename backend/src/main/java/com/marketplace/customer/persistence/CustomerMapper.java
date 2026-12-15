package com.marketplace.customer.persistence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** Provides customer account access through MyBatis-Plus. */
@Mapper
public interface CustomerMapper extends BaseMapper<Customer> {
}
