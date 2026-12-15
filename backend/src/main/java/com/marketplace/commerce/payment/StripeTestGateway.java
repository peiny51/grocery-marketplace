package com.marketplace.commerce.payment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.net.Webhook;
import com.stripe.param.checkout.SessionCreateParams;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Uses Stripe-hosted Checkout and accepts only signed test-mode confirmations. */
@Component
public class StripeTestGateway {
    private final String key;
    private final String webhookSecret;
    private final String storefront;
    private final ObjectMapper json;

    /** Loads the credential pair and trusted return origin without making a network request. */
    public StripeTestGateway(@Value("${marketplace.payment.stripe-key:${STRIPE_TEST_SECRET_KEY:}}") String key,
                             @Value("${marketplace.payment.stripe-webhook-secret:${STRIPE_TEST_WEBHOOK_SECRET:}}") String webhookSecret,
                             @Value("${marketplace.payment.storefront-url}") String storefront,
                             ObjectMapper json) {
        this.key = key;
        this.webhookSecret = webhookSecret;
        this.storefront = storefront.endsWith("/") ? storefront.substring(0, storefront.length() - 1) : storefront;
        this.json = json;
    }

    /** Checks whether both Stripe test credentials are configured. */
    public boolean available() {
        return (key.startsWith("sk_test_") || key.startsWith("rk_test_") || key.startsWith("rkcs_test_"))
                && webhookSecret.startsWith("whsec_");
    }

    /** Creates one hosted session using the attempt ID as Stripe's idempotency key. */
    public Checkout launch(PaymentMapper.Attempt attempt) {
        if (!available()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Stripe test payments are not configured.");
        String orderUrl = storefront + "/account/orders/" + attempt.orderId();
        var price = SessionCreateParams.LineItem.PriceData.builder()
                .setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder()
                        .setName("Marketplace order #" + attempt.orderId()).build())
                .setCurrency("cad").setUnitAmount(attempt.amountCents()).build();
        var parameters = SessionCreateParams.builder().setMode(SessionCreateParams.Mode.PAYMENT)
                .addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.CARD)
                .setSuccessUrl(orderUrl + "?payment=stripe")
                .setCancelUrl(orderUrl + "?payment=cancelled")
                .setClientReferenceId(Long.toString(attempt.orderId()))
                .putMetadata("attempt_id", attempt.id())
                .addLineItem(SessionCreateParams.LineItem.builder().setPriceData(price).setQuantity(1L).build())
                .build();
        try {
            Session session = Session.create(parameters, RequestOptions.builder().setApiKey(key)
                    .setIdempotencyKey("marketplace-checkout-" + attempt.id()).build());
            return new Checkout(session.getId(), session.getUrl());
        } catch (StripeException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Stripe test checkout could not start.");
        }
    }

    /** Validates the exact request body and accepts only fully paid test-mode Checkout events. */
    public Confirmation verify(String body, String signature) {
        if (!available()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Stripe test payments are not configured.");
        try {
            var event = Webhook.constructEvent(body, signature, webhookSecret);
            if (!Boolean.FALSE.equals(event.getLivemode()) || !"checkout.session.completed".equals(event.getType())) return null;
            var session = json.readTree(event.getDataObjectDeserializer().getRawJson());
            if (!"paid".equals(session.path("payment_status").asText()) || !"cad".equals(session.path("currency").asText())) return null;
            var attemptId = UUID.fromString(session.path("metadata").path("attempt_id").asText());
            return new Confirmation(attemptId.toString(), session.path("id").asText(), session.path("amount_total").asLong());
        } catch (SignatureVerificationException | JsonProcessingException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Stripe webhook.");
        }
    }

    /** Contains the hosted Checkout URL and Stripe session identifier. */
    public record Checkout(String reference, String url) { }

    /** Represents a verified successful test-card payment. */
    public record Confirmation(String attemptId, String reference, long amountCents) { }
}
