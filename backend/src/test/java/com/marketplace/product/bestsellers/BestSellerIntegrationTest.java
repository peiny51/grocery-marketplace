package com.marketplace.product.bestsellers;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.commerce.service.CommerceService;
import com.marketplace.product.service.ProductService;
import com.marketplace.support.TestDatabaseGuard;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.data.redis.RedisConnectionDetails;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "marketplace.bestsellers.check-delay-ms=3600000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
@EnabledIfEnvironmentVariable(named = "RUN_BEST_SELLER_IT", matches = "true")
class BestSellerIntegrationTest {
    private static final String CACHE_KEY = "marketplace:test:bestsellers:" + UUID.randomUUID();
    private static final String EMAIL = "test-bestsellers@example.test";
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CommerceService commerce;
    @Autowired private ProductService products;
    @Autowired private RedissonClient redis;
    @Autowired private BestSellerRedisConfiguration redisConfiguration;
    @Autowired private RedisConnectionDetails redisDetails;
    @Autowired private ObjectMapper json;
    @Value("${spring.data.redis.url}") private String redisUrl;
    private Long customer;
    private Long department;
    private Long category;

    /** Keeps the integration cache separate from the running development storefront. */
    @DynamicPropertySource
    static void rankingKey(DynamicPropertyRegistry properties) {
        properties.add("marketplace.bestsellers.cache-key", () -> CACHE_KEY);
    }

    /** Removes the isolated Redis key and database fixtures after each scenario. */
    @AfterEach
    void cleanUp() {
        redis.getBucket(CACHE_KEY).delete();
        if (customer != null) {
            jdbc.update("""
                    DELETE FROM order_stock_reservations WHERE order_id IN (
                        SELECT id FROM customer_orders WHERE customer_id = ?
                    )
                    """, customer);
            jdbc.update("DELETE FROM customer_orders WHERE customer_id = ?", customer);
            jdbc.update("DELETE FROM customers WHERE id = ?", customer);
        }
        if (category != null) {
            jdbc.update("DELETE FROM product_skus WHERE product_id IN (SELECT id FROM products WHERE category_id = ?)", category);
            jdbc.update("DELETE FROM products WHERE category_id = ?", category);
            jdbc.update("DELETE FROM categories WHERE id = ?", category);
        }
        if (department != null) jdbc.update("DELETE FROM categories WHERE id = ?", department);
    }

