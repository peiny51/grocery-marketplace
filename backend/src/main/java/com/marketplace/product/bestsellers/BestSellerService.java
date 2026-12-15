package com.marketplace.product.bestsellers;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.product.api.ProductListPage;
import com.marketplace.product.service.ProductService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.redisson.api.RBucket;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.codec.TypedJsonJacksonCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Serves cached rankings while loading live product cards in their original rank order. */
@Service
public class BestSellerService {
    private static final Logger log = LoggerFactory.getLogger(BestSellerService.class);
    private static final Duration REFRESH_AGE = Duration.ofMinutes(5);
    private static final Duration SNAPSHOT_RETENTION = Duration.ofMinutes(30);
    private final BestSellerMapper sales;
    private final ProductService products;
    private final RBucket<Snapshot> ranking;
    private final RLock refreshLock;

    /** Binds the Redis snapshot and its refresh lock to the same ranking key. */
    public BestSellerService(BestSellerMapper sales, ProductService products, RedissonClient redis, ObjectMapper json,
                             @Value("${marketplace.bestsellers.cache-key:marketplace:bestsellers:v1}") String key) {
        this.sales = sales;
        this.products = products;
        ranking = redis.getBucket(key, new TypedJsonJacksonCodec(Snapshot.class, json));
        refreshLock = redis.getLock(key + ":refresh");
    }

    /** Returns live public cards in sales order or a retryable error when a snapshot is still unavailable. */
    public List<Item> list() {
        Snapshot snapshot;
        try {
            snapshot = ranking.get();
            if (snapshot == null) {
                refreshIfDue();
                snapshot = ranking.get();
            }
        } catch (RedisException failure) {
            throw unavailable();
        }
        if (snapshot == null) throw unavailable();

        var ids = snapshot.sales().stream().map(BestSellerMapper.Sale::productId).toList();
        var liveCards = products.findPublishedCardsById(ids);
        var items = new ArrayList<Item>();
        for (var sale : snapshot.sales()) {
            var card = liveCards.get(sale.productId());
            if (card != null) items.add(new Item(card, sale.soldUnits()));
        }
        return items;
    }

    /** Periodically refreshes an old ranking while keeping the last complete snapshot on failure. */
    @Scheduled(initialDelayString = "${marketplace.bestsellers.check-delay-ms:30000}",
            fixedDelayString = "${marketplace.bestsellers.check-delay-ms:30000}")
    public void refreshScheduled() {
        try {
            refreshIfDue();
        } catch (RuntimeException failure) {
            log.warn("Could not refresh the best-seller ranking ({})", failure.getClass().getSimpleName());
        }
    }

    /** Rebuilds a stale ranking only after acquiring the shared lock and rechecking freshness. */
    void refreshIfDue() {
        if (recent(ranking.get()) || !refreshLock.tryLock()) return;
        try {
            if (!recent(ranking.get())) {
                ranking.set(new Snapshot(Instant.now(), sales.findTopPaidProducts()), SNAPSHOT_RETENTION);
            }
        } finally {
            refreshLock.unlock();
        }
    }

    /** Checks whether the cached snapshot is still within the refresh interval. */
    private static boolean recent(Snapshot snapshot) {
        return snapshot != null && snapshot.createdAt().plus(REFRESH_AGE).isAfter(Instant.now());
    }

    /** Supplies a safe and retryable message for a missing or inaccessible ranking cache. */
    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Best sellers are temporarily unavailable.");
    }

    /** Stores the ordered sales rows together with the time they were computed. */
    public record Snapshot(Instant createdAt, List<BestSellerMapper.Sale> sales) { }

    /** Pairs a live product card with the cached total paid quantity. */
    public record Item(ProductListPage.Item product, long soldUnits) { }
}
