package com.marketplace.commerce.notification;

import com.marketplace.commerce.persistence.CommerceMapper;
import com.marketplace.commerce.service.CommerceService;
import jakarta.mail.MessagingException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;
import org.thymeleaf.spring6.SpringTemplateEngine;

/** Delivers committed payment confirmations independently of checkout and payment callbacks. */
@Component
@ConditionalOnProperty(name = "marketplace.mail.enabled", havingValue = "true")
public class OrderEmailSender {
    private static final Logger LOG = LoggerFactory.getLogger(OrderEmailSender.class);
    private final OrderEmailMapper emails;
    private final CommerceMapper orders;
    private final CommerceService commerce;
    private final JavaMailSender sender;
    private final SpringTemplateEngine templates;
    private final String from;
    private final String storefront;

    /** Receives the persistent queue, SMTP sender, and public base URL for order links. */
    public OrderEmailSender(OrderEmailMapper emails, CommerceMapper orders, CommerceService commerce, JavaMailSender sender,
                            SpringTemplateEngine templates,
                            @Value("${marketplace.mail.from:orders@example.test}") String from,
                            @Value("${marketplace.payment.storefront-url}") String storefront) {
        this.emails = emails;
        this.orders = orders;
        this.commerce = commerce;
        this.sender = sender;
        this.templates = templates;
        this.from = from;
        this.storefront = storefront.replaceFirst("/+$", "");
    }

    /** Gives mail its own worker so SMTP timeouts do not delay existing scheduled jobs. */
    @Bean(defaultCandidate = false)
    static ThreadPoolTaskScheduler orderEmailScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("order-email-");
        return scheduler;
    }

    /** Processes one due confirmation per poll, without holding a database lock during SMTP. */
    @Scheduled(fixedDelayString = "${marketplace.mail.poll-delay-ms:1000}", scheduler = "orderEmailScheduler")
    public void sendPending() {
        var pending = emails.claimDue();
        if (pending == null) return;
        try {
            send(pending.orderId());
        } catch (MessagingException | RuntimeException failure) {
            LOG.warn("Order email failed for order {} on attempt {} ({})",
                    pending.orderId(), pending.attempts(), failure.getClass().getSimpleName());
            emails.retryLater(pending.orderId(), pending.attempts());
            return;
        }
        emails.markSent(pending.orderId(), pending.attempts());
    }

    /** Sends the order snapshot to its account email with both plain-text and HTML content. */
    private void send(long orderId) throws MessagingException {
        String recipient = orders.orderOwner(orderId);
        var order = commerce.order(recipient, orderId);
        var content = PaymentConfirmationEmail.render(order, storefront + "/account/orders/" + orderId, templates);
        var mime = sender.createMimeMessage();
        var message = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject(content.subject());
        message.setText(content.plainText(), content.html());
        sender.send(mime);
    }
}
