package com.marketplace.customer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.support.TestDatabaseGuard;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"marketplace.admin.username=catalog-test", "marketplace.admin.password=integration-test-pass"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class CustomerSessionTest {
    private static final String BASE = "/api/customer";
    private static final String EMAIL = "session-customer@example.test";
    private static final String PASSWORD = "demo-password-only";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;

    /** Removes only the test customer's records from the guarded PostgreSQL database. */
    @AfterEach
    void removeCustomer() {
        jdbc.update("DELETE FROM spring_session WHERE principal_name = ?", EMAIL);
        jdbc.update("DELETE FROM customers WHERE email = ?", EMAIL);
    }

    /** Exercises signup, persistent cookie reuse, role boundaries, and session invalidation. */
    @Test
    void customerStaysSignedInUntilLogout() throws Exception {
        var credentials = Map.of("email", "Session-Customer@Example.Test", "password", PASSWORD);
        String registration = json.writeValueAsString(credentials);
        mvc.perform(get(BASE + "/session")).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/register").contentType(MediaType.APPLICATION_JSON).content(registration))
                .andExpect(status().isForbidden());

        var csrfResponse = mvc.perform(get(BASE + "/session/csrf")).andExpect(status().isOk()).andReturn();
        Cookie anonymous = csrfResponse.getResponse().getCookie("SESSION");
        assertThat(anonymous).isNotNull();
        var csrf = json.readTree(csrfResponse.getResponse().getContentAsString());
        String header = csrf.get("headerName").asText();
        String token = csrf.get("token").asText();

        mvc.perform(post(BASE + "/register").cookie(anonymous).header(header, token)
                .contentType(MediaType.APPLICATION_JSON).content(registration))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.password").doesNotExist());
        mvc.perform(post(BASE + "/register").cookie(anonymous).header(header, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", EMAIL, "password", PASSWORD))))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT password_hash FROM customers WHERE email = ?", String.class, EMAIL))
                .startsWith("{pbkdf2@SpringSecurity_v5_8}").doesNotContain(PASSWORD);

        mvc.perform(post(BASE + "/session/login").cookie(anonymous).header(header, token)
                .param("email", EMAIL).param("password", "incorrect")).andExpect(status().isUnauthorized());
        var login = mvc.perform(post(BASE + "/session/login").cookie(anonymous).header(header, token)
                .param("email", credentials.get("email")).param("password", PASSWORD))
                .andExpect(status().isNoContent()).andReturn();
        Cookie persistent = login.getResponse().getCookie("SESSION");
        assertThat(persistent).isNotNull();
        assertThat(persistent.getValue()).isNotEqualTo(anonymous.getValue());
        assertThat(persistent.isHttpOnly()).isTrue();
        assertThat(persistent.getMaxAge()).isEqualTo((int) Duration.ofDays(30).toSeconds());
        assertThat(jdbc.queryForObject("SELECT max_inactive_interval FROM spring_session WHERE principal_name = ?",
                Integer.class, EMAIL)).isEqualTo(persistent.getMaxAge());

        // A later request authenticates with the browser cookie and a session read from PostgreSQL.
        mvc.perform(get(BASE + "/session").cookie(persistent))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(EMAIL));
        mvc.perform(get("/api/admin/products").cookie(persistent)).andExpect(status().isForbidden());

        var authenticatedCsrf = mvc.perform(get(BASE + "/session/csrf").cookie(persistent))
                .andExpect(status().isOk()).andReturn();
        var logoutToken = json.readTree(authenticatedCsrf.getResponse().getContentAsString());
        mvc.perform(post(BASE + "/session/logout").cookie(persistent)
                .header(logoutToken.get("headerName").asText(), logoutToken.get("token").asText()))
                .andExpect(status().isNoContent());
        mvc.perform(get(BASE + "/session").cookie(persistent)).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?",
                Integer.class, EMAIL)).isZero();
    }
}
