package com.marketplace.commerce.flash;

import com.marketplace.commerce.messaging.ConfirmedRabbitSender;
import java.util.UUID;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

/** Connects durable flash requests to their RabbitMQ worker without replacing the ordinary order flow. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "marketplace.checkout.rabbitmq.enabled", havingValue = "true")
public class FlashDealMessaging {
    static final String EXCHANGE = "marketplace.flash";
    static final String QUEUE = "marketplace.flash.request";
    static final String FAILED = "marketplace.flash.request.failed";
    private final FlashDealMapper requests;
    private final FlashDealService deals;
    private final RabbitTemplate rabbit;

    /** Reuses the application's RabbitMQ connection and publication confirmations. */
    public FlashDealMessaging(FlashDealMapper requests, FlashDealService deals, RabbitTemplate rabbit) {
        this.requests = requests;
        this.deals = deals;
        this.rabbit = rabbit;
    }

    /** Declares the durable campaign queue and its separate dead-letter queue. */
    @Bean
    public Declarables flashTopology() {
        var exchange = new DirectExchange(EXCHANGE);
        var queue = QueueBuilder.durable(QUEUE).deadLetterExchange(EXCHANGE).deadLetterRoutingKey(FAILED).build();
        var failed = QueueBuilder.durable(FAILED).build();
        return new Declarables(exchange, queue, failed, BindingBuilder.bind(queue).to(exchange).with(QUEUE),
                BindingBuilder.bind(failed).to(exchange).with(FAILED));
    }

    /** Relays admitted purchases in bounded batches and keeps unprocessed requests eligible for delivery. */
    @Scheduled(fixedDelayString = "${marketplace.flash.publish-ms:1000}")
    public void publish() {
        for (int sent = 0; sent < 20; sent++) {
            String id = requests.claim();
            if (id == null || !ConfirmedRabbitSender.publish(rabbit, EXCHANGE, QUEUE, id, "flash-" + id)) return;
            requests.deferConfirmed(id);
        }
    }

    /** Runs the idempotent transaction before acknowledging a queue message. */
    @RabbitListener(queues = QUEUE)
    public void purchase(String payload) {
        String id;
        try {
            id = UUID.fromString(payload).toString();
        } catch (IllegalArgumentException invalid) {
            throw new AmqpRejectAndDontRequeueException("Invalid flash request ID", invalid);
        }
        deals.process(id);
    }
}
