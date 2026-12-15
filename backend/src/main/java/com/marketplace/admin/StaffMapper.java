package com.marketplace.admin;

import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Reads workforce identities and manages their enabled state. */
@Mapper
public interface StaffMapper {
    /** Reads one identity for staff login. */
    @Select("SELECT username, password_hash, role, enabled FROM staff_accounts WHERE username = #{username}")
    Identity identity(String username);

    /** Checks role and enabled state again for a previously authenticated session. */
    @Select("SELECT EXISTS (SELECT 1 FROM staff_accounts WHERE username = #{username} AND role = #{role} AND enabled)")
    boolean active(String username, String role);

    /** Lists staff without exposing password hashes. */
    @Select("SELECT id, username, display_name, role, enabled FROM staff_accounts ORDER BY display_name, id")
    List<Account> list();

    /** Lists enabled delivery staff for an order assignment. */
    @Select("SELECT id, display_name FROM staff_accounts WHERE role = 'DRIVER' AND enabled ORDER BY display_name, id")
    List<Driver> availableDrivers();

    /** Identifies an enabled delivery employee by ID. */
    @Select("SELECT EXISTS (SELECT 1 FROM staff_accounts WHERE id = #{id} AND role = 'DRIVER' AND enabled)")
    boolean activeDriver(long id);

    /** Creates an account with an already hashed password. */
    @Insert("""
            INSERT INTO staff_accounts (username, display_name, password_hash, role)
            VALUES (#{username}, #{displayName}, #{passwordHash}, #{role}) ON CONFLICT (username) DO NOTHING
            """)
    int insert(String username, String displayName, String passwordHash, String role);

    /** Resolves the principal name used to invalidate an employee's active sessions. */
    @Select("SELECT username FROM staff_accounts WHERE id = #{id}")
    String username(long id);

    /** Activates or disables an existing staff account. */
    @Update("UPDATE staff_accounts SET enabled = #{enabled} WHERE id = #{id}")
    int setEnabled(long id, boolean enabled);

    /** Contains the fields required to validate credentials. */
    record Identity(String username, String passwordHash, String role, boolean enabled) { }
    /** Returns the editable staff directory entry. */
    record Account(long id, String username, String displayName, String role, boolean enabled) { }
    /** Identifies a selectable driver in the assignment tool. */
    record Driver(long id, String displayName) { }
}
