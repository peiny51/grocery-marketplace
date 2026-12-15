package com.marketplace.customer.api;

import com.marketplace.customer.service.CustomerService;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.switchuser.SwitchUserFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/customer")
public class CustomerController {
    private final CustomerService customers;

    /** Receives the service that registers customer accounts. */
    public CustomerController(CustomerService customers) {
        this.customers = customers;
    }

    /** Creates a customer account and returns its email address. */
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, String> register(@Valid @RequestBody RegisterCustomerRequest request) {
        return Map.of("email", customers.register(request));
    }

    /** Returns the signed-in email and identifies a switched session for guest-cart isolation. */
    @GetMapping("/session")
    public Map<String, Object> current(Authentication account) {
        boolean demo = account.getAuthorities().stream().anyMatch(authority ->
                SwitchUserFilter.ROLE_PREVIOUS_ADMINISTRATOR.equals(authority.getAuthority()));
        return demo ? Map.of("email", account.getName(), "demo", true) : Map.of("email", account.getName());
    }

    /** Returns the session-bound token for same-origin customer requests. */
    @GetMapping("/session/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }
}
