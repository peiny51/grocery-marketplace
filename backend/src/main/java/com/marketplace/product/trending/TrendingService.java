package com.marketplace.product.trending;

import com.marketplace.product.api.ProductListPage;
import com.marketplace.product.persistence.ProductMapper;
import com.marketplace.product.service.ProductService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Counts recent detail views and pairs today's ranking with live catalog data. */
@Service
public class TrendingService {
    private static final Logger log = LoggerFactory.getLogger(TrendingService.class);
    private static final int LIMIT = 10;
    private static final int BATCH_SIZE = 20;
    // One script serializes the view claim and increment so concurrent tabs cannot both count.
    private static final DefaultRedisScript<Long> RECORD = new DefaultRedisScript<>("""
            if not redis.call('SET', KEYS[2], '1', 'NX', 'EX', 600) then
                return 0
            end
            redis.call('ZINCRBY', KEYS[1], 1, ARGV[1])
            if redis.call('TTL', KEYS[1]) == -1 then
                redis.call('EXPIRE', KEYS[1], 172800)
            end
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ProductMapper catalog;
    private final ProductService products;
    private final ZoneId storeZone;
    private final String prefix;

    /** Uses the configured store day and Redis namespace for views and ranking data. */
    public TrendingService(StringRedisTemplate redis, ProductMapper catalog, ProductService products,
                           @Value("${marketplace.trending.zone:America/Edmonton}") String storeZone,
                           @Value("${marketplace.trending.key-prefix:marketplace:trending:v1}") String prefix) {
        this.redis = redis;
        this.catalog = catalog;
        this.products = products;
        this.storeZone = ZoneId.of(storeZone);
        this.prefix = prefix;
    }

    /** Counts one visible product view per browser and product in each ten-minute window. */
    public void record(long productId, UUID browserId) {
        if (catalog.findPublishedSummaries(null, false, List.of(productId), 1, 0).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found.");
        }
        String claim = prefix + ":seen:" + productId + ":" + browserId;
        try {
            redis.execute(RECORD, List.of(todayKey(), claim), Long.toString(productId));
        } catch (DataAccessException failure) {
            log.debug("Could not record a product view ({})", failure.getClass().getSimpleName());
        }
    }

    /** Reads at most ten current public cards, skipping stale Redis entries in bounded batches. */
    public List<Item> list() {
        var ranking = redis.opsForZSet();
        String key = todayKey();
        var items = new LinkedHashMap<Long, Item>();
        for (long offset = 0; items.size() < LIMIT; offset += BATCH_SIZE) {
            Set<TypedTuple<String>> batch;
            try {
                batch = ranking.reverseRangeWithScores(key, offset, offset + BATCH_SIZE - 1);
            } catch (DataAccessException failure) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Trending products are temporarily unavailable.");
            }
            if (batch == null || batch.isEmpty()) break;
            // Look up one batch together, then preserve Redis ordering when attaching the live cards.
            var ids = batch.stream().map(entry -> Long.parseLong(entry.getValue())).toList();
            var cards = products.findPublishedCardsById(ids);
            for (var entry : batch) {
                var product = cards.get(Long.parseLong(entry.getValue()));
                if (product != null) items.putIfAbsent(product.id(), new Item(product, entry.getScore().longValue()));
                if (items.size() == LIMIT) break;
            }
            if (batch.size() < BATCH_SIZE) break;
        }
        return List.copyOf(items.values());
    }

    /** Builds the daily Redis key in the store's time zone. */
    String todayKey() {
        return prefix + ":day:" + LocalDate.now(storeZone);
    }

    /** Carries a current product card and its accepted view count for the day. */
    public record Item(ProductListPage.Item product, long viewCount) { }
}
