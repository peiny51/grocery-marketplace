package com.marketplace.admin;

import org.springframework.security.core.Authentication;
import java.util.Map;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.authentication.switchuser.SwitchUserFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/session")
public class AdminSessionController {
    /** Returns the session-bound CSRF token for the same-origin administration UI. */
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    /** Confirms the active administrative session and returns its username. */
    @GetMapping
    public Map<String, String> current(Authentication account) {
        return Map.of("username", account.getName(), "role", accountRole(account));
    }

    /** Reads the active role while disregarding the authority used to restore a demo session. */
    static String accountRole(Authentication account) {
        return account.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("ROLE_") && !SwitchUserFilter.ROLE_PREVIOUS_ADMINISTRATOR.equals(authority))
                .findFirst().orElseThrow().substring("ROLE_".length());
    }
}
