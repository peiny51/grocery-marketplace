package com.marketplace.customer.security;

import com.marketplace.customer.service.CustomerService;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class CustomerSecurity {
    /** Encodes customer passwords with PBKDF2 and supports the existing administrator's bcrypt format. */
    @Bean
    PasswordEncoder accountPasswordEncoder() {
        String pbkdf2 = "pbkdf2@SpringSecurity_v5_8";
        return new DelegatingPasswordEncoder(pbkdf2, Map.of(
                pbkdf2, Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8(),
                "bcrypt", new BCryptPasswordEncoder()));
    }

    /** Processes customer requests before the catch-all administrator and public catalog chain. */
    @Bean
    @Order(1)
    SecurityFilterChain customerSecurityFilterChain(HttpSecurity http, CustomerService customers, PasswordEncoder passwords)
            throws Exception {
        var provider = new DaoAuthenticationProvider(customers::loadAccount);
        provider.setPasswordEncoder(passwords);

        return http.securityMatcher("/api/customer/**")
                .authenticationManager(new ProviderManager(provider))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/customer/register", "/api/customer/session/csrf",
                                "/api/customer/session/login").permitAll()
                        .anyRequest().hasRole("CUSTOMER"))
                .requestCache(cache -> cache.disable())
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, exception) ->
                        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED)))
                .formLogin(login -> login.loginProcessingUrl("/api/customer/session/login")
                        .usernameParameter("email")
                        // Extend the authenticated customer session, leaving anonymous sessions at the application default.
                        .successHandler((request, response, authentication) -> {
                            request.getSession().setMaxInactiveInterval((int) Duration.ofDays(30).toSeconds());
                            response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                        })
                        .failureHandler((request, response, exception) -> response.setStatus(HttpServletResponse.SC_UNAUTHORIZED)))
                .logout(logout -> logout.logoutUrl("/api/customer/session/logout")
                        .logoutSuccessHandler((request, response, authentication) -> response.setStatus(HttpServletResponse.SC_NO_CONTENT)))
                .build();
    }
}
