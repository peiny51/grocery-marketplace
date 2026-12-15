package com.marketplace.customer.persistence;

import com.marketplace.customer.api.CustomerAccountView.*;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Persists account data that is scoped to an authenticated customer ID. */
@Mapper
public interface CustomerAccountMapper {
    String ADDRESS_COLUMNS = "id, recipient, line_one, line_two, city, province, postal_code, is_default, phone";

    /** Resolves the current login identity for customer-owned reads. */
    @Select("SELECT id FROM customers WHERE email = #{email}")
    Long id(String email);

    /** Locks the customer while an update affects account-wide invariants. */
    @Select("SELECT id, email, password_hash FROM customers WHERE email = #{email} FOR UPDATE")
    Customer lockCustomer(String email);

    /** Reads the customer's editable profile without loading the password hash. */
    @Select("SELECT email, display_name, phone FROM customers WHERE email = #{email}")
    Profile profile(String email);

    /** Replaces editable profile values, leaving the verified login identity intact. */
    @Update("UPDATE customers SET display_name = NULLIF(btrim(#{form.displayName}), ''), phone = NULLIF(btrim(#{form.phone}), '') WHERE email = #{email}")
    int saveProfile(String email, ProfileEdit form);

    /** Replaces the password hash after the service verifies the existing credentials. */
    @Update("UPDATE customers SET password_hash = #{hash} WHERE id = #{id}")
    void changePassword(long id, String hash);

    /** Lists visible addresses owned by a customer. */
    @Select("SELECT " + ADDRESS_COLUMNS + " FROM customer_addresses WHERE customer_id = #{customerId} ORDER BY is_default DESC, id")
    List<Address> addresses(long customerId);

    /** Checks ownership before changing or deleting an address. */
    @Select("SELECT " + ADDRESS_COLUMNS + " FROM customer_addresses WHERE id = #{id} AND customer_id = #{customerId}")
    Address address(long customerId, long id);

    /** Clears the existing default before choosing another address. */
    @Update("UPDATE customer_addresses SET is_default = false WHERE customer_id = #{customerId} AND is_default")
    void clearDefault(long customerId);

    /** Inserts a new address with the selected default state. */
    @Insert("""
            INSERT INTO customer_addresses (customer_id, recipient, line_one, line_two, city, province, postal_code, is_default, phone)
            VALUES (#{customerId}, btrim(#{form.recipient}), btrim(#{form.lineOne}), NULLIF(btrim(#{form.lineTwo}), ''),
                    btrim(#{form.city}), btrim(#{form.province}), upper(btrim(#{form.postalCode})), #{makeDefault}, NULLIF(btrim(#{form.phone}), ''))
            """)
    void insertAddress(long customerId, AddressEdit form, boolean makeDefault);

    /** Updates a previously owned address. */
    @Update("""
            UPDATE customer_addresses
            SET recipient = btrim(#{form.recipient}), line_one = btrim(#{form.lineOne}), line_two = NULLIF(btrim(#{form.lineTwo}), ''),
                city = btrim(#{form.city}), province = btrim(#{form.province}), postal_code = upper(btrim(#{form.postalCode})),
                is_default = #{makeDefault}, phone = NULLIF(btrim(#{form.phone}), '')
            WHERE id = #{id} AND customer_id = #{customerId}
            """)
    void updateAddress(long customerId, long id, AddressEdit form, boolean makeDefault);

    /** Deletes an address owned by the current customer. */
    @Delete("DELETE FROM customer_addresses WHERE customer_id = #{customerId} AND id = #{id}")
    int deleteAddress(long customerId, long id);

    /** Keeps an address selected after the current default is deleted. */
    @Update("""
            UPDATE customer_addresses SET is_default = true WHERE id = (
                SELECT id FROM customer_addresses WHERE customer_id = #{customerId} ORDER BY id LIMIT 1
            )
            """)
    void chooseDefault(long customerId);
}
