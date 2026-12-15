package com.marketplace.commerce.service;

import com.marketplace.commerce.persistence.CommerceMapper;
import com.marketplace.commerce.persistence.DeliveryMapper;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Recovers checkout holds without keeping a database transaction open across the batch. */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "marketplace.checkout.expiry-enabled", matchIfMissing = true)
public class OrderExpiryScheduler {
    private static final Logger LOGGER = LoggerFactory.getLogger(OrderExpiryScheduler.class);
    private final CommerceMapper orders;
    private final DeliveryMapper deliveries;
    private final CommerceService commerce;
    private final int graceSeconds;

    /** Receives the ready-to-expire queries and transactional per-order service. */
    public OrderExpiryScheduler(CommerceMapper orders, DeliveryMapper deliveries, CommerceService commerce,
                                @Value("${marketplace.checkout.rabbitmq.enabled}") boolean messagingEnabled,
                                @Value("${marketplace.checkout.rabbitmq.fallback-grace-seconds}") int messagingGraceSeconds) {
        this.orders = orders;
        this.deliveries = deliveries;
        this.commerce = commerce;
        this.graceSeconds = messagingEnabled ? Math.max(0, messagingGraceSeconds) : 0;
    }

    /** Expires stock holds and still supports earlier pending delivery orders. */
    @Scheduled(fixedDelayString = "${marketplace.checkout.expiry-scan-ms:30000}")
    public void expireHolds() {
        // Each callback enters its own transaction, so a failed order does not roll back the rest of the batch.
        Stream.concat(orders.expiredStockOrders(graceSeconds).stream(), deliveries.expired().stream()).forEach(order -> {
            try {
                commerce.expireOrder(order.email(), order.id());
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not expire checkout hold for order {}", order.id(), failure);
            }
        });
    }
}