    /** Combines paid SKU quantities, respects dates and ties, and displays fresh cards from the cached ranks. */
    @Test
    void ranksPaidQuantitiesAndReadsLiveCatalog() throws Exception {
        customer = jdbc.queryForObject("INSERT INTO customers (email, password_hash) VALUES (?, 'fixture') RETURNING id",
                Long.class, EMAIL);
        department = jdbc.queryForObject("INSERT INTO categories (name) VALUES ('Ranking test') RETURNING id", Long.class);
        category = jdbc.queryForObject("INSERT INTO categories (name, parent_id) VALUES ('Produce', ?) RETURNING id",
                Long.class, department);

        long first = product("Test Apples");
        long firstSmall = sku(first);
        long firstLarge = sku(first);
        long second = product("Test Pears");
        long secondSku = sku(second);
        long unpublished = product("Test Peaches");
        recordPaidOrder(unpublished, sku(unpublished), 80, "1 day");
        jdbc.update("UPDATE products SET status = 'DRAFT' WHERE id = ?", unpublished);

        // Save an actual checkout snapshot for two packs and confirm simulated payment through the service.
        commerce.setQuantity(EMAIL, firstSmall, 4, false);
        commerce.setQuantity(EMAIL, firstLarge, 5, false);
        var order = commerce.checkout(EMAIL, UUID.randomUUID(), commerce.cart(EMAIL).checkoutVersion(), null, null).summary();
        assertThat(commerce.confirmTestProviderPayment(order.id(), order.total())).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_order_lines WHERE order_id = ? AND product_id = ?",
                Long.class, order.id(), first)).isEqualTo(2L);
        // A removed SKU's preserved order-line snapshot still counts towards the published product.
        jdbc.update("DELETE FROM product_skus WHERE id = ?", firstLarge);
        recordPaidOrder(second, secondSku, 9, "167 hours 59 minutes");
        recordPaidOrder(second, secondSku, 30, "168 hours 1 minute");
        commerce.setQuantity(EMAIL, secondSku, 20, false);
        commerce.checkout(EMAIL, UUID.randomUUID(), commerce.cart(EMAIL).checkoutVersion(), null, null);

        mvc.perform(get("/api/products/best-sellers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].product.id").value(first))
                .andExpect(jsonPath("$[0].soldUnits").value(9))
                .andExpect(jsonPath("$[0].product.skus.length()").value(1))
                .andExpect(jsonPath("$[1].product.id").value(second))
                .andExpect(jsonPath("$[1].soldUnits").value(9))
                .andExpect(jsonPath("$.length()").value(2));
        assertThat(redis.getBucket(CACHE_KEY).isExists()).isTrue();

        jdbc.update("UPDATE products SET status = 'DRAFT' WHERE id = ?", first);
        jdbc.update("UPDATE product_skus SET price = 8.75 WHERE id = ?", secondSku);
        mvc.perform(get("/api/products/best-sellers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].product.id").value(second))
                .andExpect(jsonPath("$[0].product.skus[0].price").value(8.75));
    }

    /** Runs two independently connected workers and verifies one refresh query and publication. */
    @Test
    void coordinatesRefreshAcrossClients() throws Exception {
        var mapper = mock(BestSellerMapper.class);
        var enteredQuery = new CountDownLatch(1);
        var finishQuery = new CountDownLatch(1);
        // Hold the first worker inside its query while the second tries the same Redis lock.
        when(mapper.findTopPaidProducts()).thenAnswer(call -> {
            enteredQuery.countDown();
            assertThat(finishQuery.await(5, TimeUnit.SECONDS)).isTrue();
            return List.of();
        });
        var first = new BestSellerService(mapper, products, redis, json, CACHE_KEY);
        var otherRedis = redisConfiguration.bestSellerRedis(redisDetails, redisUrl);
        var second = new BestSellerService(mapper, products, otherRedis, json, CACHE_KEY);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var pending = workers.submit(first::refreshIfDue);
            try {
                assertThat(enteredQuery.await(5, TimeUnit.SECONDS)).isTrue();
                workers.submit(second::refreshIfDue).get(3, TimeUnit.SECONDS);
            } finally {
                finishQuery.countDown();
            }
            pending.get(5, TimeUnit.SECONDS);
            second.refreshIfDue();
            verify(mapper, times(1)).findTopPaidProducts();
            assertThat(second.list()).isEmpty();
        } finally {
            otherRedis.shutdown();
        }
    }

    /** Inserts one published product under this test's enabled category. */
    private long product(String name) {
        return jdbc.queryForObject("""
                INSERT INTO products (category_id, name, status) VALUES (?, ?, 'PUBLISHED') RETURNING id
                """, Long.class, category, name);
    }

    /** Inserts a stocked SKU with a unique code for the fixture product. */
    private long sku(long product) {
        String code = "RANK-" + UUID.randomUUID();
        return jdbc.queryForObject("""
                INSERT INTO product_skus (product_id, code, specifications, price, available_stock)
                VALUES (?, ?, jsonb_build_object('pack', CAST(? AS text)), 5, 40) RETURNING id
                """, Long.class, product, code, code);
    }

    /** Inserts a paid snapshot at the requested age to exercise the ranking window. */
    private void recordPaidOrder(long product, long sku, int quantity, String age) {
        long order = jdbc.queryForObject("""
                INSERT INTO customer_orders (customer_id, request_key, total, status, paid_at)
                VALUES (?, ?, ?, 'PAID', statement_timestamp() - CAST(? AS interval)) RETURNING id
                """, Long.class, customer, UUID.randomUUID(), quantity * 5, age);
        jdbc.update("""
                INSERT INTO customer_order_lines (order_id, sku_id, product_id, product_name, sku_code,
                    specifications, unit_price, quantity) VALUES (?, ?, ?, 'Snapshot', 'TEST', '{}', 5, ?)
                """, order, sku, product, quantity);
    }
}
