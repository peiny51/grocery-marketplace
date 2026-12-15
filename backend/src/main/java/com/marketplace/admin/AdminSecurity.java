package com.marketplace.admin;

import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.switchuser.SwitchUserFilter;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration
public class AdminSecurity {
    /** Protects administrative endpoints and uses Spring's session login, logout and CSRF checks. */
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, StaffMapper staff, UserDetailsService adminAccounts,
                                            PasswordEncoder passwords, ObjectProvider<DemoMode> demoMode,
                                            @Value("${spring.session.timeout:30m}") Duration sessionTimeout) throws Exception {
        var provider = new DaoAuthenticationProvider(adminAccounts);
        provider.setPasswordEncoder(passwords);
        var demo = demoMode.getIfAvailable();
        if (demo != null) http.addFilterAfter(demo.filter(), AuthorizationFilter.class);
        return http.authenticationManager(new ProviderManager(provider)).authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/admin/session/csrf", "/api/admin/session/login").permitAll()
                        .requestMatchers(HttpMethod.POST, DemoMode.RESTORE).hasAuthority(SwitchUserFilter.ROLE_PREVIOUS_ADMINISTRATOR)
                        .requestMatchers(DemoMode.BASE, DemoMode.BASE + "/**")
                        .hasAnyAuthority("ROLE_ADMIN", SwitchUserFilter.ROLE_PREVIOUS_ADMINISTRATOR)
                        .requestMatchers("/api/admin/session", "/api/admin/session/logout").access(staffAccess(staff, "ADMIN", "CATALOG", "ORDERS", "DRIVER"))
                        .requestMatchers("/api/admin/categories/**", "/api/admin/products/**", "/api/admin/flash-deals/**")
                        .access(staffAccess(staff, "ADMIN", "CATALOG"))
                        .requestMatchers("/api/admin/orders/**").access(staffAccess(staff, "ADMIN", "ORDERS"))
                        .requestMatchers("/api/admin/my-deliveries/**").access(staffAccess(staff, "DRIVER"))
                        .requestMatchers("/api/admin/staff/**", "/api/admin/delivery-slots/**", "/api/admin/test/**")
                        .access(staffAccess(staff, "ADMIN"))
                        .requestMatchers("/api/admin/**").denyAll()
                        .anyRequest().permitAll())
                // Anonymous view events accept only JSON and never change a signed-in account.
                .csrf(csrf -> csrf.ignoringRequestMatchers(
                        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/products/{id}/views"),
                        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/payments/stripe/webhook")))
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, exception) ->
                        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED)))
                .formLogin(login -> login.loginProcessingUrl("/api/admin/session/login")
                        // A user switching from the storefront to admin receives the shorter admin timeout.
                        .successHandler((request, response, authentication) -> {
                            request.getSession().setMaxInactiveInterval((int) sessionTimeout.toSeconds());
                            response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                        })
                        .failureHandler((request, response, exception) -> response.setStatus(HttpServletResponse.SC_UNAUTHORIZED)))
                .logout(logout -> logout.logoutUrl("/api/admin/session/logout")
                        .logoutSuccessHandler((request, response, authentication) -> response.setStatus(HttpServletResponse.SC_NO_CONTENT)))
                .build();
    }

    /** Checks workstation roles and rejects disabled employees even with an existing session. */
    private static AuthorizationManager<RequestAuthorizationContext> staffAccess(StaffMapper staff, String... roles) {
        return (authentication, context) -> {
            var account = authentication.get();
            boolean allowed = Arrays.stream(roles).anyMatch(role -> account.getAuthorities().stream()
                    .anyMatch(authority -> authority.getAuthority().equals("ROLE_" + role))
                    && ("ADMIN".equals(role) || staff.active(account.getName(), role)));
            return new AuthorizationDecision(allowed);
        };
    }

    /** Preserves the configured owner login and loads additional workforce accounts from PostgreSQL. */
    @Bean
    UserDetailsService adminAccounts(StaffMapper staff, @Value("${marketplace.admin.username:admin}") String username,
                                     @Value("${marketplace.admin.password:}") String password) {
        String ownerHash = password.isBlank() ? null : PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password);
        return login -> {
            // Spring erases credentials on the authenticated principal, so return a fresh owner identity each time.
            if (ownerHash != null && username.equals(login)) {
                return User.withUsername(username).password(ownerHash).roles("ADMIN").build();
            }
            var identity = staff.identity(login.toLowerCase(Locale.ROOT));
            if (identity == null) throw new UsernameNotFoundException("Staff account not found");
            return User.withUsername(identity.username()).password(identity.passwordHash())
                    .disabled(!identity.enabled()).roles(identity.role()).build();
        };
    }
}
