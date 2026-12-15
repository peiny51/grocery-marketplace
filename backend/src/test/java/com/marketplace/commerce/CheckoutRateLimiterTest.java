package com.marketplace.commerce;

import com.marketplace.commerce.api.CommerceController;
import com.marketplace.commerce.service.CheckoutRateLimiter;
import com.marketplace.commerce.service.CommerceService;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentMatchers;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CheckoutRateLimiterTest {
    private static final String CART_VERSION = "0".repeat(64);

    /** Races two instances against real Redis and verifies account isolation and the HTTP retry contract. */
    @Test
    @EnabledIfEnvironmentVariable(named = "TEST_REDIS_PORT", matches = "[0-9]+")
    void sharesQuotaAcrossInstances() throws Exception {
        int port = Integer.parseInt(System.getenv("TEST_REDIS_PORT"));
        var firstConnection = redisConnection(port);
        var secondConnection = redisConnection(port);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = new CheckoutRateLimiter(new StringRedisTemplate(firstConnection), 1, 3);
            var second = new CheckoutRateLimiter(new StringRedisTemplate(secondConnection), 1, 3);
            String account = UUID.randomUUID() + "@example.test";
            var start = new CyclicBarrier(2);
            // Submit both instances against one fresh account at the same time.
            var a = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return first.retryAfterSeconds(account);
            });
            var b = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return second.retryAfterSeconds(account);
            });
            assertThat(a.get(5, TimeUnit.SECONDS) == 0).isNotEqualTo(b.get(5, TimeUnit.SECONDS) == 0);
            assertThat(second.retryAfterSeconds(UUID.randomUUID() + "@example.test")).isZero();

            var commerce = mock(CommerceService.class);
            var mvc = MockMvcBuilders.standaloneSetup(new CommerceController(commerce, second)).build();
            UUID requestKey = UUID.randomUUID();
            var response = mvc.perform(post("/api/customer/orders").principal(() -> account)
                            .contentType(MediaType.APPLICATION_JSON).content(checkoutBody(requestKey)))
                    .andExpect(status().isTooManyRequests()).andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                    .andExpect(jsonPath("$.status").value(429)).andReturn().getResponse();
            verifyNoInteractions(commerce);

            int retry = Integer.parseInt(response.getHeader(HttpHeaders.RETRY_AFTER));
            assertThat(retry).isBetween(1, 3);
            Thread.sleep(retry * 1_000L);
            assertThat(first.retryAfterSeconds(account)).isZero();
        } finally {
            secondConnection.destroy();
            firstConnection.destroy();
        }
    }

    /** Verifies that a Redis connection failure still passes checkout to its database service. */
    @Test
    void continuesThroughCheckoutIfRedisIsUnreachable() throws Exception {
        var redis = mock(StringRedisTemplate.class);
        when(redis.execute(ArgumentMatchers.<RedisScript<Long>>any(), anyList(), anyString(), anyString()))
                .thenThrow(new RedisConnectionFailureException("Redis unavailable"));
        var commerce = mock(CommerceService.class);
        var limiter = new CheckoutRateLimiter(redis, 1, 10);
        var mvc = MockMvcBuilders.standaloneSetup(new CommerceController(commerce, limiter)).build();
        UUID requestKey = UUID.randomUUID();
        String account = "redis-fallback@example.test";
        mvc.perform(post("/api/customer/orders").principal(() -> account).contentType(MediaType.APPLICATION_JSON)
                        .content(checkoutBody(requestKey)))
                .andExpect(status().isOk());
        verify(commerce).checkout(account, requestKey, CART_VERSION, null, null);
    }

    /** Supplies a syntactically valid version while the actual checkout service is mocked. */
    private static String checkoutBody(UUID requestKey) {
        return """
                {"requestKey":"%s","checkoutVersion":"%s"}
                """.formatted(requestKey, CART_VERSION);
    }

    /** Creates an independently connected Redis client for one simulated backend instance. */
    private static LettuceConnectionFactory redisConnection(int port) {
        var connection = new LettuceConnectionFactory("127.0.0.1", port);
        connection.afterPropertiesSet();
        return connection;
    }
}
