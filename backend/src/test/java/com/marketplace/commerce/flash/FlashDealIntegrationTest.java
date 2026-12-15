package com.marketplace.commerce.flash;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.commerce.service.CommerceService;
import com.marketplace.support.TestDatabaseGuard;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = {"marketplace.checkout.rabbitmq.enabled=true",
        "marketplace.checkout.expiry-enabled=false", "marketplace.checkout.rabbitmq.publish-delay-ms=3600000",
        "marketplace.flash.publish-ms=3600000", "marketplace.delivery.worker-enabled=false"})
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
@EnabledIfEnvironmentVariable(named = "RUN_RABBITMQ_IT", matches = "true")
class FlashDealIntegrationTest {
    private final String emailPrefix = "flash-" + UUID.randomUUID() + "-";
    private final String first = emailPrefix + "first@example.test";
    private final String second = emailPrefix + "second@example.test";
    private final String emailPattern = emailPrefix + "%@example.test";
    @Autowired private JdbcTemplate jdbc;
    @Autowired private FlashDealService flash;
    @Autowired private FlashDealMessaging messaging;
    @Autowired private RabbitTemplate rabbit;
    @Autowired private CommerceService commerce;
    @Autowired private ObjectMapper json;
    private Long department;
    private Long category;
    private Long product;
    private Long sku;
    private Long deal;

