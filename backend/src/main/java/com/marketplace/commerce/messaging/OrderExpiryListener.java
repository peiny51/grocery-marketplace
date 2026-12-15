package com.marketplace.commerce.messaging;

import com.marketplace.commerce.service.CommerceService;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;

/** Delegates each expiry message to the inventory and order transaction. */
public class OrderExpiryListener {
    private final CommerceService commerce;

    /** Receives the transactional order service. */
    public OrderExpiryListener(CommerceService commerce) {
        this.commerce = commerce;
    }

    /** Reads the order ID and returns successfully only after the order transaction commits. */
    @RabbitListener(queues = OrderExpiryMessagingConfiguration.EXPIRY_QUEUE)
    public void expire(String orderId) {
        try {
            long id = Long.parseLong(orderId);
            if (id <= 0) throw new NumberFormatException("Order ID must be positive.");
            commerce.expireOrder(id);
        } catch (NumberFormatException invalid) {
            throw new AmqpRejectAndDontRequeueException("Invalid expiry order ID", invalid);
        }
    }
}
