package com.marketplace.commerce.payment;

import com.marketplace.commerce.api.ShopOrder;
import com.marketplace.commerce.service.CommerceService;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Manages test payment attempts while the order service owns inventory and final payment status. */
@Service
public class TestPaymentService {
    private final PaymentMapper payments;
    private final CommerceService commerce;
    private final StripeTestGateway stripe;
    private final String storefront;

    /** Receives the order service, payment store, and test provider. */
    public TestPaymentService(PaymentMapper payments, CommerceService commerce, StripeTestGateway stripe,
                              @Value("${marketplace.payment.storefront-url}") String storefront) {
        this.payments = payments;
        this.commerce = commerce;
        this.stripe = stripe;
        this.storefront = storefront.endsWith("/") ? storefront.substring(0, storefront.length() - 1) : storefront;
    }

    /** Creates or resumes an owned attempt without holding a database lock across a network call. */
    public PaymentView start(String email, long orderId, Provider provider) {
        ShopOrder order = commerce.order(email, orderId);
        if (!"PENDING_PAYMENT".equals(order.summary().status()) || order.summary().stockHoldUntil() == null
                || !order.summary().stockHoldUntil().isAfter(OffsetDateTime.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This order can no longer be paid.");
        }
        if (provider == Provider.STRIPE_TEST && !stripe.available()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Stripe test payments are not configured.");
        }
        payments.create(UUID.randomUUID().toString(), orderId, provider.name(), order.summary().total().movePointRight(2).longValueExact());
        var attempt = payments.find(orderId, provider.name());
        if (provider == Provider.WECHAT_SIMULATED) {
            payments.restartSimulation(attempt.id());
            String simulationUrl = storefront + "/account/orders/" + orderId + "?wechat=" + attempt.id();
            return new PaymentView(attempt.id(), provider, null, simulationUrl);
        }
        if (attempt.providerReference() == null) {
            var redirect = stripe.launch(attempt);
            payments.bindCheckout(attempt.id(), redirect.reference(), redirect.url());
            attempt = payments.find(orderId, provider.name());
        }
        return new PaymentView(attempt.id(), provider, attempt.checkoutUrl(), null);
    }

    /** Applies an explicit local WeChat test result to an attempt owned by the signed-in shopper. */
    @Transactional
    public ShopOrder simulateWechat(String email, long orderId, UUID attemptId, Outcome outcome) {
        ShopOrder order = commerce.order(email, orderId);
        var attempt = payments.lock(attemptId.toString());
        if (attempt == null || attempt.orderId() != orderId || !Provider.WECHAT_SIMULATED.name().equals(attempt.provider())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment attempt not found.");
        }
        if (!"PENDING".equals(attempt.status()) || !"PENDING_PAYMENT".equals(order.summary().status())) return commerce.order(email, orderId);
        if (outcome == Outcome.SUCCESS) complete(attempt);
        else payments.updateStatus(attempt.id(), outcome.name());
        return commerce.order(email, orderId);
    }

    /** Accepts verified Stripe events, checking the recorded session and server-calculated total. */
    @Transactional
    public void confirmStripe(StripeTestGateway.Confirmation confirmation) {
        var attempt = payments.lock(confirmation.attemptId());
        if (attempt == null || !Provider.STRIPE_TEST.name().equals(attempt.provider())) return;
        if (attempt.providerReference() == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Stripe session has not been recorded yet.");
        }
        if (!confirmation.reference().equals(attempt.providerReference()) || confirmation.amountCents() != attempt.amountCents()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Stripe payment does not match the order.");
        }
        if ("PENDING".equals(attempt.status())) complete(attempt);
    }

    /** Commits one payment or records a successful test notification that could no longer be applied. */
    private void complete(PaymentMapper.Attempt attempt) {
        boolean paid = commerce.confirmTestProviderPayment(attempt.orderId(), BigDecimal.valueOf(attempt.amountCents(), 2));
        payments.updateStatus(attempt.id(), paid ? "SUCCEEDED" : "EXPIRED");
    }

    /** Identifies the configured test gateways displayed on the order page. */
    public enum Provider { STRIPE_TEST, WECHAT_SIMULATED }

    /** Identifies the results shoppers can generate in the local simulator. */
    public enum Outcome { SUCCESS, FAILED, CANCELLED }

    /** Exposes either the hosted payment URL or the local simulator URL for this attempt. */
    public record PaymentView(String id, Provider provider, String checkoutUrl, String simulationUrl) { }
}
