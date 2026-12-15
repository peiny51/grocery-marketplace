package com.marketplace.product.trending;

import com.marketplace.product.persistence.Product;
import com.marketplace.product.persistence.ProductMapper;
import com.marketplace.product.service.ProductService;
import com.marketplace.support.TestDatabaseGuard;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "marketplace.bestsellers.check-delay-ms=3600000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
@EnabledIfEnvironmentVariable(named = "RUN_TRENDING_IT", matches = "true")
class TrendingIntegrationTest {
    private static final String PREFIX = "marketplace:test:trending:" + UUID.randomUUID();
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate redis;
    @Autowired private TrendingService trending;
    private Long department;
    private Long category;

    /** Isolates test view keys from the running storefront. */
    @DynamicPropertySource
    static void redisKeys(DynamicPropertyRegistry properties) {
        properties.add("marketplace.trending.key-prefix", () -> PREFIX);
    }

    /** Removes the dedicated test catalog and its Redis keys. */
    @AfterEach
    void cleanUp() {
        var keys = redis.keys(PREFIX + ":*");
        if (keys != null && !keys.isEmpty()) redis.delete(keys);
        if (category != null) {
            jdbc.update("DELETE FROM product_skus WHERE product_id IN (SELECT id FROM products WHERE category_id = ?)", category);
            jdbc.update("DELETE FROM products WHERE category_id = ?", category);
            jdbc.update("DELETE FROM categories WHERE id = ?", category);
        }
        if (department != null) jdbc.update("DELETE FROM categories WHERE id = ?", department);
    }

    /** Counts concurrent duplicates once, ranks only today's visible products, and expires temporary data. */
    @Test
    void countsAnonymousViewsAndFiltersTheDailyRanking() throws Exception {
        department = jdbc.queryForObject("INSERT INTO categories (name) VALUES ('Trending test') RETURNING id", Long.class);
        category = jdbc.queryForObject("INSERT INTO categories (name, parent_id) VALUES ('Produce', ?) RETURNING id",
                Long.class, department);
        long apples = product("Trend test apples");
        long pears = product("Trend test pears");
        long yesterdayOnly = product("Trend test carrots");
        UUID browser = UUID.randomUUID();
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            // Both requests represent two tabs reporting the same document load at once.
            var first = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                view(apples, browser, 204);
                return null;
            });
            var second = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                view(apples, browser, 204);
                return null;
            });
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(redis.opsForZSet().score(trending.todayKey(), Long.toString(apples))).isEqualTo(1D);
        assertThat(redis.getExpire(PREFIX + ":seen:" + apples + ":" + browser)).isBetween(1L, 600L);
        assertThat(redis.getExpire(trending.todayKey())).isBetween(86_400L, 172_800L);
        view(apples, UUID.randomUUID(), 204);
        view(pears, browser, 204);
        view(Long.MAX_VALUE, browser, 404);
        mvc.perform(post("/api/products/" + apples + "/views").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        String todayKey = trending.todayKey();
        var yesterday = LocalDate.parse(todayKey.substring(todayKey.length() - 10)).minusDays(1);
        redis.opsForZSet().add(PREFIX + ":day:" + yesterday, Long.toString(yesterdayOnly), 90);
        mvc.perform(get("/api/products/trending"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].product.id").value(apples)).andExpect(jsonPath("$[0].viewCount").value(2))
                .andExpect(jsonPath("$[1].product.id").value(pears)).andExpect(jsonPath("$[1].viewCount").value(1));

        jdbc.update("UPDATE products SET status = 'DRAFT' WHERE id = ?", apples);
        mvc.perform(get("/api/products/trending"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].product.id").value(pears));
    }

    /** Keeps telemetry failure separate from the unavailable ranking response. */
    @Test
    void toleratesRedisFailureDuringRecording() {
        var disconnected = mock(StringRedisTemplate.class);
        var catalog = mock(ProductMapper.class);
        when(catalog.findPublishedSummaries(null, false, List.of(27L), 1, 0)).thenReturn(List.of(mock(Product.class)));
        when(disconnected.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), anyList(), anyString()))
                .thenThrow(new RedisConnectionFailureException("Redis unavailable"));
        var ranking = mock(org.springframework.data.redis.core.ZSetOperations.class);
        when(disconnected.opsForZSet()).thenReturn(ranking);
        when(ranking.reverseRangeWithScores(anyString(), anyLong(), anyLong()))
                .thenThrow(new RedisConnectionFailureException("Redis unavailable"));
        var service = new TrendingService(disconnected, catalog, mock(ProductService.class), "America/Edmonton", PREFIX);

        assertThatCode(() -> service.record(27L, UUID.randomUUID())).doesNotThrowAnyException();
        assertThatThrownBy(service::list).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(503));
    }

    /** Creates a visible product with one available variant. */
    private long product(String name) {
        long id = jdbc.queryForObject("""
                INSERT INTO products (category_id, name, status) VALUES (?, ?, 'PUBLISHED') RETURNING id
                """, Long.class, category, name);
        jdbc.update("""
                INSERT INTO product_skus (product_id, code, specifications, price, available_stock)
                VALUES (?, ?, '{}', 5, 5)
                """, id, "TREND-" + UUID.randomUUID());
        return id;
    }

    /** Sends the same unauthenticated JSON event used by the product detail page. */
    private void view(long productId, UUID browser, int expectedStatus) throws Exception {
        mvc.perform(post("/api/products/" + productId + "/views").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"browserId\":\"" + browser + "\"}"))
                .andExpect(status().is(expectedStatus));
    }
}
