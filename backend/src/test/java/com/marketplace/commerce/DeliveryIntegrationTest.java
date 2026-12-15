package com.marketplace.commerce;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.commerce.service.CommerceService;
import com.marketplace.commerce.service.DeliveryService;
import com.marketplace.support.TestDatabaseGuard;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
import org.springframework.test.web.servlet.MvcResult;

import static com.marketplace.commerce.WechatPaymentFixture.confirmWechatPayment;
import static com.marketplace.commerce.WechatPaymentFixture.startWechatPayment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// These scenarios exercise several sequential attempts per account; the checkout limiter has its own test.
@SpringBootTest(properties = {"marketplace.delivery.worker-enabled=false", "marketplace.checkout.expiry-enabled=false",
        "marketplace.checkout.rate-limit.max-requests=100"})
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class DeliveryIntegrationTest {
    private static final String A = "delivery-first@example.test";
    private static final String B = "delivery-second@example.test";
    private static final String API = "/api/customer";
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private MockMvc mvc;
    @Autowired private CommerceService commerce;
    @Autowired private DeliveryService delivery;
    private Long department;
    private Long category;
    private Long slot;
    private Long secondSlot;

    /** Removes only the isolated customers, test slots and product created in this scenario. */
    @AfterEach
    void cleanUp() {
        jdbc.update("""
                DELETE FROM order_stock_reservations WHERE order_id IN (
                    SELECT orders.id FROM customer_orders orders JOIN customers ON customers.id = orders.customer_id
                    WHERE customers.email IN (?, ?)
                )
                """, A, B);
        jdbc.update("DELETE FROM customer_orders WHERE customer_id IN (SELECT id FROM customers WHERE email IN (?, ?))", A, B);
        jdbc.update("DELETE FROM customers WHERE email IN (?, ?)", A, B);
        if (slot != null) jdbc.update("DELETE FROM delivery_slots WHERE id = ?", slot);
        if (secondSlot != null) jdbc.update("DELETE FROM delivery_slots WHERE id = ?", secondSlot);
        if (category != null) {
            jdbc.update("DELETE FROM product_skus WHERE product_id IN (SELECT id FROM products WHERE category_id = ?)", category);
            jdbc.update("DELETE FROM products WHERE category_id = ?", category);
            jdbc.update("DELETE FROM categories WHERE id = ?", category);
        }
        if (department != null) jdbc.update("DELETE FROM categories WHERE id = ?", department);
    }

    /** Competes for one spot, retries and cancels safely, and uses the saved address after edits. */
    @Test
    void reservesLastSpotAndRecoversAbandonedCarts() throws Exception {
        var first = shopper(A, "100 Original Avenue", "T5J 0N3");
        var second = shopper(B, "200 Original Avenue", "T6E 1A1");
        var outside = address(first.customer(), "Outside service area", "V6B 1A1");
        long sku = productSku();
        delivery.generateWindows();
        slot = window(4);
        secondSlot = window(6);

        mvc.perform(get(API + "/delivery/slots").principal(() -> A).param("addressId", String.valueOf(second.address())))
                .andExpect(status().isNotFound());
        mvc.perform(get(API + "/delivery/slots").principal(() -> A).param("addressId", String.valueOf(outside)))
                .andExpect(status().isBadRequest());
        mvc.perform(get(API + "/delivery/slots").principal(() -> A).param("addressId", String.valueOf(first.address())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.timeZone").value("America/Edmonton"))
                .andExpect(jsonPath("$.slots[?(@.id == " + slot + ")].remaining").value(1));

        addToCart(A, sku);
        addToCart(B, sku);
        String firstRequest = checkoutBody(A, first.address(), slot);
        String secondRequest = checkoutBody(B, second.address(), slot);
        var results = together(() -> checkout(A, firstRequest), () -> checkout(B, secondRequest));
        assertThat(results.stream().map(result -> result.getResponse().getStatus()).toList())
                .containsExactlyInAnyOrder(200, 409);
        boolean firstWon = results.getFirst().getResponse().getStatus() == 200;
        String winner = firstWon ? A : B;
        String loser = firstWon ? B : A;
        String winningRequest = firstWon ? firstRequest : secondRequest;
        String losingRequest = firstWon ? secondRequest : firstRequest;
        Shopper losingShopper = firstWon ? second : first;
        long winningOrder = orderId(results.get(firstWon ? 0 : 1));
        assertThat(orderId(checkout(winner, winningRequest))).isEqualTo(winningOrder);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_deliveries WHERE slot_id = ?", Integer.class, slot)).isEqualTo(1);
        mvc.perform(get(API + "/cart").principal(() -> loser)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value(1));
        mvc.perform(get(API + "/delivery/slots").principal(() -> loser).param("addressId", String.valueOf(losingShopper.address())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.slots[?(@.id == " + slot + ")].remaining").value(0));

        mvc.perform(post(orderPath(winningOrder) + "/return-to-cart").principal(() -> winner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.cart.items[0].quantity").value(1));
        long paidOrder = orderId(checkout(loser, losingRequest));
        jdbc.update("UPDATE customer_addresses SET line_one = 'Updated in address book' WHERE id = ?", losingShopper.address());
        confirmWechatPayment(mvc, loser, paidOrder, startWechatPayment(mvc, json, loser, paidOrder))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.total").value(9.99))
                .andExpect(jsonPath("$.delivery.lineOne").value(losingShopper.street()))
                .andExpect(jsonPath("$.delivery.fee").value(4.99));

        Shopper winningShopper = firstWon ? first : second;
        long expiredOrder = orderId(checkout(winner, checkoutBody(winner, winningShopper.address(), secondSlot)));
        String expiredPayment = startWechatPayment(mvc, json, winner, expiredOrder);
        jdbc.update("UPDATE order_deliveries SET hold_until = clock_timestamp() - interval '1 second' WHERE order_id = ?", expiredOrder);
        jdbc.update("UPDATE customer_orders SET stock_hold_until = clock_timestamp() - interval '1 second' WHERE id = ?", expiredOrder);
        addToCart(loser, sku);
        var expiryRace = together(
                () -> confirmWechatPayment(mvc, winner, expiredOrder, expiredPayment).andReturn(),
                () -> checkout(loser, checkoutBody(loser, losingShopper.address(), secondSlot)));
        assertThat(expiryRace.get(0).getResponse().getStatus()).isEqualTo(200);
        assertThat(json.readTree(expiryRace.get(0).getResponse().getContentAsString())
                .path("summary").path("status").asText()).isEqualTo("PENDING_PAYMENT");
        assertThat(jdbc.queryForObject("SELECT status FROM payment_attempts WHERE id = ?::uuid", String.class, expiredPayment))
                .isEqualTo("EXPIRED");
        assertThat(expiryRace.get(1).getResponse().getStatus()).isEqualTo(200);
        commerce.expireOrder(winner, expiredOrder);
        commerce.expireOrder(winner, expiredOrder);
        mvc.perform(get(orderPath(expiredOrder)).principal(() -> winner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.status").value("CANCELLED"));
        mvc.perform(get(API + "/cart").principal(() -> winner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value(1));
    }

    /** Verifies live occupancy, stale manager edits, and quote changes under booking contention. */
    @Test
    void managesCapacityAndFeesWithoutChangingExistingAgreements() throws Exception {
        var first = shopper(A, "100 Original Avenue", "T5J 0N3");
        var second = shopper(B, "200 Original Avenue", "T6E 1A1");
        long sku = productSku();
        slot = window(4);
        secondSlot = window(6);
        jdbc.update("UPDATE delivery_slots SET capacity = 2 WHERE id IN (?, ?)", slot, secondSlot);

        addToCart(A, sku);
        addToCart(B, sku);
        long existingOrder = orderId(checkout(A, checkoutBody(A, first.address(), slot)));
        String date = jdbc.queryForObject("""
                SELECT (starts_at AT TIME ZONE 'America/Edmonton')::date::text FROM delivery_slots WHERE id = ?
                """, String.class, slot);
        mvc.perform(get("/api/admin/delivery-slots").param("date", date).param("zone", "EDMONTON"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.slots[?(@.id == " + slot + ")].held").value(1))
                .andExpect(jsonPath("$.slots[?(@.id == " + slot + ")].remaining").value(1));

        String competingCheckout = checkoutBody(B, second.address(), slot);
        var race = together(() -> editSlot(slot, 1, "4.99", true, 0), () -> checkout(B, competingCheckout));
        assertThat(race.stream().map(result -> result.getResponse().getStatus()).toList()).containsExactlyInAnyOrder(200, 409);
        boolean editWon = race.getFirst().getResponse().getStatus() == 200;
        int revision = editWon ? 1 : 0;
        int capacity = editWon ? 1 : 2;
        assertThat(jdbc.queryForObject("SELECT capacity FROM delivery_slots WHERE id = ?", Integer.class, slot)).isEqualTo(capacity);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_deliveries WHERE slot_id = ?", Integer.class, slot)).isEqualTo(capacity);

        // Pausing the slot and changing its fee affect later bookings only.
        assertThat(editSlot(slot, capacity, "7.00", false, revision).getResponse().getStatus()).isEqualTo(200);
        assertThat(editSlot(slot, capacity, "4.99", true, revision).getResponse().getStatus()).isEqualTo(409);
        mvc.perform(get(API + "/delivery/slots").principal(() -> A).param("addressId", String.valueOf(first.address())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.slots[?(@.id == " + slot + ")]").isEmpty());
        confirmWechatPayment(mvc, A, existingOrder, startWechatPayment(mvc, json, A, existingOrder))
                .andExpect(status().isOk()).andExpect(jsonPath("$.delivery.fee").value(4.99));
        mvc.perform(get("/api/admin/delivery-slots").param("date", date))
                .andExpect(status().isOk()).andExpect(jsonPath("$.slots[?(@.id == " + slot + ")].paid").value(1))
                .andExpect(jsonPath("$.slots[?(@.id == " + slot + ")].enabled").value(false));

        addToCart(A, sku);
        assertThat(editSlot(secondSlot, 2, "6.50", true, 0).getResponse().getStatus()).isEqualTo(200);
        var stale = checkout(A, checkoutBody(A, first.address(), secondSlot));
        assertThat(stale.getResponse().getStatus()).isEqualTo(409);
        assertThat(stale.getResponse().getContentAsString()).contains("Delivery fee changed");
        mvc.perform(get(API + "/cart").principal(() -> A)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value(1));
        long updatedOrder = orderId(checkout(A, checkoutBody(A, first.address(), secondSlot, "6.50")));
        mvc.perform(get(orderPath(updatedOrder)).principal(() -> A))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.total").value(11.50))
                .andExpect(jsonPath("$.delivery.fee").value(6.50));
    }

    /** Submits an administrator's slot settings as a single versioned edit. */
    private MvcResult editSlot(long id, int capacity, String fee, boolean enabled, long revision) throws Exception {
        var body = Map.of("capacity", capacity, "fee", new java.math.BigDecimal(fee), "enabled", enabled, "revision", revision);
        return mvc.perform(put("/api/admin/delivery-slots/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body))).andReturn();
    }

    /** Creates two genuine, independently executing HTTP requests at the same starting barrier. */
    private <T> java.util.List<T> together(Callable<T> first, Callable<T> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var firstResult = pool.submit(() -> { barrier.await(5, TimeUnit.SECONDS); return first.call(); });
            var secondResult = pool.submit(() -> { barrier.await(5, TimeUnit.SECONDS); return second.call(); });
            return java.util.List.of(firstResult.get(10, TimeUnit.SECONDS), secondResult.get(10, TimeUnit.SECONDS));
        }
    }

    /** Creates a customer and their address for this delivery scenario. */
    private Shopper shopper(String email, String street, String postal) {
        long customer = jdbc.queryForObject("INSERT INTO customers (email, password_hash) VALUES (?, 'fixture') RETURNING id", Long.class, email);
        return new Shopper(customer, address(customer, street, postal), street);
    }

    /** Saves a delivery address with the provided test postal code. */
    private long address(long customer, String street, String postal) {
        return jdbc.queryForObject("""
                INSERT INTO customer_addresses (customer_id, recipient, line_one, city, province, postal_code, phone)
                VALUES (?, 'Delivery Test', ?, 'Edmonton', 'AB', ?, '7805550199') RETURNING id
                """, Long.class, customer, street, postal);
    }

    /** Creates a one-place window separate from the default template's even hour starts. */
    private long window(int minutes) {
        return jdbc.queryForObject("""
                INSERT INTO delivery_slots (zone_code, starts_at, ends_at, cutoff_at, capacity, fee)
                SELECT 'EDMONTON', base + make_interval(mins => ?), base + interval '1 hour',
                       base - interval '2 hours', 1, 4.99
                FROM (SELECT date_trunc('days', now()) + interval '3 days 5 hours' AS base) fixture
                RETURNING id
                """, Long.class, minutes);
    }

    /** Creates a visible and sufficiently stocked test product. */
    private long productSku() {
        department = jdbc.queryForObject("INSERT INTO categories (name) VALUES ('Delivery Test') RETURNING id", Long.class);
        category = jdbc.queryForObject("INSERT INTO categories (name, parent_id) VALUES ('Produce', ?) RETURNING id", Long.class, department);
        long product = jdbc.queryForObject("""
                INSERT INTO products (category_id, name, status) VALUES (?, 'Delivery pears', 'PUBLISHED') RETURNING id
                """, Long.class, category);
        return jdbc.queryForObject("""
                INSERT INTO product_skus (product_id, code, specifications, price, available_stock)
                VALUES (?, 'DELIVERY-PEARS', '{}', 5, 6) RETURNING id
                """, Long.class, product);
    }

    /** Adds one variant using the customer's cart API. */
    private void addToCart(String email, long sku) throws Exception {
        mvc.perform(post(API + "/cart/" + sku).principal(() -> email)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                .andExpect(status().isOk());
    }

    /** Encodes a fresh checkout key with the chosen address and window. */
    private String checkoutBody(String email, long address, long window) throws Exception {
        return checkoutBody(email, address, window, "4.99");
    }

    /** Encodes checkout with the specific fee the shopper just reviewed. */
    private String checkoutBody(String email, long address, long window, String quotedFee) throws Exception {
        return json.writeValueAsString(Map.of("requestKey", UUID.randomUUID(), "checkoutVersion", commerce.cart(email).checkoutVersion(), "fulfilment",
                Map.of("method", "DELIVERY", "addressId", address, "slotId", window, "quotedFee", new java.math.BigDecimal(quotedFee))));
    }

    /** Submits a checkout body with the indicated shopper identity. */
    private MvcResult checkout(String email, String body) throws Exception {
        return mvc.perform(post(API + "/orders").principal(() -> email).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    /** Reads a successful checkout's durable order ID. */
    private long orderId(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).withFailMessage(result.getResponse().getContentAsString()).isEqualTo(200);
        return json.readTree(result.getResponse().getContentAsString()).path("summary").path("id").asLong();
    }

    /** Returns the REST resource for one order in the signed-in account. */
    private static String orderPath(long order) {
        return API + "/orders/" + order;
    }

    /** Carries the address identifiers held by one test shopper. */
    private record Shopper(long customer, long address, String street) { }
}
