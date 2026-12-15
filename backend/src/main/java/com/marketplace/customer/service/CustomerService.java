package com.marketplace.customer.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.marketplace.customer.api.RegisterCustomerRequest;
import com.marketplace.customer.persistence.Customer;
import com.marketplace.customer.persistence.CustomerMapper;
import java.util.Locale;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CustomerService {
    private final CustomerMapper customers;
    private final PasswordEncoder passwords;

    /** Receives the account mapper and Spring Security password encoder. */
    public CustomerService(CustomerMapper customers, PasswordEncoder passwords) {
        this.customers = customers;
        this.passwords = passwords;
    }

    /** Stores a normalized email and encoded password, returning only the public account email. */
    public String register(RegisterCustomerRequest request) {
        String email = normalizeEmail(request.email());
        try {
            customers.insert(new Customer(email, passwords.encode(request.password())));
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account already uses this email address.");
        }
        return email;
    }

    /** Loads the customer identity for Spring Security's password verification. */
    public UserDetails loadAccount(String email) {
        Customer customer = customers.selectOne(Wrappers.<Customer>lambdaQuery()
                .eq(Customer::getEmail, normalizeEmail(email)));
        if (customer == null) throw new UsernameNotFoundException("Customer account not found.");
        return User.withUsername(customer.getEmail()).password(customer.getPasswordHash()).roles("CUSTOMER").build();
    }

    /** Applies the same case normalization at registration and sign-in. */
    private static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
