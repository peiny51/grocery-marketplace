package com.marketplace.commerce.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.commerce.api.DeliveryView;
import com.marketplace.commerce.persistence.CommerceMapper;
import com.marketplace.commerce.persistence.DeliveryMapper;
import com.marketplace.commerce.persistence.OrderExpiryOutboxMapper;
import com.marketplace.commerce.service.CommerceService;
import com.marketplace.commerce.service.OrderExpiryScheduler;
import com.marketplace.support.TestDatabaseGuard;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = {
        "marketplace.checkout.rabbitmq.enabled=true",
        "marketplace.checkout.rabbitmq.publish-delay-ms=3600000",
        "marketplace.checkout.expiry-enabled=false",
        "marketplace.delivery.worker-enabled=false"
})
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
@EnabledIfEnvironmentVariable(named = "RUN_RABBITMQ_IT", matches = "true")
class OrderExpiryIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CommerceService commerce;
    @Autowired private OrderExpiryPublisher publisher;
    @Autowired private OrderExpiryOutboxMapper outbox;
    @Autowired private CommerceMapper orders;
    @Autowired private DeliveryMapper deliveries;
    @Autowired private RabbitTemplate rabbit;
    @Autowired private ObjectMapper json;
    @Autowired private MeterRegistry meters;

    private final String email = "rabbit-expiry-" + UUID.randomUUID() + "@example.test";
    private Long customer;
    private Long department;
    private Long category;
    private Long product;
    private Long sku;
    private Long slot;

    /** Creates an isolated shopper and a published SKU with one unit. */
    @BeforeEach
    void createFixtures() {
        customer = jdbc.queryForObject("INSERT INTO customers (email, password_hash) VALUES (?, 'fixture') RETURNING id",
                Long.class, email);
        department = jdbc.queryForObject("INSERT INTO categories (name) VALUES (?) RETURNING id", Long.class, email);
        category = jdbc.queryForObject("INSERT INTO categories (name, parent_id) VALUES ('Produce', ?) RETURNING id",
                Long.class, department);
        product = jdbc.queryForObject("""
                INSERT INTO products (category_id, name, status) VALUES (?, 'Expiry test apples', 'PUBLISHED') RETURNING id
                """, Long.class, category);
        sku = jdbc.queryForObject("""
                INSERT INTO product_skus (product_id, code, specifications, price, available_stock)
                VALUES (?, ?, '{}', 5, 1) RETURNING id
                """, Long.class, product, "RABBIT-" + UUID.randomUUID());
        commerce.setQuantity(email, sku, 1, false);
    }

    /** Removes only fixtures belonging to this test, including any outstanding reservations. */
    @AfterEach
    void cleanUp() {
        if (customer != null) {
            jdbc.update("""
                    DELETE FROM order_stock_reservations WHERE order_id IN (
                        SELECT id FROM customer_orders WHERE customer_id = ?
                    )
                    """, customer);
            jdbc.update("DELETE FROM customer_orders WHERE customer_id = ?", customer);
            jdbc.update("DELETE FROM customers WHERE id = ?", customer);
        }
        if (slot != null) jdbc.update("DELETE FROM delivery_slots WHERE id = ?", slot);
        if (sku != null) jdbc.update("DELETE FROM product_skus WHERE id = ?", sku);
        if (product != null) {
            jdbc.update("DELETE FROM products WHERE id = ?", product);
            jdbc.update("DELETE FROM catalog_search_updates WHERE product_id = ?", product);
        }
        if (category != null) jdbc.update("DELETE FROM categories WHERE id = ?", category);
        if (department != null) jdbc.update("DELETE FROM categories WHERE id = ?", department);
    }

    /** Verifies deadline gating, broker confirmation, duplicate delivery and restoration of a delivery order. */
    @Test
    void expiresDeliveryAndReleasesStockOnlyOnce() throws JsonProcessingException {
        long address = jdbc.queryForObject("""
                INSERT INTO customer_addresses (customer_id, recipient, line_one, city, province, postal_code, phone)
                VALUES (?, 'Expiry Test', '100 Test Avenue', 'Edmonton', 'AB', 'T5J 0N3', '7805550199') RETURNING id
                """, Long.class, customer);
        slot = jdbc.queryForObject("""
                INSERT INTO delivery_slots (zone_code, starts_at, ends_at, cutoff_at, capacity, fee)
                VALUES ('EDMONTON', now() + interval '79 hours 17 minutes', now() + interval '80 hours',
                        now() + interval '78 hours', 1, 4.99) RETURNING id
                """, Long.class);
        long order = commerce.checkout(email, UUID.randomUUID(), commerce.cart(email).checkoutVersion(),
                new DeliveryView.Selection(DeliveryView.Method.DELIVERY, address, slot, null, new BigDecimal("4.99")), null).summary().id();
        long occupiedBefore = deliveries.occupancy(slot);
        int stockBefore = stock();
        assertThat(occupiedBefore).isEqualTo(1);
        assertThat(stockBefore).isZero();
        publisher.publishDue();
        assertThat(sent(order)).isFalse();
        String statusBefore = commerce.order(email, order).summary().status();
        assertThat(statusBefore).isEqualTo("PENDING_PAYMENT");

        advanceDeadline(order);
        publisher.publishDue();
        awaitOrder(order, "CANCELLED");
        assertThat(sent(order)).isTrue();
        int duplicates = 2;
        for (int attempt = 0; attempt < duplicates; attempt++) send(Long.toString(order));
        // The listener processes this malformed message after the duplicates and routes it to the failed queue.
        String marker = "invalid expiry fixture " + order;
        send(marker);
        assertThat(rabbit.receiveAndConvert(OrderExpiryMessagingConfiguration.DEAD_LETTER_QUEUE, 5_000))
                .isEqualTo(marker);
        int stockAfter = stock();
        long occupiedAfter = deliveries.occupancy(slot);
        int cartQuantity = commerce.cart(email).items().getFirst().quantity();
        String finalStatus = commerce.order(email, order).summary().status();
        assertThat(stockAfter).isEqualTo(1);
        assertThat(occupiedAfter).isZero();
        assertThat(cartQuantity).isEqualTo(1);
        assertThat(finalStatus).isEqualTo("CANCELLED");
        report(Map.of("statusBefore", statusBefore, "finalStatus", finalStatus, "duplicateDeliveries", duplicates,
                "stockBefore", stockBefore, "availableStock", stockAfter, "occupiedBefore", occupiedBefore,
                "occupiedAfter", occupiedAfter, "cartQuantity", cartQuantity));
    }

    /** Races an expired payment with broker cancellation and verifies a paid order ignores a later event. */
    @Test
    void paymentAndExpiryRespectTheSameDeadline() throws Exception {
        var checkout = commerce.checkout(email, UUID.randomUUID(), commerce.cart(email).checkoutVersion(), null, null).summary();
        long order = checkout.id();
        advanceDeadline(order);
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            // Put payment and publication in flight at the same time after the deadline.
            var payment = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                assertThat(commerce.confirmTestProviderPayment(order, checkout.total())).isFalse();
                return null;
            });
            var expiry = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                publisher.publishDue();
                return null;
            });
            payment.get(8, TimeUnit.SECONDS);
            expiry.get(8, TimeUnit.SECONDS);
        }
        awaitOrder(order, "CANCELLED");
        assertThat(stock()).isEqualTo(1);

        var paidCheckout = commerce.checkout(email, UUID.randomUUID(), commerce.cart(email).checkoutVersion(), null, null).summary();
        long paid = paidCheckout.id();
        assertThat(commerce.confirmTestProviderPayment(paid, paidCheckout.total())).isTrue();
        advanceDeadline(paid);
        publisher.publishDue();
        send("invalid after paid fixture");
        assertThat(rabbit.receiveAndConvert(OrderExpiryMessagingConfiguration.DEAD_LETTER_QUEUE, 5_000))
                .isEqualTo("invalid after paid fixture");
        assertThat(commerce.order(email, paid).summary().status()).isEqualTo("PAID");
        assertThat(stock()).isZero();
    }

    /** Proves a failed broker connection leaves a durable event eligible for later delivery. */
    @Test
    void retriesUnconfirmedEventAfterBrokerConnectionRecovers() throws JsonProcessingException {
        var backlog = meters.get(OrderExpiryMetrics.DUE_UNCONFIRMED).gauge();
        double baseline = backlog.value();
        long order = commerce.checkout(email, UUID.randomUUID(), commerce.cart(email).checkoutVersion(), null, null).summary().id();
        double backlogBeforeDue = backlog.value();
        assertThat(backlogBeforeDue).isEqualTo(baseline);
        advanceDeadline(order);
        var offline = new CachingConnectionFactory("127.0.0.1", 1);
        offline.setConnectionTimeout(500);
        try {
            new OrderExpiryPublisher(outbox, new RabbitTemplate(offline)).publishDue();
        } finally {
            offline.destroy();
        }
        boolean confirmedBefore = sent(order);
        String statusBefore = commerce.order(email, order).summary().status();
        int stockBefore = stock();
        double backlogAfterFailure = backlog.value();
        boolean retryScheduled = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT next_attempt_at > now() FROM order_expiry_outbox WHERE order_id = ?", Boolean.class, order));
        assertThat(confirmedBefore).isFalse();
        assertThat(statusBefore).isEqualTo("PENDING_PAYMENT");
        assertThat(stockBefore).isZero();
        assertThat(retryScheduled).isTrue();
        assertThat(backlogAfterFailure).isEqualTo(baseline + 1);

        // Advance the retry timestamp to emulate the lease expiring without sleeping thirty seconds.
        jdbc.update("UPDATE order_expiry_outbox SET next_attempt_at = clock_timestamp() WHERE order_id = ?", order);
        publisher.publishDue();
        awaitOrder(order, "CANCELLED");
        boolean confirmedAfter = sent(order);
        String finalStatus = commerce.order(email, order).summary().status();
        int stockAfter = stock();
        double backlogAfterRetry = backlog.value();
        assertThat(confirmedAfter).isTrue();
        assertThat(stockAfter).isEqualTo(1);
        assertThat(backlogAfterRetry).isEqualTo(baseline);
        report(Map.of("confirmedBefore", confirmedBefore, "confirmedAfter", confirmedAfter,
                "retryScheduled", retryScheduled, "statusBefore", statusBefore, "finalStatus", finalStatus,
                "stockBefore", stockBefore, "availableStock", stockAfter,
                "backlogBeforeDue", backlogBeforeDue, "backlogAfterFailure", backlogAfterFailure,
                "backlogAfterRetry", backlogAfterRetry));
    }

    /** Emits observed values only when the engineering test page requests a report. */
    private void report(Map<String, ?> values) throws JsonProcessingException {
        if (Boolean.getBoolean("marketplace.test-page.report")) {
            System.out.println("CHECKOUT_TEST_REPORT " + json.writeValueAsString(values));
        }
    }

    /** Verifies that the database fallback waits before reclaiming stock from a stuck event. */
    @Test
    void recoversFromMissingDeliveryAfterGracePeriod() {
        long order = commerce.checkout(email, UUID.randomUUID(), commerce.cart(email).checkoutVersion(), null, null).summary().id();
        advanceDeadline(order);
        var fallback = new OrderExpiryScheduler(orders, deliveries, commerce, true, 120);
        fallback.expireHolds();
        assertThat(commerce.order(email, order).summary().status()).isEqualTo("PENDING_PAYMENT");

        jdbc.update("UPDATE customer_orders SET stock_hold_until = now() - interval '121 seconds' WHERE id = ?", order);
        fallback.expireHolds();
        assertThat(commerce.order(email, order).summary().status()).isEqualTo("CANCELLED");
        assertThat(stock()).isEqualTo(1);
    }

    /** Makes this test order, any associated delivery, and its scheduled event due. */
    private void advanceDeadline(long order) {
        jdbc.update("UPDATE customer_orders SET stock_hold_until = now() - interval '1 second' WHERE id = ?", order);
        jdbc.update("UPDATE order_deliveries SET hold_until = now() - interval '1 second' WHERE order_id = ?", order);
        jdbc.update("""
                UPDATE order_expiry_outbox SET due_at = now() - interval '1 second', next_attempt_at = now() - interval '1 second'
                WHERE order_id = ?
                """, order);
    }

    /** Waits for a consumer transaction to commit the expected order state. */
    private void awaitOrder(long id, String status) {
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(commerce.order(email, id).summary().status()).isEqualTo(status));
    }

    /** Reads whether the publisher has recorded broker confirmation. */
    private boolean sent(long order) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT sent_at IS NOT NULL FROM order_expiry_outbox WHERE order_id = ?",
                Boolean.class, order));
    }

    /** Reads available units without relying on the storefront cache. */
    private int stock() {
        return jdbc.queryForObject("SELECT available_stock FROM product_skus WHERE id = ?", Integer.class, sku);
    }

    /** Publishes a fixture directly to exercise consumer redelivery and rejection. */
    private void send(String payload) {
        rabbit.convertAndSend(OrderExpiryMessagingConfiguration.EXCHANGE, OrderExpiryMessagingConfiguration.EXPIRY_QUEUE, payload);
    }
}
