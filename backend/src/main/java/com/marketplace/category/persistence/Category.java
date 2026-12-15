package com.marketplace.category.persistence;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import java.time.OffsetDateTime;

/** Maps the categories table; request DTOs separately restrict editable fields. */
@Getter
@Setter
@TableName("categories")
public class Category {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private Long parentId;
    private Boolean enabled;

    // PostgreSQL supplies timestamps; never overwrite them through an entity update.
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private OffsetDateTime createdAt;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private OffsetDateTime updatedAt;

    /** Allows MyBatis to instantiate a category when reading database rows. */
    public Category() {
    }

    /**
     * Creates a category with the values required for insertion.
     *
     * @param name the trimmed display name
     * @param parentId the root category ID, or null for a root category
     * @param enabled whether the category is enabled
     */
    public Category(String name, Long parentId, Boolean enabled) {
        this.name = name;
        this.parentId = parentId;
        this.enabled = enabled;
    }
}
