package com.marketplace.commerce.messaging;

import com.marketplace.commerce.persistence.OrderExpiryOutboxMapper;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** Relays due order events without holding PostgreSQL locks while waiting for RabbitMQ. */
public class OrderExpiryPublisher {
    private final OrderExpiryOutboxMapper outbox;
    private final RabbitTemplate rabbit;

    /** Receives the durable outbox and the broker client with publisher confirms enabled. */
    public OrderExpiryPublisher(OrderExpiryOutboxMapper outbox, RabbitTemplate rabbit) {
        this.outbox = outbox;
        this.rabbit = rabbit;
    }

    /** Publishes a bounded batch and leaves any unconfirmed event eligible for retry. */
    @Scheduled(fixedDelayString = "${marketplace.checkout.rabbitmq.publish-delay-ms:1000}")
    public void publishDue() {
        for (int sent = 0; sent < 20; sent++) {
            Long orderId = outbox.claimDue();
            if (orderId == null || !publish(orderId)) return;
        }
    }

    /** Marks delivery only when RabbitMQ confirms the message and did not return it as unroutable. */
    private boolean publish(long orderId) {
        if (!ConfirmedRabbitSender.publish(rabbit, OrderExpiryMessagingConfiguration.EXCHANGE,
                OrderExpiryMessagingConfiguration.EXPIRY_QUEUE, Long.toString(orderId), "order-expiry-" + orderId)) return false;
        outbox.markSent(orderId);
        return true;
    }
}
