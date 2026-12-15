package com.marketplace.customer.persistence;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;

/** Maps customer credentials without exposing them as API response fields. */
@Getter
@TableName("customers")
public class Customer {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String email;
    private String passwordHash;

    /** Allows MyBatis to populate fields retrieved from PostgreSQL. */
    public Customer() {
    }

    /**
     * Creates an account record before the database assigns its ID.
     *
     * @param email the normalized email address
     * @param passwordHash the one-way password encoding
     */
    public Customer(String email, String passwordHash) {
        this.email = email;
        this.passwordHash = passwordHash;
    }
}
