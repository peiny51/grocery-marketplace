package com.marketplace.commerce.messaging;

import com.marketplace.commerce.persistence.OrderExpiryOutboxMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Exposes the current PostgreSQL backlog waiting for RabbitMQ publisher confirmation. */
@Component
@ConditionalOnProperty(name = "marketplace.checkout.rabbitmq.enabled", havingValue = "true")
class OrderExpiryMetrics implements MeterBinder {
    static final String DUE_UNCONFIRMED = "marketplace.checkout.expiry.due.unconfirmed";
    private final OrderExpiryOutboxMapper outbox;

    /** Uses the shared outbox as the source of the live backlog count. */
    OrderExpiryMetrics(OrderExpiryOutboxMapper outbox) {
        this.outbox = outbox;
    }

    /** Samples the current count when the registry scrapes; no per-order metric labels are emitted. */
    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder(DUE_UNCONFIRMED, outbox, OrderExpiryOutboxMapper::countDueUnconfirmed)
                .description("Due order expiry events without RabbitMQ publisher confirmation")
                .register(registry);
    }
}
