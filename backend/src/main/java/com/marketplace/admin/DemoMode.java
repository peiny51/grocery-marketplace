package com.marketplace.admin;

import com.marketplace.customer.service.CustomerService;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.switchuser.SwitchUserFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Offers a fixed set of local demo identities to an authenticated administrator. */
@RestController
@Profile("dev & !test & !prod & !production")
@ConditionalOnProperty(name = "marketplace.demo.enabled", havingValue = "true")
class DemoMode {
    static final String BASE = "/api/admin/demo";
    static final String SWITCH = BASE + "/switch";
    static final String RESTORE = BASE + "/restore";

    private final Map<String, String> identities;
    private final UserDetailsService staff;
    private final CustomerService customers;

    /** Restricts demo mode to a loopback server and keeps the configured identities on the server. */
    DemoMode(@Value("${server.address:}") String address,
             @Value("${local.demo.customer.email:}") String customer,
             @Value("${local.demo.catalog.username:}") String catalog,
             @Value("${local.demo.orders.username:}") String orders,
             @Value("${local.demo.driver.username:}") String driver,
             @Qualifier("adminAccounts") UserDetailsService staff, CustomerService customers) {
        if (!List.of("127.0.0.1", "::1", "localhost").contains(address)) {
            throw new IllegalStateException("Demo mode requires a loopback server address.");
        }
        this.identities = Map.of("CUSTOMER", customer, "CATALOG", catalog, "ORDERS", orders, "DRIVER", driver);
        this.staff = staff;
        this.customers = customers;
    }

    /** Reports the current role and configured menu choices without exposing account names. */
    @GetMapping(BASE)
    Map<String, Object> status(Authentication account) {
        var roles = new ArrayList<String>();
        roles.add("ADMIN");
        for (String role : List.of("CUSTOMER", "CATALOG", "ORDERS", "DRIVER")) {
            if (!identities.get(role).isBlank()) roles.add(role);
        }
        return Map.of("current", AdminSessionController.accountRole(account), "roles", roles);
    }

    /** Creates a filter for the authorized POST requests that switch and restore the same session. */
    SwitchUserFilter filter() {
        var filter = new SwitchUserFilter();
        var paths = PathPatternRequestMatcher.withDefaults();
        filter.setSwitchUserMatcher(paths.matcher(HttpMethod.POST, SWITCH));
        filter.setExitUserMatcher(paths.matcher(HttpMethod.POST, RESTORE));
        filter.setUsernameParameter("role");
        filter.setUserDetailsService(this::loadIdentity);
        filter.setSecurityContextRepository(new HttpSessionSecurityContextRepository());
        // The frontend navigates after success so it can reload all role-specific state.
        filter.setSuccessHandler((request, response, account) -> response.setStatus(HttpServletResponse.SC_NO_CONTENT));
        filter.setFailureHandler((request, response, failure) -> response.setStatus(HttpServletResponse.SC_CONFLICT));
        filter.afterPropertiesSet();
        return filter;
    }

    /** Resolves an allowed role to a current account, rejecting mismatches and discarding its password hash. */
    private UserDetails loadIdentity(String role) {
        String username = identities.get(role);
        if (username == null || username.isBlank()) throw new UsernameNotFoundException("Demo role is unavailable.");
        var account = "CUSTOMER".equals(role) ? customers.loadAccount(username) : staff.loadUserByUsername(username);
        // A misconfigured staff entry must never turn into an administrator switch.
        if (account.getAuthorities().size() != 1
                || !account.getAuthorities().iterator().next().getAuthority().equals("ROLE_" + role)) {
            throw new UsernameNotFoundException("Demo role is unavailable.");
        }
        if (account instanceof CredentialsContainer credentials) credentials.eraseCredentials();
        return account;
    }
}