    /** Verifies the live RabbitMQ path, one winning order, payment pricing, and quota restoration on expiry. */
    @Test
    void queuesOneWinnerAndRestoresExpiredStock() throws Exception {
        jdbc.update("INSERT INTO customers (email, password_hash) VALUES (?, 'fixture'), (?, 'fixture')", first, second);
        createDeal(1);
        commerce.setQuantity(first, sku, 1, false);
        commerce.setQuantity(second, sku, 1, false);

        UUID firstKey = UUID.randomUUID();
        UUID secondKey = UUID.randomUUID();
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            // Send independent customers into Redis at the same time before releasing the publisher.
            var a = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return flash.submit(first, deal, firstKey);
            });
            var b = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return flash.submit(second, deal, secondKey);
            });
            assertThat(a.get(7, TimeUnit.SECONDS).status()).isEqualTo("QUEUED");
            assertThat(b.get(7, TimeUnit.SECONDS).status()).isEqualTo("QUEUED");
        }
        assertThat(flash.submit(first, deal, firstKey).id()).isEqualTo(firstKey.toString());
        messaging.publish();
        await().atMost(Duration.ofSeconds(7)).until(() ->
                !"QUEUED".equals(flash.result(first, firstKey).status()) && !"QUEUED".equals(flash.result(second, secondKey).status()));
        var a = flash.result(first, firstKey);
        var b = flash.result(second, secondKey);
        assertThat(new String[] {a.status(), b.status()}).containsExactlyInAnyOrder("ACCEPTED", "REJECTED");
        boolean firstWon = "ACCEPTED".equals(a.status());
        var winner = firstWon ? a : b;
        String email = firstWon ? first : second;
        long order = winner.orderId();
        assertThat(commerce.order(email, order).summary().total()).isEqualByComparingTo("3.00");
        assertThat(stock()).isZero();
        assertThat(jdbc.queryForObject("SELECT remaining FROM flash_deals WHERE id = ?", Integer.class, deal)).isZero();

        // Redeliver the accepted request through RabbitMQ and allow the listener to acknowledge it.
        rabbit.convertAndSend(FlashDealMessaging.EXCHANGE, FlashDealMessaging.QUEUE, winner.id());
        assertThat(flash.result(email, UUID.fromString(winner.id())).orderId()).isEqualTo(order);
        jdbc.update("UPDATE customer_orders SET stock_hold_until = now() - interval '1 second' WHERE id = ?", order);
        commerce.expireOrder(email, order);
        commerce.expireOrder(email, order);
        assertThat(stock()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT remaining FROM flash_deals WHERE id = ?", Integer.class, deal)).isEqualTo(1);
        assertThat(commerce.cart(email).items().getFirst().quantity()).isEqualTo(1);
    }

    /** Sends one admitted burst and verifies RabbitMQ never creates more orders than the five available units. */
    @Test
    void twentyShoppersReserveOnlyFiveUnits() throws Exception {
        int shoppers = 20;
        int capacity = 5;
        createDeal(capacity);
        var customers = new ArrayList<String>();
        for (int index = 1; index <= shoppers; index++) {
            String email = emailPrefix + index + "@example.test";
            jdbc.update("INSERT INTO customers (email, password_hash) VALUES (?, 'fixture')", email);
            customers.add(email);
        }

        var start = new CyclicBarrier(shoppers);
        try (var workers = Executors.newFixedThreadPool(shoppers)) {
            var tickets = new ArrayList<Future<FlashDealService.Result>>();
            for (String email : customers) {
                // Start every submission from the same barrier before invoking the RabbitMQ publisher.
                tickets.add(workers.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return flash.submit(email, deal, UUID.randomUUID());
                }));
            }
            for (var ticket : tickets) {
                assertThat(ticket.get(12, TimeUnit.SECONDS).status()).isEqualTo("QUEUED");
            }
        }
        int queued = countTickets("QUEUED");
        assertThat(queued).isEqualTo(shoppers);
        messaging.publish();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(countTickets("QUEUED")).isZero());
        int accepted = countTickets("ACCEPTED");
        int rejected = countTickets("REJECTED");
        int orders = jdbc.queryForObject("""
                SELECT count(*) FROM customer_orders o JOIN customers c ON c.id = o.customer_id
                WHERE c.email LIKE ?
                """, Integer.class, emailPattern);
        int pendingOrders = jdbc.queryForObject("""
                SELECT count(*) FROM customer_orders o JOIN customers c ON c.id = o.customer_id
                WHERE c.email LIKE ? AND o.status = 'PENDING_PAYMENT'
                """, Integer.class, emailPattern);
        int held = jdbc.queryForObject("""
                SELECT coalesce(sum(quantity), 0) FROM order_stock_reservations WHERE sku_id = ?
                """, Integer.class, sku);
        int remaining = jdbc.queryForObject("SELECT remaining FROM flash_deals WHERE id = ?", Integer.class, deal);
        int availableStock = stock();
        assertThat(accepted).isEqualTo(capacity);
        assertThat(rejected).isEqualTo(shoppers - capacity);
        assertThat(orders).isEqualTo(capacity);
        assertThat(pendingOrders).isEqualTo(capacity);
        assertThat(held).isEqualTo(capacity);
        assertThat(remaining).isZero();
        assertThat(availableStock).isZero();
        if (Boolean.getBoolean("marketplace.test-page.report")) {
            System.out.println("CHECKOUT_TEST_REPORT " + json.writeValueAsString(Map.of(
                    "shoppers", shoppers, "capacity", capacity, "queued", queued, "accepted", accepted,
                    "rejected", rejected, "orderCount", orders, "reservedUnits", held,
                    "remaining", remaining, "availableStock", availableStock)));
        }
    }

    /** Creates an active campaign and a published SKU with the same starting availability. */
    private void createDeal(int capacity) {
        department = jdbc.queryForObject("INSERT INTO categories(name) VALUES (?) RETURNING id",
                Long.class, emailPrefix);
        category = jdbc.queryForObject("INSERT INTO categories(name,parent_id) VALUES ('Produce', ?) RETURNING id", Long.class, department);
        product = jdbc.queryForObject("""
                INSERT INTO products(category_id,name,status) VALUES (?,'Flash pears','PUBLISHED') RETURNING id
                """, Long.class, category);
        sku = jdbc.queryForObject("""
                INSERT INTO product_skus(product_id,code,specifications,price,available_stock)
                VALUES (?, ?, '{}', 5, ?) RETURNING id
                """, Long.class, product, "FLASH-" + UUID.randomUUID(), capacity);
        OffsetDateTime now = OffsetDateTime.now();
        deal = flash.create(sku, new BigDecimal("3.00"), now.minusMinutes(1), now.plusMinutes(5), capacity).id();
    }

    /** Counts durable tickets for this campaign in the requested state. */
    private int countTickets(String status) {
        return jdbc.queryForObject("SELECT count(*) FROM flash_requests WHERE deal_id = ? AND status = ?",
                Integer.class, deal, status);
    }

    /** Reads available inventory directly from the PostgreSQL row. */
    private int stock() {
        return jdbc.queryForObject("SELECT available_stock FROM product_skus WHERE id = ?", Integer.class, sku);
    }

    /** Removes the isolated database fixtures without affecting other campaigns. */
    @AfterEach
    void cleanUp() {
        if (deal != null) jdbc.update("DELETE FROM flash_requests WHERE deal_id = ?", deal);
        jdbc.update("""
                DELETE FROM order_stock_reservations WHERE order_id IN (
                    SELECT orders.id FROM customer_orders orders JOIN customers customer ON customer.id = orders.customer_id
                    WHERE customer.email LIKE ?)
                """, emailPattern);
        jdbc.update("DELETE FROM customer_orders WHERE customer_id IN (SELECT id FROM customers WHERE email LIKE ?)", emailPattern);
        jdbc.update("DELETE FROM customers WHERE email LIKE ?", emailPattern);
        if (deal != null) jdbc.update("DELETE FROM flash_deals WHERE id = ?", deal);
        if (sku != null) jdbc.update("DELETE FROM product_skus WHERE id = ?", sku);
        if (product != null) {
            jdbc.update("DELETE FROM products WHERE id = ?", product);
            jdbc.update("DELETE FROM catalog_search_updates WHERE product_id = ?", product);
        }
        if (category != null) jdbc.update("DELETE FROM categories WHERE id = ?", category);
        if (department != null) jdbc.update("DELETE FROM categories WHERE id = ?", department);
    }
}
