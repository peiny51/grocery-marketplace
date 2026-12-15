package com.marketplace.customer.service;

import com.marketplace.customer.api.CustomerAccountView.*;
import com.marketplace.customer.persistence.Customer;
import com.marketplace.customer.persistence.CustomerAccountMapper;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CustomerAccountService {
    private final CustomerAccountMapper accounts;
    private final PasswordEncoder passwords;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;

    /** Receives the account mapper, password hashing and persistent session APIs. */
    public CustomerAccountService(CustomerAccountMapper accounts, PasswordEncoder passwords,
                                  FindByIndexNameSessionRepository<? extends Session> sessions) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.sessions = sessions;
    }

    /** Returns the current customer's profile. */
    public Profile profile(String email) {
        Profile profile = accounts.profile(email);
        if (profile == null) throw unauthorized();
        return profile;
    }

    /** Saves only the fields editable by this customer. */
    @Transactional
    public Profile saveProfile(String email, ProfileEdit form) {
        if (accounts.saveProfile(email, form) != 1) throw unauthorized();
        return profile(email);
    }

    /** Changes the verified password and revokes other sessions after committing the new hash. */
    @Transactional
    public void changePassword(String email, String currentSession, PasswordChange form) {
        Customer customer = locked(email);
        if (!passwords.matches(form.currentPassword(), customer.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect.");
        }
        accounts.changePassword(customer.getId(), passwords.encode(form.newPassword()));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** Revokes the other browsers' sessions after the new password is committed. */
            @Override
            public void afterCommit() {
                for (String id : sessions.findByPrincipalName(email).keySet()) {
                    if (!id.equals(currentSession)) sessions.deleteById(id);
                }
            }
        });
    }

    /** Lists the customer's own addresses, with their default first. */
    public List<Address> addresses(String email) {
        return accounts.addresses(id(email));
    }

    /** Inserts or updates an owned address while maintaining one default for the account. */
    @Transactional
    public List<Address> saveAddress(String email, Long addressId, AddressEdit form) {
        long customer = locked(email).getId();
        Address existing = addressId == null ? null : accounts.address(customer, addressId);
        if (addressId != null && existing == null) throw missingAddress();
        boolean makeDefault = form.defaultAddress()
                || (existing != null && existing.defaultAddress())
                || accounts.addresses(customer).isEmpty();
        if (makeDefault) accounts.clearDefault(customer);
        if (addressId == null) accounts.insertAddress(customer, form, makeDefault);
        else accounts.updateAddress(customer, addressId, form, makeDefault);
        return accounts.addresses(customer);
    }

    /** Deletes an owned address and picks another default if one is needed. */
    @Transactional
    public List<Address> deleteAddress(String email, long addressId) {
        long customer = locked(email).getId();
        Address existing = accounts.address(customer, addressId);
        if (existing == null) throw missingAddress();
        accounts.deleteAddress(customer, addressId);
        if (existing.defaultAddress()) accounts.chooseDefault(customer);
        return accounts.addresses(customer);
    }

    /** Finds the current account for read operations. */
    private long id(String email) {
        Long customer = accounts.id(email);
        if (customer == null) throw unauthorized();
        return customer;
    }

    /** Locks the customer before changing credentials or address defaults. */
    private Customer locked(String email) {
        Customer customer = accounts.lockCustomer(email);
        if (customer == null) throw unauthorized();
        return customer;
    }

    /** Reports a missing or stale authenticated identity. */
    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Customer session is unavailable.");
    }

    /** Reports a missing address without exposing records owned by another account. */
    private static ResponseStatusException missingAddress() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Address not found.");
    }
}
