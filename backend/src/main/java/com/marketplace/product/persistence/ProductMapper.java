package com.marketplace.product.persistence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** Provides persistence operations for products. */
@Mapper
public interface ProductMapper extends BaseMapper<Product> {
    /** Reads the identity and display fields for a filtered page, excluding product attributes. */
    @Select("""
            <script>
            SELECT id, category_id AS "categoryId", name, status, image_key AS "imageKey"
            FROM products
            <where>
                <if test="categoryId != null">category_id = #{categoryId}</if>
                <if test="keyword != ''">AND strpos(lower(name), lower(#{keyword})) &gt; 0</if>
                <choose>
                    <when test="status == 'SOLD_OUT'">
                        AND status = 'PUBLISHED'
                        AND EXISTS (SELECT 1 FROM product_skus sku WHERE sku.product_id = products.id)
                        AND NOT EXISTS (SELECT 1 FROM product_skus sku
                                        WHERE sku.product_id = products.id AND sku.available_stock &gt; 0)
                    </when>
                    <when test="status != ''">AND status = #{status}</when>
                    <otherwise>AND status != 'ARCHIVED'</otherwise>
                </choose>
                <if test="skuCode != ''">
                    AND EXISTS (SELECT 1 FROM product_skus sku
                                WHERE sku.product_id = products.id AND sku.code = #{skuCode})
                </if>
            </where>
            ORDER BY id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Product> findSummaries(@Param("categoryId") Long categoryId,
                                            @Param("keyword") String keyword,
                                            @Param("status") String status,
                                            @Param("skuCode") String skuCode,
                                            @Param("limit") int limit,
                                            @Param("offset") long offset);

    /** Locks one product while replacing its image or publication state. */
    @Select("SELECT id FROM products WHERE id = #{id} FOR UPDATE")
    Long lockById(@Param("id") long id);

    /** Returns visible products, optionally narrowed to a category, offer, or selected set of IDs. */
    @Select("""
            <script>
            SELECT product.id, product.category_id AS "categoryId", product.name,
                   product.status, product.image_key AS "imageKey"
            FROM products product
            JOIN categories child ON child.id = product.category_id AND child.enabled
            JOIN categories parent ON parent.id = child.parent_id AND parent.enabled
            WHERE product.status = 'PUBLISHED'
            <if test="categoryId != null">
                AND (child.id = #{categoryId} OR parent.id = #{categoryId})
            </if>
            <if test="ids != null">
                AND product.id IN <foreach item="id" collection="ids" open="(" separator="," close=")">#{id}</foreach>
            </if>
            <if test="offers">
                AND EXISTS (SELECT 1 FROM product_skus sku WHERE sku.product_id = product.id
                            AND sku.sale_price IS NOT NULL AND sku.available_stock &gt; 0)
            </if>
            ORDER BY product.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Product> findPublishedSummaries(@Param("categoryId") Long categoryId, @Param("offers") boolean offers,
                                         @Param("ids") List<Long> ids,
                                         @Param("limit") int limit, @Param("offset") long offset);
}
