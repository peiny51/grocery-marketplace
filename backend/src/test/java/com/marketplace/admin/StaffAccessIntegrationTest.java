package com.marketplace.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.support.TestDatabaseGuard;
import jakarta.servlet.http.Cookie;
import java.util.Map;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"marketplace.admin.username=catalog-test", "marketplace.admin.password=integration-test-pass"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class StaffAccessIntegrationTest {
    private static final String BASE = "/api/admin";
    private static final String PASSWORD = "integration-test-pass";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwords;
    private Long customer;
    private Long slot;

    /** Cleans the isolated order, employee accounts and persistent test sessions. */
    @AfterEach
    void cleanUp() {
        if (customer != null) {
            jdbc.update("DELETE FROM customer_orders WHERE customer_id = ?", customer);
            jdbc.update("DELETE FROM customers WHERE id = ?", customer);
        }
        if (slot != null) jdbc.update("DELETE FROM delivery_slots WHERE id = ?", slot);
        jdbc.update("DELETE FROM spring_session WHERE principal_name LIKE 'staff-access-%'");
        jdbc.update("DELETE FROM staff_accounts WHERE username LIKE 'staff-access-%'");
    }

    /** Exercises real session roles, dispatch assignment, scoped reads, transitions, and revocation. */
    @Test
    void limitsWorkspacesAndDeliveriesToTheResponsibleEmployee() throws Exception {
        Cookie owner = login("catalog-test");
        create(owner, "catalog", "CATALOG");
        create(owner, "orders", "ORDERS");
        create(owner, "first", "DRIVER");
        create(owner, "second", "DRIVER");
        Cookie catalog = login("staff-access-catalog");
        Cookie clerk = login("staff-access-orders");
        Cookie first = login("staff-access-first");
        Cookie second = login("staff-access-second");

        mvc.perform(get(BASE + "/session").cookie(first)).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("DRIVER"));
        mvc.perform(get(BASE + "/products").cookie(catalog)).andExpect(status().isOk());
        mvc.perform(get(BASE + "/categories").cookie(catalog)).andExpect(status().isOk());
        mvc.perform(get(BASE + "/orders").cookie(catalog)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/orders").cookie(clerk)).andExpect(status().isOk());
        mvc.perform(get(BASE + "/staff").cookie(clerk)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/products").cookie(clerk)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/orders").cookie(first)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/my-deliveries").cookie(clerk)).andExpect(status().isForbidden());
        mvc.perform(write(first, post(BASE + "/products"), Map.of())).andExpect(status().isForbidden());
        mvc.perform(write(first, put(BASE + "/categories/1"), Map.of())).andExpect(status().isForbidden());

        mvc.perform(get(BASE + "/delivery-slots").cookie(owner)).andExpect(status().isOk());
        mvc.perform(get(BASE + "/delivery-slots").cookie(catalog)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/delivery-slots").cookie(clerk)).andExpect(status().isForbidden());
        mvc.perform(write(first, put(BASE + "/delivery-slots/1"), Map.of())).andExpect(status().isForbidden());

        long order = paidDelivery();
        long driver = jdbc.queryForObject("SELECT id FROM staff_accounts WHERE username = 'staff-access-first'", Long.class);
        long otherDriver = jdbc.queryForObject("SELECT id FROM staff_accounts WHERE username = 'staff-access-second'", Long.class);
        String date = jdbc.queryForObject("""
                SELECT (starts_at AT TIME ZONE time_zone)::date::text FROM order_deliveries WHERE order_id = ?
                """, String.class, order);
        mvc.perform(get(BASE + "/orders").param("filter", "DELIVERY").param("date", date).cookie(clerk))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id == " + order + ")]").isNotEmpty());
        mvc.perform(get(BASE + "/orders").param("filter", "DELIVERY").param("date", "2000-01-01").cookie(clerk))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());

        String assignment = BASE + "/orders/" + order + "/assignment";
        String stop = BASE + "/my-deliveries/" + order;
        mvc.perform(get(stop).cookie(first)).andExpect(status().isNotFound());
        mvc.perform(write(clerk, put(assignment), Map.of("driverId", driver))).andExpect(status().isOk());
        mvc.perform(get(BASE + "/my-deliveries").cookie(first))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(order));
        mvc.perform(get(BASE + "/my-deliveries").cookie(second))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(stop).cookie(first)).andExpect(status().isOk())
                .andExpect(jsonPath("$.lineOne").value("100 Demo Street"))
                .andExpect(jsonPath("$.items[0].productName").value("Fixture groceries"))
                .andExpect(jsonPath("$.items[0].unitPrice").doesNotExist()).andExpect(jsonPath("$.customerEmail").doesNotExist());
        mvc.perform(get(stop).cookie(second)).andExpect(status().isNotFound());
        mvc.perform(write(second, put(stop + "/status"), Map.of("status", "OUT_FOR_DELIVERY"))).andExpect(status().isNotFound());
        mvc.perform(write(first, put(stop + "/status"), Map.of("status", "DELIVERED"))).andExpect(status().isConflict());
        mvc.perform(write(first, put(stop + "/status"), Map.of("status", "OUT_FOR_DELIVERY")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stop.status").value("OUT_FOR_DELIVERY"));
        String dispatched = jdbc.queryForObject("SELECT dispatched_at::text FROM order_deliveries WHERE order_id = ?", String.class, order);
        mvc.perform(write(first, put(stop + "/status"), Map.of("status", "OUT_FOR_DELIVERY"))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT dispatched_at::text FROM order_deliveries WHERE order_id = ?", String.class, order)).isEqualTo(dispatched);
        mvc.perform(write(clerk, put(assignment), Map.of("driverId", otherDriver))).andExpect(status().isConflict());
        mvc.perform(write(first, put(stop + "/status"), Map.of("status", "DELIVERED")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stop.status").value("DELIVERED"));
        mvc.perform(get(BASE + "/orders/" + order).cookie(clerk)).andExpect(status().isOk())
                .andExpect(jsonPath("$.order.summary.deliveryStatus").value("DELIVERED"));
        mvc.perform(write(first, put(stop + "/failure"), Map.of("reason", "OTHER")))
                .andExpect(status().isConflict());
        mvc.perform(write(owner, put(BASE + "/staff/" + driver + "/enabled"), Map.of("enabled", false)))
                .andExpect(status().isNoContent());
        mvc.perform(get(stop).cookie(first)).andExpect(status().isUnauthorized());
    }

    /** Reports one failed attempt, receives the goods back and withholds internal notes from the buyer. */
    @Test
    void recordsFailedDeliveryAndStoreReturn() throws Exception {
        Cookie owner = login("catalog-test");
        create(owner, "orders", "ORDERS");
        create(owner, "first", "DRIVER");
        create(owner, "second", "DRIVER");
        Cookie clerk = login("staff-access-orders");
        Cookie driver = login("staff-access-first");
        Cookie outsider = login("staff-access-second");
        long order = paidDelivery();
        jdbc.update("UPDATE customers SET password_hash = ? WHERE id = ?", passwords.encode(PASSWORD), customer);
        Cookie buyer = login("/api/customer", "email", "staff-access-customer@example.test");
        long driverId = jdbc.queryForObject("SELECT id FROM staff_accounts WHERE username = 'staff-access-first'", Long.class);
        String stop = BASE + "/my-deliveries/" + order;
        String storeOrder = BASE + "/orders/" + order;
        String customerOrder = "/api/customer/orders/" + order;
        var failure = Map.of("reason", "ADDRESS_INACCESSIBLE", "note", "Private test note about a locked entrance");

        mvc.perform(write(clerk, put(storeOrder + "/assignment"), Map.of("driverId", driverId))).andExpect(status().isOk());
        mvc.perform(write(clerk, put(storeOrder + "/delivery-return"), Map.of())).andExpect(status().isConflict());
        mvc.perform(write(driver, put(stop + "/failure"), failure)).andExpect(status().isConflict());
        mvc.perform(write(driver, put(stop + "/status"), Map.of("status", "OUT_FOR_DELIVERY"))).andExpect(status().isOk());
        mvc.perform(write(outsider, put(stop + "/failure"), failure)).andExpect(status().isNotFound());
        mvc.perform(write(driver, put(stop + "/failure"), failure))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stop.status").value("FAILED"))
                .andExpect(jsonPath("$.failure.reason").value("ADDRESS_INACCESSIBLE"));
        String failed = jdbc.queryForObject("SELECT failed_at::text FROM order_deliveries WHERE order_id = ?", String.class, order);
        mvc.perform(write(driver, put(stop + "/failure"), Map.of("reason", "OTHER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.failure.reason").value("ADDRESS_INACCESSIBLE"));
        assertThat(jdbc.queryForObject("SELECT failed_at::text FROM order_deliveries WHERE order_id = ?", String.class, order)).isEqualTo(failed);
        mvc.perform(write(driver, put(stop + "/status"), Map.of("status", "DELIVERED"))).andExpect(status().isConflict());

        mvc.perform(get(BASE + "/orders").cookie(clerk).param("filter", "DELIVERY_EXCEPTIONS"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id == " + order + ")]").isNotEmpty());
        mvc.perform(get(storeOrder).cookie(clerk)).andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryFailure.note").value(failure.get("note")));
        var customerDetail = mvc.perform(get(customerOrder).cookie(buyer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.deliveryStatus").value("FAILED")).andReturn();
        assertThat(customerDetail.getResponse().getContentAsString()).doesNotContain(failure.get("note"), "ADDRESS_INACCESSIBLE");
        mvc.perform(get("/api/customer/orders").param("filter", "PROCESSING").cookie(buyer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get("/api/customer/orders").param("filter", "COMPLETED").cookie(buyer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(write("/api/customer", buyer, post(customerOrder + "/reviews"),
                Map.of("skuId", 1, "rating", 4, "comment", "Must not be saved"))).andExpect(status().isConflict());

        mvc.perform(write(driver, put(storeOrder + "/delivery-return"), Map.of())).andExpect(status().isForbidden());
        mvc.perform(write(clerk, put(storeOrder + "/delivery-return"), Map.of())).andExpect(status().isOk())
                .andExpect(jsonPath("$.order.summary.deliveryStatus").value("RETURNED"));
        String returned = jdbc.queryForObject("SELECT returned_at::text FROM order_deliveries WHERE order_id = ?", String.class, order);
        mvc.perform(write(clerk, put(storeOrder + "/delivery-return"), Map.of())).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT returned_at::text FROM order_deliveries WHERE order_id = ?", String.class, order)).isEqualTo(returned);
        mvc.perform(get(BASE + "/orders").cookie(clerk).param("filter", "DELIVERY_EXCEPTIONS"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id == " + order + ")]").isEmpty());
        mvc.perform(get("/api/customer/orders").cookie(buyer).param("filter", "DELIVERY_ISSUES"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].deliveryStatus").value("RETURNED"));
    }

    /** Creates an isolated paid delivery that is initially unassigned. */
    private long paidDelivery() {
        customer = jdbc.queryForObject("""
                INSERT INTO customers(email, password_hash) VALUES ('staff-access-customer@example.test', 'fixture') RETURNING id
                """, Long.class);
        slot = jdbc.queryForObject("""
                INSERT INTO delivery_slots (zone_code, starts_at, ends_at, cutoff_at, capacity, fee)
                VALUES ('EDMONTON', now() + interval '30 days', now() + interval '30 days 2 hours',
                    now() + interval '29 days', 1, 4.99) RETURNING id
                """, Long.class);
        long id = jdbc.queryForObject("""
                INSERT INTO customer_orders (customer_id, request_key, total, status, paid_at)
                VALUES (?, gen_random_uuid(), 10, 'PAID', now()) RETURNING id
                """, Long.class, customer);
        jdbc.update("""
                INSERT INTO order_deliveries (order_id, slot_id, selected_address_id, hold_until, time_zone,
                    starts_at, ends_at, fee, recipient, phone, line_one, city, province, postal_code)
                SELECT ?, id, 1, now(), 'America/Edmonton', starts_at, ends_at, fee, 'Delivery Test',
                    '7805550199', '100 Demo Street', 'Edmonton', 'AB', 'T5J 0N3' FROM delivery_slots WHERE id = ?
                """, id, slot);
        jdbc.update("""
                INSERT INTO customer_order_lines(order_id, sku_id, product_name, sku_code, specifications, unit_price, quantity)
                VALUES (?, 1, 'Fixture groceries', 'FIXTURE', '{}', 5.01, 1)
                """, id);
        return id;
    }

    /** Provisions one employee through the actual owner-only endpoint. */
    private void create(Cookie owner, String name, String role) throws Exception {
        mvc.perform(write(owner, post(BASE + "/staff"), Map.of("username", "staff-access-" + name,
                "displayName", name, "role", role, "password", PASSWORD))).andExpect(status().isNoContent());
    }

    /** Obtains a real authenticated session using the normal staff login flow. */
    private Cookie login(String username) throws Exception {
        return login(BASE, "username", username);
    }

    /** Signs in through the correct security chain to obtain a durable session cookie. */
    private Cookie login(String base, String loginField, String username) throws Exception {
        var response = mvc.perform(get(base + "/session/csrf")).andExpect(status().isOk()).andReturn().getResponse();
        var token = json.readTree(response.getContentAsString());
        return mvc.perform(post(base + "/session/login").cookie(response.getCookie("SESSION"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header(token.get("headerName").asText(), token.get("token").asText())
                        .param(loginField, username).param("password", PASSWORD))
                .andExpect(status().isNoContent()).andReturn().getResponse().getCookie("SESSION");
    }

    /** Adds the session's CSRF token to a real JSON request without bypassing security. */
    private MockHttpServletRequestBuilder write(Cookie cookie, MockHttpServletRequestBuilder request, Map<String, ?> body) throws Exception {
        return write(BASE, cookie, request, body);
    }

    /** Protects a JSON mutation using the session token associated with the selected security chain. */
    private MockHttpServletRequestBuilder write(String base, Cookie cookie, MockHttpServletRequestBuilder request, Map<String, ?> body) throws Exception {
        var response = mvc.perform(get(base + "/session/csrf").cookie(cookie)).andExpect(status().isOk()).andReturn().getResponse();
        var token = json.readTree(response.getContentAsString());
        return request.cookie(cookie).header(token.get("headerName").asText(), token.get("token").asText())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }
}
