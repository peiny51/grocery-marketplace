package com.marketplace.commerce.messaging;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/** Reuses the same persistent publication and confirmation rules across order outboxes. */
public final class ConfirmedRabbitSender {
    private static final Logger log = LoggerFactory.getLogger(ConfirmedRabbitSender.class);

    /** Prevents construction of this stateless helper. */
    private ConfirmedRabbitSender() { }

    /** Returns true only if RabbitMQ confirms the persistent message reached a bound queue. */
    public static boolean publish(RabbitTemplate rabbit, String exchange, String route, String value, String messageId) {
        var correlation = new CorrelationData();
        try {
            rabbit.convertAndSend(exchange, route, value, message -> {
                // The broker keeps accepted work through restarts and exposes its ID to operators.
                message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                message.getMessageProperties().setMessageId(messageId);
                return message;
            }, correlation);
            var confirm = correlation.getFuture().get(2, TimeUnit.SECONDS);
            if (confirm.isAck() && correlation.getReturned() == null) return true;
            log.warn("RabbitMQ did not route {}; the outbox will retry it", messageId);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (AmqpException | ExecutionException | TimeoutException failure) {
            log.warn("RabbitMQ publication of {} will be retried ({})", messageId, failure.getClass().getSimpleName());
        }
        return false;
    }
}
