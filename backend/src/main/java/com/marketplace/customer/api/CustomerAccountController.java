package com.marketplace.customer.api;

import com.marketplace.customer.api.CustomerAccountView.*;
import com.marketplace.customer.service.CustomerAccountService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.security.Principal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/customer")
public class CustomerAccountController {
    private final CustomerAccountService accounts;

    /** Receives the operations for a signed-in customer's private account. */
    public CustomerAccountController(CustomerAccountService accounts) {
        this.accounts = accounts;
    }

    /** Reads the signed-in account profile. */
    @GetMapping("/profile")
    public Profile profile(Principal principal) {
        return accounts.profile(principal.getName());
    }

    /** Updates the signed-in account profile. */
    @PutMapping("/profile")
    public Profile saveProfile(Principal principal, @Valid @RequestBody ProfileEdit form) {
        return accounts.saveProfile(principal.getName(), form);
    }

    /** Verifies and replaces the signed-in customer's password. */
    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(Principal principal, HttpSession session, @Valid @RequestBody PasswordChange form) {
        accounts.changePassword(principal.getName(), session.getId(), form);
    }

    /** Reads the current account's address book. */
    @GetMapping("/addresses")
    public List<Address> addresses(Principal principal) {
        return accounts.addresses(principal.getName());
    }

    /** Adds an address to the current customer's address book. */
    @PostMapping("/addresses")
    public List<Address> addAddress(Principal principal, @Valid @RequestBody AddressEdit form) {
        return accounts.saveAddress(principal.getName(), null, form);
    }

    /** Edits an owned address. */
    @PutMapping("/addresses/{id}")
    public List<Address> updateAddress(Principal principal, @PathVariable @Positive long id, @Valid @RequestBody AddressEdit form) {
        return accounts.saveAddress(principal.getName(), id, form);
    }

    /** Deletes an owned address. */
    @DeleteMapping("/addresses/{id}")
    public List<Address> deleteAddress(Principal principal, @PathVariable @Positive long id) {
        return accounts.deleteAddress(principal.getName(), id);
    }
}
