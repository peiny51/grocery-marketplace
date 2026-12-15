package com.marketplace.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.support.TestDatabaseGuard;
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
class AdminSessionTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;

    /** Verifies anonymous protection, invalid and valid login, CSRF enforcement, and logout. */
    @Test
    void protectsAdminWithSessionAndCsrf() throws Exception {
        mvc.perform(get("/api/admin/products")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/categories")).andExpect(status().isOk());

        var csrf = mvc.perform(get("/api/admin/session/csrf"))
                .andExpect(status().isOk()).andReturn();
        var session = csrf.getResponse().getCookie("SESSION");
        var token = json.readTree(csrf.getResponse().getContentAsString());
        String header = token.get("headerName").asText();
        String value = token.get("token").asText();

        mvc.perform(post("/api/admin/session/login").cookie(session)
                .header(header, value).param("username", "catalog-test").param("password", "incorrect"))
                .andExpect(status().isUnauthorized());
        var login = mvc.perform(post("/api/admin/session/login").cookie(session)
                .header(header, value).param("username", "catalog-test").param("password", "integration-test-pass"))
                .andExpect(status().isNoContent()).andReturn();
        var authenticated = login.getResponse().getCookie("SESSION");
        mvc.perform(get("/api/admin/session").cookie(authenticated))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value("catalog-test"));
        mvc.perform(get("/api/admin/products").cookie(authenticated)).andExpect(status().isOk());
        mvc.perform(get("/api/customer/session").cookie(authenticated)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT max_inactive_interval FROM spring_session WHERE principal_name = ?",
                Integer.class, "catalog-test")).isEqualTo(1800);
        mvc.perform(post("/api/admin/categories").cookie(authenticated).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Unauthorised write\",\"enabled\":true}"))
                .andExpect(status().isForbidden());

        var afterLogin = mvc.perform(get("/api/admin/session/csrf").cookie(authenticated))
                .andExpect(status().isOk()).andReturn();
        var newToken = json.readTree(afterLogin.getResponse().getContentAsString());
        mvc.perform(post("/api/admin/session/logout").cookie(authenticated)
                .header(newToken.get("headerName").asText(), newToken.get("token").asText()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/admin/session")).andExpect(status().isUnauthorized());
    }
}
