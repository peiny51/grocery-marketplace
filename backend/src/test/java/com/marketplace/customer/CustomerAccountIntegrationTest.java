package com.marketplace.customer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.support.TestDatabaseGuard;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class CustomerAccountIntegrationTest {
    private static final String BASE = "/api/customer";
    private static final String FIRST = "account-first@example.test";
    private static final String SECOND = "account-second@example.test";
    private static final String OLD = "account-old-password";
    private static final String NEW = "account-new-password";
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder passwords;

    /** Removes the account fixtures created by this run. */
    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM spring_session WHERE principal_name IN (?, ?)", FIRST, SECOND);
        jdbc.update("DELETE FROM customers WHERE email IN (?, ?)", FIRST, SECOND);
    }

    /** Exercises owned profile and address operations and revokes other sessions after password change. */
    @Test
    void managesOnlyTheSignedInAccount() throws Exception {
        String hash = passwords.encode(OLD);
        jdbc.update("INSERT INTO customers (email, password_hash) VALUES (?, ?), (?, ?)", FIRST, hash, SECOND, hash);
        Cookie first = login(FIRST, OLD, 204);
        Cookie otherBrowser = login(FIRST, OLD, 204);
        Cookie second = login(SECOND, OLD, 204);

        var csrf = token(first);
        mvc.perform(put(BASE + "/profile").cookie(first).header(header(csrf), value(csrf))
                .contentType(MediaType.APPLICATION_JSON).content("{\"displayName\":\" Ada \",\"phone\":\"555 0101\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Ada"));
        mvc.perform(get(BASE + "/profile").cookie(second))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").isEmpty());

        String address = """
                {"recipient":"Ada","lineOne":"1 Market Street","lineTwo":"","city":"Calgary",
                 "province":"AB","postalCode":"t2p 1j9","defaultAddress":false}
                """;
        JsonNode addresses = json.readTree(mvc.perform(post(BASE + "/addresses").cookie(first)
                .header(header(csrf), value(csrf)).contentType(MediaType.APPLICATION_JSON).content(address))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].defaultAddress").value(true))
                .andReturn().getResponse().getContentAsString());
        long original = addresses.get(0).get("id").asLong();
        mvc.perform(post(BASE + "/addresses").cookie(first).header(header(csrf), value(csrf))
                .contentType(MediaType.APPLICATION_JSON).content(address.replace("Market Street", "Maple Street").replace("false", "true")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].lineOne").value("1 Maple Street"))
                .andExpect(jsonPath("$[0].defaultAddress").value(true)).andExpect(jsonPath("$[1].defaultAddress").value(false));
        var secondToken = token(second);
        mvc.perform(put(BASE + "/addresses/" + original).cookie(second).header(header(secondToken), value(secondToken))
                .contentType(MediaType.APPLICATION_JSON).content(address)).andExpect(status().isNotFound());

        mvc.perform(put(BASE + "/password").cookie(first).header(header(csrf), value(csrf))
                .contentType(MediaType.APPLICATION_JSON).content("{\"currentPassword\":\"incorrect\",\"newPassword\":\"" + NEW + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(BASE + "/password").cookie(first).header(header(csrf), value(csrf))
                .contentType(MediaType.APPLICATION_JSON).content("{\"currentPassword\":\"" + OLD + "\",\"newPassword\":\"" + NEW + "\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(BASE + "/session").cookie(first)).andExpect(status().isOk());
        mvc.perform(get(BASE + "/session").cookie(otherBrowser)).andExpect(status().isUnauthorized());
        login(FIRST, OLD, 401);
        login(FIRST, NEW, 204);
    }

    /** Signs in through the actual Spring Security filter chain. */
    private Cookie login(String email, String password, int status) throws Exception {
        var initial = mvc.perform(get(BASE + "/session/csrf")).andExpect(status().isOk()).andReturn();
        var csrf = json.readTree(initial.getResponse().getContentAsString());
        return mvc.perform(post(BASE + "/session/login").cookie(initial.getResponse().getCookie("SESSION"))
                .header(header(csrf), value(csrf)).param("email", email).param("password", password))
                .andExpect(status().is(status)).andReturn().getResponse().getCookie("SESSION");
    }

    /** Reads a token for a signed-in browser's next form submission. */
    private JsonNode token(Cookie session) throws Exception {
        return json.readTree(mvc.perform(get(BASE + "/session/csrf").cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    /** Reads the CSRF header name returned by Spring Security. */
    private static String header(JsonNode token) {
        return token.get("headerName").asText();
    }

    /** Reads the current CSRF value for an authenticated form post. */
    private static String value(JsonNode token) {
        return token.get("token").asText();
    }
}
