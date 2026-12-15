package com.marketplace.commerce.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Materializes available slots for the store's rolling calendar. */
@Component
@ConditionalOnProperty(name = "marketplace.delivery.worker-enabled", matchIfMissing = true)
public class DeliveryScheduler {
    private final DeliveryService delivery;

    /** Receives the service that generates the store's upcoming windows. */
    public DeliveryScheduler(DeliveryService delivery) {
        this.delivery = delivery;
    }

    /** Extends the calendar on startup and while the store is running. */
    @Scheduled(fixedDelayString = "${marketplace.delivery.window-refresh-ms:300000}")
    public void refreshWindows() {
        delivery.generateWindows();
    }
}
