package com.marketplace.customer.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Provides customer-owned profile and address representations. */
public class CustomerAccountView {
    /** Groups the account API records. */
    private CustomerAccountView() { }

    /** Returns only the signed-in customer's public profile fields. */
    public record Profile(String email, String displayName, String phone) { }

    /** Accepts the editable parts of a profile. */
    public record ProfileEdit(@Size(max = 100) String displayName, @Size(max = 30) String phone) { }

    /** Accepts the current and replacement password for a signed-in customer. */
    public record PasswordChange(@NotBlank @Size(max = 128) String currentPassword,
                                 @NotBlank @Size(min = 8, max = 128) String newPassword) { }

    /** Describes one Canadian address belonging to this account. */
    public record Address(long id, String recipient, String lineOne, String lineTwo,
                          String city, String province, String postalCode, boolean defaultAddress, String phone) { }

    /** Validates printed address fields without taking an owner or ID from the form. */
    public record AddressEdit(@NotBlank @Size(max = 100) String recipient,
                              @NotBlank @Size(max = 150) String lineOne, @Size(max = 150) String lineTwo,
                              @NotBlank @Size(max = 100) String city, @NotBlank @Size(max = 50) String province,
                              @NotBlank @Size(max = 20) String postalCode, boolean defaultAddress, @Size(max = 30) String phone) { }
}
