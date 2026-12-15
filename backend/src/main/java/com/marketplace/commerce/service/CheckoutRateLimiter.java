package com.marketplace.commerce.service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Shares a short checkout submission quota per account across backend instances. */
@Component
public class CheckoutRateLimiter {
    private static final Logger log = LoggerFactory.getLogger(CheckoutRateLimiter.class);
    // Count admitted requests and set the first expiry atomically. Rejected attempts leave the window intact.
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>("""
            local count = redis.call('GET', KEYS[1])
            if not count then
                redis.call('SET', KEYS[1], '1', 'EX', ARGV[2])
                return 0
            end
            if tonumber(count) >= tonumber(ARGV[1]) then
                local ttl = redis.call('PTTL', KEYS[1])
                if ttl < 0 then return ttl end
                return math.max(ttl, 1)
            end
            redis.call('INCR', KEYS[1])
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final int maxRequests;
    private final int windowSeconds;

    /** Receives the shared Redis client and validates the configured request quota. */
    public CheckoutRateLimiter(StringRedisTemplate redis,
                               @Value("${marketplace.checkout.rate-limit.max-requests}") int maxRequests,
                               @Value("${marketplace.checkout.rate-limit.window-seconds}") int windowSeconds) {
        if (maxRequests < 1 || windowSeconds < 1) {
            throw new IllegalArgumentException("Checkout rate limit and window must be positive.");
        }
        this.redis = redis;
        this.maxRequests = maxRequests;
        this.windowSeconds = windowSeconds;
    }

    /**
     * Counts one authenticated attempt. Returns zero when admitted or the retry delay in whole seconds.
     * When Redis is unavailable, checkout proceeds to its independent database transaction.
     */
    public long retryAfterSeconds(String account) {
        UUID accountKey = UUID.nameUUIDFromBytes(account.getBytes(StandardCharsets.UTF_8));
        try {
            Long delay = redis.execute(ACQUIRE, List.of("marketplace:checkout:rate-limit:" + accountKey),
                    Integer.toString(maxRequests), Integer.toString(windowSeconds));
            if (delay == null || delay < 0) {
                log.debug("Redis returned an invalid checkout quota decision; continuing to PostgreSQL");
                return 0;
            }
            return delay == 0 ? 0 : Math.ceilDiv(delay, 1_000L);
        } catch (DataAccessException exception) {
            log.debug("Redis checkout quota unavailable; continuing to PostgreSQL ({})", exception.getClass().getSimpleName());
            return 0;
        }
    }
}
