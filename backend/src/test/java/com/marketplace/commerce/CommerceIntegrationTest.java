package com.marketplace.commerce;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.support.TestDatabaseGuard;
import java.util.List;
import java.util.UUID;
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
import org.springframework.test.web.servlet.ResultActions;

import static com.marketplace.commerce.WechatPaymentFixture.confirmWechatPayment;
import static com.marketplace.commerce.WechatPaymentFixture.startWechatPayment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// These cases exercise consecutive checkout attempts; Redis throttling has its own test.
@SpringBootTest(properties = {"marketplace.payment.stripe-key=sk_test_local_fixture",
        "marketplace.payment.stripe-webhook-secret=whsec_marketplace_fixture",
        "marketplace.checkout.rate-limit.max-requests=100"})
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class CommerceIntegrationTest {
    private static final String FIRST = "commerce-first@example.test";
    private static final String SECOND = "commerce-second@example.test";
    private static final String BASE = "/api/customer";
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    private Long department;
    private Long category;

    /** Removes this test's customers, orders, and product fixtures. */
    @AfterEach
    void cleanUp() {
        jdbc.update("""
                DELETE FROM order_stock_reservations WHERE order_id IN (
                    SELECT orders.id FROM customer_orders orders JOIN customers ON customers.id = orders.customer_id
                    WHERE customers.email IN (?, ?)
                )
                """, FIRST, SECOND);
        jdbc.update("DELETE FROM customer_orders WHERE customer_id IN (SELECT id FROM customers WHERE email IN (?, ?))", FIRST, SECOND);
        jdbc.update("DELETE FROM customers WHERE email IN (?, ?)", FIRST, SECOND);
        if (category != null) {
            jdbc.update("DELETE FROM product_skus WHERE product_id IN (SELECT id FROM products WHERE category_id = ?)", category);
            jdbc.update("DELETE FROM products WHERE category_id = ?", category);
            jdbc.update("DELETE FROM categories WHERE id = ?", category);
        }
        if (department != null) jdbc.update("DELETE FROM categories WHERE id = ?", department);
    }

    /** Exercises owned cart mutations, price snapshots, idempotent payment and inventory holds. */
    @Test
    void checksOutAndPaysOnlyOnce() throws Exception {
        setupCustomersAndCategory();
        long sku = setupSku();
        String line = BASE + "/cart/" + sku;
        mvc.perform(post(line).principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(1));
        mvc.perform(post(line).principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].skuId").value(sku)).andExpect(jsonPath("$.subtotal").value(6.00));
        mvc.perform(post(line).principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":3}"))
                .andExpect(status().isConflict());
        mvc.perform(get(BASE + "/cart").principal(() -> SECOND))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(put(line).principal(() -> SECOND).contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2}"))
                .andExpect(status().isOk());

        UUID key = UUID.randomUUID();
        String firstVersion = cartVersion(FIRST);
        long firstOrder = checkout(FIRST, key, firstVersion);
        assertThat(checkout(FIRST, key, firstVersion)).isEqualTo(firstOrder);
        long secondOrder = checkout(SECOND, UUID.randomUUID());
        String adminPickup = "/api/admin/orders/" + firstOrder + "/pickup";
        mvc.perform(put(adminPickup).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"READY\"}"))
                .andExpect(status().isConflict());
        mvc.perform(get(BASE + "/orders/" + firstOrder).principal(() -> SECOND)).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/cart").principal(() -> FIRST)).andExpect(jsonPath("$.items").isEmpty());
        jdbc.update("UPDATE product_skus SET sale_price = NULL, price = 7 WHERE id = ?", sku);
        assertThat(jdbc.queryForObject("SELECT available_stock FROM product_skus WHERE id = ?", Integer.class, sku)).isZero();
        String payment = startWechatPayment(mvc, json, FIRST, firstOrder);
        for (int attempt = 0; attempt < 2; attempt++) {
            confirmWechatPayment(mvc, FIRST, firstOrder, payment)
                    .andExpect(status().isOk()).andExpect(jsonPath("$.summary.status").value("PAID"))
                    .andExpect(jsonPath("$.summary.total").value(6.00)).andExpect(jsonPath("$.items[0].unitPrice").value(3.00));
        }
        mvc.perform(put(adminPickup).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"COLLECTED\"}"))
                .andExpect(status().isConflict());
        String reviewBody = json.writeValueAsString(java.util.Map.of("skuId", sku, "rating", 4, "comment", "Fresh pears"));
        String reviewPath = BASE + "/orders/" + firstOrder + "/reviews";
        mvc.perform(post(reviewPath).principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON).content(reviewBody))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/admin/orders").param("filter", "PREPARING"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id == " + firstOrder + ")]").isNotEmpty());
        mvc.perform(put(adminPickup).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"READY\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.order.summary.pickupStatus").value("READY"));
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(put(adminPickup).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"COLLECTED\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.order.summary.pickupStatus").value("COLLECTED"));
        }
        confirmWechatPayment(mvc, FIRST, firstOrder, payment)
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.pickupStatus").value("COLLECTED"));
        mvc.perform(post(reviewPath).principal(() -> SECOND).contentType(MediaType.APPLICATION_JSON).content(reviewBody))
                .andExpect(status().isNotFound());
        mvc.perform(post(reviewPath).principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON).content(reviewBody))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].reviewed").value(true));
        mvc.perform(post(reviewPath).principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON).content(reviewBody))
                .andExpect(status().isConflict());
        long product = jdbc.queryForObject("SELECT product_id FROM product_skus WHERE id = ?", Long.class, sku);
        mvc.perform(get("/api/products/" + product + "/reviews")).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1)).andExpect(jsonPath("$.average").value(4.0))
                .andExpect(jsonPath("$.reviews[0].comment").value("Fresh pears"));
        mvc.perform(post(BASE + "/orders/" + firstOrder + "/return-to-cart").principal(() -> FIRST))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT available_stock FROM product_skus WHERE id = ?", Integer.class, sku)).isZero();
        mvc.perform(get(BASE + "/orders").principal(() -> SECOND)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].status").value("PENDING_PAYMENT"));
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(BASE + "/orders/" + secondOrder + "/return-to-cart").principal(() -> SECOND))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.cart.items[0].quantity").value(2))
                    .andExpect(jsonPath("$.cart.items[0].purchasable").value(true))
                    .andExpect(jsonPath("$.changedPriceSkuIds[0]").value(sku));
        }
        assertThat(jdbc.queryForObject("SELECT available_stock FROM product_skus WHERE id = ?", Integer.class, sku)).isEqualTo(2);
        mvc.perform(get(BASE + "/orders").param("filter", "CANCELLED").principal(() -> SECOND))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(secondOrder))
                .andExpect(jsonPath("$.items[0].status").value("CANCELLED"));
        mvc.perform(post(BASE + "/orders/" + secondOrder + "/payments").principal(() -> SECOND)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"provider\":\"WECHAT_SIMULATED\"}"))
                .andExpect(status().isConflict());
        String guestBatch = json.writeValueAsString(java.util.Map.of("batchId", UUID.randomUUID(), "lines",
                java.util.List.of(java.util.Map.of("skuId", sku, "quantity", 1))));
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(BASE + "/cart/import").principal(() -> SECOND).contentType(MediaType.APPLICATION_JSON).content(guestBatch))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.cart.items[0].quantity").value(3));
        }
    }

    /** Rejects a stale price without writing or reserving, then accepts the reviewed price exactly once. */
    @Test
    void requiresReconfirmationAfterCartChanges() throws Exception {
        setupCustomersAndCategory();
        long sku = setupSku();
        String line = BASE + "/cart/" + sku;
        mvc.perform(put(line).principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.subtotal").value(3.00));
        String original = cartVersion(FIRST);
        UUID retryKey = UUID.randomUUID();
        jdbc.update("UPDATE product_skus SET sale_price = 4 WHERE id = ?", sku);
        checkoutAttempt(FIRST, retryKey, original)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_CHANGED"));
        assertThat(jdbc.queryForObject("SELECT available_stock FROM product_skus WHERE id = ?", Integer.class, sku)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_orders WHERE request_key = ?",
                Integer.class, retryKey)).isZero();

        String newPrice = cartVersion(FIRST);
        mvc.perform(put(line).principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2}"))
                .andExpect(status().isOk());
        checkoutAttempt(FIRST, retryKey, newPrice)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_CHANGED"));
        String lastConfirmed = cartVersion(FIRST);
        var accepted = checkoutAttempt(FIRST, retryKey, lastConfirmed)
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.total").value(8.00)).andReturn();
        long id = json.readTree(accepted.getResponse().getContentAsString()).path("summary").path("id").asLong();
        assertThat(checkout(FIRST, retryKey, lastConfirmed)).isEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT available_stock FROM product_skus WHERE id = ?", Integer.class, sku)).isEqualTo(2);
    }

    /** Checks out only selected lines and restores just those lines when cancelling. */
    @Test
    void leavesUnselectedProductsInTheCart() throws Exception {
        setupCustomersAndCategory();
        long selectedSku = setupSku();
        long otherSku = jdbc.queryForObject("""
                INSERT INTO product_skus (product_id, code, specifications, price, available_stock)
                SELECT product_id, 'COMMERCE-PEARS-SMALL', '{"size":"500 g"}', 2, 2 FROM product_skus WHERE id = ?
                RETURNING id
                """, Long.class, selectedSku);
        for (long id : new long[]{selectedSku, otherSku}) {
            mvc.perform(put(BASE + "/cart/" + id).principal(() -> FIRST)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                    .andExpect(status().isOk());
        }
        jdbc.update("UPDATE product_skus SET available_stock = 0 WHERE id = ?", otherSku);
        String version = cartVersion(FIRST);
        UUID key = UUID.randomUUID();
        var body = java.util.Map.of("requestKey", key, "checkoutVersion", version, "skuIds", List.of(selectedSku));
        var result = mvc.perform(post(BASE + "/orders").principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.total").value(3.00))
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].skuId").value(selectedSku))
                .andReturn();
        long order = json.readTree(result.getResponse().getContentAsString()).path("summary").path("id").asLong();
        mvc.perform(get(BASE + "/cart").principal(() -> FIRST)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].skuId").value(otherSku));
        mvc.perform(post(BASE + "/orders").principal(() -> FIRST).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.id").value(order));
        mvc.perform(post(BASE + "/orders/" + order + "/return-to-cart").principal(() -> FIRST))
                .andExpect(status().isOk()).andExpect(jsonPath("$.cart.items.length()").value(2));
    }

    /** Verifies one order wins the last unit and the losing checkout preserves its cart. */
    @Test
    void checkoutReservesLastUnitForOnlyOneShopper() throws Exception {
        setupCustomersAndCategory();
        long sku = setupSku();
        jdbc.update("UPDATE product_skus SET available_stock = 1 WHERE id = ?", sku);
        for (String email : new String[] {FIRST, SECOND}) {
            mvc.perform(put(BASE + "/cart/" + sku).principal(() -> email)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}")).andExpect(status().isOk());
        }

        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            // Both shoppers submit valid carts against the same last unit.
            var first = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return checkoutAttempt(FIRST, UUID.randomUUID()).andReturn().getResponse();
            });
            var second = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return checkoutAttempt(SECOND, UUID.randomUUID()).andReturn().getResponse();
            });
            var a = first.get(10, TimeUnit.SECONDS);
            var b = second.get(10, TimeUnit.SECONDS);
            assertThat(new int[] {a.getStatus(), b.getStatus()}).containsExactlyInAnyOrder(200, 409);
            var conflict = a.getStatus() == 409 ? a : b;
            String loser = a.getStatus() == 409 ? FIRST : SECOND;
            var problem = json.readTree(conflict.getContentAsString());
            assertThat(problem.path("code").asText()).isEqualTo("STOCK_CHANGED");
            assertThat(problem.path("items").get(0).path("skuId").asLong()).isEqualTo(sku);
            mvc.perform(get(BASE + "/cart").principal(() -> loser)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].quantity").value(1));
        }
        assertThat(jdbc.queryForObject("SELECT available_stock FROM product_skus WHERE id = ?", Integer.class, sku)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_stock_reservations WHERE sku_id = ?", Integer.class, sku)).isEqualTo(1);
        long product = jdbc.queryForObject("SELECT product_id FROM product_skus WHERE id = ?", Long.class, sku);
        String skuUrl = "/api/admin/products/" + product + "/skus/" + sku;
        mvc.perform(put(skuUrl).contentType(MediaType.APPLICATION_JSON).content("{\"price\":9.50}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.skus[0].availableStock").value(0));
        mvc.perform(put(skuUrl + "/inventory").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedAvailableStock\":1,\"availableStock\":12}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.availableStock").value(0));
        mvc.perform(put(skuUrl + "/inventory").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedAvailableStock\":0,\"availableStock\":12}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.skus[0].availableStock").value(12));
    }

    /** Applies signed Stripe test events and signed-in WeChat outcomes without duplicating settlement. */
    @Test
    void settlesBothTestPaymentProviders() throws Exception {
        setupCustomersAndCategory();
        long sku = setupSku();
        for (String email : new String[] {FIRST, SECOND}) {
            mvc.perform(put(BASE + "/cart/" + sku).principal(() -> email)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}")).andExpect(status().isOk());
        }
        long stripeOrder = checkout(FIRST, UUID.randomUUID());
        long wechatOrder = checkout(SECOND, UUID.randomUUID());
        String path = BASE + "/orders/" + wechatOrder + "/payments";
        var response = mvc.perform(post(path).principal(() -> SECOND).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"WECHAT_SIMULATED\"}")).andExpect(status().isOk()).andReturn();
        String id = json.readTree(response.getResponse().getContentAsString()).path("id").asText();
        mvc.perform(post(path + "/" + id + "/wechat").principal(() -> FIRST)
                .contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"SUCCESS\"}")).andExpect(status().isNotFound());
        mvc.perform(post(path + "/" + id + "/wechat").principal(() -> SECOND)
                .contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"FAILED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.status").value("PENDING_PAYMENT"));
        mvc.perform(post(path).principal(() -> SECOND).contentType(MediaType.APPLICATION_JSON)
                .content("{\"provider\":\"WECHAT_SIMULATED\"}")).andExpect(status().isOk());
        for (int retry = 0; retry < 2; retry++) {
            mvc.perform(post(path + "/" + id + "/wechat").principal(() -> SECOND)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"SUCCESS\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.summary.status").value("PAID"));
        }

        String stripeId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO payment_attempts (id, order_id, provider, amount_cents, provider_reference)
                VALUES (?::uuid, ?, 'STRIPE_TEST', 300, 'cs_test_fixture')
                """, stripeId, stripeOrder);
        String event = """
                {"id":"evt_fixture","object":"event","livemode":false,"type":"checkout.session.completed",
                 "data":{"object":{"id":"cs_test_fixture","object":"checkout.session","payment_status":"paid",
                 "currency":"cad","amount_total":300,"metadata":{"attempt_id":"%s"}}}}
                """.formatted(stripeId);
        String webhook = "/api/payments/stripe/webhook";
        mvc.perform(post(webhook).contentType(MediaType.APPLICATION_JSON).content(event).header("Stripe-Signature", "t=1,v1=bad"))
                .andExpect(status().isBadRequest());
        String wrong = event.replace("300", "301");
        mvc.perform(post(webhook).contentType(MediaType.APPLICATION_JSON).content(wrong).header("Stripe-Signature", stripeSignature(wrong)))
                .andExpect(status().isBadRequest());
        for (int retry = 0; retry < 2; retry++) {
            mvc.perform(post(webhook).contentType(MediaType.APPLICATION_JSON).content(event).header("Stripe-Signature", stripeSignature(event)))
                    .andExpect(status().isNoContent());
        }
        assertThat(jdbc.queryForList("SELECT order_id FROM order_payment_emails WHERE order_id IN (?, ?)", Long.class,
                stripeOrder, wechatOrder)).containsExactlyInAnyOrder(stripeOrder, wechatOrder);
        assertThat(jdbc.queryForObject("SELECT available_stock FROM product_skus WHERE id = ?", Integer.class, sku)).isEqualTo(2);
    }

    /** Signs a locally generated Stripe event using the test endpoint's fake signing secret. */
    private static String stripeSignature(String event) throws Exception {
        long timestamp = java.time.Instant.now().getEpochSecond();
        var hmac = javax.crypto.Mac.getInstance("HmacSHA256");
        var utf8 = java.nio.charset.StandardCharsets.UTF_8;
        hmac.init(new javax.crypto.spec.SecretKeySpec("whsec_marketplace_fixture".getBytes(utf8), "HmacSHA256"));
        String signature = java.util.HexFormat.of().formatHex(hmac.doFinal((timestamp + "." + event).getBytes(utf8)));
        return "t=" + timestamp + ",v1=" + signature;
    }

    /** Creates independent checkout accounts and one enabled department and subcategory. */
    private void setupCustomersAndCategory() {
        jdbc.update("INSERT INTO customers (email, password_hash) VALUES (?, 'fixture'), (?, 'fixture')", FIRST, SECOND);
        department = jdbc.queryForObject("INSERT INTO categories (name) VALUES ('Commerce test') RETURNING id", Long.class);
        category = jdbc.queryForObject("INSERT INTO categories (name, parent_id) VALUES ('Commerce test produce', ?) RETURNING id",
                Long.class, department);
    }

    /** Creates a published variant with finite stock and a discount. */
    private long setupSku() {
        long product = jdbc.queryForObject("INSERT INTO products (category_id, name, status) VALUES (?, 'Test pears', 'PUBLISHED') RETURNING id",
                Long.class, category);
        return jdbc.queryForObject("""
                INSERT INTO product_skus (product_id, code, specifications, price, sale_price, available_stock)
                VALUES (?, 'COMMERCE-PEARS', '{"size":"1 kg"}', 5, 3, 4) RETURNING id
                """, Long.class, product);
    }

    /** Submits a checkout retry key and reads the server-generated owned order ID. */
    private long checkout(String email, UUID key) throws Exception {
        return checkout(email, key, cartVersion(email));
    }

    /** Reads the pending order ID after submitting the specified cart version. */
    private long checkout(String email, UUID key, String version) throws Exception {
        var result = checkoutAttempt(email, key, version).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.status").value("PENDING_PAYMENT")).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("summary").path("id").asLong();
    }

    /** Sends one checkout attempt so callers can assert success or a business conflict. */
    private ResultActions checkoutAttempt(String email, UUID key) throws Exception {
        return checkoutAttempt(email, key, cartVersion(email));
    }

    /** Submits one captured cart version so callers can exercise stale requests. */
    private ResultActions checkoutAttempt(String email, UUID key, String version) throws Exception {
        return mvc.perform(post(BASE + "/orders").principal(() -> email).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("requestKey", key, "checkoutVersion", version))));
    }

    /** Reads the same checkout version that the browser obtains with its cart. */
    private String cartVersion(String email) throws Exception {
        var result = mvc.perform(get(BASE + "/cart").principal(() -> email)).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("checkoutVersion").asText();
    }
}
