package com.marketplace.commerce.messaging;

import com.marketplace.commerce.persistence.OrderExpiryOutboxMapper;
import com.marketplace.commerce.service.CommerceService;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Activates the expiry broker integration and declares its durable queues. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "marketplace.checkout.rabbitmq.enabled", havingValue = "true")
public class OrderExpiryMessagingConfiguration {
    static final String EXCHANGE = "marketplace.checkout";
    static final String EXPIRY_QUEUE = "marketplace.checkout.expiry";
    static final String DEAD_LETTER_QUEUE = "marketplace.checkout.expiry.failed";

    /** Routes expiry messages and keeps rejected messages in a separate queue for diagnosis. */
    @Bean
    public Declarables checkoutExpiryTopology() {
        var exchange = new DirectExchange(EXCHANGE);
        var expiry = QueueBuilder.durable(EXPIRY_QUEUE)
                .deadLetterExchange(EXCHANGE)
                .deadLetterRoutingKey(DEAD_LETTER_QUEUE)
                .build();
        var failed = QueueBuilder.durable(DEAD_LETTER_QUEUE).build();
        return new Declarables(exchange, expiry, failed,
                BindingBuilder.bind(expiry).to(exchange).with(EXPIRY_QUEUE),
                BindingBuilder.bind(failed).to(exchange).with(DEAD_LETTER_QUEUE));
    }

    /** Registers the scheduled publisher when RabbitMQ expiry is enabled. */
    @Bean
    public OrderExpiryPublisher orderExpiryPublisher(OrderExpiryOutboxMapper outbox, RabbitTemplate rabbit) {
        return new OrderExpiryPublisher(outbox, rabbit);
    }

    /** Registers the consumer when RabbitMQ expiry is enabled. */
    @Bean
    public OrderExpiryListener orderExpiryListener(CommerceService commerce) {
        return new OrderExpiryListener(commerce);
    }
}
